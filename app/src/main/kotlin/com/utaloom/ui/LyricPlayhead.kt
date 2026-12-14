package com.utaloom.ui

import androidx.compose.runtime.*
import com.utaloom.lyrics.LyricClock
import com.utaloom.playback.PlayerState
import com.utaloom.shared.Lyrics
import kotlinx.coroutines.delay

/** Full player and Dynamic Island share dated VLC readings and seek revisions. */
@Composable
internal fun rememberLyricPlayhead(state: PlayerState, lineOnly: Boolean = false): State<Long> {
    val clock = remember(state.current?.id) { LyricClock(state.positionMs) }
    val live by rememberUpdatedState(state)
    val position = remember(clock) { mutableLongStateOf(state.positionMs) }
    val running = state.isPlaying && !state.isBuffering && LocalPlayerVisible.current
    LaunchedEffect(clock, running, lineOnly) {
        if (!running) {
            clock.hold(state.positionMs, System.nanoTime() / 1_000_000.0)
            position.longValue = state.positionMs
            return@LaunchedEffect
        }
        clock.restart()
        while (true) {
            if (!lineOnly) withFrameNanos { }
            val sample = live
            position.longValue = clock.frame(System.nanoTime() / 1_000_000.0, sample.positionMs,
                sample.positionSampledAtNanos.takeIf { it > 0 }?.div(1_000_000.0) ?: Double.NaN, sample.positionRevision)
                .coerceAtLeast(0).let { if (sample.durationMs > 0) it.coerceAtMost(sample.durationMs) else it }
            if (lineOnly) delay(50)
        }
    }
    return if (running) position else rememberUpdatedState(state.positionMs)
}

internal fun Lyrics.currentLine(positionMs: Long): String? =
    lines.getOrNull(currentIndex(positionMs))?.text?.trim()?.takeIf(String::isNotEmpty)

/** Single-line previews need a new composition only when the displayed line changes. */
@Composable
internal fun currentLyricText(lyrics: Lyrics, state: PlayerState, offset: Long): String? {
    val playhead = rememberLyricPlayhead(state, lineOnly = true)
    val line by remember(lyrics, playhead, offset) {
        derivedStateOf { lyrics.currentLine((playhead.value + offset).coerceAtLeast(0)) }
    }
    return line
}
