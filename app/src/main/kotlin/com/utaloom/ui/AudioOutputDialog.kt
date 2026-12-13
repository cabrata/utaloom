package com.utaloom.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Headphones
import androidx.compose.material.icons.filled.Speaker
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.utaloom.playback.AudioOutputDevice
import com.utaloom.playback.AudioOutputState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.launch

/** Callbacks must queue native work through AudioEngine.submit, not run VLC on the UI thread. */
@Composable
fun AudioOutputDialog(
    readOutputs: suspend () -> AudioOutputState,
    selectDevice: suspend (String?) -> Boolean,
    onDismiss: () -> Unit,
) {
    val read by rememberUpdatedState(readOutputs)
    val select by rememberUpdatedState(selectDevice)
    val scope = rememberCoroutineScope()
    var outputs by remember { mutableStateOf<AudioOutputState?>(null) }
    var loading by remember { mutableStateOf(true) }
    var switching by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }

    suspend fun refresh(device: AudioOutputDevice? = null) {
        loading = true
        switching = device != null
        error = null
        try {
            val accepted = device == null || select(device.id)
            val latest = read()
            outputs = latest
            error = if (accepted) latest.error else "VLC has not confirmed this output. Refresh to check, or choose System default."
        } catch (_: TimeoutCancellationException) {
            error = "Audio output request timed out. Refresh to check the current device."
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            error = "Could not read or change audio output. Refresh to try again."
        } finally {
            loading = false
            switching = false
        }
    }

    LaunchedEffect(Unit) { refresh() }
    AlertDialog(
        onDismissRequest = onDismiss,
        modifier = Modifier.widthIn(max = 440.dp).onPreviewKeyEvent {
            if (it.key == Key.Escape && it.type == KeyEventType.KeyDown) {
                onDismiss()
                true
            } else false
        },
        title = { Text(tr("Audio output")) },
        text = {
            Column(
                Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                outputs?.current?.let { current ->
                    Text(tr("Current output"), style = MaterialTheme.typography.labelMedium)
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        AudioOutputIcon(current)
                        Text(current.name, Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
                    }
                    HorizontalDivider()
                }
                if (loading) {
                    Text(
                        tr(if (switching) "Switching audio output..." else "Reading audio devices..."),
                        modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                    )
                }
                error?.let {
                    Text(tr(it), color = MaterialTheme.colorScheme.error, modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite })
                }
                if (!loading && error == null && outputs?.devices.isNullOrEmpty()) {
                    Text(tr("VLC reports no selectable devices. Start playback, then refresh."))
                }
                Column(
                    Modifier.fillMaxWidth().selectableGroup(),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    outputs?.devices.orEmpty().forEach { device ->
                        val selected = outputs?.current?.id == device.id
                        val interaction = remember(device.id) { MutableInteractionSource() }
                        val focused by interaction.collectIsFocusedAsState()
                        val shape = RoundedCornerShape(12.dp)
                        Row(
                            Modifier.fillMaxWidth().heightIn(min = 52.dp).clip(shape)
                                .background(if (selected) MaterialTheme.colorScheme.secondaryContainer else Color.Transparent)
                                .border(2.dp, if (focused) MaterialTheme.colorScheme.primary else Color.Transparent, shape)
                                .pointerHoverIcon(if (loading) PointerIcon.Default else PointerIcon.Hand)
                                .selectable(
                                    selected = selected,
                                    enabled = !loading,
                                    role = Role.RadioButton,
                                    interactionSource = interaction,
                                    indication = androidx.compose.material3.ripple(),
                                    onClick = { scope.launch { refresh(device) } },
                                ).padding(horizontal = 12.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            AudioOutputIcon(device, selected)
                            Text(
                                device.name,
                                Modifier.weight(1f),
                                color = if (selected) MaterialTheme.colorScheme.onSecondaryContainer else MaterialTheme.colorScheme.onSurface,
                            )
                            RadioButton(selected, onClick = null, enabled = !loading)
                        }
                    }
                }
                Text(
                    tr("Utaloom playback only. Connect or pair devices in your system sound settings."),
                    style = MaterialTheme.typography.bodySmall,
                )
            }
        },
        confirmButton = { TextButton(onDismiss, modifier = Modifier.pointerHoverIcon(PointerIcon.Hand)) { Text(tr("Close")) } },
        dismissButton = {
            TextButton(
                onClick = { scope.launch { refresh() } },
                enabled = !loading,
                modifier = Modifier.pointerHoverIcon(if (loading) PointerIcon.Default else PointerIcon.Hand),
            ) { Text(tr("Refresh")) }
        },
    )
}

@Composable
private fun AudioOutputIcon(device: AudioOutputDevice, selected: Boolean = false) {
    // VLC has no device-kind metadata; only use headphones when the real device label names them.
    val headphones = listOf("headphone", "headset", "earphone", "earbud").any { device.name.contains(it, ignoreCase = true) }
    Icon(
        if (headphones) Icons.Default.Headphones else Icons.Default.Speaker,
        contentDescription = null,
        tint = if (selected) MaterialTheme.colorScheme.onSecondaryContainer else MaterialTheme.colorScheme.onSurface,
    )
}
