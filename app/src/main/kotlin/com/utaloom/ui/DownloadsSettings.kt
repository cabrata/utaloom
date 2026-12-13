package com.utaloom.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.utaloom.data.Stores
import com.utaloom.playback.DownloadStorage
import com.utaloom.playback.Downloads
import com.utaloom.playback.normalizedDownloadQuality
import com.utaloom.playback.streamCache
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.CancellationException
import java.util.Locale

private fun storageSize(bytes: Long): String {
    val units = listOf("B", "KiB", "MiB", "GiB", "TiB")
    var value = bytes.coerceAtLeast(0).toDouble()
    var unit = 0
    while (value >= 1024 && unit < units.lastIndex) { value /= 1024; unit++ }
    return if (unit == 0) "${value.toLong()} B" else String.format(Locale.getDefault(), "%.1f %s", value, units[unit])
}

@Composable
private fun DownloadToggle(title: String, description: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(16.dp)) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(tr(title), style = MaterialTheme.typography.titleMedium)
            Text(tr(description), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        SettingsSwitch(checked, onChange, Modifier.semantics { contentDescription = title }.pointerHoverIcon(PointerIcon.Hand))
    }
}

/** Content for the existing Settings scroll container; caller supplies the section heading. */
@Composable
fun DownloadsSettings() {
    val settings by Stores.settings.state.collectAsState()
    val library by Stores.library.state.collectAsState()
    val active by Downloads.activeDownloads.collectAsState()
    val errors by Downloads.errors.collectAsState()
    val removing by Downloads.removingAll.collectAsState()
    var qualityMenu by remember { mutableStateOf(false) }
    var confirmRemoval by remember { mutableStateOf(false) }
    var refresh by remember { mutableStateOf(0) }
    var storage by remember { mutableStateOf<DownloadStorage?>(null) }
    var storageError by remember { mutableStateOf<String?>(null) }
    var loading by remember { mutableStateOf(true) }
    val quality = normalizedDownloadQuality(settings.downloadQuality)
    val options = listOf("AUTO" to "Automatic", "HI_RES" to "Hi-Res FLAC", "HIGH" to "High", "LOW" to "Low")
    val qualityLabel = options.first { it.first == quality }.second

    LaunchedEffect(library.downloaded, active.keys.toSet(), removing, refresh) {
        loading = true
        storageError = null
        try { storage = Downloads.storageSummary() }
        catch (e: CancellationException) { throw e }
        catch (_: Exception) {
            storage = null
            storageError = "Couldn't read download storage. Check folder permissions, then refresh."
        } finally { loading = false }
    }

    // Existing Material3 type and color tokens preserve Utaloom's theme; rows group policy before storage actions.
    Column(Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        val tracks by streamCache.tracks.collectAsState()
        val scope = rememberCoroutineScope()
        SettingsChoice("Streaming cache", "Keep complete YouTube Music tracks for replay.", settings.streamCacheMb.toString(),
            listOf("0" to "Off", "128" to "128 MiB", "512" to "512 MiB", "1024" to "1 GiB", "2048" to "2 GiB")) { v ->
            Stores.settings.update { it.copy(streamCacheMb = v.toInt()) }
            scope.launch(Dispatchers.IO) { streamCache.trim(clear = v == "0") }
        }
        Row {
            TextButton({ Nav.go(Screen.SongList("Cached songs", "cache")) }) { Text(tr("Cached songs")) }
            TextButton({ scope.launch(Dispatchers.IO) { streamCache.trim(clear = true) } }, enabled = tracks.isNotEmpty()) {
                Text(tr("Clear cache (${storageSize(tracks.sumOf { it.size })})"))
            }
        }
        DownloadToggle("Offline mode", "Play downloads and cached songs only. Turning this on cancels queued and active downloads. Turn it off to download again.", settings.offlineMode) { value ->
            Stores.settings.update { it.copy(offlineMode = value) }
            Downloads.applyDownloadPreferences()
        }
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            @Composable
            fun Description(modifier: Modifier) {
                Column(modifier, verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(tr("Download quality"), style = MaterialTheme.typography.titleMedium)
                    Text(tr("Applies to new downloads, independent of playback quality. Existing downloads stay unchanged."), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    if (quality == "HI_RES") Text(tr("Requests the best FLAC from add-ons that allow downloads. Falls back to YouTube High if unavailable. FLAC files use more storage."),
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            @Composable
            fun Choice() {
                Box {
                    OutlinedButton({ qualityMenu = true }, Modifier.semantics { contentDescription = "Download quality: $qualityLabel" }.pointerHoverIcon(PointerIcon.Hand)) { Text(tr(qualityLabel)) }
                    DropdownMenu(qualityMenu, { qualityMenu = false }) {
                        options.forEach { (value, label) ->
                            DropdownMenuItem(text = { Text(tr(label)) }, onClick = {
                                Stores.settings.update { it.copy(downloadQuality = value) }
                                qualityMenu = false
                            }, modifier = Modifier.pointerHoverIcon(PointerIcon.Hand))
                        }
                    }
                }
            }
            if (maxWidth < 500.dp * LocalDensity.current.fontScale) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) { Description(Modifier.fillMaxWidth()); Choice() }
            } else {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) { Description(Modifier.weight(1f)); Choice() }
            }
        }
        DownloadToggle("Auto-download liked songs", "Download songs when you like them on this device while online. Existing likes are not downloaded automatically.", settings.autoDownloadOnLike) { value ->
            Stores.settings.update { it.copy(autoDownloadOnLike = value) }
        }
        Text(tr("Wi-Fi-only downloads aren't available on desktop. Utaloom cannot reliably identify metered connections here."),
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)

        HorizontalDivider()
        Text(tr("Active downloads"), style = MaterialTheme.typography.titleMedium)
        if (active.isEmpty()) {
            Text(tr(if (settings.offlineMode) "Downloads are off while offline mode is on." else "No downloads running. Use a song's Download action to save it for offline playback."),
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        } else {
            Text(tr("{0} queued or running. Progress is kept for this session only.", active.size), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            OutlinedButton(Downloads::cancelAll, Modifier.pointerHoverIcon(PointerIcon.Hand)) { Text(tr("Cancel all downloads")) }
            VScrollColumn(Modifier.fillMaxWidth().heightIn(max = 320.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                items(active.values.toList(), key = { it.id }) { download ->
                    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Column(Modifier.weight(1f)) {
                                Text(download.title, maxLines = 2, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyMedium)
                                Text(tr(when {
                                    download.queued -> "Queued"
                                    download.boundedProgress != null -> "${(download.boundedProgress!! * 100).toInt()}% · ${storageSize(download.downloadedBytes)}"
                                    else -> "Downloading · ${storageSize(download.downloadedBytes)}"
                                }), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            TextButton({ Downloads.cancel(download.id) }, Modifier.semantics { contentDescription = "Cancel download: ${download.title}" }.pointerHoverIcon(PointerIcon.Hand)) { Text(tr("Cancel")) }
                        }
                        download.boundedProgress?.let { value ->
                            LinearProgressIndicator(progress = { value }, modifier = Modifier.fillMaxWidth().semantics { contentDescription = "Download progress: ${download.title}" })
                        }
                    }
                }
            }
        }
        if (errors.isNotEmpty()) {
            errors.values.distinct().take(3).forEach { Text(tr(it), color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
            if (errors.values.distinct().size > 3) Text(tr("More download errors occurred. Failed downloads can be retried from their song menu."), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
            TextButton(Downloads::clearErrors, Modifier.pointerHoverIcon(PointerIcon.Hand)) { Text(tr("Dismiss download errors")) }
        }

        HorizontalDivider()
        Text(tr("Download storage"), style = MaterialTheme.typography.titleMedium)
        if (loading) Text(tr("Reading download storage…"), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        storageError?.let { Text(tr(it), color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
        if (!loading) storage?.let { summary ->
            Text(tr("{0} downloaded songs · {1}", summary.downloadedCount, storageSize(summary.downloadedBytes)), style = MaterialTheme.typography.bodyMedium)
            Text(tr("Download folder: {0}. Disk free: {1} of {2}.", storageSize(summary.folderBytes), storageSize(summary.usableBytes), storageSize(summary.totalBytes)), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            SelectionContainer { Text(summary.directory, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
            if (summary.unavailableEntries > 0) Text(tr("{0} saved download entries are missing, empty or outside the managed folder. Unrelated files are not removed.", summary.unavailableEntries), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (summary.unreadableFiles > 0) Text(tr("{0} files couldn't be read. Folder usage is incomplete.", summary.unreadableFiles), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
        }
        Text(tr("Storage is a snapshot of top-level files. Partial and unrelated files count toward folder usage. Only registered downloads are removed."), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            OutlinedButton({ refresh++ }, Modifier.pointerHoverIcon(if (loading) PointerIcon.Default else PointerIcon.Hand), enabled = !loading) { Text(tr("Refresh storage")) }
            TextButton({ confirmRemoval = true }, Modifier.pointerHoverIcon(if (removing || library.downloaded.isEmpty()) PointerIcon.Default else PointerIcon.Hand),
                enabled = !removing && library.downloaded.isNotEmpty()) { Text(tr(if (removing) "Removing downloads…" else "Remove all downloads"), color = if (removing || library.downloaded.isEmpty()) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.error) }
        }
    }
    if (confirmRemoval) AlertDialog(onDismissRequest = { confirmRemoval = false }, title = { Text(tr("Remove all downloads?")) },
        text = { VScrollBox { Text(tr("This will cancel active downloads and delete registered downloaded music from this device. Likes, playlists and history will be kept. Files that cannot be safely deleted will keep their library entries. You will need an internet connection to download removed music again.")) } },
        confirmButton = { TextButton({ confirmRemoval = false; Downloads.deleteAll() }, Modifier.pointerHoverIcon(PointerIcon.Hand)) { Text(tr("Remove downloads"), color = MaterialTheme.colorScheme.error) } },
        dismissButton = { TextButton({ confirmRemoval = false }, Modifier.pointerHoverIcon(PointerIcon.Hand)) { Text(tr("Keep downloads")) } })
}
