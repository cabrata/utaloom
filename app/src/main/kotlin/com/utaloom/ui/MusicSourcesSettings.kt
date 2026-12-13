package com.utaloom.ui

import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowDownward
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.ArrowUpward
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.dp
import com.utaloom.data.Settings
import com.utaloom.data.Stores
import com.utaloom.playback.AddonAuthRequiredException
import com.utaloom.playback.MusicAddon
import com.utaloom.playback.MusicAddons
import com.utaloom.playback.StreamQuality
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

@Composable
internal fun StreamingPreferences(settings: Settings) {
    val quality = StreamQuality.entries.find { it.name == settings.audioQuality } ?: StreamQuality.AUTO
    val description = when {
        !quality.allowsAddons -> "Uses YouTube Music only."
        settings.musicAddons.none { it.enabled } -> "Starts with YouTube Music. Enable an add-on for automatic lossless or Atmos upgrades."
        quality == StreamQuality.AUTO -> "Starts with YouTube Music, then upgrades in the background when a better matching stream is ready."
        quality == StreamQuality.HI_RES -> "Starts with YouTube High, then checks enabled add-ons for Hi-Res within their quality limits."
        else -> "Starts with YouTube High, then checks enabled add-ons for a matching lossless stream."
    }
    SettingsChoice("Audio quality", description, quality.name, StreamQuality.entries.map { it.name to it.label }) { value ->
        Stores.settings.update { it.copy(audioQuality = value) }
    }
    SettingsToggle("Prefer Dolby Atmos", if (quality.allowsAddons)
        "Try Atmos mixes before stereo, including Hi-Res. Spatial output depends on the decoder and device."
        else "Select Automatic, Lossless or Hi-Res to use add-ons.", settings.preferDolbyAtmos, enabled = quality.allowsAddons) { value ->
        Stores.settings.update { it.copy(preferDolbyAtmos = value) }
    }
}

/** BitChord-compatible add-ons and the playback policy shared with the player. */
@Composable
fun MusicSourcesSettings() {
    val s by Stores.settings.state.collectAsState()
    val addons = s.musicAddons
    fun save(transform: (List<MusicAddon>) -> List<MusicAddon>) = Stores.settings.update { it.copy(musicAddons = transform(it.musicAddons)) }
    val scope = rememberCoroutineScope()
    var link by remember { mutableStateOf("") }
    var adding by remember { mutableStateOf(false) }
    var addError by remember { mutableStateOf<String?>(null) }
    var editingUrl by remember { mutableStateOf<String?>(null) }
    var addJob by remember { mutableStateOf<Job?>(null) }
    LaunchedEffect(s.offlineMode) { if (s.offlineMode) addJob?.cancel() }

    addons.firstOrNull { it.url == editingUrl }?.let { addon ->
        AddonEditorDialog(addon, offline = s.offlineMode, onSave = { fresh ->
            save { current -> current.map { if (it.url == addon.url) fresh.copy(enabled = it.enabled) else it }.distinctBy { it.url } }
            editingUrl = null
        }, onDismiss = { editingUrl = null })
    }

    // Per add-on URL: absent while checking, "" when working, otherwise what failed.
    val statuses = remember { mutableStateMapOf<String, String>() }
    LaunchedEffect(addons.map { it.url }, s.offlineMode) {
        if (s.offlineMode) {
            statuses.clear()
            return@LaunchedEffect
        }
        statuses.keys.retainAll(addons.map { it.url }.toSet())
        addons.forEach { statuses.remove(it.url) }
        val refreshed = addons.mapNotNull { addon ->
            try {
                MusicAddons.check(addon).also { statuses[addon.url] = "" }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                statuses[addon.url] = if (e is AddonAuthRequiredException) e.message.orEmpty() else "Couldn't reach this add-on. Check its link."
                null
            }
        }.associateBy { it.url }
        // Merge onto the current list so a switch or quality changed during the check survives.
        save { current ->
            current.map { c ->
                refreshed[c.url]?.let { fresh ->
                    fresh.copy(enabled = c.enabled, params = fresh.params + c.params.filterKeys { key ->
                        key == MusicAddons.QUALITY && (fresh.qualities.isEmpty() || fresh.qualities.any { it.value == c.quality })
                    })
                } ?: c
            }
        }
    }

    Column(Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(tr("YouTube Music starts first. Add-ons are checked without stopping playback; a verified upgrade keeps your position. Source order breaks quality ties."),
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        StreamingPreferences(s)
        if (s.offlineMode) Text(tr("Offline mode: add-on checks, tests and adding links are paused. Only downloaded audio plays."), style = MaterialTheme.typography.bodyMedium)
        if (addons.isEmpty()) Text(tr("No add-ons configured. Add a server when online to request alternate formats."), style = MaterialTheme.typography.bodyMedium)
        addons.forEachIndexed { i, addon ->
            key(addon.url) {
                fun move(offset: Int) = save { list ->
                    val from = list.indexOfFirst { it.url == addon.url }
                    val to = from + offset
                    if (from < 0 || to !in list.indices) list else list.toMutableList().apply { add(to, removeAt(from)) }
                }
                val status = statuses[addon.url]
                Column(Modifier.fillMaxWidth().padding(vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(addon.name, style = MaterialTheme.typography.titleMedium)
                            Text(tr(listOfNotNull(addon.version.takeIf { it.isNotBlank() }?.let { "v$it" }, if (addon.downloadsAllowed) "Downloads allowed" else "Streaming only").joinToString(" · ")),
                                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            Text(tr(when { s.offlineMode -> "Checks paused offline"; status == null -> "Checking…"; status.isEmpty() -> "Working"; else -> "Error: $status" }), style = MaterialTheme.typography.bodySmall,
                                color = if (!status.isNullOrEmpty()) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        SettingsSwitch(addon.enabled, { on -> save { list -> list.map { if (it.url == addon.url) it.copy(enabled = on) else it } } },
                            modifier = Modifier.semantics { contentDescription = "Enable ${addon.name}" })
                    }
                    Column {
                        if (addon.qualities.isNotEmpty()) {
                            var open by remember { mutableStateOf(false) }
                            Box {
                                OutlinedButton({ open = true }) {
                                    Text(tr("Requested: ${addon.qualities.firstOrNull { it.value == addon.quality }?.label ?: addon.quality.orEmpty()}"))
                                    Icon(Icons.Default.ArrowDropDown, null)
                                }
                                DropdownMenu(open, { open = false }) {
                                    addon.qualities.forEach { q ->
                                        DropdownMenuItem({ Text(if (q.value == addon.quality) "${q.label} (selected)" else q.label) }, {
                                            save { list -> list.map { if (it.url == addon.url) it.copy(params = it.params + (MusicAddons.QUALITY to q.value)) else it } }
                                            open = false
                                        })
                                    }
                                }
                            }
                        } else {
                            addon.quality?.let { Text(tr("Requested: $it"), style = MaterialTheme.typography.bodySmall) }
                        }
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            TextButton({ editingUrl = addon.url }) { Text(tr("Edit / test")) }
                            Spacer(Modifier.weight(1f))
                            IconButton({ move(-1) }, enabled = i > 0) { Icon(Icons.Default.ArrowUpward, "Move ${addon.name} up") }
                            IconButton({ move(1) }, enabled = i < addons.lastIndex) { Icon(Icons.Default.ArrowDownward, "Move ${addon.name} down") }
                            IconButton({ save { list -> list.filter { it.url != addon.url } } }) { Icon(Icons.Default.Delete, "Remove ${addon.name}") }
                        }
                    }
                }
                HorizontalDivider()
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Column(Modifier.weight(1f)) {
                Text("YouTube Music", style = MaterialTheme.typography.titleMedium)
                Text(tr("Lossy · Full catalogue"), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Text(tr("Always on"), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            OutlinedTextField(link, { link = it; addError = null }, Modifier.weight(1f), label = { Text(tr("Add-on link")) },
                placeholder = { Text("https://…/manifest.json") }, singleLine = true, isError = addError != null)
            OutlinedButton({
                adding = true
                addJob = scope.launch {
                    try {
                        val addon = MusicAddons.add(link)
                        save { list -> list.filter { it.url != addon.url } + addon }
                        link = ""
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        addError = if (e is AddonAuthRequiredException) e.message else "Couldn't add this add-on. Check the link and try again."
                    } finally {
                        adding = false
                    }
                }
            }, enabled = !s.offlineMode && !adding && MusicAddons.normalizeUrl(link) != null) { Text(tr(if (adding) "Adding…" else "Add")) }
        }
        Text(tr(addError ?: "Paste the HTTPS link of a BitChord-compatible add-on server. Links often contain an access token; keep them private."),
            style = MaterialTheme.typography.bodySmall, color = if (addError == null) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.error)
    }
}

@Composable
private fun AddonEditorDialog(addon: MusicAddon, offline: Boolean, onSave: (MusicAddon) -> Unit, onDismiss: () -> Unit) {
    val scope = rememberCoroutineScope()
    val clipboard = LocalClipboardManager.current
    var link by remember(addon.url) { mutableStateOf(addon.url) }
    var testing by remember { mutableStateOf(false) }
    var feedback by remember { mutableStateOf<String?>(null) }
    var failed by remember { mutableStateOf(false) }
    var probeJob by remember { mutableStateOf<Job?>(null) }
    LaunchedEffect(offline) { if (offline) probeJob?.cancel() }

    fun probe(save: Boolean) {
        if (offline) return
        testing = true
        feedback = null
        val requested = link
        probeJob = scope.launch {
            try {
                val fresh = MusicAddons.check(addon.copy(url = MusicAddons.normalizeUrl(requested) ?: return@launch))
                failed = false
                feedback = listOf(fresh.name, fresh.version.takeIf { it.isNotBlank() }?.let { "v$it" }, "Working").filterNotNull().joinToString(" · ")
                if (save) onSave(fresh)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                failed = true
                feedback = if (e is AddonAuthRequiredException) e.message else "Couldn't reach this add-on. Check its link and try again."
            } finally {
                testing = false
            }
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(tr("Edit {0}", addon.name)) },
        text = {
            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                OutlinedTextField(link, { link = it; feedback = null }, Modifier.fillMaxWidth(),
                    label = { Text(tr("Add-on link")) }, singleLine = true, enabled = !testing, isError = failed && feedback != null)
                Text(tr("Links can contain access tokens. Copy only when you intend to share access."), style = MaterialTheme.typography.bodySmall)
                if (offline) Text(tr("Offline mode: testing and saving a changed link require a connection."))
                if (testing) Text(tr("Checking manifest and search…"))
                feedback?.let { Text(tr(it), color = if (failed) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface) }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton({ probe(save = false) }, enabled = !offline && !testing && MusicAddons.normalizeUrl(link) != null) { Text(tr("Test")) }
                    TextButton({
                        val base = MusicAddons.normalizeUrl(link) ?: return@TextButton
                        clipboard.setText(AnnotatedString("$base/manifest.json"))
                        failed = false
                        feedback = "Link copied"
                    }, enabled = !testing && MusicAddons.normalizeUrl(link) != null) { Text(tr("Copy link")) }
                }
            }
        },
        confirmButton = {
            TextButton({ probe(save = true) }, enabled = !offline && !testing && MusicAddons.normalizeUrl(link) != null) { Text(tr("Save")) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(tr("Cancel")) } },
    )
}
