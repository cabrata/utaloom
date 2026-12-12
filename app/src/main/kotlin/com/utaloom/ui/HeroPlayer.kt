package com.utaloom.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.QueueMusic
import androidx.compose.material.icons.automirrored.filled.VolumeOff
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.Bedtime
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Groups
import androidx.compose.material.icons.filled.Headphones
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Lyrics
import androidx.compose.material.icons.filled.MoreHoriz
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Repeat
import androidx.compose.material.icons.filled.RepeatOne
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Shuffle
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material.icons.filled.Speaker
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.Role as SemanticRole
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.clickable
import coil3.compose.AsyncImage
import com.utaloom.data.Song
import com.utaloom.data.Stores
import com.utaloom.lyrics.LyricsRepository
import com.utaloom.platform.CanvasVideo
import com.utaloom.platform.artworkBitmap
import com.utaloom.playback.Player
import com.utaloom.playback.PlayerState
import com.utaloom.playback.RepeatMode
import com.utaloom.shared.Lyrics
import com.utaloom.together.ListenTogether
import com.utaloom.together.Role
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Android's artwork-first player: Material screenshot and Glass Hero share actions, not dashboard tabs. */
@Composable
internal fun AndroidFullPlayer(onClose: () -> Unit, fullscreen: Boolean, onToggleFullscreen: () -> Unit, compact: Boolean, initialPage: PlayerPage) {
    val s by Player.state.collectAsState()
    val settings by Stores.settings.state.collectAsState()
    val together by ListenTogether.state.collectAsState()
    val guest = together.role == Role.GUEST
    val glass = isUtaloomGlass
    var page by rememberSaveable(initialPage) { mutableStateOf(initialPage) }
    var menu by remember { mutableStateOf(false) }
    var output by remember { mutableStateOf(false) }
    var details by remember { mutableStateOf(false) }
    var room by remember { mutableStateOf(false) }
    var share by remember { mutableStateOf(false) }
    val song = s.current
    val canvas = rememberCanvasUrl(song, settings.playerBackgroundStyle == "canvas" && settings.spotifyCanvasEnabled && LocalCanvasActive.current && page == PlayerPage.NOW_PLAYING, settings.spotifySpDc)
    val toggle: (PlayerPage) -> Unit = { page = if (page == it) PlayerPage.NOW_PLAYING else it }
    val goSettings: (String) -> Unit = { category -> onClose(); Nav.go(Screen.SettingsPage(category)) }

    PlayerArtworkTheme(song, settings.playerBackgroundStyle, glass) {
        BoxWithConstraints(Modifier.fillMaxSize().onPreviewKeyEvent {
            if (it.type == KeyEventType.KeyDown && it.key == Key.Escape) {
                if (page != PlayerPage.NOW_PLAYING) page = PlayerPage.NOW_PLAYING else onClose()
                true
            } else false
        }) {
            val wide = !compact && maxWidth >= 1000.dp
            val short = maxHeight < 620.dp
            val deck: @Composable () -> Unit = {
                Column(Modifier.fillMaxWidth()) {
                    SeekBar(s, !guest, Modifier.fillMaxWidth(), expanded = true)
                    Spacer(Modifier.height(if (short) 4.dp else 12.dp))
                    AndroidTransport(s, guest, glass, small = short && page != PlayerPage.NOW_PLAYING)
                }
            }
            val modes: @Composable () -> Unit = {
                PlayerModeRow(s, guest, page, glass, onLyrics = { toggle(PlayerPage.LYRICS) }, onQueue = { toggle(PlayerPage.QUEUE) },
                    onOutput = { output = true }, onMenu = { menu = true }, menu = {
                        song?.let { current ->
                            SongMenu(current, menu, { menu = false }) { close ->
                                HorizontalDivider()
                                MenuItem("Listen Together", Icons.Default.Groups) { room = true; close() }
                                MenuItem("Audio output", Icons.Default.Speaker) { output = true; close() }
                                MenuItem("Details", Icons.Default.Info) { details = true; close() }
                                MenuItem("Configure music sources", Icons.Default.Settings) { close(); goSettings("SOURCES") }
                                MenuItem("Playback settings", Icons.Default.Settings) { close(); goSettings("PLAYBACK") }
                            }
                        }
                    })
            }
            Column(Modifier.fillMaxSize()) {
                Row(Modifier.fillMaxWidth().heightIn(min = 80.dp).padding(horizontal = if (compact) 8.dp else 24.dp), verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClose, Modifier.size(48.dp)) { Icon(Icons.Default.ExpandMore, "Close player") }
                    Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                        Text("Now Playing", style = MaterialTheme.typography.titleMedium)
                        Text(s.queueTitle ?: "Your queue", style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    FullscreenButton(fullscreen, onToggleFullscreen)
                }
                s.error?.let { error ->
                    Row(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.errorContainer).padding(start = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(error, Modifier.weight(1f), color = MaterialTheme.colorScheme.onErrorContainer, maxLines = 2)
                        TextButton(Player::clearError) { Text("Dismiss") }
                    }
                }
                if (guest) Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) { GuestBadge() }
                BoxWithConstraints(Modifier.weight(1f).fillMaxWidth()) {
                    val viewportHeight = maxHeight
                    if (page == PlayerPage.NOW_PLAYING || wide) {
                        Row(Modifier.fillMaxSize(), horizontalArrangement = Arrangement.Center) {
                            VScrollBox(Modifier.widthIn(max = 560.dp).weight(1f, fill = false).fillMaxHeight(), contentAlignment = Alignment.TopCenter) {
                                BoxWithConstraints(Modifier.fillMaxWidth()) {
                                val artSize = minOf(456.dp, maxWidth - 48.dp,
                                    (viewportHeight - if (glass) 420.dp else 364.dp).coerceAtLeast(180.dp)).coerceAtLeast(1.dp)
                                Column(Modifier.widthIn(max = 536.dp).fillMaxWidth().padding(horizontal = 24.dp, vertical = if (short) 4.dp else 16.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                                    PlayerCover(song, canvas, s.isPlaying && !s.isBuffering, glass, Modifier.size(artSize))
                                    Spacer(Modifier.height(if (glass) 0.dp else if (short) 16.dp else 28.dp))
                                    PlayerTitle(song, glass, onShare = { share = true })
                                    if (glass && settings.showLyricsPreview) PlayerLyricPreview(s) { page = PlayerPage.LYRICS }
                                    Spacer(Modifier.height(if (short) 8.dp else 20.dp))
                                    deck()
                                    if (!glass && settings.showLyricsPreview) PlayerLyricPreview(s) { page = PlayerPage.LYRICS }
                                    Spacer(Modifier.height(if (short) 12.dp else 24.dp))
                                    if (glass) HeroVolume(s)
                                    modes()
                                }
                                }
                            }
                            if (wide && page != PlayerPage.NOW_PLAYING) {
                                Column(Modifier.weight(1f).fillMaxHeight().widthIn(max = 640.dp).padding(start = 16.dp, end = 24.dp, bottom = 16.dp)) {
                                    PlayerPanelHeading(page) { page = PlayerPage.NOW_PLAYING }
                                    if (page == PlayerPage.LYRICS) LyricsPanel(Modifier.weight(1f)) else QueuePanel(Modifier.weight(1f), compact = true)
                                }
                            }
                        }
                    } else {
                        Column(Modifier.fillMaxSize()) {
                            Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                Thumb(song?.thumbnail, 56.dp, RoundedCornerShape(8.dp), Modifier.clickable(onClickLabel = "Now playing", role = SemanticRole.Button) { page = PlayerPage.NOW_PLAYING }.semantics { contentDescription = "Now playing" })
                                Column(Modifier.weight(1f)) {
                                    Text(song?.title ?: "Nothing playing", fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    Text(song?.artistText.orEmpty(), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                }
                            }
                            PlayerPanelHeading(page) { page = PlayerPage.NOW_PLAYING }
                            if (page == PlayerPage.LYRICS) LyricsPanel(Modifier.weight(1f), compact = true) else QueuePanel(Modifier.weight(1f), compact = true)
                            VScrollBox(Modifier.fillMaxWidth().heightIn(max = (viewportHeight * 0.48f).coerceAtMost(260.dp))) {
                                Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 4.dp)) { deck(); modes() }
                            }
                        }
                    }
                }
            }
        }
        if (output) AudioOutputDialog(Player::audioOutputs, Player::selectAudioOutputDevice, { output = false })
        if (details) PlayerDetails(s, { details = false }, { details = false; goSettings("SOURCES") })
        if (share && song != null) PlayerShareDialog(song) { share = false }
        if (room) AlertDialog(onDismissRequest = { room = false }, modifier = Modifier.widthIn(max = 640.dp).onPreviewKeyEvent {
            if (it.key == Key.Escape && it.type == KeyEventType.KeyDown) { room = false; true } else false
        }, title = { Text("Listen Together") }, text = { Box(Modifier.fillMaxWidth().heightIn(max = 460.dp)) { TogetherScreen() } },
            confirmButton = { TextButton({ room = false }) { Text("Close") } })
    }
}

/** Sleeve-derived colour, not invented artwork. Low-opacity blur leaves a bounded readable content plane. */
@Composable
private fun PlayerArtworkTheme(song: Song?, style: String, glass: Boolean, content: @Composable () -> Unit) {
    val original = MaterialTheme.colorScheme
    val dark = glass || original.background.luminance() < 0.5f
    val artBackground = style != "theme"
    var seed by remember(song?.thumbnail) { mutableStateOf<Color?>(null) }
    val base = if (artBackground && seed != null) {
        val hsv = rgbToHsv(seed!!.red, seed!!.green, seed!!.blue)
        Color.hsv(hsv[0], if (dark) hsv[1].coerceAtLeast(0.8f) else hsv[1] * 0.14f, if (dark) 0.58f else 0.98f)
    } else if (glass) Color(0xFF151517) else original.background
    val foreground = if (dark) Color.White else Color(0xFF17171B)
    val colors = if (!artBackground && !glass) original else original.copy(
        background = base, surface = base, onBackground = foreground, onSurface = foreground,
        primary = foreground, onPrimary = if (dark) Color(0xFF17171B) else Color.White,
        onSurfaceVariant = foreground.copy(alpha = 0.82f),
        surfaceContainerLow = base, surfaceContainer = base, surfaceContainerHigh = base,
        surfaceVariant = base, outline = foreground.copy(alpha = 0.5f), outlineVariant = foreground.copy(alpha = 0.25f),
        primaryContainer = foreground.copy(alpha = 0.15f), onPrimaryContainer = foreground,
    )
    MaterialTheme(colorScheme = colors) {
        Surface(Modifier.fillMaxSize(), color = base) {
            Box(Modifier.fillMaxSize()) {
                if (artBackground && song?.thumbnail != null) {
                    AsyncImage(hiRes(song.thumbnail, 160), null,
                        Modifier.fillMaxSize().blur(80.dp).graphicsLayer { alpha = if (style == "blur" || style == "canvas") 0.16f else 0f; scaleX = 1.2f; scaleY = 1.2f },
                        contentScale = ContentScale.Crop, onSuccess = { result -> seed = artworkBitmap(result.result.image)?.let(::extractSeed) })
                    if (style == "gradient") Box(Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(base, if (dark) Color(0xFF151517) else original.background))))
                    if (dark) Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.25f)))
                }
                CompositionLocalProvider(LocalContentColor provides colors.onSurface, content = content)
            }
        }
    }
}

@Composable
private fun PlayerCover(song: Song?, canvas: String?, playing: Boolean, glass: Boolean, modifier: Modifier) {
    var ready by remember(song?.id, canvas) { mutableStateOf(false) }
    var failed by remember(song?.id, canvas) { mutableStateOf(false) }
    BoxWithConstraints(modifier.clip(if (glass) RectangleShape else RoundedCornerShape(8.dp)).then(if (glass) Modifier.graphicsLayer {
        compositingStrategy = CompositingStrategy.Offscreen
    }.drawWithContent {
        drawContent()
        drawRect(Brush.verticalGradient(0f to Color.Black, 0.65f to Color.Black, 1f to Color.Transparent), blendMode = BlendMode.DstIn)
    } else Modifier)) {
        Thumb(song?.thumbnail, maxWidth, if (glass) RectangleShape else RoundedCornerShape(8.dp), Modifier.semantics { contentDescription = "Now playing artwork" })
        if (canvas != null && !failed && LocalCanvasActive.current) key(song?.id, canvas) {
            CanvasVideo(canvas, playing, Modifier.fillMaxSize().graphicsLayer { alpha = if (ready) 1f else 0f }.semantics {
                if (ready) contentDescription = "Spotify Canvas for ${song?.title.orEmpty()}"
            }, onReady = { ready = it }, onError = { failed = true; ready = false })
        }
    }
}

@Composable
private fun PlayerTitle(song: Song?, glass: Boolean, onShare: () -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Column(Modifier.weight(1f)) {
            Text(song?.title ?: "Nothing playing", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold, maxLines = 2, overflow = TextOverflow.Ellipsis)
            if (!song?.artistText.isNullOrBlank()) Text(song!!.artistText, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        if (song != null) {
            val ink = MaterialTheme.colorScheme.onPrimary
            val fill = MaterialTheme.colorScheme.primary
            Row(horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                Surface(shape = RoundedCornerShape(topStart = 24.dp, bottomStart = 24.dp, topEnd = 3.dp, bottomEnd = 3.dp), color = if (glass) fill.copy(alpha = 0.14f) else fill) {
                    IconButton(onShare, Modifier.size(48.dp)) { Icon(Icons.Default.Share, "Share song", tint = if (glass) fill else ink) }
                }
                Surface(shape = RoundedCornerShape(topStart = 3.dp, bottomStart = 3.dp, topEnd = 24.dp, bottomEnd = 24.dp), color = if (glass) fill.copy(alpha = 0.14f) else fill) {
                    LikeButton(song, tint = if (glass) fill else ink)
                }
            }
        }
    }
}

/** Native Slider keeps arrows, Home/End, focus and drag semantics; only its track and thumb change. */
@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
internal fun PlayerProgressSlider(value: Float, onValueChange: (Float) -> Unit, onValueChangeFinished: () -> Unit, enabled: Boolean, glass: Boolean) {
    val colors = SliderDefaults.colors(
        thumbColor = MaterialTheme.colorScheme.primary,
        activeTrackColor = MaterialTheme.colorScheme.primary,
        inactiveTrackColor = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.32f),
    )
    Slider(value, onValueChange, Modifier.fillMaxWidth().height(48.dp).semantics { contentDescription = "Playback position" }, enabled = enabled,
        onValueChangeFinished = onValueChangeFinished, colors = colors,
        thumb = { Box(Modifier.size(if (glass) 5.dp else 4.dp, if (glass) 16.dp else 38.dp).clip(RoundedCornerShape(2.dp)).background(if (enabled) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.38f))) },
        track = { state -> SliderDefaults.Track(sliderState = state, modifier = Modifier.height(if (glass) 5.dp else 14.dp), enabled = enabled,
            colors = colors, thumbTrackGapSize = if (glass) 0.dp else 4.dp, trackInsideCornerSize = 2.dp) })
}

@Composable
private fun AndroidTransport(s: PlayerState, guest: Boolean, glass: Boolean, small: Boolean) {
    val size = if (small) 48.dp else 64.dp
    val foreground = MaterialTheme.colorScheme.onSurface
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(if (small) 8.dp else 10.dp)) {
        Surface(shape = CircleShape, color = if (glass) Color.Transparent else foreground.copy(alpha = 0.16f)) {
            IconButton(Player::previous, Modifier.size(size), enabled = !guest && s.current != null) { Icon(Icons.Default.SkipPrevious, "Previous", Modifier.size(if (glass) 36.dp else 28.dp)) }
        }
        Button(Player::playPause, Modifier.weight(1f).height(size), enabled = !guest && s.current != null, shape = CircleShape,
            colors = ButtonDefaults.buttonColors(containerColor = if (glass) Color.Transparent else MaterialTheme.colorScheme.primary,
                contentColor = if (glass) foreground else MaterialTheme.colorScheme.onPrimary), contentPadding = PaddingValues(horizontal = 16.dp)) {
            if (s.isBuffering) CircularProgressIndicator(Modifier.size(28.dp), strokeWidth = 2.dp, color = LocalContentColor.current)
            else Icon(if (s.isPlaying) Icons.Default.Pause else Icons.Default.PlayArrow, if (s.isPlaying) "Pause" else "Play", Modifier.size(if (glass) 48.dp else 30.dp))
            if (!glass) { Spacer(Modifier.width(8.dp)); Text(if (s.isPlaying) "Pause" else "Play", style = MaterialTheme.typography.titleMedium) }
        }
        Surface(shape = CircleShape, color = if (glass) Color.Transparent else foreground.copy(alpha = 0.16f)) {
            IconButton({ Player.next() }, Modifier.size(size), enabled = !guest && s.hasNext) { Icon(Icons.Default.SkipNext, "Next", Modifier.size(if (glass) 36.dp else 28.dp)) }
        }
    }
}

@Composable
private fun PlayerModeRow(s: PlayerState, guest: Boolean, page: PlayerPage, glass: Boolean, onLyrics: () -> Unit, onQueue: () -> Unit, onOutput: () -> Unit, onMenu: () -> Unit, menu: @Composable () -> Unit) {
    val foreground = MaterialTheme.colorScheme.onSurface
    val segment = Modifier.size(48.dp).border(BorderStroke(1.dp, foreground.copy(alpha = 0.3f)), RoundedCornerShape(4.dp))
    val selected: @Composable (Boolean) -> Color = { if (it) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant }
    Column(Modifier.fillMaxWidth()) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
            if (glass) {
                IconButton(onLyrics, Modifier.size(48.dp)) { Icon(Icons.Default.Lyrics, "Lyrics", tint = selected(page == PlayerPage.LYRICS)) }
                IconButton(onOutput, Modifier.size(48.dp)) { Icon(outputIcon(s), "Audio output: ${s.audioOutput.name}") }
                IconButton(onQueue, Modifier.size(48.dp)) { Icon(Icons.AutoMirrored.Filled.QueueMusic, "Queue", tint = selected(page == PlayerPage.QUEUE)) }
            } else FlowRow(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(4.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                IconButton(onQueue, segment) { Icon(Icons.AutoMirrored.Filled.QueueMusic, "Queue", tint = selected(page == PlayerPage.QUEUE)) }
                Box(segment) { SleepTimerButton(s, guest, showRemaining = false) }
                IconButton(Player::toggleShuffle, segment, enabled = !guest) { Icon(Icons.Default.Shuffle, "Shuffle", tint = selected(s.shuffle)) }
                IconButton(onLyrics, segment) { Icon(Icons.Default.Lyrics, "Lyrics", tint = selected(page == PlayerPage.LYRICS)) }
                IconButton(Player::cycleRepeat, segment, enabled = !guest) { Icon(if (s.repeat == RepeatMode.ONE) Icons.Default.RepeatOne else Icons.Default.Repeat, "Repeat: ${s.repeat.name.lowercase()}", tint = selected(s.repeat != RepeatMode.OFF)) }
            }
            Box {
                Surface(shape = CircleShape, color = if (glass) foreground.copy(alpha = 0.14f) else MaterialTheme.colorScheme.primary) {
                    IconButton(onMenu, Modifier.size(48.dp), enabled = s.current != null) { Icon(if (glass) Icons.Default.MoreHoriz else Icons.Default.MoreVert, "More options", tint = if (glass) foreground else MaterialTheme.colorScheme.onPrimary) }
                }
                menu()
            }
        }
        if (glass) Text(s.audioOutput.name, Modifier.fillMaxWidth().padding(top = 6.dp), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = androidx.compose.ui.text.style.TextAlign.Center, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
private fun HeroVolume(s: PlayerState) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        IconButton(Player::toggleMute, Modifier.size(48.dp)) { Icon(if (s.muted || s.volume == 0) Icons.AutoMirrored.Filled.VolumeOff else Icons.AutoMirrored.Filled.VolumeUp, if (s.muted) "Unmute" else "Mute") }
        Slider(if (s.muted) 0f else s.volume / 100f, { Player.setVolume((it * 100).toInt()) }, Modifier.weight(1f).semantics { contentDescription = "Playback volume" })
        IconButton({ Player.setVolume((s.volume + 5).coerceAtMost(100)) }, Modifier.size(48.dp)) { Icon(Icons.AutoMirrored.Filled.VolumeUp, "Volume up") }
    }
}

private fun outputIcon(s: PlayerState) = if (listOf("headphone", "headset", "earbud").any { s.audioOutput.name.contains(it, ignoreCase = true) }) Icons.Default.Headphones else Icons.Default.Speaker

@Composable
private fun PlayerPanelHeading(page: PlayerPage, onClose: () -> Unit) {
    Row(Modifier.fillMaxWidth().padding(start = 20.dp, end = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(if (page == PlayerPage.LYRICS) "Lyrics" else "Up next", Modifier.weight(1f), style = MaterialTheme.typography.titleLarge)
        IconButton(onClose, Modifier.size(48.dp)) { Icon(Icons.Default.Close, "Now playing") }
    }
}

@Composable
private fun PlayerLyricPreview(s: PlayerState, onOpen: () -> Unit) {
    val settings by Stores.settings.state.collectAsState()
    val library by Stores.library.state.collectAsState()
    val song = s.current ?: return
    val lyrics by produceState<Lyrics?>(null, song.id, settings.lyricsProviders, settings.offlineMode) {
        value = null
        value = try { withContext(Dispatchers.IO) { LyricsRepository.get(song, settings.lyricsProviders, settings.offlineMode) } }
        catch (cancelled: CancellationException) { throw cancelled }
        catch (_: Exception) { null }
    }
    val ly = lyrics?.takeIf { it.synced } ?: return
    val offset = library.lyricsOffsets[song.id]?.coerceIn(-9999, 9999) ?: 0L
    val line = ly.lines.getOrNull(ly.currentIndex((lyricPlayhead(s) + offset).coerceAtLeast(0)))?.text?.takeIf { it.isNotBlank() } ?: return
    val rtl = isRtlLyric(line)
    CompositionLocalProvider(LocalLayoutDirection provides if (rtl) LayoutDirection.Rtl else LayoutDirection.Ltr) {
        Row(Modifier.fillMaxWidth().heightIn(min = 44.dp).clip(RoundedCornerShape(8.dp)).clickable(onClickLabel = "Open lyrics", role = SemanticRole.Button, onClick = onOpen)
            .semantics { contentDescription = "Lyric preview" }.padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Icon(Icons.Default.Lyrics, null, Modifier.size(18.dp))
            Text(line, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium.copy(textDirection = TextDirection.Content), maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

@Composable
private fun PlayerDetails(s: PlayerState, onDismiss: () -> Unit, onSources: () -> Unit) {
    AlertDialog(onDismissRequest = onDismiss, modifier = Modifier.widthIn(max = 560.dp).onPreviewKeyEvent {
        if (it.key == Key.Escape && it.type == KeyEventType.KeyDown) { onDismiss(); true } else false
    }, title = { Text("Details") }, text = {
        VScrollBox(Modifier.fillMaxWidth().heightIn(max = 420.dp)) {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                s.current?.let { song ->
                    Text(song.title, fontWeight = FontWeight.Bold)
                    if (song.artistText.isNotBlank()) Text(song.artistText)
                    song.album?.let { Text("Album: $it") }
                    Text("Duration: ${formatTime(s.durationMs)}")
                    Text("Track ID: ${song.id}")
                    DownloadButton(song)
                }
                HorizontalDivider()
                Text("Source: ${s.audioQuality?.source ?: s.addonSource ?: "Not available"}")
                AudioQualityButton(s)
                TextButton(onSources, Modifier.heightIn(min = 44.dp)) { Text("Configure music sources") }
            }
        }
    }, confirmButton = { TextButton(onDismiss) { Text("Close") } })
}

@Composable
private fun PlayerShareDialog(song: Song, onDismiss: () -> Unit) {
    val clipboard = LocalClipboardManager.current
    val link = song.id.takeIf { it.matches(Regex("[A-Za-z0-9_-]{11}")) }?.let { "https://music.youtube.com/watch?v=$it" }
    var copied by remember { mutableStateOf(false) }
    AlertDialog(onDismissRequest = onDismiss, modifier = Modifier.onPreviewKeyEvent {
        if (it.key == Key.Escape && it.type == KeyEventType.KeyDown) { onDismiss(); true } else false
    }, title = { Text("Share song") }, text = {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) { Text(song.title, fontWeight = FontWeight.Bold); Text(song.artistText); link?.let { Text(it) }; if (copied) Text("Copied") }
    }, confirmButton = { TextButton({ clipboard.setText(AnnotatedString(link ?: "${song.title}\n${song.artistText}")); copied = true }) { Icon(Icons.Default.ContentCopy, null); Spacer(Modifier.width(8.dp)); Text(if (link != null) "Copy link" else "Copy song") } },
        dismissButton = { TextButton(onDismiss) { Text("Close") } })
}

/** Glass mini-player follows Android's sleeve/title/play/next row, with a separate title action. */
@Composable
internal fun AndroidCompactPlayer(onOpenFull: () -> Unit) {
    val s by Player.state.collectAsState()
    val song = s.current ?: return
    val together by ListenTogether.state.collectAsState()
    val guest = together.role == Role.GUEST
    Surface(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp), shape = RoundedCornerShape(32.dp), color = MaterialTheme.colorScheme.surfaceContainerHigh, border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)) {
        Column {
            Row(Modifier.fillMaxWidth().heightIn(min = 64.dp).padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Row(Modifier.weight(1f).clip(RoundedCornerShape(24.dp)).clickable(onClickLabel = "Open player", role = SemanticRole.Button, onClick = onOpenFull).semantics { contentDescription = "Open player" }.padding(6.dp),
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Thumb(song.thumbnail, 44.dp, RoundedCornerShape(8.dp))
                    Column(Modifier.weight(1f)) {
                        Text(song.title, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(song.artistText, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
                IconButton(Player::playPause, Modifier.size(48.dp), enabled = !guest) {
                    if (s.isBuffering) CircularProgressIndicator(Modifier.size(24.dp), strokeWidth = 2.dp)
                    else Icon(if (s.isPlaying) Icons.Default.Pause else Icons.Default.PlayArrow, if (s.isPlaying) "Pause" else "Play", Modifier.size(28.dp))
                }
                IconButton({ Player.next() }, Modifier.size(48.dp), enabled = !guest && s.hasNext) { Icon(Icons.Default.SkipNext, "Next", Modifier.size(28.dp)) }
            }
            androidx.compose.material3.LinearProgressIndicator(progress = { (s.positionMs.toFloat() / s.durationMs.coerceAtLeast(1)).coerceIn(0f, 1f) },
                modifier = Modifier.fillMaxWidth().height(2.dp).semantics { contentDescription = "Playback progress" })
        }
    }
}
