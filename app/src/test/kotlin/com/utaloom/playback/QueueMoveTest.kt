package com.utaloom.playback

import org.junit.Assert.assertEquals
import org.junit.Test

class QueueMoveTest {
    @Test fun tracksPlayingOccurrenceAcrossMoves() {
        val positions = (0..4).toList()
        for (from in positions) for (to in positions) {
            val moved = positions.toMutableList()
            moved.add(to, moved.removeAt(from))
            for (i in positions) assertEquals(moved.indexOf(i), movedQueueIndex(i, from, to))
        }
    }
}
