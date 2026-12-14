package com.utaloom.ui

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.DragHandle
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.input.pointer.PointerIcon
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
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.draw.blur
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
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
import androidx.compose.material.icons.filled.GraphicEq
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
import androidx.compose.material3.Tab
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.structuralEqualityPolicy
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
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
import com.utaloom.playback.movedQueueIndex
import com.utaloom.playback.normalizationLevel
import com.utaloom.shared.Lyrics
import com.utaloom.together.ListenTogether
import com.utaloom.together.Role
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import sh.calvin.reorderable.DragGestureDetector
import sh.calvin.reorderable.ReorderableItem
import sh.calvin.reorderable.rememberReorderableLazyListState

/** True when Listen Together makes us a guest: transport controls are host-only. */
@Composable
private fun isGuest(): Boolean = ListenTogether.state.collectAsState().value.role == Role.GUEST

/** Keep frequent VLC position samples local to the timeline and lyrics. */
@Composable
internal fun playerControls(): PlayerState {
    val live by Player.state.collectAsState()
    return remember {
        derivedStateOf(structuralEqualityPolicy()) {
            live.copy(positionMs = 0L, positionSampledAtNanos = 0L, positionRevision = 0L)
        }
    }.value
}

/** Song lists only need to move their highlight when the playing track changes. */
@Composable
internal fun currentSongId(): String? {
    val live by Player.state.collectAsState()
    return remember { derivedStateOf { live.current?.id } }.value
}

/** Commit the seek on release. */
@Composable
internal fun SeekBar(enabled: Boolean, modifier: Modifier = Modifier, compact: Boolean = false, expanded: Boolean = false, showQuality: Boolean = true) {
    val s by Player.state.collectAsState()
    var dragging by remember(s.current?.id) { mutableStateOf(false) }
    var dragValue by remember { mutableFloatStateOf(0f) }
    val dur = s.durationMs.coerceAtLeast(1)
    val value = if (dragging) dragValue else (s.positionMs.toFloat() / dur).coerceIn(0f, 1f)
    val canSeek = enabled && s.current != null && s.durationMs > 0
    val change: (Float) -> Unit = { dragging = true; dragValue = it }
    val commit: () -> Unit = {
        if (dragging && canSeek && !Player.remoteControlled) Player.seekTo((dragValue * dur).toLong())
        dragging = false
    }
    val timeStyle = if (isUtaloomGlass) MaterialTheme.typography.labelMedium.copy(fontFeatureSettings = "tnum")
        else MaterialTheme.typography.labelSmall
    val timeInk = MaterialTheme.colorScheme.onSurfaceVariant
    val elapsed = formatTime(if (dragging) (dragValue * dur).toLong() else s.positionMs)
    val duration = formatTime(s.durationMs)
    if (isUtaloomGlass && !expanded && !showQuality && !compact) {
        Row(modifier, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(elapsed, style = timeStyle, color = timeInk, maxLines = 1)
            GlassPlayerSlider(value, change, "Playback position", Modifier.weight(1f).height(24.dp),
                enabled = canSeek, onValueChangeFinished = commit, accent = true)
            Text(duration, style = timeStyle, color = timeInk, maxLines = 1)
        }
        return
    }
    Column(modifier) {
        if (expanded || isUtaloomGlass) PlayerProgressSlider(
            value = value,
            onValueChange = change,
            onValueChangeFinished = commit,
            enabled = canSeek,
            glass = isUtaloomGlass,
            bar = !expanded,
        ) else Slider(
            value = value,
            onValueChange = change,
            onValueChangeFinished = commit,
            enabled = canSeek,
            modifier = Modifier.height(if (compact) 48.dp else 24.dp).semantics { contentDescription = "Playback position" },
        )
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(elapsed, style = timeStyle, color = timeInk, maxLines = 1)
            BoxWithConstraints(Modifier.weight(1f), contentAlignment = Alignment.Center) {
                if (showQuality) AudioQualityButton(s, compact = !expanded, iconOnly = maxWidth < 126.dp * LocalDensity.current.fontScale)
            }
            Text(duration, style = timeStyle, color = timeInk, maxLines = 1)
        }
    }
}

@Composable
private fun Transport(s: PlayerState, guest: Boolean, big: Boolean, compact: Boolean = false, modes: Boolean = true) {
    val size = if (big) 64.dp else 48.dp
    val playInteraction = rememberControlInteraction()
    Row(
        modifier = if (compact) Modifier.fillMaxWidth() else Modifier,
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = if (compact) Arrangement.SpaceBetween else Arrangement.spacedBy(if (big) 12.dp else 4.dp),
    ) {
        if (isUtaloomGlass) {
            if (modes) GlassPlayerButton(Icons.Default.Shuffle, "Shuffle", enabled = !guest,
                active = s.shuffle, diameter = 44.dp, iconSize = 21.dp, onClick = Player::toggleShuffle)
            GlassTransportButtons(s, guest, diameter = 44.dp)
            if (modes) GlassPlayerButton(if (s.repeat == RepeatMode.ONE) Icons.Default.RepeatOne else Icons.Default.Repeat,
                "Repeat: ${s.repeat.name.lowercase()}", enabled = !guest, active = s.repeat != RepeatMode.OFF,
                diameter = 44.dp, iconSize = 21.dp, onClick = Player::cycleRepeat)
            return@Row
        }
        if (modes) {
            val interaction = rememberControlInteraction()
            IconButton(Player::toggleShuffle, Modifier.desktopControl(interaction, enabled = !guest),
                interactionSource = interaction, enabled = !guest) {
                Icon(Icons.Default.Shuffle, tr("Shuffle"), tint = if (s.shuffle) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        val previousInteraction = rememberControlInteraction()
        IconButton(Player::previous, Modifier.desktopControl(previousInteraction, enabled = !guest && s.current != null),
            interactionSource = previousInteraction, enabled = !guest && s.current != null) { Icon(Icons.Default.SkipPrevious, tr("Previous")) }
        FilledIconButton(Player::playPause, Modifier.size(size).desktopControl(playInteraction, CircleShape,
            enabled = !guest && s.current != null), enabled = !guest && s.current != null, interactionSource = playInteraction) {
            when {
                s.isBuffering -> CircularProgressIndicator(Modifier.size(size / 2), strokeWidth = 2.dp, color = MaterialTheme.colorScheme.onPrimary)
                s.isPlaying -> Icon(Icons.Default.Pause, tr("Pause"), Modifier.size(size / 2))
                else -> Icon(Icons.Default.PlayArrow, tr("Play"), Modifier.size(size / 2))
            }
        }
        val nextInteraction = rememberControlInteraction()
        IconButton({ Player.next() }, Modifier.desktopControl(nextInteraction, enabled = !guest && s.hasNext),
            interactionSource = nextInteraction, enabled = !guest && s.hasNext) { Icon(Icons.Default.SkipNext, tr("Next")) }
        if (modes) {
            val interaction = rememberControlInteraction()
            IconButton(Player::cycleRepeat, Modifier.desktopControl(interaction, enabled = !guest),
                interactionSource = interaction, enabled = !guest) {
                Icon(
                    if (s.repeat == RepeatMode.ONE) Icons.Default.RepeatOne else Icons.Default.Repeat, "Repeat: ${s.repeat.name.lowercase()}",
                    tint = if (s.repeat != RepeatMode.OFF) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
internal fun LikeButton(song: Song, tint: Color? = null) {
    val lib by Stores.library.state.collectAsState()
    val liked = lib.liked.any { it.id == song.id }
    if (isUtaloomGlass && tint == null) {
        GlassPlayerButton(if (liked) Icons.Default.Favorite else Icons.Default.FavoriteBorder,
            if (liked) "Unlike" else "Like", active = liked, iconSize = 22.dp) { Library.toggleLike(song) }
        return
    }
    val interaction = rememberControlInteraction()
    IconButton({ Library.toggleLike(song) }, Modifier.size(48.dp).desktopControl(interaction), interactionSource = interaction) {
        Icon(if (liked) Icons.Default.Favorite else Icons.Default.FavoriteBorder, tr(if (liked) "Unlike" else "Like"),
            tint = tint ?: if (liked) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
internal fun DownloadButton(song: Song) {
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
        done -> IconButton({ Downloads.delete(song.id) }) { Icon(Icons.Default.DownloadDone, tr("Remove download"), tint = MaterialTheme.colorScheme.primary) }
        else -> IconButton({ Downloads.download(listOf(song)) }, enabled = !settings.offlineMode) { Icon(Icons.Default.Download, tr(if (settings.offlineMode) "Go online to download" else "Download")) }
    }
}

@Composable
internal fun AudioQualityButton(s: PlayerState, compact: Boolean = false, iconOnly: Boolean = false) {
    val settings by Stores.settings.state.collectAsState()
    var open by remember(s.current?.id) { mutableStateOf(false) }
    if (open) {
        val room by ListenTogether.state.collectAsState()
        val library by Stores.library.state.collectAsState()
        val canReload = !settings.offlineMode && room.role == Role.NONE && s.current?.id?.let { it !in library.downloaded } == true
        AudioPipelineDialog(s.audioQuality, { open = false }, loading = s.isBuffering, error = s.error,
            outputName = s.audioOutput.name, speed = s.speed, pitch = s.pitch, equalizerEnabled = settings.equalizerEnabled,
            normalization = settings.normalizationLevel,
            onNormalize = { enabled -> Stores.settings.update { it.copy(normalizeVolume = enabled) } },
            onReload = if (canReload) Player::reloadStream else null,
            preferences = { StreamingPreferences(settings) }, upgrading = s.isUpgrading)
    }
    val badge = s.audioQuality?.badge ?: if (s.isBuffering) "Loading audio…" else "Audio details"
    val interaction = rememberControlInteraction()
    val glass = isUtaloomGlass
    TextButton({ open = true }, Modifier.widthIn(min = 44.dp, max = if (glass && iconOnly) 44.dp else if (compact) 180.dp else 240.dp)
        .height(44.dp).desktopControl(interaction, if (glass) GlassCapsuleShape else GlassButtonShape)
        .semantics { contentDescription = "Audio quality: ${s.audioQuality?.label ?: badge}" },
        interactionSource = interaction, contentPadding = PaddingValues(horizontal = 4.dp, vertical = 0.dp)) {
        Icon(Icons.Default.GraphicEq, null, Modifier.size(16.dp))
        if (!iconOnly) {
            Spacer(Modifier.width(4.dp))
            Text(badge, style = MaterialTheme.typography.labelMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

@Composable
private fun VolumeControl(s: PlayerState, showSlider: Boolean = true) {
    var output by remember { mutableStateOf(false) }
    if (output) AudioOutputDialog(Player::audioOutputs, Player::selectAudioOutputDevice, { output = false })
    Row(verticalAlignment = Alignment.CenterVertically) {
        if (isUtaloomGlass) {
            val headphones = listOf("headphone", "headset", "earbud").any { s.audioOutput.name.contains(it, ignoreCase = true) }
            GlassPlayerButton(if (headphones) Icons.Default.Headphones else Icons.Default.Speaker,
                "Audio output: ${s.audioOutput.name}", diameter = 44.dp, iconSize = 21.dp) { output = true }
            GlassPlayerButton(if (s.muted || s.volume == 0) Icons.AutoMirrored.Filled.VolumeOff else Icons.AutoMirrored.Filled.VolumeUp,
                if (s.muted) "Unmute" else "Mute", diameter = 44.dp, iconSize = 22.dp, onClick = Player::toggleMute)
            if (showSlider) GlassPlayerSlider(if (s.muted) 0f else s.volume / 100f,
                { Player.setVolume((it * 100).toInt()) }, "Playback volume", Modifier.width(88.dp))
            return@Row
        }
        val outputInteraction = rememberControlInteraction()
        IconButton({ output = true }, Modifier.desktopControl(outputInteraction), interactionSource = outputInteraction) {
            val headphones = listOf("headphone", "headset", "earbud").any { s.audioOutput.name.contains(it, ignoreCase = true) }
            Icon(if (headphones) Icons.Default.Headphones else Icons.Default.Speaker, "Audio output: ${s.audioOutput.name}")
        }
        val muteInteraction = rememberControlInteraction()
        IconButton(Player::toggleMute, Modifier.desktopControl(muteInteraction), interactionSource = muteInteraction) {
            Icon(if (s.muted || s.volume == 0) Icons.AutoMirrored.Filled.VolumeOff else Icons.AutoMirrored.Filled.VolumeUp, tr(if (s.muted) "Unmute" else "Mute"))
        }
        if (showSlider) Slider(
            value = if (s.muted) 0f else s.volume / 100f,
            onValueChange = { Player.setVolume((it * 100).toInt()) },
            modifier = Modifier.width(88.dp).height(24.dp).semantics { contentDescription = "Playback volume" },
        )
    }
}

@Composable
internal fun SleepTimerButton(s: PlayerState, guest: Boolean, showRemaining: Boolean = true) {
    val settings by Stores.settings.state.collectAsState()
    var open by remember { mutableStateOf(false) }
    val remaining by produceState<Long?>(null, s.sleepTimerEndsAt) {
        while (true) {
            value = s.sleepTimerEndsAt?.let { (it - System.currentTimeMillis()).coerceAtLeast(0) }
            if (value == null) break
            delay(1000)
        }
    }
    val active = s.sleepTimerEndsAt != null || s.sleepTimerWaitingForTrackEnd
    Row(verticalAlignment = Alignment.CenterVertically) {
        if (isUtaloomGlass) {
            GlassPlayerButton(Icons.Default.Bedtime, "Sleep timer", enabled = !guest || active, active = active) { open = true }
        } else {
            val interaction = rememberControlInteraction()
            IconButton({ open = true }, enabled = !guest || active,
                modifier = Modifier.size(48.dp).desktopControl(interaction, enabled = !guest || active), interactionSource = interaction) {
                Icon(Icons.Default.Bedtime, tr("Sleep timer"), tint = if (active) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        if (showRemaining) {
            if (s.sleepTimerWaitingForTrackEnd) Text(tr("After this song"), style = MaterialTheme.typography.labelSmall)
            else remaining?.let { Text(formatTime(it), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary) }
        }
    }
    if (open) AlertDialog(
        onDismissRequest = { open = false },
        title = { Text(tr("Sleep timer")) },
        text = {
            VScrollBox(Modifier.heightIn(max = 400.dp)) {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    if (s.sleepTimerWaitingForTrackEnd) Text(tr("Playback stops after this song."))
                    else remaining?.let { Text(tr("Time remaining: ${formatTime(it)}")) }
                    if (!guest) {
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                            listOf(5, 10, 15, 30, 45, 60, 90).forEach { minutes ->
                                TextButton({ Player.setSleepTimer(minutes); open = false }, Modifier.heightIn(min = 44.dp)) { Text("$minutes min") }
                            }
                        }
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            Text(tr("Finish current song"), Modifier.weight(1f))
                            androidx.compose.material3.Switch(settings.sleepTimerStopAfterCurrentSong,
                                { checked -> Stores.settings.update { it.copy(sleepTimerStopAfterCurrentSong = checked) } },
                                Modifier.semantics { contentDescription = "Finish current song" })
                        }
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            Text(tr("Fade out during last 5 seconds"), Modifier.weight(1f))
                            androidx.compose.material3.Switch(settings.sleepTimerFadeOut,
                                { checked -> Stores.settings.update { it.copy(sleepTimerFadeOut = checked) } },
                                Modifier.semantics { contentDescription = "Fade out during last 5 seconds" })
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton({ open = false }) { Text(tr("Close")) } },
        dismissButton = { if (active) TextButton({ Player.setSleepTimer(null); open = false }) { Text(tr("Cancel timer")) } },
    )
}

@Composable
internal fun GuestBadge() = Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
    Icon(Icons.Default.Groups, null, Modifier.size(16.dp), tint = MaterialTheme.colorScheme.tertiary)
    Text(tr("Host controls playback"), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.tertiary)
}

/** One low floating dock. Transport stays left and the scrubber gets the remaining width. */
@Composable
private fun GlassPlaybackDock(
    s: PlayerState, guest: Boolean, activePage: PlayerPage,
    onOpenFull: () -> Unit, onOpenQueue: () -> Unit, onOpenLyrics: () -> Unit,
    onFullscreen: () -> Unit, onOpenMini: () -> Unit,
) {
    val song = s.current
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val width = maxWidth
        val narrow = width < 840.dp
        val gutter = if (narrow) 10.dp else 16.dp
        Row(Modifier.fillMaxWidth().padding(horizontal = gutter, vertical = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(gutter), verticalAlignment = Alignment.CenterVertically) {
            Transport(s, guest, big = false, modes = width >= 760.dp)
            Box(Modifier.weight(1f), contentAlignment = Alignment.Center) {
                Column(Modifier.widthIn(max = 820.dp).fillMaxWidth()) {
                    val interaction = rememberControlInteraction()
                    Row(
                        Modifier.fillMaxWidth().heightIn(min = 44.dp).clip(GlassButtonShape)
                            .clickable(enabled = song != null, interactionSource = interaction,
                                role = SemanticRole.Button, onClickLabel = "Open player",
                                indication = androidx.compose.foundation.LocalIndication.current, onClick = onOpenFull)
                            .desktopControl(interaction, enabled = song != null)
                            .semantics { contentDescription = "Open player" }.padding(horizontal = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.CenterHorizontally),
                    ) {
                        Thumb(song?.thumbnail, 40.dp, RoundedCornerShape(8.dp))
                        Column(Modifier.weight(1f, fill = false)) {
                            Text(tr(song?.title ?: "Nothing playing"), maxLines = 1, overflow = TextOverflow.Ellipsis,
                                style = MaterialTheme.typography.titleMedium)
                            if (guest) GuestBadge()
                            else if (!song?.artistText.isNullOrBlank()) Text(song.artistText, maxLines = 1,
                                overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                    SeekBar(enabled = !guest, Modifier.fillMaxWidth(), showQuality = false)
                }
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (width >= 1060.dp && song != null) LikeButton(song)
                AudioQualityButton(s, compact = true, iconOnly = true)
                if (width >= 650.dp) GlassPlayerButton(Icons.Default.Lyrics, "Lyrics",
                    enabled = song != null, active = activePage == PlayerPage.LYRICS,
                    diameter = 44.dp, iconSize = 22.dp, onClick = onOpenLyrics)
                GlassPlayerButton(Icons.AutoMirrored.Filled.QueueMusic, "Queue",
                    active = activePage == PlayerPage.QUEUE, diameter = 44.dp, iconSize = 22.dp, onClick = onOpenQueue)
                if (width >= 1060.dp) VolumeControl(s, showSlider = width >= 1280.dp)
                if (width >= 1180.dp) GlassPlayerButton(Icons.Default.PictureInPictureAlt, "Mini player",
                    diameter = 44.dp, iconSize = 22.dp, onClick = onOpenMini)
                FullscreenButton(false, onFullscreen)
            }
        }
    }
}

/** Bottom mini player. */
@Composable
fun PlayerBar(
    onOpenFull: () -> Unit,
    onOpenQueue: () -> Unit,
    onOpenLyrics: () -> Unit,
    onFullscreen: () -> Unit,
    onOpenMini: () -> Unit = { com.utaloom.platform.DesktopWindows.showMini() },
    short: Boolean = false,
    activePage: PlayerPage = PlayerPage.NOW_PLAYING,
) {
    val s = playerControls()
    val guest = isGuest()
    val song = s.current
    val glass = isUtaloomGlass
    val bar: @Composable () -> Unit = {
        Column(Modifier.fillMaxWidth()) {
            s.error?.let { err ->
                Row(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.errorContainer).padding(horizontal = 16.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(tr(err), Modifier.weight(1f), color = MaterialTheme.colorScheme.onErrorContainer, style = MaterialTheme.typography.bodySmall, maxLines = 2)
                    TextButton(Player::clearError) { Text(tr("Dismiss")) }
                }
            }
            if (glass) {
                GlassPlaybackDock(s, guest, activePage, onOpenFull, onOpenQueue, onOpenLyrics, onFullscreen, onOpenMini)
            } else BoxWithConstraints(Modifier.fillMaxWidth()) {
                val width = maxWidth
                val inline = short || width < 900.dp
                val roomy = width >= 1060.dp
                val large = !inline && width >= 1440.dp
                val coverSize = if (inline) 46.dp else (width * 0.052f).coerceIn(52.dp, 78.dp)
                val inset = (width * 0.014f).coerceIn(8.dp, 32.dp)
                Row(Modifier.fillMaxWidth().heightIn(min = if (inline) 80.dp else 104.dp).padding(horizontal = inset, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    val identityInteraction = rememberControlInteraction()
                    Row(
                        Modifier.width(width * if (inline) 0.265f else 0.28f).clip(RoundedCornerShape(12.dp))
                            .clickable(enabled = song != null, interactionSource = identityInteraction,
                                role = SemanticRole.Button, onClickLabel = "Open player",
                                indication = androidx.compose.foundation.LocalIndication.current, onClick = onOpenFull)
                            .desktopControl(identityInteraction, enabled = song != null)
                            .semantics { contentDescription = "Open player" }.padding(6.dp),
                        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Thumb(song?.thumbnail, coverSize)
                        Column(Modifier.weight(1f)) {
                            Text(tr(song?.title ?: "Nothing playing"), maxLines = 1, overflow = TextOverflow.Ellipsis,
                                style = if (large) MaterialTheme.typography.titleLarge else MaterialTheme.typography.titleMedium)
                            Text(song?.artistText.orEmpty(), maxLines = 1, overflow = TextOverflow.Ellipsis,
                                style = if (inline) MaterialTheme.typography.bodySmall else MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant)
                            if (guest) GuestBadge()
                        }
                        if (roomy && song != null) LikeButton(song)
                    }
                    if (inline) {
                        Transport(s, guest, big = false, modes = roomy)
                        SeekBar(enabled = !guest, Modifier.weight(1f).padding(horizontal = 10.dp))
                    } else {
                        Column(Modifier.weight(1f).padding(horizontal = inset), horizontalAlignment = Alignment.CenterHorizontally) {
                            Transport(s, guest, big = false)
                            SeekBar(enabled = !guest, Modifier.fillMaxWidth())
                        }
                    }
                    Row(
                        horizontalArrangement = Arrangement.End, verticalAlignment = Alignment.CenterVertically) {
                        if (width >= 650.dp) {
                            val interaction = rememberControlInteraction()
                            IconButton(onOpenLyrics, Modifier.desktopControl(interaction, enabled = song != null),
                                enabled = song != null, interactionSource = interaction) { Icon(Icons.Default.Lyrics, tr("Lyrics")) }
                        }
                        val queueInteraction = rememberControlInteraction()
                        IconButton(onOpenQueue, Modifier.desktopControl(queueInteraction), interactionSource = queueInteraction) {
                            Icon(Icons.AutoMirrored.Filled.QueueMusic, tr("Queue"))
                        }
                        if (width >= 1060.dp) VolumeControl(s, showSlider = width >= 1280.dp)
                        if (width >= 1180.dp) {
                            val interaction = rememberControlInteraction()
                            IconButton(onOpenMini, Modifier.desktopControl(interaction), interactionSource = interaction) {
                                Icon(Icons.Default.PictureInPictureAlt, tr("Mini player"))
                            }
                        }
                        FullscreenButton(false, onFullscreen)
                    }
                }
            }
        }
    }
    if (glass) {
        GlassChrome(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = if (short) 6.dp else 10.dp),
            shape = GlassCapsuleShape) { bar() }
    } else Surface(color = MaterialTheme.colorScheme.surfaceContainer, tonalElevation = 3.dp, content = bar)
}

/** Title and transport keep separate keyboard/accessibility actions, like Android's mini player. */
@Composable
fun CompactPlayer(onOpenFull: () -> Unit) = AndroidCompactPlayer(onOpenFull)

@Composable
fun MobilePlayerBar(onOpenFull: () -> Unit, onFullscreen: (() -> Unit)? = null) = AndroidCompactPlayer(onOpenFull, onFullscreen)

enum class PlayerPage { NOW_PLAYING, LYRICS, QUEUE }

@Composable
internal fun FullscreenButton(fullscreen: Boolean, onClick: () -> Unit) {
    if (isUtaloomGlass) {
        GlassPlayerButton(if (fullscreen) Icons.Default.FullscreenExit else Icons.Default.Fullscreen,
            if (fullscreen) "Exit full screen (Esc)" else "Full screen (F11)", diameter = 44.dp, onClick = onClick)
        return
    }
    val interaction = rememberControlInteraction()
    IconButton(onClick, Modifier.size(48.dp).desktopControl(interaction, CircleShape), interactionSource = interaction) {
        Icon(if (fullscreen) Icons.Default.FullscreenExit else Icons.Default.Fullscreen,
            tr(if (fullscreen) "Exit full screen (Esc)" else "Full screen (F11)"))
    }
}

@Composable
private fun MobileFullPlayer(onClose: () -> Unit, initialPage: PlayerPage, fullscreen: Boolean, onToggleFullscreen: () -> Unit) {
    val s by Player.state.collectAsState()
    val settings by Stores.settings.state.collectAsState()
    val guest = isGuest()
    var page by rememberSaveable(initialPage) { mutableStateOf(initialPage) }
    val canvasUrl = rememberCanvasUrl(s.current, settings.spotifyCanvasEnabled && LocalPlayerVisible.current && page == PlayerPage.NOW_PLAYING, settings.spotifySpDc)
    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Column(Modifier.fillMaxSize()) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClose) { Icon(Icons.Default.ExpandMore, tr("Close player")) }
                Column(Modifier.weight(1f)) {
                    Text(tr("Now playing"), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text(s.queueTitle ?: "Your queue", style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                if (settings.spotifySpDc != null) CanvasToggle(settings.spotifyCanvasEnabled)
                SleepTimerButton(s, guest)
                FullscreenButton(fullscreen, onToggleFullscreen)
            }
            PrimaryTabRow(selectedTabIndex = page.ordinal) {
                PlayerPage.entries.forEach { item ->
                    Tab(selected = page == item, onClick = { page = item }, text = {
                        Text(tr(when (item) { PlayerPage.NOW_PLAYING -> "Playing"; PlayerPage.LYRICS -> "Lyrics"; PlayerPage.QUEUE -> "Up next" }))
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
                    SeekBar(enabled = !guest, modifier = Modifier.fillMaxWidth().padding(top = 4.dp), compact = true)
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

/** Expanded player uses Android hierarchy at every breakpoint; wide screens only add a reading column. */
@Composable
fun FullPlayer(
    onClose: () -> Unit,
    fullscreen: Boolean,
    onToggleFullscreen: () -> Unit,
    compact: Boolean = false,
    initialPage: PlayerPage = PlayerPage.NOW_PLAYING,
    expanded: Boolean = true,
) {
    if (!expanded && !fullscreen) return
    // F11 changes the bounds of the existing window. Keep its player page and controls in place.
    val page = rememberSaveable(initialPage) { mutableStateOf(initialPage) }
    AndroidFullPlayer(onClose, fullscreen, onToggleFullscreen, compact, page)
}

// The player keeps its order until drop. Invert the move to look up a displayed row
// without copying the whole queue for every slot the pointer crosses.
private data class QueueMove(val from: Int, val to: Int) {
    fun originalIndex(slot: Int) = movedQueueIndex(slot, to, from)
}

private class QueueOrder(queue: List<Song>) {
    // Each occurrence has its own key, even if the exact same song is queued twice.
    var rows by mutableStateOf(queue.withIndex().toList())
        private set
    var preview by mutableStateOf<QueueMove?>(null)
        private set

    fun move(from: Int, to: Int) {
        preview = QueueMove(preview?.from ?: from, to)
    }

    fun matches(queue: List<Song>): Boolean =
        rows.size == queue.size && rows.indices.all { rows[it].value == queue[it] }

    private fun drop() {
        val move = preview ?: return
        preview = null
        if (move.from == move.to || Player.remoteControlled || !matches(Player.state.value.queue)) return
        rows = rows.toMutableList().apply { add(move.to, removeAt(move.from)) }
        Player.moveInQueue(move.from, move.to)
    }

    // draggableHandle's onDragStopped also fires on cancellation and disposal.
    // Only a real release should persist the move and notify Listen Together.
    val gestures = DragGestureDetector { start, end, cancel, drag ->
        coroutineScope {
            detectDragGestures(
                onDragStart = start,
                onDragEnd = { end(); drop() },
                onDragCancel = { cancel(); preview = null },
                onDrag = { change, delta ->
                    // Claim the event before the list's mouse scroll handler. On an immediate
                    // dispatcher the library's scroll loop must run after it enqueues the delta.
                    change.consume()
                    launch { drag(change, delta) }
                },
            )
        }
    }
}

/** Current queue with click-to-play, reorder and remove (host / solo only). */
@Composable
fun QueuePanel(modifier: Modifier = Modifier, compact: Boolean = false) {
    val s = playerControls()
    val guest = isGuest()
    var saveQueue by remember { mutableStateOf<List<Song>?>(null) }
    saveQueue?.let { snapshot ->
        SaveQueueDialog(snapshot, s.queueTitle.orEmpty(), { saveQueue = null })
    }
    Column(modifier.fillMaxSize()) {
        if (isUtaloomGlass) {
            Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 12.dp, top = 8.dp, bottom = 12.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(s.queueTitle ?: "Queue", style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(tr(if (s.queue.size == 1) "1 song" else "${s.queue.size} songs"),
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                if (s.queue.isNotEmpty()) GlassPlayerPair(
                    first = { QueueAction("Save") { saveQueue = s.queue.toList() } },
                    second = if (guest || s.queue.size <= 1) null else ({ QueueAction("Clear", Player::clearQueue) }),
                )
            }
        } else Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(s.queueTitle ?: "Queue", style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(tr("${s.queue.size} songs"), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (s.queue.isNotEmpty()) TextButton({ saveQueue = s.queue.toList() }) { Text(tr("Save")) }
            if (!guest && s.queue.size > 1) TextButton(Player::clearQueue) { Text(tr("Clear")) }
        }
        if (s.queue.isEmpty()) return@Column EmptyBox("Queue is empty", Icons.AutoMirrored.Filled.QueueMusic)
        QueueList(s, guest, compact)
    }
}

@Composable
private fun QueueList(s: PlayerState, guest: Boolean, compact: Boolean) {
    val list = rememberLazyListState()
    var order by remember(guest) { mutableStateOf(QueueOrder(s.queue)) }
    LaunchedEffect(s.queue) {
        if (!order.matches(s.queue)) order = QueueOrder(s.queue)
    }
    val reorder = key(order) {
        rememberReorderableLazyListState(list, scrollThreshold = 56.dp) { from, to ->
            order.move(from.index, to.index)
        }
    }
    LaunchedEffect(s.current) {
        if (s.index > 0 && !reorder.isAnyItemDragging) list.animateScrollToItem(s.index - 1)
    }
    val rows = order.rows
    val preview = order.preview
    fun indexAt(slot: Int) = preview?.originalIndex(slot) ?: slot
    VScrollColumn(state = list) {
        items(rows.size, key = { slot -> rows[indexAt(slot)].index }) { slot ->
            val i = indexAt(slot)
            val row = rows[i]
            ReorderableItem(reorder, key = row.index) { dragging ->
                val colors = MaterialTheme.colorScheme
                val lift by animateFloatAsState(if (dragging) 1f else 0f, label = "Queue row lift")
                val shape = RoundedCornerShape(10.dp)
                SongRow(
                    row.value,
                    inlineTrailing = true,
                    modifier = if (lift > 0f) Modifier.shadow(6.dp * lift, shape)
                        .background(colors.surfaceContainerHigh.copy(alpha = lift), shape) else Modifier,
                    onClick = { if (!guest) Player.skipTo(i) },
                    playing = i == s.index,
                    extraMenu = if (guest || !compact) null else ({ close ->
                        if (i > 0) MenuItem("Move up", Icons.Default.ArrowUpward) { Player.moveInQueue(i, i - 1); close() }
                        if (i < s.queue.lastIndex) MenuItem("Move down", Icons.Default.ArrowDownward) { Player.moveInQueue(i, i + 1); close() }
                        MenuItem("Remove from queue", Icons.Default.Close) { Player.removeFromQueue(i); close() }
                    }),
                    trailing = if (guest) null else ({
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            if (rows.size > 1) Box(
                                Modifier.size(44.dp).pointerHoverIcon(PointerIcon.Hand)
                                    .draggableHandle(dragGestureDetector = order.gestures),
                                contentAlignment = Alignment.Center,
                            ) {
                                Icon(Icons.Default.DragHandle, tr("Drag to reorder"), Modifier.size(20.dp),
                                    tint = if (dragging) colors.primary else colors.onSurfaceVariant)
                            }
                            IconButton({ Player.removeFromQueue(i) }, Modifier.size(44.dp)) {
                                Icon(Icons.Default.DeleteOutline, tr("Remove from queue"), Modifier.size(20.dp), tint = colors.onSurfaceVariant)
                            }
                        }
                    }),
                )
            }
        }
    }
}

@Composable
private fun QueueAction(label: String, onClick: () -> Unit) {
    val interaction = rememberControlInteraction()
    TextButton(onClick, Modifier.height(44.dp).desktopControl(interaction, GlassCapsuleShape),
        interactionSource = interaction, shape = GlassCapsuleShape, contentPadding = PaddingValues(horizontal = 10.dp)) {
        Text(tr(label), color = MaterialTheme.colorScheme.onSurface, style = MaterialTheme.typography.labelLarge)
    }
}

@Composable
private fun SaveQueueDialog(songs: List<Song>, initialName: String, onDismiss: () -> Unit) {
    var name by remember { mutableStateOf(initialName.take(200)) }
    val error = playlistNameError(name)
    AlertDialog(onDismissRequest = onDismiss, title = { Text(tr("Save queue as playlist")) }, text = {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(tr("Save {0} songs in their displayed order. Playback stays unchanged.", songs.distinctBy { it.id }.size))
            androidx.compose.material3.OutlinedTextField(name, { name = it.take(200) }, Modifier.fillMaxWidth(), label = { Text(tr("Playlist name")) }, singleLine = true,
                shape = if (isUtaloomGlass) GlassButtonShape else androidx.compose.material3.OutlinedTextFieldDefaults.shape,
                isError = name.isNotEmpty() && error != null, supportingText = { Text(error ?: "${name.trim().length}/200") })
        }
    }, confirmButton = { TextButton({
        val id = Library.createPlaylist(name.trim(), songs.distinctBy { it.id })
        onDismiss()
        Nav.go(Screen.LocalPlaylist(id))
    }, enabled = error == null) { Text(tr("Save playlist")) } }, dismissButton = { TextButton(onDismiss) { Text(tr("Cancel")) } })
}

/** Synced lyrics: auto-scrolls to the active line, click a line to seek (host / solo only). */
@Composable
fun LyricsPanel(modifier: Modifier = Modifier, compact: Boolean = false) {
    val s by Player.state.collectAsState()
    val settings by Stores.settings.state.collectAsState()
    val guest = isGuest()
    val glass = isUtaloomGlass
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
            Column(Modifier.padding(16.dp), horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(if (glass) 8.dp else 0.dp)) {
                if (glass) Icon(Icons.Default.Lyrics, null, Modifier.size(36.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                Text(result.exceptionOrNull()?.message?.let { "Couldn't load lyrics: $it" } ?: "No lyrics found", color = MaterialTheme.colorScheme.onSurfaceVariant)
                val retry = rememberControlInteraction()
                TextButton({ LyricsRepository.invalidate(song.id); reload++ },
                    if (glass) Modifier.heightIn(min = 44.dp).background(MaterialTheme.colorScheme.onSurface.copy(alpha = 0.08f), GlassCapsuleShape)
                        .desktopControl(retry, GlassCapsuleShape) else Modifier, interactionSource = retry) {
                    Text(tr("Retry"), color = if (glass) MaterialTheme.colorScheme.onSurface else LocalContentColor.current)
                }
            }
        }
    }
    if (shareDialog) LyricsShareDialog(song, ly) { shareDialog = false }
    val fontSize = settings.lyricsTextSize.sp
    val style = LyricStyle.copy(fontSize = fontSize, lineHeight = fontSize * 1.3f,
        letterSpacing = if (glass) (-0.3).sp else LyricStyle.letterSpacing)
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
            title = { Text(tr("Translate lyrics")) },
            text = {
                Text(
                    tr(if (provider == TranslationProvider.GOOGLE) {
                        "Send lyrics to Google Translate to translate into ${settings.lyricsTargetLanguage}? " +
                            "This is free and needs no API key, but the lyrics are sent to translate.googleapis.com."
                    } else {
                        "Send lyrics to DeepL to translate into ${settings.lyricsTargetLanguage}? " +
                            "This will use your personal API key and translation quota."
                    }),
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
                    Text(tr("Translate"))
                }
            },
            dismissButton = {
                TextButton(onClick = { showTranslateConfirm = false }) {
                    Text(tr("Cancel"))
                }
            },
        )
    }

    Column(modifier.fillMaxSize()) {
        val activeError = localError ?: translationError
        if (activeError != null) {
            Surface(
                color = MaterialTheme.colorScheme.errorContainer,
                shape = if (glass) GlassButtonShape else RoundedCornerShape(8.dp),
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp),
            ) {
                Row(
                    Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Icon(Icons.Default.Close, null, tint = MaterialTheme.colorScheme.onErrorContainer, modifier = Modifier.size(16.dp))
                    Text(tr(activeError), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onErrorContainer, modifier = Modifier.weight(1f))
                    TextButton(onClick = {
                        localError = null
                        if (translationError != null) LyricsTranslation.clear()
                    }) {
                        Text(tr("Dismiss"), color = MaterialTheme.colorScheme.onErrorContainer, style = MaterialTheme.typography.labelSmall)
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
            val playhead = rememberLyricPlayhead(s)
            val position = remember(playhead, lyricOffset) {
                derivedStateOf { (playhead.value + lyricOffset).coerceAtLeast(0) }
            }
            val items = remember(ly) { lyricItems(ly.lines) }
            // Focus = latest started line or gap. Background vocals never take focus, they light up with their line.
            val current by remember(ly, position) {
                derivedStateOf {
                    val target = position.value + 300
                    items.indexOfLast { (it.line < 0 || !ly.lines[it.line].background) && it.startMs <= target }
                }
            }
            // Like Android: lit only while being sung, so a finished line dims and duet lines can light together.
            val sung by remember(ly, position) {
                derivedStateOf(structuralEqualityPolicy()) { ly.activeLines(position.value) }
            }
            val list = rememberLazyListState()
            val hover = remember { MutableInteractionSource() }
            val hovered by hover.collectIsHoveredAsState()
            LaunchedEffect(song.id, current) { list.animateScrollToItem(current.coerceAtLeast(0)) }
            BoxWithConstraints(Modifier.weight(1f).then(if (glass) Modifier else Modifier.hoverable(hover))) {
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
                                if (i == current && position.value < item.endMs) {
                                    val pos = position.value
                                    InterludeDots((pos - item.startMs).toFloat() / (item.endMs - item.startMs), pos)
                                }
                            }
                            return@itemsIndexed
                        }
                        val line = ly.lines[item.line]
                        val active = item.line in sung
                        // Background vocals only show while they or their main line are sung.
                        val visible = !line.background || active || ly.mainOf(item.line) in sung
                        Box(Modifier.fillMaxWidth().animateContentSize()) {
                            if (visible) LyricRow(
                                line, active, distance = if (current < 0) i + 1 else abs(i - current),
                                position = position,
                                style = if (line.background) style.copy(fontSize = fontSize * 0.7f, lineHeight = fontSize * 0.9f, fontStyle = FontStyle.Italic) else style,
                                sharp = hovered || compact,
                                compact = compact,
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
            Text(tr("Source: ${ly.provider}"), Modifier.align(Alignment.CenterVertically), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp), itemVerticalAlignment = Alignment.CenterVertically) {
                TextButton({ shareDialog = true }) { Text(tr("Share"), style = MaterialTheme.typography.labelSmall) }
                if (ly.synced) TextButton({ offsetDialog = true }) { Text(tr("Timing"), style = MaterialTheme.typography.labelSmall) }
                if (isTranslating) {
                    CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
                    Text(tr("Translating..."), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                    TextButton(onClick = { LyricsTranslation.cancel() }) {
                        Text(tr("Cancel"), style = MaterialTheme.typography.labelSmall)
                    }
                } else if (translatedLines != null) {
                    TextButton(onClick = { LyricsTranslation.clear() }) {
                        Text(tr("Clear translation"), style = MaterialTheme.typography.labelSmall)
                    }
                } else {
                    TextButton(enabled = !settings.offlineMode, onClick = {
                        if (provider.requiresApiKey && settings.lyricsTranslationKey.isBlank()) {
                            localError = "Please enter your DeepL API key in Settings > Lyrics first, or switch the provider to Google Translate (free)."
                        } else {
                            showTranslateConfirm = true
                        }
                    }) {
                        Text(tr("Translate (${settings.lyricsTargetLanguage})"), style = MaterialTheme.typography.labelSmall)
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
    position: State<Long>,
    style: TextStyle,
    sharp: Boolean,
    compact: Boolean,
    romanized: String? = null,
    translated: String? = null,
    romanizeAsMain: Boolean = false,
    onClick: (() -> Unit)?,
) {
    val glass = isUtaloomGlass
    val colors = MaterialTheme.colorScheme
    val interaction = rememberControlInteraction()
    val rowHovered by interaction.collectIsHoveredAsState()
    val rowFocused by interaction.collectIsFocusedAsState()
    val reviewing = rowHovered || rowFocused
    val d = distance.coerceIn(1, 4)
    val motion = spring<Float>(dampingRatio = 0.8f, stiffness = 120f)
    val scale by animateFloatAsState(if (active) 1f else 0.94f, motion)
    val color by animateColorAsState(
        if (glass && !active) lerp(colors.onSurfaceVariant, colors.primary, 0.42f) else colors.onSurface,
        label = "Lyric color",
    )
    val alpha by animateFloatAsState(when {
        active -> 1f
        glass && reviewing -> 0.88f
        glass -> 0.73f - d * 0.045f
        sharp -> 0.5f
        else -> 0.42f - distance.coerceAtMost(4) * 0.05f
    }, motion)
    // Glass: soften only inactive lines, less on a narrow panel. Hover/focus clears just that row.
    val blur by animateDpAsState(when {
        active -> 0.dp
        glass && reviewing -> 0.dp
        glass && compact -> (0.4f + d * 0.20f).dp
        glass -> (0.7f + d * 0.35f).dp
        sharp -> 0.dp
        else -> (distance.coerceAtMost(4) * 1.2f).dp
    }, spring(stiffness = 120f))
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
            .then(if (onClick != null && glass) Modifier.desktopControl(interaction).clickable(
                interactionSource = interaction, indication = androidx.compose.foundation.LocalIndication.current,
                onClickLabel = "Play from this lyric", role = SemanticRole.Button, onClick = onClick,
            ) else if (onClick != null) Modifier.clickable(onClick = onClick) else if (glass) Modifier.hoverable(interaction) else Modifier)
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
                        val groups = remember(line) { lyricWordGroups(line.text, line.words) }
                        for (w in groups) KaraokeWord(w, position, style, color, rtl)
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
                color = if (glass) MaterialTheme.colorScheme.onSurfaceVariant else color.copy(alpha = if (active) 0.80f else 0.60f),
                textAlign = textAlign,
            )
        }
        if (!translated.isNullOrBlank()) {
            Spacer(Modifier.height(3.dp))
            Text(
                translated,
                style = style.copy(fontSize = style.fontSize * 0.65f, lineHeight = style.lineHeight * 0.65f, fontWeight = FontWeight.Normal, fontStyle = FontStyle.Italic),
                color = MaterialTheme.colorScheme.primary.copy(alpha = if (glass) 1f else if (active) 0.95f else 0.70f),
                textAlign = textAlign,
            )
        }
    }
}

/** A word fills left to right with a soft edge, lifts slightly as it is sung, and glows when held long. */
@Composable
private fun KaraokeWord(sylls: List<LyricWord>, position: State<Long>, style: TextStyle, color: Color, rtl: Boolean = false) {
    val text = remember(sylls) { sylls.joinToString("") { it.text } }
    val start = sylls.first().startMs
    val dur = sylls.last().endMs - start
    // A word only changes while filling or rising. Leave the rest of the line untouched.
    val pos by remember(position, start, dur) {
        derivedStateOf { position.value.coerceIn(start, start + dur.coerceAtLeast(250)) }
    }
    var lit = 0f
    for (w in sylls) {
        val f = ((pos - w.startMs).toFloat() / (w.endMs - w.startMs).coerceAtLeast(1)).coerceIn(0f, 1f)
        lit += f * w.text.length
        if (f < 1f) break
    }
    val p = lit / text.length.coerceAtLeast(1)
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
        tr(text),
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
