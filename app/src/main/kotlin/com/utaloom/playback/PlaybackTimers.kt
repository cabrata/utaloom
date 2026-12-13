package com.utaloom.playback

import java.time.LocalDate
import java.time.LocalDateTime

/** Return the date on which this window began, including after midnight. */
internal fun sleepWindowDate(now: LocalDateTime, start: Int, end: Int): LocalDate? {
    if (start !in 0..1439 || end !in 0..1439 || start == end) return null
    val minute = now.hour * 60 + now.minute
    val today = now.toLocalDate()
    return when {
        start < end -> today.takeIf { minute in start until end }
        minute >= start -> today
        minute < end -> today.minusDays(1)
        else -> null
    }
}

/** Ticked on the player's control loop. Never run recovery from a native callback. */
internal class BufferWatch {
    private var generation = -1L
    private var start = 0L
    private var addon = false

    fun expired(active: Long, isAddon: Boolean, nanos: Long): Boolean {
        if (generation != active || addon != isAddon) {
            generation = active
            start = nanos
            addon = isAddon
        }
        return active >= 0 && nanos - start >= if (isAddon) 5_000_000_000L else 15_000_000_000L
    }
}
