package com.utaloom.ui

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.HorizontalScrollbar
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.VerticalScrollbar
import androidx.compose.foundation.defaultScrollbarStyle
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.awaitTouchSlopOrCancellation
import androidx.compose.foundation.gestures.drag
import androidx.compose.foundation.gestures.ScrollableDefaults
import androidx.compose.foundation.gestures.ScrollableState
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.MutatePriority
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollbarAdapter
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Surface
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.runtime.rememberCoroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.isActive
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.PlaylistAdd
import androidx.compose.material.icons.automirrored.filled.QueueMusic
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.Album
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.DownloadDone
import androidx.compose.material.icons.filled.Explicit
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.FavoriteBorder
import androidx.compose.material.icons.filled.Groups
import androidx.compose.material.icons.filled.MoreHoriz
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Radio
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.VolumeUp
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.input.pointer.isPrimaryPressed
import androidx.compose.ui.input.pointer.isSecondaryPressed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import kotlin.math.abs
import com.utaloom.data.Library
import com.utaloom.data.HomePin
import com.utaloom.data.SavedRef
import com.utaloom.data.Song
import com.utaloom.data.Stores
import com.utaloom.data.toSong
import com.utaloom.playback.Downloads
import com.utaloom.playback.Player
import com.utaloom.together.ListenTogether
import com.utaloom.together.Role as TogetherRole
import com.utaloom.innertube.models.AlbumItem
import com.utaloom.innertube.models.ArtistItem
import com.utaloom.innertube.models.EpisodeItem
import com.utaloom.innertube.models.PlaylistItem
import com.utaloom.innertube.models.PodcastItem
import com.utaloom.innertube.models.SongItem
import com.utaloom.innertube.models.YTItem

fun formatTime(ms: Long): String {
    val s = (ms / 1000).coerceAtLeast(0)
    return if (s >= 3600) "%d:%02d:%02d".format(s / 3600, s % 3600 / 60, s % 60) else "%d:%02d".format(s / 60, s % 60)
}

/** AWT touchscreens emit mouse drags. Handle only those and leave genuine touch, wheel, and keys native. */
@Composable
private fun Modifier.dragToScroll(state: ScrollableState, orientation: Orientation): Modifier {
    val fling = ScrollableDefaults.flingBehavior()
    return pointerInput(state, orientation, fling) {
        fun Offset.axis() = if (orientation == Orientation.Vertical) y else x
        coroutineScope {
            while (isActive) {
                val velocity = VelocityTracker()
                var initial = 0f
                val start = awaitPointerEventScope {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    if (down.type != PointerType.Mouse || !currentEvent.buttons.isPrimaryPressed ||
                        !(state.canScrollBackward || state.canScrollForward)) {
                        while (currentEvent.changes.any { it.pressed }) awaitPointerEvent()
                        return@awaitPointerEventScope null
                    }
                    velocity.addPosition(down.uptimeMillis, down.position)
                    // Lock at touch slop, so slightly diagonal swipes cannot steal the other scroll axis.
                    var rejected = false
                    awaitTouchSlopOrCancellation(down.id) { change, overSlop ->
                        val delta = change.position - down.position
                        if ((abs(delta.y) > abs(delta.x)) != (orientation == Orientation.Vertical)) rejected = true
                        if (!rejected) {
                            initial = overSlop.axis()
                            change.consume()
                        }
                    }
                }
                if (start != null) try {
                    velocity.addPosition(start.uptimeMillis, start.position)
                    var released = false
                    state.scroll(MutatePriority.UserInput) {
                        scrollBy(-initial)
                        awaitPointerEventScope {
                            released = drag(start.id) { change ->
                                velocity.addPosition(change.uptimeMillis, change.position)
                                scrollBy(-change.positionChange().axis())
                                change.consume()
                            }
                            currentEvent.changes.firstOrNull { it.id == start.id }?.let { velocity.addPosition(it.uptimeMillis, it.position) }
                        }
                    }
                    if (released) {
                        val speed = velocity.calculateVelocity().let { if (orientation == Orientation.Vertical) it.y else it.x }
                        launch { state.scroll { with(fling) { performFling(-speed) } } }
                    }
                } catch (cancelled: CancellationException) {
                    if (!isActive) throw cancelled
                }
                awaitPointerEventScope { while (currentEvent.changes.any { it.pressed }) awaitPointerEvent() }
            }
        }
    }
}

internal val scrollBarReserve: Dp
    @Composable get() = if (isUtaloomGlass) 8.dp else 12.dp

@Composable
private fun scrollBarStyle(active: Boolean, horizontal: Boolean = false): androidx.compose.foundation.ScrollbarStyle {
    val glass = isUtaloomGlass
    // Fade the carousel thumb between interactions without changing its drag target or list height.
    val opacity = if (glass) animateFloatAsState(
        when { active -> 0.38f; horizontal -> 0f; else -> 0.14f },
        tween(if (active) 90 else 240),
    ).value else 0.4f
    return defaultScrollbarStyle().copy(
        thickness = if (glass) 4.dp else 8.dp,
        minimalHeight = 32.dp,
        unhoverColor = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = opacity),
        hoverColor = MaterialTheme.colorScheme.onSurface.copy(alpha = if (glass) 0.54f else 0.7f),
    )
}

/** A vertical list with mouse/touch dragging and a right-side scrollbar sharing the same state. */
@Composable
fun VScrollColumn(
    modifier: Modifier = Modifier,
    state: LazyListState = rememberLazyListState(),
    contentPadding: PaddingValues = PaddingValues(0.dp),
    verticalArrangement: Arrangement.Vertical = Arrangement.Top,
    horizontalAlignment: Alignment.Horizontal = Alignment.Start,
    contentModifier: Modifier = Modifier,
    content: LazyListScope.() -> Unit,
) {
    Box(modifier) {
        LazyColumn(
            Modifier.fillMaxWidth().padding(end = scrollBarReserve).then(contentModifier).dragToScroll(state, Orientation.Vertical),
            state = state, contentPadding = contentPadding,
            verticalArrangement = verticalArrangement, horizontalAlignment = horizontalAlignment, content = content,
        )
        if (state.canScrollBackward || state.canScrollForward) Box(Modifier.fillMaxSize()) {
            VerticalScrollbar(rememberScrollbarAdapter(state),
                Modifier.align(Alignment.CenterEnd).fillMaxHeight().padding(horizontal = 2.dp), style = scrollBarStyle(state.isScrollInProgress))
        }
    }
}

/** Plain scrollable content, including short dialogs. The scrollbar never changes the content's height. */
@Composable
fun VScrollBox(
    modifier: Modifier = Modifier,
    state: ScrollState = rememberScrollState(),
    contentAlignment: Alignment = Alignment.TopStart,
    content: @Composable BoxScope.() -> Unit,
) {
    Box(modifier, propagateMinConstraints = true) {
        Box(Modifier.fillMaxWidth().padding(end = scrollBarReserve).dragToScroll(state, Orientation.Vertical).verticalScroll(state),
            contentAlignment = contentAlignment, content = content)
        if (state.canScrollBackward || state.canScrollForward) Box(Modifier.fillMaxSize()) {
            VerticalScrollbar(rememberScrollbarAdapter(state),
                Modifier.align(Alignment.CenterEnd).fillMaxHeight().padding(horizontal = 2.dp), style = scrollBarStyle(state.isScrollInProgress))
        }
    }
}

private val thumbnailDimensions = Regex("=w\\d+-h\\d+")
private val thumbnailSize = Regex("=s\\d+")

/** YouTube thumbnails come in many sizes; ask for a crisp square one. */
fun hiRes(url: String?, size: Int = 544): String? = url
    ?.replace(thumbnailDimensions, "=w$size-h$size")
    ?.replace(thumbnailSize, "=s$size")

@Composable
fun Thumb(url: String?, size: Dp, shape: Shape = RoundedCornerShape(8.dp), modifier: Modifier = Modifier) {
    var loaded by remember(url) { mutableStateOf(false) }
    val fill = if (isUtaloomGlass) MaterialTheme.colorScheme.surfaceVariant else MaterialTheme.colorScheme.surfaceContainerHigh
    Box(modifier.size(size).clip(shape).background(fill), contentAlignment = Alignment.Center) {
        if (!loaded) Icon(Icons.Default.MusicNote, null, Modifier.size(minOf(size / 3, 48.dp)), tint = MaterialTheme.colorScheme.onSurfaceVariant)
        val pixels = size.value * androidx.compose.ui.platform.LocalDensity.current.density
        val resolution = when {
            pixels > 544f -> 1080
            pixels > 240f -> 544
            pixels > 120f -> 240
            else -> 120
        }
        if (url != null) AsyncImage(remember(url, resolution) { hiRes(url, resolution) }, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop,
            onSuccess = { loaded = true }, onError = { loaded = false })
    }
}

@Composable
fun SectionTitle(text: String, modifier: Modifier = Modifier, action: (@Composable () -> Unit)? = null) {
    if (isUtaloomGlass) {
        BoxWithConstraints(modifier.fillMaxWidth()) {
            Row(Modifier.fillMaxWidth().padding(horizontal = glassGutter(maxWidth)).padding(top = 12.dp, bottom = 4.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(tr(text), style = MaterialTheme.typography.titleLarge, maxLines = 2, overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f).semantics { heading() })
                action?.invoke()
            }
        }
        return
    }
    Row(modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(tr(text), style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f))
        action?.invoke()
    }
}

@Composable
fun Loading(modifier: Modifier = Modifier.fillMaxSize()) = Box(modifier, contentAlignment = Alignment.Center) {
    if (isUtaloomGlass) {
        CircularProgressIndicator(Modifier.size(28.dp).semantics { contentDescription = "Loading" }, strokeWidth = 3.dp,
            color = MaterialTheme.colorScheme.onSurfaceVariant)
    } else CircularProgressIndicator()
}

@Composable
fun ErrorBox(message: String, retry: (() -> Unit)? = null) = VScrollBox(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
    Column(Modifier.padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
        if (isUtaloomGlass) {
            Text(tr(message), Modifier.widthIn(max = 440.dp), textAlign = TextAlign.Center, color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (retry != null) GlassCatalogAction("Retry", retry)
        } else {
            Text(tr(message), color = MaterialTheme.colorScheme.error)
            if (retry != null) TextButton(retry) { Text(tr("Retry")) }
        }
    }
}

@Composable
fun EmptyBox(message: String, icon: ImageVector = Icons.Default.MusicNote) = VScrollBox(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
    Column(Modifier.padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Icon(icon, null, Modifier.size(48.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(tr(message), if (isUtaloomGlass) Modifier.widthIn(max = 440.dp) else Modifier,
            textAlign = if (isUtaloomGlass) TextAlign.Center else TextAlign.Unspecified, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/** Opens the right screen / action for any YouTube item. */
fun openItem(item: YTItem, contextSongs: List<Song>? = null, title: String? = null) {
    when (item) {
        is SongItem -> {
            val songs = contextSongs ?: listOf(item.toSong())
            val idx = songs.indexOfFirst { it.id == item.id }.coerceAtLeast(0)
            if (contextSongs == null) Player.playRadio(item.toSong()) else Player.playQueue(songs, idx, title)
        }
        is EpisodeItem -> Player.playQueue(listOf(item.asSongItem().toSong()))
        is AlbumItem -> Nav.go(Screen.Album(item.browseId))
        is ArtistItem -> Nav.go(Screen.Artist(item.id))
        is PlaylistItem -> Nav.go(Screen.Playlist(item.id))
        is PodcastItem -> Nav.go(Screen.Playlist(item.id))
    }
}

fun YTItem.subtitle(): String = when (this) {
    is SongItem -> listOfNotNull(artists.joinToString(", ") { it.name }.ifBlank { null }, album?.name).joinToString(" • ")
    is AlbumItem -> listOfNotNull("Album", artists?.joinToString(", ") { it.name }, year?.toString()).joinToString(" • ")
    is ArtistItem -> "Artist"
    is PlaylistItem -> listOfNotNull("Playlist", author?.name, songCountText).joinToString(" • ")
    is PodcastItem -> listOfNotNull("Podcast", author?.name).joinToString(" • ")
    is EpisodeItem -> listOfNotNull("Episode", author?.name).joinToString(" • ")
}

internal fun songRowSubtitle(song: Song): String = listOfNotNull(
    song.artistText.ifBlank { null },
    song.duration?.takeIf { it > 0 }?.let { formatTime(it * 1000L) },
).joinToString(" • ")

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun SongRow(
    song: Song,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    index: Int? = null,
    showThumb: Boolean = true,
    playing: Boolean = false,
    extraMenu: (@Composable (close: () -> Unit) -> Unit)? = null,
    trailing: (@Composable () -> Unit)? = null,
    thumbnailSize: Dp? = null,
    inlineTrailing: Boolean = false,
) {
    var menu by remember(song.id) { mutableStateOf(false) }
    val library by Stores.library.state.collectAsState()
    val isLiked = library.liked.any { it.id == song.id }
    val interaction = rememberControlInteraction()
    val glass = isUtaloomGlass
    val shape = if (glass) GlassButtonShape else RoundedCornerShape(6.dp)
    BoxWithConstraints(modifier.fillMaxWidth()) {
        val compact = maxWidth < 480.dp * androidx.compose.ui.platform.LocalDensity.current.fontScale
        val artSize = thumbnailSize ?: (maxWidth * 0.052f).coerceIn(if (glass) 48.dp else 44.dp, if (glass) 56.dp else 64.dp)
        val artShape = RoundedCornerShape(if (glass) 9.dp else 5.dp)
        val inset = if (glass) glassGutter(maxWidth) - 8.dp else 8.dp
        val gap = if (glass) 12.dp else 10.dp
        val colors = MaterialTheme.colorScheme
        if (glass) {
            val leading = when { showThumb -> artSize + gap; index != null -> 24.dp + gap; else -> 0.dp }
            HorizontalDivider(Modifier.align(Alignment.BottomCenter).padding(start = inset + 8.dp + leading, end = inset + 8.dp),
                thickness = 0.5.dp, color = colors.outlineVariant.copy(alpha = 0.72f))
        }
        Row(
            Modifier.fillMaxWidth().padding(horizontal = inset).heightIn(min = 56.dp).clip(shape)
                .background(when {
                    !playing -> Color.Transparent
                    glass -> colors.onSurface.copy(alpha = 0.065f)
                    else -> colors.secondaryContainer
                })
                .desktopControl(interaction, shape)
                .semantics { if (playing) stateDescription = "Now playing" }
                .combinedClickable(interactionSource = interaction, indication = androidx.compose.foundation.LocalIndication.current,
                    role = androidx.compose.ui.semantics.Role.Button, onClickLabel = "Play ${song.title}", onClick = onClick,
                    onLongClickLabel = "Song actions", onLongClick = { menu = true })
                .pointerInput(song.id) {
                    awaitPointerEventScope {
                        while (true) {
                            val event = awaitPointerEvent()
                            if (event.type == PointerEventType.Press && event.buttons.isSecondaryPressed) {
                                menu = true
                                event.changes.forEach { it.consume() }
                            }
                        }
                    }
                }.padding(start = if (glass) 8.dp else 4.dp, top = 6.dp, bottom = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(gap),
        ) {
            if (index != null && !showThumb) Box(Modifier.width(24.dp), contentAlignment = Alignment.Center) {
                if (playing) Icon(Icons.AutoMirrored.Filled.VolumeUp, tr("Now playing"), Modifier.size(18.dp), tint = MaterialTheme.colorScheme.primary)
                else Text("$index", color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
            }
            if (showThumb) Box {
                Thumb(song.thumbnail, artSize, artShape)
                if (playing) Box(Modifier.size(artSize).clip(artShape).background(Color.Black.copy(alpha = 0.6f)), contentAlignment = Alignment.Center) {
                    Icon(Icons.AutoMirrored.Filled.VolumeUp, tr("Now playing"), tint = Color.White)
                }
            }
            Column(Modifier.weight(1f)) {
                Text(song.title, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    fontWeight = if (glass && compact) FontWeight.Bold else FontWeight.SemiBold,
                    style = when {
                        glass && compact -> MaterialTheme.typography.bodyMedium
                        glass || artSize >= 58.dp -> MaterialTheme.typography.titleMedium
                        else -> MaterialTheme.typography.bodyLarge
                    },
                    color = if (playing && !glass) colors.onSecondaryContainer else colors.onSurface)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (isLiked) Icon(Icons.Default.Favorite, tr("Liked"), Modifier.size(14.dp).padding(end = 2.dp), tint = MaterialTheme.colorScheme.primary)
                    if (song.explicit) Icon(Icons.Default.Explicit, tr("Explicit"), Modifier.size(14.dp).padding(end = 2.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                    if (Downloads.isDownloaded(song.id)) Icon(Icons.Default.DownloadDone, tr("Downloaded"), Modifier.size(14.dp).padding(end = 2.dp), tint = MaterialTheme.colorScheme.primary)
                    Text(songRowSubtitle(song), maxLines = 1, overflow = TextOverflow.Ellipsis,
                        style = if (artSize >= 58.dp || (glass && !compact)) MaterialTheme.typography.bodyMedium else MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
                }
                if (compact && !inlineTrailing && trailing != null) FlowRow(verticalArrangement = Arrangement.spacedBy(4.dp)) { trailing() }
            }
            if (!compact || inlineTrailing) trailing?.invoke()
            Box {
                val menuInteraction = rememberControlInteraction()
                IconButton({ menu = true }, Modifier.size(44.dp).desktopControl(menuInteraction, CircleShape), interactionSource = menuInteraction) {
                    Icon(if (glass) Icons.Default.MoreHoriz else Icons.Default.MoreVert, "More actions for ${song.title}",
                        tint = if (glass) colors.onSurfaceVariant else androidx.compose.material3.LocalContentColor.current)
                }
                SongMenu(song, menu, { menu = false }, extraMenu)
            }
        }
    }
}

@Composable
fun SongMenu(song: Song, expanded: Boolean, onDismiss: () -> Unit, extra: (@Composable (close: () -> Unit) -> Unit)? = null) {
    var addTo by remember { mutableStateOf(false) }
    val clipboard = LocalClipboardManager.current
    val lt by ListenTogether.state.collectAsState()
    DropdownMenu(expanded, onDismiss) {
        if (lt.role == TogetherRole.GUEST) {
            MenuItem("Suggest to host", Icons.Default.Groups) { ListenTogether.suggest(song); onDismiss() }
        } else {
            MenuItem("Play next", Icons.Default.SkipNext) { Player.playNext(listOf(song)); onDismiss() }
            MenuItem("Add to queue", Icons.AutoMirrored.Filled.QueueMusic) { Player.addToQueue(listOf(song)); onDismiss() }
            MenuItem("Start radio", Icons.Default.Radio) { Player.playRadio(song); onDismiss() }
        }
        HorizontalDivider()
        PinAction(HomePin("song", SavedRef(song.id, song.title, song.artistText, song.thumbnail), song), true, onDismiss)
        val liked = Library.isLiked(song.id)
        MenuItem(if (liked) "Remove from liked" else "Like", if (liked) Icons.Default.Favorite else Icons.Default.FavoriteBorder) { Library.toggleLike(song); onDismiss() }
        MenuItem("Add to playlist", Icons.AutoMirrored.Filled.PlaylistAdd) { addTo = true }
        if (Downloads.isDownloaded(song.id)) MenuItem("Remove download", Icons.Default.Delete) { Downloads.delete(song.id); onDismiss() }
        else MenuItem("Download", Icons.Default.Download) { Downloads.download(listOf(song)); onDismiss() }
        song.artistIds.firstOrNull { it != null }?.let { id -> MenuItem("Go to artist", Icons.Default.Person) { Nav.go(Screen.Artist(id)); onDismiss() } }
        song.albumId?.let { id -> MenuItem("Go to album", Icons.Default.Album) { Nav.go(Screen.Album(id)); onDismiss() } }
        MenuItem("Copy link", Icons.Default.ContentCopy) { clipboard.setText(AnnotatedString("https://music.youtube.com/watch?v=${song.id}")); onDismiss() }
        extra?.invoke(onDismiss)
    }
    if (addTo) AddToPlaylistDialog(listOf(song)) { addTo = false; onDismiss() }
}

@Composable
fun MenuItem(text: String, icon: ImageVector, onClick: () -> Unit) =
    DropdownMenuItem(text = { Text(tr(text)) }, onClick = onClick, leadingIcon = { Icon(icon, null) },
        modifier = Modifier.pointerHoverIcon(PointerIcon.Hand))

@Composable
fun AddToPlaylistDialog(songs: List<Song>, onDismiss: () -> Unit) {
    val lib by Stores.library.state.collectAsState()
    var name by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(tr("Add to playlist")) },
        text = {
            if (isUtaloomGlass) {
                val settings by Stores.settings.state.collectAsState()
                VScrollColumn(Modifier.fillMaxWidth().heightIn(max = 350.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    item {
                        OutlinedTextField(name, { name = it }, label = { Text(tr("New playlist")) }, singleLine = true,
                            modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp), shape = GlassButtonShape)
                    }
                    items(lib.playlists, key = { it.id }) { playlist ->
                        val interaction = rememberControlInteraction()
                        Surface(
                            onClick = { Library.addToPlaylist(playlist.id, songs); onDismiss() },
                            modifier = Modifier.fillMaxWidth().desktopControl(interaction),
                            shape = GlassButtonShape, color = Color.Transparent, interactionSource = interaction,
                        ) {
                            Row(Modifier.padding(horizontal = 8.dp, vertical = 6.dp),
                                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                AndroidPlaylistArtwork(playlist.songs, 44.dp, settings.hideExplicit)
                                Text(playlist.name, Modifier.weight(1f), style = MaterialTheme.typography.titleMedium,
                                    maxLines = 2, overflow = TextOverflow.Ellipsis)
                                Text("${playlist.songs.size}", style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                    }
                }
            } else Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                lib.playlists.forEach { p ->
                    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).combinedClickableCompat { Library.addToPlaylist(p.id, songs); onDismiss() }.padding(10.dp),
                        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        Icon(Icons.AutoMirrored.Filled.QueueMusic, null)
                        Text(p.name, Modifier.weight(1f))
                        Text("${p.songs.size}", color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(name, { name = it }, label = { Text(tr("New playlist")) }, singleLine = true, modifier = Modifier.fillMaxWidth())
            }
        },
        confirmButton = { TextButton({ if (name.isNotBlank()) { Library.createPlaylist(name.trim(), songs); onDismiss() } }, enabled = name.isNotBlank()) { Text(tr("Create")) } },
        dismissButton = { TextButton(onDismiss) { Text(tr("Cancel")) } },
    )
}

@OptIn(ExperimentalFoundationApi::class)
fun Modifier.combinedClickableCompat(onClick: () -> Unit) = this.then(Modifier.combinedClickable(onClick = onClick))

/** Artwork stays primary. The overlay plays real endpoints; the card itself keeps its browse action. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun ItemCard(item: YTItem, width: Dp = 168.dp, onClick: () -> Unit = { openItem(item) }, showPlayOverlay: Boolean = false) {
    var menu by remember(item.id) { mutableStateOf(false) }
    val round = item is ArtistItem
    val interaction = rememberControlInteraction()
    val glass = isUtaloomGlass
    val shape = if (glass) glassShape(18.dp) else RoundedCornerShape(6.dp)
    val play: (() -> Unit)? = when (item) {
        is SongItem -> ({ Player.playRadio(item.toSong()) })
        is EpisodeItem -> ({ openItem(item) })
        is AlbumItem -> item.playlistId.takeIf { it.isNotBlank() }?.let { id -> ({ Player.startRadio(com.utaloom.innertube.models.WatchEndpoint(playlistId = id), item.title) }) }
        is PlaylistItem -> item.playEndpoint?.let { ep -> ({ Player.startRadio(ep, item.title) }) }
        is PodcastItem -> item.playEndpoint?.let { ep -> ({ Player.startRadio(ep, item.title) }) }
        is ArtistItem -> item.playEndpoint?.let { ep -> ({ Player.startRadio(ep, item.title) }) }
    }
    Column(
        Modifier.width(width).clip(shape).desktopControl(interaction, shape)
            .combinedClickable(interactionSource = interaction, indication = androidx.compose.foundation.LocalIndication.current,
                role = androidx.compose.ui.semantics.Role.Button, onClickLabel = "Open ${item.title}", onClick = onClick,
                onLongClickLabel = "Item actions", onLongClick = { menu = true })
            .pointerInput(item.id) {
                awaitPointerEventScope {
                    while (true) {
                        val event = awaitPointerEvent()
                        if (event.type == PointerEventType.Press && event.buttons.isSecondaryPressed) {
                            menu = true
                            event.changes.forEach { it.consume() }
                        }
                    }
                }
            }.padding(8.dp),
        horizontalAlignment = Alignment.Start,
    ) {
        Box {
            val artShape = when {
                round -> CircleShape
                glass -> RoundedCornerShape((width * 0.085f).coerceIn(12.dp, 18.dp))
                else -> RoundedCornerShape(7.dp)
            }
            Thumb(item.thumbnail, (width - 16.dp).coerceAtLeast(0.dp), artShape)
            if (showPlayOverlay && play != null && width >= (if (glass) 80.dp else 100.dp)) {
                val playInteraction = rememberControlInteraction()
                if (glass) {
                    // An unobtrusive mark on a small sleeve still has the full 44 dp click target.
                    IconButton(play, Modifier.align(Alignment.BottomEnd).padding(if (width < 150.dp) 0.dp else 4.dp)
                        .size(44.dp).desktopControl(playInteraction, CircleShape), interactionSource = playInteraction) {
                        val diameter = if (width < 150.dp) 30.dp else 38.dp
                        Box(Modifier.size(diameter).background(Color.Black.copy(alpha = 0.64f), CircleShape), contentAlignment = Alignment.Center) {
                            Icon(Icons.Default.PlayArrow, "Play ${item.title}", Modifier.size(diameter * 0.64f), tint = Color.White)
                        }
                    }
                } else {
                    FilledIconButton(play, Modifier.align(Alignment.BottomEnd).padding(4.dp).size(44.dp).desktopControl(playInteraction, CircleShape),
                        shape = CircleShape, interactionSource = playInteraction,
                        colors = IconButtonDefaults.filledIconButtonColors(containerColor = Color.Black.copy(alpha = 0.7f), contentColor = Color.White)) {
                        Icon(Icons.Default.PlayArrow, "Play ${item.title}")
                    }
                }
            }
            ItemMenu(item, menu) { menu = false }
        }
        Spacer(Modifier.height(6.dp))
        Text(item.title, maxLines = 1, overflow = TextOverflow.Ellipsis, fontWeight = FontWeight.SemiBold,
            style = when {
                glass && width < 160.dp -> MaterialTheme.typography.bodyMedium
                width >= 192.dp -> MaterialTheme.typography.titleMedium
                else -> MaterialTheme.typography.bodyLarge
            })
        Text(item.gridSubtitle(), maxLines = if (glass) 1 else 2, overflow = TextOverflow.Ellipsis,
            style = if (width >= 192.dp) MaterialTheme.typography.bodyMedium else MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

private fun YTItem.gridSubtitle(): String = when (this) {
    is SongItem -> artists.joinToString(", ") { it.name }
    is AlbumItem -> artists?.joinToString(", ") { it.name }.orEmpty()
    is PlaylistItem -> listOfNotNull(author?.name, songCountText).joinToString(" • ")
    is PodcastItem -> author?.name.orEmpty()
    is EpisodeItem -> author?.name.orEmpty()
    is ArtistItem -> "Artist"
}

@Composable
fun ItemMenu(item: YTItem, expanded: Boolean, onDismiss: () -> Unit) {
    when (item) {
        is SongItem -> SongMenu(item.toSong(), expanded, onDismiss)
        else -> DropdownMenu(expanded, onDismiss) {
            val (kind, ref) = when (item) {
                is AlbumItem -> "album" to SavedRef(item.browseId, item.title, item.artists?.joinToString(", ") { it.name }, item.thumbnail, item.playlistId)
                is ArtistItem -> "artist" to SavedRef(item.id, item.title, null, item.thumbnail)
                else -> "playlist" to SavedRef(item.id, item.title, (item as? PlaylistItem)?.author?.name, item.thumbnail)
            }
            MenuItem("Open", Icons.Default.PlayArrow) { openItem(item); onDismiss() }
            when (item) {
                is ArtistItem -> item.radioEndpoint
                is PlaylistItem -> item.radioEndpoint
                else -> null
            }?.let { ep -> MenuItem("Start radio", Icons.Default.Radio) { Player.startRadio(ep, item.title); onDismiss() } }
            if (item is AlbumItem || item is ArtistItem || item is PlaylistItem) PinAction(HomePin(kind, ref), true, onDismiss)
            val saved = Library.isSaved(kind, ref.id)
            MenuItem(if (saved) "Remove from library" else "Save to library", if (saved) Icons.Default.Favorite else Icons.Default.FavoriteBorder) {
                Library.toggleSaved(kind, ref); onDismiss()
            }
        }
    }
}

internal fun artworkColumns(width: Dp, fontScale: Float): Int {
    val target = (150.dp + width * 0.045f).coerceAtMost(284.dp) * fontScale.coerceIn(1f, 1.4f)
    return (width / target + 0.5f).toInt().coerceAtLeast(3)
}

fun LazyListScope.carousel(title: String, items: List<YTItem>, onMore: (() -> Unit)? = null) {
    if (items.isEmpty()) return
    item {
        SectionTitle(title) { if (onMore != null) TextButton(onMore) { Text(tr("More")) } }
    }
    val songsOnly = items.all { it is SongItem }
    item {
        if (songsOnly && items.size > 4) {
            QuickPicks(items.filterIsInstance<SongItem>().map { it.toSong() })
        } else {
            BoxWithConstraints(Modifier.fillMaxWidth()) {
                val edge = if (isUtaloomGlass) glassGutter(maxWidth) - 8.dp else 8.dp
                val available = maxWidth - edge * 2
                val count = artworkColumns(available, androidx.compose.ui.platform.LocalDensity.current.fontScale)
                val tile = if (available < 480.dp) available / 2.2f else available / count
                HScrollRow(PaddingValues(horizontal = edge)) {
                    items(items) { ItemCard(it, width = tile) }
                }
            }
        }
    }
}

/**
 * Horizontal row usable without a trackpad: drag with mouse or touch screen, arrow buttons on hover,
 * and a scrollbar. Vertical gestures belong to the surrounding page.
 */
@Composable
fun HScrollRow(
    contentPadding: androidx.compose.foundation.layout.PaddingValues,
    arrangement: Arrangement.Horizontal = Arrangement.Start,
    state: LazyListState = rememberLazyListState(),
    content: LazyListScope.() -> Unit,
) {
    val scope = rememberCoroutineScope()
    val hover = remember { MutableInteractionSource() }
    val hovered by hover.collectIsHoveredAsState()
    BoxWithConstraints(Modifier.fillMaxWidth().hoverable(hover)) {
        val page = constraints.maxWidth * 0.8f
        LazyRow(
            Modifier.fillMaxWidth().padding(bottom = if (isUtaloomGlass) 6.dp else 10.dp).dragToScroll(state, Orientation.Horizontal),
            state, contentPadding, horizontalArrangement = arrangement, content = content,
        )
        if (state.canScrollBackward || state.canScrollForward) HorizontalScrollbar(rememberScrollbarAdapter(state),
            Modifier.align(Alignment.BottomCenter).fillMaxWidth().padding(horizontal = 16.dp),
            style = scrollBarStyle(hovered || state.isScrollInProgress, horizontal = true))
        @Composable
        fun Arrow(show: Boolean, icon: ImageVector, label: String, align: Alignment, dir: Float) =
            AnimatedVisibility(show, Modifier.align(align).padding(horizontal = 4.dp, vertical = 0.dp), enter = fadeIn(), exit = fadeOut()) {
                val interaction = rememberControlInteraction()
                val control = if (isUtaloomGlass) Modifier.size(44.dp).desktopControl(interaction, CircleShape) else Modifier
                FilledTonalIconButton({ scope.launch { state.animateScrollBy(dir * page) } },
                    modifier = control, interactionSource = interaction) { Icon(icon, label) }
            }
        Arrow(hovered && state.canScrollBackward, Icons.AutoMirrored.Filled.KeyboardArrowLeft, "Scroll left", Alignment.CenterStart, -1f)
        Arrow(hovered && state.canScrollForward, Icons.AutoMirrored.Filled.KeyboardArrowRight, "Scroll right", Alignment.CenterEnd, 1f)
    }
}
