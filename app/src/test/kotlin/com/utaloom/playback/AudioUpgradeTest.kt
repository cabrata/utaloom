package com.utaloom.playback

import com.utaloom.data.Song
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.*
import org.junit.Test
import java.util.concurrent.CopyOnWriteArrayList

class AudioUpgradeTest {
    private val stream = MusicAddons.Stream("https://example.org/track.flac", "Test FLAC", "Test", codec = "flac", bitrateKbps = 1_000)
    private val lossless = PlayedAudio(sampleRateHz = 44_100, bitrateKbps = 900, mimeType = "flac")

    @Test fun synchronousSeekIsObservedAndNativeCallsStayOnPlaybackThread() = runBlocking {
        val engine = FakeEngine(lossless)
        assertEquals(lossless, engine.prepareUpgrade(stream, 180_000, 128, AudioOutputDevice.DEFAULT, 1.25f, { 42_000 }))
        assertEquals(listOf(42_000L), engine.seeks)
        assertEquals(0, engine.level)
        assertEquals(1.25f, engine.rate, 0f)
        assertTrue(engine.listeners.isEmpty())
    }

    @Test fun advertisedLosslessAtmosAndBitrateCannotRescueTheWrongDecodedTrack() = runBlocking {
        for (played in listOf(PlayedAudio(mimeType = "aac", bitrateKbps = 128),
            PlayedAudio(mimeType = "opus"), PlayedAudio(mimeType = "eac3", bitrateKbps = 128),
            PlayedAudio(mimeType = "unrecognized", bitrateKbps = 1_000), PlayedAudio())) {
            val engine = FakeEngine(played)
            assertNull(engine.prepareUpgrade(stream.copy(isDolbyAtmos = true), 180_000, 128, AudioOutputDevice.DEFAULT, 1f, { 30_000 }))
            assertTrue(engine.listeners.isEmpty())
        }
        assertNull(FakeEngine(PlayedAudio(mimeType = "mp3", bitrateKbps = 320)).prepareUpgrade(
            stream, 180_000, 128, AudioOutputDevice.DEFAULT, 1f, { 30_000 }, quality = StreamQuality.LOSSLESS))
        assertNotNull(FakeEngine(PlayedAudio(mimeType = "mp3", bitrateKbps = 320)).prepareUpgrade(
            stream, 180_000, 128, AudioOutputDevice.DEFAULT, 1f, { 30_000 }))
    }

    @Test fun bitChordJocCanUseTheVlcEac3DecoderAndASlightlyLongerMix() = runBlocking {
        val mix = stream.copy(codec = "eac3-joc", isDolbyAtmos = true)
        val eac3 = PlayedAudio(mimeType = "eac3", sampleRateHz = 48_000, channels = 6)
        suspend fun prepare(candidate: MusicAddons.Stream, duration: Long, played: PlayedAudio) =
            FakeEngine(played, duration = duration).prepareUpgrade(candidate, 153_000, 128,
                AudioOutputDevice.DEFAULT, 1f, { 30_000 }, StreamQuality.HI_RES)
        assertEquals(eac3, prepare(mix, 157_312, eac3))
        assertNull(prepare(mix, 159_000, eac3))
        assertNull(prepare(mix, 157_312, PlayedAudio(mimeType = "aac")))
        assertNull(prepare(stream, 157_312, lossless))
        assertNull(prepare(stream.copy(codec = "eac3"), 153_000, eac3))
    }

    @Test fun rejectionDurationMismatchAndCancellationLeaveNoProbeListener() = runBlocking {
        for (engine in listOf(FakeEngine(lossless, accepted = false), FakeEngine(lossless, duration = 185_000),
            FakeEngine(lossless, seekable = false), FakeEngine(lossless, rateAccepted = false), FakeEngine(lossless, failsOnSeek = true))) {
            assertNull(engine.prepareUpgrade(stream, 180_000, 128, AudioOutputDevice.DEFAULT, 1.25f, { 30_000 }))
            assertTrue(engine.listeners.isEmpty())
        }
        val waiting = FakeEngine(lossless, emitReady = false)
        val task = async { waiting.prepareUpgrade(stream, 180_000, 128, AudioOutputDevice.DEFAULT, 1f, { 30_000 }) }
        withTimeout(1_000) { waiting.loaded.await() }
        task.cancelAndJoin()
        assertTrue(waiting.listeners.isEmpty())
        assertEquals(0, waiting.level)
    }

    @Test fun upgradeEligibilityExcludesYoutubeOnlyDownloadsAndTrackTail() {
        val provider = MusicAddon("https://example.org", "Test")
        val preferences = PlaybackQuality(StreamQuality.AUTO, listOf(provider), false)
        val state = PlayerState(queue = listOf(Song("test", "Test", listOf("Artist"))), index = 0,
            isPlaying = true, durationMs = 180_000, audioQuality = audioQualityOf(reported = PlayedAudio(mimeType = "opus", bitrateKbps = 128)))
        assertTrue(state.canUpgradeAudio(preferences, 0))
        for (mode in listOf(StreamQuality.LOW, StreamQuality.HIGH)) assertFalse(state.canUpgradeAudio(preferences.copy(quality = mode), 0))
        assertFalse(state.copy(isPlaying = false).canUpgradeAudio(preferences, 0))
        assertFalse(state.copy(isBuffering = true).canUpgradeAudio(preferences, 0))
        assertFalse(state.copy(positionMs = 166_000).canUpgradeAudio(preferences, 12))
        assertFalse(state.copy(audioQuality = state.audioQuality?.copy(source = "Downloaded file")).canUpgradeAudio(preferences, 0))
        assertFalse(state.copy(addonSource = "Test").canUpgradeAudio(preferences, 0))
    }

    private class FakeEngine(
        val played: PlayedAudio, val accepted: Boolean = true, val duration: Long = 180_000,
        val seekable: Boolean = true, val emitReady: Boolean = true, val rateAccepted: Boolean = true, val failsOnSeek: Boolean = false,
    ) : AudioEngine {
        val listeners = CopyOnWriteArrayList<AudioEngine.Listener>()
        val loaded = CompletableDeferred<Unit>()
        val seeks = mutableListOf<Long>()
        var level = -1
        private var position = 0L
        private var speed = 1f
        private var submitted = false
        private fun onThread() = check(submitted) { "Native operation outside submit" }
        override fun submit(task: () -> Unit) {
            val previous = submitted
            submitted = true
            try { task() } finally { submitted = previous }
        }
        override fun addListener(listener: AudioEngine.Listener) { onThread(); listeners += listener }
        override fun removeListener(listener: AudioEngine.Listener) { onThread(); listeners -= listener }
        override fun setVolume(volume: Int) { onThread(); level = volume }
        override fun setRate(rate: Float): Boolean { onThread(); speed = rate; return rateAccepted }
        override val rate get() = speed
        override fun seek(positionMs: Long) {
            onThread(); position = positionMs; seeks += positionMs
            listeners.forEach { if (failsOnSeek) it.error() else it.timeChanged(positionMs) }
        }
        override fun load(url: String, headers: Map<String, String>, startPaused: Boolean): Boolean {
            onThread(); assertFalse(startPaused); assertEquals(0, level); loaded.complete(Unit)
            if (emitReady) listeners.forEach { it.playing() }
            return accepted
        }
        override fun playedAudio(): PlayedAudio { onThread(); return played }
        override val time get(): Long { onThread(); return position }
        override val length get(): Long { onThread(); return duration }
        override val isSeekable get(): Boolean { onThread(); return seekable }
        override fun play() { onThread() }
        override fun setPause(paused: Boolean) { onThread() }
        override fun stop() { onThread() }
        override fun release() = Unit
    }
}
