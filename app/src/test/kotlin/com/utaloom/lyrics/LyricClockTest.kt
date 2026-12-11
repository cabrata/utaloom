/** Metrolist a0fb7ca / BitChord LyricClock cases, adapted for desktop. GPL-3.0. */
package com.utaloom.lyrics

import kotlin.math.abs
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class LyricClockTest {
    private val frameMs = 1000.0 / 60

    private fun run(
        seconds: Int = 12,
        rate: Double = 1.0,
        unstamped: Boolean = false,
        delayed: Boolean = false,
        reading: (Double) -> Long = { (10_000 + it * rate).toLong() },
        discontinuity: (Double) -> Long = { 0L },
        check: (Double, Long, Long) -> Unit = { _, _, _ -> },
    ): Long {
        val clock = LyricClock(10_000)
        val random = Random(7)
        val pending = ArrayDeque<Pair<Double, Pair<Long, Double>>>()
        var poll = 0.0
        var report = 10_000L
        var stamp = 0.0
        var now = 0.0
        var shown = report
        while (now <= seconds * 1000) {
            while (poll <= now) {
                pending.addLast((poll + if (delayed) random.nextDouble() * 800 else 0.0) to (reading(poll) to poll))
                poll += 500
            }
            while (pending.isNotEmpty() && pending.first().first <= now) {
                val next = pending.removeFirst().second
                report = next.first
                stamp = next.second
            }
            val previous = shown
            shown = clock.frame(now, report, if (unstamped) Double.NaN else stamp, discontinuity(now))
            check(now, shown, previous)
            now += frameMs + if (delayed && random.nextDouble() < 0.02) random.nextDouble() * 600 else 0.0
        }
        return shown
    }

    @Test fun delayedSamplesAndFrameStallsStaySmoothAtDifferentSpeeds() {
        for (rate in listOf(0.5, 1.0, 1.25, 1.5, 2.0)) {
            var earlierNow = 0.0
            var earlierShown = 10_000L
            run(seconds = 30, rate = rate, delayed = true) { now, shown, previous ->
                assertTrue("reversed at $now", shown >= previous)
                if (now > 4000) assertTrue("drift at $now / $rate", abs(shown - (10_000 + now * rate)) < 40)
                if (now - earlierNow >= 250) {
                    if (rate == 1.0 || now > 4000) {
                        assertTrue("stalled at $now / $rate", shown - earlierShown >= (now - earlierNow) * rate * 0.5)
                    }
                    earlierNow = now
                    earlierShown = shown
                }
            }
        }
    }

    @Test fun unstampedSamplesNeverReverse() {
        run(seconds = 30, unstamped = true, delayed = true) { _, shown, previous -> assertTrue(shown >= previous) }
    }

    @Test fun isolatedWrongSamplesAreIgnored() {
        run(reading = { 10_000 + it.toLong() + when (it) { 3000.0 -> 1500; 5000.0 -> -1500; else -> 0 } }) { now, shown, previous ->
            assertTrue(shown >= previous)
            assertTrue(abs(shown - (10_000 + now)) < 40)
        }
    }

    @Test fun announcedNearSeekGlidesAndFarSeekJumps() {
        var largestStep = 0L
        val shown = run(seconds = 5, reading = { 10_000 + it.toLong() - if (it >= 4000) 1000 else 0 },
            discontinuity = { if (it >= 4000) 1L else 0L }) { now, next, previous ->
            if (now > 4000) largestStep = maxOf(largestStep, abs(next - previous))
        }
        assertTrue(largestStep < 150)
        assertTrue(abs(shown - 14_000) < 40)
        val clock = LyricClock(30_000)
        clock.frame(0.0, 30_000, 0.0, 0)
        clock.frame(16.0, 30_000, 0.0, 0)
        assertEquals(4003L, clock.frame(33.0, 4000, 30.0, 1))
    }

    @Test fun unannouncedJumpsAreConfirmedAndFollowed() {
        for (offset in listOf(-800, 1000, -20_000)) {
            val shown = run(reading = { 10_000 + it.toLong() + if (it >= 4000) offset else 0 }) { _, next, previous ->
                if (offset != -20_000) assertTrue(next >= previous)
            }
            assertTrue(abs(shown - (22_000 + offset)) < 40)
        }
    }

    @Test fun pauseBufferingAndPausedSeeksHoldWithoutAccumulatingElapsedTime() {
        val clock = LyricClock(10_000)
        clock.frame(0.0, 10_000, 0.0, 0)
        clock.hold(10_380, 420.0)
        assertEquals(10_380.0, clock.displayedMs, 0.0)
        clock.hold(5000, 1000.0)
        assertEquals(5000.0, clock.displayedMs, 0.0)
        clock.restart()
        assertEquals(5000L, clock.frame(60_000.0, 5000, 1000.0, 1))
        assertEquals(5016L, clock.frame(60_016.0, 5000, 1000.0, 1))
    }

    @Test fun resumingVisibleFramesAccountsForAgeOfPlayingSample() {
        val clock = LyricClock(10_000)
        clock.frame(0.0, 10_000, 0.0, 0)
        clock.restart()
        assertEquals(40_000L, clock.frame(30_000.0, 10_000, 0.0, 0))
    }

    @Test fun outOfOrderSampleCannotReplaceNewerAnchor() {
        val clock = LyricClock(10_000)
        clock.frame(0.0, 10_000, 0.0, 0)
        clock.frame(500.0, 10_500, 500.0, 0)
        clock.frame(600.0, 80_000, 100.0, 0)
        assertEquals(10_700L, clock.frame(700.0, 10_500, 500.0, 0))
    }
}
