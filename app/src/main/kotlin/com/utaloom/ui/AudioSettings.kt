package com.utaloom.ui

import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.utaloom.data.Stores
import com.utaloom.playback.AudioEffects
import com.utaloom.playback.AutoEq
import com.utaloom.playback.Headphone
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import com.utaloom.playback.Player
import com.utaloom.together.Connection
import com.utaloom.together.ListenTogether
import com.utaloom.together.Role
import java.util.Locale
import kotlin.math.roundToInt

@Composable
fun AudioSettings() {
    val settings by Stores.settings.state.collectAsState()
    val together by ListenTogether.state.collectAsState()
    val inRoom = (together.connection == Connection.CONNECTED && together.role != Role.NONE) ||
        Player.remoteControlled || Player.hooks != null
    val speed = AudioEffects.sanitizeSpeed(settings.playbackSpeed)
    val pitch = AudioEffects.sanitizePitch(settings.playbackPitch)
    val preamp = AudioEffects.sanitizePreamp(settings.equalizerPreamp)
    val bands = AudioEffects.sanitizeBands(settings.equalizerBands)
    val presets = remember { AudioEffects.presets() }

    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        SettingsGroup("Playback speed and pitch") {
            SettingsBlock {
                Column(Modifier.padding(horizontal = 20.dp, vertical = 16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    if (inRoom) Text(tr("Speed and pitch adjustments are disabled while connected to a Listen Together room."),
                        style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(tr("Speed: ${String.format(Locale.US, "%.2fx", speed)}"), style = MaterialTheme.typography.titleMedium)
                            Slider(speed, { if (!inRoom) Player.setSpeed(AudioEffects.sanitizeSpeed(it)) },
                                Modifier.semantics { contentDescription = "Playback speed" }, valueRange = 0.5f..2f, enabled = !inRoom)
                        }
                        if (!inRoom && speed != 1f) IconButton({ Player.setSpeed(1f) }, Modifier.pointerHoverIcon(PointerIcon.Hand)) {
                            Icon(Icons.Default.Refresh, tr("Reset speed"))
                        }
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            val label = when { pitch > 0 -> "+$pitch semitones"; pitch < 0 -> "$pitch semitones"; else -> "Natural (0)" }
                            Text(tr("Pitch: $label"), style = MaterialTheme.typography.titleMedium)
                            Slider(pitch.toFloat(), { if (!inRoom) Player.setPitch(AudioEffects.sanitizePitch(it.roundToInt())) },
                                Modifier.semantics { contentDescription = "Playback pitch" }, valueRange = -12f..12f, steps = 23, enabled = !inRoom)
                        }
                        if (!inRoom && pitch != 0) IconButton({ Player.setPitch(0) }, Modifier.pointerHoverIcon(PointerIcon.Hand)) {
                            Icon(Icons.Default.Refresh, tr("Reset pitch"))
                        }
                    }
                }
            }
        }
        SettingsGroup("Automatic sleep timer") {
            SettingsToggle("Schedule sleep timer", "Start once when music plays in this time window, including after midnight.", settings.autoSleepEnabled) { enabled ->
                Stores.settings.update { it.copy(autoSleepEnabled = enabled) }
            }
            if (settings.autoSleepEnabled) {
                val times = remember { (0 until 1440 step 15).map { it.toString() to String.format(Locale.ROOT, "%02d:%02d", it / 60, it % 60) } }
                SettingsChoice("From", "Local time", settings.autoSleepStart.toString(), times.filter { it.first != settings.autoSleepEnd.toString() }) { v ->
                    Stores.settings.update { it.copy(autoSleepStart = v.toInt()) }
                }
                SettingsChoice("Until", "Local time", settings.autoSleepEnd.toString(), times.filter { it.first != settings.autoSleepStart.toString() }) { v ->
                    Stores.settings.update { it.copy(autoSleepEnd = v.toInt()) }
                }
                SettingsChoice("Sleep after", "Minutes", settings.autoSleepMinutes.toString(),
                    listOf(5, 10, 15, 20, 30, 45, 60, 90, 120).map { "$it" to "$it min" }) { v ->
                    Stores.settings.update { it.copy(autoSleepMinutes = v.toInt()) }
                }
            }
        }
        SettingsGroup("Track transitions") {
            if (inRoom) SettingsBlock {
                Text(tr("Crossfade, gapless playback, and silence skipping are bypassed in Listen Together rooms to preserve synchronization."),
                    Modifier.padding(20.dp), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            SettingsBlock {
                Column(Modifier.padding(horizontal = 20.dp, vertical = 16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(tr("Crossfade: ${if (settings.crossfadeSeconds > 0) "${settings.crossfadeSeconds}s" else "Off"}"), style = MaterialTheme.typography.titleMedium)
                    Text(tr("Fade out the current track while fading in the next."), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Slider(settings.crossfadeSeconds.coerceIn(0, 12).toFloat(),
                        { value -> if (!inRoom) Stores.settings.update { it.copy(crossfadeSeconds = value.roundToInt().coerceIn(0, 12)) } },
                        Modifier.semantics { contentDescription = "Crossfade duration" }, valueRange = 0f..12f, steps = 11, enabled = !inRoom)
                }
            }
            SettingsToggle("Gapless playback", "Preload the next track to reduce gaps between songs.", settings.gaplessPlayback, enabled = !inRoom) { value ->
                Stores.settings.update { it.copy(gaplessPlayback = value) }
            }
            SettingsToggle("Skip silence", "Learn quiet intervals in downloaded audio and skip them on replay. Streaming is not scanned.", settings.skipSilence, enabled = !inRoom) { value ->
                Stores.settings.update { it.copy(skipSilence = value) }
            }
        }
        SettingsGroup("Equalizer") {
            AutoEqPicker(settings.offlineMode)
            SettingsToggle("Equalizer", "Shape frequency balance with preamp and 10-band controls.", settings.equalizerEnabled) { enabled ->
                Stores.settings.update { it.copy(equalizerEnabled = enabled) }
                Player.updateAudioEffects()
            }
            if (settings.equalizerEnabled) {
                SettingsChoice("Preset", "Select a native audio preset or adjust the bands below.", settings.equalizerPreset,
                    presets.map { it.name to it.name } + listOf("Custom" to "Custom")) { name ->
                    val preset = presets.firstOrNull { it.name == name }
                    Stores.settings.update { it.copy(equalizerPreset = name, equalizerPreamp = preset?.preamp ?: it.equalizerPreamp,
                        equalizerBands = preset?.bands ?: it.equalizerBands) }
                    Player.updateAudioEffects()
                }
                SettingsBlock {
                    Column(Modifier.padding(horizontal = 20.dp, vertical = 16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(tr("Preamp: ${String.format(Locale.US, "%+.1f dB", preamp)}"), style = MaterialTheme.typography.titleMedium)
                        Slider(preamp, { value ->
                            Stores.settings.update { it.copy(equalizerPreamp = AudioEffects.sanitizePreamp(value), equalizerPreset = "Custom") }
                            Player.updateAudioEffects()
                        }, Modifier.semantics { contentDescription = "Equalizer preamp" }, valueRange = -20f..20f)
                    }
                }
                SettingsBlock {
                    Column(Modifier.padding(horizontal = 20.dp, vertical = 16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        repeat(10) { index ->
                            val frequency = formatBandFreq(AudioEffects.bandFreqs.getOrNull(index) ?: 0f)
                            val gain = bands.getOrNull(index) ?: 0f
                            Column {
                                Text(tr("$frequency: ${String.format(Locale.US, "%+.1f dB", gain)}"), style = MaterialTheme.typography.bodyLarge)
                                Slider(gain, { value ->
                                    val updated = bands.toMutableList().apply {
                                        while (size < 10) add(0f)
                                        this[index] = AudioEffects.sanitizePreamp(value)
                                    }
                                    Stores.settings.update { it.copy(equalizerBands = updated, equalizerPreset = "Custom") }
                                    Player.updateAudioEffects()
                                }, Modifier.semantics { contentDescription = "Equalizer $frequency" }, valueRange = -20f..20f)
                            }
                        }
                        TextButton({
                            val flat = presets.firstOrNull { it.name == "Flat" }
                            Stores.settings.update { it.copy(equalizerPreset = "Flat", equalizerPreamp = flat?.preamp ?: 0f, equalizerBands = flat?.bands ?: List(10) { 0f }) }
                            Player.updateAudioEffects()
                        }, Modifier.align(Alignment.End).pointerHoverIcon(PointerIcon.Hand)) {
                            Icon(Icons.Default.Refresh, null, Modifier.size(18.dp))
                            Spacer(Modifier.width(8.dp))
                            Text(tr("Reset Equalizer"))
                        }
                    }
                }
            }
        }
        SettingsGroup("Queue") {
            SettingsToggle("Remember playback queue", "Keep your local queue for the next launch. Listen Together room queues are not restored.", settings.persistentQueue) { value ->
                Stores.settings.update { it.copy(persistentQueue = value) }
            }
            SettingsToggle("Keep shuffle across queues", "Keep shuffle on when starting a different playlist or album.", settings.persistentShuffleAcrossQueues) { value ->
                Stores.settings.update { it.copy(persistentShuffleAcrossQueues = value) }
            }
            SettingsToggle("Remember shuffle and repeat", "Restore shuffle and repeat with your saved local queue after restarting. Requires Remember playback queue.", settings.rememberShuffleAndRepeat) { value ->
                Stores.settings.update { it.copy(rememberShuffleAndRepeat = value) }
            }
            SettingsToggle("Smart shuffle", "Mix a recommended song after every three songs while shuffling playlists and albums.", settings.smartShuffle, onChange = Player::setSmartShuffle)
            SettingsToggle("Continue radio automatically", "Load more recommendations when a radio queue runs low. Listen Together follows the room host.", settings.autoRadio) { value ->
                Stores.settings.update { it.copy(autoRadio = value) }
            }
            SettingsToggle("Skip songs that fail to play", "Try the next song after a playback error. Listen Together follows the room host.", settings.autoSkipOnError) { value ->
                Stores.settings.update { it.copy(autoSkipOnError = value) }
            }
        }
    }
}

private fun formatBandFreq(hz: Float): String = when {
    hz >= 1000f -> "${(hz / 1000f).roundToInt()} kHz"
    hz > 0f -> "${hz.roundToInt()} Hz"
    else -> "Hz"
}

@Composable
private fun AutoEqPicker(offline: Boolean) {
    var open by remember { mutableStateOf(false) }
    SettingsBlock {
        TextButton({ open = true }, Modifier.padding(horizontal = 12.dp)) { Text(tr("Find headphones with AutoEq")) }
    }
    if (!open) return
    var query by remember { mutableStateOf("") }
    var devices by remember { mutableStateOf<List<Headphone>?>(null) }
    var failure by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    LaunchedEffect(offline) {
        try { devices = AutoEq.index() }
        catch (e: CancellationException) { throw e }
        catch (_: Exception) { failure = true }
    }
    val results = remember(query, devices) {
        val words = query.trim().split(" ")
        devices.orEmpty().asSequence().filter { device -> words.all { device.model.contains(it, true) } }.take(50).toList()
    }
    AlertDialog(onDismissRequest = { open = false }, title = { Text("AutoEq") }, text = {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(tr("Select a model and measurement to apply a 10-band profile from AutoEq."))
            OutlinedTextField(query, { query = it }, Modifier.fillMaxWidth(), singleLine = true,
                label = { Text(tr("Headphone or IEM model")) })
            if (offline) Text(tr("Go online to load profiles."))
            if (failure) Text(tr("Could not load AutoEq. Check your connection or try another measurement."), color = MaterialTheme.colorScheme.error)
            if (devices == null && !failure || busy) LinearProgressIndicator(Modifier.fillMaxWidth())
            if (devices != null && results.isEmpty()) Text(tr("No matching models."))
            VScrollColumn(Modifier.fillMaxWidth().heightIn(max = 300.dp)) {
                items(results.size) { i ->
                    val item = results[i]
                    TextButton({
                        busy = true
                        failure = false
                        scope.launch {
                            try {
                                val preset = AutoEq.profile(item)
                                Stores.settings.update { it.copy(equalizerEnabled = true, equalizerPreset = preset.name,
                                    equalizerPreamp = preset.preamp, equalizerBands = preset.bands) }
                                open = false
                            } catch (e: CancellationException) { throw e }
                            catch (_: Exception) { failure = true }
                            finally { busy = false }
                        }
                    }, enabled = !offline && !busy, modifier = Modifier.fillMaxWidth()) {
                        Column(Modifier.fillMaxWidth()) {
                            Text(item.model)
                            Text(item.measurement, style = MaterialTheme.typography.bodySmall)
                        }
                    }
                }
            }
        }
    }, confirmButton = { TextButton({ open = false }) { Text(tr("Close")) } })
}
