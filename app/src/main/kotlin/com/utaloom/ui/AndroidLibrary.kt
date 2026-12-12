package com.utaloom.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.utaloom.data.LibraryState
import com.utaloom.data.LocalPlaylist
import com.utaloom.data.SavedRef
import com.utaloom.data.Song
import java.util.Locale

internal fun libraryCollectionSongs(lib: LibraryState): List<Song> {
    val kept = lib.liked + lib.playlists.flatMap { it.songs }
    val known = (lib.history + lib.songCatalog.values + lib.downloadedSongs.values + kept).associateBy { it.id }
    return (kept + lib.downloaded.keys.map { known[it] ?: Song(it, it, emptyList()) }).distinctBy { it.id }
}

internal fun libraryLocalPlaylists(playlists: List<LocalPlaylist>, query: String, sort: String): List<LocalPlaylist> {
    val shown = playlists.asReversed().filter { it.name.contains(query.trim(), ignoreCase = true) }
    return if (sort == "Title") shown.sortedBy { it.name.lowercase(Locale.ROOT) } else shown
}

internal fun librarySavedRefs(refs: List<SavedRef>, query: String, sort: String): List<SavedRef> {
    val shown = refs.filter { "${it.title} ${it.subtitle.orEmpty()}".contains(query.trim(), ignoreCase = true) }
    return if (sort == "Title") shown.sortedBy { it.title.lowercase(Locale.ROOT) } else shown
}

internal fun savedLibraryDestination(kind: String, ref: SavedRef): Screen = when (kind) {
    "album" -> Screen.Album(ref.id)
    "artist" -> Screen.Artist(ref.id)
    else -> Screen.Playlist(ref.playlistId ?: ref.id)
}

// Android GlassLibraryHome: folder rows, 16.dp shelf insets, 12.dp gaps, 128.dp artwork, no metric cards.
@Composable
internal fun AndroidLibraryLinks(onCollection: (String) -> Unit) {
    Column(Modifier.fillMaxWidth()) {
        AndroidLibraryLink("Songs", Icons.Default.MusicNote) { Nav.go(Screen.SongList("Songs", "library")) }
        AndroidLibraryDivider()
        AndroidLibraryLink("Albums", Icons.Default.Album) { onCollection("Saved albums") }
        AndroidLibraryDivider()
        AndroidLibraryLink("Artists", Icons.Default.Mic) { onCollection("Saved artists") }
        AndroidLibraryDivider()
        AndroidLibraryLink("Playlists", Icons.Default.QueueMusic) { onCollection("Playlists") }
        AndroidLibraryDivider()
        AndroidLibraryLink("Downloads", Icons.Default.Download) { Nav.go(Screen.SongList("Downloads", "downloads")) }
        AndroidLibraryDivider()
        AndroidLibraryLink("History", Icons.Default.History) { Nav.go(Screen.SongList("Listening history", "history")) }
    }
}

@Composable
private fun AndroidLibraryDivider() {
    HorizontalDivider(Modifier.padding(start = 60.dp), thickness = 0.5.dp, color = MaterialTheme.colorScheme.outlineVariant)
}

@Composable
private fun AndroidLibraryLink(title: String, icon: ImageVector, onClick: () -> Unit) {
    val interaction = rememberControlInteraction()
    Surface(onClick, Modifier.fillMaxWidth().heightIn(min = 56.dp).desktopControl(interaction, RectangleShape),
        shape = RectangleShape, color = Color.Transparent, interactionSource = interaction) {
        Row(Modifier.padding(horizontal = 16.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(icon, null, Modifier.size(28.dp))
            Spacer(Modifier.width(16.dp))
            Text(title, Modifier.weight(1f), style = MaterialTheme.typography.titleLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Icon(Icons.Default.ChevronRight, null, Modifier.size(20.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
internal fun AndroidLibraryShelf(title: String, showAll: Boolean, onShowAll: () -> Unit, content: LazyListScope.() -> Unit) {
    Column(Modifier.fillMaxWidth().padding(vertical = 24.dp)) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp).padding(bottom = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(title, Modifier.weight(1f).semantics { heading() }, style = MaterialTheme.typography.headlineSmall)
            if (showAll) {
                val interaction = rememberControlInteraction()
                TextButton(onShowAll, Modifier.heightIn(min = 44.dp).desktopControl(interaction).semantics { contentDescription = "Show all ${title.lowercase(Locale.ROOT)}" },
                    interactionSource = interaction) { Text("Show all", style = MaterialTheme.typography.labelLarge) }
            }
        }
        HScrollRow(PaddingValues(horizontal = 16.dp), Arrangement.spacedBy(12.dp), content = content)
    }
}

@Composable
internal fun AndroidPlaylistShelf(local: List<LocalPlaylist>, saved: List<SavedRef>, hideExplicit: Boolean, onCreate: () -> Unit, onShowAll: () -> Unit) {
    AndroidLibraryShelf("Playlists", local.isNotEmpty() || saved.isNotEmpty(), onShowAll) {
        item(key = "new-playlist") { AndroidNewPlaylistTile(onCreate) }
        items(local.take(10), key = { "local-${it.id}" }) { playlist ->
            val interaction = rememberControlInteraction()
            Surface(onClick = { Nav.go(Screen.LocalPlaylist(playlist.id)) }, modifier = Modifier.width(152.dp).desktopControl(interaction),
                shape = RoundedCornerShape(8.dp), color = Color.Transparent, interactionSource = interaction) {
                Column(Modifier.padding(12.dp)) {
                    AndroidPlaylistArtwork(playlist.songs.filter { !hideExplicit || !it.explicit })
                    Spacer(Modifier.height(6.dp))
                    Text(playlist.name, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text("${playlist.songs.size} songs", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
                }
            }
        }
        items(saved.take((10 - local.size).coerceAtLeast(0)), key = { "saved-${it.id}" }) { AndroidSavedLibraryTile("playlist", it) }
    }
}

@Composable
private fun AndroidNewPlaylistTile(onCreate: () -> Unit) {
    val shape = RoundedCornerShape(8.dp)
    val interaction = rememberControlInteraction()
    Surface(onCreate, Modifier.padding(top = 12.dp).width(128.dp).desktopControl(interaction, shape),
        shape = shape, color = Color.Transparent, interactionSource = interaction) {
        Column {
            Box(Modifier.size(128.dp).clip(shape).background(MaterialTheme.colorScheme.surfaceContainerHigh), contentAlignment = Alignment.Center) {
                Icon(Icons.Default.Add, null, Modifier.size(36.dp), tint = MaterialTheme.colorScheme.primary)
            }
            Spacer(Modifier.height(6.dp))
            Text("New playlist", style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

@Composable
private fun AndroidPlaylistArtwork(songs: List<Song>) {
    val thumbnails = songs.mapNotNull { it.thumbnail?.takeIf(String::isNotBlank) }.distinct().take(4)
    val shape = RoundedCornerShape(8.dp)
    Box(Modifier.size(128.dp).clip(shape).background(MaterialTheme.colorScheme.surfaceContainerHigh), contentAlignment = Alignment.Center) {
        when (thumbnails.size) {
            0 -> Icon(Icons.Default.QueueMusic, null, Modifier.size(64.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
            1 -> Thumb(thumbnails[0], 128.dp, shape)
            else -> Row {
                Column { Thumb(thumbnails.getOrNull(0), 64.dp, RectangleShape); Thumb(thumbnails.getOrNull(2), 64.dp, RectangleShape) }
                Column { Thumb(thumbnails.getOrNull(1), 64.dp, RectangleShape); Thumb(thumbnails.getOrNull(3), 64.dp, RectangleShape) }
            }
        }
    }
}

@Composable
internal fun AndroidSavedLibraryShelf(title: String, kind: String, refs: List<SavedRef>, onShowAll: () -> Unit) {
    AndroidLibraryShelf(title, refs.isNotEmpty(), onShowAll) {
        items(refs.take(10), key = { "$kind-${it.id}" }) { AndroidSavedLibraryTile(kind, it) }
    }
}

@Composable
private fun AndroidSavedLibraryTile(kind: String, ref: SavedRef) {
    val interaction = rememberControlInteraction()
    Surface(onClick = { Nav.go(savedLibraryDestination(kind, ref)) }, modifier = Modifier.width(152.dp).desktopControl(interaction),
        shape = RoundedCornerShape(8.dp), color = Color.Transparent, interactionSource = interaction) {
        Column(Modifier.padding(12.dp)) {
            Thumb(ref.thumbnail, 128.dp, if (kind == "artist") CircleShape else RoundedCornerShape(8.dp))
            Spacer(Modifier.height(6.dp))
            Text(ref.title, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            ref.subtitle?.takeIf(String::isNotBlank)?.let {
                Text(it, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}
