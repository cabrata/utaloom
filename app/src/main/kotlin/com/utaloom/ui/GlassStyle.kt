package com.utaloom.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage

val GlassGroupShape = RoundedCornerShape(28.dp)
val GlassButtonShape = RoundedCornerShape(14.dp)

/** Only navigation uses frosting. Actual cover art is blurred, never labels or a blank surface. */
@Composable
internal fun GlassChrome(artwork: String?, modifier: Modifier = Modifier, content: @Composable BoxScope.() -> Unit) {
    val colors = MaterialTheme.colorScheme
    Box(modifier.clip(GlassGroupShape).background(colors.surfaceContainerLow)
        .border(1.dp, colors.outlineVariant.copy(alpha = 0.65f), GlassGroupShape)) {
        if (!artwork.isNullOrBlank()) AsyncImage(
            artwork, null, Modifier.matchParentSize().blur(28.dp), contentScale = ContentScale.Crop,
        )
        Box(Modifier.matchParentSize().background(colors.surfaceContainerLow.copy(alpha = 0.92f)))
        content()
    }
}

/** Reuse native buttons and their semantics; add persistent keyboard focus and desktop hover affordance. */
@Composable
internal fun Modifier.desktopControl(
    interaction: MutableInteractionSource,
    shape: Shape = GlassButtonShape,
    enabled: Boolean = true,
): Modifier {
    val focused by interaction.collectIsFocusedAsState()
    val hovered by interaction.collectIsHoveredAsState()
    return this.pointerHoverIcon(if (enabled) PointerIcon.Hand else PointerIcon.Default)
        .background(if (hovered && enabled) MaterialTheme.colorScheme.onSurface.copy(alpha = 0.06f) else Color.Transparent, shape)
        .border(if (focused) 2.dp else 0.dp, if (focused) MaterialTheme.colorScheme.primary else Color.Transparent, shape)
}

@Composable
internal fun rememberControlInteraction() = remember { MutableInteractionSource() }
