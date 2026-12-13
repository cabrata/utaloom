// SPDX-License-Identifier: GPL-3.0-only
package com.utaloom.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.selection.toggleable
import coil3.compose.AsyncImage
import com.utaloom.data.Stores
import com.utaloom.recognition.MicrophoneStatus
import com.utaloom.recognition.RecognitionController
import com.utaloom.recognition.RecognitionPhase
import com.utaloom.recognition.RecognitionResult
import com.utaloom.recognition.RecognitionState
import com.utaloom.recognition.VibraSignature

@Composable
fun RecognitionScreen() {
    val scope = rememberCoroutineScope()
    val controller = remember { RecognitionController(scope, Stores.settings.state).apply { useHistory(Stores.recognition) } }
    val state by controller.state.collectAsState()
    val settings by Stores.settings.state.collectAsState()
    var consent by remember { mutableStateOf(false) }
    var linkError by remember { mutableStateOf<String?>(null) }
    val uriHandler = LocalUriHandler.current
    DisposableEffect(controller) { onDispose { controller.close() } }
    RecognitionContent(
        state = state,
        offline = settings.offlineMode,
        consent = consent,
        onConsent = { consent = it },
        onStart = { controller.start(consent) },
        onCancel = { controller.cancel() },
        onClearHistory = controller::clearHistory,
        onSearch = { Nav.go(Screen.Search(it.searchQuery)) },
        onOpenLink = { url ->
            linkError = runCatching { uriHandler.openUri(url) }.exceptionOrNull()?.let { "Could not open Shazam link. Check your default browser." }
        },
        linkError = linkError,
    )
}

/** Material theme and typography match the music library; one accent marks the consented record action.
 * Dials 1/2/1: calm controls, larger separation before results/history, no decorative motion or assets.
 */
@Composable
internal fun RecognitionContent(
    state: RecognitionState,
    offline: Boolean,
    consent: Boolean,
    onConsent: (Boolean) -> Unit,
    onStart: () -> Unit,
    onCancel: () -> Unit,
    onClearHistory: () -> Unit,
    onSearch: (RecognitionResult) -> Unit,
    onOpenLink: (String) -> Unit,
    linkError: String? = null,
) {
    VScrollColumn(
        Modifier.fillMaxSize().onPreviewKeyEvent {
            if (state.busy && it.key == Key.Escape && it.type == KeyEventType.KeyDown) {
                onCancel(); true
            } else false
        },
        contentPadding = PaddingValues(24.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        item {
            Column(Modifier.widthIn(max = 680.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(tr("Identify a song"), style = MaterialTheme.typography.headlineMedium)
                Text(tr("Play music near your microphone, then record a short sample."), color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text(tr("Uses Shazam's recognition service. Availability and matches are not guaranteed."), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        item {
            Column(Modifier.widthIn(max = 680.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Row(
                    Modifier.fillMaxWidth().heightIn(min = 48.dp)
                        .toggleable(consent, enabled = !state.busy && !offline, role = Role.Checkbox, onValueChange = onConsent)
                        .pointerHoverIcon(if (!state.busy && !offline) PointerIcon.Hand else PointerIcon.Default),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Checkbox(consent, onCheckedChange = null, enabled = !state.busy && !offline)
                    Text(tr("Record up to {0} seconds and send audio fingerprint to Shazam to identify song", VibraSignature.MAX_SECONDS), Modifier.weight(1f).padding(start = 8.dp))
                }
                Text(tr("Only the fingerprint is sent, not raw audio. Audio stays in memory for this attempt and is not saved. The last 20 matches are saved on this device until you clear them."), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text(tr(microphoneLabel(state.microphone)), style = MaterialTheme.typography.bodySmall)
                if (offline) Text(tr("Offline mode is on. Recording and recognition are disabled."), color = MaterialTheme.colorScheme.onSurfaceVariant)
                if (state.busy) {
                    val progress = if (state.phase == RecognitionPhase.RECORDING) state.recordedSeconds.toFloat() / VibraSignature.MAX_SECONDS else 1f
                    LinearProgressIndicator(progress = { progress }, modifier = Modifier.fillMaxWidth())
                    Text(tr(when (state.phase) {
                        RecognitionPhase.RECORDING -> if (state.microphone == MicrophoneStatus.OPEN) tr("Recording {0} / {1} seconds", state.recordedSeconds, VibraSignature.MAX_SECONDS) else "Opening microphone..."
                        RecognitionPhase.PROCESSING -> "Microphone closed. Creating audio fingerprint..."
                        else -> "Microphone closed. Identifying with Shazam..."
                    }))
                    OutlinedButton(onCancel, modifier = actionModifier()) { Text(tr("Cancel recognition")) }
                } else {
                    Button(onStart, enabled = consent && !offline, modifier = actionModifier(consent && !offline)) {
                        Text(tr(if (state.phase == RecognitionPhase.READY) "Record and identify" else "Record again"))
                    }
                }
                state.message?.let {
                    Text(tr(it), color = if (state.phase == RecognitionPhase.ERROR) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant)
                }
                linkError?.let { Text(tr(it), color = MaterialTheme.colorScheme.error) }
            }
        }
        state.result?.let { result ->
            item {
                Column(Modifier.widthIn(max = 680.dp).padding(top = 12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text(tr("Recognized song"), style = MaterialTheme.typography.titleLarge)
                    RecognitionSong(result, !offline, onSearch, onOpenLink)
                }
            }
        }
        if (state.history.isNotEmpty()) {
            item {
                FlowRow(Modifier.widthIn(max = 680.dp).fillMaxWidth().padding(top = 16.dp), horizontalArrangement = Arrangement.spacedBy(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(tr("Recognition history"), style = MaterialTheme.typography.titleLarge)
                    TextButton(onClearHistory, modifier = actionModifier()) { Text(tr("Clear recognition history")) }
                }
            }
            items(state.history.filterNot { it == state.result }) { result -> RecognitionSong(result, !offline, onSearch, onOpenLink) }
        }
    }
}

@Composable
private fun RecognitionSong(result: RecognitionResult, online: Boolean, onSearch: (RecognitionResult) -> Unit, onOpenLink: (String) -> Unit) {
    Column(Modifier.widthIn(max = 680.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.CenterVertically) {
            if (online && result.coverArtUrl != null) AsyncImage(
                result.coverArtUrl, "Cover art for ${result.title}", Modifier.size(80.dp).clip(RoundedCornerShape(8.dp)), contentScale = ContentScale.Crop,
            ) else Box(Modifier.size(80.dp).clip(RoundedCornerShape(8.dp)).background(MaterialTheme.colorScheme.surfaceVariant), contentAlignment = Alignment.Center) {
                Text(tr("No art"), style = MaterialTheme.typography.labelSmall)
            }
            SelectionContainer(Modifier.weight(1f)) {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(result.title, style = MaterialTheme.typography.titleMedium)
                    Text(result.artist, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton({ onSearch(result) }, enabled = online, modifier = actionModifier(online)) { Text(tr("Search YouTube Music")) }
            result.shazamUrl?.let { url -> TextButton({ onOpenLink(url) }, enabled = online, modifier = actionModifier(online)) { Text(tr("Open in Shazam")) } }
        }
    }
}

private fun actionModifier(enabled: Boolean = true) = Modifier.heightIn(min = 48.dp).pointerHoverIcon(if (enabled) PointerIcon.Hand else PointerIcon.Default)

internal fun microphoneLabel(status: MicrophoneStatus) = when (status) {
    MicrophoneStatus.NOT_CHECKED -> "Microphone: not checked. Access is used only after you click Record and identify."
    MicrophoneStatus.OPEN -> "Microphone: recording"
    MicrophoneStatus.CLOSED -> "Microphone: closed"
    MicrophoneStatus.UNAVAILABLE -> "Microphone: unavailable. Check your system input device."
    MicrophoneStatus.DENIED -> "Microphone: access denied. Check system privacy settings."
}
