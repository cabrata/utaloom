package com.utaloom.ui

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.*
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.roundToInt

internal data class Destination(val screen: Screen, val label: String, val icon: ImageVector, val outline: ImageVector)

internal val glassDestinations = listOf(
    Destination(Screen.Home, "Home", Icons.Filled.Home, Icons.Outlined.Home),
    Destination(Screen.Search(""), "Search", Icons.Filled.Search, Icons.Outlined.Search),
    Destination(Screen.Together, "Together", Icons.Filled.Groups, Icons.Outlined.Groups),
    Destination(Screen.Library, "Library", Icons.Filled.LibraryMusic, Icons.Outlined.LibraryMusic),
)

/** The same four tabs use an Android-sized floating bar, a rail, or a labelled desktop list. */
@Composable
internal fun GlassNavigation(
    rail: Boolean,
    expanded: Boolean,
    selected: Int,
    pending: Int,
    choose: (Screen) -> Unit,
) {
    if (!rail) {
        Box(Modifier.fillMaxWidth().padding(start = 12.dp, end = 12.dp, top = 4.dp, bottom = 8.dp),
            contentAlignment = Alignment.Center) {
            GlassChrome(Modifier.widthIn(max = 480.dp).fillMaxWidth(), shape = GlassCapsuleShape) {
                GlassTabs(false, false, selected, pending, choose)
            }
        }
        return
    }
    Column(Modifier.fillMaxHeight().padding(start = 14.dp, end = 2.dp).width(if (expanded) 200.dp else 88.dp),
        verticalArrangement = if (expanded) Arrangement.Top else Arrangement.Center) {
        if (expanded) {
            Row(Modifier.height(78.dp).padding(start = 10.dp), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Image(painterResource("icon.png"), null, Modifier.size(32.dp).clip(GlassButtonShape))
                Text("Utaloom", style = MaterialTheme.typography.titleLarge, maxLines = 1)
            }
        }
        GlassChrome(Modifier.fillMaxWidth(), shape = if (expanded) MaterialTheme.shapes.extraLarge else GlassCapsuleShape) {
            GlassTabs(true, expanded, selected, pending, choose)
        }
    }
}

@Composable
private fun GlassTabs(rail: Boolean, expanded: Boolean, selected: Int, pending: Int, choose: (Screen) -> Unit) {
    val colors = MaterialTheme.colorScheme
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    val requests = remember { glassDestinations.map { FocusRequester() } }
    val currentChoose by rememberUpdatedState(choose)
    val count = glassDestinations.size
    val height = when {
        expanded -> 50.dp
        rail -> 66.dp
        else -> 56.dp
    }
    val padding = if (expanded) 7.dp else 4.dp
    val motion = animateFloatAsState(selected.coerceAtLeast(0).toFloat(),
        spring(dampingRatio = 0.83f, stiffness = 420f), label = "Active music tab")
    var drag by remember(rail, selected) { mutableStateOf<Float?>(null) }
    val slide = if (rail || selected < 0) Modifier else Modifier.pointerInput(selected, rtl) {
        detectHorizontalDragGestures(
            onDragStart = { drag = selected.toFloat() },
            onDragCancel = { drag = null },
            onDragEnd = {
                val target = drag?.roundToInt()
                drag = null
                if (target != null && target != selected) currentChoose(glassDestinations[target].screen)
            },
        ) { _, delta ->
            val distance = delta * count / size.width.coerceAtLeast(1)
            drag = ((drag ?: selected.toFloat()) + if (rtl) -distance else distance).coerceIn(0f, count - 1f)
        }
    }
    BoxWithConstraints(Modifier.fillMaxWidth().padding(padding).height(if (rail) height * count else height)
        .selectableGroup().then(slide)) {
        val width = if (rail) maxWidth else maxWidth / count
        // A single travelling selection stays behind the hit areas, even during a drag.
        if (selected >= 0) {
            val dark = colors.surface.luminance() < 0.5f
            Box(Modifier.offset {
                val position = drag ?: motion.value
                if (rail) IntOffset(0, (height.toPx() * position).roundToInt())
                else IntOffset((width.toPx() * position).roundToInt(), 0)
            }.size(width, height).graphicsLayer {
                if (drag != null) { scaleX = 1.04f; scaleY = 1.04f }
            }.background(colors.onSurface.copy(alpha = if (dark) 0.14f else 0.075f), GlassCapsuleShape))
        }
        val tabs: @Composable () -> Unit = {
            glassDestinations.forEachIndexed { index, destination ->
                val active = selected == index
                val badge = if (destination.screen == Screen.Together) pending else 0
                val interaction = rememberControlInteraction()
                val tint = if (active) colors.onSurface else colors.onSurfaceVariant
                val target = Modifier.size(width, height).clip(GlassCapsuleShape).focusRequester(requests[index])
                    .onPreviewKeyEvent { event ->
                        if (event.type != KeyEventType.KeyDown || event.isCtrlPressed || event.isAltPressed) return@onPreviewKeyEvent false
                        val step = when (event.key) {
                            Key.DirectionDown -> if (rail) 1 else 0
                            Key.DirectionUp -> if (rail) -1 else 0
                            Key.DirectionRight -> if (rail) 0 else if (rtl) -1 else 1
                            Key.DirectionLeft -> if (rail) 0 else if (rtl) 1 else -1
                            else -> 0
                        }
                        if (step == 0) return@onPreviewKeyEvent false
                        val next = (index + step + count) % count
                        requests[next].requestFocus()
                        choose(glassDestinations[next].screen)
                        true
                    }
                    .selectable(active, interactionSource = interaction, indication = null, role = Role.Tab) {
                        choose(destination.screen)
                    }.desktopControl(interaction, GlassCapsuleShape)
                    .semantics { if (badge > 0) stateDescription = "$badge pending items" }
                val icon: @Composable () -> Unit = {
                    BadgedBox(badge = { if (badge > 0) Badge { Text("$badge") } }) {
                        Icon(if (active) destination.icon else destination.outline, null, Modifier.size(23.dp), tint = tint)
                    }
                }
                val text: @Composable () -> Unit = {
                    Text(tr(destination.label), color = tint,
                        style = if (expanded) MaterialTheme.typography.bodyLarge else MaterialTheme.typography.labelMedium,
                        fontSize = if (expanded) 16.sp else 12.sp,
                        fontWeight = if (active) FontWeight.Bold else FontWeight.Medium,
                        maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                if (expanded) Row(target.padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)) { icon(); text() }
                else Column(target, horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(2.dp, Alignment.CenterVertically)) { icon(); text() }
            }
        }
        if (rail) Column { tabs() } else Row { tabs() }
    }
}
