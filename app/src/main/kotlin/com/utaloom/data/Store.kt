package com.utaloom.data

import com.utaloom.lyrics.LyricsRepository
import com.utaloom.innertube.models.Album
import com.utaloom.innertube.models.Artist
import com.utaloom.innertube.models.SongItem
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.update
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File

/** Serializable song snapshot used for library, history, playlists and the persisted queue. */
@Serializable
data class Song(
    val id: String,
    val title: String,
    val artists: List<String>,
    val artistIds: List<String?> = emptyList(),
    val album: String? = null,
    val albumId: String? = null,
    val duration: Int? = null,
    val thumbnail: String? = null,
    val explicit: Boolean = false,
    val musicVideoType: String? = null,
) {
    val artistText get() = artists.joinToString(", ")

    fun toSongItem() = SongItem(
        id = id,
        title = title,
        artists = artists.mapIndexed { i, n -> Artist(n, artistIds.getOrNull(i)) },
        album = if (album != null && albumId != null) Album(album, albumId) else null,
        duration = duration,
        thumbnail = thumbnail.orEmpty(),
        explicit = explicit,
        musicVideoType = musicVideoType,
    )
}

fun SongItem.toSong() = Song(
    id = id,
    title = title,
    artists = artists.map { it.name },
    artistIds = artists.map { it.id },
    album = album?.name,
    albumId = album?.id,
    duration = duration,
    thumbnail = thumbnail,
    explicit = explicit,
    musicVideoType = musicVideoType,
)

@Serializable
data class LocalPlaylist(val id: String, val name: String, val songs: List<Song> = emptyList())

@Serializable
data class IslandAnchor(val monitorId: String, val centerX: Float, val topY: Float)

internal val Settings.spotifyConnected get() = !spotifySpDc.isNullOrBlank()

@Serializable
data class Settings(
    val interfaceLanguage: String = "en",
    val streamCacheMb: Int = 512,
    val autoSleepEnabled: Boolean = false,
    val autoSleepStart: Int = 22 * 60,
    val autoSleepEnd: Int = 5 * 60,
    val autoSleepMinutes: Int = 30,
    val darkMode: String = "system", // system | dark | light | black
    val appStyle: String = "material", // material | glass
    val dynamicColor: Boolean = true,
    val playerBackgroundStyle: String = "blur", // theme | gradient | blur | canvas
    val showLyricsPreview: Boolean = true,
    val audioQuality: String = "AUTO", // StreamQuality, independent of download quality
    val downloadQuality: String = "HIGH",
    val offlineMode: Boolean = false,
    val autoDownloadOnLike: Boolean = false,
    val volume: Int = 80,
    val normalizeVolume: Boolean = true,
    val loudnessLevel: String = "AGGRESSIVE", // least attenuation
    val smartShuffle: Boolean = false,
    val autoRadio: Boolean = true,
    val autoSkipOnError: Boolean = true,
    val persistentQueue: Boolean = true,
    val persistentShuffleAcrossQueues: Boolean = false,
    val rememberShuffleAndRepeat: Boolean = true,
    val savedShuffle: Boolean = false,
    val savedRepeatMode: String = "OFF",
    val preferDolbyAtmos: Boolean = true,
    val cookie: String? = null,
    val authUser: Int = 0,
    val visitorData: String? = null,
    val dataSyncId: String? = null,
    val accountName: String? = null,
    val accountEmail: String? = null,
    val accountAvatar: String? = null,
    val useLoginForBrowse: Boolean = true,
    val syncAccountLikes: Boolean = false,
    val spotifySpDc: String? = null,
    val spotifyCanvasEnabled: Boolean = true,
    val contentLanguage: String = "en",
    val contentCountry: String = "US",
    val hideExplicit: Boolean = false,
    val hideVideoSongs: Boolean = false,
    val hideYoutubeShorts: Boolean = false,
    val pauseHistory: Boolean = false,
    val pauseSearchHistory: Boolean = false,
    val proxy: String? = null,
    val ltServerUrl: String = "wss://utaloom.caliph.dev/ws",
    val ltUsername: String = "",
    val ltAutoApproveJoins: Boolean = false,
    val ltAutoApproveSuggestions: Boolean = false,
    val ltSyncVolume: Boolean = false,
    val lyricsOrder: List<String> = emptyList(),
    val lyricsDisabled: Set<String> = setOf("LyricsPlus"),
    val lyricsTextSize: Int = 26,
    val minimizeToTray: Boolean = true,
    val equalizerEnabled: Boolean = false,
    val equalizerPreset: String = "Flat",
    val equalizerPreamp: Float = 0f,
    val equalizerBands: List<Float> = List(10) { 0f },
    val crossfadeSeconds: Int = 0,
    val gaplessPlayback: Boolean = false,
    val skipSilence: Boolean = false,
    val sleepTimerStopAfterCurrentSong: Boolean = false,
    val sleepTimerFadeOut: Boolean = false,
    val playbackSpeed: Float = 1f,
    val playbackPitch: Int = 0,
    val lastFmEnabled: Boolean = false,
    val lastFmApiKey: String = "",
    val lastFmSecret: String = "",
    val lastFmSessionKey: String = "",
    val lastFmUsername: String = "",
    val listenBrainzEnabled: Boolean = false,
    val listenBrainzToken: String = "",
    val discordEnabled: Boolean = false,
    val discordApplicationId: String = "",
    val lyricsRomanize: Boolean = false,
    val lyricsRomanizationLanguage: String = "auto", // auto | ja | ko | zh
    // Per-language enable list, encoded like Android: "Japanese:true,Korean:false,...".
    // Empty means every supported language is enabled (the default).
    val lyricsRomanizeList: String = "",
    val lyricsRomanizeAsMain: Boolean = false,
    val lyricsRomanizeCyrillicByLine: Boolean = false,
    val lyricsTranslate: Boolean = false,
    val lyricsTargetLanguage: String = "ID",
    val lyricsTranslationKey: String = "",
    val lyricsTranslationProvider: String = "deepl",
    val miniPlayerAlwaysOnTop: Boolean = true,
    val dynamicIslandEnabled: Boolean = true,
    val dynamicIslandAlwaysOnTop: Boolean = true,
    val dynamicIslandLyrics: Boolean = true,
    val dynamicIslandDownloads: Boolean = true,
    val dynamicIslandQueue: Boolean = true,
    val dynamicIslandMonitor: String = "active",
    val dynamicIslandTopOffset: Int = 8,
    val dynamicIslandAnchor: IslandAnchor? = null,
    val globalHotkeysEnabled: Boolean = false,
    val globalHotkeys: Map<String, String> = defaultGlobalHotkeys,
    // Not in the backup allowlist: add-on URLs usually carry an access token.
    val musicAddons: List<com.utaloom.playback.MusicAddon> = emptyList(),
) {
    internal fun normalizeLegacyLtServerUrl() =
        if (ltServerUrl.trim() == "wss://metrolist.caliph.dev/ws") copy(ltServerUrl = "wss://utaloom.caliph.dev/ws") else this

    /** Saved order first, then providers added in later versions. */
    val lyricsProviderOrder get() = lyricsOrder.filter { it in LyricsRepository.providers } + LyricsRepository.providers.filter { it !in lyricsOrder }
    val lyricsProviders get() = lyricsProviderOrder.filter { it !in lyricsDisabled }

    /**
     * Languages that should be romanized, mirroring the Android per-language checkboxes.
     * A blank preference enables every supported language; unknown entries are ignored.
     */
    val lyricsRomanizeLanguages: List<String>
        get() {
            val supported = com.utaloom.lyrics.Romanization.SUPPORTED_LANGUAGES
            if (lyricsRomanizeList.isBlank()) return supported
            val saved = lyricsRomanizeList.split(",").mapNotNull { entry ->
                val parts = entry.split(":")
                if (parts.size != 2) return@mapNotNull null
                val lang = parts[0].trim()
                if (lang !in supported) null else lang to parts[1].trim().toBooleanStrictOrNull()
            }.toMap()
            // Preserve the canonical order so behaviour matches the Android list.
            return supported.filter { saved[it] ?: true }
        }
}

val defaultGlobalHotkeys = linkedMapOf(
    "playPause" to "Ctrl+Alt+Space",
    "next" to "Ctrl+Alt+Right",
    "previous" to "Ctrl+Alt+Left",
    "volumeUp" to "Ctrl+Alt+Up",
    "volumeDown" to "Ctrl+Alt+Down",
    "show" to "Ctrl+Alt+U",
    "miniPlayer" to "Ctrl+Alt+M",
)

@Serializable
data class PersistedQueue(
    val songs: List<Song> = emptyList(),
    val index: Int = 0,
    val positionMs: Long = 0,
    val title: String? = null,
    val shuffle: Boolean = false,
    val repeatMode: String = "OFF",
    val originalOrder: List<Song> = emptyList(),
)

@Serializable
data class LibraryState(
    val liked: List<Song> = emptyList(),
    val history: List<Song> = emptyList(),
    val playlists: List<LocalPlaylist> = emptyList(),
    val savedAlbums: List<SavedRef> = emptyList(),
    val savedArtists: List<SavedRef> = emptyList(),
    val savedPlaylists: List<SavedRef> = emptyList(),
    val searchHistory: List<String> = emptyList(),
    val playCounts: Map<String, Int> = emptyMap(),
    val downloaded: Map<String, String> = emptyMap(), // songId -> absolute file path
    val downloadedSongs: Map<String, Song> = emptyMap(),
    val listenedMsBySong: Map<String, Long> = emptyMap(),
    val listeningByDay: Map<String, Long> = emptyMap(), // ISO local date -> actual listening milliseconds
    val listeningDays: Map<String, Map<String, Long>> = emptyMap(), // ISO local date -> song ID -> actual listening milliseconds
    val songCatalog: Map<String, Song> = emptyMap(),
    val speedDial: List<HomePin> = emptyList(),
    val lyricsOffsets: Map<String, Long> = emptyMap(), // song ID -> lyric clock offset in milliseconds
)

@Serializable
data class HomePin(val kind: String, val ref: SavedRef, val song: Song? = null) {
    val key get() = "$kind/${ref.id}"
}

internal fun LibraryState.togglePin(pin: HomePin): LibraryState {
    val rest = speedDial.filterNot { it.key == pin.key }
    return copy(speedDial = if (rest.size == speedDial.size) listOf(pin) + rest else rest)
}

@Serializable
data class SavedRef(val id: String, val title: String, val subtitle: String? = null, val thumbnail: String? = null, val playlistId: String? = null)

/**
 * JSON-file backed stores. ponytail: whole-file rewrite with debounce; fine up to tens of thousands
 * of songs. Swap to SQLite if libraries get much bigger.
 */
@OptIn(FlowPreview::class)
class JsonStore<T>(private val file: File, initial: () -> T, private val serializer: kotlinx.serialization.KSerializer<T>) {
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true; prettyPrint = false }
    private val _state = MutableStateFlow(
        if (!file.exists()) initial() else runCatching { json.decodeFromString(serializer, file.readText()) }.getOrElse {
            // Keep the unreadable file instead of overwriting the user's data.
            file.copyTo(File(file.parentFile, "${file.name}.corrupt-${System.currentTimeMillis()}"), overwrite = false)
            initial()
        },
    )
    val state: StateFlow<T> = _state.asStateFlow()
    val value: T get() = _state.value

    init {
        _state.drop(1).debounce(400).onEach {
            runCatching { flush() }.onFailure { System.err.println("Couldn't save ${file.name}: ${it.message}") }
        }.launchIn(scope)
    }

    fun update(block: (T) -> T) = _state.update(block)

    @Synchronized
    fun flush() {
        // Read the live state inside the write lock so a pending debounce cannot overwrite a restore.
        save(_state.value)
    }

    @Synchronized
    private fun save(value: T) {
        val tmp = File(file.parentFile, file.name + ".tmp")
        tmp.writeText(json.encodeToString(serializer, value))
        // Settings can contain a YouTube cookie: keep it owner-only on POSIX systems.
        runCatching { java.nio.file.Files.setPosixFilePermissions(tmp.toPath(), java.nio.file.attribute.PosixFilePermissions.fromString("rw-------")) }
        try {
            java.nio.file.Files.move(tmp.toPath(), file.toPath(), java.nio.file.StandardCopyOption.REPLACE_EXISTING, java.nio.file.StandardCopyOption.ATOMIC_MOVE)
        } catch (_: java.nio.file.AtomicMoveNotSupportedException) {
            java.nio.file.Files.move(tmp.toPath(), file.toPath(), java.nio.file.StandardCopyOption.REPLACE_EXISTING)
        }
    }

    companion object {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    }
}

object Stores {
    val recognition = JsonStore(Paths.dir.resolve("recognition.json"), { emptyList() },
        kotlinx.serialization.builtins.ListSerializer(com.utaloom.recognition.RecognitionResult.serializer()))
    val settings = JsonStore(Paths.dir.resolve("settings.json"), ::Settings, Settings.serializer())
    val library = JsonStore(Paths.dir.resolve("library.json"), ::LibraryState, LibraryState.serializer())
    val queue = JsonStore(Paths.dir.resolve("queue.json"), ::PersistedQueue, PersistedQueue.serializer())

    init {
        val normalized = settings.value.normalizeLegacyLtServerUrl()
        if (normalized != settings.value) {
            settings.update { normalized }
            settings.flush()
        }
    }

    fun flushAll() {
        settings.flush(); library.flush(); queue.flush(); recognition.flush()
    }
}

object Library {
    private val store get() = Stores.library

    fun isLiked(id: String) = store.value.liked.any { it.id == id }

    @Synchronized fun toggleLike(song: Song) {
        val account = Stores.settings.value
        val desired = !isLiked(song.id)
        store.update { s -> s.copy(liked = if (desired) listOf(song) + s.liked.filterNot { it.id == song.id } else s.liked.filterNot { it.id == song.id }) }
        if (account.autoDownloadOnLike && desired) com.utaloom.playback.Downloads.download(listOf(song))
        if (account.syncAccountLikes) AccountSync.enqueueLike(song, desired, account)
    }

    fun addHistory(song: Song) {
        if (Stores.settings.value.pauseHistory) return
        store.update { s ->
            s.copy(
                history = (listOf(song) + s.history.filterNot { it.id == song.id }).take(1000),
                playCounts = s.playCounts + (song.id to ((s.playCounts[song.id] ?: 0).coerceIn(0, Int.MAX_VALUE - 1) + 1)),
                songCatalog = s.songCatalog + (song.id to song),
            )
        }
    }

    fun clearHistory() = store.update { it.copy(history = emptyList()) }

    /** Player supplies elapsed actively playing time, never seek position or track duration. */
    fun recordListening(song: Song, elapsedMs: Long) {
        if (elapsedMs <= 0 || Stores.settings.value.pauseHistory) return
        val day = java.time.LocalDate.now().toString()
        fun add(old: Long) = if (old > Long.MAX_VALUE - elapsedMs) Long.MAX_VALUE else old + elapsedMs
        store.update { s ->
            if (Stores.settings.value.pauseHistory) s else s.copy(
                listenedMsBySong = s.listenedMsBySong + (song.id to add(s.listenedMsBySong[song.id] ?: 0)),
                listeningByDay = s.listeningByDay + (day to add(s.listeningByDay[day] ?: 0)),
                listeningDays = s.listeningDays + (day to (s.listeningDays[day].orEmpty() + (song.id to add(s.listeningDays[day]?.get(song.id) ?: 0)))),
                songCatalog = s.songCatalog + (song.id to song),
            )
        }
    }

    fun clearListeningHistory() = store.update {
        it.copy(history = emptyList(), playCounts = emptyMap(), listenedMsBySong = emptyMap(), listeningByDay = emptyMap(), listeningDays = emptyMap(), songCatalog = emptyMap())
    }

    fun addSearch(q: String) {
        if (Stores.settings.value.pauseSearchHistory || q.isBlank()) return
        store.update { s -> s.copy(searchHistory = (listOf(q) + s.searchHistory.filterNot { it == q }).take(50)) }
    }

    fun removeSearch(q: String) = store.update { s -> s.copy(searchHistory = s.searchHistory - q) }

    fun createPlaylist(name: String, songs: List<Song> = emptyList()): String {
        val id = "LP" + java.util.UUID.randomUUID().toString()
        store.update { it.copy(playlists = it.playlists + LocalPlaylist(id, name, songs)) }
        return id
    }

    fun renamePlaylist(id: String, name: String) = editPlaylist(id) { it.copy(name = name) }
    fun deletePlaylist(id: String) = store.update { s -> s.copy(playlists = s.playlists.filterNot { it.id == id }, speedDial = s.speedDial.filterNot { it.kind == "local" && it.ref.id == id }) }
    fun addToPlaylist(id: String, songs: List<Song>) = editPlaylist(id) { p ->
        p.copy(songs = p.songs + songs.filter { n -> p.songs.none { it.id == n.id } })
    }
    fun removeFromPlaylist(id: String, songId: String) = editPlaylist(id) { p -> p.copy(songs = p.songs.filterNot { it.id == songId }) }
    fun moveInPlaylist(id: String, from: Int, to: Int) = editPlaylist(id) { p ->
        p.copy(songs = p.songs.toMutableList().apply { add(to.coerceIn(0, size - 1), removeAt(from)) })
    }

    private fun editPlaylist(id: String, f: (LocalPlaylist) -> LocalPlaylist) =
        store.update { s -> s.copy(playlists = s.playlists.map { if (it.id == id) f(it) else it }) }

    fun toggleSaved(kind: String, ref: SavedRef) = store.update { s ->
        fun List<SavedRef>.toggle() = if (any { it.id == ref.id }) filterNot { it.id == ref.id } else listOf(ref) + this
        when (kind) {
            "album" -> s.copy(savedAlbums = s.savedAlbums.toggle())
            "artist" -> s.copy(savedArtists = s.savedArtists.toggle())
            else -> s.copy(savedPlaylists = s.savedPlaylists.toggle())
        }
    }

    fun isSaved(kind: String, id: String) = when (kind) {
        "album" -> store.value.savedAlbums
        "artist" -> store.value.savedArtists
        else -> store.value.savedPlaylists
    }.any { it.id == id }

    fun setDownloaded(id: String, path: String?, song: Song? = null) = store.update { s ->
        s.copy(
            downloaded = if (path == null) s.downloaded - id else s.downloaded + (id to path),
            downloadedSongs = when {
                path == null -> s.downloadedSongs - id
                song != null -> s.downloadedSongs + (id to song)
                else -> s.downloadedSongs
            },
        )
    }
}
