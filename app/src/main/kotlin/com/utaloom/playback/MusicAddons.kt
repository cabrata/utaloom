package com.utaloom.playback

import com.utaloom.data.Stores
import com.utaloom.innertube.YouTube
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonPrimitive
import okhttp3.Call
import okhttp3.Callback
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import java.io.IOException
import java.text.Normalizer
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import kotlin.math.abs

@Serializable
data class MusicAddon(
    val url: String,
    val name: String,
    val enabled: Boolean = true,
    val params: Map<String, String> = emptyMap(),
    val version: String = "",
    val qualities: List<Quality> = emptyList(),
    val downloadsAllowed: Boolean = true,
) {
    @Serializable
    data class Quality(val value: String, val label: String)

    val quality: String? get() = params[MusicAddons.QUALITY]
}

class AddonAuthRequiredException : Exception("This add-on only accepts the BitChord app")

/**
 * Client for BitChord-compatible music add-ons: plain HTTPS servers answering
 * `/manifest.json`, `/search?q=` and `/stream/{id}` with JSON. Port of the Android client.
 */
object MusicAddons {
    data class Stream(
        val url: String,
        val label: String,
        val source: String,
        val codec: String? = null,
        val bitDepth: Int? = null,
        val sampleRateHz: Int? = null,
        val bitrateKbps: Int? = null,
        val quality: String? = null,
        /** Provider metadata, not proof of spatial playback on the selected output. */
        val isDolbyAtmos: Boolean = false,
        val manifestMimeType: String? = null,
        val channels: Int? = null,
    )

    @Serializable
    internal data class Track(
        val id: String = "",
        val title: String = "",
        val artist: String = "",
        val duration: Double? = null,
        val streamURL: String? = null,
        val channels: Double? = null,
        @SerialName("channelCount") val channelCount: Double? = null,
        val audioQuality: String? = null,
        val audioMode: String? = null,
        val audioModes: List<String> = emptyList(),
        val format: String? = null,
        val atmos: Boolean? = null,
    ) {
        val isDolbyAtmos: Boolean
            get() {
                val codec = audioCodec(format)?.takeIf { it in AUDIO_CODECS }
                if (codec == "eac3-joc") return true
                if (atmos == false || (codec != null && codec != "eac3")) return false
                // BitChord lists the base E-AC-3 format in search and the JOC codec in /stream.
                return (codec == null && atmos == true) ||
                    ATMOS_HINT.containsMatchIn("$audioQuality $audioMode ${audioModes.joinToString(" ")} $format")
            }
    }

    @Serializable
    private data class SearchResponse(val tracks: List<Track> = emptyList())

    @Serializable
    internal data class StreamResponse(
        val url: String? = null,
        val codec: String? = null,
        val fileCodec: String? = null,
        val container: String? = null,
        val containerFormat: String? = null,
        val manifest: String? = null,
        val mediaType: String? = null,
        val mimeType: String? = null,
        val encrypted: JsonElement? = null,
        val sampleRate: Double? = null,
        val bitrate: Double? = null,
        val channels: Double? = null,
        @SerialName("channelCount") val channelCount: Double? = null,
        val format: String? = null,
        val quality: String? = null,
        val streamQuality: String? = null,
        val audioQuality: String? = null,
        val bitDepth: Double? = null,
        val audioMode: String? = null,
        val audioModes: List<String> = emptyList(),
        val atmos: Boolean? = null,
        val error: String? = null,
    )

    @Serializable
    private data class Manifest(
        val id: String = "",
        val name: String = "",
        val version: String = "",
        val allowDownloads: JsonPrimitive? = null,
        val bitchordAuth: JsonPrimitive? = null,
        val settings: List<Setting> = emptyList(),
    )

    @Serializable
    private data class Setting(
        val key: String = "",
        @SerialName("default") val defaultValue: JsonPrimitive? = null,
        val options: List<Option> = emptyList(),
    )

    @Serializable
    private data class Option(val value: JsonPrimitive? = null, val label: String = "")

    const val QUALITY = "quality"
    private const val ATMOS = "atmos"
    private const val MAX_STREAM_ATTEMPTS = 3
    private val ATMOS_HINT = Regex("atmos|eac3[_-]?joc|ec3[_-]?joc", RegexOption.IGNORE_CASE)
    private val HI_RES_HINT = Regex("hi[-_ ]?res|24[-_ ]?bit", RegexOption.IGNORE_CASE)
    private val LOSSLESS_HINT = Regex("lossless|hi[-_ ]?res", RegexOption.IGNORE_CASE)
    private val KHZ_LABEL = Regex("([\\d.]+)\\s*kHz", RegexOption.IGNORE_CASE)
    private val BIT_DEPTH_LABEL = Regex("(\\d{1,2})\\s*-?\\s*bit", RegexOption.IGNORE_CASE)
    private val KBPS_LABEL = Regex("(\\d{2,5})\\s*kbps", RegexOption.IGNORE_CASE)
    private val CHANNELS_LABEL = Regex("(?:^|[^\\d.])(\\d{1,2})\\s*(?:ch|channels?)\\b", RegexOption.IGNORE_CASE)
    private val AUDIO_CODECS = setOf("flac", "alac", "wav", "pcm", "ape", "aiff", "mp3", "aac", "he-aac", "opus", "vorbis", "eac3", "eac3-joc", "ac3")
    private val MANIFEST_TYPES = mapOf(
        "dash" to "application/dash+xml", "mpd" to "application/dash+xml", "application/dash+xml" to "application/dash+xml",
        "hls" to "application/x-mpegURL", "m3u8" to "application/x-mpegURL",
        "application/x-mpegurl" to "application/x-mpegURL", "application/vnd.apple.mpegurl" to "application/x-mpegURL",
    )

    private const val HIT_TTL_MS = 5 * 60_000L
    private const val MISS_TTL_MS = 10 * 60_000L
    private val COMBINING_MARKS = Regex("\\p{Mn}+")
    private val FEATURING = Regex("\\s[(\\[]?(feat|ft|featuring)\\b.*", RegexOption.IGNORE_CASE)
    private val WORD_SPLIT = Regex("[^\\p{L}\\p{N}]+")

    // ponytail: a fixed English word list decides "same recording"; port BitChord's
    // TrackMatcher if wrong versions slip through in other languages.
    private val VERSION_WORDS = setOf(
        "live", "remix", "instrumental", "acoustic", "karaoke", "demo", "edit", "cover",
        "sped", "slowed", "nightcore", "reverb", "mix", "unplugged", "orchestral",
    )

    private val json = Json {
        ignoreUnknownKeys = true
        isLenient = true
        coerceInputValues = true
        explicitNulls = false
    }

    private val baseClient = OkHttpClient.Builder().callTimeout(10, TimeUnit.SECONDS).build()

    private data class RequestKey(val songId: String, val atmos: Boolean, val forDownload: Boolean, val quality: StreamQuality)
    private class Result(val stream: Stream?, val expiresAt: Long, val key: List<MusicAddon>)
    private val results = ConcurrentHashMap<RequestKey, Result>()

    /** The add-on root for whatever link the user pasted, or null when it is not an HTTPS address. */
    internal fun normalizeUrl(raw: String): String? {
        val base = raw.trim().removeSuffix("/").removeSuffix("/manifest.json").removeSuffix("/")
        return base.takeIf { it.toHttpUrlOrNull()?.isHttps == true }
    }

    /** Reads the manifest behind [rawUrl] and returns the add-on ready to be stored. */
    suspend fun add(rawUrl: String): MusicAddon = withContext(Dispatchers.IO) {
        val base = normalizeUrl(rawUrl) ?: throw IOException("Not an HTTPS add-on address")
        fromManifest(base, previous = null)
    }

    /** Re-reads the manifest and runs a search. Returns [addon] refreshed, or throws what went wrong. */
    suspend fun check(addon: MusicAddon): MusicAddon = withContext(Dispatchers.IO) {
        val refreshed = fromManifest(addon.url, previous = addon)
        get<SearchResponse>(refreshed.url, listOf("search"), refreshed.params + ("q" to "test"))
        refreshed
    }

    private suspend fun fromManifest(base: String, previous: MusicAddon?): MusicAddon {
        val manifest = get<Manifest>(base, listOf("manifest.json"), emptyMap())
        if (manifest.id.isBlank()) throw IOException("Add-on manifest has no id")
        // BitChord-signed tokens cannot be produced outside the BitChord app.
        if (manifest.bitchordAuth?.content?.lowercase() in setOf("true", "1")) throw AddonAuthRequiredException()

        val params = manifest.settings
            .filter { it.key.isNotBlank() && it.defaultValue != null && it.defaultValue !is JsonNull }
            .associate { it.key to it.defaultValue!!.content }
            .toMutableMap()
        val qualities = manifest.settings.firstOrNull { it.key == QUALITY }?.options.orEmpty().mapNotNull { option ->
            option.value?.takeUnless { it is JsonNull }?.content?.takeIf { it.isNotBlank() }
                ?.let { MusicAddon.Quality(it, option.label.ifBlank { it }) }
        }.distinctBy { it.value }
        params[QUALITY] = requestedQuality(qualities, previous?.quality, params[QUALITY])

        return MusicAddon(
            url = base,
            name = manifest.name.ifBlank { base.toHttpUrl().host },
            enabled = previous?.enabled ?: true,
            params = params,
            version = manifest.version,
            qualities = qualities,
            downloadsAllowed = manifest.allowDownloads?.content?.lowercase() !in setOf("0", "false"),
        )
    }

    internal fun requestedQuality(qualities: List<MusicAddon.Quality>, previous: String?, default: String?): String {
        fun supported(value: String?) = value?.takeIf { it.isNotBlank() && (qualities.isEmpty() || qualities.any { quality -> quality.value == it }) }
        return supported(previous)
            ?: qualities.firstOrNull { "lossless" in it.value.lowercase() }?.value
            ?: supported(default)
            ?: qualities.firstOrNull()?.value
            ?: "LOSSLESS"
    }

    /** Only request a Hi-Res value the server advertises. Keep explicit lower quality limits intact. */
    internal fun hiResRequest(addon: MusicAddon): MusicAddon {
        if (qualityCeiling(addon) < 2) return addon
        val choice = addon.qualities.firstOrNull { HI_RES_HINT.containsMatchIn("${it.value} ${it.label}") }
            ?: return addon
        return addon.copy(params = addon.params + (QUALITY to choice.value))
    }

    // A quality label alone cannot turn a lossy stream into a lossless one. Ties retain source order.
    private val formatOrder = compareBy<Stream>(
        { it.isDolbyAtmos },
        { it.codec == "eac3-joc" },
        { it.codec in LOSSLESS_CODECS },
        { it.bitDepth ?: 0 },
        { it.sampleRateHz ?: 0 },
        { it.bitrateKbps ?: 0 },
    )

    internal suspend fun chooseSource(
        enabled: List<MusicAddon>,
        quality: StreamQuality,
        compareAll: Boolean = quality.compareSources,
        fetch: suspend (MusicAddon) -> Stream?,
    ): Stream? {
        if (!quality.allowsAddons) return null
        suspend fun request(addon: MusicAddon): Stream? = try {
            fetch(if (quality == StreamQuality.HI_RES) hiResRequest(addon) else addon)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            // Upstream exceptions may contain private URLs.
            System.err.println("[W] Add-on ${addon.name} unavailable")
            null
        }
        if (!compareAll) return enabled.firstNotNullOfOrNull { request(it) }
        // A slower Atmos/Hi-Res provider can beat the first response.
        return coroutineScope {
            enabled.map { addon -> async { withTimeoutOrNull(8_000) { request(addon) } } }
                .awaitAll().filterNotNull().maxWithOrNull(formatOrder)
        }
    }

    internal fun worthUpgrading(stream: Stream, playingKbps: Int?): Boolean =
        stream.isDolbyAtmos || stream.codec in LOSSLESS_CODECS ||
            (playingKbps != null && playingKbps > 0 && (stream.bitrateKbps ?: 0) - playingKbps >= 96)

    internal suspend fun resolveUpgrade(
        preferences: PlaybackQuality, title: String, artists: List<String>, durationSec: Int, playingKbps: Int?,
    ): Stream? = withContext(Dispatchers.IO) {
        if (Stores.settings.value.offlineMode || durationSec <= 0) return@withContext null
        chooseSource(preferences.addons.filter { it.enabled }, preferences.quality, compareAll = true) { addon ->
            resolveFrom(addon, title, artists, durationSec, preferences.atmos, false, preferences.quality,
                upgrade = true, playingKbps = playingKbps)
        }
    }

    /** Cache both hits and misses by song, source configuration, format preference and use. */
    suspend fun resolve(
        songId: String,
        addons: List<MusicAddon>,
        title: String,
        artists: List<String>,
        durationSec: Int?,
        atmos: Boolean = Stores.settings.value.preferDolbyAtmos,
        forDownload: Boolean = false,
        quality: StreamQuality = StreamQuality.AUTO,
    ): Stream? {
        if (Stores.settings.value.offlineMode || !quality.allowsAddons) return null
        val enabled = addons.filter { it.enabled && (!forDownload || it.downloadsAllowed) }
        if (enabled.isEmpty()) return null
        val key = RequestKey(songId, atmos, forDownload, quality)
        val now = System.currentTimeMillis()
        results[key]?.takeIf { it.expiresAt > now && it.key == enabled }?.let { return it.stream }
        val stream = withContext(Dispatchers.IO) {
            chooseSource(enabled, quality) { addon ->
                resolveFrom(addon, title, artists, durationSec, atmos, forDownload, quality)
            }
        }
        if (Stores.settings.value.offlineMode) return null
        results[key] = Result(stream, System.currentTimeMillis() + if (stream != null) HIT_TTL_MS else MISS_TTL_MS, enabled)
        return stream
    }

    /** After a playback error on an add-on stream: remember a miss so the retry plays from YouTube. */
    fun markFailed(songId: String) {
        results.replaceAll { key, result ->
            if (key.songId == songId && !key.forDownload) Result(null, System.currentTimeMillis() + MISS_TTL_MS, result.key) else result
        }
    }

    private suspend fun resolveFrom(
        addon: MusicAddon,
        title: String,
        artists: List<String>,
        durationSec: Int?,
        atmos: Boolean,
        forDownload: Boolean,
        quality: StreamQuality,
        upgrade: Boolean = false,
        playingKbps: Int? = null,
    ): Stream? {
        val params = requestParams(addon, atmos)
        val searchParams = params + buildMap {
            put("q", searchQuery(title, artists))
            title.trim().takeIf { it.isNotEmpty() }?.let { put("title", it) }
            artists.firstOrNull()?.trim()?.takeIf { it.isNotEmpty() }?.let { put("artist", it) }
        }
        val tracks = get<SearchResponse>(addon.url, listOf("search"), searchParams).tracks
        return selectStream(addon, tracks, title, artists, durationSec, atmos, forDownload, quality, upgrade, playingKbps) { match ->
            get<StreamResponse>(addon.url, listOf("stream", match.id), params)
        }
    }

    internal suspend fun selectStream(
        addon: MusicAddon,
        tracks: List<Track>,
        title: String,
        artists: List<String>,
        durationSec: Int?,
        atmos: Boolean,
        forDownload: Boolean = false,
        quality: StreamQuality = StreamQuality.AUTO,
        upgrade: Boolean = false,
        playingKbps: Int? = null,
        fetch: suspend (Track) -> StreamResponse?,
    ): Stream? {
        val ceiling = qualityCeiling(addon)
        for (match in streamCandidates(tracks, title, artists, durationSec, atmos, ceiling, upgrade)) {
            val stream = try {
                fetch(match)
            } catch (e: CancellationException) {
                throw e
            } catch (_: SerializationException) {
                continue
            } catch (_: Exception) {
                null
            }
            if (qualityRank("${stream?.quality} ${stream?.streamQuality} ${stream?.audioQuality} ${stream?.format}") > ceiling) continue
            val candidate = buildStream(addon, match, stream, atmos, forDownload) ?: continue
            if (!qualityAllowed(candidate, ceiling)) continue
            if (upgrade && !worthUpgrading(candidate, playingKbps)) continue
            if (quality.compareSources && !candidate.isDolbyAtmos && candidate.codec !in LOSSLESS_CODECS) continue
            if (forDownload && quality == StreamQuality.HI_RES && candidate.codec != "flac") continue
            return candidate
        }
        return null
    }

    internal fun streamCandidates(
        tracks: List<Track>, title: String, artists: List<String>, durationSec: Int?, atmos: Boolean,
        qualityCeiling: Int = 2, upgrade: Boolean = false,
    ): List<Track> {
        val (immersive, stereo) = pickMatches(tracks, title, artists, durationSec, upgrade)
            .filter { qualityRank(it) <= qualityCeiling }
            .partition { it.isDolbyAtmos }
        val preferred = if (atmos && qualityCeiling >= 1) immersive.take(2) else emptyList()
        return (preferred + stereo.sortedByDescending(::qualityRank)).take(MAX_STREAM_ATTEMPTS)
    }

    private fun qualityRank(track: Track): Int = qualityRank("${track.audioQuality} ${track.format}")

    private fun qualityRank(value: String): Int = when {
        HI_RES_HINT.containsMatchIn(value) -> 2
        LOSSLESS_HINT.containsMatchIn(value) || value.contains("high", ignoreCase = true) -> 1
        else -> 0
    }

    /** Check response metadata too: an UNKNOWN search row can still return hi-res audio. */
    internal fun qualityAllowed(stream: Stream, ceiling: Int): Boolean {
        val rank = when {
            (stream.bitDepth ?: 0) > 16 || (stream.sampleRateHz ?: 0) > 48_000 -> 2
            stream.isDolbyAtmos || (stream.bitrateKbps ?: 0) >= 256 || stream.codec in LOSSLESS_CODECS -> 1
            else -> 0
        }
        return maxOf(rank, qualityRank(stream.quality.orEmpty())) <= ceiling
    }

    internal fun qualityCeiling(addon: MusicAddon): Int {
        fun ceiling(value: String): Int? = when {
            "lossless" in value || HI_RES_HINT.containsMatchIn(value) -> 2
            listOf("high", "medium", "normal", "standard").any { it in value } -> 1
            listOf("low", "basic", "economy").any { it in value } -> 0
            else -> null
        }
        return ceiling(addon.quality?.lowercase().orEmpty())
            ?: ceiling(addon.qualities.firstOrNull { it.value == addon.quality }?.label?.lowercase().orEmpty())
            ?: 2
    }

    /** Metadata is reported by the server; a quality label alone cannot establish a codec. */
    internal fun buildStream(
        addon: MusicAddon,
        match: Track,
        stream: StreamResponse?,
        atmos: Boolean = true,
        forDownload: Boolean = false,
    ): Stream? {
        if (forDownload && !addon.downloadsAllowed || isEncrypted(stream?.encrypted)) return null
        if (!stream?.error.isNullOrBlank() && stream.url.isNullOrBlank()) return null
        // HTTPS only: libVLC also opens file://, inline playlists and local paths.
        val url = (stream?.url?.takeIf { it.isNotBlank() } ?: match.streamURL)
            ?.takeIf { it.toHttpUrlOrNull()?.isHttps == true } ?: return null
        val manifestFields = listOf(stream?.manifest, stream?.mediaType)
        if (manifestFields.any { raw -> !raw.isNullOrBlank() && !raw.trim().equals("none", true) && raw.trim().lowercase() !in MANIFEST_TYPES }) return null
        val manifestMimeType = (manifestFields + listOf(stream?.mimeType?.substringBefore(';'), stream?.format, match.format))
            .firstNotNullOfOrNull { raw -> raw?.trim()?.lowercase()?.let(MANIFEST_TYPES::get) }
            ?: url.toHttpUrl().pathSegments.last().substringAfterLast('.', "").lowercase().let(MANIFEST_TYPES::get)
        // The downloader writes one response body; a playlist would not be an offline audio file.
        if (forDownload && manifestMimeType != null) return null

        val qualityText = if (stream != null) {
            "${stream.quality.orEmpty()} ${stream.streamQuality.orEmpty()} ${stream.audioQuality.orEmpty()} ${stream.format.orEmpty()}"
        } else {
            "${match.audioQuality.orEmpty()} ${match.format.orEmpty()}"
        }
        val codec = listOf(
            stream?.codec, stream?.fileCodec, stream?.container, stream?.containerFormat,
            stream?.mimeType, stream?.format, match.format,
            url.toHttpUrl().pathSegments.last().substringAfterLast('.', "").takeIf { manifestMimeType == null },
        ).firstNotNullOfOrNull { raw -> audioCodec(raw)?.takeIf { it in AUDIO_CODECS } }
        val reportedAtmos = codec == "eac3-joc" || (codec == null && stream?.atmos != false && (
            stream?.atmos == true || match.isDolbyAtmos || ATMOS_HINT.containsMatchIn(
                "$qualityText ${stream?.audioMode.orEmpty()} ${stream?.audioModes?.joinToString(" ").orEmpty()}",
            )
        ))
        if (reportedAtmos && !atmos) return null

        // Servers use Hz or kHz, bps or kbps, sometimes embedded in the quality label.
        val sampleRateHz = stream?.sampleRate?.let { if (it < 1000) it * 1000 else it }?.positiveInt()
            ?: KHZ_LABEL.find(qualityText)?.groupValues?.get(1)?.toDoubleOrNull()?.times(1000)?.positiveInt()
        val bitDepth = stream?.bitDepth?.positiveInt()?.takeIf { it in 8..64 }
            ?: BIT_DEPTH_LABEL.find(qualityText)?.groupValues?.get(1)?.toIntOrNull()?.takeIf { it in 8..64 }
        val bitrateKbps = stream?.bitrate?.let { if (it > 3_000) it / 1000 else it }?.positiveInt()
            ?: KBPS_LABEL.find(qualityText)?.groupValues?.get(1)?.toIntOrNull()?.takeIf { it > 0 }
        val channels = listOf(stream?.channels, stream?.channelCount, match.channels, match.channelCount)
            .firstNotNullOfOrNull { value -> value?.positiveInt()?.takeIf { count -> count in 1..64 && value == count.toDouble() } }
            ?: CHANNELS_LABEL.find(qualityText)?.groupValues?.get(1)?.toIntOrNull()?.takeIf { it in 1..64 }
        val reportedQuality = listOf(stream?.quality, stream?.streamQuality, stream?.audioQuality, match.audioQuality)
            .firstOrNull { !it.isNullOrBlank() }
        val format = listOfNotNull(
            codec?.uppercase(),
            bitDepth?.let { "$it-bit" },
            sampleRateHz?.let { "${(it / 1000.0).toString().removeSuffix(".0")} kHz" },
        ).joinToString(" ")
        return Stream(
            url = url,
            label = listOf(addon.name, format).filter { it.isNotBlank() }.joinToString(" · "),
            source = addon.name,
            codec = codec,
            quality = reportedQuality,
            bitDepth = bitDepth,
            sampleRateHz = sampleRateHz,
            bitrateKbps = bitrateKbps,
            isDolbyAtmos = reportedAtmos,
            manifestMimeType = manifestMimeType,
            channels = channels,
        )
    }

    private fun Double.positiveInt(): Int? = takeIf { it.isFinite() && it >= 1 && it <= Int.MAX_VALUE }?.toInt()

    private fun isEncrypted(element: JsonElement?): Boolean = when (element) {
        null, JsonNull -> false
        is JsonPrimitive -> element.content.trim().lowercase() !in setOf("", "0", "false", "none", "null")
        else -> true
    }

    /** Keep the provider's Atmos default; disabling it always pins the hint off. */
    internal fun requestParams(addon: MusicAddon, atmos: Boolean): Map<String, String> =
        if (atmos) mapOf(ATMOS to "auto") + addon.params else addon.params + (ATMOS to "0")

    internal fun searchQuery(title: String, artists: List<String>): String =
        "${title.replace(FEATURING, "")} ${artists.firstOrNull().orEmpty()}".trim()

    /** The first row that is the same recording: same title, version markers, a shared artist and a matching length. */
    internal fun pickMatch(tracks: List<Track>, title: String, artists: List<String>, durationSec: Int?): Track? =
        pickMatches(tracks, title, artists, durationSec).firstOrNull()

    // Atmos mixes can have extra padding. Use the same window for search and the actual decoder.
    internal fun durationToleranceSec(atmos: Boolean, upgrade: Boolean): Int = when {
        atmos -> 5
        upgrade -> 2
        else -> 3
    }

    private fun pickMatches(
        tracks: List<Track>, title: String, artists: List<String>, durationSec: Int?, upgrade: Boolean = false,
    ): List<Track> {
        fun artistKey(name: String) = if (upgrade) fold(name).split(WORD_SPLIT).filter { it.isNotEmpty() }.joinToString(" ")
            else letters(name)
        val wantedTitle = titleKey(title)
        val wantedArtists = artists.map(::artistKey).filter { it.isNotEmpty() }
        return tracks
            .filter { track ->
                if (track.duration != null && (!track.duration.isFinite() || track.duration <= 0)) return@filter false
                val drift = if (durationSec != null && track.duration != null) abs(track.duration - durationSec) else null
                val artist = artistKey(track.artist)
                val artistMatches = when {
                    // A mid-song switch requires a known duration and a whole artist credit.
                    upgrade -> drift != null && wantedArtists.any { " $it " in " $artist " }
                    // Without a credit to compare, only a confirmed length tells recordings apart.
                    artist.isEmpty() || wantedArtists.isEmpty() -> drift != null
                    else -> wantedArtists.any { it in artist || artist in it }
                }
                track.id.isNotBlank() && titleKey(track.title) == wantedTitle && artistMatches &&
                    (drift == null || drift <= durationToleranceSec(track.isDolbyAtmos, upgrade))
            }.sortedBy { track ->
                if (durationSec != null && track.duration != null) abs(track.duration - durationSec) else Double.MAX_VALUE
            }
    }

    private fun fold(text: String): String =
        Normalizer.normalize(text, Normalizer.Form.NFKD).replace(COMBINING_MARKS, "").lowercase()

    private fun letters(text: String): String = fold(text).filter(Char::isLetterOrDigit)

    private fun titleKey(raw: String): Pair<String, Set<String>> {
        val text = fold(raw)
        val core = text.replace(FEATURING, "").substringBefore('(').substringBefore('[').substringBefore(" - ")
            .filter(Char::isLetterOrDigit)
            .ifEmpty { text.filter(Char::isLetterOrDigit) }
        return core to text.split(WORD_SPLIT).filter { it in VERSION_WORDS }.toSet()
    }

    private suspend inline fun <reified T> get(base: String, segments: List<String>, params: Map<String, String>): T {
        if (Stores.settings.value.offlineMode) throw IOException("Add-ons are unavailable in offline mode")
        val url = base.toHttpUrl().newBuilder().apply {
            segments.forEach { addPathSegment(it) }
            params.forEach { (key, value) -> addQueryParameter(key, value) }
        }.build()
        if (!url.isHttps) throw IOException("Not an HTTPS add-on address")
        val request = Request.Builder().url(url).header("Accept", "application/json").build()
        val call = baseClient.newBuilder().proxy(YouTube.proxy).followSslRedirects(false).build().newCall(request)
        val body = suspendCancellableCoroutine<String> { continuation ->
            continuation.invokeOnCancellation { call.cancel() }
            call.enqueue(object : Callback {
                override fun onFailure(call: Call, e: IOException) = continuation.resumeWith(kotlin.Result.failure(e))
                override fun onResponse(call: Call, response: Response) {
                    continuation.resumeWith(runCatching {
                        response.use {
                            if (!it.isSuccessful) throw IOException("HTTP ${it.code}")
                            it.body.string()
                        }
                    })
                }
            })
        }
        return json.decodeFromString(body)
    }
}
