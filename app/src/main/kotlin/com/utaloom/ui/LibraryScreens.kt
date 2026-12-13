package com.utaloom.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.QueueMusic
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.*
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.utaloom.data.Library
import com.utaloom.data.LibraryState
import com.utaloom.data.LocalPlaylist
import com.utaloom.data.SavedRef
import com.utaloom.data.Song
import com.utaloom.data.Stores
import com.utaloom.data.toSong
import com.utaloom.data.PlaylistImports
import com.utaloom.data.FilePlaylist
import com.utaloom.data.FilePlaylistImport
import com.utaloom.data.RemoteImport
import com.utaloom.playback.Downloads
import com.utaloom.playback.Player
import com.utaloom.innertube.YouTube
import com.utaloom.innertube.models.SongItem
import com.utaloom.innertube.models.YTItem
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import java.util.Locale
import com.utaloom.platform.readPlaylistText
import com.utaloom.platform.readPlaylistSource
import com.utaloom.platform.writePlaylistText

private val playlistJson = Json { ignoreUnknownKeys = true; prettyPrint = true; encodeDefaults = true }
private const val maxPlaylistBytes = 10 * 1024 * 1024

internal fun playlistNameError(name: String): String? = when {
    name.trim().isEmpty() -> "Enter a playlist name"
    name.trim().length > 200 -> "Use a name of 200 characters or fewer"
    name.any { it.isISOControl() } -> "The name cannot contain control characters"
    else -> null
}

internal fun decodePlaylist(text: String): LocalPlaylist {
    require(text.toByteArray(Charsets.UTF_8).size <= maxPlaylistBytes) { "Playlist JSON is too large (10 MiB maximum)" }
    val p = try { playlistJson.decodeFromString(LocalPlaylist.serializer(), text) }
    catch (_: Exception) { throw IllegalArgumentException("Invalid playlist JSON. Export a Utaloom playlist to see the format.") }
    require(playlistNameError(p.name) == null) { playlistNameError(p.name).orEmpty() }
    require(p.songs.size <= 20_000) { "A playlist can contain at most 20,000 songs" }
    p.songs.forEach { song ->
        require(song.id.matches(Regex("[A-Za-z0-9_-]{1,128}"))) { "A song has an invalid ID" }
        require(song.title.isNotBlank() && song.title.length <= 2000 && song.title.none { it.isISOControl() }) { "A song has an invalid title" }
        require(song.artists.size <= 100 && song.artists.all { it.length <= 500 && it.none { c -> c.isISOControl() } }) { "A song has invalid artists" }
        require(song.duration == null || song.duration in 0..604_800) { "A song has an invalid duration" }
        require(listOfNotNull(song.thumbnail).all { it.isEmpty() || (it.length <= 4096 && (it.startsWith("https://") || it.startsWith("http://"))) }) { "A song has an invalid thumbnail URL" }
    }
    require(p.songs.distinctBy { it.id }.size == p.songs.size) { "Duplicate song IDs found. No songs were imported." }
    return p.copy(name = p.name.trim())
}

private suspend fun readPlaylistFile(): LocalPlaylist? = readPlaylistText(maxPlaylistBytes)?.let(::decodePlaylist)

private suspend fun exportPlaylist(p: LocalPlaylist): Boolean =
    writePlaylistText(p.name, playlistJson.encodeToString(LocalPlaylist.serializer(), p))

private fun knownSongs(lib: LibraryState): List<Song> =
    (lib.history + lib.liked + lib.playlists.flatMap { it.songs } + lib.downloadedSongs.values + lib.songCatalog.values + Stores.queue.value.songs).distinctBy { it.id }

internal fun downloadedSongs(lib: LibraryState): List<Song> {
    val known = knownSongs(lib).associateBy { it.id }
    return lib.downloaded.keys.map { lib.downloadedSongs[it] ?: known[it] ?: Song(it, it, emptyList()) }
}

private fun visibleSongs(songs: List<Song>, query: String, sort: String, hideExplicit: Boolean): List<Song> {
    val filtered = songs.filterContent(Stores.settings.value.copy(hideExplicit = hideExplicit)).filter { (query.isBlank() || "${it.title} ${it.artistText} ${it.album.orEmpty()}".contains(query.trim(), true)) }
    return when (sort) {
        "Title" -> filtered.sortedBy { it.title.lowercase(Locale.ROOT) }
        "Artist" -> filtered.sortedWith(compareBy<Song> { it.artistText.lowercase(Locale.ROOT) }.thenBy { it.title.lowercase(Locale.ROOT) })
        "Duration" -> filtered.sortedByDescending { it.duration ?: 0 }
        else -> filtered
    }
}

@Composable
private fun LibrarySelect(value: String, options: List<String>, onSelect: (String) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        if (isUtaloomGlass) GlassCatalogAction(value, { open = true }, dropdown = true)
        else {
            val interaction = rememberControlInteraction()
            OutlinedButton({ open = true }, Modifier.desktopControl(interaction), interactionSource = interaction) { Text(tr(value)); Icon(Icons.Default.ArrowDropDown, null) }
        }
        DropdownMenu(open, { open = false }) {
            options.forEach { option -> DropdownMenuItem({ Text(tr(option)) }, { onSelect(option); open = false }, modifier = Modifier.pointerHoverIcon(PointerIcon.Hand)) }
        }
    }
}

@Composable
private fun LibrarySearch(query: String, onQuery: (String) -> Unit, sort: String, onSort: (String) -> Unit, options: List<String> = listOf("Original order", "Title", "Artist", "Duration")) {
    val glass = isUtaloomGlass
    @Composable
    fun SearchField(modifier: Modifier) {
        if (glass) return GlassSearchField(query, onQuery, "Search this collection", modifier)
        OutlinedTextField(query, onQuery, modifier, label = { Text(tr("Search this collection")) }, singleLine = true,
            shape = MaterialTheme.shapes.extraSmall,
            leadingIcon = { Icon(Icons.Default.Search, null) }, trailingIcon = { if (query.isNotEmpty()) IconButton({ onQuery("") }, Modifier.pointerHoverIcon(PointerIcon.Hand)) { Icon(Icons.Default.Close, tr("Clear search")) } })
    }
    BoxWithConstraints(Modifier.fillMaxWidth().padding(vertical = 8.dp)) {
        val edge = if (glass) glassGutter(maxWidth) else 24.dp
        val fieldRow = Modifier.fillMaxWidth().padding(horizontal = edge)
        if (maxWidth - edge * 2 < 552.dp) Column(fieldRow, verticalArrangement = Arrangement.spacedBy(8.dp)) {
            SearchField(Modifier.fillMaxWidth())
            LibrarySelect(sort, options, onSort)
        } else Row(fieldRow, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            SearchField(Modifier.weight(1f))
            LibrarySelect(sort, options, onSort)
        }
    }
}

@Composable
private fun GlassLibraryMessage(icon: ImageVector, message: String, action: (@Composable () -> Unit)? = null) {
    Column(Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 36.dp),
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Icon(icon, null, Modifier.size(44.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(tr(message), Modifier.widthIn(max = 380.dp), textAlign = TextAlign.Center,
            color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyLarge)
        action?.invoke()
    }
}

@Composable
private fun SongsHeader(title: String, songs: List<Song>, showControls: Boolean, artwork: (@Composable () -> Unit)? = null) {
    if (isUtaloomGlass) {
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            val edge = glassGutter(maxWidth)
            Column(Modifier.padding(horizontal = edge, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                    artwork?.invoke()
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(title, style = MaterialTheme.typography.headlineLarge, modifier = Modifier.semantics { heading() })
                        if (showControls) Text(tr(collectionSummary(songs)),
                            color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
                    }
                }
                if (showControls) {
                    Spacer(Modifier.height(4.dp))
                    GlassCatalogTransport(songs.isNotEmpty(),
                        onPlay = { Player.playQueue(songs, title = title) },
                        onShuffle = { Player.playQueue(songs, songs.indices.random(), title, shuffle = true) },
                    ) {
                        GlassCatalogIcon(Icons.AutoMirrored.Filled.QueueMusic, "Add to queue", { Player.addToQueue(songs) }, songs.isNotEmpty())
                        GlassCatalogIcon(Icons.Default.Download, "Download visible songs", { Downloads.download(songs) }, songs.isNotEmpty())
                    }
                }
            }
        }
        return
    }
    Column(Modifier.fillMaxWidth().padding(24.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(title, style = MaterialTheme.typography.headlineLarge, modifier = Modifier.semantics { heading() })
        Text(tr("${songs.size} songs • ${formatTime(songs.sumOf { (it.duration ?: 0) * 1000L })}"), color = MaterialTheme.colorScheme.onSurfaceVariant)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Button({ Player.playQueue(songs, title = title) }, enabled = songs.isNotEmpty()) { Icon(Icons.Default.PlayArrow, null); Text(tr("Play")) }
            OutlinedButton({ Player.playQueue(songs, songs.indices.random(), title, shuffle = true) }, enabled = songs.isNotEmpty()) { Icon(Icons.Default.Shuffle, null); Text(tr("Shuffle")) }
            OutlinedButton({ Player.addToQueue(songs) }, enabled = songs.isNotEmpty()) { Text(tr("Add to queue")) }
            IconButton({ Downloads.download(songs) }, enabled = songs.isNotEmpty()) { Icon(Icons.Default.Download, tr("Download visible songs")) }
        }
    }
}

@Composable
private fun PlaylistNameDialog(title: String, initial: String = "", onDismiss: () -> Unit, onSave: (String) -> Unit) {
    var name by remember { mutableStateOf(initial) }
    val error = playlistNameError(name)
    AlertDialog(onDismissRequest = onDismiss, title = { Text(tr(title)) }, text = {
        OutlinedTextField(name, { name = it }, Modifier.fillMaxWidth(), label = { Text(tr("Playlist name")) }, singleLine = true,
            isError = name.isNotEmpty() && error != null, supportingText = { Text(error ?: "${name.trim().length}/200") })
    }, confirmButton = { TextButton({ onSave(name.trim()); onDismiss() }, enabled = error == null) { Text(tr("Save")) } },
        dismissButton = { TextButton(onDismiss) { Text(tr("Cancel")) } })
}

@Composable
private fun LibraryConfirm(title: String, message: String, onDismiss: () -> Unit, onConfirm: () -> Unit) {
    AlertDialog(onDismissRequest = onDismiss, title = { Text(tr(title), maxLines = 3, overflow = TextOverflow.Ellipsis) }, text = { VScrollBox { Text(tr(message)) } },
        confirmButton = { TextButton({ onConfirm(); onDismiss() }) { Text(tr("Confirm"), color = MaterialTheme.colorScheme.error) } },
        dismissButton = { TextButton(onDismiss) { Text(tr("Cancel")) } })
}

@Composable
fun LibraryScreen() {
    val lib by Stores.library.state.collectAsState()
    val settings by Stores.settings.state.collectAsState()
    val glass = isUtaloomGlass
    var account by remember { mutableStateOf(false) }
    var filter by remember { mutableStateOf("All") }
    var query by remember { mutableStateOf("") }
    var sort by remember { mutableStateOf("Recent first") }
    var create by remember { mutableStateOf(false) }
    var imported by remember { mutableStateOf<LocalPlaylist?>(null) }
    var fileBusy by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<String?>(null) }
    var linkImport by remember { mutableStateOf(false) }
    var fileImport by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    fun importJson() {
        fileBusy = true
        scope.launch {
            try { imported = readPlaylistFile() }
            catch (e: CancellationException) { throw e }
            catch (_: Exception) { message = "Could not import playlist. Check that the file is valid Utaloom JSON." }
            finally { fileBusy = false }
        }
    }
    @Composable
    fun LibraryActions(compact: Boolean = false) {
        if (glass) {
            if (filter == "Playlists" || filter == "Local playlists" || filter == "Saved playlists") {
                if (compact) GlassCatalogIcon(Icons.Default.Add, "New playlist", { create = true })
                else GlassCatalogAction("New playlist", { create = true }, icon = Icons.Default.Add)
            }
            var open by remember { mutableStateOf(false) }
            Box {
                val label = if (fileBusy) "Importing…" else "Import playlist"
                if (compact) GlassCatalogIcon(Icons.Default.FileUpload, label, { open = true }, enabled = !fileBusy)
                else GlassCatalogAction(label, { open = true }, icon = Icons.Default.FileUpload, enabled = !fileBusy, dropdown = true)
                DropdownMenu(open, { open = false }) {
                    DropdownMenuItem({ Text("Utaloom JSON") }, { open = false; importJson() }, modifier = Modifier.pointerHoverIcon(PointerIcon.Hand))
                    DropdownMenuItem({ Text("Spotify CSV / M3U") }, { open = false; fileImport = true }, modifier = Modifier.pointerHoverIcon(PointerIcon.Hand))
                    DropdownMenuItem({ Text(tr(if (settings.offlineMode) "Spotify / YT Music link (online only)" else "Spotify / YT Music link")) },
                        { open = false; linkImport = true }, enabled = !settings.offlineMode, modifier = Modifier.pointerHoverIcon(if (settings.offlineMode) PointerIcon.Default else PointerIcon.Hand))
                }
            }
        } else {
            var open by remember { mutableStateOf(false) }
            Box {
                OutlinedButton({ open = true }, enabled = !fileBusy) { Text(tr(if (fileBusy) "Importing…" else "Import playlist")); Icon(Icons.Default.ArrowDropDown, null) }
                DropdownMenu(open, { open = false }) {
                    DropdownMenuItem({ Text("Utaloom JSON") }, { open = false; importJson() })
                    DropdownMenuItem({ Text("Spotify CSV / M3U") }, { open = false; fileImport = true })
                    DropdownMenuItem({ Text(tr(if (settings.offlineMode) "Spotify / YT Music link (online only)" else "Spotify / YT Music link")) },
                        { open = false; linkImport = true }, enabled = !settings.offlineMode)
                }
            }
            if (filter != "All") TextButton({ create = true }) { Text(tr("New playlist")) }
        }
    }
    fun openCollection(value: String) { filter = value; query = "" }
    @Composable
    fun Header() {
        if (!account && filter != "All") {
            Row(Modifier.fillMaxWidth().padding(start = 8.dp, end = 16.dp, top = 4.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                val interaction = rememberControlInteraction()
                IconButton({ openCollection("All") }, Modifier.desktopControl(interaction), interactionSource = interaction) { Icon(Icons.Default.ArrowBack, tr("Back to library")) }
                Text(tr(when (filter) { "Saved albums" -> "Albums"; "Saved artists" -> "Artists"; else -> filter }),
                    Modifier.weight(1f).padding(start = 4.dp).semantics { heading() }, style = MaterialTheme.typography.headlineMedium,
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        // Switch collection sources without crowding the artwork or losing the import menu on narrow windows.
        if (glass) {
            BoxWithConstraints(Modifier.fillMaxWidth()) {
                val edge = glassGutter(maxWidth)
                val compact = maxWidth < 640.dp * LocalDensity.current.fontScale
                FlowRow(Modifier.fillMaxWidth().padding(horizontal = edge, vertical = 4.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    GlassCatalogAction("On this device", { account = false }, selected = !account)
                    GlassCatalogAction("YouTube account", { account = true }, selected = account)
                    if (!account) LibraryActions(compact)
                }
            }
            return
        }
        FlowRow(Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            val localInteraction = rememberControlInteraction()
            FilterChip(!account, { account = false }, { Text(tr("On this device")) }, modifier = Modifier.desktopControl(localInteraction), interactionSource = localInteraction)
            val accountInteraction = rememberControlInteraction()
            FilterChip(account, { account = true }, { Text(tr("YouTube account")) }, modifier = Modifier.desktopControl(accountInteraction), interactionSource = accountInteraction)
            if (!account) LibraryActions()
        }
    }
    if (account) AccountLibrary(Modifier.fillMaxSize(), header = { Header() })
    else VScrollColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 32.dp)) {
        item { Header() }
        if (filter == "All") {
            item { AndroidLibraryLinks(::openCollection) }
            item {
                FlowRow(Modifier.fillMaxWidth().padding(horizontal = 16.dp)) {
                    TextButton({ Nav.go(Screen.Spotify()) }) { Text(tr("Spotify Library")) }
                    TextButton({ Nav.go(Screen.SongList("Cached songs", "cache")) }) { Text(tr("Cached songs")) }
                }
            }
            item {
                if (glass) GlassLibraryShortcuts()
                else FlowRow(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    TextButton({ Nav.go(Screen.SongList("Liked songs", "liked")) }, Modifier.pointerHoverIcon(PointerIcon.Hand)) { Text(tr("Liked songs")) }
                    TextButton({ Nav.go(Screen.SongList("Most played", "top")) }, Modifier.pointerHoverIcon(PointerIcon.Hand)) { Text(tr("Most played")) }
                    TextButton({ Nav.go(Screen.Statistics) }, Modifier.pointerHoverIcon(PointerIcon.Hand)) { Text(tr("Statistics")) }
                    TextButton({ Nav.go(Screen.Encore) }, Modifier.pointerHoverIcon(PointerIcon.Hand)) { Text(tr("Listening recap")) }
                }
            }
            item { AndroidPlaylistShelf(lib.playlists.asReversed(), lib.savedPlaylists, settings.hideExplicit, { create = true }, { openCollection("Playlists") }) }
            if (lib.savedAlbums.isNotEmpty()) item { AndroidSavedLibraryShelf("Albums", "album", lib.savedAlbums) { openCollection("Saved albums") } }
            if (lib.savedArtists.isNotEmpty()) item { AndroidSavedLibraryShelf("Artists", "artist", lib.savedArtists) { openCollection("Saved artists") } }
        } else {
            if (!glass) item {
                FlowRow(Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton({ Nav.go(Screen.SongList("Songs", "library")) }) { Text(tr("Songs")) }
                    OutlinedButton({ Nav.go(Screen.SongList("Liked songs", "liked")) }) { Text(tr("Liked (${lib.liked.size})")) }
                    OutlinedButton({ Nav.go(Screen.SongList("Listening history", "history")) }) { Text(tr("History (${lib.history.size})")) }
                    OutlinedButton({ Nav.go(Screen.SongList("Downloads", "downloads")) }) { Text(tr("Downloads (${lib.downloaded.size})")) }
                    TextButton({ Nav.go(Screen.SongList("Most played", "top")) }) { Text(tr("Most played")) }
                    TextButton({ Nav.go(Screen.Statistics) }) { Text(tr("Statistics")) }
                }
            }
            item {
                Row(Modifier.padding(horizontal = 24.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    LibrarySelect(filter, listOf("All", "Playlists", "Local playlists", "Saved albums", "Saved artists", "Saved playlists"), ::openCollection)
                }
            }
            item { LibrarySearch(query, { query = it }, sort, { sort = it }, listOf("Recent first", "Title")) }
            if (filter == "All" || filter == "Playlists" || filter == "Local playlists") {
                val local = libraryLocalPlaylists(lib.playlists, query, sort)
                if (!glass || filter != "Local playlists") item { SectionTitle("Local playlists") }
                if (local.isEmpty()) item { Text(tr(if (query.isBlank()) "No playlists here. Create one or import a playlist." else "No playlists match your search."), Modifier.padding(24.dp), color = MaterialTheme.colorScheme.onSurfaceVariant) }
                items(local, key = { "local-${it.id}" }) { p ->
                    val interaction = rememberControlInteraction()
                    Surface(onClick = { Nav.go(Screen.LocalPlaylist(p.id)) }, modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp).desktopControl(interaction),
                        shape = RoundedCornerShape(10.dp), color = Color.Transparent, interactionSource = interaction) {
                        Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                            if (glass) AndroidPlaylistArtwork(p.songs, 56.dp, settings.hideExplicit)
                            else Thumb(p.songs.firstOrNull { !settings.hideExplicit || !it.explicit }?.thumbnail, 56.dp)
                            Column(Modifier.weight(1f)) {
                                Text(p.name, maxLines = 1, overflow = TextOverflow.Ellipsis,
                                    style = if (glass) MaterialTheme.typography.titleMedium else LocalTextStyle.current)
                                Text(tr(if (glass) collectionSummary(p.songs) else "${p.songs.size} songs"), style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            Icon(Icons.Default.ChevronRight, null)
                        }
                    }
                }
            }
            listOf(Triple("Saved albums", "album", lib.savedAlbums), Triple("Saved artists", "artist", lib.savedArtists), Triple("Saved playlists", "playlist", lib.savedPlaylists)).forEach { (title, kind, refs) ->
                if (filter == "All" || filter == title || (filter == "Playlists" && kind == "playlist")) {
                    val shown = librarySavedRefs(refs, query, sort)
                    if (!glass || filter != title) item { SectionTitle(title) }
                    if (shown.isEmpty()) item { Text(tr(if (query.isBlank()) "Nothing saved yet. Save $kind collections while browsing YouTube Music." else "No saved collections match your search."),
                        Modifier.padding(horizontal = 24.dp, vertical = 12.dp), color = MaterialTheme.colorScheme.onSurfaceVariant) }
                    items(shown, key = { "$kind-${it.id}" }) { SavedLibraryRow(kind, it) }
                }
            }
        }
    }
    if (create) PlaylistNameDialog("New playlist", onDismiss = { create = false }) { Nav.go(Screen.LocalPlaylist(Library.createPlaylist(it))) }
    if (linkImport) LinkImportDialog { linkImport = false }
    if (fileImport) FileImportDialog({ fileImport = false }) { p -> Nav.go(Screen.LocalPlaylist(Library.createPlaylist(p.name, p.songs))) }
    imported?.let { p -> AlertDialog(onDismissRequest = { imported = null }, title = { Text(tr("Import {0}?", p.name)) },
        text = { Text(tr("Create a new local playlist with {0} songs. Existing playlists will not be changed.", p.songs.size)) },
        confirmButton = { TextButton({ Nav.go(Screen.LocalPlaylist(Library.createPlaylist(p.name, p.songs))); imported = null }) { Text(tr("Import")) } },
        dismissButton = { TextButton({ imported = null }) { Text(tr("Cancel")) } }) }
    message?.let { msg -> AlertDialog(onDismissRequest = { message = null }, text = { Text(tr(msg)) }, confirmButton = { TextButton({ message = null }) { Text("OK") } }) }
}

@Composable
private fun SavedLibraryRow(kind: String, ref: SavedRef) {
    val interaction = rememberControlInteraction()
    Surface(onClick = { Nav.go(savedLibraryDestination(kind, ref)) },
        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp).desktopControl(interaction), shape = RoundedCornerShape(10.dp),
        color = Color.Transparent, interactionSource = interaction) {
        Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            Thumb(ref.thumbnail, 56.dp, if (isUtaloomGlass && kind == "artist") CircleShape else RoundedCornerShape(8.dp))
            Column(Modifier.weight(1f)) {
                Text(ref.title, style = if (isUtaloomGlass) MaterialTheme.typography.titleMedium else MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                ref.subtitle?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis) }
            }
            val unsaveInteraction = rememberControlInteraction()
            IconButton({ Library.toggleSaved(kind, ref) }, Modifier.desktopControl(unsaveInteraction), interactionSource = unsaveInteraction) {
                Icon(Icons.Default.Favorite, "Unsave ${ref.title}", tint = MaterialTheme.colorScheme.primary)
            }
        }
    }
}

@Composable
private fun AccountLibrary(modifier: Modifier, header: @Composable () -> Unit) {
    val settings by Stores.settings.state.collectAsState()
    val glass = isUtaloomGlass
    var tab by remember { mutableStateOf("Playlists") }
    var query by remember { mutableStateOf("") }
    var sort by remember { mutableStateOf("Original order") }
    var entries by remember { mutableStateOf<List<YTItem>>(emptyList()) }
    var continuation by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var refresh by remember { mutableIntStateOf(0) }
    val scope = rememberCoroutineScope()
    LaunchedEffect(tab, settings.cookie, settings.contentLanguage, settings.contentCountry, settings.offlineMode, refresh) {
        entries = emptyList(); continuation = null; error = null; busy = false
        if (settings.offlineMode || settings.cookie == null) return@LaunchedEffect
        busy = true
        try {
            val browseId = when (tab) { "Songs" -> "FEmusic_liked_videos"; "Albums" -> "FEmusic_liked_albums"; "Artists" -> "FEmusic_library_corpus_track_artists"; else -> "FEmusic_liked_playlists" }
            val page = withContext(Dispatchers.IO) { YouTube.library(browseId).getOrThrow() }
            entries = page.items.distinctBy { it.id }; continuation = page.continuation
        } catch (e: CancellationException) { throw e }
        catch (_: Exception) { error = "Could not load your account library. Check your connection or sign in again." }
        finally { busy = false }
    }
    val shown = entries.filterContent(settings).filter { (query.isBlank() || "${it.title} ${it.subtitle()}".contains(query.trim(), true)) }
        .let { if (sort == "Title") it.sortedBy { item -> item.title.lowercase(Locale.ROOT) } else it }
    val songs = shown.filterIsInstance<SongItem>().map { it.toSong() }
    VScrollColumn(modifier, contentPadding = PaddingValues(bottom = 32.dp)) {
        item { header() }
        if (settings.offlineMode) {
            item {
                val message = "Account collections need a connection. Your local playlists and downloaded songs remain available."
                val open = { Nav.go(Screen.SongList("Downloads", "downloads")) }
                if (glass) GlassLibraryMessage(Icons.Default.WifiOff, message) {
                    GlassCatalogAction("Open downloads", open, icon = Icons.Default.Download)
                } else Column {
                    Text(tr(message), Modifier.padding(24.dp))
                    TextButton(open, Modifier.padding(horizontal = 24.dp).pointerHoverIcon(PointerIcon.Hand)) { Text(tr("Open downloads")) }
                }
            }
            return@VScrollColumn
        }
        if (settings.cookie == null) {
            item {
                val message = "Sign in from Settings to access your YouTube Music library."
                val open = { Nav.go(Screen.Settings) }
                if (glass) GlassLibraryMessage(Icons.Default.AccountCircle, message) {
                    GlassCatalogAction("Open Settings", open, icon = Icons.Default.Settings)
                } else Column {
                    Text(tr(message), Modifier.padding(24.dp))
                    TextButton(open, Modifier.padding(horizontal = 24.dp)) { Text(tr("Open Settings")) }
                }
            }
            return@VScrollColumn
        }
        item {
            FlowRow(Modifier.fillMaxWidth().padding(horizontal = 24.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                listOf("Playlists", "Songs", "Albums", "Artists").forEach { name ->
                    if (glass) GlassCatalogAction(name, { tab = name }, selected = tab == name)
                    else FilterChip(tab == name, { tab = name }, { Text(name) })
                }
                IconButton({ refresh++ }, enabled = !busy) { Icon(Icons.Default.Refresh, tr("Refresh account library")) }
            }
        }
        item { LibrarySearch(query, { query = it }, sort, { sort = it }, listOf("Original order", "Title")) }
        items(shown, key = { it.id }) { ItemRow(it, songs, "YouTube $tab") }
        if (shown.isEmpty() && !busy && error == null) item { Text(tr("No items in this collection."), Modifier.padding(24.dp)) }
        if (busy) item { Loading(Modifier.fillMaxWidth().height(80.dp)) }
        error?.let { msg -> item { Column(Modifier.padding(24.dp)) { Text(tr(msg), color = MaterialTheme.colorScheme.error); TextButton({ refresh++ }) { Text(tr("Retry")) } } } }
        if (continuation != null && !busy) item {
            TextButton({
                val token = continuation ?: return@TextButton
                val currentTab = tab
                busy = true; error = null
                scope.launch {
                    try {
                        val page = withContext(Dispatchers.IO) { YouTube.libraryContinuation(token).getOrThrow() }
                        if (tab == currentTab) { entries = (entries + page.items).distinctBy { it.id }; continuation = page.continuation?.takeIf { it != token } }
                    } catch (e: CancellationException) { throw e }
                    catch (_: Exception) { if (tab == currentTab) error = "Could not load more items. Try again." }
                    finally { if (tab == currentTab) busy = false }
                }
            }, Modifier.padding(horizontal = 24.dp)) { Text(tr("Load more")) }
        }
    }
}

@Composable
fun SongListScreen(title: String, kind: String) {
    val lib by Stores.library.state.collectAsState()
    val settings by Stores.settings.state.collectAsState()
    val player by Player.state.collectAsState()
    var query by remember(kind) { mutableStateOf("") }
    var sort by remember(kind) { mutableStateOf("Original order") }
    var clear by remember { mutableStateOf(false) }
    val source = when (kind) {
        "library" -> libraryCollectionSongs(lib)
        "liked" -> lib.liked
        "history" -> lib.history
        "downloads" -> downloadedSongs(lib)
        "offline", "cache" -> {
            val tracks by com.utaloom.playback.streamCache.tracks.collectAsState()
            val owner = com.utaloom.playback.cacheOwner(settings)
            val downloads = if (kind == "offline") downloadedSongs(lib) else emptyList()
            (downloads + tracks.filter { it.owner == owner }.map { it.song }).distinctBy { it.id }
        }
        "top" -> knownSongs(lib).filter { (lib.playCounts[it.id] ?: 0) > 0 }.sortedByDescending { lib.playCounts[it.id] ?: 0 }
        else -> emptyList()
    }
    val shown = visibleSongs(source, query, sort, settings.hideExplicit)
    val glass = isUtaloomGlass
    VScrollColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 32.dp)) {
        item { SongsHeader(tr(title), shown, showControls = source.isNotEmpty()) }
        if (glass && source.isEmpty()) {
            item {
                val (icon, message) = when (kind) {
                    "cache" -> Icons.Default.MusicNote to "Complete streams will appear here."
                    "offline", "downloads" -> Icons.Default.Download to "Download songs to listen offline. They’ll appear here."
                    "liked" -> Icons.Default.FavoriteBorder to "Tap the heart on a song to save it here."
                    "history" -> Icons.Default.History to "Songs you play will appear here."
                    "top" -> Icons.Default.Equalizer to "Your most played songs will appear here."
                    else -> Icons.Default.MusicNote to "Like a song, add it to a playlist or download it to save it here."
                }
                GlassLibraryMessage(icon, message)
            }
            return@VScrollColumn
        }
        if (kind == "history") item { TextButton({ clear = true }, Modifier.padding(horizontal = 24.dp), enabled = lib.history.isNotEmpty()) { Text(tr("Clear listening history")) } }
        item { LibrarySearch(query, { query = it }, sort, { sort = it }) }
        if (shown.isEmpty()) item { Text(tr(if (query.isBlank()) "No songs here yet." else "No songs match your search."), Modifier.padding(24.dp), color = MaterialTheme.colorScheme.onSurfaceVariant) }
        itemsIndexed(shown, key = { _, song -> song.id }) { i, song -> SongRow(song, { Player.playQueue(shown, i, title) }, playing = player.current?.id == song.id,
            trailing = { if (kind == "top") Text(tr("${lib.playCounts[song.id] ?: 0} plays"), style = MaterialTheme.typography.bodySmall) }) }
    }
    if (clear) LibraryConfirm("Clear listening history?", "All locally recorded history, play counts and listening statistics will be removed. Liked songs and playlists are kept.", { clear = false }) {
        Library.clearListeningHistory()
    }
}

@Composable
fun LocalPlaylistScreen(id: String) {
    val lib by Stores.library.state.collectAsState()
    val settings by Stores.settings.state.collectAsState()
    val player by Player.state.collectAsState()
    val playlist = lib.playlists.firstOrNull { it.id == id }
    var query by remember(id) { mutableStateOf("") }
    var sort by remember(id) { mutableStateOf("Original order") }
    var rename by remember { mutableStateOf(false) }
    var delete by remember { mutableStateOf(false) }
    var remove by remember { mutableStateOf<Song?>(null) }
    var add by remember { mutableStateOf(false) }
    var imported by remember { mutableStateOf<LocalPlaylist?>(null) }
    var message by remember { mutableStateOf<String?>(null) }
    var fileBusy by remember { mutableStateOf(false) }
    var fileImport by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    if (playlist == null) return EmptyBox("This local playlist no longer exists.")
    val shown = visibleSongs(playlist.songs, query, sort, settings.hideExplicit)
    val glass = isUtaloomGlass
    fun exportJson() {
        fileBusy = true
        scope.launch {
            try { if (exportPlaylist(playlist)) message = "Playlist exported successfully." }
            catch (e: CancellationException) { throw e }
            catch (_: Exception) { message = "Export failed. Your original playlist was kept. Check the destination file before retrying." }
            finally { fileBusy = false }
        }
    }
    fun importJson() {
        fileBusy = true
        scope.launch {
            try { imported = readPlaylistFile() }
            catch (e: CancellationException) { throw e }
            catch (_: Exception) { message = "Import failed. Choose valid Utaloom JSON. No songs were changed." }
            finally { fileBusy = false }
        }
    }
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val compact = maxWidth < 600.dp * LocalDensity.current.fontScale
        val edge = if (glass) glassGutter(maxWidth - scrollBarReserve) else 24.dp
        VScrollColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 32.dp)) {
            item {
                SongsHeader(playlist.name, shown, showControls = playlist.songs.isNotEmpty()) {
                    if (playlist.songs.isNotEmpty()) AndroidPlaylistArtwork(playlist.songs, if (compact) 72.dp else 96.dp, settings.hideExplicit)
                }
            }
            item {
                FlowRow(Modifier.fillMaxWidth().padding(horizontal = edge),
                    horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    PinAction(com.utaloom.data.HomePin("local", SavedRef(id, playlist.name)))
                    if (glass) {
                        GlassCatalogAction("Add songs", { add = true }, icon = Icons.Default.Add)
                        GlassCatalogAction("Rename", { rename = true }, icon = Icons.Default.Edit)
                        var open by remember { mutableStateOf(false) }
                        Box {
                            GlassCatalogIcon(Icons.Default.MoreHoriz, "Playlist options", { open = true })
                            DropdownMenu(open, { open = false }) {
                                DropdownMenuItem({ Text(tr("Export JSON")) }, { open = false; exportJson() }, enabled = !fileBusy)
                                DropdownMenuItem({ Text(tr("Import songs")) }, { open = false; importJson() }, enabled = !fileBusy)
                                DropdownMenuItem({ Text(tr("Import CSV / M3U")) }, { open = false; fileImport = true }, enabled = !fileBusy)
                                HorizontalDivider()
                                DropdownMenuItem({ Text(tr("Delete"), color = MaterialTheme.colorScheme.error) }, { open = false; delete = true })
                            }
                        }
                    } else {
                        TextButton({ rename = true }) { Text(tr("Rename")) }
                        TextButton({ add = true }) { Text(tr("Add songs")) }
                        TextButton(::exportJson, enabled = !fileBusy) { Text(tr("Export JSON")) }
                        TextButton(::importJson, enabled = !fileBusy) { Text(tr("Import songs")) }
                        TextButton({ fileImport = true }, enabled = !fileBusy) { Text(tr("Import CSV / M3U")) }
                        TextButton({ delete = true }) { Text(tr("Delete"), color = MaterialTheme.colorScheme.error) }
                    }
                }
            }
            if (glass && playlist.songs.isEmpty()) {
                item { GlassLibraryMessage(Icons.AutoMirrored.Filled.QueueMusic, "Add songs from your library or import a playlist from Playlist options.") }
                return@VScrollColumn
            }
            item { LibrarySearch(query, { query = it }, sort, { sort = it }) }
            if (shown.isEmpty()) item { Text(tr(if (playlist.songs.isEmpty()) "Add songs from your library, search, or import a JSON playlist." else "No songs match the current filters."), Modifier.padding(24.dp), color = MaterialTheme.colorScheme.onSurfaceVariant) }
            val reorder = query.isBlank() && sort == "Original order" && (!settings.hideExplicit || playlist.songs.none { it.explicit })
            itemsIndexed(shown, key = { _, song -> song.id }) { i, song ->
                val original = if (reorder && shown.size != playlist.songs.size) playlist.songs.indexOfFirst { it.id == song.id } else i
                SongRow(song, { Player.playQueue(shown, i, playlist.name) }, index = i + 1, playing = player.current?.id == song.id,
                    extraMenu = { close ->
                        if (compact && reorder) {
                            if (original > 0) MenuItem("Move up", Icons.Default.ArrowUpward) { Library.moveInPlaylist(id, original, original - 1); close() }
                            if (original < playlist.songs.lastIndex) MenuItem("Move down", Icons.Default.ArrowDownward) { Library.moveInPlaylist(id, original, original + 1); close() }
                        }
                        MenuItem("Remove from this playlist", Icons.Default.Delete) { remove = song; close() }
                    },
                    trailing = if (compact || !reorder) null else ({
                        IconButton({ Library.moveInPlaylist(id, original, original - 1) }, enabled = original > 0) { Icon(Icons.Default.ArrowUpward, "Move ${song.title} up") }
                        IconButton({ Library.moveInPlaylist(id, original, original + 1) }, enabled = original < playlist.songs.lastIndex) { Icon(Icons.Default.ArrowDownward, "Move ${song.title} down") }
                    }))
            }
        }
    }
    if (rename) PlaylistNameDialog("Rename playlist", playlist.name, { rename = false }) { Library.renamePlaylist(id, it) }
    if (delete) LibraryConfirm("Delete ${playlist.name}?", "The local playlist will be permanently removed. Downloaded files and liked songs are kept. Export first if you need a backup.", { delete = false }) {
        Library.deletePlaylist(id); Nav.back()
    }
    remove?.let { song -> LibraryConfirm("Remove song?", "Remove ${song.title} from ${playlist.name}?", { remove = null }) { Library.removeFromPlaylist(id, song.id) } }
    if (add) AddPlaylistSongsDialog(id) { add = false }
    if (fileImport) FileImportDialog({ fileImport = false }) { p -> Library.addToPlaylist(id, p.songs) }
    imported?.let { p -> AlertDialog(onDismissRequest = { imported = null }, title = { Text(tr("Add songs from {0}?", p.name)) },
        text = { Text(tr("Add {0} new songs to {1}. Existing songs and their order will be kept.", p.songs.count { s -> playlist.songs.none { it.id == s.id } }, playlist.name)) },
        confirmButton = { TextButton({ Library.addToPlaylist(id, p.songs); imported = null }) { Text(tr("Add songs")) } },
        dismissButton = { TextButton({ imported = null }) { Text(tr("Cancel")) } }) }
    message?.let { msg -> AlertDialog(onDismissRequest = { message = null }, text = { Text(tr(msg)) }, confirmButton = { TextButton({ message = null }) { Text("OK") } }) }
}

@Composable
private fun AddPlaylistSongsDialog(id: String, onDismiss: () -> Unit) {
    val lib by Stores.library.state.collectAsState()
    val settings by Stores.settings.state.collectAsState()
    val glass = isUtaloomGlass
    val existing = lib.playlists.firstOrNull { it.id == id }?.songs.orEmpty().map { it.id }.toSet()
    var query by remember { mutableStateOf("") }
    var results by remember { mutableStateOf<List<Song>>(emptyList()) }
    var selected by remember { mutableStateOf<Set<String>>(emptySet()) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    val choices = (knownSongs(lib) + results).distinctBy { it.id }.filter { it.id !in existing && (!settings.hideExplicit || !it.explicit) && (query.isBlank() || "${it.title} ${it.artistText}".contains(query.trim(), true)) }
    val canSearch = !busy && query.trim().length in 1..200
    fun searchOnline() {
        if (!canSearch) return
        val q = query.trim()
        busy = true
        error = null
        scope.launch {
            try {
                Library.addSearch(q)
                results = withContext(Dispatchers.IO) { YouTube.search(q, YouTube.SearchFilter.FILTER_SONG).getOrThrow().items.filterIsInstance<SongItem>().map { it.toSong() } }
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) { error = "Search failed. Check your connection and try again." }
            finally { busy = false }
        }
    }
    AlertDialog(onDismissRequest = onDismiss, title = { Text(tr("Add songs")) }, text = {
        VScrollColumn(Modifier.widthIn(max = 520.dp).fillMaxWidth().heightIn(max = 350.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            item {
                if (glass) GlassSearchField(query, { query = it }, "Find songs",
                    onSearch = if (settings.offlineMode) null else ({ searchOnline() }))
                else OutlinedTextField(query, { query = it }, Modifier.fillMaxWidth(), singleLine = true, label = { Text(tr("Find songs")) })
            }
            item {
                val label = if (busy) "Searching…" else "Search YouTube Music"
                if (glass) GlassCatalogAction(label, ::searchOnline, icon = Icons.Default.Search, enabled = canSearch)
                else TextButton(::searchOnline, enabled = canSearch) { Text(tr(label)) }
            }
            error?.let { item { Text(tr(it), color = MaterialTheme.colorScheme.error) } }
            if (choices.isEmpty()) item { Text(tr("No matching songs. Search YouTube Music above."), Modifier.padding(12.dp)) }
            items(choices, key = { it.id }) { song ->
                val interaction = rememberControlInteraction()
                val row = if (glass) Modifier.desktopControl(interaction) else Modifier
                Row(row.fillMaxWidth().clickable(interaction, androidx.compose.foundation.LocalIndication.current) {
                    selected = if (song.id in selected) selected - song.id else selected + song.id
                }.padding(vertical = if (glass) 2.dp else 6.dp), verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(song.id in selected, { selected = if (it) selected + song.id else selected - song.id })
                    if (glass) {
                        Thumb(song.thumbnail, 42.dp)
                        Spacer(Modifier.width(10.dp))
                    }
                    Column(Modifier.weight(1f)) {
                        Text(song.title, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(song.artistText, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall,
                            color = if (glass) MaterialTheme.colorScheme.onSurfaceVariant else LocalContentColor.current)
                    }
                }
            }
        }
    }, confirmButton = { TextButton({ Library.addToPlaylist(id, (knownSongs(lib) + results).distinctBy { it.id }.filter { it.id in selected }); onDismiss() }, enabled = selected.isNotEmpty()) { Text(tr("Add {0} songs", selected.size)) } },
        dismissButton = { TextButton(onDismiss) { Text(tr("Cancel")) } })
}

@Composable
private fun FileImportDialog(onDismiss: () -> Unit, onImport: (LocalPlaylist) -> Unit) {
    val scope = rememberCoroutineScope()
    var source by remember { mutableStateOf<FilePlaylist?>(null) }
    var result by remember { mutableStateOf<RemoteImport?>(null) }
    var name by remember { mutableStateOf("") }
    var progress by remember { mutableStateOf<PlaylistImports.Progress?>(null) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var job by remember { mutableStateOf<Job?>(null) }
    fun dismiss() { job?.cancel(); onDismiss() }
    DisposableEffect(Unit) { onDispose { job?.cancel() } }
    AlertDialog(onDismissRequest = { dismiss() }, title = { Text(tr("Import Spotify CSV / M3U")) }, text = {
        Column(Modifier.widthIn(max = 520.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(tr("Choose an Exportify-style Spotify CSV or a UTF-8 M3U with YouTube video links only. Other URLs and local paths are rejected, never opened. Files are limited to 10 MiB / 20,000 tracks."), style = MaterialTheme.typography.bodySmall)
            OutlinedButton({
                busy = true
                error = null
                result = null
                source = null
                job = scope.launch {
                    try {
                        val file = readPlaylistSource(FilePlaylistImport.MAX_BYTES)
                        if (file != null) {
                            val parsed = withContext(Dispatchers.Default) { FilePlaylistImport.parse(file.text, "${file.name}.${file.extension}") }
                            source = parsed
                            name = parsed.name
                        }
                    } catch (e: CancellationException) { throw e }
                    catch (e: Exception) { error = (e as? IllegalArgumentException)?.message ?: "Could not read this UTF-8 playlist file." }
                    finally { busy = false }
                }
            }, enabled = !busy) { Text(tr("Choose file")) }
            source?.let { file ->
                OutlinedTextField(name, { name = it }, Modifier.fillMaxWidth(), singleLine = true, enabled = !busy && result == null,
                    label = { Text(tr("Playlist name")) }, isError = playlistNameError(name) != null,
                    supportingText = { Text(playlistNameError(name) ?: "${file.tracks.size} tracks parsed. No library changes yet.") })
                if (result == null && !busy) VScrollBox(Modifier.heightIn(max = 160.dp)) {
                    Column { file.tracks.take(5).forEach { Text("${it.title}${if (it.artist.isBlank()) "" else " • ${it.artist}"}", maxLines = 2, overflow = TextOverflow.Ellipsis) } }
                }
            }
            progress?.let { ImportProgress(it) }
            if (busy && progress == null) LinearProgressIndicator(Modifier.fillMaxWidth())
            result?.let { matched ->
                Text(tr("{0} unique matches, {1} not found. Nothing is saved until you confirm below.", matched.playlist.songs.size, matched.missing.size))
                if (matched.missing.isNotEmpty()) VScrollBox(Modifier.heightIn(max = 140.dp)) {
                    Column { matched.missing.take(20).forEach { Text(it, maxLines = 2, style = MaterialTheme.typography.bodySmall, overflow = TextOverflow.Ellipsis) } }
                }
            }
            if (source != null && result == null) Text(tr("Matching sends track titles and artists to YouTube Music. Cancel at any time without saving a partial playlist."), style = MaterialTheme.typography.bodySmall)
            error?.let { Text(tr(it), color = MaterialTheme.colorScheme.error) }
        }
    }, confirmButton = {
        val matched = result
        if (matched != null) TextButton({ onImport(matched.playlist); onDismiss() }, enabled = !busy && matched.playlist.songs.isNotEmpty()) { Text(tr("Import {0} songs", matched.playlist.songs.size)) }
        else TextButton({
            val file = source ?: return@TextButton
            busy = true
            error = null
            progress = PlaylistImports.Progress(0, file.tracks.size)
            job = scope.launch {
                try {
                    result = FilePlaylistImport.match(file.copy(name = name.trim()), onProgress = { done, total ->
                        scope.launch { progress = PlaylistImports.Progress(done, total) }
                    })
                } catch (_: TimeoutCancellationException) { error = "Matching timed out. Nothing was imported. Try again with a working connection." }
                catch (e: CancellationException) { throw e }
                catch (e: Exception) { error = "${(e as? IllegalArgumentException)?.message ?: "Matching failed. Check your connection."} Nothing was imported." }
                finally { busy = false; progress = null }
            }
        }, enabled = !busy && source != null && playlistNameError(name) == null) { Text(tr("Match on YouTube Music")) }
    }, dismissButton = { TextButton({ dismiss() }) { Text(tr("Cancel")) } })
}

@Composable
private fun LinkImportDialog(onDismiss: () -> Unit) {
    var url by remember { mutableStateOf("") }
    val progress by PlaylistImports.progress.collectAsState()
    // Finished or failed while the dialog is open: open the new playlist, the app shell shows the summary.
    LaunchedEffect(Unit) { PlaylistImports.events.collect { e -> if (e is PlaylistImports.Done) Nav.go(Screen.LocalPlaylist(e.playlistId)); onDismiss() } }
    val p = progress
    AlertDialog(onDismissRequest = { if (p == null) onDismiss() }, title = { Text(tr("Import playlist from link")) }, text = {
        Column(Modifier.widthIn(max = 520.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(url, { url = it }, Modifier.fillMaxWidth(), singleLine = true, enabled = p == null, label = { Text(tr("Spotify or YouTube Music link")) })
            Text(tr("Public playlists only. Spotify tracks are matched on YouTube Music, so large playlists take a while. You can keep using Utaloom while it runs in the background."), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (p != null) ImportProgress(p)
        }
    }, confirmButton = {
        if (p == null) TextButton({ PlaylistImports.start(url) }, enabled = url.isNotBlank()) { Text(tr("Import")) }
        else TextButton({ PlaylistImports.toBackground(); onDismiss() }) { Text(tr("Run in background")) }
    }, dismissButton = { TextButton({ PlaylistImports.cancel(); onDismiss() }) { Text(tr("Cancel")) } })
}

@Composable
internal fun ImportProgress(p: PlaylistImports.Progress, modifier: Modifier = Modifier) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(4.dp)) {
        if (p.total == 0) LinearProgressIndicator(Modifier.fillMaxWidth())
        else LinearProgressIndicator(progress = { p.done.toFloat() / p.total }, modifier = Modifier.fillMaxWidth())
        Text(tr(if (p.total == 0) "Loading playlist…" else "Matching ${p.done} / ${p.total} tracks (${p.done * 100 / p.total}%)"), style = MaterialTheme.typography.bodySmall)
    }
}

internal fun libraryScreensSelfCheck() {
    com.utaloom.data.playlistImportSelfCheck()
    val song = Song("abc-123", "Title", listOf("Artist"))
    val original = LocalPlaylist("example", "Playlist", listOf(song))
    check(decodePlaylist(playlistJson.encodeToString(LocalPlaylist.serializer(), original)) == original)
    check(playlistNameError("\n") != null && playlistNameError("Playlist") == null)
    check(runCatching { decodePlaylist("{}") }.isFailure)
    check(runCatching { decodePlaylist(playlistJson.encodeToString(LocalPlaylist.serializer(), original.copy(songs = listOf(song, song)))) }.isFailure)
    check(runCatching { decodePlaylist(playlistJson.encodeToString(LocalPlaylist.serializer(), original.copy(songs = listOf(song.copy(id = "../evil"))))) }.isFailure)
    check(visibleSongs(listOf(song, song.copy(id = "explicit", explicit = true)), "artist", "Title", true) == listOf(song))
}
