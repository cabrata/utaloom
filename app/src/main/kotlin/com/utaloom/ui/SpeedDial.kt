package com.utaloom.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PushPin
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import com.utaloom.data.HomePin
import com.utaloom.data.LibraryState
import com.utaloom.data.togglePin
import com.utaloom.data.Stores
import com.utaloom.playback.Player

private fun toggle(pin: HomePin) = Stores.library.update { it.togglePin(pin) }

@Composable
internal fun PinAction(pin: HomePin, menu: Boolean = false, dismiss: () -> Unit = {}) {
    val lib by Stores.library.state.collectAsState()
    val label = if (lib.speedDial.any { it.key == pin.key }) "Unpin from Speed Dial" else "Pin to Speed Dial"
    val click = { toggle(pin); dismiss() }
    if (menu) MenuItem(label, Icons.Default.PushPin, click)
    else TextButton(click) { Icon(Icons.Default.PushPin, null, Modifier.size(17.dp)); Spacer(Modifier.width(6.dp)); Text(tr(label)) }
}

@Composable
internal fun SpeedDial(lib: LibraryState, hideExplicit: Boolean) {
    val pins = lib.speedDial.filterNot { hideExplicit && it.song?.explicit == true }
    if (pins.isEmpty()) return
    Column {
        SectionTitle("Speed Dial")
        HScrollRow(PaddingValues(horizontal = 20.dp), Arrangement.spacedBy(10.dp)) {
            items(pins, key = { it.key }) { pin ->
                val playlist = if (pin.kind == "local") lib.playlists.find { it.id == pin.ref.id } else null
                val cover = playlist?.songs?.firstOrNull { !hideExplicit || !it.explicit }?.thumbnail ?: pin.ref.thumbnail
                Surface(shape = MaterialTheme.shapes.medium, color = MaterialTheme.colorScheme.surfaceContainerHigh) {
                    Row(Modifier.width(228.dp).clickable {
                        when (pin.kind) {
                            "song" -> pin.song?.let { Player.playRadio(it) }
                            "album" -> Nav.go(Screen.Album(pin.ref.id))
                            "artist" -> Nav.go(Screen.Artist(pin.ref.id))
                            "local" -> Nav.go(Screen.LocalPlaylist(pin.ref.id))
                            "playlist" -> Nav.go(Screen.Playlist(pin.ref.id))
                        }
                    }, verticalAlignment = Alignment.CenterVertically) {
                        AsyncImage(cover, null, Modifier.size(58.dp), contentScale = ContentScale.Crop)
                        Text(playlist?.name ?: pin.ref.title, Modifier.weight(1f).padding(start = 10.dp),
                            maxLines = 2, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleSmall)
                        IconButton({ toggle(pin) }) {
                            Icon(Icons.Default.PushPin, tr("Unpin from Speed Dial"), Modifier.size(17.dp), tint = MaterialTheme.colorScheme.primary)
                        }
                    }
                }
            }
        }
    }
}
