package com.utaloom.ui

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.utaloom.data.Stores
import com.utaloom.playback.*
import java.time.Instant
import java.time.ZoneId

@Composable
internal fun AlarmSettings() {
    val alarms by MusicAlarms.state.collectAsState()
    val library by Stores.library.state.collectAsState()
    val error by MusicAlarms.error.collectAsState()
    var editing by remember { mutableStateOf<MusicAlarm?>(null) }
    var message by remember { mutableStateOf<String?>(null) }
    Column(Modifier.fillMaxWidth().padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(tr(MUSIC_ALARM_LIMITATION), style = MaterialTheme.typography.bodyMedium)
        Button({ editing = MusicAlarm(playlistId = library.playlists.firstOrNull()?.id.orEmpty()) }, enabled = alarms.size < MAX_MUSIC_ALARMS) { Text(tr("Add music alarm")) }
        if (alarms.isEmpty()) Text(tr("No music alarms. Create a local playlist, then add an alarm."))
        alarms.forEach { alarm ->
            SettingsBlock {
                SettingsToggle("%02d:%02d".format(alarm.hour, alarm.minute), library.playlists.firstOrNull { it.id == alarm.playlistId }?.name ?: "Playlist unavailable", alarm.enabled) {
                    message = MusicAlarms.setEnabled(alarm.id, it)
                }
                val next = nextMusicAlarmOccurrence(alarm, Instant.now(), ZoneId.systemDefault())
                next?.let { Text(tr("Next: ${it.toLocalDate()} ${it.toLocalTime()}"), Modifier.padding(horizontal = 20.dp), style = MaterialTheme.typography.bodySmall) }
                Row(Modifier.padding(horizontal = 12.dp)) {
                    TextButton({ editing = alarm }) { Text(tr("Edit alarm")) }
                    TextButton({ message = MusicAlarms.remove(alarm.id) }) { Text(tr("Remove alarm")) }
                }
            }
        }
        (message ?: error)?.let { Text(tr(it), color = MaterialTheme.colorScheme.error) }
        if (error != null) TextButton(MusicAlarms::clearError) { Text(tr("Dismiss alarm error")) }
    }
    editing?.let { original ->
        var time by remember(original) { mutableStateOf("%02d:%02d".format(original.hour, original.minute)) }
        var playlist by remember(original) { mutableStateOf(original.playlistId) }
        var days by remember(original) { mutableStateOf(original.days) }
        var random by remember(original) { mutableStateOf(original.randomSong) }
        var open by remember { mutableStateOf(false) }
        var invalid by remember { mutableStateOf<String?>(null) }
        AlertDialog(onDismissRequest = { editing = null }, title = { Text(tr("Music alarm")) }, text = {
            VScrollBox(Modifier.heightIn(max = 420.dp)) {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    OutlinedTextField(time, { time = it.take(5) }, label = { Text(tr("Time (HH:mm)")) }, singleLine = true)
                    Box {
                        OutlinedButton({ open = true }) { Text(tr(library.playlists.firstOrNull { it.id == playlist }?.name ?: "Choose local playlist")) }
                        DropdownMenu(open, { open = false }) {
                            library.playlists.forEach { p -> DropdownMenuItem({ Text(p.name) }, { playlist = p.id; open = false }) }
                        }
                    }
                    Text(tr("Days, none selected means daily"))
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        listOf("Mon", "Tue", "Wed", "Thu", "Fri", "Sat", "Sun").forEachIndexed { index, label ->
                            val day = index + 1
                            FilterChip(day in days, { days = if (day in days) days - day else days + day }, { Text(tr(label)) })
                        }
                    }
                    SettingsToggle("Random first song", "Start at a random song in this playlist.", random) { random = it }
                    invalid?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                }
            }
        }, confirmButton = { TextButton({
            val parts = time.split(':')
            val hour = parts.getOrNull(0)?.toIntOrNull()
            val minute = parts.getOrNull(1)?.toIntOrNull()
            if (!time.matches(Regex("\\d{2}:\\d{2}")) || hour == null || minute == null) invalid = "Enter time as HH:mm."
            else {
                invalid = MusicAlarms.save(original.copy(hour = hour, minute = minute, playlistId = playlist, days = days, randomSong = random))
                if (invalid == null) editing = null
            }
        }) { Text(tr("Save alarm")) } }, dismissButton = { TextButton({ editing = null }) { Text(tr("Cancel")) } })
    }
}
