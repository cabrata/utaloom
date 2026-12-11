package com.utaloom.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowDownward
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.ArrowUpward
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.unit.dp
import com.utaloom.canvas.extractSpDc
import com.utaloom.data.Stores
import com.utaloom.platform.WebLogin
import com.utaloom.playback.Player
import com.utaloom.shared.cookieError
import com.utaloom.innertube.YouTube
import com.utaloom.innertube.models.YouTubeLocale
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import java.net.URI
import java.util.Locale

internal fun serverUrlError(value: String): String? {
    if (value.length > 2048 || value.any { it.isWhitespace() || it.isISOControl() }) return "Use a valid WebSocket URL (maximum 2048 characters)"
    val uri = runCatching { URI(value) }.getOrNull() ?: return "Use a valid WebSocket URL"
    return if (uri.scheme !in listOf("wss", "ws") || uri.host.isNullOrBlank() || uri.userInfo != null || uri.fragment != null || uri.port !in -1..65535 || uri.port == 0)
        "Use ws:// or wss:// with a host, without credentials or a fragment" else null
}

internal fun loginCookieError(cookie: String): String? = cookieError(cookie)
    ?: if (cookie.toByteArray(Charsets.UTF_8).size > 16_384) "Cookie is too long (16 KiB maximum)"
    else if (cookie.any { it.isISOControl() }) "Cookie contains a control character"
    else if (cookie.split(';').none { part -> part.trim().let { (it.startsWith("SAPISID=") || it.startsWith("__Secure-3PAPISID=")) && it.substringAfter('=').isNotBlank() } }) "Cookie needs a nonempty SAPISID"
    else null

private suspend fun signInWithCookie(cookie: String) {
    require(loginCookieError(cookie) == null)
    check(!Stores.settings.value.offlineMode)
    val oldCookie = YouTube.cookie
    val oldVisitor = YouTube.visitorData
    val oldDataSync = YouTube.dataSyncId
    val oldAuthUser = YouTube.authUser
    val oldUseLogin = YouTube.useLoginForBrowse
    var saved = false
    try {
        YouTube.cookie = cookie
        YouTube.dataSyncId = null
        YouTube.authUser = "0"
        YouTube.useLoginForBrowse = true
        val account = withTimeout(30_000) { withContext(Dispatchers.IO) { YouTube.accountInfo().getOrThrow() } }
        currentCoroutineContext().ensureActive()
        check(account.name.isNotBlank())
        Stores.settings.update { it.copy(cookie = cookie, visitorData = YouTube.visitorData, dataSyncId = YouTube.dataSyncId,
            accountName = account.name, accountEmail = account.email, accountAvatar = account.thumbnailUrl, syncAccountLikes = false) }
        saved = true
    } finally {
        YouTube.useLoginForBrowse = oldUseLogin
        if (!saved) {
            YouTube.cookie = oldCookie
            YouTube.visitorData = oldVisitor
            YouTube.dataSyncId = oldDataSync
            YouTube.authUser = oldAuthUser
        }
    }
}

@Composable
private fun SettingsToggle(title: String, description: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().pointerHoverIcon(PointerIcon.Hand).toggleable(checked, role = Role.Switch, onValueChange = onChange).padding(horizontal = 24.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(title, style = MaterialTheme.typography.titleMedium)
            Text(description, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Switch(checked, onCheckedChange = null)
    }
}

@Composable
private fun SettingsChoice(title: String, description: String, selected: String, options: List<Pair<String, String>>, onChange: (String) -> Unit) {
    var open by remember { mutableStateOf(false) }
    @Composable
    fun Details(modifier: Modifier) {
        Column(modifier, verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(title, style = MaterialTheme.typography.titleMedium)
            Text(description, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
    @Composable
    fun Choice() {
        Box {
            val selectedLabel = options.firstOrNull { it.first == selected }?.second ?: selected
            OutlinedButton({ open = true }, Modifier.pointerHoverIcon(PointerIcon.Hand).semantics { contentDescription = "$title: $selectedLabel" }) { Text(selectedLabel); Icon(Icons.Default.ArrowDropDown, null) }
            DropdownMenu(open, { open = false }) {
                options.forEach { (value, label) -> DropdownMenuItem({ Text(label) }, { onChange(value); open = false }, Modifier.pointerHoverIcon(PointerIcon.Hand)) }
            }
        }
    }
    BoxWithConstraints(Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 8.dp)) {
        if (maxWidth < 500.dp * LocalDensity.current.fontScale) Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Details(Modifier.fillMaxWidth())
            Choice()
        } else Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(24.dp)) {
            Details(Modifier.weight(1f))
            Choice()
        }
    }
}

@Composable
fun SettingsScreen(isMobile: Boolean = System.getProperty("java.vm.name") == "Dalvik") {
    val s by Stores.settings.state.collectAsState()
    val lib by Stores.library.state.collectAsState()
    var login by remember { mutableStateOf(false) }
    var confirm by remember { mutableStateOf<String?>(null) }
    var browserAccount by remember { mutableStateOf<String?>(null) }
    var youtubeError by remember { mutableStateOf<String?>(null) }
    var spotifyError by remember { mutableStateOf<String?>(null) }
    var browserJob by remember { mutableStateOf<Job?>(null) }
    val scope = rememberCoroutineScope()
    val webStatus by WebLogin.status.collectAsState()
    LaunchedEffect(s.offlineMode) {
        if (s.offlineMode) {
            login = false
            browserJob?.cancelAndJoin()
            browserAccount = null
        }
    }
    fun webLogin(account: String, run: suspend () -> Unit) {
        if (browserAccount != null || s.offlineMode) return
        browserAccount = account
        if (account == "youtube") youtubeError = null else spotifyError = null
        browserJob = scope.launch {
            try { run() }
            catch (e: CancellationException) { throw e }
            catch (_: Throwable) {
                val message = "Browser sign-in failed. Try again or check your connection."
                if (account == "youtube") youtubeError = message else spotifyError = message
            } finally { browserAccount = null }
        }
    }
    @Composable
    fun BrowserFeedback(account: String, error: String?) {
        val busy = browserAccount == account
        if (busy || error != null) Column(Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
            Text(if (busy) webStatus ?: "Complete sign-in in the browser window. Your account will be checked before saving." else error.orEmpty(),
                Modifier.semantics { liveRegion = LiveRegionMode.Polite }, style = MaterialTheme.typography.bodySmall,
                color = if (busy) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.error)
        }
    }
    SettingsNavigation(isMobile) { category ->
        VScrollColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 32.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            item { SectionTitle(category.title, Modifier.semantics { heading() }) }
            when (category) {
                SettingsCategory.ACCOUNTS -> {
                    if (s.offlineMode) item {
                        Text("Offline mode is on. Go online in Downloads & backup to sign in or connect accounts.", Modifier.padding(horizontal = 24.dp, vertical = 8.dp),
                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    item {
                        SectionTitle("YouTube Music account")
                        @Composable
                        fun AccountDetails(modifier: Modifier) {
                            Column(modifier, verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Text(s.accountName ?: "Not signed in", style = MaterialTheme.typography.titleMedium)
                                s.accountEmail?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                                Text("Local likes and playlists are kept on this device. Account like sync is optional below.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                        @Composable
                        fun AccountActions() {
                            if (!isMobile && s.cookie == null) Button({ webLogin("youtube") {
                                val cookie = WebLogin.run("Sign in to YouTube Music", "https://accounts.google.com/ServiceLogin?service=youtube&continue=https%3A%2F%2Fmusic.youtube.com", "https://music.youtube.com/") { jar ->
                                    jar.entries.joinToString("; ") { "${it.key}=${it.value}" }.takeIf { loginCookieError(it) == null }
                                }
                                if (cookie != null) signInWithCookie(cookie)
                            } }, enabled = browserAccount == null && !s.offlineMode) { Text("Sign in with browser") }
                            OutlinedButton({ youtubeError = null; login = true }, enabled = browserAccount == null && !s.offlineMode) { Text(if (s.cookie == null) "Paste cookie" else "Update login") }
                            if (s.cookie != null) TextButton({ confirm = "signout" }, enabled = browserAccount == null) { Text("Sign out of YouTube Music") }
                        }
                        Column(Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                                if (s.accountAvatar != null) Thumb(s.accountAvatar, 56.dp)
                                AccountDetails(Modifier.weight(1f))
                            }
                            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) { AccountActions() }
                        }
                        BrowserFeedback("youtube", youtubeError)
                    }
                    item { AccountSyncSettings() }
                    item {
                        HorizontalDivider(Modifier.padding(horizontal = 24.dp))
                        SectionTitle("Spotify Canvas")
                        SettingsToggle("Spotify Canvas", "Show muted video loops in the expanded player. Songs without Canvas use their cover art.", s.spotifyCanvasEnabled) { v -> Stores.settings.update { it.copy(spotifyCanvasEnabled = v) } }
                        Column(Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                            Text(if (s.spotifySpDc == null) "Sign in to Spotify to show Canvas loops." else "Signed in to Spotify.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            if (!isMobile && s.spotifySpDc == null) Button({ webLogin("spotify") {
                                val spDc = WebLogin.run("Sign in to Spotify", "https://accounts.spotify.com/login?continue=https%3A%2F%2Fopen.spotify.com%2F", "https://open.spotify.com/") { jar -> jar["sp_dc"]?.let { extractSpDc("sp_dc=$it") } }
                                if (spDc != null) Stores.settings.update { it.copy(spotifySpDc = spDc) }
                            } }, enabled = browserAccount == null && !s.offlineMode) { Text("Sign in to Spotify") }
                            if (s.spotifySpDc != null) TextButton({ spotifyError = null; Stores.settings.update { it.copy(spotifySpDc = null) } }, enabled = browserAccount == null) { Text("Sign out of Spotify") }
                        }
                        BrowserFeedback("spotify", spotifyError)
                    }
                    if (!isMobile) item { HorizontalDivider(Modifier.padding(horizontal = 24.dp)); IntegrationSettings() }
                }
                SettingsCategory.APPEARANCE -> {
                    item { SettingsChoice("App style", "Choose Material or the Utaloom Glass interface.", s.appStyle, listOf("material" to "Material", "glass" to "Utaloom Glass")) { v -> Stores.settings.update { it.copy(appStyle = v) } } }
                    item { SettingsChoice("Theme", "Follow your system or choose a fixed appearance.", s.darkMode, listOf("system" to "System", "dark" to "Dark", "light" to "Light", "black" to "Black")) { v -> Stores.settings.update { it.copy(darkMode = v) } } }
                    item { SettingsToggle("Dynamic color", "Use the current track artwork for the app accent color.", s.dynamicColor) { v -> Stores.settings.update { it.copy(dynamicColor = v) } } }
                }
                SettingsCategory.PLAYBACK -> {
                    item { SettingsChoice("Audio quality", "Automatic and Add-on / lossless try configured add-ons, then fall back to YouTube. Lossless depends on the add-on. High and Low use YouTube only. Applies to the next track; download quality is set under Downloads.", s.audioQuality, listOf("AUTO" to "Automatic", "LOSSLESS" to "Add-on / lossless", "HIGH" to "High (YouTube)", "LOW" to "Low (YouTube)")) { v -> Stores.settings.update { it.copy(audioQuality = v) } } }
                    item { SettingsToggle("Volume normalization", "Reduce volume differences between tracks. Applies when loading the next track.", s.normalizeVolume) { v -> Stores.settings.update { it.copy(normalizeVolume = v) } } }
                    item { SettingsToggle("Smart shuffle", "Mix a recommended song after every three songs while shuffling playlists and albums.", s.smartShuffle, Player::setSmartShuffle) }
                    item { SettingsToggle("Continue radio automatically", "Load more recommendations when a radio queue runs low. Listen Together follows the room host.", s.autoRadio) { v -> Stores.settings.update { it.copy(autoRadio = v) } } }
                    item { SettingsToggle("Skip songs that fail to play", "Try the next song after a playback error. Listen Together follows the room host.", s.autoSkipOnError) { v -> Stores.settings.update { it.copy(autoSkipOnError = v) } } }
                    item { SettingsToggle("Remember playback queue", "Keep your local queue for the next launch. Listen Together room queues are not restored.", s.persistentQueue) { v -> Stores.settings.update { it.copy(persistentQueue = v) } } }
                    if (!isMobile) item { PlaybackSettings() }
                }
                SettingsCategory.SOURCES -> item { MusicSourcesSettings() }
                SettingsCategory.LYRICS -> {
                    item {
                        Column(Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 8.dp)) {
                            Text("Lyrics text size: ${s.lyricsTextSize} sp", style = MaterialTheme.typography.titleMedium)
                            Slider(s.lyricsTextSize.coerceIn(16, 48).toFloat(), { v -> Stores.settings.update { it.copy(lyricsTextSize = v.toInt()) } },
                                Modifier.semantics { contentDescription = "Lyrics text size" }, valueRange = 16f..48f, steps = 31)
                        }
                    }
                    item {
                        SectionTitle("Lyrics providers")
                        Text("Tried from top to bottom until one has lyrics for the song.", Modifier.padding(horizontal = 24.dp), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    val order = s.lyricsProviderOrder
                    order.forEachIndexed { i, p ->
                        item(key = "lyrics-$p") {
                            fun move(to: Int) = Stores.settings.update { it.copy(lyricsOrder = order.toMutableList().apply { add(to, removeAt(i)) }) }
                            @Composable
                            fun Controls() {
                                IconButton({ move(i - 1) }, enabled = i > 0) { Icon(Icons.Default.ArrowUpward, "Move $p up") }
                                IconButton({ move(i + 1) }, enabled = i < order.lastIndex) { Icon(Icons.Default.ArrowDownward, "Move $p down") }
                                Switch(p !in s.lyricsDisabled, { on -> Stores.settings.update { it.copy(lyricsDisabled = if (on) it.lyricsDisabled - p else it.lyricsDisabled + p) } },
                                    Modifier.semantics { contentDescription = "Enable $p lyrics" })
                            }
                            BoxWithConstraints(Modifier.fillMaxWidth().padding(horizontal = 24.dp)) {
                                if (maxWidth < 360.dp * LocalDensity.current.fontScale) Column {
                                    Text(p, style = MaterialTheme.typography.titleMedium)
                                    Row(Modifier.align(Alignment.End), verticalAlignment = Alignment.CenterVertically) { Controls() }
                                } else Row(verticalAlignment = Alignment.CenterVertically) {
                                    Text(p, Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
                                    Controls()
                                }
                            }
                        }
                    }
                    if (!isMobile) item { LyricsSettings() }
                }
                SettingsCategory.TOGETHER -> {
                    item { TogetherServerField(s.ltServerUrl) }
                    item { SettingsToggle("Automatically approve joins", "Allow incoming requests into rooms you host without asking.", s.ltAutoApproveJoins) { v -> Stores.settings.update { it.copy(ltAutoApproveJoins = v) } } }
                    item { SettingsToggle("Automatically approve suggestions", "Accept guests' song suggestions in rooms you host.", s.ltAutoApproveSuggestions) { v -> Stores.settings.update { it.copy(ltAutoApproveSuggestions = v) } } }
                    item { SettingsToggle("Sync room volume", "Share the host's volume with guests and follow room volume updates.", s.ltSyncVolume) { v -> Stores.settings.update { it.copy(ltSyncVolume = v) } } }
                }
                SettingsCategory.PRIVACY -> {
                    item { ContentLocaleFields(s.contentLanguage, s.contentCountry) }
                    item { SettingsToggle("Hide explicit songs", "Filter explicitly marked music from supported browse, search and library views.", s.hideExplicit) { v -> Stores.settings.update { it.copy(hideExplicit = v) } } }
                    item { SettingsToggle("Use account for browsing", "Use your signed-in account for supported browse requests.", s.useLoginForBrowse) { v -> YouTube.useLoginForBrowse = v; Stores.settings.update { it.copy(useLoginForBrowse = v) } } }
                    item { HorizontalDivider(Modifier.padding(horizontal = 24.dp)); SectionTitle("Local history") }
                    item { SettingsToggle("Pause listening history", "Do not record new songs or play counts locally.", s.pauseHistory) { v -> Stores.settings.update { it.copy(pauseHistory = v) } } }
                    item { SettingsToggle("Pause search history", "Do not save new searches locally.", s.pauseSearchHistory) { v -> Stores.settings.update { it.copy(pauseSearchHistory = v) } } }
                    item {
                        FlowRow(Modifier.padding(horizontal = 24.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            TextButton({ confirm = "history" }, enabled = lib.history.isNotEmpty() || lib.playCounts.isNotEmpty() || lib.listenedMsBySong.isNotEmpty() || lib.listeningByDay.isNotEmpty() || lib.listeningDays.isNotEmpty() || lib.songCatalog.isNotEmpty()) { Text("Clear listening history") }
                            TextButton({ confirm = "search" }, enabled = lib.searchHistory.isNotEmpty()) { Text("Clear search history") }
                        }
                    }
                }
                SettingsCategory.DOWNLOADS -> {
                    item { DownloadsSettings() }
                    item { HorizontalDivider(Modifier.padding(horizontal = 24.dp)); BackupSettings() }
                }
                SettingsCategory.DESKTOP -> {
                    item { SettingsToggle("Minimize to tray", "Keep Utaloom running when you close its window, if a system tray is available.", s.minimizeToTray) { v -> Stores.settings.update { it.copy(minimizeToTray = v) } } }
                    item {
                        FlowRow(Modifier.padding(horizontal = 24.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            OutlinedButton(com.utaloom.platform.DesktopWindows::showMini) { Text("Open mini player") }
                            OutlinedButton({
                                Stores.settings.update { it.copy(dynamicIslandEnabled = true) }
                                com.utaloom.platform.DesktopWindows.showIsland()
                            }) { Text("Show Dynamic Island") }
                        }
                    }
                    item { SettingsToggle("Mini player always on top", "Keep the small player above other windows. Closing it keeps your music playing.", s.miniPlayerAlwaysOnTop) { v -> Stores.settings.update { it.copy(miniPlayerAlwaysOnTop = v) } } }
                    item { SettingsToggle("Dynamic Island", "Show compact playback status and controls at the top of your screen.", s.dynamicIslandEnabled) { v ->
                        Stores.settings.update { it.copy(dynamicIslandEnabled = v) }
                        if (v) com.utaloom.platform.DesktopWindows.showIsland() else com.utaloom.platform.DesktopWindows.closeIsland()
                    } }
                    item { IslandSettings(
                        settings = s,
                        onUpdateSettings = { updated -> Stores.settings.update { updated } },
                        queueEnabled = s.dynamicIslandQueue,
                        onQueueChange = { enabled -> Stores.settings.update { it.copy(dynamicIslandQueue = enabled) } },
                    ) }
                    item { HorizontalDivider(Modifier.padding(horizontal = 24.dp)); SectionTitle("Desktop shortcuts"); HotkeySettings() }
                }
                SettingsCategory.ABOUT -> item { UpdateRow(s.offlineMode) }
            }
        }
    }
    if (login) CookieLoginDialog { login = false }
    confirm?.let { action ->
        val title = when (action) { "signout" -> "Sign out?"; "search" -> "Clear search history?"; else -> "Clear listening history?" }
        val message = when (action) { "signout" -> "Remove your saved cookie and account details from this device. Local playlists, likes and downloads are kept."; "search" -> "Remove all locally saved searches?"; else -> "Remove local listening history and play counts? Liked songs and playlists are kept." }
        AlertDialog(onDismissRequest = { confirm = null }, title = { Text(title) }, text = { VScrollBox { Text(message) } },
            confirmButton = { TextButton({
                when (action) {
                    "signout" -> {
                        YouTube.cookie = null; YouTube.dataSyncId = null; YouTube.authUser = "0"
                        Stores.settings.update { it.copy(cookie = null, dataSyncId = null, accountName = null, accountEmail = null, accountAvatar = null, syncAccountLikes = false) }
                    }
                    "search" -> Stores.library.update { it.copy(searchHistory = emptyList()) }
                    else -> com.utaloom.data.Library.clearListeningHistory()
                }
                confirm = null
            }) { Text("Confirm", color = MaterialTheme.colorScheme.error) } },
            dismissButton = { TextButton({ confirm = null }) { Text("Cancel") } })
    }
}

@Composable
private fun ContentLocaleFields(language: String, country: String) {
    var lang by remember(language) { mutableStateOf(language) }
    var region by remember(country) { mutableStateOf(country) }
    val valid = lang.trim().matches(Regex("[A-Za-z]{2,3}(-[A-Za-z0-9]{2,8})*")) && region.trim().uppercase(Locale.ROOT) in Locale.getISOCountries().toSet()
    Column(Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("Content locale", style = MaterialTheme.typography.titleMedium)
        Text("YouTube content language and country, not the app interface language.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        @Composable
        fun ApplyLocale() {
            OutlinedButton({
                val hl = lang.trim()
                val gl = region.trim().uppercase(Locale.ROOT)
                YouTube.locale = YouTubeLocale(gl = gl, hl = hl)
                Stores.settings.update { it.copy(contentLanguage = hl, contentCountry = gl) }
            }, enabled = valid && (lang.trim() != language || region.trim().uppercase(Locale.ROOT) != country)) { Text("Apply") }
        }
        BoxWithConstraints {
            if (maxWidth < 500.dp * LocalDensity.current.fontScale) Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(lang, { lang = it.take(35) }, Modifier.fillMaxWidth(), label = { Text("Language (en, id, pt-BR)") }, singleLine = true)
                OutlinedTextField(region, { region = it.take(2) }, Modifier.fillMaxWidth(), label = { Text("Country (US, ID)") }, singleLine = true)
                ApplyLocale()
            } else Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                OutlinedTextField(lang, { lang = it.take(35) }, Modifier.weight(1f), label = { Text("Language (en, id, pt-BR)") }, singleLine = true)
                OutlinedTextField(region, { region = it.take(2) }, Modifier.width(150.dp), label = { Text("Country (US, ID)") }, singleLine = true)
                ApplyLocale()
            }
        }
        if (!valid) Text("Use a language tag and a two-letter ISO country code.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
    }
}

@Composable
private fun TogetherServerField(url: String) {
    var value by remember(url) { mutableStateOf(url) }
    val error = serverUrlError(value.trim())
    Column(Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("Server URL", style = MaterialTheme.typography.titleMedium)
        @Composable
        fun ApplyServer() {
            OutlinedButton({ Stores.settings.update { it.copy(ltServerUrl = value.trim()) } }, enabled = error == null && value.trim() != url) { Text("Apply") }
        }
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            if (maxWidth < 500.dp * LocalDensity.current.fontScale) Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(value, { value = it }, Modifier.fillMaxWidth(), label = { Text("WebSocket URL") }, singleLine = true, isError = error != null)
                ApplyServer()
            } else Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                OutlinedTextField(value, { value = it }, Modifier.weight(1f), label = { Text("WebSocket URL") }, singleLine = true, isError = error != null)
                ApplyServer()
            }
        }
        Text(error ?: if (value.trim().startsWith("ws://")) "Unencrypted connection. Prefer wss:// outside a trusted local network." else "Used when connecting to a room. Changing it does not disconnect an active room.",
            style = MaterialTheme.typography.bodySmall, color = if (error == null) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.error)
    }
}

@Composable
private fun CookieLoginDialog(onDismiss: () -> Unit) {
    var cookie by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val validation = loginCookieError(cookie)
    val scope = rememberCoroutineScope()
    AlertDialog(onDismissRequest = { if (!busy) { cookie = ""; onDismiss() } }, title = { Text("Sign in with a cookie") }, text = {
        VScrollBox(Modifier.widthIn(max = 540.dp).fillMaxWidth()) {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("In your browser, sign in to music.youtube.com, open Developer Tools → Network, and copy the Cookie header from a request to that site. Paste only the header value, not 'Cookie:'.")
                Text("Cookies grant access to your account. Never share them. Utaloom keeps the validated cookie in its local settings file with restricted access; it is not encrypted.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                OutlinedTextField(cookie, { cookie = it; error = null }, Modifier.fillMaxWidth(), enabled = !busy,
                    label = { Text("Cookie header value") }, visualTransformation = PasswordVisualTransformation(), minLines = 2, maxLines = 4,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password), isError = cookie.isNotEmpty() && validation != null,
                    supportingText = { Text(if (busy) "Checking your account…" else validation ?: "${cookie.toByteArray(Charsets.UTF_8).size}/16384 bytes") })
                if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
                error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            }
        }
    }, confirmButton = { TextButton({
        val candidate = cookie
        cookie = ""; busy = true; error = null
        scope.launch {
            try { signInWithCookie(candidate); onDismiss() }
            catch (_: TimeoutCancellationException) { error = "Account verification timed out. The previous login was kept. Try again." }
            catch (e: CancellationException) { throw e }
            catch (_: Exception) { error = "Could not verify this account. The previous login was kept. Paste a fresh cookie and try again." }
            finally { busy = false }
        }
    }, enabled = !busy && validation == null) { Text(if (busy) "Signing in…" else "Sign in") } },
        dismissButton = { TextButton({ cookie = ""; onDismiss() }, enabled = !busy) { Text("Cancel") } })
}

/** Current version plus a manual "check for updates" against GitHub releases. */
@Composable
private fun UpdateRow(offline: Boolean) {
    val scope = rememberCoroutineScope()
    var status by remember { mutableStateOf<String?>(null) }
    var release by remember { mutableStateOf<com.utaloom.platform.Updates.Release?>(null) }
    var busy by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }
    var checkJob by remember { mutableStateOf<Job?>(null) }
    LaunchedEffect(offline) {
        if (offline) { checkJob?.cancelAndJoin(); busy = false; status = null }
    }
    @Composable
    fun Details(modifier: Modifier) {
        Column(modifier, verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text("Utaloom ${com.utaloom.platform.Updates.current}", style = MaterialTheme.typography.titleMedium)
            Text(if (offline) "Offline mode is on. Go online in Downloads & backup to check or download updates." else status ?: "Updates come from GitHub releases.",
                Modifier.semantics { liveRegion = LiveRegionMode.Polite }, style = MaterialTheme.typography.bodySmall,
                color = if (failed && !offline) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
    @Composable
    fun Actions() {
        release?.let { r -> Button({ com.utaloom.platform.Updates.open(r.html_url) }, enabled = !offline) { Text("Download ${r.tag_name}") } }
        OutlinedButton({
            busy = true
            failed = false
            status = "Checking GitHub releases…"
            checkJob = scope.launch {
                try {
                    release = withContext(Dispatchers.IO) { com.utaloom.platform.Updates.check() }
                    status = when {
                        release != null -> "${release!!.tag_name} is available."
                        com.utaloom.platform.Updates.current == "dev" -> "Development build, update check is off."
                        else -> "You're on the latest version."
                    }
                } catch (e: CancellationException) { status = null; throw e }
                catch (_: Exception) { failed = true; status = "Couldn't check for updates. Check your connection and try again." }
                finally { busy = false }
            }
        }, enabled = !busy && !offline) { Text(if (busy) "Checking…" else "Check for updates") }
    }
    BoxWithConstraints(Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 8.dp)) {
        if (maxWidth < 560.dp * LocalDensity.current.fontScale) Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Details(Modifier.fillMaxWidth())
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) { Actions() }
        } else Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            Details(Modifier.weight(1f))
            Actions()
        }
    }
}

internal fun settingsScreenSelfCheck() {
    check(serverUrlError("wss://example.org/ws") == null)
    check(serverUrlError("ws://localhost:1234/ws") == null)
    listOf("https://example.org", "wss://name:pass@example.org/ws", "wss://example.org/#frag", "wss://example.org\n", "wss://example.org:0").forEach { check(serverUrlError(it) != null) }
    check(loginCookieError("SAPISID=value; a=b") == null)
    listOf("", "a=b", "SAPISID=", "SAPISID=value\r\n", "SAPISID=" + "x".repeat(16_384), "SAPISID=" + "é".repeat(9000)).forEach { check(loginCookieError(it) != null) }
}

fun screensSelfCheck() {
    libraryScreensSelfCheck()
    settingsScreenSelfCheck()
    println("Library and Settings self-checks passed")
}
