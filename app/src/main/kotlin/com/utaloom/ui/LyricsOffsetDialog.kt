package com.utaloom.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.utaloom.data.Song
import com.utaloom.data.Stores

@Composable
internal fun LyricsOffsetDialog(song: Song, offset: Long, onDismiss: () -> Unit) {
    var value by remember { mutableStateOf(offset.toString()) }
    val parsed = value.toLongOrNull()?.takeIf { it in -9999L..9999L }
    AlertDialog(onDismissRequest = onDismiss, title = { Text("Lyrics timing") }, text = {
        Column(Modifier.widthIn(max = 400.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text("Adjust only ${song.title}. Positive values show lyrics earlier; negative values delay them.")
            OutlinedTextField(value, { value = it.take(6) }, Modifier.fillMaxWidth(), label = { Text("Offset in milliseconds") }, singleLine = true,
                isError = parsed == null, supportingText = { Text("Choose -9999 to 9999 ms. 1000 ms equals one second.") })
            TextButton({ value = "0" }) { Text("Reset to zero") }
        }
    }, confirmButton = { TextButton({
        parsed?.let { ms -> Stores.library.update { it.copy(lyricsOffsets = if (ms == 0L) it.lyricsOffsets - song.id else it.lyricsOffsets + (song.id to ms)) } }
        onDismiss()
    }, enabled = parsed != null) { Text("Save timing") } }, dismissButton = { TextButton(onDismiss) { Text("Cancel") } })
}
