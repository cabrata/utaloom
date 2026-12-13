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
import java.util.UUID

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
    private val json = Json { ignoreUnknownKeys = true }
    private fun response(body: String): StreamResponse = json.decodeFromString(StreamResponse.serializer(), body)
    private fun stream(body: String, row: Track = track, atmos: Boolean = true, forDownload: Boolean = false) =
        MusicAddons.buildStream(addon, row, response(body), atmos, forDownload)

    @Test
    fun atmosHintsKeepProviderDefaultAndCanBeDisabled() {
        assertEquals("auto", MusicAddons.requestParams(addon, true)["atmos"])
        assertEquals("0", MusicAddons.requestParams(addon, false)["atmos"])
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
    fun bitChordPrefersTheLongerAtmosMixEvenWhenItAppearsAfterSevenStereoResults() = runBlocking {
        val mix = json.decodeFromString(Track.serializer(), """
            {"id":"tidal:200413981","title":"Ghost","artist":"Justin Bieber","album":"Justice (Triple Chucks Deluxe)",
             "duration":157,"source":"tidal","audioQuality":"DOLBY_ATMOS","atmos":true,
             "audioMode":"DOLBY_ATMOS","audioModes":["DOLBY_ATMOS"],"format":"eac3"}
        """)
        val rows = List(7) { Track("stereo-$it", "Ghost", "Justin Bieber", 153.0, audioQuality = "HI_RES_LOSSLESS") } + mix
        val atmosStream = response("""
            {"url":"https://example.org/ghost.m4a","codec":"eac3-joc","format":"eac3","container":"mp4",
             "manifest":"none","audioMode":"DOLBY_ATMOS","quality":"Dolby Atmos","sampleRate":48000}
        """)
        val attempts = mutableListOf<String>()
        suspend fun select(atmos: Boolean, upgrade: Boolean, available: Boolean = true): MusicAddons.Stream? {
            attempts.clear()
            return MusicAddons.selectStream(addon, rows, "Ghost", listOf("Justin Bieber"), 153, atmos,
                quality = StreamQuality.HI_RES, upgrade = upgrade, playingKbps = 128) { match ->
                attempts += match.id
                when {
                    match.id != mix.id -> StreamResponse(url = "https://example.org/stereo.flac")
                    !available -> null
                    else -> atmosStream
                }
            }
        }
        for (upgrade in listOf(false, true)) {
            val selected = select(atmos = true, upgrade = upgrade)
            assertEquals(listOf("tidal:200413981"), attempts)
            assertEquals("eac3-joc", selected?.codec)
            assertTrue(selected!!.isDolbyAtmos)
            assertEquals("flac", select(atmos = false, upgrade = upgrade)?.codec)
            assertEquals(listOf("stereo-0"), attempts)
            assertEquals("flac", select(atmos = true, upgrade = upgrade, available = false)?.codec)
            assertEquals(listOf(mix.id, "stereo-0"), attempts)
        }
    }

    @Test
    fun atmosStillNeedsTheSameRecordingAndACompatibleFormat() = runBlocking {
        val mix = track.copy(format = "eac3", audioMode = "DOLBY_ATMOS")
        assertTrue(mix.isDolbyAtmos)
        assertFalse(mix.copy(atmos = false).isDolbyAtmos)
        assertFalse(mix.copy(format = "flac").isDolbyAtmos)
        val rows = listOf(mix.copy(duration = 206.0), mix.copy(artist = "Another Band"),
            mix.copy(title = "Song (Live)"), track.copy(duration = 204.0))
        for (upgrade in listOf(false, true)) {
            assertNull(MusicAddons.selectStream(addon, rows, "Song", listOf("Artist"), 200, true, upgrade = upgrade) {
                throw AssertionError("Unexpected request for $it")
            })
        }
    }

    @Test
    fun codecEvidenceOverridesAtmosFlagsInSearchAndResponses() {
        val joc = track.copy(format = "eac3_joc", atmos = false)
        val stereo = track.copy(id = "stereo", format = "flac", atmos = true, audioQuality = "DOLBY_ATMOS")
        val unknown = track.copy(id = "unknown", atmos = true, audioQuality = "UNKNOWN")
        assertTrue(joc.isDolbyAtmos)
        assertFalse(stereo.isDolbyAtmos)
        assertFalse(track.copy(format = "ec-3", atmos = true).isDolbyAtmos)
        assertFalse(track.copy(atmos = false, audioMode = "DOLBY_ATMOS").isDolbyAtmos)
        assertEquals(listOf(stereo), MusicAddons.streamCandidates(listOf(joc, stereo), "Song", listOf("Artist"), 200, false))
        for (codec in listOf("flac", "aac", "ec-3")) {
            val result = stream("""{"url":"https://cdn.example.com/audio","codec":"$codec","atmos":true,"quality":"DOLBY_ATMOS"}""", atmos = false)!!
            assertFalse(result.isDolbyAtmos)
        }
        assertNull(stream("""{"url":"https://cdn.example.com/audio","codec":"eac3_joc","atmos":false}""", atmos = false))
        assertTrue(stream("""{"url":"https://cdn.example.com/audio","codec":"eac3_joc","atmos":false}""")!!.isDolbyAtmos)
        assertFalse(stream("""{"url":"https://cdn.example.com/audio","atmos":false}""", row = track.copy(atmos = true))!!.isDolbyAtmos)
    }

    @Test
    fun channelsUseValidResponseThenSearchMetadataWithoutInventingSurround() {
        assertEquals(6, stream("""{"url":"https://cdn.example.com/audio","channels":6}""")!!.channels)
        assertEquals(2, stream("""{"url":"https://cdn.example.com/audio","channelCount":"2"}""")!!.channels)
        assertEquals(6, stream("""{"url":"https://cdn.example.com/audio","channels":-1,"channelCount":6}""")!!.channels)
        assertEquals(2, MusicAddons.buildStream(addon, track.copy(streamURL = "https://cdn.example.com/audio", channels = 2.0), null)!!.channels)
        assertEquals(6, stream("""{"url":"https://cdn.example.com/audio","quality":"6 channels"}""")!!.channels)
        assertNull(stream("""{"url":"https://cdn.example.com/audio","quality":"5.1 channels"}""")!!.channels)
        for (channels in listOf(-1.0, 0.0, 65.0, 5.1, Double.NaN)) {
            val result = MusicAddons.buildStream(addon, track, StreamResponse(url = "https://cdn.example.com/audio", channels = channels))!!
            assertNull(result.channels)
            assertFalse(result.isDolbyAtmos)
        }
    }

    @Test
    fun requestedQualityCapsAdvertisedAndUnknownSearchRows() = runBlocking {
        fun requested(value: String) = addon.copy(params = mapOf("quality" to value),
            qualities = listOf(MusicAddon.Quality(value, "Hi-Res Lossless")))
        assertEquals(0, MusicAddons.qualityCeiling(requested("LOW")))
        assertEquals(1, MusicAddons.qualityCeiling(requested("HIGH")))
        assertEquals(2, MusicAddons.qualityCeiling(requested("LOSSLESS")))
        assertEquals(2, MusicAddons.qualityCeiling(addon.copy(params = mapOf("quality" to "HI_RES_LOSSLESS"))))
        val candidates = listOf(track.copy(id = "hires", audioQuality = "HI_RES_LOSSLESS"),
            track.copy(id = "cd", audioQuality = "LOSSLESS"), track.copy(id = "high", audioQuality = "HIGH"),
            track.copy(id = "low", audioQuality = "LOW"))
        assertEquals(listOf("low"), MusicAddons.streamCandidates(candidates, "Song", listOf("Artist"), 200, true, 0).map { it.id })
        assertEquals(listOf("cd", "high", "low"), MusicAddons.streamCandidates(candidates, "Song", listOf("Artist"), 200, true, 1).map { it.id })
        val unknown = listOf(track.copy(id = "hires", audioQuality = "UNKNOWN"),
            track.copy(id = "cd", audioQuality = "UNKNOWN"), track.copy(id = "low", audioQuality = "UNKNOWN"))
        val formats = mapOf(
            "hires" to StreamResponse(url = "https://cdn.example.com/hires", codec = "flac", bitDepth = 24.0, sampleRate = 96_000.0),
            "cd" to StreamResponse(url = "https://cdn.example.com/cd", codec = "flac", bitDepth = 16.0, sampleRate = 44_100.0),
            "low" to StreamResponse(url = "https://cdn.example.com/low", codec = "aac"),
        )
        val fetched = mutableListOf<String>()
        for ((quality, expected, attempts) in listOf(Triple("LOW", "low", listOf("hires", "cd", "low")),
            Triple("HIGH", "cd", listOf("hires", "cd")), Triple("LOSSLESS", "hires", listOf("hires")))) {
            fetched.clear()
            val selected = MusicAddons.selectStream(requested(quality), unknown, "Song", listOf("Artist"), 200, true) {
                fetched += it.id
                formats[it.id]
            }
            assertEquals("https://cdn.example.com/$expected", selected?.url)
            assertEquals(attempts, fetched)
        }
        for (response in listOf(
            StreamResponse(url = "https://cdn.example.com/audio", quality = "UNKNOWN", streamQuality = "HI_RES_LOSSLESS"),
            StreamResponse(url = "https://cdn.example.com/audio", format = "Hi-Res 24-bit 96 kHz"),
            StreamResponse(url = "https://cdn.example.com/audio", codec = "aac", sampleRate = 96_000.0),
        )) assertNull(MusicAddons.selectStream(requested("HIGH"), listOf(track), "Song", listOf("Artist"), 200, true) { response })
        for (response in listOf(
            StreamResponse(url = "https://cdn.example.com/audio", codec = "eac3_joc"),
            StreamResponse(url = "https://cdn.example.com/audio", codec = "aac", bitrate = 320.0),
        )) assertNull(MusicAddons.selectStream(requested("LOW"), listOf(track), "Song", listOf("Artist"), 200, true) { response })
    }

    @Test
    @Suppress("UNCHECKED_CAST")
    fun defaultAtmosPreferenceAndOfflineModeApplyToCachedResults() = runBlocking {
        val previous = Stores.settings.value
        val id = UUID.randomUUID().toString()
        val cache = MusicAddons::class.java.getDeclaredField("results").apply { isAccessible = true }.get(MusicAddons) as MutableMap<Any, Any>
        val keyConstructor = MusicAddons::class.java.declaredClasses.single { it.simpleName == "RequestKey" }
            .declaredConstructors.single { !it.isSynthetic }.apply { isAccessible = true }
        val resultConstructor = MusicAddons::class.java.declaredClasses.single { it.simpleName == "Result" }
            .declaredConstructors.single { !it.isSynthetic }.apply { isAccessible = true }
        val stereo = MusicAddons.Stream("https://cdn.example.com/stereo", "Stereo", "Provider", codec = "flac")
        val atmos = stereo.copy(url = "https://cdn.example.com/atmos", codec = "eac3-joc", isDolbyAtmos = true)
        val download = stereo.copy(url = "https://cdn.example.com/download")
        fun request(atmos: Boolean, download: Boolean) = keyConstructor.newInstance(id, atmos, download, StreamQuality.AUTO)
        val keys = listOf(request(true, false), request(false, false), request(false, true))
        try {
            keys.zip(listOf(atmos, stereo, download)).forEach { (key, value) ->
                cache[key] = resultConstructor.newInstance(value, Long.MAX_VALUE, listOf(addon))
            }
            Stores.settings.update { it.copy(offlineMode = false, preferDolbyAtmos = true) }
            assertEquals(atmos, MusicAddons.resolve(id, listOf(addon), "Song", listOf("Artist"), 200))
            Stores.settings.update { it.copy(preferDolbyAtmos = false) }
            assertEquals(stereo, MusicAddons.resolve(id, listOf(addon), "Song", listOf("Artist"), 200))
            assertEquals(atmos, MusicAddons.resolve(id, listOf(addon), "Song", listOf("Artist"), 200, atmos = true))
            assertEquals(download, MusicAddons.resolve(id, listOf(addon), "Song", listOf("Artist"), 200, forDownload = true))
            Stores.settings.update { it.copy(offlineMode = true) }
            assertNull(MusicAddons.resolve(id, listOf(addon), "Song", listOf("Artist"), 200))
            Stores.settings.update { it.copy(offlineMode = false) }
            MusicAddons.markFailed(id)
            assertNull(MusicAddons.resolve(id, listOf(addon), "Song", listOf("Artist"), 200))
            assertNull(MusicAddons.resolve(id, listOf(addon), "Song", listOf("Artist"), 200, atmos = true))
            assertEquals(download, MusicAddons.resolve(id, listOf(addon), "Song", listOf("Artist"), 200, forDownload = true))
            // An invalid root guarantees this quality-change cache miss never reaches the network.
            val low = addon.copy(url = "invalid-addon-url", params = mapOf("quality" to "LOW"))
            val lossless = low.copy(params = mapOf("quality" to "LOSSLESS"))
            cache[keys[1]] = resultConstructor.newInstance(stereo, Long.MAX_VALUE, listOf(lossless))
            assertEquals(stereo, MusicAddons.resolve(id, listOf(lossless), "Song", listOf("Artist"), 200))
            assertNull(MusicAddons.resolve(id, listOf(low), "Song", listOf("Artist"), 200))
        } finally {
            keys.forEach(cache::remove)
            Stores.settings.update { previous }
        }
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
    fun upgradesRequireArtistDurationAndSameVersionBeforeFetchingAudio() = runBlocking {
        val rows = listOf(track.copy(id = "unknown-duration", duration = null), track.copy(id = "unknown-artist", artist = ""),
            track.copy(id = "different-version", title = "Song (Live)"), track.copy(id = "different-artist", artist = "Someone else"),
            track.copy(id = "substring-credit", artist = "Artists tribute"),
            track.copy(id = "too-long", duration = 202.1), track.copy(id = "valid", duration = 201.5))
        val fetched = mutableListOf<String>()
        val result = MusicAddons.selectStream(addon, rows, "Song", listOf("Artist"), 200, false, upgrade = true, playingKbps = 128) {
            fetched += it.id
            StreamResponse(url = "https://example.org/audio.flac", codec = "flac")
        }
        assertEquals(listOf("valid"), fetched)
        assertNotNull(result)
        assertFalse(MusicAddons.worthUpgrading(MusicAddons.Stream("https://example.org/audio", "AAC", "Test", codec = "aac", bitrateKbps = 192), 128))
        assertTrue(MusicAddons.worthUpgrading(MusicAddons.Stream("https://example.org/audio", "AAC", "Test", codec = "aac", bitrateKbps = 256), 128))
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
        assertEquals(s.musicAddons, json.decodeFromString(Settings.serializer(), json.encodeToString(Settings.serializer(), s)).musicAddons)
        // Settings saved before add-ons existed still load.
        assertEquals(emptyList<MusicAddon>(), json.decodeFromString(Settings.serializer(), "{}").musicAddons)
    }
}
