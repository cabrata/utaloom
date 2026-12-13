package com.utaloom.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.PlaylistAdd
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.FavoriteBorder
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.MoreHoriz
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Radio
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Shuffle
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import com.utaloom.data.Library
import com.utaloom.data.SavedRef
import com.utaloom.data.Song
import com.utaloom.data.Stores
import com.utaloom.data.toSong
import com.utaloom.playback.Downloads
import com.utaloom.playback.Player
import com.utaloom.innertube.YouTube
import com.utaloom.innertube.models.*
import com.utaloom.innertube.pages.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.LocalTime

@Composable
private fun <T> load(key: Any?, loader: suspend () -> Result<T>): State<Result<T>?> = produceState<Result<T>?>(null, key) {
    value = withContext(Dispatchers.IO) { loader() }
}

@Composable
fun HomeScreen(preview: HomePage? = null) {
    val settings by Stores.settings.state.collectAsState()
    val glass = isUtaloomGlass
    var refresh by remember { mutableIntStateOf(0) }
    if (settings.offlineMode && preview == null) return SongListScreen("Offline music", "offline")
    val result by load(listOf(settings.cookie, settings.contentLanguage, settings.contentCountry, refresh, preview)) {
        preview?.let { Result.success(it) } ?: YouTube.home()
    }
    val lib by Stores.library.state.collectAsState()
    val page = result?.getOrNull()
    when {
        result == null -> Loading()
        page == null -> ErrorBox("Couldn't load recommendations. Check your connection and retry.") { refresh++ }
        else -> {
            val sections = page.sections.map { it.copy(items = it.items.filterContent(settings)) }.filter { it.items.isNotEmpty() }
            val picks = sections.firstOrNull { it.title.equals("Quick picks", true) && it.items.all { item -> item is SongItem } }
                ?: sections.firstOrNull { it.items.all { item -> item is SongItem } }
            val listening = sections.firstOrNull { it !== picks && it.title.equals("Keep listening", true) }
            val history = lib.history.filter { !settings.hideExplicit || !it.explicit }.take(12).map { it.toSongItem() }
            // Fill the content pane, including when a queue or lyrics panel opens alongside it.
            VScrollColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(top = 8.dp, bottom = 32.dp)) {
                if (lib.speedDial.isNotEmpty()) item { SpeedDial(lib, settings.hideExplicit) }
                val chips = page.chips.orEmpty().filter { it.endpoint != null }
                if (chips.isNotEmpty()) item {
                    BoxWithConstraints(Modifier.fillMaxWidth()) {
                        val edge = if (glass) glassGutter(maxWidth) else 16.dp
                        val limit = maxWidth - edge * 2
                        HScrollRow(PaddingValues(horizontal = edge), Arrangement.spacedBy(8.dp)) {
                            items(chips) { chip ->
                                val open: () -> Unit = { chip.endpoint?.let { Nav.go(Screen.Browse(chip.title, it)) } }
                                if (glass) GlassCatalogAction(chip.title, open, Modifier.widthIn(max = limit))
                                else {
                                    val interaction = rememberControlInteraction()
                                    FilledTonalButton(open, Modifier.heightIn(min = 44.dp).desktopControl(interaction, CircleShape),
                                        shape = CircleShape, interactionSource = interaction,
                                        contentPadding = PaddingValues(horizontal = 18.dp, vertical = 8.dp),
                                        colors = ButtonDefaults.filledTonalButtonColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh, contentColor = MaterialTheme.colorScheme.onSurface),
                                    ) { Text(chip.title, maxLines = 1, overflow = TextOverflow.Ellipsis) }
                                }
                            }
                        }
                    }
                }
                if (picks != null) {
                    val songs = picks.items.filterIsInstance<SongItem>().map { it.toSong() }
                    item {
                        SectionTitle("Quick picks") {
                            val playAll = { Player.playQueue(songs, title = "Quick picks") }
                            if (glass) GlassCatalogAction("Play all", playAll, icon = Icons.Default.PlayArrow)
                            else {
                                val interaction = rememberControlInteraction()
                                OutlinedButton(playAll, Modifier.heightIn(min = 44.dp).desktopControl(interaction, CircleShape),
                                    shape = CircleShape, interactionSource = interaction, contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp)) { Text(tr("Play all")) }
                            }
                        }
                    }
                    item { QuickPicks(songs) }
                }
                item { SectionTitle("Keep listening") }
                val keepListening = listening?.items ?: history
                if (keepListening.isEmpty()) item {
                    Text(tr("Play music to keep your recent listening here."), Modifier.padding(horizontal = 16.dp, vertical = 12.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)
                } else item { ListeningGrid(keepListening) }
                if (com.utaloom.data.encoreYears(lib).isNotEmpty()) item {
                    val interaction = rememberControlInteraction()
                    TextButton({ Nav.go(Screen.Encore) }, Modifier.padding(horizontal = 8.dp).heightIn(min = 44.dp).desktopControl(interaction), interactionSource = interaction) { Text(tr("Your Encore")) }
                }
                sections.filter { it !== picks && it !== listening }.forEach { s ->
                    carousel(s.title, s.items, s.endpoint?.let { ep -> { Nav.go(Screen.Browse(s.title, ep)) } })
                }
                item {
                    val interaction = rememberControlInteraction()
                    TextButton({ refresh++ }, Modifier.padding(horizontal = 8.dp).heightIn(min = 44.dp).desktopControl(interaction), interactionSource = interaction) {
                        Icon(Icons.Default.Refresh, null, Modifier.size(18.dp)); Spacer(Modifier.width(8.dp)); Text(tr("Refresh recommendations"))
                    }
                }
            }
        }
    }
}

@Composable
internal fun QuickPicks(songs: List<Song>) {
    val player = playerControls()
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val groups = remember(songs) { songs.chunked(4) }
        val columns = (maxWidth / (338.dp * LocalDensity.current.fontScale)).toInt().coerceIn(1, groups.size.coerceAtLeast(1))
        val glass = isUtaloomGlass
        val edge = if (glass) (glassGutter(maxWidth) - 16.dp) else 8.dp
        val columnWidth = if (columns == 1 && groups.size > 1) (maxWidth - 40.dp).coerceAtLeast(0.dp)
            else (maxWidth - edge * 2 - 8.dp * (columns - 1)) / columns
        val thumbnail = (maxWidth * 0.05f).coerceIn(48.dp, if (glass) 56.dp else 72.dp)
        HScrollRow(PaddingValues(horizontal = edge), Arrangement.spacedBy(8.dp)) {
            items(groups) { column ->
                Column(Modifier.width(columnWidth)) {
                    column.forEach { song -> SongRow(song, { Player.playRadio(song) }, playing = player.current?.id == song.id,
                        thumbnailSize = thumbnail) }
                }
            }
        }
    }
}

@Composable
private fun ListeningGrid(items: List<YTItem>) {
    if (isUtaloomGlass) {
        // Android shows one or two rows, letting the rest scroll horizontally with the shelf.
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            val edge = glassGutter(maxWidth) - 8.dp
            val available = maxWidth - edge * 2
            val width = available / artworkColumns(available, LocalDensity.current.fontScale)
            val columns = remember(items) { items.chunked(if (items.size > 6) 2 else 1) }
            HScrollRow(PaddingValues(horizontal = edge)) {
                items(columns) { column ->
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        column.forEach { ItemCard(it, width, showPlayOverlay = true) }
                    }
                }
            }
        }
        return
    }
    BoxWithConstraints(Modifier.fillMaxWidth().padding(horizontal = 8.dp)) {
        val columns = artworkColumns(maxWidth, LocalDensity.current.fontScale).coerceAtMost(items.size.coerceAtLeast(3))
        val width = (maxWidth / columns).coerceAtMost(340.dp)
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            items.chunked(columns).forEach { row ->
                Row(Modifier.fillMaxWidth()) {
                    row.forEach { item -> ItemCard(item, width = width, showPlayOverlay = true) }
                }
            }
        }
    }
}

@Composable
fun ExploreScreen() {
    val settings by Stores.settings.state.collectAsState()
    val glass = isUtaloomGlass
    if (settings.offlineMode) return OfflineNotice("Explore needs a connection")
    val result by load(Unit) { YouTube.explore() }
    val charts by load("charts") { YouTube.getChartsPage() }
    val page = result?.getOrNull()
    if (result == null) return Loading()
    if (page == null) return ErrorBox(result?.exceptionOrNull()?.message ?: "Explore unavailable")
    VScrollColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 32.dp)) {
        if (!glass) item { Text(tr("Explore"), style = MaterialTheme.typography.headlineLarge, modifier = Modifier.padding(24.dp)) }
        carousel("New releases", page.newReleaseAlbums)
        if (page.moodAndGenres.isNotEmpty()) {
            item { SectionTitle("Moods & genres") }
            item {
                BoxWithConstraints(Modifier.fillMaxWidth()) {
                    val edge = if (glass) glassGutter(maxWidth) else 24.dp
                    val available = maxWidth - edge * 2
                    val columns = ((available + 10.dp) / (210.dp * LocalDensity.current.fontScale)).toInt().coerceAtLeast(1)
                    val tileWidth = (available - 10.dp * (columns - 1)) / columns
                    FlowRow(Modifier.padding(horizontal = edge), horizontalArrangement = Arrangement.spacedBy(10.dp),
                        verticalArrangement = Arrangement.spacedBy(if (glass) 2.dp else 10.dp)) {
                        page.moodAndGenres.forEach { m ->
                            if (glass) GlassCatalogAction(m.title, { Nav.go(Screen.Browse(m.title, m.endpoint)) })
                            else Surface(onClick = { Nav.go(Screen.Browse(m.title, m.endpoint)) }, shape = RoundedCornerShape(10.dp), color = MaterialTheme.colorScheme.surfaceContainerHigh) {
                                Row(Modifier.width(tileWidth).heightIn(min = 52.dp).height(IntrinsicSize.Min), verticalAlignment = Alignment.CenterVertically) {
                                    Box(Modifier.width(6.dp).fillMaxHeight().background(Color(m.stripeColor)))
                                    Text(m.title, Modifier.padding(16.dp), fontWeight = FontWeight.Medium)
                                }
                            }
                        }
                    }
                }
            }
        }
        charts?.getOrNull()?.sections?.forEach { s -> carousel(s.title, s.items) }
    }
}

private val SearchFilters = linkedMapOf<String, YouTube.SearchFilter?>(
    "All" to null,
    "Songs" to YouTube.SearchFilter.FILTER_SONG,
    "Videos" to YouTube.SearchFilter.FILTER_VIDEO,
    "Albums" to YouTube.SearchFilter.FILTER_ALBUM,
    "Artists" to YouTube.SearchFilter.FILTER_ARTIST,
    "Playlists" to YouTube.SearchFilter.FILTER_COMMUNITY_PLAYLIST,
    "Podcasts" to YouTube.SearchFilter.FILTER_PODCAST,
)

@Composable
fun SearchScreen(query: String) {
    var filter by remember(query) { mutableStateOf("All") }
    val glass = isUtaloomGlass
    val settings by Stores.settings.state.collectAsState()
    if (query.isBlank()) return SearchLanding()
    if (settings.offlineMode) return OfflineSearch(query)
    var all by remember(query, filter) { mutableStateOf<SearchSummaryPage?>(null) }
    var list by remember(query, filter) { mutableStateOf<List<YTItem>>(emptyList()) }
    var continuation by remember(query, filter) { mutableStateOf<String?>(null) }
    var loading by remember(query, filter) { mutableStateOf(true) }
    var error by remember(query, filter) { mutableStateOf<String?>(null) }
    var more by remember(query, filter) { mutableStateOf(false) }
    var retry by remember(query, filter) { mutableIntStateOf(0) }
    val scope = rememberCoroutineScope()
    val state = rememberLazyListState()
    LaunchedEffect(query, filter, retry) {
        loading = true
        if (retry == 0) Library.addSearch(query)
        if (filter == "All") {
            val r = withContext(Dispatchers.IO) { YouTube.searchSummary(query, !settings.pauseSearchHistory) }
            all = r.getOrNull(); error = r.exceptionOrNull()?.message
        } else {
            val r = withContext(Dispatchers.IO) { YouTube.search(query, SearchFilters[filter]!!, !settings.pauseSearchHistory) }
            list = r.getOrNull()?.items.orEmpty(); continuation = r.getOrNull()?.continuation; error = r.exceptionOrNull()?.message
        }
        loading = false
    }
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val columns = (maxWidth / (420.dp * LocalDensity.current.fontScale)).toInt().coerceIn(1, 4)
        val wide = maxWidth >= 900.dp
        val edge = if (glass) glassGutter(maxWidth) else 24.dp
        VScrollColumn(Modifier.fillMaxSize(), state, contentPadding = PaddingValues(bottom = 24.dp)) {
            if (wide) item { Text(tr("Results for \"{0}\"", query), style = MaterialTheme.typography.headlineMedium, modifier = Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 12.dp)) }
            item {
                HScrollRow(PaddingValues(horizontal = edge), Arrangement.spacedBy(8.dp)) {
                    items(SearchFilters.keys.toList()) { f ->
                        if (glass) GlassCatalogAction(f, { filter = f }, selected = f == filter)
                        else FilterChip(shape = CircleShape, selected = f == filter, onClick = { filter = f }, label = { Text(tr(f)) })
                    }
                }
            }
            when {
                loading -> item { Loading(Modifier.fillMaxWidth().height(80.dp)) }
                glass && error != null -> item {
                    Column(Modifier.padding(horizontal = edge, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(tr("Couldn't load search results. Check your connection and try again."), color = MaterialTheme.colorScheme.onSurfaceVariant)
                        GlassCatalogAction("Retry", { retry++ }, icon = Icons.Default.Refresh)
                    }
                }
                error != null -> item { Text(error!!, Modifier.padding(24.dp), color = MaterialTheme.colorScheme.error) }
                filter == "All" -> {
                    val summaries = all?.summaries.orEmpty().map { it.copy(items = it.items.filterContent(settings)) }.filter { it.items.isNotEmpty() }
                    if (summaries.isEmpty()) item { Text(tr("No results"), Modifier.padding(24.dp), color = MaterialTheme.colorScheme.onSurfaceVariant) }
                    else {
                        summaries.forEach { summary ->
                            if (summary.items.all { it is SongItem }) {
                                val visible = summary.items
                                item { SectionTitle(summary.title) }
                                resultRows(visible.size, columns) { index ->
                                    val s = (visible[index] as SongItem).toSong()
                                    SongRow(s, { Player.playRadio(s) })
                                }
                            } else carousel(summary.title, summary.items)
                        }
                    }
                }
                else -> {
                    val visible = list.filterContent(settings)
                    if (visible.isEmpty()) item { Text(tr("No results"), Modifier.padding(24.dp), color = MaterialTheme.colorScheme.onSurfaceVariant) }
                    else {
                        resultRows(visible.size, columns) { ItemRow(visible[it]) }
                        if (continuation != null) item {
                            Box(Modifier.fillMaxWidth().padding(12.dp), contentAlignment = Alignment.Center) {
                                if (more) CircularProgressIndicator(Modifier.size(24.dp))
                                else TextButton(onClick = {
                                    val token = continuation ?: return@TextButton
                                    more = true
                                    scope.launch {
                                        val r = withContext(Dispatchers.IO) { YouTube.searchContinuation(token, !settings.pauseSearchHistory) }
                                        r.onSuccess { p -> list = list + p.items; continuation = p.continuation }.onFailure { error = it.message }
                                        more = false
                                    }
                                }) { Text(tr("Load more")) }
                            }
                        }
                    }
                }
            }
        }
    }
}

// Keep the same queue indices when results reflow at a different width.
private fun androidx.compose.foundation.lazy.LazyListScope.resultRows(count: Int, columns: Int, cell: @Composable (Int) -> Unit) {
    items((count + columns - 1) / columns) { row ->
        Row(Modifier.fillMaxWidth()) {
            repeat(columns) { column ->
                val index = row * columns + column
                Box(Modifier.weight(1f)) { if (index < count) cell(index) }
            }
        }
    }
}

@Composable
private fun SearchLanding() {
    val library by Stores.library.state.collectAsState()
    val settings by Stores.settings.state.collectAsState()
    val glass = isUtaloomGlass
    val hint = if (settings.offlineMode) "Search downloaded music using the field above." else "Search songs, artists, albums and playlists using the field above."
    if (glass && library.searchHistory.isEmpty()) return EmptyBox(hint, Icons.Default.Search)
    VScrollColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 24.dp)) {
        item {
            Text(tr(hint), Modifier.padding(horizontal = 20.dp, vertical = 16.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        if (library.searchHistory.isNotEmpty()) {
            item { SectionTitle("Recent searches") }
            items(library.searchHistory, key = { it }) { recent ->
                if (glass) {
                    val interaction = rememberControlInteraction()
                    Row(
                        Modifier.fillMaxWidth().padding(horizontal = 8.dp).clip(GlassButtonShape)
                            .desktopControl(interaction)
                            .clickable(interaction, LocalIndication.current, role = Role.Button, onClickLabel = "Search again") {
                                Nav.go(Screen.Search(recent))
                            }.padding(start = 8.dp, top = 3.dp, bottom = 3.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Icon(Icons.Default.History, null, Modifier.size(22.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                        Text(recent, Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                        val remove = rememberControlInteraction()
                        IconButton({ Library.removeSearch(recent) }, Modifier.size(44.dp).desktopControl(remove, CircleShape),
                            interactionSource = remove) {
                            Icon(Icons.Default.Close, "Remove $recent from search history", Modifier.size(18.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                } else SettingsActionRow(recent, "Search again", icon = Icons.Default.Search, onClick = { Nav.go(Screen.Search(recent)) })
            }
            item {
                TextButton({ Stores.library.update { it.copy(searchHistory = emptyList()) } }, Modifier.padding(horizontal = 12.dp)
                    .pointerHoverIcon(PointerIcon.Hand)) { Text(tr("Clear recent searches")) }
            }
        }
    }
}

@Composable
internal fun OfflineNotice(title: String) {
    Column(Modifier.fillMaxSize().padding(24.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(title, style = MaterialTheme.typography.headlineSmall)
        Text(tr("Offline mode only uses downloaded music and cached lyrics."), color = MaterialTheme.colorScheme.onSurfaceVariant)
        Button({ Stores.settings.update { it.copy(offlineMode = false) } }) { Text(tr("Go online")) }
        OutlinedButton({ Nav.go(Screen.SongList("Offline downloads", "downloads")) }) { Text(tr("Open downloads")) }
    }
}

@Composable
private fun OfflineSearch(query: String) {
    val library by Stores.library.state.collectAsState()
    val settings by Stores.settings.state.collectAsState()
    val cached by com.utaloom.playback.streamCache.tracks.collectAsState()
    val owner = com.utaloom.playback.cacheOwner(settings)
    val songs = remember(library, cached, owner, query, settings.hideExplicit) {
        (downloadedSongs(library) + cached.filter { it.owner == owner }.map { it.song }).distinctBy { it.id }.filter { (!settings.hideExplicit || !it.explicit) && "${it.title} ${it.artistText} ${it.album.orEmpty()}".contains(query.trim(), ignoreCase = true) }
    }
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val columns = (maxWidth / (420.dp * LocalDensity.current.fontScale)).toInt().coerceIn(1, 4)
        VScrollColumn(Modifier.fillMaxSize()) {
            item { SectionTitle(tr("Downloaded results for \"{0}\"", query)) }
            item { Text(tr("Offline mode: searching downloaded music on this device."), Modifier.padding(horizontal = 24.dp, vertical = 8.dp), color = MaterialTheme.colorScheme.onSurfaceVariant) }
            if (songs.isEmpty()) item { Text(tr("No downloaded songs match. Change your search or go online in Settings > Downloads."), Modifier.padding(24.dp)) }
            resultRows(songs.size, columns) { index -> SongRow(songs[index], { Player.playQueue(songs, index, "Offline search") }) }
        }
    }
}

@Composable
fun ItemRow(item: YTItem, songs: List<Song>? = null, title: String? = null) {
    if (item is SongItem) SongRow(item.toSong(), { openItem(item, songs, title) })
    else if (item is EpisodeItem) SongRow(item.asSongItem().toSong(), { openItem(item) })
    else {
        var menu by remember(item.id) { mutableStateOf(false) }
        val glass = isUtaloomGlass
        val interaction = rememberControlInteraction()
        val shape = if (glass) GlassButtonShape else RoundedCornerShape(10.dp)
        val inset = if (glass) 8.dp else 12.dp
        Row(Modifier.fillMaxWidth().padding(horizontal = inset).clip(shape)
            .then(if (glass) Modifier.desktopControl(interaction, shape) else Modifier)
            .clickable(interaction, LocalIndication.current, role = Role.Button) { openItem(item) }.padding(inset),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(if (glass) 12.dp else 16.dp)) {
            Thumb(item.thumbnail, if (glass) 48.dp else 56.dp, if (item is ArtistItem) CircleShape else RoundedCornerShape(8.dp))
            Column(Modifier.weight(1f)) {
                Text(item.title, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleMedium)
                Text(item.subtitle(), maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Box {
                val menuInteraction = rememberControlInteraction()
                val control = if (glass) Modifier.size(44.dp).desktopControl(menuInteraction, CircleShape) else Modifier
                IconButton({ menu = true }, control, interactionSource = menuInteraction) {
                    Icon(if (glass) Icons.Default.MoreHoriz else Icons.Default.MoreVert, tr(if (glass) "More actions for ${item.title}" else "More"))
                }
                ItemMenu(item, menu) { menu = false }
            }
        }
    }
}

@Composable
fun AlbumScreen(id: String) {
    var refresh by remember(id) { mutableIntStateOf(0) }
    val result by load(id to refresh) { YouTube.album(id) }
    val page = result?.getOrNull()
    val player by Player.state.collectAsState()
    val lib by Stores.library.state.collectAsState()
    val settings by Stores.settings.state.collectAsState()
    if (result == null) return Loading()
    if (page == null) return ErrorBox("Album unavailable. Check your connection and retry.") { refresh++ }
    val a = page.album
    val songs = page.songs.filterContent(settings).map { it.toSong() }
    val saved = lib.savedAlbums.any { it.id == a.browseId }
    VScrollColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 32.dp)) {
        item {
            CollectionHeader(a.title, listOfNotNull(a.artists?.joinToString(", ") { it.name }, a.year?.toString()).joinToString(" • "), a.thumbnail, songs, saved = saved,
                onSave = { Library.toggleSaved("album", SavedRef(a.browseId, a.title, a.artists?.joinToString(", ") { it.name }, a.thumbnail, a.playlistId)) },
                extra = {
                    PinAction(com.utaloom.data.HomePin("album", SavedRef(a.browseId, a.title, thumbnail = a.thumbnail)))
                    AccountSaveAction(a.browseId) { desired -> YouTube.likePlaylist(a.playlistId, desired) } })
        }
        if (songs.isEmpty()) item { Text(tr("No songs available with your current content settings."), Modifier.padding(16.dp), color = MaterialTheme.colorScheme.onSurfaceVariant) }
        itemsIndexed(songs) { i, song -> SongRow(song, { Player.playQueue(songs, i, a.title) }, index = i + 1, showThumb = false, playing = player.current?.id == song.id) }
        carousel("Other versions", page.otherVersions.filterContent(settings))
    }
}

internal fun collectionSummary(songs: List<Song>): String {
    val count = "${songs.size} ${if (songs.size == 1) "song" else "songs"}"
    return if (songs.isNotEmpty() && songs.all { (it.duration ?: 0) > 0 }) "$count • ${formatTime(songs.sumOf { it.duration!!.toLong() * 1000 })}" else count
}

@Composable
fun CollectionHeader(
    title: String,
    subtitle: String,
    thumbnail: String?,
    songs: List<Song>,
    description: String? = null,
    saved: Boolean = false,
    onSave: (() -> Unit)? = null,
    extra: (@Composable () -> Unit)? = null,
    onRadio: (() -> Unit)? = null,
) {
    var addTo by remember(title) { mutableStateOf(false) }
    var expanded by remember(title) { mutableStateOf(false) }
    val glass = isUtaloomGlass
    @Composable
    fun Details(modifier: Modifier, centered: Boolean) {
        Column(modifier, horizontalAlignment = if (centered) Alignment.CenterHorizontally else Alignment.Start,
            verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(title, style = MaterialTheme.typography.headlineMedium, maxLines = 3, overflow = TextOverflow.Ellipsis,
                textAlign = if (centered) androidx.compose.ui.text.style.TextAlign.Center else androidx.compose.ui.text.style.TextAlign.Start,
                modifier = Modifier.fillMaxWidth().semantics { heading() })
            if (subtitle.isNotBlank()) Text(subtitle, maxLines = 2, overflow = TextOverflow.Ellipsis,
                color = if (glass) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = if (centered) androidx.compose.ui.text.style.TextAlign.Center else androidx.compose.ui.text.style.TextAlign.Start)
            Text(tr(collectionSummary(songs)), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.height(4.dp))
            if (glass) {
                GlassCatalogTransport(songs.isNotEmpty(),
                    onPlay = { Player.playQueue(songs, title = title) },
                    onShuffle = { Player.playQueue(songs, songs.indices.random(), title, shuffle = true) },
                ) {
                    if (onSave != null) GlassCatalogIcon(
                        if (saved) Icons.Default.Favorite else Icons.Default.FavoriteBorder,
                        if (saved) "Remove $title from device library" else "Save $title to device library",
                        onSave, tint = if (saved) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                    )
                    if (onRadio != null || songs.isNotEmpty()) GlassCatalogIcon(Icons.Default.Radio, "Radio", {
                        if (onRadio != null) onRadio() else songs.firstOrNull()?.let { Player.playRadio(it) }
                    })
                }
            } else FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp, if (centered) Alignment.CenterHorizontally else Alignment.Start), verticalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                val playInteraction = rememberControlInteraction()
                Button({ Player.playQueue(songs, title = title) }, Modifier.heightIn(min = 44.dp).desktopControl(playInteraction, CircleShape, songs.isNotEmpty()),
                    enabled = songs.isNotEmpty(), shape = CircleShape, interactionSource = playInteraction) {
                    Icon(Icons.Default.PlayArrow, null, Modifier.size(20.dp)); Spacer(Modifier.width(6.dp)); Text(tr("Play"))
                }
                val shuffleInteraction = rememberControlInteraction()
                OutlinedButton({ Player.playQueue(songs, songs.indices.random(), title, shuffle = true) },
                    Modifier.heightIn(min = 44.dp).desktopControl(shuffleInteraction, CircleShape, songs.isNotEmpty()),
                    enabled = songs.isNotEmpty(), shape = CircleShape, interactionSource = shuffleInteraction) {
                    Icon(Icons.Default.Shuffle, null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text(tr("Shuffle"))
                }
                if (onRadio != null || songs.isNotEmpty()) {
                    val radioInteraction = rememberControlInteraction()
                    OutlinedButton({ if (onRadio != null) onRadio() else songs.firstOrNull()?.let { Player.playRadio(it) } },
                        Modifier.heightIn(min = 44.dp).desktopControl(radioInteraction, CircleShape), shape = CircleShape, interactionSource = radioInteraction) {
                        Icon(Icons.Default.Radio, null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text("Radio")
                    }
                }
            }
            FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp, if (centered) Alignment.CenterHorizontally else Alignment.Start), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                if (!glass && onSave != null) {
                    val saveInteraction = rememberControlInteraction()
                    IconButton(onSave, Modifier.size(48.dp).desktopControl(saveInteraction, CircleShape), interactionSource = saveInteraction) {
                        Icon(if (saved) Icons.Default.Favorite else Icons.Default.FavoriteBorder,
                            if (saved) "Remove $title from device library" else "Save $title to device library",
                            tint = if (saved) MaterialTheme.colorScheme.primary else LocalContentColor.current)
                    }
                }
                val downloadInteraction = rememberControlInteraction()
                IconButton({ Downloads.download(songs) }, Modifier.size(48.dp).desktopControl(downloadInteraction, CircleShape, songs.isNotEmpty()), enabled = songs.isNotEmpty(), interactionSource = downloadInteraction) {
                    Icon(Icons.Default.Download, "Download songs from $title")
                }
                val addInteraction = rememberControlInteraction()
                IconButton({ addTo = true }, Modifier.size(48.dp).desktopControl(addInteraction, CircleShape, songs.isNotEmpty()), enabled = songs.isNotEmpty(), interactionSource = addInteraction) {
                    Icon(Icons.AutoMirrored.Filled.PlaylistAdd, "Add $title songs to playlist")
                }
                extra?.invoke()
            }
            if (!description.isNullOrBlank()) {
                Text(description, maxLines = if (expanded) Int.MAX_VALUE else 3, overflow = TextOverflow.Ellipsis,
                    style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                val interaction = rememberControlInteraction()
                TextButton({ expanded = !expanded }, Modifier.heightIn(min = 44.dp).desktopControl(interaction), interactionSource = interaction) { Text(tr(if (expanded) "Show less" else "Show more")) }
            }
        }
    }
    BoxWithConstraints(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 20.dp)) {
        val coverSize = minOf(if (glass) 240.dp else 280.dp, maxWidth * 0.72f)
        val coverShape = if (glass) glassShape(16.dp) else RoundedCornerShape(8.dp)
        val coverModifier = if (glass) Modifier.shadow(10.dp, coverShape) else Modifier
        // Android's large cover and centered metadata lead narrow screens; wide windows retain a compact header.
        if (maxWidth < 680.dp * LocalDensity.current.fontScale) Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(20.dp)) {
            Thumb(thumbnail, coverSize, coverShape, coverModifier)
            Details(Modifier.fillMaxWidth(), centered = true)
        } else Row(horizontalArrangement = Arrangement.spacedBy(28.dp), verticalAlignment = Alignment.CenterVertically) {
            Thumb(thumbnail, 248.dp, coverShape, coverModifier)
            Details(Modifier.weight(1f), centered = false)
        }
    }
    if (addTo) AddToPlaylistDialog(songs) { addTo = false }
}

@Composable
private fun AccountSaveAction(
    id: String,
    saveLabel: String = "Save to YouTube Music",
    removeLabel: String = "Remove from YouTube Music",
    save: suspend (Boolean) -> Result<*>,
) {
    val settings by Stores.settings.state.collectAsState()
    var menu by remember(id) { mutableStateOf(false) }
    var busy by remember(id) { mutableStateOf(false) }
    var message by remember(id) { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    val enabled = !settings.offlineMode && !settings.cookie.isNullOrBlank() && !busy
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Box {
            val label = when { busy -> "Saving…"; settings.offlineMode -> "Online save unavailable"; settings.cookie.isNullOrBlank() -> "Sign in to save online"; else -> "YouTube Music" }
            if (isUtaloomGlass) GlassCatalogAction(label, { menu = true }, enabled = enabled, dropdown = enabled)
            else {
                val interaction = rememberControlInteraction()
                OutlinedButton({ menu = true }, Modifier.heightIn(min = 44.dp).desktopControl(interaction, CircleShape, enabled),
                    enabled = enabled, shape = CircleShape, interactionSource = interaction) { Text(tr(label)) }
            }
            DropdownMenu(menu, { menu = false }) {
                // Account membership is not known for every browse result. Offer explicit commands, never infer it from local saves.
                listOf(true to saveLabel, false to removeLabel).forEach { (desired, label) ->
                    DropdownMenuItem({ Text(tr(label)) }, {
                        menu = false; busy = true; message = null
                        scope.launch {
                            try {
                                val result = withContext(Dispatchers.IO) { save(desired) }
                                result.exceptionOrNull()?.let { if (it is kotlinx.coroutines.CancellationException) throw it }
                                message = if (result.isSuccess) "YouTube Music updated" else "Couldn't update YouTube Music. Retry when connected."
                            } catch (e: kotlinx.coroutines.CancellationException) { throw e }
                            catch (_: Exception) { message = "Couldn't update YouTube Music. Retry when connected." }
                            finally { busy = false }
                        }
                    }, modifier = Modifier.pointerHoverIcon(PointerIcon.Hand))
                }
            }
        }
        message?.let { Text(tr(it), Modifier.widthIn(max = 240.dp), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
    }
}

@Composable
fun PlaylistScreen(id: String) {
    var page by remember(id) { mutableStateOf<PlaylistPage?>(null) }
    var songs by remember(id) { mutableStateOf<List<Song>>(emptyList()) }
    var cont by remember(id) { mutableStateOf<String?>(null) }
    var error by remember(id) { mutableStateOf<String?>(null) }
    var more by remember(id) { mutableStateOf(false) }
    var refresh by remember(id) { mutableIntStateOf(0) }
    val scope = rememberCoroutineScope()
    val lib by Stores.library.state.collectAsState()
    val player by Player.state.collectAsState()
    val settings by Stores.settings.state.collectAsState()
    LaunchedEffect(id, refresh) {
        page = null; error = null
        val r = withContext(Dispatchers.IO) { YouTube.playlist(id) }
        r.exceptionOrNull()?.let { if (it is kotlinx.coroutines.CancellationException) throw it }
        page = r.getOrNull()
        songs = page?.songs?.map { it.toSong() }.orEmpty()
        cont = page?.songsContinuation ?: page?.continuation
        if (r.isFailure) error = "Couldn't load this playlist. Check your connection and retry."
    }
    if (page == null && error != null) return ErrorBox(error!!) { refresh++ }
    val p = page?.playlist ?: return Loading()
    val saved = lib.savedPlaylists.any { it.id == p.id }
    val shown = songs.filter { !settings.hideExplicit || !it.explicit }
    VScrollColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 24.dp)) {
        item {
            CollectionHeader(p.title, p.author?.name.orEmpty(), p.thumbnail, shown, p.description, saved,
                onSave = { Library.toggleSaved("playlist", SavedRef(p.id, p.title, p.author?.name, p.thumbnail)) },
                extra = {
                    PinAction(com.utaloom.data.HomePin("playlist", SavedRef(p.id, p.title, thumbnail = p.thumbnail)))
                    AccountSaveAction(p.id) { desired -> YouTube.likePlaylist(p.id, desired) } },
                onRadio = p.radioEndpoint?.let { ep -> ({ Player.startRadio(ep, p.title) }) })
        }
        if (shown.isEmpty()) item { Text(tr("No songs available with your current content settings."), Modifier.padding(16.dp), color = MaterialTheme.colorScheme.onSurfaceVariant) }
        itemsIndexed(shown) { i, song -> SongRow(song, { Player.playQueue(shown, i, p.title) }, index = i + 1, playing = player.current?.id == song.id) }
        error?.let { message -> item { Text(tr(message), Modifier.padding(16.dp), color = MaterialTheme.colorScheme.error) } }
        if (cont != null) item {
            Box(Modifier.fillMaxWidth().padding(16.dp), contentAlignment = Alignment.Center) {
                if (more) CircularProgressIndicator(Modifier.size(24.dp))
                else {
                    val interaction = rememberControlInteraction()
                    TextButton({
                        val token = cont ?: return@TextButton
                        more = true; error = null
                        scope.launch {
                            try {
                                val r = withContext(Dispatchers.IO) { YouTube.playlistContinuation(token) }
                                r.exceptionOrNull()?.let { if (it is kotlinx.coroutines.CancellationException) throw it }
                                r.onSuccess { next -> songs += next.songs.map { it.toSong() }; cont = next.continuation }
                                    .onFailure { error = "Couldn't load more songs. Your loaded songs are kept. Retry below." }
                            } finally { more = false }
                        }
                    }, Modifier.heightIn(min = 44.dp).desktopControl(interaction), interactionSource = interaction) { Text(tr(if (error == null) "Load more" else "Retry loading more")) }
                }
            }
        }
    }
}

/** A full-width photo fades into the page behind the artist's name, as on Android.
 * Wide panes put the image beside the controls so a square portrait keeps its face in view. */
@Composable
private fun GlassArtistHeader(
    name: String,
    thumbnail: String?,
    onShuffle: (() -> Unit)?,
    actions: @Composable () -> Unit,
) {
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val edge = glassGutter(maxWidth)
        val page = MaterialTheme.colorScheme.background
        val photo = !thumbnail.isNullOrBlank()
        val sideBySide = photo && maxWidth >= 680.dp * LocalDensity.current.fontScale
        val height = if (photo) minOf(maxWidth * 0.85f, 360.dp) else 0.dp
        val imageWidth = minOf(maxWidth * 0.48f, 480.dp)
        val contentWidth = if (sideBySide) maxWidth - imageWidth else maxWidth
        val photoWidth = if (sideBySide) imageWidth else maxWidth
        @Composable
        fun Heading(modifier: Modifier) {
            Row(modifier, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(name, style = MaterialTheme.typography.headlineLarge, maxLines = 2, overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f).semantics { heading() })
                if (onShuffle != null) {
                    val interaction = rememberControlInteraction()
                    FilledIconButton(onShuffle, Modifier.size(52.dp).desktopControl(interaction, CircleShape),
                        shape = CircleShape, interactionSource = interaction) { Icon(Icons.Default.Shuffle, tr("Shuffle")) }
                }
            }
        }
        Column(Modifier.fillMaxWidth()) {
            Box(Modifier.fillMaxWidth().heightIn(min = height)) {
                if (photo) {
                    val fade = if (sideBySide) Brush.horizontalGradient(0f to page, 0.35f to Color.Transparent)
                        else Brush.verticalGradient(0.3f to Color.Transparent, 1f to page)
                    Box(Modifier.align(Alignment.TopEnd).width(photoWidth).height(height)
                        .background(MaterialTheme.colorScheme.surfaceVariant)) {
                        AsyncImage(hiRes(thumbnail, 1080), null, Modifier.matchParentSize(), contentScale = ContentScale.Crop)
                        Box(Modifier.matchParentSize().background(fade))
                        if (sideBySide) Box(Modifier.matchParentSize().background(
                            Brush.verticalGradient(0.7f to Color.Transparent, 1f to page)))
                    }
                }
                Column(Modifier.align(if (sideBySide) Alignment.CenterStart else Alignment.BottomStart).width(contentWidth)) {
                    val titleArea = if (photo && !sideBySide) {
                        Modifier.background(Brush.verticalGradient(0f to Color.Transparent, 0.30f to page)).padding(top = 48.dp)
                    } else Modifier
                    Heading(titleArea.fillMaxWidth().padding(horizontal = edge, vertical = 12.dp))
                    if (sideBySide) Box(Modifier.padding(horizontal = edge)) { actions() }
                }
            }
            if (!sideBySide) Box(Modifier.padding(horizontal = edge)) { actions() }
        }
    }
}

@Composable
fun ArtistScreen(id: String) {
    var refresh by remember(id) { mutableIntStateOf(0) }
    var expanded by remember(id) { mutableStateOf(false) }
    val result by load(id to refresh) { YouTube.artist(id) }
    val a = result?.getOrNull()
    val lib by Stores.library.state.collectAsState()
    val settings by Stores.settings.state.collectAsState()
    val player by Player.state.collectAsState()
    if (result == null) return Loading()
    if (a == null) return ErrorBox("Artist unavailable. Check your connection and retry.") { refresh++ }
    val songs = a.sections.flatMap { it.items }.filterIsInstance<SongItem>().filterContent(settings).distinctBy { it.id }.map { it.toSong() }
    val saved = lib.savedArtists.any { it.id == a.artist.id }
    VScrollColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 32.dp)) {
        item {
            val artist = a.artist
            val play = { artist.playEndpoint?.let { Player.startRadio(it, artist.title) } ?: Player.playQueue(songs, title = artist.title) }
            val shuffle = { artist.shuffleEndpoint?.let { Player.startRadio(it, artist.title) } ?: Player.playQueue(songs, songs.indices.random(), artist.title, shuffle = true) }
            val toggleSaved = { Library.toggleSaved("artist", SavedRef(artist.id, artist.title, null, artist.thumbnail)) }
            val canShuffle = artist.shuffleEndpoint != null || songs.isNotEmpty()
            val canPlay = artist.playEndpoint != null || songs.isNotEmpty()
            if (isUtaloomGlass) {
                GlassArtistHeader(artist.title, artist.thumbnail, shuffle.takeIf { canShuffle }) {
                    FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        if (canPlay) GlassCatalogPlay(play, Modifier.widthIn(min = 112.dp))
                        artist.radioEndpoint?.let { ep ->
                            GlassCatalogAction("Radio", { Player.startRadio(ep, artist.title) }, icon = Icons.Default.Radio)
                        }
                        GlassCatalogAction(if (saved) "Saved on device" else "Save on device", toggleSaved,
                            icon = if (saved) Icons.Default.Favorite else Icons.Default.FavoriteBorder)
                        PinAction(com.utaloom.data.HomePin("artist", SavedRef(artist.id, artist.title, thumbnail = artist.thumbnail)))
                        AccountSaveAction(artist.id, "Subscribe on YouTube Music", "Unsubscribe on YouTube Music") { desired ->
                            YouTube.subscribeChannel(artist.channelId ?: artist.id, desired)
                        }
                    }
                }
                return@item
            }
            @Composable
            fun ArtistDetails(modifier: Modifier) {
                Column(modifier, verticalArrangement = Arrangement.spacedBy(16.dp)) {
                    Text(a.artist.title, style = MaterialTheme.typography.headlineLarge, maxLines = 3, overflow = TextOverflow.Ellipsis, modifier = Modifier.semantics { heading() })
                    FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (canPlay) {
                            val interaction = rememberControlInteraction()
                            Button(play,
                                Modifier.heightIn(min = 44.dp).desktopControl(interaction, CircleShape), shape = CircleShape, interactionSource = interaction) {
                                Icon(Icons.Default.PlayArrow, null, Modifier.size(20.dp)); Spacer(Modifier.width(6.dp)); Text(tr("Play"))
                            }
                        }
                        if (canShuffle) {
                            val interaction = rememberControlInteraction()
                            OutlinedButton(shuffle,
                                Modifier.heightIn(min = 44.dp).desktopControl(interaction, CircleShape), shape = CircleShape, interactionSource = interaction) {
                                Icon(Icons.Default.Shuffle, null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text(tr("Shuffle"))
                            }
                        }
                        a.artist.radioEndpoint?.let { ep ->
                            val interaction = rememberControlInteraction()
                            OutlinedButton({ Player.startRadio(ep, a.artist.title) }, Modifier.heightIn(min = 44.dp).desktopControl(interaction, CircleShape), shape = CircleShape, interactionSource = interaction) {
                                Icon(Icons.Default.Radio, null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text("Radio")
                            }
                        }
                    }
                    FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        val interaction = rememberControlInteraction()
                        OutlinedButton(toggleSaved,
                            Modifier.heightIn(min = 44.dp).desktopControl(interaction, CircleShape), shape = CircleShape, interactionSource = interaction) {
                            Icon(if (saved) Icons.Default.Favorite else Icons.Default.FavoriteBorder, null, Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp)); Text(tr(if (saved) "Saved on device" else "Save on device"))
                        }
                        PinAction(com.utaloom.data.HomePin("artist", SavedRef(artist.id, artist.title, thumbnail = artist.thumbnail)))
                        AccountSaveAction(a.artist.id, "Subscribe on YouTube Music", "Unsubscribe on YouTube Music") { desired ->
                            YouTube.subscribeChannel(a.artist.channelId ?: a.artist.id, desired)
                        }
                    }
                }
            }
            BoxWithConstraints(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 16.dp)) {
                val coverSize = minOf(360.dp, maxWidth)
                // Square hero preserves the artist's supplied artwork instead of cropping it into an avatar.
                if (maxWidth < 680.dp * LocalDensity.current.fontScale) Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(24.dp)) {
                    Thumb(a.artist.thumbnail, coverSize, RoundedCornerShape(4.dp))
                    ArtistDetails(Modifier.fillMaxWidth())
                } else Row(horizontalArrangement = Arrangement.spacedBy(28.dp), verticalAlignment = Alignment.CenterVertically) {
                    Thumb(a.artist.thumbnail, 280.dp, RoundedCornerShape(4.dp))
                    ArtistDetails(Modifier.weight(1f))
                }
            }
        }
        if (!a.description.isNullOrBlank() || !a.subscriberCountText.isNullOrBlank() || !a.monthlyListenerCount.isNullOrBlank()) item {
            Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(tr("About"), style = MaterialTheme.typography.titleMedium, modifier = Modifier.semantics { heading() })
                listOfNotNull(a.subscriberCountText, a.monthlyListenerCount).filter { it.isNotBlank() }.forEach {
                    Text(it, color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
                }
                if (!a.description.isNullOrBlank()) {
                    Text(a.description!!, maxLines = if (expanded) Int.MAX_VALUE else 3, overflow = TextOverflow.Ellipsis,
                        color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
                    val interaction = rememberControlInteraction()
                    TextButton({ expanded = !expanded }, Modifier.heightIn(min = 44.dp).desktopControl(interaction), interactionSource = interaction) { Text(tr(if (expanded) "Show less" else "Show more")) }
                }
            }
        }
        a.sections.forEach { section ->
            val shown = section.items.filterContent(settings)
            val more = section.moreEndpoint?.let { ep -> { Nav.go(Screen.ArtistItems(section.title, ep)) } }
            if (shown.isNotEmpty() && shown.all { it is SongItem }) {
                item { SectionTitle(section.title) { if (more != null) TextButton(more, Modifier.heightIn(min = 44.dp).pointerHoverIcon(PointerIcon.Hand)) { Text(tr("More")) } } }
                val sectionSongs = shown.filterIsInstance<SongItem>().map { it.toSong() }
                itemsIndexed(sectionSongs) { index, song -> SongRow(song, { Player.playQueue(sectionSongs, index, section.title) }, playing = player.current?.id == song.id) }
            } else carousel(section.title, shown, more)
        }
        if (a.sections.isEmpty()) item { Text(tr("No releases available for this artist."), Modifier.padding(16.dp), color = MaterialTheme.colorScheme.onSurfaceVariant) }
    }
}

@Composable
fun BrowseScreen(title: String, endpoint: BrowseEndpoint) {
    val result by load(endpoint) { YouTube.browse(endpoint.browseId, endpoint.params) }
    val page = result?.getOrNull()
    if (result == null) return Loading()
    if (page == null) return ErrorBox(result?.exceptionOrNull()?.message ?: "Unavailable")
    VScrollColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 24.dp)) {
        item { Text(page.title ?: title, style = MaterialTheme.typography.headlineLarge, modifier = Modifier.padding(24.dp)) }
        page.items.forEachIndexed { i, section ->
            if (section.items.all { it is SongItem }) {
                section.title?.let { title -> item { SectionTitle(title) } }
                val songs = section.items.filterIsInstance<SongItem>().map { it.toSong() }
                items(songs) { s -> SongRow(s, { Player.playQueue(songs, songs.indexOf(s), title) }) }
            } else carousel(section.title ?: "Section ${i + 1}", section.items)
        }
    }
}

@Composable
fun ArtistItemsScreen(title: String, endpoint: BrowseEndpoint) {
    var list by remember(endpoint) { mutableStateOf<List<YTItem>>(emptyList()) }
    var cont by remember(endpoint) { mutableStateOf<String?>(null) }
    var loaded by remember(endpoint) { mutableStateOf(false) }
    var error by remember(endpoint) { mutableStateOf<String?>(null) }
    var more by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    LaunchedEffect(endpoint) {
        withContext(Dispatchers.IO) { YouTube.artistItems(endpoint) }
            .onSuccess { list = it.items; cont = it.continuation }
            .onFailure { error = it.message }
        loaded = true
    }
    if (!loaded) return Loading()
    if (error != null) return ErrorBox(error!!)
    val songs = list.filterIsInstance<SongItem>().map { it.toSong() }
    VScrollColumn(Modifier.fillMaxSize()) {
        item { Text(title, style = MaterialTheme.typography.headlineLarge, modifier = Modifier.padding(24.dp)) }
        items(list) { ItemRow(it, songs, title) }
        if (cont != null) item {
            Box(Modifier.fillMaxWidth().padding(16.dp), contentAlignment = Alignment.Center) {
                if (more) CircularProgressIndicator(Modifier.size(24.dp))
                else TextButton({
                    more = true
                    scope.launch {
                        withContext(Dispatchers.IO) { YouTube.artistItemsContinuation(cont!!) }
                            .onSuccess { list += it.items; cont = it.continuation }
                        more = false
                    }
                }) { Text(tr("Load more")) }
            }
        }
    }
}
