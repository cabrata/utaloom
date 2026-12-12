package com.utaloom.ui

import com.utaloom.data.Backup
import com.utaloom.data.LibraryState
import com.utaloom.data.PersistedQueue
import com.utaloom.data.Settings
import com.utaloom.data.Song
import com.utaloom.data.toSong
import com.utaloom.innertube.models.AlbumItem
import com.utaloom.innertube.models.Artist
import com.utaloom.innertube.models.PlaylistItem
import com.utaloom.innertube.models.SongItem
import com.utaloom.innertube.models.WatchEndpoint.WatchEndpointMusicSupportedConfigs.WatchEndpointMusicConfig.Companion.MUSIC_VIDEO_TYPE_ATV
import com.utaloom.innertube.models.WatchEndpoint.WatchEndpointMusicSupportedConfigs.WatchEndpointMusicConfig.Companion.MUSIC_VIDEO_TYPE_OMV
import com.utaloom.innertube.models.WatchEndpoint.WatchEndpointMusicSupportedConfigs.WatchEndpointMusicConfig.Companion.MUSIC_VIDEO_TYPE_UGC
import com.utaloom.innertube.models.YTItem
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.*
import org.junit.Test

class ContentFiltersTest {
    private fun song(id: String, type: String? = null, explicit: Boolean = false, duration: Int = 180) =
        SongItem(id = id, title = id, artists = listOf(Artist("Artist", null)), duration = duration,
            musicVideoType = type, thumbnail = "", explicit = explicit)

    private fun playlist(id: String) = PlaylistItem(id, id, null, null, null, null, null, null)

    @Test
    fun remoteFiltersComposeForEveryPreferenceCombinationAndPreserveOrder() {
        val items: List<YTItem> = listOf(
            song("audio", MUSIC_VIDEO_TYPE_ATV, duration = 20),
            song("unknown", duration = 1),
            song("video", MUSIC_VIDEO_TYPE_OMV),
            song("upload", MUSIC_VIDEO_TYPE_UGC),
            song("future", "MUSIC_VIDEO_TYPE_FUTURE"),
            song("explicit", MUSIC_VIDEO_TYPE_ATV, explicit = true),
            song("SS-song", MUSIC_VIDEO_TYPE_ATV),
            playlist("SS-shorts"), playlist("PL-regular"), playlist("ss-lowercase"),
            AlbumItem("album", "album-playlist", title = "Album", artists = null, thumbnail = "", explicit = true),
        )
        for (mask in 0..7) {
            val settings = Settings(hideExplicit = mask and 1 != 0, hideVideoSongs = mask and 2 != 0, hideYoutubeShorts = mask and 4 != 0)
            val removed = buildSet {
                if (settings.hideExplicit) addAll(listOf("explicit", "album"))
                if (settings.hideVideoSongs) addAll(listOf("video", "upload", "future"))
                if (settings.hideYoutubeShorts) add("SS-shorts")
            }
            assertEquals("Preference mask $mask", items.filterNot { it.id in removed }, items.filterContent(settings))
        }
        val audio: List<SongItem> = listOf(song("short-audio", MUSIC_VIDEO_TYPE_ATV, duration = 1))
        assertSame(audio, audio.filterContent(Settings()))
        assertEquals(audio, audio.filterContent(Settings(hideYoutubeShorts = true)))
    }

    @Test
    fun localFiltersUseVideoMetadataNotDurationOrIdPrefix() {
        val items = listOf(song("short", MUSIC_VIDEO_TYPE_ATV, duration = 1), song("unknown"),
            song("video", MUSIC_VIDEO_TYPE_OMV), song("upload", MUSIC_VIDEO_TYPE_UGC),
            song("explicit", MUSIC_VIDEO_TYPE_ATV, explicit = true), song("SS-song")).map { it.toSong() }
        for (mask in 0..7) {
            val settings = Settings(hideExplicit = mask and 1 != 0, hideVideoSongs = mask and 2 != 0, hideYoutubeShorts = mask and 4 != 0)
            val expected = items.filterNot {
                (settings.hideExplicit && it.id == "explicit") || (settings.hideVideoSongs && it.id in listOf("video", "upload"))
            }
            assertEquals("Preference mask $mask", expected, items.filterContent(settings))
        }
    }

    @Test
    fun legacyJsonDefaultsAndSongConversionsPreserveVideoType() {
        val defaults = Json.decodeFromString(Settings.serializer(), "{}")
        assertFalse(defaults.hideVideoSongs)
        assertFalse(defaults.hideYoutubeShorts)
        val legacy = Json.decodeFromString(Song.serializer(), """{"id":"legacy","title":"Legacy","artists":[]}""")
        assertNull(legacy.musicVideoType)
        for (type in listOf(null, MUSIC_VIDEO_TYPE_ATV, MUSIC_VIDEO_TYPE_OMV, MUSIC_VIDEO_TYPE_UGC, "MUSIC_VIDEO_TYPE_FUTURE")) {
            val original = song("track", type)
            val snapshot = original.toSong()
            val restored = Json.decodeFromString(Song.serializer(), Json.encodeToString(Song.serializer(), snapshot))
            assertEquals(type, restored.musicVideoType)
            assertEquals(original, restored.toSongItem())
        }
        val settings = Settings(hideVideoSongs = true, hideYoutubeShorts = true)
        assertEquals(settings, Json.decodeFromString(Settings.serializer(), Json.encodeToString(Settings.serializer(), settings)))
    }

    @Test
    fun backupRetainsFiltersAndVideoMetadataButExcludesCredentials() {
        val snapshot = song("video", MUSIC_VIDEO_TYPE_OMV).toSong()
        val settings = Settings(hideVideoSongs = true, hideYoutubeShorts = true, cookie = "private-cookie", spotifySpDc = "private-session")
        val encoded = Backup.encode(LibraryState(liked = listOf(snapshot)), settings, PersistedQueue())
        val decoded = Backup.decode(encoded)
        assertEquals(listOf(snapshot), decoded.library.liked)
        assertEquals(JsonPrimitive(true), decoded.settings["hideVideoSongs"])
        assertEquals(JsonPrimitive(true), decoded.settings["hideYoutubeShorts"])
        assertNull(decoded.settings["cookie"])
        assertNull(decoded.settings["spotifySpDc"])
        assertNull(decoded.settings["musicAddons"])
        assertFalse(encoded.contains("private-cookie"))
        assertFalse(encoded.contains("private-session"))
        val restored = Json.decodeFromJsonElement(Settings.serializer(), decoded.settings)
        assertTrue(restored.hideVideoSongs)
        assertTrue(restored.hideYoutubeShorts)
    }

    @Test
    fun backupRejectsInvalidFilterTypesAndOversizeOrControlVideoMetadata() {
        for (key in listOf("hideVideoSongs", "hideYoutubeShorts")) {
            for (value in listOf("1", "null", "[]", "{}", "\"true\"")) {
                val text = """{"format":"utaloom-desktop","version":1,"library":{},"settings":{"$key":$value}}"""
                assertTrue("$key must reject $value", runCatching { Backup.decode(text) }.isFailure)
            }
        }
        fun encode(type: String) = Backup.encode(LibraryState(liked = listOf(song("video", type).toSong())), Settings(), PersistedQueue())
        assertEquals("x".repeat(100), Backup.decode(encode("x".repeat(100))).library.liked.single().musicVideoType)
        for (type in listOf("x".repeat(101), "", "MUSIC_VIDEO_TYPE_OMV\n")) {
            assertTrue("Invalid video metadata", runCatching { encode(type) }.isFailure)
        }
    }
}
