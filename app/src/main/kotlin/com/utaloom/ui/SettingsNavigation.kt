package com.utaloom.ui

import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp

internal enum class SettingsCategory(
    val title: String,
    val group: String,
    val description: String,
    private val keywords: String,
    val desktopOnly: Boolean = false,
) {
    ACCOUNTS("Accounts & integrations", "Personalize", "YouTube Music, Spotify Canvas, scrobbling and Discord.",
        "sign in sign out login cookie account browser sync liked songs import spotify canvas last.fm lastfm listenbrainz discord credentials api key token presence"),
    APPEARANCE("Appearance", "Personalize", "App style, theme and artwork colors.",
        "material utaloom glass theme system dark light black dynamic color artwork accent"),
    PLAYBACK("Playback & audio", "Listening", "Audio quality, shuffle, equalizer and playback behavior.",
        "audio quality automatic lossless add-on high low volume normalization smart shuffle equalizer preset preamp bands crossfade gapless skip silence speed pitch autoplay auto radio skip error queue repeat resume persistent replaygain"),
    SOURCES("Music sources", "Listening", "Streaming sources and fallback services.",
        "youtube music sources streaming primary fallback tidal qobuz monochrome squid api addon add-on manifest bitchord order quality"),
    LYRICS("Lyrics", "Listening", "Text size, provider order, romanization and translation.",
        "lyrics text size font provider order enable disable lrclib lyricsplus youtube betterlyrics simpmusic kugou netease romanize romanization translation deepl google language cache"),
    TOGETHER("Listen Together", "Listening", "Room server, join requests, suggestions and volume sync.",
        "listen together room server websocket url host guest auto approve joins suggestions sync volume"),
    PRIVACY("Content & privacy", "App & data", "Content language, explicit songs and local history.",
        "content locale language country region hide explicit browse account listening history search history pause clear privacy"),
    DOWNLOADS("Downloads & backup", "App & data", "Offline audio, storage, export and restore.",
        "download offline audio storage cache limit size auto automatic favorite liked songs playlist export import backup restore merge json", desktopOnly = true),
    DESKTOP("Desktop", "App & data", "Tray, mini player, Dynamic Island and keyboard shortcuts.",
        "desktop window minimize tray mini player always on top dynamic island queue position display monitor hotkey keyboard shortcuts global media keys", desktopOnly = true),
    ABOUT("About", "System", "App version and GitHub release updates.",
        "about version update check release github download"),
    ;

    fun matches(query: String): Boolean {
        val content = "$title $group $description $keywords"
        return query.trim().split(Regex("\\s+")).all { content.contains(it, ignoreCase = true) }
    }
}

internal fun settingsCategories(isMobile: Boolean, query: String = ""): List<SettingsCategory> =
    SettingsCategory.entries.filter { (!isMobile || !it.desktopOnly) && it.matches(query) }

@Composable
internal fun SettingsNavigation(isMobile: Boolean, content: @Composable (SettingsCategory) -> Unit) {
    var selectedName by rememberSaveable { mutableStateOf(SettingsCategory.ACCOUNTS.name) }
    var query by rememberSaveable { mutableStateOf("") }
    val categories = remember(isMobile) { settingsCategories(isMobile) }
    val selected = categories.firstOrNull { it.name == selectedName } ?: categories.first()
    val matches = remember(isMobile, query) { settingsCategories(isMobile, query) }
    val searching = query.isNotBlank()
    fun select(category: SettingsCategory) { selectedName = category.name; query = "" }

    BoxWithConstraints(Modifier.fillMaxSize()) {
        // Keep the desktop rail only when it leaves a useful, readable settings pane.
        val wide = maxWidth >= 900.dp * LocalDensity.current.fontScale
        Column(Modifier.fillMaxSize().padding(top = 24.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            @Composable
            fun SearchField(modifier: Modifier) {
                OutlinedTextField(query, { query = it.take(120) }, modifier, label = { Text("Search settings") }, singleLine = true,
                    leadingIcon = { Icon(Icons.Default.Search, null) },
                    trailingIcon = {
                        if (query.isNotEmpty()) IconButton({ query = "" }, Modifier.pointerHoverIcon(PointerIcon.Hand)) { Icon(Icons.Default.Close, "Clear settings search") }
                    })
            }
            if (wide) Row(Modifier.fillMaxWidth().padding(horizontal = 24.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(24.dp)) {
                Text("Settings", Modifier.weight(1f).semantics { heading() }, style = MaterialTheme.typography.headlineSmall)
                SearchField(Modifier.width(340.dp))
            } else Column(Modifier.fillMaxWidth().padding(horizontal = 24.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("Settings", Modifier.semantics { heading() }, style = MaterialTheme.typography.headlineSmall)
                SearchField(Modifier.fillMaxWidth())
                var expanded by remember { mutableStateOf(false) }
                Box(Modifier.fillMaxWidth()) {
                    OutlinedButton({ expanded = true }, Modifier.fillMaxWidth().pointerHoverIcon(PointerIcon.Hand).semantics { contentDescription = "Settings category: ${selected.title}" }) {
                        Text(selected.title, Modifier.weight(1f))
                        Icon(Icons.Default.ArrowDropDown, null)
                    }
                    DropdownMenu(expanded, { expanded = false }) {
                        categories.forEachIndexed { index, category ->
                            if (index == 0 || categories[index - 1].group != category.group) {
                                Text(category.group, Modifier.padding(horizontal = 16.dp, vertical = 8.dp).semantics { heading() },
                                    style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            DropdownMenuItem(text = { Text(category.title) }, onClick = { select(category); expanded = false },
                                trailingIcon = { if (category == selected) Icon(Icons.Default.Check, null) },
                                modifier = Modifier.pointerHoverIcon(PointerIcon.Hand).semantics { this.selected = category == selected })
                        }
                    }
                }
            }
            Row(Modifier.fillMaxWidth().weight(1f)) {
                if (wide) VScrollColumn(Modifier.width(244.dp).fillMaxHeight(), contentPadding = PaddingValues(start = 24.dp, bottom = 24.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    categories.forEachIndexed { index, category ->
                        if (index == 0 || categories[index - 1].group != category.group) item {
                            Text(category.group, Modifier.padding(start = 16.dp, top = if (index == 0) 0.dp else 12.dp, bottom = 4.dp).semantics { heading() },
                                style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        item(key = category.name) {
                            NavigationDrawerItem(label = {
                                Text(category.title, fontWeight = if (category == selected && !searching) FontWeight.SemiBold else FontWeight.Normal)
                            }, selected = category == selected && !searching, onClick = { select(category) },
                                modifier = Modifier.pointerHoverIcon(PointerIcon.Hand), shape = MaterialTheme.shapes.medium)
                        }
                    }
                }
                Box(Modifier.weight(1f).fillMaxHeight()) {
                    if (searching) VScrollColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 24.dp)) {
                        item { SectionTitle("Search results", Modifier.semantics { heading() }) }
                        if (matches.isEmpty()) item {
                            Text("No settings match. Try another term, such as theme, equalizer or downloads.", Modifier.padding(horizontal = 24.dp, vertical = 8.dp),
                                style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        matches.forEach { category -> item(key = category.name) {
                            TextButton({ select(category) }, Modifier.fillMaxWidth().pointerHoverIcon(PointerIcon.Hand), shape = MaterialTheme.shapes.medium,
                                contentPadding = PaddingValues(horizontal = 24.dp, vertical = 16.dp)) {
                                Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                    Text(category.title, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurface)
                                    Text(category.description, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                            }
                        } }
                    } else key(selected) { content(selected) }
                }
            }
        }
    }
}
