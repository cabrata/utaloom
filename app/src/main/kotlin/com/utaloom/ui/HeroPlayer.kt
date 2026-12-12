package com.utaloom.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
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
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.OpenInFull
import androidx.compose.material.icons.filled.CloseFullscreen
import androidx.compose.material.icons.filled.Groups
import androidx.compose.material.icons.filled.Headphones
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Lyrics
import androidx.compose.material.icons.filled.MoreHoriz
import androidx.compose.material.icons.filled.MoreVert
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
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.Role as SemanticRole
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.clickable
import com.utaloom.data.Song
import com.utaloom.data.Stores
import com.utaloom.lyrics.LyricsRepository
import com.utaloom.platform.CanvasVideo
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
internal fun AndroidFullPlayer(onClose: () -> Unit, fullscreen: Boolean, onToggleFullscreen: () -> Unit, compact: Boolean, pageState: MutableState<PlayerPage>) {
    val s = playerControls()
    val settings by Stores.settings.state.collectAsState()
    val together by ListenTogether.state.collectAsState()
    val guest = together.role == Role.GUEST
    val glass = isUtaloomGlass
    var page by pageState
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
        var focusLyrics by remember(page) { mutableStateOf(false) }
        BoxWithConstraints(Modifier.fillMaxSize().onPreviewKeyEvent {
            if (it.type == KeyEventType.KeyDown && it.key == Key.Escape) {
                if (page != PlayerPage.NOW_PLAYING) page = PlayerPage.NOW_PLAYING else onClose()
                true
            } else false
        }) {
            val landscape = maxWidth > maxHeight && maxWidth >= 560.dp
            val narrowHeader = compact || maxWidth < 720.dp
            val showFocusedTitle = maxWidth >= 660.dp
            val short = maxHeight < if (landscape) 620.dp else 680.dp
            val tight = maxHeight < 520.dp
            val spacious = landscape && maxWidth >= 1200.dp && maxHeight >= 720.dp
            val smallTransport = tight || (short && !landscape)
            val showPreview = settings.showLyricsPreview && (if (landscape) maxHeight >= 550.dp else maxHeight >= 690.dp)
            val showVolume = (landscape && maxHeight >= 440.dp) || (glass && !landscape && maxHeight >= 720.dp)
            val controlWidth = (maxWidth * 0.43f).coerceIn(540.dp, 864.dp)
            val deck: @Composable () -> Unit = {
                Column(Modifier.fillMaxWidth()) {
                    SeekBar(!guest, Modifier.fillMaxWidth(), expanded = true)
                    Spacer(Modifier.height(if (short) 4.dp else if (glass) 8.dp else 12.dp))
                    AndroidTransport(s, guest, glass, small = smallTransport, spacious = spacious)
                }
            }
            val modes: @Composable () -> Unit = {
                PlayerModeRow(s, guest, page, glass, glass && landscape, onLyrics = { toggle(PlayerPage.LYRICS) }, onQueue = { toggle(PlayerPage.QUEUE) },
                    onMenu = { menu = true }, menu = {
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
            val controls: @Composable () -> Unit = {
                PlayerTitle(song, glass, onShare = { share = true }, singleLine = tight || (!landscape && short), spacious = spacious)
                if (glass && showPreview) PreviewSlot(page) { page = PlayerPage.LYRICS }
                Spacer(Modifier.height(if (tight) 2.dp else if (short || glass) 8.dp else 16.dp))
                deck()
                if (!glass && showPreview) PreviewSlot(page) { page = PlayerPage.LYRICS }
                Spacer(Modifier.height(if (tight) 4.dp else if (short) 10.dp else if (glass) 14.dp else 20.dp))
                if (showVolume) HeroVolume(s) { output = true }
                if (showVolume && glass && !short) Spacer(Modifier.height(10.dp))
                modes()
            }
            val cover: @Composable (Modifier) -> Unit = { modifier ->
                PlayerCover(song, canvas, s.isPlaying && !s.isBuffering, glass, landscape, modifier,
                    Modifier.sleeveGestures(song?.id, guest, s.hasNext) { page = PlayerPage.LYRICS })
            }
            val panel: @Composable (PlayerPage) -> Unit = { current ->
                Column(Modifier.fillMaxSize()) {
                    PlayerPanelHeading(current, focusLyrics, onFocus = { focusLyrics = !focusLyrics }) { page = PlayerPage.NOW_PLAYING }
                    if (current == PlayerPage.LYRICS) LyricsPanel(Modifier.weight(1f), compact = !landscape && !focusLyrics)
                    else QueuePanel(Modifier.weight(1f), compact = true)
                }
            }
            Column(Modifier.fillMaxSize()) {
                Row(Modifier.fillMaxWidth().heightIn(min = if (tight) 48.dp else if (short) 56.dp else if (glass) 64.dp else 76.dp)
                    .padding(horizontal = if (narrowHeader) 8.dp else 24.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    if (glass) {
                        GlassPlayerButton(Icons.Default.ExpandMore, "Close player", diameter = 44.dp, iconSize = 28.dp, onClick = onClose)
                    } else {
                        val closeInteraction = rememberControlInteraction()
                        IconButton(onClose, Modifier.size(48.dp).desktopControl(closeInteraction), interactionSource = closeInteraction) {
                            Icon(Icons.Default.ExpandMore, "Close player")
                        }
                    }
                    Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                        Text("Now Playing", style = MaterialTheme.typography.titleMedium)
                        Text(s.queueTitle ?: "Your queue", style = if (tight) MaterialTheme.typography.bodySmall else if (glass) MaterialTheme.typography.bodyMedium else MaterialTheme.typography.bodyLarge,
                            color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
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
                    if (focusLyrics && page == PlayerPage.LYRICS) {
                        Column(Modifier.align(Alignment.Center).widthIn(max = 960.dp).fillMaxSize()) {
                            Box(Modifier.weight(1f)) { panel(page) }
                            Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                                if (showFocusedTitle) Box(Modifier.weight(1f)) { PlayerIdentity(song, singleLine = true) }
                                Box(Modifier.widthIn(max = 340.dp).weight(1f)) { AndroidTransport(s, guest, glass, small = true) }
                            }
                        }
                    } else if (landscape) {
                        // The same slot shows art, lyrics or queue. Never push the controls below the fold
                        // or rebuild the seek bar when the listener changes pages.
                        val inset = (maxWidth * 0.038f).coerceIn(12.dp, 64.dp)
                        val gap = (maxWidth * 0.045f).coerceIn(16.dp, 72.dp)
                        val side = if (maxWidth < 720.dp) 12.dp else inset
                        val width = minOf(maxWidth - side * 2, minOf(maxHeight, controlWidth + 64.dp) + controlWidth + gap)
                        val right = ((width - gap) * 0.5f).coerceIn(316.dp, controlWidth)
                        val sleeveHeight = minOf(maxHeight, width - gap - right + if (glass) 90.dp else 0.dp)
                        Row(Modifier.align(Alignment.Center).width(width).fillMaxHeight().padding(vertical = if (tight) 4.dp else 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(gap)) {
                            Column(Modifier.weight(1f).height(if (glass) sleeveHeight else viewportHeight),
                                horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                                Crossfade(page, Modifier.weight(1f).fillMaxWidth(), animationSpec = tween(if (glass) 0 else 145), label = "Player page") { current ->
                                    if (current == PlayerPage.NOW_PLAYING) {
                                        BoxWithConstraints(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                                            cover(Modifier.size(minOf(maxWidth, maxHeight)))
                                        }
                                    } else panel(current)
                                }
                                if (glass) GlassPlayerActions(page, s, onOutput = { output = true }, onToggle = toggle)
                            }
                            VScrollBox(Modifier.width(right).fillMaxHeight(), contentAlignment = Alignment.Center) {
                                // Let the controls sit on the artwork as in Android's landscape player.
                                Column(Modifier.fillMaxWidth()) { controls() }
                            }
                        }
                    } else if (page == PlayerPage.NOW_PLAYING) {
                        VScrollBox(Modifier.align(Alignment.Center).widthIn(max = 560.dp).fillMaxSize(), contentAlignment = Alignment.Center) {
                            PortraitPlayer(viewportHeight, short, glass,
                                cover = { cover(Modifier.fillMaxSize()) }, controls = controls)
                        }
                    } else {
                        Column(Modifier.align(Alignment.Center).widthIn(max = 680.dp).fillMaxSize()) {
                            Box(Modifier.weight(1f)) { panel(page) }
                            Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 6.dp)) {
                                if (!short) Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                    Thumb(song?.thumbnail, 52.dp, RoundedCornerShape(6.dp))
                                    Box(Modifier.weight(1f)) { PlayerIdentity(song, singleLine = true) }
                                    if (song != null) LikeButton(song)
                                }
                                if (viewportHeight >= 400.dp) deck() else AndroidTransport(s, guest, glass, small = true)
                                Spacer(Modifier.height(if (short) 4.dp else 12.dp))
                                modes()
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

/** Fit a square cover around the measured title, lyrics and controls. Very short windows can scroll. */
@Composable
private fun PortraitPlayer(
    viewport: Dp, short: Boolean, glass: Boolean,
    cover: @Composable () -> Unit, controls: @Composable () -> Unit,
) {
    val padding = if (viewport < 480.dp) 0.dp else if (short) 6.dp else 12.dp
    val gap = if (glass || viewport < 490.dp) 6.dp else if (short) 16.dp else 28.dp
    // Account for the scrollbar so the sleeve stays centred in the window.
    val gutter = scrollBarReserve
    Layout(
        content = { Box { cover() }; Column(Modifier.fillMaxWidth()) { controls() } },
        modifier = Modifier.fillMaxWidth().padding(start = 24.dp, end = 24.dp - gutter, top = padding, bottom = padding),
    ) { children, constraints ->
        val deck = children[1].measure(constraints.copy(minHeight = 0))
        val spacing = gap.roundToPx()
        val available = (viewport - padding * 2).roundToPx() - deck.height - spacing
        val size = minOf(constraints.maxWidth, available.coerceIn(180.dp.roundToPx(), 456.dp.roundToPx()))
        val art = children[0].measure(Constraints.fixed(size, size))
        layout(constraints.maxWidth, size + spacing + deck.height) {
            art.placeRelative((constraints.maxWidth - size) / 2, 0)
            deck.placeRelative(0, size + spacing)
        }
    }
}

/** Use the same high-contrast sleeve colors for the expanded and fullscreen players. */
@Composable
private fun PlayerArtworkTheme(song: Song?, style: String, glass: Boolean, content: @Composable () -> Unit) {
    val original = MaterialTheme.colorScheme
    val artBackground = style != "theme"
    val art = LocalPlayerBackdrop.current ?: rememberPlayerBackdrop(song?.thumbnail, Stores.settings.value.offlineMode)
    if (glass) return GlassPlayerSurface(art, style, content)
    val seed = art.seed
    val dark = (artBackground && art.image != null) || original.background.luminance() < 0.5f
    val base = if (artBackground && seed != null) {
        val hsv = rgbToHsv(seed.red, seed.green, seed.blue)
        val vivid = Color.hsv(hsv[0], hsv[1].coerceAtLeast(0.64f), 0.72f)
        if (vivid.luminance() > 0.19f) Color.hsv(hsv[0], hsv[1].coerceAtLeast(0.64f), 0.46f) else vivid
    } else if (artBackground && art.image != null) Color(0xFF27272B) else original.background
    val foreground = if (dark) Color.White else Color(0xFF17171B)
    val colors = if (!artBackground) original else original.copy(
        background = base, surface = base, onBackground = foreground, onSurface = foreground,
        primary = foreground, onPrimary = if (dark) Color(0xFF17171B) else Color.White,
        onSurfaceVariant = foreground.copy(alpha = 0.82f),
        surfaceContainerLow = base, surfaceContainer = base,
        surfaceContainerHigh = androidx.compose.ui.graphics.lerp(base, foreground, 0.09f),
        surfaceVariant = base, outline = foreground.copy(alpha = 0.5f), outlineVariant = foreground.copy(alpha = 0.25f),
        primaryContainer = foreground.copy(alpha = 0.15f), onPrimaryContainer = foreground,
    )
    MaterialTheme(colorScheme = colors) {
        Surface(Modifier.fillMaxSize(), color = base) {
            Box(Modifier.fillMaxSize()) {
                if (artBackground && art.image != null) {
                    if (style != "gradient") art.draw(Modifier.matchParentSize(), 0.33f)
                    val shade = if (dark) Color.Black else Color.White
                    val endShade = if (style == "gradient") 0.72f else 0.28f
                    Box(Modifier.matchParentSize().background(Brush.verticalGradient(
                        listOf(shade.copy(alpha = 0.08f), shade.copy(alpha = endShade)))))
                }
                CompositionLocalProvider(LocalContentColor provides colors.onSurface, content = content)
            }
        }
    }
}

@Composable
private fun PlayerCover(song: Song?, canvas: String?, playing: Boolean, glass: Boolean, landscape: Boolean, modifier: Modifier, gestures: Modifier) {
    var ready by remember(song?.id, canvas) { mutableStateOf(false) }
    var failed by remember(song?.id, canvas) { mutableStateOf(false) }
    val shape = if (glass) glassShape(if (landscape) 26.dp else 22.dp) else RoundedCornerShape(8.dp)
    val record = glass && song?.thumbnail.isNullOrBlank()
    // Only the sleeve scales when paused. Its layout slot and the action row never jump.
    val sleeve = if (glass && landscape) {
        val scale = animateFloatAsState(if (playing) 1f else 0.955f, tween(280), label = "Paused sleeve")
        Modifier.graphicsLayer { scaleX = scale.value; scaleY = scale.value }
    } else Modifier
    BoxWithConstraints(modifier.then(sleeve).clip(shape).then(gestures).then(if (glass && !landscape && !record) Modifier.graphicsLayer {
        compositingStrategy = CompositingStrategy.Offscreen
    }.drawWithContent {
        drawContent()
        drawRect(Brush.verticalGradient(
            0.65f to Color.Black, 0.73f to Color.Black.copy(alpha = 0.94f),
            0.825f to Color.Black.copy(alpha = 0.50f), 0.92f to Color.Black.copy(alpha = 0.06f),
            1f to Color.Transparent,
        ), blendMode = BlendMode.DstIn)
    } else Modifier)) {
        val artwork = Modifier.semantics { contentDescription = "Now playing artwork" }
        if (record) RecordPlaceholder(artwork.fillMaxSize())
        else Thumb(song?.thumbnail, maxWidth, shape, artwork)
        if (canvas != null && !failed && LocalCanvasActive.current) key(song?.id, canvas) {
            CanvasVideo(canvas, playing, Modifier.fillMaxSize().graphicsLayer { alpha = if (ready) 1f else 0f }.semantics {
                if (ready) contentDescription = "Spotify Canvas for ${song?.title.orEmpty()}"
            }, onReady = { ready = it }, onError = { failed = true; ready = false })
        }
    }
}

/** Local recordings without a sleeve still get a distinct artwork target for swiping or opening lyrics. */
@Composable
private fun RecordPlaceholder(modifier: Modifier) {
    val label = MaterialTheme.colorScheme.primary
    val hole = MaterialTheme.colorScheme.background
    val sheen = remember {
        val base = Color(0xFF151519)
        val light = Color(0xFF47474E)
        Brush.sweepGradient(
            0f to base, 0.095f to light, 0.18f to base,
            0.5f to base, 0.595f to light, 0.68f to base, 1f to base,
        )
    }
    Canvas(modifier) {
        val radius = size.minDimension * 0.47f
        val line = Stroke(width = 0.75.dp.toPx())
        drawCircle(sheen, radius)
        drawCircle(Color.White.copy(alpha = 0.20f), radius, style = line)
        repeat(26) { index ->
            drawCircle(Color.White.copy(alpha = if (index % 7 == 0) 0.13f else 0.06f),
                radius * (0.94f - index * 0.021f), style = line)
        }
        drawCircle(label, radius * 0.345f)
        drawCircle(Color.Black.copy(alpha = 0.14f), radius * 0.27f, style = line)
        drawCircle(hole, radius * 0.045f)
    }
}

private fun Modifier.sleeveGestures(id: String?, guest: Boolean, hasNext: Boolean, onLyrics: () -> Unit): Modifier {
    val tap = pointerHoverIcon(PointerIcon.Hand).clickable(onClickLabel = "Open lyrics", onClick = onLyrics)
    if (guest || id == null) return tap
    return tap.pointerInput(id, hasNext) {
        var distance = 0f
        detectHorizontalDragGestures(
            onDragStart = { distance = 0f },
            onHorizontalDrag = { change, dx -> change.consume(); distance += dx },
            onDragEnd = {
                val threshold = (size.width * 0.18f).coerceIn(42.dp.toPx(), 96.dp.toPx())
                if (distance > threshold) Player.previous()
                else if (distance < -threshold && hasNext) Player.next()
            },
        )
    }
}

@Composable
private fun PlayerIdentity(song: Song?, singleLine: Boolean, spacious: Boolean = false) {
    val glass = isUtaloomGlass
    Column(Modifier.fillMaxWidth()) {
        val title = when {
            spacious -> MaterialTheme.typography.headlineLarge
            singleLine -> MaterialTheme.typography.titleLarge
            glass -> MaterialTheme.typography.headlineMedium.copy(fontSize = 26.sp, lineHeight = 30.sp)
            else -> MaterialTheme.typography.headlineSmall
        }
        Text(song?.title ?: "Nothing playing", style = title,
            fontWeight = FontWeight.Bold, maxLines = if (singleLine) 1 else 2, overflow = TextOverflow.Ellipsis)
        song?.artistText?.takeIf { it.isNotBlank() }?.let { artist ->
            val subtitle = when {
                glass && !singleLine -> MaterialTheme.typography.titleLarge.copy(fontSize = if (spacious) 22.sp else 19.sp, fontWeight = FontWeight.Medium)
                spacious -> MaterialTheme.typography.titleLarge
                else -> MaterialTheme.typography.titleMedium
            }
            Text(artist, style = subtitle, color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

@Composable
private fun PlayerTitle(song: Song?, glass: Boolean, onShare: () -> Unit, singleLine: Boolean, spacious: Boolean) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Box(Modifier.weight(1f)) { PlayerIdentity(song, singleLine, spacious) }
        if (song != null && glass) {
            GlassPlayerPair(
                first = { GlassPlayerButton(Icons.Default.Share, "Share song", iconSize = 21.dp, onClick = onShare) },
                second = { LikeButton(song) },
            )
        } else if (song != null) {
            val ink = MaterialTheme.colorScheme.onPrimary
            val fill = MaterialTheme.colorScheme.primary
            Row(horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                Surface(shape = RoundedCornerShape(topStart = 24.dp, bottomStart = 24.dp, topEnd = 3.dp, bottomEnd = 3.dp), color = fill) {
                    val interaction = rememberControlInteraction()
                    IconButton(onShare, Modifier.size(48.dp).desktopControl(interaction), interactionSource = interaction) {
                        Icon(Icons.Default.Share, "Share song", tint = ink)
                    }
                }
                Surface(shape = RoundedCornerShape(topStart = 3.dp, bottomStart = 3.dp, topEnd = 24.dp, bottomEnd = 24.dp), color = fill) {
                    LikeButton(song, tint = ink)
                }
            }
        }
    }
}

/** Native Slider keeps arrows, Home/End, focus and drag semantics; only its track and thumb change. */
@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
internal fun PlayerProgressSlider(value: Float, onValueChange: (Float) -> Unit, onValueChangeFinished: () -> Unit, enabled: Boolean, glass: Boolean, bar: Boolean = false) {
    if (glass) {
        GlassPlayerSlider(value, onValueChange, "Playback position",
            modifier = Modifier.fillMaxWidth().height(if (bar) 28.dp else 44.dp),
            enabled = enabled, onValueChangeFinished = onValueChangeFinished, accent = bar)
        return
    }
    val colors = SliderDefaults.colors(
        thumbColor = MaterialTheme.colorScheme.primary,
        activeTrackColor = MaterialTheme.colorScheme.primary,
        inactiveTrackColor = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.32f),
    )
    Slider(value, onValueChange, Modifier.fillMaxWidth().height(if (bar) 24.dp else 48.dp).semantics { contentDescription = "Playback position" }, enabled = enabled,
        onValueChangeFinished = onValueChangeFinished, colors = colors,
        thumb = { Box(Modifier.size(4.dp, 38.dp).clip(RoundedCornerShape(2.dp)).background(if (enabled) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.38f))) },
        track = { state -> SliderDefaults.Track(sliderState = state, modifier = Modifier.height(14.dp), enabled = enabled,
            colors = colors, thumbTrackGapSize = 4.dp, trackInsideCornerSize = 2.dp) })
}

@Composable
private fun AndroidTransport(s: PlayerState, guest: Boolean, glass: Boolean, small: Boolean, spacious: Boolean = false) {
    val size = if (small) 48.dp else if (spacious) 78.dp else 64.dp
    if (glass) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceEvenly) {
            GlassTransportButtons(s, guest, diameter = size,
                playSize = if (small) 44.dp else if (spacious) 62.dp else 56.dp,
                skipSize = if (small) 32.dp else if (spacious) 48.dp else 40.dp)
        }
        return
    }
    val foreground = MaterialTheme.colorScheme.onSurface
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(if (small) 8.dp else 10.dp, Alignment.CenterHorizontally)) {
        Surface(shape = CircleShape, color = foreground.copy(alpha = 0.16f)) {
            val interaction = rememberControlInteraction()
            IconButton(Player::previous, Modifier.size(size).desktopControl(interaction, CircleShape, !guest && s.current != null),
                enabled = !guest && s.current != null, interactionSource = interaction) {
                Icon(Icons.Default.SkipPrevious, "Previous", Modifier.size(28.dp))
            }
        }
        val interaction = rememberControlInteraction()
        Button(Player::playPause, Modifier.weight(1f).height(size)
            .desktopControl(interaction, CircleShape, enabled = !guest && s.current != null),
            enabled = !guest && s.current != null, shape = CircleShape, interactionSource = interaction,
            colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.primary,
                contentColor = MaterialTheme.colorScheme.onPrimary), contentPadding = PaddingValues(horizontal = 16.dp)) {
            if (s.isBuffering) CircularProgressIndicator(Modifier.size(28.dp), strokeWidth = 2.dp, color = LocalContentColor.current)
            else Icon(if (s.isPlaying) Icons.Default.Pause else Icons.Default.PlayArrow, if (s.isPlaying) "Pause" else "Play",
                Modifier.size(if (spacious) 36.dp else 30.dp))
            Spacer(Modifier.width(8.dp))
            Text(if (s.isPlaying) "Pause" else "Play", style = MaterialTheme.typography.titleMedium)
        }
        Surface(shape = CircleShape, color = foreground.copy(alpha = 0.16f)) {
            val interaction = rememberControlInteraction()
            IconButton({ Player.next() }, Modifier.size(size).desktopControl(interaction, CircleShape, !guest && s.hasNext),
                enabled = !guest && s.hasNext, interactionSource = interaction) {
                Icon(Icons.Default.SkipNext, "Next", Modifier.size(28.dp))
            }
        }
    }
}

@Composable
private fun GlassPlayerActions(page: PlayerPage, state: PlayerState, onOutput: () -> Unit, onToggle: (PlayerPage) -> Unit) {
    Row(Modifier.widthIn(max = 460.dp).fillMaxWidth().padding(top = 12.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
        GlassPlayerButton(Icons.Default.Lyrics, "Lyrics", active = page == PlayerPage.LYRICS, iconSize = 26.dp) {
            onToggle(PlayerPage.LYRICS)
        }
        val outputInteraction = rememberControlInteraction()
        Column(Modifier.weight(1f, fill = false).heightIn(min = 48.dp).clip(GlassCapsuleShape)
            .clickable(onClickLabel = "Audio output", role = SemanticRole.Button,
                interactionSource = outputInteraction, indication = androidx.compose.foundation.LocalIndication.current, onClick = onOutput)
            .desktopControl(outputInteraction, GlassCapsuleShape).padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(3.dp, Alignment.CenterVertically),
            horizontalAlignment = Alignment.CenterHorizontally) {
            Icon(outputIcon(state), "Audio output", Modifier.size(22.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(state.audioOutput.name, style = MaterialTheme.typography.labelMedium, maxLines = 1,
                color = MaterialTheme.colorScheme.onSurfaceVariant, overflow = TextOverflow.Ellipsis)
        }
        GlassPlayerButton(Icons.AutoMirrored.Filled.QueueMusic, "Queue", active = page == PlayerPage.QUEUE, iconSize = 26.dp) {
            onToggle(PlayerPage.QUEUE)
        }
    }
}

@Composable
private fun PlayerModeRow(
    s: PlayerState, guest: Boolean, page: PlayerPage, glass: Boolean, sideActions: Boolean,
    onLyrics: () -> Unit, onQueue: () -> Unit, onMenu: () -> Unit, menu: @Composable () -> Unit,
) {
    val foreground = MaterialTheme.colorScheme.onSurface
    if (glass) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
            if (!sideActions) GlassPlayerButton(Icons.Default.Lyrics, "Lyrics", active = page == PlayerPage.LYRICS, onClick = onLyrics)
            SleepTimerButton(s, guest, showRemaining = false)
            GlassPlayerPair(
                first = { GlassPlayerButton(Icons.Default.Shuffle, "Shuffle", enabled = !guest, active = s.shuffle, onClick = Player::toggleShuffle) },
                second = {
                    GlassPlayerButton(if (s.repeat == RepeatMode.ONE) Icons.Default.RepeatOne else Icons.Default.Repeat,
                        "Repeat: ${s.repeat.name.lowercase()}", enabled = !guest, active = s.repeat != RepeatMode.OFF, onClick = Player::cycleRepeat)
                },
            )
            if (!sideActions) GlassPlayerButton(Icons.AutoMirrored.Filled.QueueMusic, "Queue", active = page == PlayerPage.QUEUE, onClick = onQueue)
            Box {
                GlassPlayerButton(Icons.Default.MoreHoriz, "More options",
                    Modifier.background(foreground.copy(alpha = 0.12f), CircleShape),
                    enabled = s.current != null, onClick = onMenu)
                menu()
            }
        }
        return
    }
    val inverse = MaterialTheme.colorScheme.onPrimary
    val shape = RoundedCornerShape(6.dp)
    val segment = Modifier.border(BorderStroke(1.dp, foreground.copy(alpha = 0.35f)), shape)
    Column(Modifier.fillMaxWidth()) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
            Row(Modifier.weight(1f).widthIn(max = 292.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                val action = Modifier.weight(1f, fill = false).size(48.dp).then(segment)
                @Composable fun mode(active: Boolean, icon: androidx.compose.ui.graphics.vector.ImageVector,
                    label: String, enabled: Boolean = true, click: () -> Unit) {
                    val interaction = rememberControlInteraction()
                    IconButton(click, action.background(if (active) MaterialTheme.colorScheme.primary else Color.Transparent, shape)
                        .desktopControl(interaction, shape, enabled).semantics { selected = active },
                        enabled = enabled, interactionSource = interaction) {
                        Icon(icon, label, tint = if (active) inverse else foreground.copy(alpha = if (enabled) 0.92f else 0.4f))
                    }
                }
                mode(page == PlayerPage.QUEUE, Icons.AutoMirrored.Filled.QueueMusic, "Queue", click = onQueue)
                Box(action, contentAlignment = Alignment.Center) { SleepTimerButton(s, guest, showRemaining = false) }
                mode(s.shuffle, Icons.Default.Shuffle, "Shuffle", !guest, Player::toggleShuffle)
                mode(page == PlayerPage.LYRICS, Icons.Default.Lyrics, "Lyrics", click = onLyrics)
                mode(s.repeat != RepeatMode.OFF, if (s.repeat == RepeatMode.ONE) Icons.Default.RepeatOne else Icons.Default.Repeat,
                    "Repeat: ${s.repeat.name.lowercase()}", !guest, Player::cycleRepeat)
            }
            Spacer(Modifier.width(8.dp))
            Box {
                Surface(shape = CircleShape, color = MaterialTheme.colorScheme.primary) {
                    val interaction = rememberControlInteraction()
                    IconButton(onMenu, Modifier.size(48.dp).desktopControl(interaction, CircleShape, s.current != null),
                        enabled = s.current != null, interactionSource = interaction) {
                        Icon(Icons.Default.MoreVert, "More options", tint = inverse)
                    }
                }
                menu()
            }
        }
    }
}

@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
private fun HeroVolume(s: PlayerState, onOutput: () -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        if (isUtaloomGlass) {
            GlassPlayerButton(if (s.muted || s.volume == 0) Icons.AutoMirrored.Filled.VolumeOff else Icons.AutoMirrored.Filled.VolumeUp,
                if (s.muted) "Unmute" else "Mute", iconSize = 22.dp, onClick = Player::toggleMute)
            GlassPlayerSlider(if (s.muted) 0f else s.volume / 100f, { Player.setVolume((it * 100).toInt()) },
                "Playback volume", Modifier.weight(1f))
            GlassPlayerButton(outputIcon(s), "Audio output: ${s.audioOutput.name}", iconSize = 22.dp, onClick = onOutput)
            return@Row
        }
        val muteInteraction = rememberControlInteraction()
        IconButton(Player::toggleMute, Modifier.size(48.dp).desktopControl(muteInteraction), interactionSource = muteInteraction) {
            Icon(if (s.muted || s.volume == 0) Icons.AutoMirrored.Filled.VolumeOff else Icons.AutoMirrored.Filled.VolumeUp, if (s.muted) "Unmute" else "Mute")
        }
        val volumeColors = SliderDefaults.colors(activeTrackColor = MaterialTheme.colorScheme.onSurface,
            inactiveTrackColor = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.25f))
        Slider(if (s.muted) 0f else s.volume / 100f, { Player.setVolume((it * 100).toInt()) },
            Modifier.weight(1f).semantics { contentDescription = "Playback volume" }, colors = volumeColors,
            thumb = { Box(Modifier.size(12.dp).background(MaterialTheme.colorScheme.onSurface, CircleShape)) },
            track = { state -> SliderDefaults.Track(state, Modifier.height(5.dp), colors = volumeColors, thumbTrackGapSize = 0.dp) })
        val outputInteraction = rememberControlInteraction()
        IconButton(onOutput, Modifier.size(48.dp).desktopControl(outputInteraction), interactionSource = outputInteraction) {
            Icon(outputIcon(s), "Audio output: ${s.audioOutput.name}")
        }
    }
}

private fun outputIcon(s: PlayerState) = if (listOf("headphone", "headset", "earbud").any { s.audioOutput.name.contains(it, ignoreCase = true) }) Icons.Default.Headphones else Icons.Default.Speaker

@Composable
private fun PlayerPanelHeading(page: PlayerPage, focused: Boolean, onFocus: () -> Unit, onClose: () -> Unit) {
    Row(Modifier.fillMaxWidth().padding(start = 20.dp, end = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(if (page == PlayerPage.LYRICS) "Lyrics" else "Up next", Modifier.weight(1f), style = MaterialTheme.typography.titleLarge,
            maxLines = 1, overflow = TextOverflow.Ellipsis)
        if (page == PlayerPage.LYRICS) {
            val interaction = rememberControlInteraction()
            IconButton(onFocus, Modifier.size(48.dp).desktopControl(interaction, CircleShape), interactionSource = interaction) {
                Icon(if (focused) Icons.Default.CloseFullscreen else Icons.Default.OpenInFull,
                    if (focused) "Restore player controls" else "Expand lyrics")
            }
        }
        val closeInteraction = rememberControlInteraction()
        IconButton(onClose, Modifier.size(48.dp).desktopControl(closeInteraction), interactionSource = closeInteraction) {
            Icon(Icons.Default.Close, "Now playing")
        }
    }
}

@Composable
private fun PreviewSlot(page: PlayerPage, onOpen: () -> Unit) {
    // Reserve one line so the controls stay put when a synced line starts or ends.
    Box(Modifier.fillMaxWidth().height(44.dp)) {
        if (page == PlayerPage.NOW_PLAYING) PlayerLyricPreview(onOpen)
    }
}

@Composable
private fun PlayerLyricPreview(onOpen: () -> Unit) {
    val s by Player.state.collectAsState()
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
internal fun AndroidCompactPlayer(onOpenFull: () -> Unit, onFullscreen: (() -> Unit)? = null) {
    val glass = isUtaloomGlass
    val s = playerControls()
    val position = Player.state.collectAsState()
    val song = s.current ?: return
    val together by ListenTogether.state.collectAsState()
    val guest = together.role == Role.GUEST
    val bar: @Composable () -> Unit = {
        Column {
            Row(Modifier.fillMaxWidth().heightIn(min = if (glass) 58.dp else 64.dp).padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                val identityInteraction = rememberControlInteraction()
                val identityShape = if (glass) GlassCapsuleShape else RoundedCornerShape(24.dp)
                Row(Modifier.weight(1f).clip(identityShape)
                    .clickable(onClickLabel = "Open player", role = SemanticRole.Button, interactionSource = identityInteraction,
                        indication = androidx.compose.foundation.LocalIndication.current, onClick = onOpenFull)
                    .desktopControl(identityInteraction, identityShape).semantics { contentDescription = "Open player" }.padding(6.dp),
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Thumb(song.thumbnail, if (glass) 40.dp else 44.dp, RoundedCornerShape(8.dp))
                    Column(Modifier.weight(1f)) {
                        Text(song.title, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        if (!glass || song.artistText.isNotBlank()) Text(song.artistText,
                            style = if (glass) MaterialTheme.typography.bodyMedium else MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
                if (glass) {
                    GlassTransportButtons(s, guest, diameter = 44.dp, playSize = 32.dp, previous = false)
                } else {
                    val playInteraction = rememberControlInteraction()
                    IconButton(Player::playPause, Modifier.size(48.dp).desktopControl(playInteraction, enabled = !guest),
                        enabled = !guest, interactionSource = playInteraction) {
                        if (s.isBuffering) CircularProgressIndicator(Modifier.size(24.dp), strokeWidth = 2.dp)
                        else Icon(if (s.isPlaying) Icons.Default.Pause else Icons.Default.PlayArrow, if (s.isPlaying) "Pause" else "Play", Modifier.size(28.dp))
                    }
                    val nextInteraction = rememberControlInteraction()
                    IconButton({ Player.next() }, Modifier.size(48.dp).desktopControl(nextInteraction, enabled = !guest && s.hasNext),
                        enabled = !guest && s.hasNext, interactionSource = nextInteraction) { Icon(Icons.Default.SkipNext, "Next", Modifier.size(28.dp)) }
                }
                if (onFullscreen != null) FullscreenButton(false, onFullscreen)
            }
            androidx.compose.material3.LinearProgressIndicator(progress = { (position.value.positionMs.toFloat() / s.durationMs.coerceAtLeast(1)).coerceIn(0f, 1f) },
                modifier = Modifier.fillMaxWidth().then(if (glass) Modifier.padding(horizontal = 30.dp).padding(bottom = 3.dp) else Modifier)
                    .height(2.dp).semantics { contentDescription = "Playback progress" })
        }
    }
    val frame = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp)
    if (glass) GlassChrome(frame, shape = GlassCapsuleShape) { bar() }
    else Surface(frame, shape = RoundedCornerShape(32.dp), color = MaterialTheme.colorScheme.surfaceContainerHigh,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant), content = bar)
}
