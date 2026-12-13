package com.utaloom.playback

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.abs

internal fun PlayerState.canUpgradeAudio(preferences: PlaybackQuality, crossfadeSeconds: Int): Boolean =
    isPlaying && !isBuffering && current != null && addonSource == null &&
        audioQuality?.source == "YouTube Music" && audioQuality.tier !in setOf(
            AudioQualityInfo.Tier.HI_RES, AudioQualityInfo.Tier.LOSSLESS, AudioQualityInfo.Tier.DOLBY_ATMOS,
        ) && durationMs - positionMs > maxOf(15_000L, crossfadeSeconds * 1000L + 5_000) &&
        preferences.quality.allowsAddons && preferences.addons.any { it.enabled }

internal suspend fun <T> AudioEngine.onPlaybackThread(task: () -> T): T = suspendCancellableCoroutine { continuation ->
    try {
        submit { if (continuation.isActive) continuation.resumeWith(runCatching(task)) }
    } catch (failure: Exception) {
        if (continuation.isActive) continuation.resumeWith(Result.failure(failure))
    }
}

/** Prepare a second, silent decoder. The original song remains audible until a seek is confirmed. */
internal suspend fun AudioEngine.prepareUpgrade(
    stream: MusicAddons.Stream, durationMs: Long, playingKbps: Int?, output: AudioOutputDevice,
    speed: Float, position: () -> Long, quality: StreamQuality = StreamQuality.AUTO,
): PlayedAudio? = withTimeoutOrNull(10_000) {
    val ready = CompletableDeferred<Boolean>()
    val aligned = CompletableDeferred<Boolean>()
    val seeking = AtomicBoolean()
    val failed = AtomicBoolean()
    val listener = object : AudioEngine.Listener {
        override fun playing() { ready.complete(true) }
        override fun timeChanged(timeMs: Long) {
            if (seeking.get() && timeMs >= 0 && abs(timeMs - position()) <= 500) aligned.complete(true)
        }
        override fun error() { failed.set(true); ready.complete(false); aligned.complete(false) }
        override fun finished() = error()
    }
    try {
        val accepted = onPlaybackThread {
            addListener(listener)
            setVolume(0)
            (output.id == null || selectAudioOutputDevice(output.id)) && load(stream.url, emptyMap(), startPaused = false)
        }
        if (!accepted || !ready.await()) return@withTimeoutOrNull null
        val seekable = onPlaybackThread {
            val toleranceMs = MusicAddons.durationToleranceSec(stream.isDolbyAtmos, upgrade = true) * 1000L
            if (failed.get() || !isSeekable || length <= 0 || abs(length - durationMs) > toleranceMs) false else {
                if (speed != 1f && !setRate(speed)) false else {
                    // Some engines deliver the seek event synchronously.
                    seeking.set(true)
                    seek(position())
                    true
                }
            }
        }
        if (!seekable || !aligned.await()) return@withTimeoutOrNull null
        onPlaybackThread {
            if (failed.get() || abs(time - position()) > 500 || abs(rate - speed) > 0.01f) return@onPlaybackThread null
            val played = playedAudio() ?: return@onPlaybackThread null
            val codec = audioCodec(played.mimeType) ?: return@onPlaybackThread null
            if (codec !in LOSSLESS_CODECS && codec !in setOf("mp3", "aac", "he-aac", "opus", "vorbis", "eac3", "eac3-joc", "ac3")) return@onPlaybackThread null
            // Never use an advertised bitrate or Atmos flag to rescue a mismatched decoder.
            val actual = stream.copy(codec = codec, bitrateKbps = played.bitrateKbps?.takeIf { it > 0 },
                isDolbyAtmos = isAtmosCodec(codec, stream.codec))
            played.takeIf { MusicAddons.worthUpgrading(actual, playingKbps) &&
                (!quality.compareSources || codec in LOSSLESS_CODECS || actual.isDolbyAtmos) }
        }
    } finally {
        // Drain any in-flight native operation before the caller releases this decoder.
        withContext(NonCancellable) { onPlaybackThread { removeListener(listener) } }
    }
}
