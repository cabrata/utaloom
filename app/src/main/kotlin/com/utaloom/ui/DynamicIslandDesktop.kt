package com.utaloom.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.window.ApplicationScope
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.rememberWindowState
import com.utaloom.data.IslandAnchor
import com.utaloom.data.Settings
import com.utaloom.data.Stores
import com.utaloom.platform.IslandFrames
import com.utaloom.platform.detectActiveMonitorId
import com.utaloom.platform.enumerateMonitors
import com.utaloom.platform.islandDragAnchor
import com.utaloom.platform.islandFrames
import java.awt.Color
import java.awt.Dimension
import java.awt.MouseInfo
import java.awt.Point
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.swing.Swing
import kotlinx.coroutines.withContext

private fun nativeIslandSize(expanded: Boolean): Dimension =
    islandSize(expanded).let { Dimension(it.width.value.toInt(), it.height.value.toInt()) }

private fun mousePosition(): Point? = runCatching { MouseInfo.getPointerInfo()?.location }.getOrNull()

private class IslandDrag(val grabOffset: Point, var anchor: IslandAnchor? = null)

@Composable
internal fun ApplicationScope.DynamicIslandDesktop(
    visible: Boolean,
    icon: Painter,
    settings: Settings,
    onShowMain: () -> Unit,
    onClose: () -> Unit,
) {
    val state = rememberWindowState(size = islandSize(false))
    Window(
        onCloseRequest = onClose,
        visible = visible,
        state = state,
        title = "Utaloom Dynamic Island",
        icon = icon,
        undecorated = true,
        transparent = true,
        resizable = false,
        alwaysOnTop = settings.dynamicIslandAlwaysOnTop,
    ) {
        var nativeExpanded by remember(window) { mutableStateOf(false) }
        val activeId = remember(window, visible, settings.dynamicIslandMonitor, settings.dynamicIslandAnchor) {
            detectActiveMonitorId(enumerateMonitors(), excludeWindow = window)
        }
        val compact = remember { nativeIslandSize(false) }
        val expanded = remember { nativeIslandSize(true) }
        fun resolve(anchor: IslandAnchor?) =
            islandFrames(enumerateMonitors(), settings.dynamicIslandMonitor, activeId,
                settings.dynamicIslandTopOffset, anchor, compact, expanded)
        var frames by remember(window) { mutableStateOf(resolve(settings.dynamicIslandAnchor)) }
        var drag by remember(window) { mutableStateOf<IslandDrag?>(null) }
        fun position(next: IslandFrames) {
            frames = next
            val target = next.bounds(nativeExpanded)
            // Keep normal drag updates to a location change. Only transition start/end resizes the peer.
            if (target.size != window.size) window.bounds = target
            else if (target.location != window.location) window.location = target.location
        }

        LaunchedEffect(window, visible, nativeExpanded, settings.dynamicIslandMonitor,
            settings.dynamicIslandTopOffset, settings.dynamicIslandAnchor) {
            withContext(Dispatchers.Swing) {
                if (window.background != Color(0, 0, 0, 0)) window.background = Color(0, 0, 0, 0)
                if (drag == null) position(resolve(settings.dynamicIslandAnchor))
            }
        }

        UtaloomTheme(DefaultSeed, dark = true) {
            DynamicIsland(
                onShowMain = onShowMain,
                onClose = onClose,
                nativeExpanded = nativeExpanded,
                frames = frames,
                onExpandedChange = { nativeExpanded = it },
                onDragStart = {
                    mousePosition()?.let { pointer ->
                        val frame = window.bounds
                        drag = IslandDrag(Point(pointer.x - (frame.x + frame.width / 2), pointer.y - frame.y))
                    }
                },
                onDrag = {
                    val session = drag
                    val pointer = mousePosition()
                    if (session != null && pointer != null) {
                        islandDragAnchor(pointer, session.grabOffset, enumerateMonitors())?.let { anchor ->
                            session.anchor = anchor
                            position(resolve(anchor))
                        }
                    }
                },
                onDragStop = { commit ->
                    val anchor = drag?.anchor
                    drag = null
                    if (commit && anchor != null) Stores.settings.update { it.copy(dynamicIslandAnchor = anchor) }
                    else position(resolve(settings.dynamicIslandAnchor))
                },
            )
        }
    }
}