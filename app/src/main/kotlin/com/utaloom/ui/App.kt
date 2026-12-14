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
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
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
import coil3.SingletonImageLoader
import coil3.memory.MemoryCache
import coil3.network.ktor3.KtorNetworkFetcherFactory
import com.utaloom.data.PlaylistImports
import com.utaloom.data.Stores
import com.utaloom.innertube.YouTube
import com.utaloom.innertube.models.YouTubeLocale
import com.utaloom.playback.Downloads
import com.utaloom.playback.Player
import com.utaloom.together.ListenTogether
import com.utaloom.together.Connection
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

internal fun configureImageLoader() {
    SingletonImageLoader.setSafe { ctx ->
        ImageLoader.Builder(ctx)
            .components { add(KtorNetworkFetcherFactory()) }
            .memoryCache { MemoryCache.Builder().maxSizeBytes(32L * 1024 * 1024).build() }
            .decoderCoroutineContext(Dispatchers.Default.limitedParallelism(2))
            .build()
    }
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

@Composable
fun UtaloomApp(
    vlcError: String? = null,
    fullscreen: Boolean,
    onFullscreenChange: (Boolean) -> Unit,
    onOpenMini: () -> Unit = com.utaloom.platform.DesktopWindows::showMini,
    screenContent: @Composable () -> Unit = { Content() },
) {
    val settings by Stores.settings.state.collectAsState()
    val player = playerControls()
    val lt by ListenTogether.state.collectAsState()
    val downloadErrors by Downloads.errors.collectAsState()
    val alarmError by com.utaloom.playback.MusicAlarms.error.collectAsState()
    val dark = when (settings.darkMode) { "dark", "black" -> true; "light" -> false; else -> isSystemInDarkTheme() }
    LaunchedEffect(settings.offlineMode) {
        YouTube.offlineMode = settings.offlineMode
        if (settings.offlineMode && (ListenTogether.inRoom || lt.connection in setOf(Connection.CONNECTING, Connection.CONNECTED, Connection.RECONNECTING))) ListenTogether.leaveRoom()
    }
    val artwork = rememberPlayerBackdrop(player.current?.thumbnail, settings.offlineMode)
    val seed = if (settings.dynamicColor) artwork.seed ?: DefaultSeed else DefaultSeed
    var fullPlayer by rememberSaveable { mutableStateOf(false) }
    // Fullscreen is temporary. Keep the expanded player open on exit only if it was already open.
    val showFullPlayer = fullPlayer || fullscreen
    val browsingState = rememberSaveableStateHolder()
    var panel by rememberSaveable { mutableStateOf(PlayerPage.NOW_PLAYING) }
    val snackbar = remember { SnackbarHostState() }
    val focus = LocalFocusManager.current
    val keyboard = LocalSoftwareKeyboardController.current
    val keyboardVisible = WindowInsets.ime.getBottom(LocalDensity.current) > 0
    var searchActive by rememberSaveable { mutableStateOf(false) }

    LaunchedEffect(player.current, fullscreen) {
        if (player.current == null) {
            fullPlayer = false
            panel = PlayerPage.NOW_PLAYING
            if (fullscreen) onFullscreenChange(false)
        }
    }
    LaunchedEffect(fullscreen) {
        if (fullscreen) {
            focus.clearFocus()
            keyboard?.hide()
        }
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
        CompositionLocalProvider(LocalPlayerBackdrop provides artwork) {
            Surface(color = MaterialTheme.colorScheme.background) {
                BoxWithConstraints(Modifier.fillMaxSize()) {
                    val compact = maxWidth < 840.dp * LocalDensity.current.fontScale.coerceIn(1f, 1.25f)
                    val miniBar = maxWidth < 600.dp * LocalDensity.current.fontScale.coerceIn(1f, 1.25f)
                    val rail = !compact && maxHeight >= 464.dp * LocalDensity.current.fontScale.coerceIn(1f, 1.25f)
                    val short = maxHeight < 600.dp
                    val panelWidth = (maxWidth * 0.31f).coerceIn(316.dp, 600.dp)
                    val narrowPanel = compact && panel != PlayerPage.NOW_PLAYING && !fullPlayer
                    val navigation: @Composable () -> Unit = {
                        AppNavigation(rail, searchActive, expanded = isUtaloomGlass && maxWidth >= 1180.dp, onSearch = {
                            searchActive = true
                            Nav.root(Screen.Search(""))
                        }, onDestination = { screen -> searchActive = false; Nav.root(screen) })
                    }
                    if (!fullscreen) browsingState.SaveableStateProvider("browse") {
                        // Preserve scroll and navigation state, but don't paint a second screen under the player.
                        val covered = showFullPlayer || narrowPanel
                        Column(Modifier.fillMaxSize().drawWithContent { if (!covered) drawContent() }) {
                            Row(Modifier.weight(1f)) {
                                if (rail) navigation()
                                BoxWithConstraints(Modifier.weight(1f).fillMaxHeight()) {
                                    val edge = ((maxWidth - 760.dp) * 0.024f).coerceIn(0.dp, 64.dp)
                                    Column(Modifier.fillMaxSize().padding(horizontal = edge)) {
                                        TopBar(compact, searchActive, onOpenSettings = { Nav.root(Screen.Settings) }, onOpenRecognition = { Nav.go(Screen.Recognition) },
                                            onOpenExplore = { Nav.root(Screen.Explore) }, onSearchFocus = { searchActive = true })
                                        if (settings.offlineMode) OfflineNotice(compact)
                                        importing?.takeIf { it.background }?.let { p ->
                                            Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                                ImportProgress(p, Modifier.weight(1f))
                                                TextButton(PlaylistImports::cancel) { Text(tr("Cancel")) }
                                            }
                                        }
                                        Box(Modifier.weight(1f)) { screenContent() }
                                    }
                                }
                                if (!compact) AnimatedVisibility(panel != PlayerPage.NOW_PLAYING) {
                                    val glass = isUtaloomGlass
                                    Box(Modifier.width(panelWidth).fillMaxHeight()
                                        .padding(top = if (glass) 14.dp else 8.dp, end = if (glass) 14.dp else 8.dp)
                                        .clip(if (glass) GlassGroupShape else RoundedCornerShape(20.dp))
                                        .background(if (glass) MaterialTheme.colorScheme.surfaceContainer else MaterialTheme.colorScheme.surfaceContainerLow)) {
                                        if (panel == PlayerPage.QUEUE) QueuePanel(compact = true)
                                        else CompositionLocalProvider(LocalPlayerVisible provides (LocalPlayerVisible.current && !covered)) {
                                            LyricsPanel()
                                        }
                                    }
                                }
                            }
                            if (player.current != null && (!compact || !keyboardVisible)) {
                                if (miniBar) MobilePlayerBar(onFullscreen = { onFullscreenChange(true) }, onOpenFull = {
                                    focus.clearFocus(); keyboard?.hide()
                                    fullPlayer = true
                                })
                                else PlayerBar(
                                    short = short,
                                    activePage = panel,
                                    onOpenFull = { fullPlayer = true },
                                    onOpenQueue = { panel = if (panel == PlayerPage.QUEUE) PlayerPage.NOW_PLAYING else PlayerPage.QUEUE },
                                    onOpenLyrics = { panel = if (panel == PlayerPage.LYRICS) PlayerPage.NOW_PLAYING else PlayerPage.LYRICS },
                                    onFullscreen = { onFullscreenChange(true) },
                                    onOpenMini = onOpenMini,
                                )
                            }
                            if (!rail && !keyboardVisible) navigation()
                        }
                    }
                    if ((showFullPlayer || narrowPanel) && player.current != null) {
                        FullPlayer(
                            onClose = {
                                if (narrowPanel) panel = PlayerPage.NOW_PLAYING
                                fullPlayer = false
                                onFullscreenChange(false)
                            },
                            fullscreen = fullscreen,
                            onToggleFullscreen = { onFullscreenChange(!fullscreen) },
                            compact = compact && !fullscreen,
                            initialPage = if (fullPlayer) PlayerPage.NOW_PLAYING else panel,
                        )
                    }
                    val bottom = when {
                        showFullPlayer || narrowPanel || keyboardVisible -> 16.dp
                        player.current == null -> if (rail) 16.dp else 88.dp
                        rail -> 116.dp
                        compact -> 160.dp
                        else -> 184.dp
                    }
                    SnackbarHost(snackbar, Modifier.align(Alignment.BottomCenter).padding(bottom = bottom))
                }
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
    expanded: Boolean = false,
    onClick: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val interaction = rememberControlInteraction()
    if (expanded) {
        Row(modifier.heightIn(min = 48.dp).clip(GlassButtonShape)
            .background(if (selected) colors.primaryContainer else Color.Transparent)
            .selectable(selected = selected, interactionSource = interaction,
                indication = androidx.compose.foundation.LocalIndication.current,
                role = androidx.compose.ui.semantics.Role.Tab, onClick = onClick)
            .desktopControl(interaction).semantics {
                this.selected = selected
                if (badge > 0) stateDescription = "$badge pending items"
            }.padding(horizontal = 14.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Icon(icon, null, Modifier.size(22.dp), tint = if (selected) colors.onPrimaryContainer else colors.onSurfaceVariant)
            Text(tr(label), Modifier.weight(1f), style = MaterialTheme.typography.labelLarge,
                fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                color = if (selected) colors.onPrimaryContainer else colors.onSurfaceVariant,
                maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (badge > 0) Badge { Text("$badge") }
        }
        return
    }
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
        Text(tr(label), style = MaterialTheme.typography.labelSmall, fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
            color = if (selected) colors.onSurface else colors.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
private fun AppNavigation(rail: Boolean, searchActive: Boolean, expanded: Boolean, onSearch: () -> Unit, onDestination: (Screen) -> Unit) {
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
        val selected = if (selectedSearch) {
            glassDestinations.indexOfFirst { it.screen is Screen.Search }
        } else {
            glassDestinations.indexOfFirst { it.screen == root }
        }
        GlassNavigation(rail, expanded, selected, lt.joinRequests.size + lt.suggestions.size) { screen ->
            if (screen is Screen.Search) onSearch() else onDestination(screen)
        }
        return
    }
    if (rail) {
        val buttons: @Composable () -> Unit = {
            Column(Modifier.width(if (expanded) 196.dp else 88.dp)
                .padding(horizontal = if (expanded) 10.dp else 0.dp, vertical = if (expanded) 16.dp else 10.dp),
                horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp)) {
                if (expanded) Text("Utaloom", Modifier.fillMaxWidth().padding(start = 14.dp, bottom = 18.dp),
                    style = MaterialTheme.typography.titleLarge, color = MaterialTheme.colorScheme.onSurface)
                destinations.forEach { (screen, label, icon) ->
                    val selected = if (screen is Screen.Search) selectedSearch else !selectedSearch && root == screen
                    GlassNavItem(label, icon, selected, if (screen == Screen.Together) lt.joinRequests.size + lt.suggestions.size else 0,
                        Modifier.fillMaxWidth(), expanded = expanded) {
                        if (screen is Screen.Search) onSearch() else onDestination(screen)
                    }
                }
            }
        }
        Box(Modifier.fillMaxHeight().background(MaterialTheme.colorScheme.surfaceContainerLow),
            contentAlignment = Alignment.Center) { buttons() }
    } else Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
        NavigationBar(Modifier.fillMaxWidth(), windowInsets = WindowInsets(0, 0, 0, 0)) {
            destinations.forEach { (screen, label, icon) ->
                val selected = if (screen is Screen.Search) selectedSearch else !selectedSearch && root == screen
                val interaction = rememberControlInteraction()
                NavigationBarItem(selected, onClick = {
                    if (screen is Screen.Search) onSearch() else onDestination(screen)
                }, icon = {
                    val badge = if (screen == Screen.Together) lt.joinRequests.size + lt.suggestions.size else 0
                    BadgedBox(badge = { if (badge > 0) Badge { Text("$badge") } }) { Icon(icon, label) }
                }, label = { Text(tr(label), style = MaterialTheme.typography.labelSmall, maxLines = 1, overflow = TextOverflow.Ellipsis) }, alwaysShowLabel = true,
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
            is Screen.Search -> null
            else -> null
        }
        if (title != null) Row(Modifier.fillMaxWidth().padding(start = 20.dp, end = 16.dp, top = 14.dp, bottom = 2.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(tr(title), Modifier.weight(1f).semantics { heading() }, style = MaterialTheme.typography.headlineLarge)
            if (home) {
                val historyInteraction = rememberControlInteraction()
                IconButton({ Nav.go(Screen.SongList("History", "history")) }, Modifier.headerButton().desktopControl(historyInteraction), interactionSource = historyInteraction) {
                    Icon(Icons.Default.History, tr("History"))
                }
            }
            if (title != "Explore") {
                val exploreInteraction = rememberControlInteraction()
                IconButton(onOpenExplore, Modifier.headerButton().desktopControl(exploreInteraction), interactionSource = exploreInteraction) {
                    Icon(Icons.Default.Explore, tr("Trending and explore"))
                }
            }
            AccountButton(settings.accountAvatar, settings.accountName, onOpenSettings)
        }
        if (title == null || Nav.current is Screen.Search || searchActive) Row(Modifier.fillMaxWidth().padding(horizontal = if (compact) 16.dp else 24.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            if (Nav.stack.size > 1) {
                val interaction = rememberControlInteraction()
                IconButton({ Nav.back() }, enabled = Nav.stack.size > 1, interactionSource = interaction,
                    modifier = Modifier.size(48.dp).desktopControl(interaction, enabled = Nav.stack.size > 1)) { Icon(Icons.AutoMirrored.Filled.ArrowBack, tr("Back")) }
            }
            BoxWithConstraints(Modifier.weight(1f)) {
                val searchWidth = maxWidth
                val shown = if (settings.offlineMode) emptyList() else if (query.isBlank()) lib.searchHistory.take(8) else suggestions
                val interaction = rememberControlInteraction()
                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it; focused = true; onSearchFocus(); selectedSuggestion = -1 },
                    label = { Text(tr(if (settings.offlineMode) "Search downloads" else "Search music"), maxLines = 1, overflow = TextOverflow.Ellipsis) },
                    placeholder = { Text(tr(if (settings.offlineMode) "Downloaded songs and artists" else if (compact) "Songs, albums, artists" else "Songs, albums, artists, podcasts")) },
                    leadingIcon = { Icon(Icons.Default.Search, null) },
                    trailingIcon = { if (query.isNotEmpty()) IconButton({ query = "" }, Modifier.pointerHoverIcon(PointerIcon.Hand)) { Icon(Icons.Default.Close, tr("Clear search")) } },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                    keyboardActions = KeyboardActions(onSearch = { submit(query) }),
                    shape = if (glass) GlassGroupShape else RoundedCornerShape(28.dp),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedContainerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                        unfocusedContainerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                        unfocusedBorderColor = Color.Transparent,
                    ),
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
                Icon(Icons.Default.Mic, tr("Recognize music"))
            }
            if (title == null && (!compact || Nav.stack.size <= 1)) AccountButton(settings.accountAvatar, settings.accountName, onOpenSettings)
        }
    }
}

@Composable
private fun AccountButton(avatar: String?, name: String?, onClick: () -> Unit) {
    val interaction = rememberControlInteraction()
    IconButton(onClick, Modifier.headerButton().desktopControl(interaction).semantics { contentDescription = "Account and settings" }, interactionSource = interaction) {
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
        Text(tr(if (compact) "Offline mode" else "Offline mode. Play downloaded music or use your local library."),
            Modifier.weight(1f), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        TextButton({ Nav.go(Screen.SongList("Downloads", "downloads")) }, Modifier.desktopControl(interaction), interactionSource = interaction) { Text(tr("Downloads")) }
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
        is Screen.Spotify -> key(s.id) { SpotifyScreen(s.id, s.title) }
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
