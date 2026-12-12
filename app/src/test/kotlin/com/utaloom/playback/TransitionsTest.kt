package com.utaloom.playback

import com.utaloom.data.Song
import org.junit.Assert.*
import org.junit.Test
import kotlin.math.log10
import kotlin.math.pow

class TransitionsTest {
    private val songs = listOf(Song("one", "One", listOf("Artist")), Song("two", "Two", listOf("Artist")))

    @Test fun prefetchRespectsQueueBoundariesAndRepeat() {
        val state = PlayerState(queue = songs, index = 0)
        assertEquals(1, nextPreparedIndex(state))
        assertNull(nextPreparedIndex(state.copy(index = 1)))
        assertEquals(0, nextPreparedIndex(state.copy(index = 1, repeat = RepeatMode.ALL)))
        assertNull(nextPreparedIndex(state.copy(repeat = RepeatMode.ONE)))
        assertNull(nextPreparedIndex(PlayerState()))
        assertNull(nextPreparedIndex(state.copy(queue = songs.take(1), repeat = RepeatMode.ALL)))
    }

    @Test fun persistedWindowAlwaysContainsCurrentOccurrenceAndPosition() {
        val queue = List(1200) { Song("song-$it", "Song $it", listOf("Artist")) }
        val state = PlayerState(queue = queue, index = 900, positionMs = 42000)
        val saved = persistedQueueSnapshot(state)
        assertEquals(500, saved.songs.size)
        assertEquals(queue[900], saved.songs[saved.index])
        assertEquals(42000L, saved.positionMs)
        val duplicate = state.copy(queue = listOf(songs[0], songs[1], songs[0]), index = 2)
        assertEquals(2, persistedQueueSnapshot(duplicate).index)
    }

    @Test fun fullSliderAppliesTheRequestedDbOnceAndPreservesUnprocessedVolume() {
        for (db in listOf(1.0, 3.0, 6.0, 9.0, 12.0, 18.0)) {
            val output = transitionVolume(100, false, LoudnessLevel.AGGRESSIVE.gain(db), 1.0)
            assertEquals("DirectSound attenuation for $db dB", -db, 60 * log10(output / 100.0), 0.25)
        }
        for (volume in 0..100) {
            assertEquals(volume, transitionVolume(volume, false, 1.0, 1.0))
            assertEquals(0, transitionVolume(volume, true, 1.0, 1.0))
            assertEquals(0, transitionVolume(volume, false, 0.0, 1.0))
            assertTrue(transitionVolume(volume, false, 2.0, 1.0) <= volume)
        }
    }

    @Test fun crossfadeBlendsBothTracksInsteadOfSkippingTheirEnds() {
        for (step in 0..10) {
            val fraction = step / 10.0
            val incoming = transitionVolume(80, false, 1.0, fraction)
            val outgoing = transitionVolume(80, false, 1.0, 1.0 - fraction)
            assertTrue(incoming in 0..80)
            assertTrue(outgoing in 0..80)
            // Check summed amplitudes after the VLC volume curve, not the two slider numbers.
            assertEquals(1.0, (incoming / 80.0).pow(3) + (outgoing / 80.0).pow(3), 0.03)
            assertEquals(0, transitionVolume(80, true, 1.0, fraction))
        }
        assertEquals(0.25, (transitionVolume(80, false, 0.5, 0.5) / 80.0).pow(3), 0.01)
        assertEquals(100, transitionVolume(500, false, 1.0, 2.0))
        assertEquals(0, transitionVolume(-1, false, 1.0, 0.5))
    }
}
