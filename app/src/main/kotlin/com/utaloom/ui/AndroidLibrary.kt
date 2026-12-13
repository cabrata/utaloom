package com.utaloom.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.QueueMusic
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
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

// Keep Android's folder rows on small screens, then make room for more of the library.
@Composable
internal fun AndroidLibraryLinks(onCollection: (String) -> Unit) {
    val links = listOf<Triple<String, ImageVector, () -> Unit>>(
        Triple("Songs", Icons.Default.MusicNote) { Nav.go(Screen.SongList("Songs", "library")) },
        Triple("Albums", Icons.Default.Album) { onCollection("Saved albums") },
        Triple("Artists", Icons.Default.Mic) { onCollection("Saved artists") },
        Triple("Playlists", Icons.AutoMirrored.Filled.QueueMusic) { onCollection("Playlists") },
        Triple("Downloads", Icons.Default.Download) { Nav.go(Screen.SongList("Downloads", "downloads")) },
        Triple("History", Icons.Default.History) { Nav.go(Screen.SongList("Listening history", "history")) },
    )
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val columns = (maxWidth / (360.dp * LocalDensity.current.fontScale)).toInt().coerceIn(1, 3)
        val edge = if (isUtaloomGlass) glassGutter(maxWidth) - 8.dp else 0.dp
        Column(Modifier.padding(horizontal = edge)) {
            links.chunked(columns).forEachIndexed { index, row ->
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    row.forEach { (title, icon, action) ->
                        Column(Modifier.weight(1f)) {
                            if (index != 0) AndroidLibraryDivider()
                            AndroidLibraryLink(title, icon, action)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun AndroidLibraryDivider() {
    val glass = isUtaloomGlass
    HorizontalDivider(Modifier.padding(start = if (glass) 46.dp else 60.dp, end = if (glass) 8.dp else 0.dp),
        thickness = 0.5.dp, color = MaterialTheme.colorScheme.outlineVariant)
}

@Composable
private fun AndroidLibraryLink(title: String, icon: ImageVector, onClick: () -> Unit) {
    val interaction = rememberControlInteraction()
    val glass = isUtaloomGlass
    val shape = if (glass) GlassButtonShape else RectangleShape
    Surface(onClick, Modifier.fillMaxWidth().heightIn(min = if (glass) 54.dp else 56.dp).desktopControl(interaction, shape),
        shape = shape, color = Color.Transparent, interactionSource = interaction) {
        Row(Modifier.padding(horizontal = if (glass) 8.dp else 16.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(icon, null, Modifier.size(if (glass) 24.dp else 28.dp),
                tint = if (glass) MaterialTheme.colorScheme.primary else LocalContentColor.current)
            Spacer(Modifier.width(if (glass) 14.dp else 16.dp))
            Text(tr(title), Modifier.weight(1f), style = if (glass) MaterialTheme.typography.titleMedium else MaterialTheme.typography.titleLarge,
                maxLines = 1, overflow = TextOverflow.Ellipsis)
            Icon(Icons.Default.ChevronRight, null, Modifier.size(20.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
internal fun GlassLibraryShortcuts() {
    val shortcuts = listOf(
        Triple("Liked songs", Icons.Default.FavoriteBorder, Screen.SongList("Liked songs", "liked")),
        Triple("Most played", Icons.Default.Equalizer, Screen.SongList("Most played", "top")),
        Triple("Statistics", Icons.Default.Insights, Screen.Statistics),
        Triple("Listening recap", Icons.Default.CalendarMonth, Screen.Encore),
    )
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val edge = glassGutter(maxWidth) - 8.dp
        val unit = 156.dp * LocalDensity.current.fontScale
        val columns = when {
            maxWidth - edge * 2 >= unit * 4 -> 4
            maxWidth - edge * 2 >= unit * 2 -> 2
            else -> 1
        }
        Column(Modifier.padding(horizontal = edge, vertical = 4.dp)) {
            shortcuts.chunked(columns).forEach { row ->
                Row(Modifier.fillMaxWidth()) {
                    row.forEach { (label, icon, screen) ->
                        val interaction = rememberControlInteraction()
                        Row(
                            Modifier.weight(1f).heightIn(min = 44.dp).clip(GlassButtonShape)
                                .desktopControl(interaction)
                                .clickable(interaction, LocalIndication.current, role = Role.Button) { Nav.go(screen) }
                                .padding(horizontal = 8.dp, vertical = 6.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Icon(icon, null, Modifier.size(20.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                            Text(tr(label), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurface)
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun AndroidLibraryShelf(title: String, showAll: Boolean, onShowAll: () -> Unit, content: LazyListScope.(Dp) -> Unit) {
    if (isUtaloomGlass) {
        Column(Modifier.fillMaxWidth().padding(top = 8.dp)) {
            SectionTitle(title) {
                if (showAll) {
                    val interaction = rememberControlInteraction()
                    TextButton(onShowAll, Modifier.heightIn(min = 44.dp).desktopControl(interaction, GlassCapsuleShape)
                        .semantics { contentDescription = "Show all ${title.lowercase(Locale.ROOT)}" },
                        shape = GlassCapsuleShape, interactionSource = interaction) { Text(tr("Show all")) }
                }
            }
            BoxWithConstraints(Modifier.fillMaxWidth()) {
                // Align the first and last sleeves with the heading, including the tile's focus inset.
                val edge = glassGutter(maxWidth) - 8.dp
                val available = maxWidth - edge * 2
                val count = (available / (164.dp * LocalDensity.current.fontScale)).toInt().coerceAtLeast(2)
                val size = (available / count - 16.dp).coerceIn(108.dp, 244.dp)
                HScrollRow(PaddingValues(horizontal = edge)) { content(size) }
            }
        }
        return
    }
    Column(Modifier.fillMaxWidth().padding(vertical = 24.dp)) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp).padding(bottom = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(tr(title), Modifier.weight(1f).semantics { heading() }, style = MaterialTheme.typography.headlineSmall)
            if (showAll) {
                val interaction = rememberControlInteraction()
                TextButton(onShowAll, Modifier.heightIn(min = 44.dp).desktopControl(interaction).semantics { contentDescription = "Show all ${title.lowercase(Locale.ROOT)}" },
                    interactionSource = interaction) { Text(tr("Show all"), style = MaterialTheme.typography.labelLarge) }
            }
        }
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            val available = maxWidth - 20.dp
            val columns = artworkColumns(available, LocalDensity.current.fontScale)
            val art = (available / columns - 36.dp).coerceIn(128.dp, 260.dp)
            HScrollRow(PaddingValues(horizontal = 16.dp), Arrangement.spacedBy(12.dp)) { content(art) }
        }
    }
}

@Composable
internal fun AndroidPlaylistShelf(local: List<LocalPlaylist>, saved: List<SavedRef>, hideExplicit: Boolean, onCreate: () -> Unit, onShowAll: () -> Unit) {
    AndroidLibraryShelf("Playlists", local.isNotEmpty() || saved.isNotEmpty(), onShowAll) { size ->
        item(key = "new-playlist") { AndroidNewPlaylistTile(onCreate, size) }
        items(local.take(10), key = { "local-${it.id}" }) { playlist ->
            if (isUtaloomGlass) {
                val count = playlist.songs.size
                GlassLibraryTile(size, playlist.name, "$count ${if (count == 1) "song" else "songs"}",
                    onClick = { Nav.go(Screen.LocalPlaylist(playlist.id)) }) {
                    AndroidPlaylistArtwork(playlist.songs, size, hideExplicit)
                }
                return@items
            }
            val interaction = rememberControlInteraction()
            Surface(onClick = { Nav.go(Screen.LocalPlaylist(playlist.id)) }, modifier = Modifier.width(size + 24.dp).desktopControl(interaction),
                shape = RoundedCornerShape(8.dp), color = Color.Transparent, interactionSource = interaction) {
                Column(Modifier.padding(12.dp)) {
                    AndroidPlaylistArtwork(playlist.songs, size, hideExplicit)
                    Spacer(Modifier.height(6.dp))
                    Text(playlist.name, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(tr("${playlist.songs.size} songs"), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
                }
            }
        }
        items(saved.take((10 - local.size).coerceAtLeast(0)), key = { "saved-${it.id}" }) { AndroidSavedLibraryTile("playlist", it, size) }
    }
}

@Composable
private fun GlassLibraryTile(
    size: Dp,
    title: String,
    subtitle: String?,
    onClick: () -> Unit,
    artwork: @Composable () -> Unit,
) {
    val interaction = rememberControlInteraction()
    val shape = glassShape(18.dp)
    Surface(onClick, Modifier.width(size + 16.dp).desktopControl(interaction, shape),
        shape = shape, color = Color.Transparent, contentColor = MaterialTheme.colorScheme.onSurface, interactionSource = interaction) {
        Column(Modifier.padding(8.dp)) {
            artwork()
            Spacer(Modifier.height(6.dp))
            Text(title, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (!subtitle.isNullOrBlank()) Text(subtitle, style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

@Composable
private fun AndroidNewPlaylistTile(onCreate: () -> Unit, size: Dp) {
    if (isUtaloomGlass) {
        GlassLibraryTile(size, tr("New playlist"), null, onClick = onCreate) {
            Box(Modifier.size(size).background(MaterialTheme.colorScheme.surfaceVariant, glassShape(16.dp)),
                contentAlignment = Alignment.Center) {
                Icon(Icons.Default.Add, null, Modifier.size(40.dp), tint = MaterialTheme.colorScheme.primary)
            }
        }
        return
    }
    val shape = RoundedCornerShape(8.dp)
    val interaction = rememberControlInteraction()
    Surface(onCreate, Modifier.padding(top = 12.dp).width(size).desktopControl(interaction, shape),
        shape = shape, color = Color.Transparent, interactionSource = interaction) {
        Column {
            Box(Modifier.size(size).clip(shape).background(MaterialTheme.colorScheme.surfaceContainerHigh), contentAlignment = Alignment.Center) {
                Icon(Icons.Default.Add, null, Modifier.size(36.dp), tint = MaterialTheme.colorScheme.primary)
            }
            Spacer(Modifier.height(6.dp))
            Text(tr("New playlist"), style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

@Composable
internal fun AndroidPlaylistArtwork(songs: List<Song>, size: Dp, hideExplicit: Boolean) {
    val thumbnails = remember(songs, hideExplicit) {
        songs.asSequence().filter { !hideExplicit || !it.explicit }
            .mapNotNull { it.thumbnail?.takeIf(String::isNotBlank) }.distinct().take(4).toList()
    }
    val glass = isUtaloomGlass
    val shape = if (glass) glassShape((size * 0.10f).coerceIn(9.dp, 16.dp)) else RoundedCornerShape(8.dp)
    val fill = if (glass) MaterialTheme.colorScheme.surfaceVariant else MaterialTheme.colorScheme.surfaceContainerHigh
    Box(Modifier.size(size).clip(shape).background(fill), contentAlignment = Alignment.Center) {
        when (thumbnails.size) {
            0 -> Icon(Icons.AutoMirrored.Filled.QueueMusic, null, Modifier.size(if (glass) size / 3 else size / 2), tint = MaterialTheme.colorScheme.onSurfaceVariant)
            1 -> Thumb(thumbnails[0], size, shape)
            else -> if (glass && thumbnails.size < 4) Row {
                Thumb(thumbnails[0], size, RectangleShape, Modifier.width(size / 2))
                if (thumbnails.size == 2) Thumb(thumbnails[1], size, RectangleShape, Modifier.width(size / 2))
                else Column { thumbnails.drop(1).forEach { Thumb(it, size / 2, RectangleShape) } }
            } else Row {
                Column { Thumb(thumbnails.getOrNull(0), size / 2, RectangleShape); Thumb(thumbnails.getOrNull(2), size / 2, RectangleShape) }
                Column { Thumb(thumbnails.getOrNull(1), size / 2, RectangleShape); Thumb(thumbnails.getOrNull(3), size / 2, RectangleShape) }
            }
        }
    }
}

@Composable
internal fun AndroidSavedLibraryShelf(title: String, kind: String, refs: List<SavedRef>, onShowAll: () -> Unit) {
    AndroidLibraryShelf(title, refs.isNotEmpty(), onShowAll) { size ->
        items(refs.take(10), key = { "$kind-${it.id}" }) { AndroidSavedLibraryTile(kind, it, size) }
    }
}

@Composable
private fun AndroidSavedLibraryTile(kind: String, ref: SavedRef, size: Dp) {
    if (isUtaloomGlass) {
        GlassLibraryTile(size, ref.title, ref.subtitle, onClick = { Nav.go(savedLibraryDestination(kind, ref)) }) {
            Thumb(ref.thumbnail, size, if (kind == "artist") CircleShape else glassShape(16.dp))
        }
        return
    }
    val interaction = rememberControlInteraction()
    Surface(onClick = { Nav.go(savedLibraryDestination(kind, ref)) }, modifier = Modifier.width(size + 24.dp).desktopControl(interaction),
        shape = RoundedCornerShape(8.dp), color = Color.Transparent, interactionSource = interaction) {
        Column(Modifier.padding(12.dp)) {
            Thumb(ref.thumbnail, size, if (kind == "artist") CircleShape else RoundedCornerShape(8.dp))
            Spacer(Modifier.height(6.dp))
            Text(ref.title, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            ref.subtitle?.takeIf(String::isNotBlank)?.let {
                Text(it, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}
