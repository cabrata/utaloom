package com.utaloom.playback

import com.utaloom.data.Song
import com.utaloom.data.Stores
import kotlinx.coroutines.*

/** An isolated VLC player keeps preview clips out of the queue, listening history and scrobbles. */
internal suspend fun previewEncore(song: Song, offline: Boolean) = withContext(Dispatchers.IO) {
    val local = Downloads.downloadedFile(song.id) ?: streamCache.lookup(song.id, cacheOwner(Stores.settings.value),
        PlaybackQuality(Stores.settings.value).quality.youtube.name, offline)?.first
    if (offline && local == null) return@withContext
    val start = async {
        if (offline) EncoreBestPart.fallbackMs((song.duration ?: 0) * 1000L)
        else withTimeoutOrNull(3000) { EncoreBestPart.startFor(song.id) }
            ?: EncoreBestPart.fallbackMs((song.duration ?: 0) * 1000L)
    }
    val remote = if (local == null) StreamResolver.resolve(song.id, allowBoundedRange = false) else null
    ensureActive()
    val engine = createAudioEngine(0)
    val ready = CompletableDeferred<Boolean>()
    val listener = object : AudioEngine.Listener {
        override fun playing() { ready.complete(true) }
        override fun error() { ready.complete(false) }
    }
    try {
        engine.addListener(listener)
        engine.setVolume(0)
        Player.state.value.audioOutput.id?.let { engine.selectAudioOutputDevice(it) }
        if (!engine.load(local?.absolutePath ?: requireNotNull(remote).audioUrl, remote?.headers.orEmpty(), false)) return@withContext
        if (!withTimeout(6000) { ready.await() }) return@withContext
        val offset = start.await().coerceAtMost((engine.length - 12_000L).coerceAtLeast(0))
        if (engine.isSeekable) engine.seek(offset)
        repeat(100) { step ->
            ensureActive()
            if (Player.state.value.isPlaying || Player.remoteControlled || Player.hooks != null ||
                !offline && Stores.settings.value.offlineMode) return@withContext
            val fade = minOf(step, 99 - step, 8) / 8.0
            engine.setVolume((Player.state.value.volume.coerceIn(0, 100) * 0.75 * fade).toInt())
            delay(100)
        }
    } finally {
        engine.removeListener(listener)
        engine.release()
    }
}
