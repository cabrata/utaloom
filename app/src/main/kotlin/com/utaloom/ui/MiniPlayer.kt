package com.utaloom.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.*
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.utaloom.data.Library
import com.utaloom.data.Stores
import com.utaloom.playback.Player

/** The same player and queue as the main window. Closing this view never stops playback. */
@Composable
fun MiniPlayer(onShowMain: () -> Unit) {
    val s = playerControls()
    val settings by Stores.settings.state.collectAsState()
    val library by Stores.library.state.collectAsState()
    val song = s.current
    val guest = Player.remoteControlled
    val dark = when (settings.darkMode) { "dark", "black" -> true; "light" -> false; else -> isSystemInDarkTheme() }
    val glass = settings.appStyle == "glass"
    val art = if (glass) rememberPlayerBackdrop(song?.thumbnail, settings.offlineMode) else null
    val seed = if (settings.dynamicColor) art?.seed ?: DefaultSeed else DefaultSeed
    UtaloomTheme(seed, dark) {
        val body: @Composable () -> Unit = {
            BoxWithConstraints(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                val short = maxHeight < 300.dp
                val artSize = (maxHeight - 232.dp).coerceIn(56.dp, minOf(maxWidth * 0.33f, 144.dp).coerceAtLeast(56.dp))
                VScrollBox(Modifier.widthIn(max = 640.dp).fillMaxSize(), contentAlignment = Alignment.Center) {
                    Column(Modifier.fillMaxWidth().padding(start = 16.dp, end = if (glass) 8.dp else 4.dp, top = 8.dp, bottom = 8.dp),
                        verticalArrangement = Arrangement.spacedBy(if (short) 4.dp else 8.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            if (glass) Thumb(song?.thumbnail, artSize, glassShape(16.dp))
                            else Thumb(song?.thumbnail, artSize)
                            Column(Modifier.weight(1f)) {
                                Text(tr(song?.title ?: "Nothing playing"), maxLines = if (short) 1 else 2, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleMedium)
                                if (!glass || !song?.artistText.isNullOrBlank()) Text(song?.artistText.orEmpty(), maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    color = if (glass) MaterialTheme.colorScheme.onSurfaceVariant else LocalContentColor.current,
                                    style = if (glass) MaterialTheme.typography.bodyMedium else MaterialTheme.typography.bodySmall)
                            }
                            if (glass) GlassPlayerButton(Icons.AutoMirrored.Filled.OpenInNew, "Show Utaloom",
                                diameter = 44.dp, iconSize = 22.dp, onClick = onShowMain)
                            else IconButton(onShowMain) { Icon(Icons.AutoMirrored.Filled.OpenInNew, tr("Show Utaloom")) }
                        }
                        MiniTimeline(guest, glass, gap = if (short) 4 else 8)
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                            val liked = library.liked.any { it.id == song?.id }
                            val likeIcon = if (liked) Icons.Default.Favorite else Icons.Default.FavoriteBorder
                            val likeLabel = if (liked) "Unlike" else "Like"
                            if (glass) {
                                GlassPlayerButton(likeIcon, likeLabel, enabled = song != null, active = liked) { song?.let(Library::toggleLike) }
                                GlassTransportButtons(s, guest)
                            } else {
                                val transportEnabled = song != null && !guest
                                val playIcon = if (s.isPlaying) Icons.Default.Pause else Icons.Default.PlayArrow
                                val playLabel = if (s.isPlaying) "Pause" else "Play"
                                IconButton({ song?.let(Library::toggleLike) }, enabled = song != null) { Icon(likeIcon, likeLabel) }
                                IconButton(Player::previous, enabled = transportEnabled) { Icon(Icons.Default.SkipPrevious, tr("Previous")) }
                                FilledIconButton(Player::playPause, Modifier.size(48.dp), enabled = transportEnabled) {
                                    if (s.isBuffering) CircularProgressIndicator(Modifier.size(22.dp), strokeWidth = 2.dp)
                                    else Icon(playIcon, playLabel)
                                }
                                IconButton({ Player.next() }, enabled = s.hasNext && !guest) { Icon(Icons.Default.SkipNext, tr("Next")) }
                            }
                            val pinInteraction = rememberControlInteraction()
                            IconToggleButton(settings.miniPlayerAlwaysOnTop, {
                                // A second press can arrive before the previous frame has been recomposed.
                                Stores.settings.update { it.copy(miniPlayerAlwaysOnTop = !it.miniPlayerAlwaysOnTop) }
                            }, interactionSource = pinInteraction, modifier = if (glass) Modifier.size(48.dp)
                                .background(if (settings.miniPlayerAlwaysOnTop) MaterialTheme.colorScheme.onSurface.copy(alpha = 0.13f) else Color.Transparent, CircleShape)
                                .desktopControl(pinInteraction, CircleShape) else Modifier) {
                                Icon(Icons.Default.PushPin, tr("Always on top"), tint = if (settings.miniPlayerAlwaysOnTop) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            val icon = if (s.muted) Icons.AutoMirrored.Filled.VolumeOff else Icons.AutoMirrored.Filled.VolumeUp
                            val label = if (s.muted) "Unmute" else "Mute"
                            val volume = if (s.muted) 0f else s.volume / 100f
                            if (glass) {
                                GlassPlayerButton(icon, label, iconSize = 22.dp, onClick = Player::toggleMute)
                                GlassPlayerSlider(volume, { Player.setVolume((it * 100).toInt()) }, "Mini player volume", Modifier.weight(1f))
                            } else {
                                IconButton(Player::toggleMute) { Icon(icon, label) }
                                Slider(volume, { Player.setVolume((it * 100).toInt()) }, Modifier.weight(1f).semantics { contentDescription = "Mini player volume" })
                            }
                        }
                        if (guest) Text(tr("Host controls playback"), style = MaterialTheme.typography.labelSmall)
                        s.error?.let { Text(tr(it), maxLines = 2, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
                    }
                }
            }
        }
        if (art != null) GlassPlayerSurface(art, settings.playerBackgroundStyle, body)
        else Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.surfaceContainer, content = body)
    }
}

/** Keep playback ticks out of the detached player's artwork and controls. */
@Composable
private fun MiniTimeline(guest: Boolean, glass: Boolean, gap: Int) {
    val s by Player.state.collectAsState()
    var dragging by remember(s.current?.id) { mutableStateOf(false) }
    var target by remember { mutableFloatStateOf(0f) }
    val duration = s.durationMs.coerceAtLeast(1)
    val enabled = s.current != null && s.durationMs > 0 && !guest
    val progress = if (dragging) target else (s.positionMs.toFloat() / duration).coerceIn(0f, 1f)
    val change: (Float) -> Unit = { dragging = true; target = it }
    val commit: () -> Unit = {
        if (dragging && enabled && !Player.remoteControlled) Player.seekTo((target * duration).toLong())
        dragging = false
    }
    val label = "Mini player playback position"
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(if (glass) 0.dp else gap.dp)) {
        if (glass) GlassPlayerSlider(progress, change, label, Modifier.fillMaxWidth().height(28.dp), enabled, commit)
        else Slider(progress, change, Modifier.fillMaxWidth().height(24.dp).semantics { contentDescription = label },
            enabled = enabled, onValueChangeFinished = commit)
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(formatTime(if (dragging) (target * duration).toLong() else s.positionMs), style = MaterialTheme.typography.labelSmall)
            Text(formatTime(s.durationMs), style = MaterialTheme.typography.labelSmall)
        }
    }
}
