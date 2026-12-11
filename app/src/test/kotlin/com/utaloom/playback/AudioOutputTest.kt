package com.utaloom.playback

import com.utaloom.platform.NativeLibs
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import uk.co.caprica.vlcj.media.AudioTrackInfo
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit

class AudioOutputTest {
    @Test
    fun oldEnginesKeepSafeDefaultsWithoutImplementingNewMethods() {
        val engine = object : AudioEngine {
            override fun addListener(listener: AudioEngine.Listener) = Unit
            override fun removeListener(listener: AudioEngine.Listener) = Unit
            override fun submit(task: () -> Unit) = task()
            override fun play() = Unit
            override fun setPause(paused: Boolean) = Unit
            override fun seek(positionMs: Long) = Unit
            override fun stop() = Unit
            override fun setVolume(volume: Int) = Unit
            override fun load(url: String, headers: Map<String, String>, startPaused: Boolean) = true
            override val time = 0L
            override val isSeekable = true
            override fun release() = Unit
        }
        assertNull(engine.playedAudio())
        assertEquals(AudioOutputDevice.DEFAULT, engine.currentAudioOutput)
        assertTrue(engine.audioOutputs().devices.isEmpty())
        assertNotNull(engine.audioOutputs().error)
        assertFalse(engine.selectAudioOutputDevice(null))
        assertFalse(engine.selectAudioOutputDevice("not-a-device"))
    }

    @Test
    fun defaultIdsNormalizeAndDuplicateIdsCollapse() {
        val speakers = AudioOutputDevice("speakers-id", "Speakers")
        val result = audioOutputSnapshot(listOf(speakers, AudioOutputDevice("", "Default"), speakers, AudioOutputDevice.DEFAULT), "")
        assertEquals(listOf(AudioOutputDevice.DEFAULT, speakers), result.devices)
        assertEquals(AudioOutputDevice.DEFAULT, result.current)
        assertNull(result.error)
    }

    @Test
    fun realNamesAndOpaqueIdsStayExact() {
        val device = AudioOutputDevice(" opaque id ", "ヘッドホン (USB)")
        val result = audioOutputSnapshot(listOf(device), device.id)
        assertEquals(device, result.current)
        assertEquals(listOf(device), result.devices)
        assertNull(result.error)
    }

    @Test
    fun unavailableEnumerationDoesNotInventSelectableDefault() {
        val result = audioOutputSnapshot(emptyList(), null)
        assertTrue(result.devices.isEmpty())
        assertEquals(AudioOutputDevice.DEFAULT, result.current)
        assertNotNull(result.error)
    }

    @Test
    fun unknownCurrentDeviceStaysSeparateFromSelectableDevices() {
        val available = AudioOutputDevice("present", "Speakers")
        val result = audioOutputSnapshot(listOf(available), "unplugged")
        assertEquals(listOf(available), result.devices)
        assertEquals("unplugged", result.current.id)
        assertEquals("Current output (device name unavailable)", result.current.name)
    }

    @Test
    fun missingNativeNameFallsBackToRealId() {
        val result = audioOutputSnapshot(listOf(AudioOutputDevice("device-id", " ")), "device-id")
        assertEquals("device-id", result.current.name)
    }

    @Test
    fun playedAudioUsesSelectedTrackIdNotFirstTrack() {
        val tracks = listOf(
            audioTrack("mp4a", id = 2, rate = 44100, channels = 2, bitrate = 128000),
            audioTrack("flac", id = 7, rate = 96000, channels = 6, bitrate = 1800000),
        )
        assertEquals(PlayedAudio(null, 96000, 1800, "flac", 6), selectedPlayedAudio(tracks, 7))
        assertNull(selectedPlayedAudio(tracks, -1))
        assertNull(selectedPlayedAudio(tracks, 99))
    }

    @Test
    fun playedAudioLeavesMissingFieldsAndEncodedBitDepthUnknown() {
        val track = audioTrack("", id = 3, rate = 0, channels = 0, bitrate = 0)
        assertEquals(PlayedAudio(), selectedPlayedAudio(listOf(track), 3))
    }

    private fun audioTrack(codec: String, id: Int, rate: Int, channels: Int, bitrate: Int): AudioTrackInfo {
        val fourcc = codec.foldIndexed(0) { i, value, char -> value or (char.code shl (8 * i)) }
        return AudioTrackInfo(fourcc, fourcc, id, 0, 0, bitrate, null, null, channels, rate, null)
    }

    @Test
    fun nativeEnumerationAndInvalidSelectionRunOnSubmitThread() {
        assumeTrue("libVLC required for native output test", NativeLibs.discoverVlc() == null)
        val engine = createAudioEngine(pitch = 0)
        val done = CompletableFuture<Unit>()
        try {
            engine.submit {
                try {
                    val outputs = engine.audioOutputs()
                    assertEquals(outputs.devices.map { it.id }.distinct().size, outputs.devices.size)
                    assertTrue(outputs.devices.all { it.name.isNotBlank() })
                    assertTrue(outputs.devices.isNotEmpty() || outputs.error != null)
                    val invalidId = "utaloom-test-not-a-native-output"
                    assertFalse(outputs.devices.any { it.id == invalidId })
                    assertFalse(engine.selectAudioOutputDevice(invalidId))
                    assertEquals(outputs.current, engine.currentAudioOutput)
                    done.complete(Unit)
                } catch (e: Throwable) {
                    done.completeExceptionally(e)
                }
            }
            done.get(5, TimeUnit.SECONDS)
        } finally {
            engine.release()
        }
    }
}
