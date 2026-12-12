package com.utaloom.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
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
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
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
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.PopupProperties
import coil3.ImageLoader
import coil3.compose.LocalPlatformContext
import coil3.SingletonImageLoader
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

internal fun configureImageLoader() {
    SingletonImageLoader.setSafe { ctx -> ImageLoader.Builder(ctx).components { add(KtorNetworkFetcherFactory()) }.build() }
}

/** Restore the shared YouTube session after the platform has initialized its data directory. */
fun applySession() {
    val s = Stores.settings.value
    YouTube.locale = YouTubeLocale(gl = s.contentCountry, hl = s.contentLanguage)
    YouTube.cookie = s.cookie
    YouTube.authUser = s.authUser.toString()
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
    val alarmError by com.utaloom.playback.MusicAlarms.error.collectAsState()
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
    var searchActive by rememberSaveable { mutableStateOf(false) }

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
    LaunchedEffect(alarmError) { alarmError?.let { snackbar.showSnackbar(it); com.utaloom.playback.MusicAlarms.clearError() } }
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
                        Box(Modifier.weight(1f).fillMaxHeight(), contentAlignment = Alignment.TopCenter) {
                            Column(Modifier.fillMaxHeight().widthIn(max = 1200.dp).fillMaxWidth().background(MaterialTheme.colorScheme.background)) {
                                TopBar(compact, searchActive, onOpenSettings = { Nav.root(Screen.Settings) }, onOpenRecognition = { Nav.go(Screen.Recognition) },
                                    onOpenExplore = { Nav.root(Screen.Explore) }, onSearchFocus = { searchActive = true })
                                if (settings.offlineMode) OfflineNotice(compact)
                                importing?.takeIf { it.background }?.let { p ->
                                    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                        ImportProgress(p, Modifier.weight(1f))
                                        TextButton(PlaylistImports::cancel) { Text("Cancel") }
                                    }
                                }
                                Box(Modifier.weight(1f)) { Content() }
                            }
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
                    if (!keyboardVisible) BottomNavigation(searchActive, onSearch = {
                        searchActive = true
                        Nav.root(Screen.Search(""))
                    }, onDestination = { screen -> searchActive = false; Nav.root(screen) })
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
private fun GlassNavItem(
    label: String,
    icon: ImageVector,
    selected: Boolean,
    badge: Int = 0,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val interaction = rememberControlInteraction()
    Column(
        modifier = modifier.heightIn(min = 64.dp).selectable(selected = selected, interactionSource = interaction, indication = androidx.compose.foundation.LocalIndication.current, role = androidx.compose.ui.semantics.Role.Tab, onClick = onClick)
            .desktopControl(interaction).semantics {
                this.selected = selected
                if (badge > 0) stateDescription = "$badge pending items"
            },
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Box(Modifier.height(36.dp).width(60.dp), contentAlignment = Alignment.Center) {
            if (selected) Box(Modifier.size(width = 56.dp, height = 32.dp).background(colors.primaryContainer, RoundedCornerShape(18.dp)))
            BadgedBox(badge = { if (badge > 0) Badge { Text("$badge") } }) {
                Icon(icon, label, Modifier.size(22.dp), tint = if (selected) colors.onPrimaryContainer else colors.onSurfaceVariant)
            }
        }
        Text(label, style = MaterialTheme.typography.labelSmall, fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
            color = if (selected) colors.primary else colors.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
private fun BottomNavigation(searchActive: Boolean, onSearch: () -> Unit, onDestination: (Screen) -> Unit) {
    val root = Nav.stack.first()
    val current = Nav.current
    val lt by ListenTogether.state.collectAsState()
    val destinations = listOf(
        Triple(Screen.Home, "Home", Icons.Default.Home),
        Triple(Screen.Search(""), "Search", Icons.Default.Search),
        Triple(Screen.Together, "Together", Icons.Default.Groups),
        Triple(Screen.Library, "Library", Icons.Default.LibraryMusic),
    )
    val selectedSearch = searchActive || current is Screen.Search
    if (isUtaloomGlass) {
        val player by Player.state.collectAsState()
        val settings by Stores.settings.state.collectAsState()
        Box(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp), contentAlignment = Alignment.Center) {
            GlassChrome(if (settings.offlineMode) null else player.current?.thumbnail, Modifier.widthIn(max = 520.dp).fillMaxWidth()) {
                Row(Modifier.fillMaxWidth().padding(horizontal = 6.dp), horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                    destinations.forEach { (screen, label, icon) ->
                        val selected = if (screen is Screen.Search) selectedSearch else !selectedSearch && root == screen
                        GlassNavItem(label, icon, selected,
                            if (screen == Screen.Together) lt.joinRequests.size + lt.suggestions.size else 0, Modifier.weight(1f)) {
                            if (screen is Screen.Search) onSearch() else onDestination(screen)
                        }
                    }
                }
            }
        }
    } else Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
        NavigationBar(Modifier.widthIn(max = 640.dp).fillMaxWidth(), windowInsets = WindowInsets(0, 0, 0, 0)) {
            destinations.forEach { (screen, label, icon) ->
                val selected = if (screen is Screen.Search) selectedSearch else !selectedSearch && root == screen
                val interaction = rememberControlInteraction()
                NavigationBarItem(selected, onClick = {
                    if (screen is Screen.Search) onSearch() else onDestination(screen)
                }, icon = {
                    val badge = if (screen == Screen.Together) lt.joinRequests.size + lt.suggestions.size else 0
                    BadgedBox(badge = { if (badge > 0) Badge { Text("$badge") } }) { Icon(icon, label) }
                }, label = { Text(label, style = MaterialTheme.typography.labelSmall, maxLines = 1, overflow = TextOverflow.Ellipsis) }, alwaysShowLabel = true,
                    modifier = Modifier.desktopControl(interaction), interactionSource = interaction)
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun TopBar(
    compact: Boolean,
    searchActive: Boolean,
    onOpenSettings: () -> Unit,
    onOpenRecognition: () -> Unit,
    onOpenExplore: () -> Unit,
    onSearchFocus: () -> Unit,
) {
    var query by rememberSaveable { mutableStateOf("") }
    val searchQuery = (Nav.current as? Screen.Search)?.query
    var suggestions by remember { mutableStateOf<List<String>>(emptyList()) }
    var focused by remember { mutableStateOf(false) }
    var selectedSuggestion by remember { mutableIntStateOf(-1) }
    val lib by Stores.library.state.collectAsState()
    val settings by Stores.settings.state.collectAsState()
    val glass = isUtaloomGlass
    val focus = LocalFocusManager.current
    val keyboard = LocalSoftwareKeyboardController.current
    val searchFocus = remember { FocusRequester() }
    val home = Nav.current == Screen.Home
    if (Nav.current == Screen.Settings || Nav.current is Screen.SettingsPage) return
    LaunchedEffect(searchQuery) { if (searchQuery != null) query = searchQuery }
    LaunchedEffect(searchActive, searchQuery) {
        if (searchActive && searchQuery == "") {
            withFrameNanos { }
            searchFocus.requestFocus()
        }
    }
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
        onSearchFocus()
        keyboard?.hide()
        focus.clearFocus()
        Nav.go(Screen.Search(trimmed))
    }
    Column(Modifier.fillMaxWidth()) {
        val title = when (Nav.current) {
            Screen.Home -> "Home"
            Screen.Explore -> "Explore"
            Screen.Together -> "Listen together"
            Screen.Library -> "Your library"
            is Screen.Search -> "Search"
            else -> null
        }
        if (title != null) Row(Modifier.fillMaxWidth().padding(start = 20.dp, end = 16.dp, top = 14.dp, bottom = 2.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(title, Modifier.weight(1f).semantics { heading() }, style = MaterialTheme.typography.headlineLarge)
            if (home) {
                val historyInteraction = rememberControlInteraction()
                IconButton({ Nav.go(Screen.SongList("History", "history")) }, Modifier.size(48.dp).desktopControl(historyInteraction), interactionSource = historyInteraction) {
                    Icon(Icons.Default.History, "History")
                }
            }
            if (title != "Explore") {
                val exploreInteraction = rememberControlInteraction()
                IconButton(onOpenExplore, Modifier.size(48.dp).desktopControl(exploreInteraction), interactionSource = exploreInteraction) {
                    Icon(Icons.Default.Explore, "Trending and explore")
                }
            }
            AccountButton(settings.accountAvatar, settings.accountName, onOpenSettings)
        }
        if (title == null || Nav.current is Screen.Search || searchActive) Row(Modifier.fillMaxWidth().padding(horizontal = if (compact) 16.dp else 24.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            if (Nav.stack.size > 1) {
                val interaction = rememberControlInteraction()
                IconButton({ Nav.back() }, enabled = Nav.stack.size > 1, interactionSource = interaction,
                    modifier = Modifier.size(48.dp).desktopControl(interaction, enabled = Nav.stack.size > 1)) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") }
            }
            BoxWithConstraints(Modifier.widthIn(max = 720.dp).weight(1f)) {
                val searchWidth = maxWidth
                val shown = if (settings.offlineMode) emptyList() else if (query.isBlank()) lib.searchHistory.take(8) else suggestions
                val interaction = rememberControlInteraction()
                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it; focused = true; onSearchFocus(); selectedSuggestion = -1 },
                    label = { Text(if (settings.offlineMode) "Search downloads" else "Search music") },
                    placeholder = { Text(if (settings.offlineMode) "Downloaded songs and artists" else if (compact) "Songs, albums, artists" else "Songs, albums, artists, podcasts") },
                    leadingIcon = { Icon(Icons.Default.Search, null) },
                    trailingIcon = { if (query.isNotEmpty()) IconButton({ query = "" }, Modifier.pointerHoverIcon(PointerIcon.Hand)) { Icon(Icons.Default.Close, "Clear search") } },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                    keyboardActions = KeyboardActions(onSearch = { submit(query) }),
                    shape = if (glass) GlassButtonShape else RoundedCornerShape(28.dp),
                    interactionSource = interaction,
                    modifier = Modifier.fillMaxWidth().focusRequester(searchFocus).onPreviewKeyEvent {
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
            val recognitionInteraction = rememberControlInteraction()
            IconButton(onOpenRecognition, Modifier.size(48.dp).desktopControl(recognitionInteraction), interactionSource = recognitionInteraction) {
                Icon(Icons.Default.Mic, "Recognize music")
            }
            if (title == null) AccountButton(settings.accountAvatar, settings.accountName, onOpenSettings)
        }
    }
}

@Composable
private fun AccountButton(avatar: String?, name: String?, onClick: () -> Unit) {
    val interaction = rememberControlInteraction()
    IconButton(onClick, Modifier.size(48.dp).desktopControl(interaction).semantics { contentDescription = "Account and settings" }, interactionSource = interaction) {
        if (avatar != null) Thumb(avatar, 34.dp, CircleShape)
        else Icon(Icons.Default.AccountCircle, null, Modifier.size(30.dp))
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
        is Screen.SettingsPage -> SettingsScreen(initialCategory = s.category)
        Screen.Recognition -> RecognitionScreen()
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
