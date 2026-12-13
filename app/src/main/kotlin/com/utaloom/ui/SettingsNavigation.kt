package com.utaloom.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.*
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp

internal enum class SettingsCategory(
    val title: String,
    val group: String,
    val description: String,
    val icon: ImageVector,
    private val keywords: String,
    val desktopOnly: Boolean = false,
) {
    ACCOUNTS("Accounts & integrations", "Account", "YouTube Music, saved accounts and connected services.", Icons.Default.AccountCircle,
        "spotify library sign in sign out login cookie account browser sync liked songs import spotify last.fm lastfm listenbrainz discord credentials api key token presence"),
    APPEARANCE("Appearance", "User interface", "App style, theme, player background and lyrics preview.", Icons.Default.Palette,
        "bahasa indonesia language interface material utaloom glass theme system dark light black dynamic color artwork accent background blur gradient spotify canvas lyrics preview"),
    SOURCES("Music sources", "Audio quality", "Streaming sources, add-ons and fallback services.", Icons.Default.GraphicEq,
        "youtube music sources streaming primary fallback tidal qobuz monochrome squid api addon add-on manifest bitchord order audio quality dolby atmos lossless hires hi-res flac"),
    PLAYBACK("Player & audio", "Player & content", "Audio quality, queue, shuffle and sound controls.", Icons.Default.PlayCircle,
        "playback autoeq headphone iem sleep schedule tidur jadwal audio quality automatic lossless hires hi-res flac dolby atmos add-on high low volume normalization loudness lufs smart shuffle equalizer preset preamp bands crossfade gapless skip silence speed pitch autoplay auto radio skip error queue repeat resume persistent replaygain"),
    CONTENT("Content", "Player & content", "Content language, country and explicit songs.", Icons.Default.Language,
        "content locale language country region hide explicit browse account"),
    LYRICS("Lyrics", "Player & content", "Providers, text size, romanization and translation.", Icons.Default.Lyrics,
        "lyrics text size font provider order enable disable lrclib lyricsplus youtube betterlyrics simpmusic kugou netease romanize romanization translation deepl google language cache"),
    TOGETHER("Listen Together", "Player & content", "Room server, join requests, suggestions and volume sync.", Icons.Default.Group,
        "listen together room server websocket url host guest auto approve joins suggestions sync volume"),
    ALARMS("Music alarms", "Player & content", "Scheduled local playlist playback while Utaloom runs.", Icons.Default.Alarm,
        "alarm schedule wake playlist time weekdays", desktopOnly = true),
    PRIVACY("Privacy", "Privacy & security", "Local listening and search history.", Icons.Default.Security,
        "listening history search history pause clear privacy"),
    DOWNLOADS("Downloads & storage", "Storage & data", "Offline audio, download quality and storage usage.", Icons.Default.Storage,
        "download offline audio storage cache limit size auto automatic favorite liked songs playlist"),
    BACKUP("Backup & restore", "Storage & data", "Export, import and merge local library data.", Icons.Default.Restore,
        "export import backup restore merge json settings library", desktopOnly = true),
    DESKTOP("Advanced", "System & about", "Tray, mini player, Dynamic Island and keyboard shortcuts.", Icons.Default.Tune,
        "advanced desktop window minimize tray mini player always on top dynamic island queue position display monitor hotkey keyboard shortcuts global media keys", desktopOnly = true),
    ABOUT("About", "System & about", "App version and GitHub release updates.", Icons.Default.Info,
        "about version update check release github download"),
    ;

    fun matches(query: String): Boolean {
        val localized = translateUi("$title\n$group\n$description", "id")
        val content = "$title $group $description $keywords $localized"
        return query.trim().split(Regex("\\s+")).all { content.contains(it, ignoreCase = true) }
    }
}

internal fun settingsCategories(isMobile: Boolean, query: String = ""): List<SettingsCategory> =
    SettingsCategory.entries.filter { (!isMobile || !it.desktopOnly) && it.matches(query) }

@Composable
internal fun SettingsNavigation(isMobile: Boolean, content: @Composable (SettingsCategory) -> Unit) = SettingsNavigation(isMobile, null, content)

@Composable
internal fun SettingsNavigation(isMobile: Boolean, initialCategory: String?, content: @Composable (SettingsCategory) -> Unit) {
    var selectedName by rememberSaveable(initialCategory) { mutableStateOf(initialCategory) }
    var query by rememberSaveable(initialCategory) { mutableStateOf("") }
    val categories = remember(isMobile) { settingsCategories(isMobile) }
    val selected = categories.firstOrNull { it.name == selectedName }
    val matches = remember(isMobile, query) { settingsCategories(isMobile, query) }
    val searching = query.isNotBlank()
    val glass = isUtaloomGlass
    val indexState = rememberScrollState()
    val resultState = rememberScrollState()
    LaunchedEffect(query) {
        if (searching) resultState.scrollTo(0)
    }
    val searchFocus = remember { FocusRequester() }
    val focusManager = LocalFocusManager.current
    fun back() {
        if (query.isNotEmpty()) query = "" else selectedName = null
        focusManager.clearFocus()
    }
    fun select(category: SettingsCategory) {
        selectedName = category.name
        query = ""
        focusManager.clearFocus()
    }

    BoxWithConstraints(Modifier.fillMaxSize().onPreviewKeyEvent { event ->
        when {
            event.type == KeyEventType.KeyDown && event.key == Key.Escape && (selected != null || query.isNotEmpty()) -> { back(); true }
            event.type == KeyEventType.KeyDown && event.isCtrlPressed && event.key == Key.F -> { searchFocus.requestFocus(); true }
            else -> false
        }
    }, contentAlignment = Alignment.TopCenter) {
        val scale = LocalDensity.current.fontScale
        // Keep switch targets and labels in a single reading column on wide Glass windows.
        val columns = if (glass) 1 else (maxWidth / (476.dp * scale)).toInt().coerceIn(1, 3)
        val inset = if (glass) glassGutter(maxWidth) - 16.dp else ((maxWidth - 900.dp) * 0.05f).coerceIn(0.dp, 76.dp)
        val showDescriptions = !glass || searching || maxWidth >= 560.dp * scale
        val pane = if (glass) Modifier.widthIn(max = 840.dp) else Modifier
        Column(pane.fillMaxSize().padding(horizontal = inset)) {
            Row(Modifier.fillMaxWidth().heightIn(min = 64.dp).padding(horizontal = 16.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(if (glass) 12.dp else 8.dp)) {
                if (selected != null || searching) {
                    val backInteraction = rememberControlInteraction()
                    val button = if (glass) Modifier.headerButton().desktopControl(backInteraction, GlassCapsuleShape)
                        else Modifier.pointerHoverIcon(PointerIcon.Hand)
                    IconButton({ back() }, button, interactionSource = backInteraction) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, tr("Back to settings"))
                    }
                }
                Text(tr(if (searching) "Settings" else selected?.title ?: "Settings"), Modifier.weight(1f).semantics { heading() },
                    style = when {
                        !glass -> MaterialTheme.typography.headlineSmall
                        selected != null || searching -> MaterialTheme.typography.headlineMedium
                        else -> MaterialTheme.typography.headlineLarge
                    })
            }
            val searchModifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp).focusRequester(searchFocus)
            if (glass) {
                GlassSearchField(query, { query = it.take(120) }, "Search settings", searchModifier,
                    onSearch = { matches.singleOrNull()?.let(::select) }, clearLabel = "Clear settings search")
            } else OutlinedTextField(query, { query = it.take(120) }, searchModifier,
                label = { Text(tr("Search settings")) }, singleLine = true,
                leadingIcon = { Icon(Icons.Default.Search, null) },
                trailingIcon = {
                    if (query.isNotEmpty()) IconButton({ query = "" }, Modifier.pointerHoverIcon(PointerIcon.Hand)) {
                        Icon(Icons.Default.Close, tr("Clear settings search"))
                    }
                }, shape = MaterialTheme.shapes.large)
            Spacer(Modifier.height(8.dp))
            if (searching || selected == null) {
                // The short category index changes on each keystroke. Keep it in one scroll
                // container so recycled lazy-list nodes cannot outlive a filtered group.
                VScrollBox(Modifier.fillMaxWidth().weight(1f), state = if (searching) resultState else indexState) {
                    Column(Modifier.fillMaxWidth().padding(bottom = 24.dp)) {
                        if (searching) {
                            Text(tr("Search results"), Modifier.padding(horizontal = 20.dp, vertical = 16.dp).semantics { heading() },
                                style = MaterialTheme.typography.titleMedium)
                        }
                        if (searching && matches.isEmpty()) {
                            Text(tr("No settings match. Try another term, such as theme, equalizer or downloads."), Modifier.padding(horizontal = 20.dp, vertical = 8.dp),
                                style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        (if (searching) matches else categories).groupBy { it.group }.toList().chunked(columns).forEach { groups ->
                            key(groups.first().first) {
                                Row(Modifier.fillMaxWidth()) {
                                    groups.forEach { (group, entries) ->
                                        Box(Modifier.weight(1f)) {
                                            SettingsGroup(group, withIcons = true) {
                                                entries.forEach { category ->
                                                    SettingsActionRow(category.title, if (showDescriptions) category.description else "",
                                                        icon = category.icon, onClick = { select(category) })
                                                }
                                            }
                                        }
                                    }
                                    repeat(columns - groups.size) { Spacer(Modifier.weight(1f)) }
                                }
                            }
                        }
                    }
                }
            } else key(selected) {
                Box(Modifier.fillMaxWidth().weight(1f)) { content(selected) }
            }
        }
    }
}
