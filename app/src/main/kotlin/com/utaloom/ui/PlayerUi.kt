package com.utaloom.ui

import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.ui.draw.BlurredEdgeTreatment
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import com.utaloom.shared.LyricLine
import com.utaloom.shared.lyricWordGroups
import com.utaloom.shared.lyricItems
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.draw.blur
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import coil3.compose.AsyncImage
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.QueueMusic
import androidx.compose.material.icons.automirrored.filled.VolumeOff
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.ArrowDownward
import androidx.compose.material.icons.filled.ArrowUpward
import androidx.compose.material.icons.filled.Bedtime
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.DownloadDone
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.FavoriteBorder
import androidx.compose.material.icons.filled.Fullscreen
import androidx.compose.material.icons.filled.FullscreenExit
import androidx.compose.material.icons.filled.Groups
import androidx.compose.material.icons.filled.Lyrics
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PictureInPictureAlt
import androidx.compose.material.icons.filled.PlayArrow
import com.utaloom.lyrics.LyricsTranslation
import com.utaloom.lyrics.Romanization
import com.utaloom.lyrics.TranslationProvider
import com.utaloom.lyrics.TranslationState
import androidx.compose.material3.AlertDialog
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.material.icons.filled.Repeat
import androidx.compose.material.icons.filled.RepeatOne
import androidx.compose.material.icons.filled.Shuffle
import androidx.compose.material.icons.filled.Speaker
import androidx.compose.material.icons.filled.Headphones
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.PrimaryTabRow
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontStyle
import com.utaloom.shared.LyricWord
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.semantics.Role as SemanticRole
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.utaloom.data.Library
import com.utaloom.data.Song
import com.utaloom.data.Stores
import com.utaloom.lyrics.LyricsRepository
import com.utaloom.playback.Downloads
import com.utaloom.playback.Player
import com.utaloom.playback.PlayerState
import com.utaloom.playback.RepeatMode
import com.utaloom.shared.Lyrics
import com.utaloom.together.ListenTogether
import com.utaloom.together.Role
import kotlinx.coroutines.delay
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** True when Listen Together makes us a guest: transport controls are host-only. */
@Composable
private fun isGuest(): Boolean = ListenTogether.state.collectAsState().value.role == Role.GUEST

/** Seek slider that only commits on release so dragging doesn't spam seeks. */
@Composable
private fun SeekBar(s: PlayerState, enabled: Boolean, modifier: Modifier = Modifier, compact: Boolean = false) {
    var dragging by remember(s.current?.id) { mutableStateOf(false) }
    var dragValue by remember { mutableFloatStateOf(0f) }
    val dur = s.durationMs.coerceAtLeast(1)
    val value = if (dragging) dragValue else (s.positionMs.toFloat() / dur).coerceIn(0f, 1f)
    Column(modifier) {
        Slider(
            value = value,
            onValueChange = { dragging = true; dragValue = it },
            onValueChangeFinished = { if (enabled && !Player.remoteControlled) Player.seekTo((dragValue * dur).toLong()); dragging = false },
            enabled = enabled && s.current != null && s.durationMs > 0,
            modifier = Modifier.height(if (compact) 48.dp else 24.dp).semantics { contentDescription = "Playback position" },
        )
        Row(Modifier.fillMaxWidth()) {
            Text(formatTime(if (dragging) (dragValue * dur).toLong() else s.positionMs), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.weight(1f))
            AudioQualityButton(s)
            Spacer(Modifier.weight(1f))
            Text(formatTime(s.durationMs), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun Transport(s: PlayerState, guest: Boolean, big: Boolean, compact: Boolean = false) {
    val size = if (big) 64.dp else 44.dp
    Row(
        modifier = if (compact) Modifier.fillMaxWidth() else Modifier,
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = if (compact) Arrangement.SpaceBetween else Arrangement.spacedBy(if (big) 12.dp else 4.dp),
    ) {
        IconButton(Player::toggleShuffle, enabled = !guest) {
            Icon(Icons.Default.Shuffle, "Shuffle", tint = if (s.shuffle) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant)
        }
        IconButton(Player::previous, enabled = !guest && s.current != null) { Icon(Icons.Default.SkipPrevious, "Previous") }
        FilledIconButton(Player::playPause, Modifier.size(size), enabled = !guest && s.current != null) {
            when {
                s.isBuffering -> CircularProgressIndicator(Modifier.size(size / 2), strokeWidth = 2.dp, color = MaterialTheme.colorScheme.onPrimary)
                s.isPlaying -> Icon(Icons.Default.Pause, "Pause", Modifier.size(size / 2))
                else -> Icon(Icons.Default.PlayArrow, "Play", Modifier.size(size / 2))
            }
        }
        IconButton({ Player.next() }, enabled = !guest && s.hasNext) { Icon(Icons.Default.SkipNext, "Next") }
        IconButton(Player::cycleRepeat, enabled = !guest) {
            Icon(
                if (s.repeat == RepeatMode.ONE) Icons.Default.RepeatOne else Icons.Default.Repeat, "Repeat: ${s.repeat.name.lowercase()}",
                tint = if (s.repeat != RepeatMode.OFF) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun LikeButton(song: Song) {
    val lib by Stores.library.state.collectAsState()
    val liked = lib.liked.any { it.id == song.id }
    IconButton({ Library.toggleLike(song) }) {
        Icon(if (liked) Icons.Default.Favorite else Icons.Default.FavoriteBorder, if (liked) "Unlike" else "Like",
            tint = if (liked) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun DownloadButton(song: Song) {
    val progress by Downloads.progress.collectAsState()
    val settings by Stores.settings.state.collectAsState()
    val lib by Stores.library.state.collectAsState()
    val p = progress[song.id]
    val done = remember(lib.downloaded, song.id, p) { Downloads.isDownloaded(song.id) }
    when {
        p != null -> IconButton({ Downloads.cancel(song.id) }, Modifier.semantics { contentDescription = "Cancel download: ${song.title}" }) {
            Box(contentAlignment = Alignment.Center) {
                CircularProgressIndicator(progress = { p }, modifier = Modifier.size(28.dp), strokeWidth = 2.dp)
                Icon(Icons.Default.Close, null, Modifier.size(16.dp))
            }
        }
        done -> IconButton({ Downloads.delete(song.id) }) { Icon(Icons.Default.DownloadDone, "Remove download", tint = MaterialTheme.colorScheme.primary) }
        else -> IconButton({ Downloads.download(listOf(song)) }, enabled = !settings.offlineMode) { Icon(Icons.Default.Download, if (settings.offlineMode) "Go online to download" else "Download") }
    }
}

@Composable
private fun AudioQualityButton(s: PlayerState) {
    val settings by Stores.settings.state.collectAsState()
    var open by remember { mutableStateOf(false) }
    if (open) AudioPipelineDialog(s.audioQuality, { open = false }, loading = s.isBuffering, error = s.error,
        outputName = s.audioOutput.name, speed = s.speed, pitch = s.pitch, equalizerEnabled = settings.equalizerEnabled, normalizationEnabled = settings.normalizeVolume)
    TextButton({ open = true }, Modifier.widthIn(max = 180.dp).heightIn(min = 24.dp), contentPadding = PaddingValues(horizontal = 4.dp, vertical = 0.dp)) {
        Text(s.audioQuality?.label ?: s.addonSource ?: "Audio details", style = MaterialTheme.typography.labelSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
private fun VolumeControl(s: PlayerState) {
    var output by remember { mutableStateOf(false) }
    if (output) AudioOutputDialog(Player::audioOutputs, Player::selectAudioOutputDevice, { output = false })
    Row(verticalAlignment = Alignment.CenterVertically) {
        IconButton({ output = true }) {
            val headphones = listOf("headphone", "headset", "earbud").any { s.audioOutput.name.contains(it, ignoreCase = true) }
            Icon(if (headphones) Icons.Default.Headphones else Icons.Default.Speaker, "Audio output: ${s.audioOutput.name}")
        }
        IconButton(Player::toggleMute) {
            Icon(if (s.muted || s.volume == 0) Icons.AutoMirrored.Filled.VolumeOff else Icons.AutoMirrored.Filled.VolumeUp, if (s.muted) "Unmute" else "Mute")
        }
        Slider(
            value = if (s.muted) 0f else s.volume / 100f,
            onValueChange = { Player.setVolume((it * 100).toInt()) },
            modifier = Modifier.width(88.dp).height(24.dp).semantics { contentDescription = "Playback volume" },
        )
    }
}

@Composable
private fun SleepTimerButton(s: PlayerState, guest: Boolean) {
    var open by remember { mutableStateOf(false) }
    val remaining by produceState<Long?>(null, s.sleepTimerEndsAt) {
        while (true) {
            value = s.sleepTimerEndsAt?.let { (it - System.currentTimeMillis()).coerceAtLeast(0) }
            if (value == null) break
            delay(1000)
        }
    }
    Box {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton({ open = true }, enabled = !guest || s.sleepTimerEndsAt != null) {
                Icon(Icons.Default.Bedtime, "Sleep timer", tint = if (s.sleepTimerEndsAt != null) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant)
            }
            remaining?.let { Text(formatTime(it), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary) }
        }
        DropdownMenu(open, { open = false }) {
            if (!guest) listOf(5, 10, 15, 30, 45, 60, 90).forEach { m ->
                MenuItem("$m minutes", Icons.Default.Bedtime) { Player.setSleepTimer(m); open = false }
            }
            if (s.sleepTimerEndsAt != null) MenuItem("Cancel timer", Icons.Default.Close) { Player.setSleepTimer(null); open = false }
        }
    }
}

@Composable
private fun GuestBadge() = Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
    Icon(Icons.Default.Groups, null, Modifier.size(16.dp), tint = MaterialTheme.colorScheme.tertiary)
    Text("Host controls playback", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.tertiary)
}

/** Bottom mini player. */
@Composable
fun PlayerBar(
    onOpenFull: () -> Unit,
    onOpenQueue: () -> Unit,
    onOpenLyrics: () -> Unit,
    onFullscreen: () -> Unit,
    onOpenMini: () -> Unit = { com.utaloom.platform.DesktopWindows.showMini() },
) {
    val s by Player.state.collectAsState()
    val guest = isGuest()
    val song = s.current
    Surface(color = MaterialTheme.colorScheme.surfaceContainer, tonalElevation = 3.dp) {
        Column(Modifier.fillMaxWidth()) {
            s.error?.let { err ->
                Row(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.errorContainer).padding(horizontal = 16.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(err, Modifier.weight(1f), color = MaterialTheme.colorScheme.onErrorContainer, style = MaterialTheme.typography.bodySmall, maxLines = 2)
                    TextButton(Player::clearError) { Text("Dismiss") }
                }
            }
            Row(Modifier.fillMaxWidth().height(88.dp).padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                Row(
                    Modifier.weight(1f).clip(RoundedCornerShape(10.dp)).clickable(enabled = song != null, onClick = onOpenFull).padding(6.dp),
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Thumb(song?.thumbnail, 56.dp)
                    Column(Modifier.weight(1f)) {
                        Text(song?.title ?: "Nothing playing", maxLines = 1, overflow = TextOverflow.Ellipsis, fontWeight = FontWeight.SemiBold)
                        Text(song?.artistText.orEmpty(), maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        if (guest) GuestBadge()
                    }
                    if (song != null) LikeButton(song)
                }
                Column(Modifier.weight(1.4f), horizontalAlignment = Alignment.CenterHorizontally) {
                    Transport(s, guest, big = false)
                    SeekBar(s, enabled = !guest, Modifier.widthIn(max = 560.dp))
                }
                Row(horizontalArrangement = Arrangement.End, verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onOpenLyrics, enabled = song != null) { Icon(Icons.Default.Lyrics, "Lyrics") }
                    IconButton(onOpenQueue) { Icon(Icons.AutoMirrored.Filled.QueueMusic, "Queue") }
                    VolumeControl(s)
                    IconButton(onOpenMini) { Icon(Icons.Default.PictureInPictureAlt, "Mini player") }
                    FullscreenButton(false, onFullscreen)
                }
            }
        }
    }
}

/** Phone controls stay separate from the tappable title so their accessibility actions do not overlap. */
@Composable
fun MobilePlayerBar(onOpenFull: () -> Unit) {
    val s by Player.state.collectAsState()
    val song = s.current ?: return
    val guest = isGuest()
    Surface(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp).clip(RoundedCornerShape(16.dp)), color = MaterialTheme.colorScheme.surfaceContainerHigh, tonalElevation = 3.dp) {
        Column {
            Row(Modifier.fillMaxWidth().heightIn(min = 64.dp).padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Row(
                    Modifier.weight(1f).clip(RoundedCornerShape(10.dp)).clickable(onClickLabel = "Open player", role = SemanticRole.Button, onClick = onOpenFull)
                        .semantics { contentDescription = "Open player" }.padding(6.dp),
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Thumb(song.thumbnail, 44.dp, RoundedCornerShape(10.dp))
                    Column(Modifier.weight(1f)) {
                        Text(song.title, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleSmall)
                        Text(song.artistText, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                IconButton(Player::playPause, enabled = !guest) {
                    if (s.isBuffering) CircularProgressIndicator(Modifier.size(24.dp), strokeWidth = 2.dp)
                    else Icon(if (s.isPlaying) Icons.Default.Pause else Icons.Default.PlayArrow, if (s.isPlaying) "Pause" else "Play")
                }
                IconButton({ Player.next() }, enabled = !guest && s.hasNext) { Icon(Icons.Default.SkipNext, "Next") }
            }
            LinearProgressIndicator(
                progress = { (s.positionMs.toFloat() / s.durationMs.coerceAtLeast(1)).coerceIn(0f, 1f) },
                modifier = Modifier.fillMaxWidth().height(2.dp).semantics { contentDescription = "Playback progress" },
            )
        }
    }
}

enum class PlayerPage { NOW_PLAYING, LYRICS, QUEUE }

@Composable
private fun FullscreenButton(fullscreen: Boolean, onClick: () -> Unit) {
    IconButton(onClick) {
        Icon(if (fullscreen) Icons.Default.FullscreenExit else Icons.Default.Fullscreen,
            if (fullscreen) "Exit full screen (Esc)" else "Full screen (F11)")
    }
}

@Composable
private fun MobileFullPlayer(onClose: () -> Unit, initialPage: PlayerPage, fullscreen: Boolean, onToggleFullscreen: () -> Unit) {
    val s by Player.state.collectAsState()
    val settings by Stores.settings.state.collectAsState()
    val guest = isGuest()
    var page by rememberSaveable(initialPage) { mutableStateOf(initialPage) }
    val canvasUrl = rememberCanvasUrl(s.current, settings.spotifyCanvasEnabled && LocalCanvasActive.current && page == PlayerPage.NOW_PLAYING, settings.spotifySpDc)
    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Column(Modifier.fillMaxSize()) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClose) { Icon(Icons.Default.ExpandMore, "Close player") }
                Column(Modifier.weight(1f)) {
                    Text("Now playing", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text(s.queueTitle ?: "Your queue", style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                if (settings.spotifySpDc != null) CanvasToggle(settings.spotifyCanvasEnabled)
                SleepTimerButton(s, guest)
                FullscreenButton(fullscreen, onToggleFullscreen)
            }
            PrimaryTabRow(selectedTabIndex = page.ordinal) {
                PlayerPage.entries.forEach { item ->
                    Tab(selected = page == item, onClick = { page = item }, text = {
                        Text(when (item) { PlayerPage.NOW_PLAYING -> "Playing"; PlayerPage.LYRICS -> "Lyrics"; PlayerPage.QUEUE -> "Up next" })
                    })
                }
            }
            BoxWithConstraints(Modifier.weight(1f).fillMaxWidth()) {
                when (page) {
                    PlayerPage.LYRICS -> LyricsPanel(compact = true)
                    PlayerPage.QUEUE -> QueuePanel(compact = true)
                    PlayerPage.NOW_PLAYING -> {
                        Column(Modifier.fillMaxSize()) {
                            // Canvas runs edge to edge and fades into the controls, like the Android player.
                            CanvasArtwork(s.current, canvasUrl, s.isPlaying && !s.isBuffering, Modifier.weight(1f).fillMaxWidth(),
                                artPadding = PaddingValues(start = 20.dp, top = 8.dp, end = 20.dp, bottom = 12.dp))
                            Column(Modifier.fillMaxWidth().padding(start = 20.dp, end = 20.dp, bottom = 8.dp)) {
                            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                Column(Modifier.weight(1f)) {
                                    Text(s.current?.title ?: "Nothing playing", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, maxLines = 2, overflow = TextOverflow.Ellipsis)
                                    Text(s.current?.artistText.orEmpty(), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                }
                                s.current?.let { LikeButton(it) }
                            }
                            SeekBar(s, enabled = !guest, modifier = Modifier.fillMaxWidth().padding(top = 4.dp), compact = true)
                            Box(Modifier.fillMaxWidth().padding(vertical = 8.dp), contentAlignment = Alignment.Center) { Transport(s, guest, big = true, compact = true) }
                            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                                s.current?.let { DownloadButton(it) }
                                if (guest) GuestBadge() else VolumeControl(s)
                            }
                            }
                        }
                    }
                }
            }
            if (page != PlayerPage.NOW_PLAYING) MobilePlayerBar(onOpenFull = { page = PlayerPage.NOW_PLAYING })
        }
    }
}

/** Expanded now playing adapts to phone pages instead of squeezing two columns. */
@Composable
fun FullPlayer(onClose: () -> Unit, fullscreen: Boolean, onToggleFullscreen: () -> Unit, compact: Boolean = false, initialPage: PlayerPage = PlayerPage.NOW_PLAYING) {
    if (compact) return MobileFullPlayer(onClose, initialPage, fullscreen, onToggleFullscreen)
    val s by Player.state.collectAsState()
    val settings by Stores.settings.state.collectAsState()
    val canvasUrl = rememberCanvasUrl(s.current, settings.spotifyCanvasEnabled && LocalCanvasActive.current, settings.spotifySpDc)
    val guest = isGuest()
    var tab by remember { mutableStateOf(0) } // 0 lyrics, 1 queue
    var canvasShown by remember { mutableStateOf(false) }
    val backdropAlpha by animateFloatAsState(if (canvasShown) 0f else 0.45f, tween(350), label = "Backdrop")
    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        // Apple Music style backdrop: the cover art, heavily blurred, tints the whole view.
        // A Canvas replaces it so its gradients fade into a solid background, like the Android player.
        AsyncImage(hiRes(s.current?.thumbnail, 120), null, Modifier.fillMaxSize().graphicsLayer { alpha = backdropAlpha; scaleX = 1.3f; scaleY = 1.3f }.blur(90.dp), contentScale = ContentScale.Crop)
        Row(Modifier.fillMaxSize()) {
            Column(Modifier.weight(1f).fillMaxHeight(), horizontalAlignment = Alignment.CenterHorizontally) {
                val song = s.current
                Box(Modifier.weight(1f).fillMaxWidth()) {
                    CanvasArtwork(song, canvasUrl, s.isPlaying && !s.isBuffering, Modifier.fillMaxSize(),
                        artPadding = PaddingValues(start = 24.dp, top = 72.dp, end = 24.dp, bottom = 20.dp),
                        topScrim = true, endFade = true, onShown = { canvasShown = it })
                    CompositionLocalProvider(LocalContentColor provides if (canvasShown) Color.White else LocalContentColor.current) {
                        Row(Modifier.fillMaxWidth().padding(start = 24.dp, top = 24.dp, end = 24.dp), verticalAlignment = Alignment.CenterVertically) {
                            IconButton(onClose) { Icon(Icons.Default.ExpandMore, "Close player") }
                            Text(s.queueTitle ?: "Now playing", style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                        }
                    }
                }
                Column(Modifier.padding(start = 24.dp, end = 24.dp, bottom = 24.dp).widthIn(max = 460.dp).fillMaxWidth()) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(song?.title ?: "Nothing playing", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold, maxLines = 2, overflow = TextOverflow.Ellipsis)
                            Text(song?.artistText.orEmpty(), color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                        if (song != null) { LikeButton(song); DownloadButton(song) }
                    }
                    Spacer(Modifier.height(8.dp))
                    SeekBar(s, enabled = !guest)
                    Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) { Transport(s, guest, big = true) }
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        SleepTimerButton(s, guest)
                        Spacer(Modifier.weight(1f))
                        VolumeControl(s)
                    }
                }
            }
            Column(Modifier.weight(1f).fillMaxHeight().padding(start = 32.dp, top = 24.dp, end = 24.dp, bottom = 24.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    TextButton({ tab = 0 }) { Text("Lyrics", fontWeight = if (tab == 0) FontWeight.Bold else FontWeight.Normal) }
                    TextButton({ tab = 1 }) { Text("Up next", fontWeight = if (tab == 1) FontWeight.Bold else FontWeight.Normal) }
                    Spacer(Modifier.weight(1f))
                    if (guest) GuestBadge()
                    if (settings.spotifySpDc != null) CanvasToggle(settings.spotifyCanvasEnabled)
                    FullscreenButton(fullscreen, onToggleFullscreen)
                }
                if (tab == 0) LyricsPanel() else QueuePanel()
            }
        }
    }
}

/** Current queue with click-to-play, reorder and remove (host / solo only). */
@Composable
fun QueuePanel(modifier: Modifier = Modifier, compact: Boolean = false) {
    val s by Player.state.collectAsState()
    val guest = isGuest()
    val list = rememberLazyListState()
    var saveQueue by remember { mutableStateOf<List<Song>?>(null) }
    saveQueue?.let { snapshot ->
        SaveQueueDialog(snapshot, s.queueTitle.orEmpty(), { saveQueue = null })
    }
    LaunchedEffect(s.index) { if (s.index > 0) list.animateScrollToItem((s.index - 1).coerceAtLeast(0)) }
    Column(modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(s.queueTitle ?: "Queue", style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text("${s.queue.size} songs", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (s.queue.isNotEmpty()) TextButton({ saveQueue = s.queue.toList() }) { Text("Save") }
            if (!guest && s.queue.size > 1) TextButton(Player::clearQueue) { Text("Clear") }
        }
        if (s.queue.isEmpty()) return@Column EmptyBox("Queue is empty", Icons.AutoMirrored.Filled.QueueMusic)
        VScrollColumn(state = list) {
            itemsIndexed(s.queue, key = { i, song -> "$i-${song.id}" }) { i, song ->
                SongRow(
                    song,
                    onClick = { if (!guest) Player.skipTo(i) },
                    playing = i == s.index,
                    extraMenu = if (guest || !compact) null else ({ close ->
                        if (i > 0) MenuItem("Move up", Icons.Default.ArrowUpward) { Player.moveInQueue(i, i - 1); close() }
                        if (i < s.queue.lastIndex) MenuItem("Move down", Icons.Default.ArrowDownward) { Player.moveInQueue(i, i + 1); close() }
                        MenuItem("Remove from queue", Icons.Default.Close) { Player.removeFromQueue(i); close() }
                    }),
                    trailing = if (guest || compact) null else ({
                        Row {
                            IconButton({ Player.moveInQueue(i, i - 1) }, enabled = i > 0) { Icon(Icons.Default.ArrowUpward, "Move up", Modifier.size(18.dp)) }
                            IconButton({ Player.moveInQueue(i, i + 1) }, enabled = i < s.queue.lastIndex) { Icon(Icons.Default.ArrowDownward, "Move down", Modifier.size(18.dp)) }
                            IconButton({ Player.removeFromQueue(i) }) { Icon(Icons.Default.Close, "Remove from queue", Modifier.size(18.dp)) }
                        }
                    }),
                )
            }
        }
    }
}

@Composable
private fun SaveQueueDialog(songs: List<Song>, initialName: String, onDismiss: () -> Unit) {
    var name by remember { mutableStateOf(initialName.take(200)) }
    val error = playlistNameError(name)
    AlertDialog(onDismissRequest = onDismiss, title = { Text("Save queue as playlist") }, text = {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Save ${songs.distinctBy { it.id }.size} songs in their displayed order. Playback stays unchanged.")
            androidx.compose.material3.OutlinedTextField(name, { name = it.take(200) }, Modifier.fillMaxWidth(), label = { Text("Playlist name") }, singleLine = true,
                isError = name.isNotEmpty() && error != null, supportingText = { Text(error ?: "${name.trim().length}/200") })
        }
    }, confirmButton = { TextButton({
        val id = Library.createPlaylist(name.trim(), songs.distinctBy { it.id })
        onDismiss()
        Nav.go(Screen.LocalPlaylist(id))
    }, enabled = error == null) { Text("Save playlist") } }, dismissButton = { TextButton(onDismiss) { Text("Cancel") } })
}

/** Synced lyrics: auto-scrolls to the active line, click a line to seek (host / solo only). */
@Composable
fun LyricsPanel(modifier: Modifier = Modifier, compact: Boolean = false) {
    val s by Player.state.collectAsState()
    val settings by Stores.settings.state.collectAsState()
    val guest = isGuest()
    val library by Stores.library.state.collectAsState()
    val song = s.current ?: return EmptyBox("Nothing playing", Icons.Default.Lyrics)
    val lyricOffset = library.lyricsOffsets[song.id]?.coerceIn(-9999, 9999) ?: 0L
    var offsetDialog by remember(song.id) { mutableStateOf(false) }
    var shareDialog by remember(song.id) { mutableStateOf(false) }
    if (offsetDialog) LyricsOffsetDialog(song, lyricOffset) { offsetDialog = false }
    var reload by remember { mutableStateOf(0) }
    val lyrics by produceState<Result<Lyrics?>?>(null, song.id, settings.lyricsProviders, settings.offlineMode, reload) {
        value = null
        value = try {
            Result.success(withContext(Dispatchers.IO) { LyricsRepository.get(song, settings.lyricsProviders, settings.offlineMode) })
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            Result.failure(failure)
        }
    }
    val result = lyrics ?: return Loading(modifier)
    val ly = result.getOrNull()
    if (ly == null) {
        return VScrollBox(modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Column(Modifier.padding(16.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                Text(result.exceptionOrNull()?.message?.let { "Couldn't load lyrics: $it" } ?: "No lyrics found", color = MaterialTheme.colorScheme.onSurfaceVariant)
                TextButton({ LyricsRepository.invalidate(song.id); reload++ }) { Text("Retry") }
            }
        }
    }
    if (shareDialog) LyricsShareDialog(song, ly) { shareDialog = false }
    val fontSize = settings.lyricsTextSize.sp
    val style = LyricStyle.copy(fontSize = fontSize, lineHeight = fontSize * 1.3f)
    val romanizedLines by produceState<List<String?>?>(
        initialValue = null,
        ly,
        settings.lyricsRomanize,
        settings.lyricsRomanizationLanguage,
        settings.lyricsRomanizeList,
        settings.lyricsRomanizeCyrillicByLine,
    ) {
        value = null
        if (!settings.lyricsRomanize) return@produceState
        value = try {
            Romanization.romanizeSongLines(
                lines = ly.lines.map { it.text },
                languageSelector = settings.lyricsRomanizationLanguage,
                enabledLanguages = settings.lyricsRomanizeLanguages,
                romanizeCyrillicByLine = settings.lyricsRomanizeCyrillicByLine,
            )
        } catch (c: CancellationException) {
            throw c
        } catch (_: Exception) {
            null
        }
    }
    val translationState by LyricsTranslation.state.collectAsState()
    val translatedLines = (translationState as? TranslationState.Success)?.takeIf { it.songId == song.id }?.lines
    val isTranslating = (translationState as? TranslationState.Translating)?.songId == song.id
    val translationError = (translationState as? TranslationState.Error)?.takeIf { it.songId == song.id }?.message
    val scope = rememberCoroutineScope()
    var showTranslateConfirm by remember { mutableStateOf(false) }
    var localError by remember { mutableStateOf<String?>(null) }

    val provider = remember(settings.lyricsTranslationProvider) {
        TranslationProvider.fromId(settings.lyricsTranslationProvider)
    }

    if (showTranslateConfirm) {
        AlertDialog(
            onDismissRequest = { showTranslateConfirm = false },
            title = { Text("Translate lyrics") },
            text = {
                Text(
                    if (provider == TranslationProvider.GOOGLE) {
                        "Send lyrics to Google Translate to translate into ${settings.lyricsTargetLanguage}? " +
                            "This is free and needs no API key, but the lyrics are sent to translate.googleapis.com."
                    } else {
                        "Send lyrics to DeepL to translate into ${settings.lyricsTargetLanguage}? " +
                            "This will use your personal API key and translation quota."
                    },
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    showTranslateConfirm = false
                    localError = null
                    LyricsTranslation.translate(
                        songId = song.id,
                        lines = ly.lines.map { it.text },
                        targetLang = settings.lyricsTargetLanguage,
                        apiKey = settings.lyricsTranslationKey,
                        scope = scope,
                        provider = provider.id,
                    )
                }) {
                    Text("Translate")
                }
            },
            dismissButton = {
                TextButton(onClick = { showTranslateConfirm = false }) {
                    Text("Cancel")
                }
            },
        )
    }

    Column(modifier.fillMaxSize()) {
        val activeError = localError ?: translationError
        if (activeError != null) {
            Surface(
                color = MaterialTheme.colorScheme.errorContainer,
                shape = RoundedCornerShape(8.dp),
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp),
            ) {
                Row(
                    Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Icon(Icons.Default.Close, null, tint = MaterialTheme.colorScheme.onErrorContainer, modifier = Modifier.size(16.dp))
                    Text(activeError, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onErrorContainer, modifier = Modifier.weight(1f))
                    TextButton(onClick = {
                        localError = null
                        if (translationError != null) LyricsTranslation.clear()
                    }) {
                        Text("Dismiss", color = MaterialTheme.colorScheme.onErrorContainer, style = MaterialTheme.typography.labelSmall)
                    }
                }
            }
        }
        if (!ly.synced) {
            SelectionContainer(Modifier.weight(1f)) {
                VScrollColumn(Modifier.fillMaxSize()) {
                    itemsIndexed(ly.lines) { i, line ->
                        Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp)) {
                            val rom = romanizedLines?.getOrNull(i)
                            val trans = translatedLines?.getOrNull(i)
                            val romAsMain = settings.lyricsRomanizeAsMain && !rom.isNullOrBlank()
                            val mainText = if (romAsMain) rom!! else line.text
                            val subText = if (romAsMain) line.text else rom
                            Text(mainText, style = style.copy(fontWeight = FontWeight.Medium, fontSize = fontSize * 0.75f, lineHeight = fontSize))
                            if (!subText.isNullOrBlank()) {
                                Spacer(Modifier.height(2.dp))
                                Text(subText, style = style.copy(fontSize = fontSize * 0.55f, lineHeight = fontSize * 0.75f, fontWeight = FontWeight.Normal), color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            if (!trans.isNullOrBlank()) {
                                Spacer(Modifier.height(2.dp))
                                Text(trans, style = style.copy(fontSize = fontSize * 0.55f, lineHeight = fontSize * 0.75f, fontWeight = FontWeight.Normal, fontStyle = FontStyle.Italic), color = MaterialTheme.colorScheme.primary)
                            }
                        }
                    }
                }
            }
        } else {
            val pos = (lyricPlayhead(s) + lyricOffset).coerceAtLeast(0)
            val items = remember(ly) { lyricItems(ly.lines) }
            // Focus = latest started line or gap. Background vocals never take focus, they light up with their line.
            val current = items.indexOfLast { (it.line < 0 || !ly.lines[it.line].background) && it.startMs <= pos + 300 }
            // Like Android: lit only while being sung, so a finished line dims and duet lines can light together.
            val sung = ly.activeLines(pos)
            val list = rememberLazyListState()
            val hover = remember { MutableInteractionSource() }
            val hovered by hover.collectIsHoveredAsState()
            LaunchedEffect(song.id, current) { list.animateScrollToItem(current.coerceAtLeast(0)) }
            BoxWithConstraints(Modifier.weight(1f).hoverable(hover)) {
                VScrollColumn(Modifier.fillMaxSize(), state = list, contentPadding = PaddingValues(top = maxHeight * 0.25f, bottom = maxHeight * 0.7f),
                    // Fade the lyrics, not the scrollbar.
                    contentModifier = Modifier.graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }.drawWithContent {
                        drawContent()
                        drawRect(Brush.verticalGradient(0f to Color.Transparent, 0.1f to Color.Black, 0.8f to Color.Black, 1f to Color.Transparent), blendMode = BlendMode.DstIn)
                    }) {
                    itemsIndexed(items) { i, item ->
                        if (item.line < 0) {
                            // Gap: dots only while it is playing, collapsed otherwise so lines don't jump around.
                            Box(Modifier.fillMaxWidth().animateContentSize().padding(horizontal = 16.dp)) {
                                if (i == current && pos < item.endMs) InterludeDots((pos - item.startMs).toFloat() / (item.endMs - item.startMs), pos)
                            }
                            return@itemsIndexed
                        }
                        val line = ly.lines[item.line]
                        val active = item.line in sung
                        // Background vocals only show while they or their main line are sung.
                        val visible = !line.background || active || ly.mainOf(item.line) in sung
                        Box(Modifier.fillMaxWidth().animateContentSize()) {
                            if (visible) LyricRow(
                                line, active, distance = if (current < 0) i + 1 else abs(i - current), pos = if (active) pos else 0L,
                                style = if (line.background) style.copy(fontSize = fontSize * 0.7f, lineHeight = fontSize * 0.9f, fontStyle = FontStyle.Italic) else style,
                                sharp = hovered || compact,
                                romanized = romanizedLines?.getOrNull(item.line),
                                translated = translatedLines?.getOrNull(item.line),
                                romanizeAsMain = settings.lyricsRomanizeAsMain,
                                onClick = if (guest) null else ({ Player.seekTo((line.timeMs - lyricOffset).coerceAtLeast(0)); if (!s.isPlaying) Player.play() }),
                            )
                        }
                    }
                }
            }
        }
        FlowRow(
            Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Text("Source: ${ly.provider}", Modifier.align(Alignment.CenterVertically), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                TextButton({ shareDialog = true }) { Text("Share", style = MaterialTheme.typography.labelSmall) }
                if (ly.synced) TextButton({ offsetDialog = true }) { Text("Timing", style = MaterialTheme.typography.labelSmall) }
                if (isTranslating) {
                    CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
                    Text("Translating...", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                    TextButton(onClick = { LyricsTranslation.cancel() }) {
                        Text("Cancel", style = MaterialTheme.typography.labelSmall)
                    }
                } else if (translatedLines != null) {
                    TextButton(onClick = { LyricsTranslation.clear() }) {
                        Text("Clear translation", style = MaterialTheme.typography.labelSmall)
                    }
                } else {
                    TextButton(enabled = !settings.offlineMode, onClick = {
                        if (provider.requiresApiKey && settings.lyricsTranslationKey.isBlank()) {
                            localError = "Please enter your DeepL API key in Settings > Lyrics first, or switch the provider to Google Translate (free)."
                        } else {
                            showTranslateConfirm = true
                        }
                    }) {
                        Text("Translate (${settings.lyricsTargetLanguage})", style = MaterialTheme.typography.labelSmall)
                    }
                }
            }
        }
    }
}

/**
 * One lyric line, Apple Music style: the active line is full size and sharp, the others shrink, dim and blur
 * with distance (sharp while hovered so they are easy to read and click). Word-synced lines fill word by word.
 */
@Composable
private fun LyricRow(
    line: LyricLine,
    active: Boolean,
    distance: Int,
    pos: Long,
    style: TextStyle,
    sharp: Boolean,
    romanized: String? = null,
    translated: String? = null,
    romanizeAsMain: Boolean = false,
    onClick: (() -> Unit)?,
) {
    val color = MaterialTheme.colorScheme.onSurface
    val d = distance.coerceAtMost(4)
    val motion = spring<Float>(dampingRatio = 0.8f, stiffness = 120f)
    val scale by animateFloatAsState(if (active) 1f else 0.94f, motion)
    val alpha by animateFloatAsState(if (active) 1f else if (sharp) 0.5f else 0.42f - d * 0.05f, motion)
    val blur by animateDpAsState(if (active || sharp) 0.dp else (d * 1.2f).dp, spring(stiffness = 120f))
    val rtl = isRtlLyric(line.text)
    // Duet placement takes priority; untagged RTL lines align with their reading direction.
    val (align, textAlign, originX) = when (line.agent) {
        "v2" -> if (rtl) Triple(Alignment.Start, TextAlign.Left, 0f) else Triple(Alignment.End, TextAlign.End, 1f)
        "v1000" -> Triple(Alignment.CenterHorizontally, TextAlign.Center, 0.5f)
        else -> if (rtl) Triple(Alignment.End, TextAlign.Right, 1f) else Triple(Alignment.Start, TextAlign.Start, 0f)
    }
    val romAvailable = !romanized.isNullOrBlank()
    // Romanization as main swaps the primary/secondary lines; word karaoke only applies to the original.
    val asMain = romanizeAsMain && romAvailable
    val mainText = if (asMain) romanized!! else line.text
    val subText = if (asMain) line.text else romanized
    Column(
        Modifier.fillMaxWidth().padding(vertical = 4.dp).clip(RoundedCornerShape(12.dp))
            .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
            .padding(horizontal = 16.dp, vertical = 10.dp)
            .graphicsLayer { scaleX = scale; scaleY = scale; this.alpha = alpha; transformOrigin = TransformOrigin(originX, 0.5f) }
            .blur(blur, BlurredEdgeTreatment.Unbounded)
            .animateContentSize(),
        horizontalAlignment = align,
    ) {
        when {
            active && !asMain && line.words.isNotEmpty() -> {
                val gap = with(LocalDensity.current) { (style.fontSize * 0.26f).toDp() }
                CompositionLocalProvider(LocalLayoutDirection provides if (rtl) LayoutDirection.Rtl else LayoutDirection.Ltr) {
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(gap)) {
                        for (w in lyricWordGroups(line.text, line.words)) KaraokeWord(w, pos, style, color, rtl)
                    }
                }
            }
            else -> Text(mainText, style = style.copy(textDirection = TextDirection.Content), color = color, textAlign = textAlign)
        }
        if (!subText.isNullOrBlank()) {
            Spacer(Modifier.height(3.dp))
            Text(
                subText,
                style = style.copy(fontSize = style.fontSize * 0.65f, lineHeight = style.lineHeight * 0.65f, fontWeight = FontWeight.Normal),
                color = color.copy(alpha = if (active) 0.80f else 0.60f),
                textAlign = textAlign,
            )
        }
        if (!translated.isNullOrBlank()) {
            Spacer(Modifier.height(3.dp))
            Text(
                translated,
                style = style.copy(fontSize = style.fontSize * 0.65f, lineHeight = style.lineHeight * 0.65f, fontWeight = FontWeight.Normal, fontStyle = FontStyle.Italic),
                color = MaterialTheme.colorScheme.primary.copy(alpha = if (active) 0.95f else 0.70f),
                textAlign = textAlign,
            )
        }
    }
}

/** A word fills left to right with a soft edge, lifts slightly as it is sung, and glows when held long. */
@Composable
private fun KaraokeWord(sylls: List<LyricWord>, pos: Long, style: TextStyle, color: Color, rtl: Boolean = false) {
    val text = sylls.joinToString("") { it.text }
    var lit = 0f
    for (w in sylls) {
        val f = ((pos - w.startMs).toFloat() / (w.endMs - w.startMs).coerceAtLeast(1)).coerceIn(0f, 1f)
        lit += f * w.text.length
        if (f < 1f) break
    }
    val p = lit / text.length.coerceAtLeast(1)
    val start = sylls.first().startMs
    val dur = sylls.last().endMs - start
    val rise = ((pos - start).toFloat() / dur.coerceAtLeast(250)).coerceIn(0f, 1f)
    val glow = if (dur > 1000 && p > 0f && p < 1f) sin(p * PI).toFloat() else 0f
    val dim = color.copy(alpha = 0.35f)
    val brush = when {
        p <= 0f -> SolidColor(dim)
        p >= 1f -> SolidColor(color)
        else -> {
            val e = 0.12f
            val q = -e + p * (1 + 2 * e)
            if (rtl) Brush.horizontalGradient((1f - q - e).coerceIn(0f, 1f) to dim, (1f - q + e).coerceIn(0f, 1f) to color)
            else Brush.horizontalGradient((q - e).coerceIn(0f, 1f) to color, (q + e).coerceIn(0f, 1f) to dim)
        }
    }
    Text(
        text,
        style = style.copy(brush = brush, shadow = if (glow > 0f) Shadow(color.copy(alpha = 0.7f * glow), blurRadius = 28f * glow) else null),
        modifier = Modifier.graphicsLayer {
            translationY = -3.dp.toPx() * (1 - (1 - rise) * (1 - rise) * (1 - rise))
            scaleX = 1 + 0.03f * glow; scaleY = scaleX
            transformOrigin = TransformOrigin(0.5f, 1f)
        },
    )
}

/** Three dots that fill one by one with [progress] and gently breathe. Each dot scales around its own center so the row stays level. */
@Composable
private fun InterludeDots(progress: Float, pos: Long) {
    val color = MaterialTheme.colorScheme.onSurface
    val breathe = 1f + 0.12f * sin(pos / 1000.0 * 4).toFloat()
    val fade = (minOf(progress, 1 - progress) * 8).coerceIn(0f, 1f)
    Row(Modifier.height(48.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        repeat(3) { k ->
            Box(
                Modifier.size(14.dp).graphicsLayer { scaleX = breathe * fade; scaleY = breathe * fade }
                    .background(color.copy(alpha = 0.3f + 0.7f * (progress * 3 - k).coerceIn(0f, 1f)), CircleShape),
            )
        }
    }
}
