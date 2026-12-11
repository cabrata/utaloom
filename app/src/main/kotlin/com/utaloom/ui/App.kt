package com.utaloom.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.*
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.PopupProperties
import coil3.ImageLoader
import coil3.compose.LocalPlatformContext
import coil3.compose.setSingletonImageLoaderFactory
import coil3.network.ktor3.KtorNetworkFetcherFactory
import coil3.request.ImageRequest
import com.utaloom.data.PlaylistImports
import com.utaloom.data.Stores
import com.utaloom.innertube.YouTube
import com.utaloom.innertube.models.YouTubeLocale
import com.utaloom.platform.artworkBitmap
import com.utaloom.playback.Downloads
import com.utaloom.playback.Player
import com.utaloom.together.ListenTogether
import com.utaloom.together.Connection
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Restore the shared YouTube session after the platform has initialized its data directory. */
fun applySession() {
    val s = Stores.settings.value
    YouTube.locale = YouTubeLocale(gl = s.contentCountry, hl = s.contentLanguage)
    YouTube.cookie = s.cookie
    YouTube.visitorData = s.visitorData
    YouTube.dataSyncId = s.dataSyncId
    YouTube.useLoginForBrowse = s.useLoginForBrowse
    YouTube.offlineMode = s.offlineMode
    if (!s.offlineMode && s.visitorData == null) Thread {
        kotlinx.coroutines.runBlocking { YouTube.visitorData() }.onSuccess { v ->
            YouTube.visitorData = v
            Stores.settings.update { it.copy(visitorData = v) }
        }
    }.start()
}

private enum class Panel { NONE, QUEUE, LYRICS }

@Composable
fun UtaloomApp(vlcError: String? = null, fullscreen: Boolean, onFullscreenChange: (Boolean) -> Unit, onOpenMini: () -> Unit = com.utaloom.platform.DesktopWindows::showMini) {
    val settings by Stores.settings.state.collectAsState()
    val player by Player.state.collectAsState()
    val lt by ListenTogether.state.collectAsState()
    val downloadErrors by Downloads.errors.collectAsState()
    val dark = when (settings.darkMode) { "dark", "black" -> true; "light" -> false; else -> isSystemInDarkTheme() }
    LaunchedEffect(settings.offlineMode) {
        YouTube.offlineMode = settings.offlineMode
        if (settings.offlineMode && (ListenTogether.inRoom || lt.connection in setOf(Connection.CONNECTING, Connection.CONNECTED, Connection.RECONNECTING))) ListenTogether.leaveRoom()
    }
    var seed by remember { mutableStateOf(DefaultSeed) }
    var fullPlayer by rememberSaveable { mutableStateOf(false) }
    val showFullPlayer = fullPlayer || fullscreen
    var fullPage by rememberSaveable { mutableStateOf(PlayerPage.NOW_PLAYING) }
    var panel by rememberSaveable { mutableStateOf(Panel.NONE) }
    val snackbar = remember { SnackbarHostState() }
    val focus = LocalFocusManager.current
    val keyboard = LocalSoftwareKeyboardController.current
    val keyboardVisible = WindowInsets.ime.getBottom(LocalDensity.current) > 0

    LaunchedEffect(player.current, fullscreen) {
        if (player.current == null) {
            fullPlayer = false
            panel = Panel.NONE
            if (fullscreen) onFullscreenChange(false)
        }
    }
    LaunchedEffect(fullscreen) {
        if (fullscreen) {
            focus.clearFocus()
            keyboard?.hide()
        }
    }

    setSingletonImageLoaderFactory { ctx -> ImageLoader.Builder(ctx).components { add(KtorNetworkFetcherFactory()) }.build() }

    val ctx = LocalPlatformContext.current
    LaunchedEffect(player.current?.thumbnail, settings.dynamicColor, settings.offlineMode) {
        val url = player.current?.thumbnail
        seed = if (!settings.dynamicColor || settings.offlineMode || url == null) DefaultSeed else withContext(Dispatchers.IO) {
            runCatching {
                val img = coil3.SingletonImageLoader.get(ctx).execute(ImageRequest.Builder(ctx).data(hiRes(url, 120)).build()).image
                img?.let(::artworkBitmap)?.let(::extractSeed)
            }.getOrNull()
        } ?: DefaultSeed
    }
    LaunchedEffect(player.error) { player.error?.let { snackbar.showSnackbar(it); Player.clearError() } }
    LaunchedEffect(lt.message) { lt.message?.let { snackbar.showSnackbar(it); ListenTogether.clearMessage() } }
    LaunchedEffect(downloadErrors) {
        downloadErrors.values.firstOrNull()?.let { Downloads.clearErrors(); snackbar.showSnackbar(it) }
    }
    LaunchedEffect(Unit) {
        if (vlcError != null) snackbar.showSnackbar(vlcError, duration = SnackbarDuration.Indefinite)
    }
    LaunchedEffect(Unit) {
        PlaylistImports.events.collect { e ->
            val r = snackbar.showSnackbar(PlaylistImports.summary(e), actionLabel = if (e is PlaylistImports.Done) "Open" else null, withDismissAction = true, duration = SnackbarDuration.Long)
            if (r == SnackbarResult.ActionPerformed && e is PlaylistImports.Done) Nav.go(Screen.LocalPlaylist(e.playlistId))
        }
    }
    val importing by PlaylistImports.progress.collectAsState()
    LaunchedEffect(settings.offlineMode) {
        if (settings.offlineMode) return@LaunchedEffect
        val update = withContext(Dispatchers.IO) { runCatching { com.utaloom.platform.Updates.check() }.getOrNull() } ?: return@LaunchedEffect
        val r = snackbar.showSnackbar("Utaloom ${update.tag_name} is available (you have ${com.utaloom.platform.Updates.current})", actionLabel = "Download", withDismissAction = true, duration = SnackbarDuration.Indefinite)
        if (r == SnackbarResult.ActionPerformed) com.utaloom.platform.Updates.open(update.html_url)
    }

    UtaloomTheme(seed, dark, appStyle = settings.appStyle, black = settings.darkMode == "black") {
        val glass = isUtaloomGlass
        Surface(color = MaterialTheme.colorScheme.background) {
            BoxWithConstraints(Modifier.fillMaxSize()) {
                val compact = maxWidth < 840.dp
                val panelWidth = minOf(380.dp, maxWidth * 0.4f)
                LaunchedEffect(compact) {
                    if (compact && panel != Panel.NONE) {
                        fullPage = if (panel == Panel.QUEUE) PlayerPage.QUEUE else PlayerPage.LYRICS
                        panel = Panel.NONE
                        fullPlayer = true
                    }
                }
                if (!fullscreen) Column(Modifier.fillMaxSize()) {
                    Row(Modifier.weight(1f)) {
                        if (!compact) Sidebar()
                        val contentModifier = if (glass || compact) Modifier else Modifier.padding(top = 8.dp, end = 8.dp).clip(RoundedCornerShape(20.dp))
                        Column(Modifier.weight(1f).fillMaxHeight().then(contentModifier).background(if (glass) MaterialTheme.colorScheme.background else MaterialTheme.colorScheme.surfaceContainerLow)) {
                            TopBar(compact)
                            if (settings.offlineMode) OfflineNotice(compact)
                            importing?.takeIf { it.background }?.let { p ->
                                Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                    ImportProgress(p, Modifier.weight(1f))
                                    TextButton(PlaylistImports::cancel) { Text("Cancel") }
                                }
                            }
                            Box(Modifier.weight(1f)) { Content() }
                        }
                        if (!compact) AnimatedVisibility(panel != Panel.NONE) {
                            Box(Modifier.width(panelWidth).fillMaxHeight().padding(top = 8.dp, end = 8.dp).clip(RoundedCornerShape(20.dp)).background(MaterialTheme.colorScheme.surfaceContainerLow)) {
                                if (panel == Panel.QUEUE) QueuePanel(compact = true) else LyricsPanel()
                            }
                        }
                    }
                    if (player.current != null && (!compact || !keyboardVisible)) {
                        if (compact) MobilePlayerBar(onOpenFull = {
                            focus.clearFocus(); keyboard?.hide()
                            fullPage = PlayerPage.NOW_PLAYING; fullPlayer = true
                        })
                        else PlayerBar(
                            onOpenFull = { fullPage = PlayerPage.NOW_PLAYING; fullPlayer = true },
                            onOpenQueue = { panel = if (panel == Panel.QUEUE) Panel.NONE else Panel.QUEUE },
                            onOpenLyrics = { panel = if (panel == Panel.LYRICS) Panel.NONE else Panel.LYRICS },
                            onFullscreen = { fullPage = PlayerPage.NOW_PLAYING; fullPlayer = true; onFullscreenChange(true) },
                            onOpenMini = onOpenMini,
                        )
                    }
                    if (compact && !keyboardVisible) BottomNavigation()
                }
                if (showFullPlayer && player.current != null) {
                    FullPlayer(
                        onClose = { fullPlayer = false; onFullscreenChange(false) },
                        fullscreen = fullscreen,
                        onToggleFullscreen = { fullPlayer = true; onFullscreenChange(!fullscreen) },
                        compact = compact,
                        initialPage = fullPage,
                    )
                }
                val bottom = if (showFullPlayer || keyboardVisible) 16.dp else if (compact) {
                    if (player.current != null) 152.dp else 88.dp
                } else if (player.current != null) 96.dp else 16.dp
                SnackbarHost(snackbar, Modifier.align(Alignment.BottomCenter).padding(bottom = bottom))
            }
        }
    }
}

@Composable
private fun Sidebar() {
    val current = Nav.stack.first()
    val lt by ListenTogether.state.collectAsState()
    val settings by Stores.settings.state.collectAsState()
    if (isUtaloomGlass) {
        val player by Player.state.collectAsState()
        GlassChrome(if (settings.offlineMode) null else player.current?.thumbnail,
            Modifier.padding(start = 12.dp, top = 12.dp, end = 16.dp, bottom = 12.dp).width(108.dp).fillMaxHeight()) {
            Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 8.dp, vertical = 14.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                Image(painterResource("icon.png"), "Utaloom", Modifier.size(44.dp).padding(4.dp))
                Text("Utaloom", style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(top = 4.dp, bottom = 20.dp))
                GlassNavItem("Home", Icons.Default.Home, current == Screen.Home) { Nav.root(Screen.Home) }
                GlassNavItem("Explore", Icons.Default.Explore, current == Screen.Explore) { Nav.root(Screen.Explore) }
                GlassNavItem("Library", Icons.Default.LibraryMusic, current == Screen.Library) { Nav.root(Screen.Library) }
                GlassNavItem("Together", Icons.Default.Groups, current == Screen.Together, lt.joinRequests.size + lt.suggestions.size) { Nav.root(Screen.Together) }
                Spacer(Modifier.height(24.dp))
                if (!settings.offlineMode) settings.accountAvatar?.let { Thumb(it, 32.dp, CircleShape, Modifier.padding(bottom = 8.dp)) }
                GlassNavItem("Settings", Icons.Default.Settings, current == Screen.Settings) { Nav.root(Screen.Settings) }
            }
        }
        return
    }
    NavigationRail(Modifier.fillMaxHeight().padding(vertical = 8.dp), containerColor = Color.Transparent, windowInsets = WindowInsets(0, 0, 0, 0), header = {
        Image(painterResource("icon.png"), "Utaloom", Modifier.size(44.dp).padding(4.dp))
    }) {
        Spacer(Modifier.height(12.dp))
        RailItem("Home", Icons.Default.Home, current == Screen.Home) { Nav.root(Screen.Home) }
        RailItem("Explore", Icons.Default.Explore, current == Screen.Explore) { Nav.root(Screen.Explore) }
        RailItem("Library", Icons.Default.LibraryMusic, current == Screen.Library) { Nav.root(Screen.Library) }
        RailItem("Together", Icons.Default.Groups, current == Screen.Together, badge = lt.joinRequests.size + lt.suggestions.size) { Nav.root(Screen.Together) }
        Spacer(Modifier.weight(1f))
        settings.accountAvatar?.let { Thumb(it, 32.dp, CircleShape, Modifier.padding(bottom = 8.dp)) }
        RailItem("Settings", Icons.Default.Settings, current == Screen.Settings) { Nav.root(Screen.Settings) }
    }
}

@Composable
private fun RailItem(label: String, icon: ImageVector, selected: Boolean, badge: Int = 0, onClick: () -> Unit) {
    val interaction = rememberControlInteraction()
    NavigationRailItem(selected, onClick, icon = {
        BadgedBox(badge = { if (badge > 0) Badge { Text("$badge") } }) { Icon(icon, label) }
    }, label = { Text(label) }, modifier = Modifier.desktopControl(interaction), interactionSource = interaction)
}

@Composable
private fun GlassNavItem(label: String, icon: ImageVector, selected: Boolean, badge: Int = 0, modifier: Modifier = Modifier, onClick: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val interaction = rememberControlInteraction()
    val foreground = if (selected) colors.primary else colors.onSurfaceVariant
    FilledTonalButton(onClick, modifier.padding(vertical = 3.dp).heightIn(min = 66.dp)
        .desktopControl(interaction).semantics { this.selected = selected; if (badge > 0) stateDescription = "$badge pending items" },
        shape = GlassButtonShape, interactionSource = interaction, contentPadding = PaddingValues(horizontal = 4.dp, vertical = 8.dp),
        colors = ButtonDefaults.filledTonalButtonColors(containerColor = if (selected) colors.primaryContainer else Color.Transparent, contentColor = foreground)) {
        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(3.dp)) {
            BadgedBox(badge = { if (badge > 0) Badge { Text("$badge") } }) { Icon(icon, null, Modifier.size(22.dp)) }
            Text(label, style = MaterialTheme.typography.labelSmall, fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                maxLines = 1, overflow = TextOverflow.Ellipsis)
            // The underline marks the current destination without relying on color alone.
            Box(Modifier.width(16.dp).height(3.dp).background(if (selected) foreground else Color.Transparent, RoundedCornerShape(2.dp)))
        }
    }
}

@Composable
private fun BottomNavigation() {
    val current = Nav.stack.first()
    val lt by ListenTogether.state.collectAsState()
    val destinations = listOf(
        Triple(Screen.Home, "Home", Icons.Default.Home),
        Triple(Screen.Explore, "Explore", Icons.Default.Explore),
        Triple(Screen.Library, "Library", Icons.Default.LibraryMusic),
        Triple(Screen.Together, "Together", Icons.Default.Groups),
        Triple(Screen.Settings, "Settings", Icons.Default.Settings),
    )
    if (isUtaloomGlass) {
        val player by Player.state.collectAsState()
        val settings by Stores.settings.state.collectAsState()
        GlassChrome(if (settings.offlineMode) null else player.current?.thumbnail, Modifier.padding(horizontal = 12.dp, vertical = 8.dp).fillMaxWidth()) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 6.dp), horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                destinations.forEach { (screen, label, icon) ->
                    GlassNavItem(label, icon, current == screen,
                        if (screen == Screen.Together) lt.joinRequests.size + lt.suggestions.size else 0, Modifier.weight(1f)) { Nav.root(screen) }
                }
            }
        }
    } else NavigationBar(windowInsets = WindowInsets(0, 0, 0, 0)) {
        destinations.forEach { (screen, label, icon) ->
            val interaction = rememberControlInteraction()
            NavigationBarItem(current == screen, onClick = { Nav.root(screen) }, icon = {
                val badge = if (screen == Screen.Together) lt.joinRequests.size + lt.suggestions.size else 0
                BadgedBox(badge = { if (badge > 0) Badge { Text("$badge") } }) { Icon(icon, label) }
            }, label = { Text(label, style = MaterialTheme.typography.labelSmall, maxLines = 1, overflow = TextOverflow.Ellipsis) }, alwaysShowLabel = current == screen,
                modifier = Modifier.desktopControl(interaction), interactionSource = interaction)
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun TopBar(compact: Boolean) {
    var query by rememberSaveable { mutableStateOf("") }
    var suggestions by remember { mutableStateOf<List<String>>(emptyList()) }
    var focused by remember { mutableStateOf(false) }
    var selectedSuggestion by remember { mutableIntStateOf(-1) }
    val lib by Stores.library.state.collectAsState()
    val settings by Stores.settings.state.collectAsState()
    val glass = isUtaloomGlass
    val focus = LocalFocusManager.current
    val keyboard = LocalSoftwareKeyboardController.current
    LaunchedEffect(query, settings.offlineMode) {
        selectedSuggestion = -1
        suggestions = emptyList()
        if (settings.offlineMode || query.isBlank()) return@LaunchedEffect
        kotlinx.coroutines.delay(250)
        suggestions = withContext(Dispatchers.IO) { YouTube.searchSuggestions(query) }.getOrNull()?.queries.orEmpty().take(8)
    }
    fun submit(q: String) {
        val trimmed = q.trim()
        if (trimmed.isEmpty()) return
        query = trimmed
        focused = false
        keyboard?.hide()
        focus.clearFocus()
        Nav.go(Screen.Search(trimmed))
    }
    Column(Modifier.fillMaxWidth()) {
        val title = when (Nav.current) { Screen.Home -> "Listen now"; Screen.Explore -> "Explore"; Screen.Together -> "Listen together"; else -> null }
        if (glass && title != null) Text(title, style = MaterialTheme.typography.headlineLarge,
            modifier = Modifier.padding(start = if (compact) 20.dp else 24.dp, end = 24.dp, top = 20.dp, bottom = 4.dp).semantics { heading() })
        Row(Modifier.fillMaxWidth().padding(horizontal = if (compact) 8.dp else 16.dp, vertical = if (compact) 8.dp else 12.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (!compact || Nav.stack.size > 1) {
                val interaction = rememberControlInteraction()
                IconButton({ Nav.back() }, enabled = Nav.stack.size > 1, interactionSource = interaction,
                    modifier = Modifier.desktopControl(interaction, enabled = Nav.stack.size > 1)) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") }
            }
            BoxWithConstraints(Modifier.widthIn(max = 640.dp).weight(1f)) {
                val searchWidth = maxWidth
                val shown = if (settings.offlineMode) emptyList() else if (query.isBlank()) lib.searchHistory.take(8) else suggestions
                val interaction = rememberControlInteraction()
                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it; focused = true; selectedSuggestion = -1 },
                    label = { Text(if (settings.offlineMode) "Search downloads" else "Search music") },
                    placeholder = { Text(if (settings.offlineMode) "Downloaded songs and artists" else if (compact) "Songs, albums, artists" else "Songs, albums, artists, podcasts") },
                    leadingIcon = { Icon(Icons.Default.Search, null) },
                    trailingIcon = { if (query.isNotEmpty()) IconButton({ query = "" }, Modifier.pointerHoverIcon(PointerIcon.Hand)) { Icon(Icons.Default.Close, "Clear search") } },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                    keyboardActions = KeyboardActions(onSearch = { submit(query) }),
                    shape = if (glass) GlassButtonShape else RoundedCornerShape(28.dp),
                    interactionSource = interaction,
                    modifier = Modifier.fillMaxWidth().onPreviewKeyEvent {
                        if (it.type != KeyEventType.KeyDown) false else when (it.key) {
                            Key.DirectionDown -> if (focused && shown.isNotEmpty()) { selectedSuggestion = (selectedSuggestion + 1).coerceAtMost(shown.lastIndex); true } else false
                            Key.DirectionUp -> if (focused && shown.isNotEmpty()) { selectedSuggestion = (selectedSuggestion - 1).coerceAtLeast(0); true } else false
                            Key.Enter -> { submit(shown.getOrNull(selectedSuggestion) ?: query); true }
                            Key.Escape -> { focused = false; keyboard?.hide(); focus.clearFocus(); true }
                            else -> false
                        }
                    }.onFocusChanged { focused = it.isFocused },
                )
                val menuModifier = Modifier.width(searchWidth)
                DropdownMenu(focused && shown.isNotEmpty(), { focused = false }, properties = PopupProperties(focusable = false), modifier = menuModifier) {
                    shown.forEachIndexed { index, s ->
                        DropdownMenuItem(
                            text = { Text(s) },
                            leadingIcon = { Icon(if (query.isBlank()) Icons.Default.History else Icons.Default.Search, null) },
                            trailingIcon = if (query.isBlank()) ({ IconButton({ com.utaloom.data.Library.removeSearch(s) }, Modifier.pointerHoverIcon(PointerIcon.Hand)) { Icon(Icons.Default.Close, "Remove $s from search history") } }) else null,
                            modifier = Modifier.pointerHoverIcon(PointerIcon.Hand).background(if (index == selectedSuggestion) MaterialTheme.colorScheme.secondaryContainer else Color.Transparent),
                            onClick = { submit(s) },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun OfflineNotice(compact: Boolean) {
    val interaction = rememberControlInteraction()
    Row(Modifier.fillMaxWidth().padding(horizontal = if (compact) 16.dp else 24.dp, vertical = 6.dp)
        .semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite }, verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Icon(Icons.Default.WifiOff, null, Modifier.size(20.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(if (compact) "Offline mode" else "Offline mode. Play downloaded music or use your local library.",
            Modifier.weight(1f), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        TextButton({ Nav.go(Screen.SongList("Downloads", "downloads")) }, Modifier.desktopControl(interaction), interactionSource = interaction) { Text("Downloads") }
    }
}

@Composable
private fun Content() {
    when (val s = Nav.current) {
        Screen.Home -> HomeScreen()
        Screen.Explore -> ExploreScreen()
        Screen.Library -> LibraryScreen()
        Screen.Together -> TogetherScreen()
        Screen.Settings -> SettingsScreen()
        Screen.Stats, Screen.Statistics -> StatsScreen()
        Screen.Encore -> EncoreScreen()
        is Screen.Search -> SearchScreen(s.query)
        is Screen.Album -> AlbumScreen(s.browseId)
        is Screen.Artist -> ArtistScreen(s.browseId)
        is Screen.Playlist -> PlaylistScreen(s.playlistId)
        is Screen.LocalPlaylist -> LocalPlaylistScreen(s.id)
        is Screen.Browse -> BrowseScreen(s.title, s.endpoint)
        is Screen.ArtistItems -> ArtistItemsScreen(s.title, s.endpoint)
        is Screen.SongList -> SongListScreen(s.title, s.kind)
    }
}
