package com.utaloom.ui

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.collectIsDraggedAsState
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.FastForward
import androidx.compose.material.icons.rounded.FastRewind
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.utaloom.playback.Player
import com.utaloom.playback.PlayerState

/** A quiet control on the sleeve. A filled circle also marks an active mode without relying on hue. */
@Composable
internal fun GlassPlayerButton(
    icon: ImageVector,
    label: String,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    active: Boolean? = null,
    diameter: Dp = 48.dp,
    iconSize: Dp = 24.dp,
    buffering: Boolean = false,
    onClick: () -> Unit,
) {
    val interaction = rememberControlInteraction()
    val colors = MaterialTheme.colorScheme
    val fill by animateColorAsState(
        if (active == true) colors.onSurface.copy(alpha = 0.13f) else Color.Transparent,
        animationSpec = tween(150), label = "Playback mode",
    )
    val ink = when {
        !enabled -> colors.onSurface.copy(alpha = 0.38f)
        active == true -> colors.primary
        active == false -> colors.onSurfaceVariant
        else -> colors.onSurface
    }
    Box(
        modifier = modifier.size(diameter).clip(CircleShape).background(fill)
            .clickable(interactionSource = interaction, indication = androidx.compose.foundation.LocalIndication.current,
                enabled = enabled, role = Role.Button, onClick = onClick)
            .desktopControl(interaction, CircleShape, enabled)
            .semantics {
                contentDescription = label
                if (active != null) selected = active
            },
        contentAlignment = Alignment.Center,
    ) {
        if (buffering) CircularProgressIndicator(Modifier.size(iconSize), strokeWidth = 2.dp, color = ink)
        Icon(icon, null, Modifier.size(if (buffering) iconSize * 0.65f else iconSize), tint = ink)
    }
}

/** Shared transport glyphs in the compact strip, desktop dock, mini window and full player. */
@Composable
internal fun GlassTransportButtons(
    state: PlayerState,
    guest: Boolean,
    diameter: Dp = 48.dp,
    playSize: Dp = 38.dp,
    skipSize: Dp = 28.dp,
    previous: Boolean = true,
) {
    val enabled = !guest && state.current != null
    if (previous) GlassPlayerButton(Icons.Rounded.FastRewind, "Previous", enabled = enabled,
        diameter = diameter, iconSize = skipSize, onClick = Player::previous)
    GlassPlayerButton(if (state.isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
        if (state.isPlaying) "Pause" else "Play", enabled = enabled, diameter = diameter,
        iconSize = playSize, buffering = state.isBuffering, onClick = Player::playPause)
    GlassPlayerButton(Icons.Rounded.FastForward, "Next", enabled = enabled && state.hasNext,
        diameter = diameter, iconSize = skipSize) { Player.next() }
}

/** A paired command shares one low-contrast surface, with a short inset divider between hit areas. */
@Composable
internal fun GlassPlayerPair(first: @Composable () -> Unit, second: (@Composable () -> Unit)?) {
    val ink = MaterialTheme.colorScheme.onSurface
    Row(Modifier.clip(GlassCapsuleShape).background(ink.copy(alpha = 0.10f)),
        verticalAlignment = Alignment.CenterVertically) {
        first()
        if (second != null) {
            Spacer(Modifier.width(1.dp).height(20.dp).background(ink.copy(alpha = 0.16f)))
            second()
        }
    }
}

/**
 * The Android Glass player has a flat, uninterrupted timeline. Keep the desktop Slider's native
 * keyboard and drag behavior, exposing a round thumb when the user reaches for it.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun GlassPlayerSlider(
    value: Float,
    onValueChange: (Float) -> Unit,
    label: String,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    onValueChangeFinished: (() -> Unit)? = null,
    accent: Boolean = false,
) {
    val interaction = rememberControlInteraction()
    val hovered by interaction.collectIsHoveredAsState()
    val focused by interaction.collectIsFocusedAsState()
    val pressed by interaction.collectIsPressedAsState()
    val dragged by interaction.collectIsDraggedAsState()
    val engaged = enabled && (hovered || focused || pressed || dragged)
    val colors = MaterialTheme.colorScheme
    val ink = when {
        !enabled -> colors.onSurface.copy(alpha = 0.38f)
        accent -> colors.primary
        else -> colors.onSurface
    }
    Slider(
        value = value,
        onValueChange = onValueChange,
        onValueChangeFinished = onValueChangeFinished,
        interactionSource = interaction,
        enabled = enabled,
        modifier = modifier.height(44.dp)
            .pointerHoverIcon(if (enabled) PointerIcon.Hand else PointerIcon.Default)
            .hoverable(interaction, enabled)
            .then(if (enabled) Modifier.glassFocusBorder(interaction, GlassCapsuleShape, colors.primary) else Modifier)
            .semantics { contentDescription = label },
        thumb = {
            // Keep the measured width fixed so hovering never moves the seek target.
            Box(Modifier.size(12.dp).background(if (engaged) ink else Color.Transparent, CircleShape))
        },
        track = { state ->
            Box(Modifier.fillMaxWidth().height(if (engaged) 6.dp else 5.dp).clip(CircleShape)
                .background(colors.onSurface.copy(alpha = if (enabled) 0.24f else 0.12f))) {
                Box(Modifier.fillMaxWidth(state.value.coerceIn(0f, 1f)).fillMaxHeight().background(ink, CircleShape))
            }
        },
    )
}
