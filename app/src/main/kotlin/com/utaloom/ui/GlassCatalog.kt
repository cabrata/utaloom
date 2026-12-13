package com.utaloom.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Shuffle
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp

/** Compact chips like Android Glass, with a taller hit area on desktop and touchscreens. */
@Composable
internal fun GlassCatalogAction(
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    icon: ImageVector? = null,
    selected: Boolean? = null,
    enabled: Boolean = true,
    dropdown: Boolean = false,
) {
    val colors = MaterialTheme.colorScheme
    val interaction = rememberControlInteraction()
    val action = if (selected == null) {
        Modifier.clickable(interaction, indication = null, enabled = enabled, role = Role.Button, onClick = onClick)
    } else {
        Modifier.selectable(selected, interaction, indication = null, enabled = enabled, role = Role.Tab, onClick = onClick)
    }
    val ink = when {
        !enabled -> colors.onSurfaceVariant
        selected == true -> colors.onPrimary
        else -> colors.onSurface
    }
    Row(
        modifier.then(action).heightIn(min = 44.dp).padding(vertical = 5.dp)
            .clip(GlassCapsuleShape)
            .background(if (selected == true) colors.primary else colors.surfaceVariant)
            .desktopControl(interaction, GlassCapsuleShape, enabled,
                focusColor = if (selected == true) colors.onPrimary else colors.primary)
            .padding(start = 12.dp, end = if (dropdown) 8.dp else 12.dp, top = 5.dp, bottom = 5.dp),
        horizontalArrangement = Arrangement.spacedBy(5.dp, Alignment.CenterHorizontally),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (icon != null) Icon(icon, null, Modifier.size(18.dp), tint = ink)
        Text(tr(label), style = MaterialTheme.typography.labelLarge,
            fontWeight = if (selected == true) FontWeight.Bold else FontWeight.Medium,
            color = ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
        if (dropdown) Icon(Icons.Default.ArrowDropDown, null, Modifier.size(18.dp), tint = ink)
    }
}

@Composable
internal fun GlassCatalogTransport(
    enabled: Boolean,
    onPlay: () -> Unit,
    onShuffle: () -> Unit,
    actions: @Composable RowScope.() -> Unit,
) {
    Row(Modifier.widthIn(max = 420.dp).fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.CenterVertically) {
        GlassCatalogIcon(Icons.Default.Shuffle, "Shuffle", onShuffle, enabled)
        GlassCatalogPlay(onPlay, Modifier.weight(1f), enabled)
        actions()
    }
}

/** Android's detail header reserves the strongest contrast for the play action. */
@Composable
internal fun GlassCatalogPlay(onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true) {
    val interaction = rememberControlInteraction()
    val colors = MaterialTheme.colorScheme
    Button(
        onClick, modifier.heightIn(min = 48.dp).desktopControl(interaction, GlassCapsuleShape, enabled),
        enabled = enabled, shape = GlassCapsuleShape, interactionSource = interaction,
        colors = ButtonDefaults.buttonColors(containerColor = colors.onSurface, contentColor = colors.surface),
        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp),
    ) {
        Icon(Icons.Default.PlayArrow, null, Modifier.size(22.dp))
        Spacer(Modifier.width(6.dp))
        Text(tr("Play"), style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
internal fun GlassCatalogIcon(
    icon: ImageVector,
    label: String,
    onClick: () -> Unit,
    enabled: Boolean = true,
    tint: Color = MaterialTheme.colorScheme.onSurface,
) {
    val interaction = rememberControlInteraction()
    FilledTonalIconButton(
        onClick, Modifier.size(48.dp).desktopControl(interaction, CircleShape, enabled),
        enabled = enabled, shape = CircleShape, interactionSource = interaction,
        colors = IconButtonDefaults.filledTonalIconButtonColors(
            containerColor = MaterialTheme.colorScheme.surfaceVariant,
            contentColor = tint,
        ),
    ) { Icon(icon, label, Modifier.size(22.dp)) }
}
