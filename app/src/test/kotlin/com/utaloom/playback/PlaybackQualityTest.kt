package com.utaloom.playback

import com.metrolist.innertubex.extraction.AudioQuality
import com.utaloom.data.Settings
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.file.Files

class PlaybackQualityTest {
    private val provider = MusicAddon(
        "https://example.org", "First", params = mapOf("quality" to "LOSSLESS"),
        qualities = listOf(MusicAddon.Quality("LOSSLESS", "CD"), MusicAddon.Quality("studio", "24-bit Hi-Res")),
    )
    private val sources = listOf(provider, provider.copy(name = "Second"), provider.copy(name = "Third"))
    private val cd = MusicAddons.Stream("https://example.org/cd", "CD", "First", "flac", 16, 44100)
    private val hiRes = cd.copy(source = "Second", codec = "alac", bitDepth = 24, sampleRateHz = 96000)
    private val atmos = cd.copy(source = "Third", codec = "eac3-joc", isDolbyAtmos = true)

    @Test fun comparesEveryProviderForLosslessButKeepsManualOrderForAuto() = runBlocking {
        val last = CompletableDeferred<Unit>()
        val result = MusicAddons.chooseSource(sources, StreamQuality.HI_RES) {
            assertEquals("studio", it.quality)
            when (it.name) {
                "First" -> { last.await(); cd }
                "Second" -> { last.complete(Unit); hiRes }
                else -> error("server unavailable")
            }
        }
        assertEquals(hiRes, result)
        val first = CompletableDeferred<Unit>()
        assertEquals(atmos, MusicAddons.chooseSource(sources, StreamQuality.LOSSLESS) {
            assertEquals("LOSSLESS", it.quality)
            when (it.name) {
                "Third" -> { first.await(); atmos }
                else -> { first.complete(Unit); hiRes }
            }
        })
        val requests = mutableListOf<String>()
        assertEquals(cd, MusicAddons.chooseSource(sources, StreamQuality.AUTO) { requests.add(it.name); cd })
        for (mode in listOf(StreamQuality.HIGH, StreamQuality.LOW)) {
            assertNull(MusicAddons.chooseSource(sources, mode) { requests.add(it.name); hiRes })
        }
        assertEquals(listOf("First"), requests)
        assertEquals(AudioQuality.HIGH, StreamQuality.HI_RES.youtube)
        assertEquals(AudioQuality.HIGH, StreamQuality.LOSSLESS.youtube)
        assertEquals(AudioQuality.LOW, StreamQuality.LOW.youtube)
    }

    @Test fun respectsProviderCeilingAndRejectsMislabeledLossyStreams() = runBlocking {
        val low = provider.copy(params = mapOf("quality" to "LOW"))
        assertEquals(low, MusicAddons.hiResRequest(low))
        val tracks = listOf("aac", "alac", "flac").map { MusicAddons.Track(it, "Test", "Artist", 180.0) }
        suspend fun select(download: Boolean) = MusicAddons.selectStream(provider, tracks, "Test", listOf("Artist"),
            180, atmos = false, forDownload = download, quality = StreamQuality.HI_RES) {
            MusicAddons.StreamResponse(url = "https://example.org/audio", codec = it.id, quality = "Hi-Res", bitDepth = 24.0)
        }
        assertEquals("alac", select(false)?.codec)
        assertEquals("flac", select(true)?.codec)
        assertNull(MusicAddons.selectStream(provider, tracks, "Test", listOf("Artist"), 180, false, quality = StreamQuality.LOSSLESS) {
            MusicAddons.StreamResponse(url = "https://example.org/audio", codec = "mp3", quality = "LOSSLESS")
        })
    }

    @Test fun badgeDistinguishesProviderClaimsFromSelectedTrack() {
        assertEquals("Hi-Res · reported", audioQualityOf(hiRes)!!.badge)
        assertEquals("Hi-Res · 96 kHz", audioQualityOf(hiRes, played = PlayedAudio(sampleRateHz = 96000, mimeType = "alac"))!!.badge)
        assertEquals("Dolby Atmos · reported", audioQualityOf(atmos)!!.badge)
        val compatible = audioQualityOf(atmos, played = PlayedAudio(mimeType = "ec-3"))!!
        assertEquals("Dolby Atmos · reported", compatible.badge)
        assertEquals("E-AC-3", compatible.codec)
        assertEquals("eac3", compatible.measured?.mimeType)
        assertEquals("eac3-joc", compatible.reported?.mimeType)
        assertEquals("Dolby Atmos", audioQualityOf(atmos, played = PlayedAudio(mimeType = "ec+3"))!!.badge)
        assertEquals("Opus · 128 kbps", audioQualityOf(atmos, played = PlayedAudio(mimeType = "opus", bitrateKbps = 128))!!.badge)
    }

    @Test fun normalizationIsLiveAndNeverBoosts() {
        val settings = Settings()
        val old = PlaybackQuality(settings)
        assertEquals(0.501187, settings.normalizationLevel!!.gain(6.0), 0.00001)
        assertEquals(0.446684, LoudnessLevel.BALANCED.gain(0.0), 0.00001)
        assertEquals(1.0, LoudnessLevel.QUIET.gain(-25.0), 0.0)
        assertEquals(1.0, LoudnessLevel.LOUD.gain(null), 0.0)
        assertEquals(1.0, LoudnessLevel.LOUD.gain(Double.NaN), 0.0)
        assertNull(settings.copy(normalizeVolume = false).normalizationLevel)
        assertEquals(old, PlaybackQuality(settings.copy(normalizeVolume = false)))
        assertEquals(old, PlaybackQuality(settings.copy(loudnessLevel = "QUIET")))
        assertEquals(-6.0, LoudnessLevel.AGGRESSIVE.adjustmentDb(6.0), 0.0)
        assertNull(audioQualityOf(addonStream = hiRes, loudnessDb = 6.0)!!.loudnessDb)
        assertNotEquals(old, PlaybackQuality(settings.copy(audioQuality = "HI_RES")))
        assertNotEquals(old, PlaybackQuality(settings.copy(preferDolbyAtmos = !settings.preferDolbyAtmos)))
    }

    @Test fun youtubeUsesPerceptualLoudnessBeforeLegacyRelativeGainWithoutBoosting() {
        val relative = youtubeLoudnessDb(12.0, -9.0)!!
        assertEquals(-2.0, relative, 0.0)
        assertEquals(1.0, LoudnessLevel.AGGRESSIVE.gain(relative), 0.0)
        assertEquals(-5.0, LoudnessLevel.BALANCED.adjustmentDb(relative), 0.0)
        assertEquals(6.0, youtubeLoudnessDb(6.0, null)!!, 0.0)
        assertEquals(6.0, youtubeLoudnessDb(6.0, Double.NaN)!!, 0.0)
        assertNull(youtubeLoudnessDb(Double.POSITIVE_INFINITY, null))
        assertEquals(1.0, LoudnessLevel.AGGRESSIVE.gain(youtubeLoudnessDb(null, -30.0)), 0.0)
    }

    @Test fun readsOnlyWellFormedFlacStreamInfo() {
        val file = Files.createTempFile("quality", ".flac").toFile()
        try {
            val header = ByteBuffer.allocate(44).putInt(0x664C6143).putInt(34 or Int.MIN_VALUE)
                .putShort(4096).putShort(4096).putInt(18, (96000 shl 12) or (1 shl 9) or (23 shl 4)).array()
            file.writeBytes(header)
            assertEquals(PlayedAudio(24, 96000, mimeType = "flac", channels = 2), readFlacStreamInfo(file))
            file.writeBytes(header.copyOf(20))
            assertNull(readFlacStreamInfo(file))
            for (index in listOf(0, 4, 7)) {
                file.writeBytes(header.copyOf().apply { this[index] = 1 })
                assertNull(readFlacStreamInfo(file))
            }
            file.writeText("<html>Not a FLAC file</html>".repeat(3))
            assertNull(readFlacStreamInfo(file))
        } finally { file.delete() }
    }
}
