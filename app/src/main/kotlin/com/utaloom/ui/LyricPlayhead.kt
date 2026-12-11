package com.utaloom.ui

import androidx.compose.runtime.*
import com.utaloom.lyrics.LyricClock
import com.utaloom.playback.PlayerState

/** Full player and Dynamic Island share dated VLC readings and seek revisions. */
@Composable
internal fun lyricPlayhead(state: PlayerState): Long {
    val clock = remember(state.current?.id) { LyricClock(state.positionMs) }
    val live by rememberUpdatedState(state)
    var position by remember(state.current?.id) { mutableLongStateOf(state.positionMs) }
    LaunchedEffect(clock, state.isPlaying, state.isBuffering) {
        if (!state.isPlaying || state.isBuffering) {
            clock.hold(state.positionMs, System.nanoTime() / 1_000_000.0)
            position = state.positionMs
            return@LaunchedEffect
        }
        clock.restart()
        while (true) withFrameNanos {
            val sample = live
            position = clock.frame(System.nanoTime() / 1_000_000.0, sample.positionMs,
                sample.positionSampledAtNanos.takeIf { it > 0 }?.div(1_000_000.0) ?: Double.NaN, sample.positionRevision)
                .coerceAtLeast(0).let { if (sample.durationMs > 0) it.coerceAtMost(sample.durationMs) else it }
        }
    }
    return if (!state.isPlaying || state.isBuffering) state.positionMs else position
}
