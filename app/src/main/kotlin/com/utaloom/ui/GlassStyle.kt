package com.utaloom.ui

import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.BlurredEdgeTreatment
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.unit.dp

@Composable
internal fun Modifier.headerButton(): Modifier {
    if (!isUtaloomGlass) return size(48.dp)
    val colors = MaterialTheme.colorScheme
    return size(44.dp).clip(CircleShape).background(colors.surfaceContainer)
        .border(0.5.dp, glassRim(colors.surface.luminance() < 0.5f), CircleShape)
}

// Light strikes the upper left and catches the opposite edge of the glass.
private fun glassRim(dark: Boolean) = Brush.linearGradient(
    0f to Color.White.copy(alpha = if (dark) 0.34f else 0.92f),
    0.31f to Color.White.copy(alpha = if (dark) 0.09f else 0.48f),
    0.68f to Color.Black.copy(alpha = if (dark) 0.10f else 0.06f),
    1f to Color.White.copy(alpha = if (dark) 0.22f else 0.84f),
)

internal const val GlassScrimAlpha = 0.88f
internal fun glassHighlightAlpha(dark: Boolean) = if (dark) 0.04f else 0.32f

/** Frosted playback and navigation controls share the player's cached, softened artwork. */
@Composable
internal fun GlassChrome(
    modifier: Modifier = Modifier,
    shape: Shape = GlassGroupShape,
    content: @Composable BoxScope.() -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val dark = colors.surface.luminance() < 0.5f
    val artwork = LocalPlayerBackdrop.current
    val rim = remember(dark) { glassRim(dark) }
    val highlight = remember(dark) {
        Brush.verticalGradient(0f to Color.White.copy(alpha = glassHighlightAlpha(dark)), 0.72f to Color.Transparent)
    }
    // Cached art supplies depth; the neutral scrim bounds contrast even on white album covers.
    Box(modifier.shadow(8.dp, shape, clip = false, ambientColor = Color.Black.copy(alpha = 0.11f),
        spotColor = Color.Black.copy(alpha = 0.14f)).clip(shape).background(colors.surface)
        .border(0.75.dp, rim, shape)) {
        Crossfade(artwork, modifier = Modifier.matchParentSize(), animationSpec = tween(480), label = "Glass artwork") { art ->
            art?.draw(Modifier.fillMaxSize().blur(14.dp, edgeTreatment = BlurredEdgeTreatment.Unbounded), 1f)
        }
        Box(Modifier.matchParentSize().background(colors.surfaceContainer.copy(alpha = GlassScrimAlpha)).background(highlight))
        content()
    }
}

private class GlassFocusInput {
    val pointerTarget = mutableStateOf<MutableInteractionSource?>(null)
}
private val LocalGlassFocusInput = staticCompositionLocalOf<GlassFocusInput?> { null }

@Composable
internal fun GlassFocusScope(enabled: Boolean = true, content: @Composable () -> Unit) {
    val input = remember { GlassFocusInput() }
    CompositionLocalProvider(LocalGlassFocusInput provides input.takeIf { enabled }) {
        Box(Modifier.onPreviewKeyEvent {
            if (it.type == KeyEventType.KeyDown) input.pointerTarget.value = null
            false
        }, propagateMinConstraints = true) { content() }
    }
}

/** Make focus visible for keyboard users without painting an accent ring after a mouse click. */
@Composable
internal fun Modifier.glassFocusBorder(
    interaction: MutableInteractionSource,
    shape: Shape,
    color: Color,
): Modifier {
    val input = LocalGlassFocusInput.current ?: return this
    val focused by interaction.collectIsFocusedAsState()
    val visible = focused && input.pointerTarget.value !== interaction
    return this.pointerInput(interaction, input) {
        awaitPointerEventScope {
            while (true) {
                // Observe, but do not consume, the press before the control can take focus.
                if (awaitPointerEvent(PointerEventPass.Initial).type == PointerEventType.Press) {
                    input.pointerTarget.value = interaction
                }
            }
        }
    }.then(if (visible) Modifier.border(2.dp, color, shape) else Modifier)
}

/** Reuse native buttons and their semantics; add keyboard focus and desktop hover affordance. */
@Composable
internal fun Modifier.desktopControl(
    interaction: MutableInteractionSource,
    shape: Shape = GlassButtonShape,
    enabled: Boolean = true,
    focusColor: Color = MaterialTheme.colorScheme.primary,
): Modifier {
    val hovered by interaction.collectIsHoveredAsState()
    val pressed by interaction.collectIsPressedAsState()
    val colors = MaterialTheme.colorScheme
    if (!enabled) return this
    var result = pointerHoverIcon(PointerIcon.Hand)
    if (isUtaloomGlass) {
        val scale by animateFloatAsState(if (pressed) 0.964f else if (hovered) 1.018f else 1f, tween(140), label = "Glass response")
        val alpha by animateFloatAsState(if (pressed) 0.14f else if (hovered) 0.08f else 0f, tween(180), label = "Glass reflection")
        result = result.graphicsLayer { scaleX = scale; scaleY = scale }
            .background(Brush.linearGradient(listOf(colors.onSurface.copy(alpha = alpha), Color.Transparent)), shape)
    } else if (pressed || hovered) result = result.background(colors.onSurface.copy(alpha = if (pressed) 0.14f else 0.07f), shape)
    return result.glassFocusBorder(interaction, shape, focusColor)
}

@Composable
internal fun rememberControlInteraction() = remember { MutableInteractionSource() }
