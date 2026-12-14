package com.utaloom.lyrics

import com.utaloom.data.JsonStore
import com.utaloom.data.Paths
import com.utaloom.data.Song
import com.utaloom.data.Stores
import com.utaloom.shared.LyricLine
import com.utaloom.shared.LyricWord
import com.utaloom.shared.Lyrics
import com.utaloom.shared.parseLrc
import com.utaloom.shared.plainLyrics
import com.utaloom.kugou.KuGou
import com.utaloom.music.betterlyrics.BetterLyrics
import com.utaloom.music.lyrics.LrcRedLyricsProvider
import com.utaloom.music.lyrics.LyricsPlusProvider
import com.utaloom.music.lyrics.ZemerLyricsProvider
import com.utaloom.paxsenix.Paxsenix
import com.utaloom.innertube.YouTube
import com.utaloom.innertube.models.WatchEndpoint
import io.ktor.client.HttpClient
import io.ktor.client.engine.okhttp.OkHttp
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.parameter
import io.ktor.client.statement.bodyAsText
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import java.nio.file.Files
import java.nio.file.LinkOption
import java.util.Collections
import kotlin.math.abs

/** Keep recent songs hot without retaining an entire listening session in RAM. */
internal fun <K, V> lyricMemoryCache(): MutableMap<K, V> =
    Collections.synchronizedMap(object : LinkedHashMap<K, V>(32, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<K, V>) = size > 32
    })

object LyricsRepository {
    /** Default provider order. */
    val providers = listOf("lrc.red", "BetterLyrics", "LrcLib", "KuGou", "Paxsenix", "LyricsPlus", "Zemer", "YouTubeSubtitle", "YouTube")

    private data class CacheKey(val songId: String, val providers: List<String>)
    private data class Cached(val lyrics: Lyrics?, val createdAtNanos: Long) {
        fun fresh(now: Long) = lyrics != null || now - createdAtNanos < 60_000_000_000L
    }

    private val cache = lyricMemoryCache<CacheKey, Cached>()
    private class Lookup {
        val mutex = Mutex()
        var users = 0
    }
    private val pending = mutableMapOf<CacheKey, Lookup>()
    private val disk by lazy {
        runCatching { LyricsDiskCache(Paths.dir.resolve("lyrics-cache.json")) }
            .onFailure { System.err.println("Couldn't read lyrics cache: ${it.message}") }.getOrNull()
    }

    private val json = Json { ignoreUnknownKeys = true; isLenient = true }
    private val http by lazy { HttpClient(OkHttp) { expectSuccess = false } }

    @Serializable
    private data class LrcTrack(
        val trackName: String? = null,
        val artistName: String? = null,
        val duration: Double? = null,
        val plainLyrics: String? = null,
        val syncedLyrics: String? = null,
    )

    /** Offline reads existing cache only; a miss never opens a provider or caches another miss. */
    suspend fun get(song: Song, providers: List<String>, offlineMode: Boolean = Stores.settings.value.offlineMode): Lyrics? =
        cached(song.id, providers, offlineMode) { load(song, providers) }

    internal suspend fun cached(
        songId: String,
        providers: List<String>,
        offlineMode: Boolean = false,
        clock: () -> Long = System::nanoTime,
        loader: suspend () -> Lyrics?,
    ): Lyrics? {
        currentCoroutineContext().ensureActive()
        val key = CacheKey(songId, providers.toList())
        cache[key]?.takeIf { it.fresh(clock()) }?.let { return it.lyrics }
        val lookup = synchronized(pending) { pending.getOrPut(key, ::Lookup).also { it.users++ } }
        try {
            return lookup.mutex.withLock {
                cache[key]?.takeIf { it.fresh(clock()) }?.let { return@withLock it.lyrics }
                val persistent = if (LyricsDiskCache.validKey(songId, key.providers)) disk else null
                val saved = persistent?.get(songId, key.providers)
                if (offlineMode && saved == null) return@withLock null
                val lyrics = saved ?: loader()
                currentCoroutineContext().ensureActive()
                synchronized(pending) {
                    // A Retry during this load must not restore the invalidated result.
                    if (pending[key] === lookup) {
                        cache[key] = Cached(lyrics, clock())
                        if (saved == null && lyrics != null) persistent?.put(songId, key.providers, lyrics)
                    }
                }
                lyrics
            }
        } finally {
            // Count waiters too, including callers cancelled before they acquire the mutex.
            synchronized(pending) {
                if (--lookup.users == 0) pending.remove(key, lookup)
            }
        }
    }

    private suspend fun load(song: Song, providers: List<String>): Lyrics? {
        val title = clean(song.title)
        val artist = song.artists.joinToString()
        val dur = song.duration ?: -1
        return firstAvailable(providers) { p ->
            when (p) {
                "lrc.red" -> lrc(p, LrcRedLyricsProvider.getLyrics(title, artist, dur, song.album))
                "LrcLib" -> lrclib(song)
                "YouTube" -> youtube(song)
                "BetterLyrics" -> lrc(p, BetterLyrics.getLyrics(title, artist, dur, song.album))
                "KuGou" -> lrc(p, KuGou.getLyrics(title, artist, dur, song.album))
                "Paxsenix" -> lrc(p, Paxsenix.getLyrics(title, artist, dur, song.album))
                "LyricsPlus" -> lrc(p, LyricsPlusProvider.getLyrics(song.id, title, artist, dur, song.album))
                "Zemer" -> lrc(p, ZemerLyricsProvider.getLyrics(song.id))
                "YouTubeSubtitle" -> lrc("YouTube subtitles", YouTube.transcript(song.id))
                else -> null
            }
        }
    }

    internal suspend fun firstAvailable(
        providers: List<String>,
        timeoutMillis: Long = 15_000,
        fetch: suspend (String) -> Lyrics?,
    ): Lyrics? {
        for (provider in providers) {
            currentCoroutineContext().ensureActive()
            val result = try {
                withTimeoutOrNull(timeoutMillis) { fetch(provider).also { currentCoroutineContext().ensureActive() } }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                null
            }
            currentCoroutineContext().ensureActive()
            if (result != null) return result
        }
        return null
    }

    internal fun lrc(provider: String, r: Result<String>): Lyrics? =
        r.cancellableValue()?.takeIf { it.isNotBlank() }?.let { parseLrc(provider, it) }?.takeIf { it.lines.any { line -> line.text.isNotBlank() } }

    private fun <T> Result<T>.cancellableValue(): T? {
        exceptionOrNull()?.let { if (it is CancellationException) throw it }
        return getOrNull()
    }

    fun invalidate(id: String) {
        synchronized(pending) {
            cache.keys.removeIf { it.songId == id }
            pending.keys.removeIf { it.songId == id }
            disk?.invalidate(id)
        }
    }

    private val noise = Regex(
        """\s*[(\[](?=[^)\]]*(official|video|audio|lyric|visualizer|remaster|feat\.|ft\.))[^)\]]*[)\]]""",
        RegexOption.IGNORE_CASE,
    )

    private fun clean(t: String) = t.replace(noise, "").trim()

    internal suspend fun lrclib(
        song: Song,
        request: suspend (List<Pair<String, String>>) -> String = { params ->
            http.get("https://lrclib.net/api/search") {
                header("User-Agent", "Utaloom (https://github.com/cabrata/utaloom)")
                params.forEach { (k, v) -> parameter(k, v) }
            }.bodyAsText()
        },
    ): Lyrics? {
        val title = clean(song.title)
        val artist = song.artists.firstOrNull().orEmpty()
        suspend fun search(vararg params: Pair<String, String>): List<LrcTrack> {
            currentCoroutineContext().ensureActive()
            return try {
                json.decodeFromString<List<LrcTrack>>(request(params.toList())).also { currentCoroutineContext().ensureActive() }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                emptyList()
            }.filter { !it.syncedLyrics.isNullOrBlank() || !it.plainLyrics.isNullOrBlank() }
        }

        val tracks = search("track_name" to title, "artist_name" to artist).ifEmpty { search("q" to "$artist $title") }
        val dur = song.duration ?: -1
        val best = tracks
            .sortedWith(compareBy<LrcTrack>({ if (dur > 0) abs((it.duration ?: 0.0) - dur) else 0.0 }, { if (it.syncedLyrics != null) 0 else 1 }))
            .firstOrNull { dur <= 0 || abs((it.duration ?: dur.toDouble()) - dur) <= 5 }
            ?: return null
        return best.syncedLyrics?.takeIf { it.isNotBlank() }?.let { parseLrc("LrcLib", it) }
            ?: best.plainLyrics?.takeIf { it.isNotBlank() }?.let { plainLyrics("LrcLib", it) }
    }

    private suspend fun youtube(song: Song): Lyrics? {
        val next = YouTube.next(WatchEndpoint(videoId = song.id)).cancellableValue() ?: return null
        currentCoroutineContext().ensureActive()
        val text = YouTube.lyrics(next.lyricsEndpoint ?: return null).cancellableValue()?.takeIf { it.isNotBlank() } ?: return null
        return plainLyrics("YouTube Music", text)
    }
}

/** Positive results only. Song IDs and provider names remain JSON data, never file paths. */
internal class LyricsDiskCache(file: File) {
    @Serializable
    private data class Word(val text: String, val startMs: Long, val endMs: Long)
    @Serializable
    private data class Line(val timeMs: Long, val text: String, val words: List<Word>, val background: Boolean, val agent: String?)
    @Serializable
    private data class Entry(val songId: String, val providers: List<String>, val source: String, val synced: Boolean, val lines: List<Line>, val plain: String) {
        fun valid() = validKey(songId, providers) && providers.any { sourceName(it) == source } &&
            plain.length <= 128_000 && lines.size in 1..2_000 && lines.any { it.text.isNotBlank() } &&
            lines.zipWithNext().all { (a, b) -> a.timeMs <= b.timeMs } &&
            lines.sumOf { it.text.length + it.words.sumOf { word -> word.text.length } } <= 128_000 &&
            lines.sumOf { it.words.size } <= 10_000 && lines.all { line ->
                line.timeMs >= 0 && (line.agent == null || line.agent.length <= 64) &&
                    line.words.all { it.startMs >= 0 && it.endMs >= it.startMs }
            }

        fun lyrics() = Lyrics(source, synced, lines.map { line ->
            LyricLine(line.timeMs, line.text, line.words.map { LyricWord(it.text, it.startMs, it.endMs) }, line.background, line.agent)
        }, plain)
    }
    @Serializable
    private data class State(val entries: List<Entry> = emptyList())

    private val store: JsonStore<State>

    init {
        require(file.name == "lyrics-cache.json" && !Files.isSymbolicLink(file.toPath()) &&
            !Files.isSymbolicLink(File(file.parentFile, "${file.name}.tmp").toPath()) &&
            (!file.exists() || (Files.isRegularFile(file.toPath(), LinkOption.NOFOLLOW_LINKS) && file.length() <= 64L * 1024 * 1024))) { "Invalid lyrics cache file" }
        store = JsonStore(file, ::State, State.serializer())
    }

    fun get(songId: String, providers: List<String>): Lyrics? = store.value.entries.lastOrNull {
        it.songId == songId && it.providers == providers && it.valid()
    }?.lyrics()

    fun put(songId: String, providers: List<String>, lyrics: Lyrics) {
        val entry = Entry(songId, providers.toList(), lyrics.provider, lyrics.synced, lyrics.lines.map { line ->
            Line(line.timeMs, line.text, line.words.map { Word(it.text, it.startMs, it.endMs) }, line.background, line.agent)
        }, lyrics.plain)
        if (!entry.valid()) return
        // ponytail: latest 200 positive lookups, whole-file JsonStore. Use SQLite if cache size grows.
        store.update { state -> State((state.entries.filter { it.valid() && !(it.songId == songId && it.providers == providers) } + entry).takeLast(200)) }
        flush()
    }

    fun invalidate(songId: String) {
        store.update { state -> state.copy(entries = state.entries.filterNot { it.songId == songId }) }
        flush()
    }

    private fun flush() {
        runCatching { store.flush() }.onFailure { System.err.println("Couldn't save lyrics cache: ${it.message}") }
    }

    companion object {
        fun validKey(songId: String, providers: List<String>) = songId.isNotBlank() && songId.length <= 256 &&
            songId.none { it.isISOControl() } && providers.isNotEmpty() && providers.size <= LyricsRepository.providers.size &&
            providers.distinct().size == providers.size && providers.all { it in LyricsRepository.providers }

        private fun sourceName(provider: String) = when (provider) {
            "YouTube" -> "YouTube Music"
            "YouTubeSubtitle" -> "YouTube subtitles"
            else -> provider
        }
    }
}
