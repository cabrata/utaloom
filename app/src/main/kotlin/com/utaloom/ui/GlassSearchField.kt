package com.utaloom.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Cancel
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp

/** One editable control for the catalog and local filters. The accessible label survives typing. */
@Composable
internal fun GlassSearchField(
    value: String,
    onValueChange: (String) -> Unit,
    placeholder: String,
    modifier: Modifier = Modifier,
    onSearch: ((String) -> Unit)? = null,
    clearLabel: String = "Clear search",
) {
    val colors = MaterialTheme.colorScheme
    val interaction = rememberControlInteraction()
    val focused by interaction.collectIsFocusedAsState()
    val hovered by interaction.collectIsHoveredAsState()
    BasicTextField(
        value = value,
        onValueChange = onValueChange,
        singleLine = true,
        interactionSource = interaction,
        modifier = modifier.fillMaxWidth().semantics { contentDescription = placeholder }
            .clip(GlassCapsuleShape)
            .background(if (hovered && !focused) colors.surfaceContainerHigh else colors.surfaceVariant)
            .then(if (focused) Modifier.border(1.5.dp, colors.primary, GlassCapsuleShape) else Modifier),
        textStyle = MaterialTheme.typography.bodyLarge.copy(color = colors.onSurface),
        cursorBrush = SolidColor(colors.primary),
        keyboardOptions = KeyboardOptions(imeAction = if (onSearch == null) ImeAction.Done else ImeAction.Search),
        keyboardActions = KeyboardActions(onSearch = { onSearch?.invoke(value) }),
    ) { input ->
        Row(Modifier.fillMaxWidth().heightIn(min = 46.dp).padding(start = 15.dp, end = 2.dp),
            verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Rounded.Search, null, Modifier.size(21.dp),
                tint = if (focused) colors.primary else colors.onSurfaceVariant)
            Box(Modifier.weight(1f).padding(start = 9.dp, end = if (value.isEmpty()) 12.dp else 2.dp),
                contentAlignment = Alignment.CenterStart) {
                if (value.isEmpty()) Text(tr(placeholder), style = MaterialTheme.typography.bodyLarge,
                    color = colors.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                input()
            }
            if (value.isNotEmpty()) {
                val clear = rememberControlInteraction()
                IconButton({ onValueChange("") }, Modifier.size(44.dp).desktopControl(clear, GlassCapsuleShape),
                    interactionSource = clear) {
                    Icon(Icons.Rounded.Cancel, clearLabel, Modifier.size(19.dp), tint = colors.onSurfaceVariant)
                }
            }
        }
    }
}
