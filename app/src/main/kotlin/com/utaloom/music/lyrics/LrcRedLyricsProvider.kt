package com.utaloom.music.lyrics

import com.utaloom.music.betterlyrics.TTMLParser
import io.ktor.client.HttpClient
import io.ktor.client.engine.okhttp.OkHttp
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.parameter
import io.ktor.client.statement.bodyAsText
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.text.Normalizer
import java.util.Locale
import kotlin.math.abs

/** lrc.red's search and ISRC-addressed TTML API, matching the Android provider. */
object LrcRedLyricsProvider {
    const val name = "lrc.red"

    private val client by lazy {
        HttpClient(OkHttp) {
            expectSuccess = true
            install(HttpTimeout) {
                requestTimeoutMillis = 15_000
                connectTimeoutMillis = 10_000
                socketTimeoutMillis = 15_000
            }
        }
    }
    private val json = Json { ignoreUnknownKeys = true }
    private val marks = Regex("\\p{M}+")
    private val separators = Regex("[^\\p{L}\\p{N}]+")
    private val isrcPattern = Regex("[A-Za-z0-9]{12}")

    @Serializable
    private data class SearchResponse(val hits: List<Hit>)

    @Serializable
    private data class Hit(
        val isrc: String,
        val title: String,
        val artist: String,
        val album: String? = null,
        val duration: Double? = null,
    )

    suspend fun getLyrics(title: String, artist: String, duration: Int, album: String?): Result<String> =
        getLyrics(title, artist, duration, album) { path, query ->
            client.get("https://lrc.red$path") {
                header("User-Agent", "Utaloom (https://github.com/cabrata/utaloom; admin@caliphdev.com)")
                query?.let { parameter("q", it) }
            }.bodyAsText()
        }

    internal suspend fun getLyrics(
        title: String,
        artist: String,
        duration: Int,
        album: String?,
        fetch: suspend (path: String, query: String?) -> String,
    ): Result<String> {
        return try {
            currentCoroutineContext().ensureActive()
            require(normalize(title).isNotEmpty() && normalize(artist).isNotEmpty()) { "Missing title or artist" }
            val hits = candidates(fetch("/search.json", "$title $artist"), title, artist, duration, album)
            check(hits.isNotEmpty()) { "No matching lrc.red track" }
            var lastFailure: Exception? = null
            // ponytail: first search page, three candidates max. Add pagination only if real lookups need it.
            for (isrc in hits.take(3)) {
                try {
                    currentCoroutineContext().ensureActive()
                    val lyrics = parseLyrics(fetch("/s/$isrc.ttml", null))
                    currentCoroutineContext().ensureActive()
                    return Result.success(lyrics)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    lastFailure = e
                }
            }
            Result.failure(IllegalStateException("No lrc.red lyrics", lastFailure))
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    internal fun candidates(response: String, title: String, artist: String, duration: Int, album: String?): List<String> {
        val normalizedTitle = normalize(title)
        val normalizedArtist = normalize(artist)
        require(normalizedTitle.isNotEmpty() && normalizedArtist.isNotEmpty()) { "Missing title or artist" }
        val normalizedAlbum = album?.let(::normalize)?.takeIf { it.isNotEmpty() }
        fun difference(hit: Hit): Double =
            if (duration > 0 && hit.duration != null) abs(hit.duration - duration) else Double.POSITIVE_INFINITY
        return json.decodeFromString<SearchResponse>(response).hits.filter {
            isrcPattern.matches(it.isrc) && normalize(it.title) == normalizedTitle && normalize(it.artist) == normalizedArtist &&
                (it.duration == null || (it.duration.isFinite() && it.duration > 0 && (duration <= 0 || difference(it) <= 10)))
        }.sortedWith(compareBy<Hit>(
            { normalizedAlbum == null || it.album?.let(::normalize) != normalizedAlbum },
            { difference(it) },
        )).distinctBy { it.isrc }.map { it.isrc }
    }

    internal fun parseLyrics(ttml: String): String {
        // Reject declarations before the shared XML parser can expand entities from an untrusted response.
        require(!ttml.contains("<!DOCTYPE", ignoreCase = true) && !ttml.contains("<!ENTITY", ignoreCase = true)) { "Invalid lrc.red TTML" }
        val lines = TTMLParser.parseTTML(ttml)
        check(lines.isNotEmpty()) { "No lrc.red lyrics" }
        return TTMLParser.toLRC(lines).also { check(it.isNotBlank()) { "No lrc.red lyrics" } }
    }

    private fun normalize(value: String): String = Normalizer.normalize(value, Normalizer.Form.NFKD)
        .replace(marks, "").lowercase(Locale.ROOT).replace(separators, " ").trim()
}
