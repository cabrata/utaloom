package com.utaloom.ui

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp

private val LocalGroupedPreference = staticCompositionLocalOf { false }

/** Android Glass uses one continuous surface, with separators starting at the text column. */
@Composable
internal fun GlassPreferenceGroup(title: String, withIcons: Boolean, content: @Composable ColumnScope.() -> Unit) {
    val colors = MaterialTheme.colorScheme
    Column(Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp - scrollBarReserve, top = 16.dp)) {
        Text(tr(title), Modifier.padding(start = 16.dp, end = 16.dp, bottom = 7.dp).semantics { heading() },
            style = MaterialTheme.typography.labelMedium, color = colors.onSurfaceVariant)
        Box(Modifier.fillMaxWidth().clip(GlassGroupShape).background(colors.surfaceContainer)) {
            // Opaque cells expose this strip only through their single-pixel gaps. Conditional
            // controls and multi-row sections therefore need no first/last bookkeeping.
            Box(Modifier.matchParentSize().padding(start = if (withIcons) 60.dp else 16.dp, end = 16.dp)
                .background(colors.outlineVariant))
            CompositionLocalProvider(LocalGroupedPreference provides true) {
                Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(
                    with(LocalDensity.current) { 1.toDp() }
                ), content = content)
            }
        }
    }
}

@Composable
internal fun GlassPreferenceRow(
    title: String,
    description: String,
    icon: ImageVector?,
    interaction: MutableInteractionSource,
    modifier: Modifier,
    enabled: Boolean = true,
    trailing: @Composable () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val base = if (LocalGroupedPreference.current) Modifier.background(colors.surfaceContainer) else Modifier
    // Keep the full cell clickable. Only the hover fill and keyboard ring sit inside the group.
    Row(
        base.fillMaxWidth().then(modifier).padding(4.dp)
            .desktopControl(interaction, MaterialTheme.shapes.medium, enabled)
            .padding(horizontal = 12.dp, vertical = 6.dp).heightIn(min = 44.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (icon != null) {
            Box(Modifier.size(32.dp).background(colors.primary.copy(alpha = 0.12f), RoundedCornerShape(8.dp)),
                contentAlignment = Alignment.Center) {
                Icon(icon, null, Modifier.size(20.dp), tint = colors.primary)
            }
            Spacer(Modifier.width(12.dp))
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(tr(title), style = MaterialTheme.typography.bodyLarge, color = if (enabled) colors.onSurface else colors.onSurfaceVariant)
            if (description.isNotBlank()) {
                Text(tr(description), style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant)
            }
        }
        Spacer(Modifier.width(8.dp))
        trailing()
    }
}

/** The row owns focus, hit-testing and switch semantics. Only the thumb and track are drawn here. */
@Composable
internal fun GlassPreferenceSwitch(checked: Boolean, enabled: Boolean, interaction: MutableInteractionSource) {
    val pressed by interaction.collectIsPressedAsState()
    val dark = MaterialTheme.colorScheme.surface.luminance() < 0.5f
    val track by animateColorAsState(when {
        !checked -> Color(0xFF8E8E93).copy(alpha = if (dark) 0.40f else 0.28f)
        dark -> Color(0xFF30D158)
        else -> Color(0xFF34C759)
    }, tween(150))
    val thumbWidth by animateDpAsState(if (pressed) 44.dp else 40.dp, tween(100))
    val position by animateFloatAsState(if (checked) 1f else 0f, tween(160))
    Box(Modifier.size(64.dp, 28.dp).alpha(if (enabled) 1f else 0.45f).background(track, CircleShape),
        contentAlignment = Alignment.CenterStart) {
        // Keep the outer edge fixed while the thumb extends toward its destination.
        val offset = (60.dp - thumbWidth) * position
        Box(Modifier.offset(x = 2.dp + offset).size(thumbWidth, 24.dp)
            .shadow(2.dp, CircleShape).background(Color.White, CircleShape))
    }
}
