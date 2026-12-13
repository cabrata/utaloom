package com.utaloom.ui

import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.border
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.*
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.utaloom.data.Song
import com.utaloom.lyrics.LyricsShare
import com.utaloom.shared.Lyrics
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.swing.Swing
import kotlinx.coroutines.withContext

@Composable
fun LyricsShareDialog(song: Song, lyrics: Lyrics, onDismiss: () -> Unit) {
    val available = remember(lyrics) { lyrics.lines.indices.filter { lyrics.lines[it].text.isNotBlank() } }
    var selected by remember(song.id, lyrics) { mutableStateOf(available.take(LyricsShare.maxLines).toSet()) }
    var message by remember { mutableStateOf<String?>(null) }
    var error by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val closeFocus = remember { FocusRequester() }
    LaunchedEffect(Unit) { closeFocus.requestFocus() }
    fun act(save: Boolean) {
        val selection = selected
        busy = true; message = if (save) "Choose where to save your PNG." else "Copying lyrics…"; error = false
        scope.launch {
            try {
                message = if (save) {
                    if (LyricsShare.savePng(song, lyrics, selection)) "PNG saved." else "Save cancelled."
                } else {
                    withContext(Dispatchers.Swing) { LyricsShare.copy(song, lyrics, selection) }
                    "Lyrics copied."
                }
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) { error = true; message = "${if (save) "Save" else "Copy"} failed: ${e.message ?: "Try again."}" }
            finally { busy = false }
        }
    }
    val hand = Modifier.pointerHoverIcon(if (busy || selected.isEmpty()) PointerIcon.Default else PointerIcon.Hand)
    AlertDialog(
        onDismissRequest = onDismiss,
        modifier = Modifier.widthIn(max = 520.dp).onPreviewKeyEvent {
            if (it.type == KeyEventType.KeyDown && it.key == Key.Escape) { onDismiss(); true } else false
        },
        title = { Text(tr("Share lyrics")) },
        text = {
            Column(Modifier.heightIn(max = 440.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(song.title, style = MaterialTheme.typography.titleMedium)
                Text(song.artistText, style = MaterialTheme.typography.bodyMedium)
                Text("${selected.size} / ${LyricsShare.maxLines} lines selected. Choose 1 to ${LyricsShare.maxLines}.")
                if (available.isEmpty()) Text(tr("No lyric lines to share. Close this dialog and try another provider."))
                LazyColumn(Modifier.fillMaxWidth().weight(1f, fill = false).heightIn(max = 300.dp)) {
                    items(available, key = { it }) { index ->
                        val interaction = remember { MutableInteractionSource() }
                        val focused by interaction.collectIsFocusedAsState()
                        val checked = index in selected
                        val enabled = !busy && (checked || selected.size < LyricsShare.maxLines)
                        Row(Modifier.fillMaxWidth().heightIn(min = 48.dp)
                            .pointerHoverIcon(if (enabled) PointerIcon.Hand else PointerIcon.Default)
                            .then(if (focused) Modifier.border(2.dp, MaterialTheme.colorScheme.primary, MaterialTheme.shapes.small) else Modifier)
                            .toggleable(checked, enabled = enabled, role = Role.Checkbox, interactionSource = interaction, indication = LocalIndication.current) {
                                selected = if (it) selected + index else selected - index; message = null
                            }.padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
                            Checkbox(checked, onCheckedChange = null, enabled = enabled)
                            Spacer(Modifier.width(8.dp))
                            Text(lyrics.lines[index].text, color = if (enabled) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
                if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
                message?.let { Text(it, color = if (error) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite }) }
            }
        },
        confirmButton = {
            Column(horizontalAlignment = Alignment.End) {
                Button({ act(false) }, hand, enabled = !busy && selected.isNotEmpty()) { Text(tr("Copy text")) }
                TextButton({ act(true) }, hand, enabled = !busy && selected.isNotEmpty()) { Text(tr("Save PNG")) }
            }
        },
        dismissButton = { TextButton(onDismiss, Modifier.focusRequester(closeFocus).pointerHoverIcon(PointerIcon.Hand)) { Text(tr("Cancel")) } },
    )
}
