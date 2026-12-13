package com.utaloom.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp

@Composable
internal fun SettingsGroup(title: String, withIcons: Boolean = false, content: @Composable ColumnScope.() -> Unit) {
    if (isUtaloomGlass) {
        GlassPreferenceGroup(title, withIcons, content)
        return
    }
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(tr(title), Modifier.padding(start = 4.dp, top = 8.dp).semantics { heading() },
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.primary)
        Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(24.dp)),
            verticalArrangement = Arrangement.spacedBy(4.dp), content = content)
    }
}

@Composable
internal fun SettingsBlock(content: @Composable ColumnScope.() -> Unit) {
    if (isUtaloomGlass) {
        Column(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surfaceContainer), content = content)
        return
    }
    Surface(Modifier.fillMaxWidth(), shape = RoundedCornerShape(6.dp), color = MaterialTheme.colorScheme.surfaceContainerLow) {
        Column(content = content)
    }
}

@Composable
private fun SettingsRowContent(title: String, description: String, icon: ImageVector?, trailing: @Composable () -> Unit) {
    Row(Modifier.fillMaxWidth().heightIn(min = 64.dp).padding(horizontal = 20.dp, vertical = 16.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
        if (icon != null) Surface(shape = RoundedCornerShape(12.dp), color = MaterialTheme.colorScheme.primary.copy(alpha = 0.1f)) {
            Box(Modifier.size(40.dp), contentAlignment = Alignment.Center) {
                Icon(icon, null, Modifier.size(24.dp), tint = MaterialTheme.colorScheme.primary)
            }
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(tr(title), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Medium)
            if (description.isNotBlank()) Text(tr(description), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        trailing()
    }
}

@Composable
internal fun SettingsActionRow(
    title: String,
    description: String,
    modifier: Modifier = Modifier,
    icon: ImageVector? = null,
    selected: Boolean = false,
    onClick: () -> Unit,
) {
    val interaction = remember { MutableInteractionSource() }
    if (isUtaloomGlass) {
        GlassPreferenceRow(title, description, icon, interaction,
            modifier.clickable(interactionSource = interaction, indication = null, role = Role.Button, onClick = onClick)) {
            Icon(if (selected) Icons.Default.Check else Icons.AutoMirrored.Filled.KeyboardArrowRight, null,
                Modifier.size(20.dp), tint = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant)
        }
        return
    }
    val focused by interaction.collectIsFocusedAsState()
    Surface(onClick = onClick, modifier = modifier.fillMaxWidth().pointerHoverIcon(PointerIcon.Hand),
        shape = RoundedCornerShape(6.dp), interactionSource = interaction,
        border = if (focused) BorderStroke(2.dp, MaterialTheme.colorScheme.primary) else null,
        color = if (selected) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surfaceContainerLow) {
        SettingsRowContent(title, description, icon) {
            Icon(if (selected) Icons.Default.Check else Icons.AutoMirrored.Filled.KeyboardArrowRight, null,
                Modifier.size(20.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
internal fun SettingsToggle(
    title: String,
    description: String,
    checked: Boolean,
    enabled: Boolean = true,
    glassIcon: ImageVector? = null,
    onChange: (Boolean) -> Unit,
) {
    val interaction = remember { MutableInteractionSource() }
    if (isUtaloomGlass) {
        GlassPreferenceRow(title, description, glassIcon, interaction,
            Modifier.toggleable(checked, interactionSource = interaction, indication = null,
                enabled = enabled, role = Role.Switch, onValueChange = onChange), enabled = enabled) {
            GlassPreferenceSwitch(checked, enabled, interaction)
        }
        return
    }
    val focused by interaction.collectIsFocusedAsState()
    Surface(Modifier.fillMaxWidth().pointerHoverIcon(if (enabled) PointerIcon.Hand else PointerIcon.Default)
        .toggleable(checked, interactionSource = interaction, indication = LocalIndication.current,
            enabled = enabled, role = Role.Switch, onValueChange = onChange),
        shape = RoundedCornerShape(6.dp), color = MaterialTheme.colorScheme.surfaceContainerLow,
        border = if (focused) BorderStroke(2.dp, MaterialTheme.colorScheme.primary) else null) {
        SettingsRowContent(title, description, null) { Switch(checked, onCheckedChange = null, enabled = enabled) }
    }
}

@Composable
internal fun SettingsSwitch(
    checked: Boolean,
    onCheckedChange: ((Boolean) -> Unit)?,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    if (!isUtaloomGlass) {
        Switch(checked, onCheckedChange, modifier, enabled = enabled)
        return
    }
    val interaction = rememberControlInteraction()
    // A null callback means the enclosing preference row already owns the toggle.
    val target = if (onCheckedChange == null) modifier else modifier
        .desktopControl(interaction, enabled = enabled)
        .toggleable(checked, interactionSource = interaction, indication = null,
            enabled = enabled, role = Role.Switch, onValueChange = onCheckedChange)
        .heightIn(min = 48.dp)
    Box(target, contentAlignment = Alignment.Center) {
        GlassPreferenceSwitch(checked, enabled, interaction)
    }
}

@Composable
internal fun SettingsChoice(
    title: String,
    description: String,
    selected: String,
    options: List<Pair<String, String>>,
    glassIcon: ImageVector? = null,
    onChange: (String) -> Unit,
) {
    var open by remember { mutableStateOf(false) }
    val label = options.firstOrNull { it.first == selected }?.second ?: selected
    val glass = isUtaloomGlass
    val accessibleLabel = tr(title) + ": " + tr(label)
    Box {
        SettingsActionRow(title, listOf(label, description).filter(String::isNotBlank).joinToString("\n"),
            Modifier.semantics { contentDescription = accessibleLabel }, icon = if (glass) glassIcon else null,
            onClick = { open = true })
        DropdownMenu(open, { open = false }, shape = if (glass) glassShape(20.dp) else MenuDefaults.shape,
            containerColor = if (glass) MaterialTheme.colorScheme.surfaceContainer else MenuDefaults.containerColor) {
            options.forEach { (value, text) ->
                DropdownMenuItem(text = { Text(tr(text)) }, onClick = { onChange(value); open = false },
                    trailingIcon = { if (value == selected) Icon(Icons.Default.Check, null,
                        tint = if (glass) MaterialTheme.colorScheme.primary else LocalContentColor.current) },
                    modifier = Modifier.pointerHoverIcon(PointerIcon.Hand))
            }
        }
    }
}
