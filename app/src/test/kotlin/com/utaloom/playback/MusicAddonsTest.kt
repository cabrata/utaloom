package com.utaloom.playback

import com.utaloom.data.Settings
import com.utaloom.data.Stores
import com.utaloom.playback.MusicAddons.StreamResponse
import com.utaloom.playback.MusicAddons.Track
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MusicAddonsTest {
    private fun pick(vararg tracks: Track, title: String = "Get Lucky (feat. Pharrell Williams)", duration: Int? = 369) =
        MusicAddons.pickMatch(tracks.toList(), title, listOf("Daft Punk", "Pharrell Williams"), duration)?.id

    @Test
    fun picksSameRecordingClosestLength() {
        assertEquals("b", pick(Track("a", "Get Lucky", "Daft Punk", 371.0), Track("b", "Get Lucky (feat. Pharrell Williams & Nile Rodgers)", "Daft Punk", 369.2)))
    }

    @Test
    fun rejectsOtherVersionsArtistsAndLengths() {
        assertNull(pick(Track("a", "Get Lucky (Radio Edit)", "Daft Punk", 369.0)))
        assertNull(pick(Track("a", "Get Lucky - Live", "Daft Punk", 369.0)))
        assertNull(pick(Track("a", "Get Lucky", "Some Cover Band", 369.0)))
        assertNull(pick(Track("a", "Get Lucky", "Daft Punk", 248.0)))
        assertNull(pick(Track("a", "Lucky", "Daft Punk", 369.0)))
        assertNull(pick(Track("", "Get Lucky", "Daft Punk", 369.0)))
    }

    @Test
    fun keepsVersionIgnoresAccentsAndNeedsLengthWithoutArtist() {
        assertEquals("a", pick(Track("a", "Déjà Vu [Live]", "DAFT PUNK", 200.0), title = "Deja Vu (Live)", duration = 201))
        assertEquals("a", pick(Track("a", "Get Lucky", "", 369.0)))
        assertNull(pick(Track("a", "Get Lucky", "", null)))
    }

    private val addon = MusicAddon("https://example.com/addon", "Provider", params = mapOf("quality" to "LOSSLESS"))
    private val track = Track("1", "Song", "Artist", 200.0)
    private fun response(body: String): StreamResponse = Json.decodeFromString(StreamResponse.serializer(), body)
    private fun stream(body: String, row: Track = track, atmos: Boolean = true, forDownload: Boolean = false) =
        MusicAddons.buildStream(addon, row, response(body), atmos, forDownload)

    @Test
    fun atmosHintsKeepProviderDefaultAndCanBeDisabled() {
        assertEquals("auto", MusicAddons.requestParams(addon, true)["atmos"])
        assertNull(MusicAddons.requestParams(addon, false)["atmos"])
        val declared = addon.copy(params = addon.params + ("atmos" to "1"))
        assertEquals("1", MusicAddons.requestParams(declared, true)["atmos"])
        assertEquals("0", MusicAddons.requestParams(declared, false)["atmos"])
        assertTrue(track.copy(audioModes = listOf("DOLBY_ATMOS")).isDolbyAtmos)
        assertFalse(track.copy(format = "ec-3").isDolbyAtmos)
    }

    @Test
    fun playsHttpsDashAndHlsWithoutInventingCodec() {
        val dash = stream("""{"url":"https://cdn.example.com/manifest/123","manifest":"dash","codec":"eac3_joc","container":"mp4","streamQuality":"DOLBY_ATMOS","atmos":true,"encrypted":false}""")!!
        assertEquals("application/dash+xml", dash.manifestMimeType)
        assertEquals("eac3-joc", dash.codec)
        assertTrue(dash.isDolbyAtmos)
        val hls = stream("""{"url":"https://cdn.example.com/stream","mediaType":"hls","atmos":true,"encrypted":"none"}""")!!
        assertEquals("application/x-mpegURL", hls.manifestMimeType)
        assertTrue(hls.isDolbyAtmos)
        assertNull(hls.codec)
        assertNull(stream("""{"url":"https://cdn.example.com/stream","atmos":true}""", atmos = false))
        val extension = stream("""{"url":"https://cdn.example.com/track.M3U8?token=x#file.flac"}""")!!
        assertEquals("application/x-mpegURL", extension.manifestMimeType)
        assertNull(extension.codec)
    }

    @Test
    fun rejectsLocalInlineUnknownAndEncryptedManifests() {
        for (url in listOf("file:///C:/audio.flac", "C:/audio.flac", "http://cdn.example.com/audio", "data:application/dash+xml;base64,abc", "vlc://quit")) {
            assertNull(MusicAddons.buildStream(addon, track, StreamResponse(url = url)))
        }
        for (manifest in listOf("<MPD></MPD>", "#EXTM3U\\nfile:///C:/secret", "smooth", "file:///C:/playlist.m3u8")) {
            assertNull(MusicAddons.buildStream(addon, track, StreamResponse(url = "https://cdn.example.com/audio", manifest = manifest)))
        }
        for (encrypted in listOf("true", "1", "\"widevine\"", "\"AES-128\"", "{}", "[]")) {
            assertNull(stream("""{"url":"https://cdn.example.com/audio","encrypted":$encrypted}"""))
        }
        for (encrypted in listOf("false", "0", "\"false\"", "\"none\"", "null")) {
            assertNotNull(stream("""{"url":"https://cdn.example.com/audio","encrypted":$encrypted}"""))
        }
    }

    @Test
    fun parsesNumericAndLabelMetadataWithoutFakingLosslessOrAtmos() {
        val numeric = stream("""{"url":"https://cdn.example.com/audio","fileCodec":"audio/x-flac","sampleRate":"96","bitDepth":"24","bitrate":"2900000"}""")!!
        assertEquals("flac", numeric.codec)
        assertEquals(96_000, numeric.sampleRateHz)
        assertEquals(24, numeric.bitDepth)
        assertEquals(2_900, numeric.bitrateKbps)
        val labels = stream("""{"url":"https://cdn.example.com/audio","quality":"Hi-Res 24-bit 192 kHz 900 kbps","format":"dash"}""")!!
        assertEquals("application/dash+xml", labels.manifestMimeType)
        assertEquals(192_000, labels.sampleRateHz)
        assertEquals(24, labels.bitDepth)
        assertEquals(900, labels.bitrateKbps)
        assertNull(labels.codec)
        val plainEac3 = stream("""{"url":"https://cdn.example.com/audio","codec":"ec-3","quality":"Dolby Digital Plus"}""")!!
        assertEquals("eac3", plainEac3.codec)
        assertFalse(plainEac3.isDolbyAtmos)
        val stereo = stream("""{"url":"https://cdn.example.com/audio","codec":"flac","quality":"DOLBY_ATMOS","atmos":true}""")!!
        assertFalse(stereo.isDolbyAtmos)
        val invalid = MusicAddons.buildStream(addon, track, StreamResponse(url = "https://cdn.example.com/audio", sampleRate = Double.POSITIVE_INFINITY, bitDepth = -1.0, bitrate = Double.NaN))!!
        assertNull(invalid.sampleRateHz)
        assertNull(invalid.bitDepth)
        assertNull(invalid.bitrateKbps)
    }

    @Test
    fun boundedCandidatesPreferAtmosThenHiResAndFallbackToDirectTrackUrl() {
        val stereo = track.copy(id = "cd", audioQuality = "LOSSLESS")
        val hiRes = track.copy(id = "hires", audioQuality = "HI_RES_LOSSLESS")
        val atmos1 = track.copy(id = "atmos1", atmos = true)
        val atmos2 = track.copy(id = "atmos2", audioModes = listOf("DOLBY_ATMOS"))
        val tracks = listOf(stereo, hiRes, atmos1, atmos2, track.copy(id = "atmos3", atmos = true))
        assertEquals(listOf("atmos1", "atmos2", "hires"), MusicAddons.streamCandidates(tracks, "Song", listOf("Artist"), 200, true).map { it.id })
        assertEquals(listOf("hires", "cd"), MusicAddons.streamCandidates(tracks, "Song", listOf("Artist"), 200, false).map { it.id })
        val fallback = MusicAddons.buildStream(addon, track.copy(streamURL = "https://cdn.example.com/audio.flac"), null)!!
        assertEquals("flac", fallback.codec)
        assertNull(MusicAddons.buildStream(addon, track.copy(streamURL = "https://cdn.example.com/audio.flac"), StreamResponse(error = "DRM unavailable")))
        assertNull(pick(Track("a", "Get Lucky", "Daft Punk", Double.NaN)))
    }

    @Test
    fun downloadsRejectStreamingOnlyAndManifests() = runBlocking {
        assertNull(MusicAddons.resolve("download-only-test", listOf(addon.copy(downloadsAllowed = false)), "Song", listOf("Artist"), 200, forDownload = true))
        val direct = StreamResponse(url = "https://cdn.example.com/audio.flac")
        assertNull(MusicAddons.buildStream(addon.copy(downloadsAllowed = false), track, direct, forDownload = true))
        assertNull(stream("""{"url":"https://cdn.example.com/stream","manifest":"dash"}""", forDownload = true))
        assertNotNull(MusicAddons.buildStream(addon, track, direct, forDownload = true))
    }

    @Test
    fun requestedQualityStaysWithinAdvertisedOptions() {
        val qualities = listOf(MusicAddon.Quality("HIGH", "High"), MusicAddon.Quality("LOW", "Low"))
        assertEquals("HIGH", MusicAddons.requestedQuality(qualities, "LOSSLESS", "removed"))
        assertEquals("LOW", MusicAddons.requestedQuality(qualities, "LOW", "HIGH"))
        assertEquals("LOW", MusicAddons.requestedQuality(qualities, null, "LOW"))
        assertEquals("LOSSLESS", MusicAddons.requestedQuality(emptyList(), null, null))
        assertEquals("custom", MusicAddons.requestedQuality(emptyList(), "custom", "LOSSLESS"))
        assertEquals("LOSSLESS", MusicAddons.requestedQuality(qualities + MusicAddon.Quality("LOSSLESS", "Lossless"), null, "HIGH"))
    }

    @Test
    fun offlineModePreventsAddonNetworkAndCachedResults() = runBlocking {
        val wasOffline = Stores.settings.value.offlineMode
        Stores.settings.update { it.copy(offlineMode = true) }
        try {
            assertNull(MusicAddons.resolve("offline-test", listOf(addon), "Song", listOf("Artist"), 200))
            val error = runCatching { MusicAddons.check(addon) }.exceptionOrNull()
            assertEquals("Add-ons are unavailable in offline mode", error?.message)
        } finally {
            Stores.settings.update { it.copy(offlineMode = wasOffline) }
        }
    }

    @Test
    fun queryUrlAndSettingsRoundTrip() {
        assertEquals("Get Lucky Daft Punk", MusicAddons.searchQuery("Get Lucky (feat. Pharrell Williams)", listOf("Daft Punk")))
        assertEquals("https://example.com/a", MusicAddons.normalizeUrl(" https://example.com/a/manifest.json "))
        assertNull(MusicAddons.normalizeUrl("http://example.com/a"))
        assertNull(MusicAddons.normalizeUrl("file:///tmp/a"))
        val s = Settings(musicAddons = listOf(MusicAddon("https://example.com/a", "k", enabled = false, params = mapOf("quality" to "LOSSLESS"))))
        val json = Json { ignoreUnknownKeys = true }
        assertEquals(s.musicAddons, json.decodeFromString(Settings.serializer(), json.encodeToString(Settings.serializer(), s)).musicAddons)
        // Settings saved before add-ons existed still load.
        assertEquals(emptyList<MusicAddon>(), json.decodeFromString(Settings.serializer(), "{}").musicAddons)
    }
}
