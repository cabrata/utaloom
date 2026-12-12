package com.utaloom.platform

import com.sun.jna.Native
import com.sun.jna.Pointer
import com.sun.jna.platform.win32.COM.Unknown
import com.sun.jna.platform.win32.Guid
import com.sun.jna.platform.win32.Ole32
import com.sun.jna.platform.win32.WTypes
import com.sun.jna.platform.win32.WinNT.HRESULT
import com.sun.jna.ptr.PointerByReference
import com.sun.jna.platform.win32.User32
import com.sun.jna.platform.win32.WinDef.HWND
import com.sun.jna.platform.win32.WinDef.POINT
import com.sun.jna.platform.win32.WinDef.RECT
import com.sun.jna.platform.win32.WinUser
import java.awt.Window
import java.awt.event.WindowEvent
import java.awt.event.WindowFocusListener
import javax.swing.Timer
import com.sun.jna.win32.StdCallLibrary
import java.awt.Frame
import java.awt.Insets
import java.awt.Rectangle

/**
 * Borderless fullscreen keeps the original AWT peer, Skia canvas and taskbar item.
 * Win32 uses physical pixels here, including on a secondary monitor with another DPI.
 * Mark the active window as fullscreen so the shell puts the taskbar behind it
 * without changing the user's taskbar settings.
 */
internal class WindowsFullscreen {
    private companion object {
        const val FRAME_FLAGS = WinUser.SWP_NOOWNERZORDER or WinUser.SWP_NOZORDER or WinUser.SWP_NOACTIVATE

        // Keep the raised state tied to the native window without re-activating it.
        fun setTopmost(hwnd: HWND, enabled: Boolean) {
            val after = HWND(Pointer.createConstant(if (enabled) -1L else -2L))
            User32.INSTANCE.SetWindowPos(hwnd, after, 0, 0, 0, 0,
                WinUser.SWP_NOMOVE or WinUser.SWP_NOSIZE or WinUser.SWP_NOACTIVATE or WinUser.SWP_NOOWNERZORDER)
        }
    }

    private interface Dwm : StdCallLibrary {
        fun DwmGetWindowAttribute(hwnd: HWND, attribute: Int, rect: RECT, size: Int): Int
    }

    private interface WindowCoordinates : StdCallLibrary {
        fun ClientToScreen(hwnd: HWND, point: POINT): Boolean
    }

    private val dwm by lazy { runCatching { Native.load("dwmapi", Dwm::class.java) }.getOrNull() }
    private val coordinates by lazy { Native.load("user32", WindowCoordinates::class.java) }

    private fun frameInsets(hwnd: HWND, bounds: RECT): Insets {
        // GetWindowRect also includes the invisible resize handles. Allow those outside
        // the work area without leaving any of the visible window behind the taskbar.
        val visible = RECT()
        val reported = dwm?.DwmGetWindowAttribute(hwnd, 9 /* DWMWA_EXTENDED_FRAME_BOUNDS */, visible, visible.size()) == 0
        if (!reported || visible.right <= visible.left || visible.bottom <= visible.top) return Insets(0, 0, 0, 0)
        return Insets((visible.top - bounds.top).coerceAtLeast(0), (visible.left - bounds.left).coerceAtLeast(0),
            (bounds.bottom - visible.bottom).coerceAtLeast(0), (bounds.right - visible.right).coerceAtLeast(0))
    }

    private class Snapshot(
        val hwnd: HWND, val style: Int, val placement: WinUser.WINDOWPLACEMENT, val bounds: RECT, val window: Window,
        val invisibleFrame: Insets,
    ) {
        val awtBounds = window.bounds
        val wasMaximized = placement.showCmd == WinUser.SW_SHOWMAXIMIZED
        val wasAlwaysOnTop = User32.INSTANCE.GetWindowLong(hwnd, WinUser.GWL_EXSTYLE) and 0x00000008 /* WS_EX_TOPMOST */ != 0
        val focusListener = object : WindowFocusListener {
            override fun windowGainedFocus(event: WindowEvent) { setTopmost(hwnd, true) }
            override fun windowLostFocus(event: WindowEvent) { setTopmost(hwnd, wasAlwaysOnTop) }
        }
    }
    private var saved: Snapshot? = null
    private var pendingRestore: Snapshot? = null
    private val settleRestore = Timer(350) { pendingRestore = null }.apply { isRepeats = false }
    private var checkRestore: Timer? = null

    private class TaskbarList(pointer: Pointer) : Unknown(pointer) {
        fun initialize(): HRESULT =
            _invokeNativeObject(3, arrayOf(getPointer()), HRESULT::class.java) as HRESULT

        // IUnknown (3 slots), ITaskbarList (5 slots), then ITaskbarList2.
        fun markFullscreen(hwnd: HWND, enabled: Boolean): HRESULT =
            _invokeNativeObject(8, arrayOf(getPointer(), hwnd, if (enabled) 1 else 0), HRESULT::class.java) as HRESULT
    }

    private fun notifyShell(hwnd: HWND, enabled: Boolean) {
        val ole = Ole32.INSTANCE
        val initialized = ole.CoInitializeEx(null, Ole32.COINIT_APARTMENTTHREADED).toInt()
        // RPC_E_CHANGED_MODE means this thread already belongs to another COM apartment.
        if (initialized < 0 && initialized != 0x80010106.toInt()) return
        try {
            val taskbar = PointerByReference()
            val result = ole.CoCreateInstance(
                Guid.GUID("{56FDF344-FD6D-11D0-958A-006097C9A090}"), null, WTypes.CLSCTX_INPROC_SERVER,
                Guid.GUID("{602D4995-B13A-429B-A66E-1935E44F4317}"), taskbar,
            )
            if (result.toInt() >= 0 && taskbar.value != null) {
                val list = TaskbarList(taskbar.value)
                try {
                    if (list.initialize().toInt() >= 0) list.markFullscreen(hwnd, enabled)
                } finally {
                    list.Release()
                }
            }
        } finally {
            if (initialized >= 0) ole.CoUninitialize()
        }
    }

    fun enter(window: Window) {
        if (saved != null) return
        val user = User32.INSTANCE
        val hwnd = HWND(Native.getWindowPointer(window))
        val monitor = user.MonitorFromWindow(hwnd, WinUser.MONITOR_DEFAULTTONEAREST)
        val info = WinUser.MONITORINFO().apply { cbSize = size() }
        check(user.GetMonitorInfo(monitor, info).booleanValue()) { "Cannot determine the current monitor" }
        val placement = WinUser.WINDOWPLACEMENT().apply { length = size() }
        check(user.GetWindowPlacement(hwnd, placement).booleanValue()) { "Cannot read the main window placement" }
        val style = user.GetWindowLong(hwnd, WinUser.GWL_STYLE)
        check(style != 0) { "Cannot read the main window frame" }
        val bounds = RECT()
        check(user.GetWindowRect(hwnd, bounds)) { "Cannot read the main window bounds" }
        // A quick F11 can arrive while AWT is still processing the native restore events.
        // Reuse the original snapshot instead of remembering a transient maximized rectangle.
        val snapshot = pendingRestore?.takeIf { it.hwnd == hwnd && it.style == style }
            ?: Snapshot(hwnd, style, placement, bounds, window, frameInsets(hwnd, bounds))
        checkRestore?.stop()
        settleRestore.stop()
        pendingRestore = null
        saved = snapshot
        val display = info.rcMonitor
        // AWT otherwise stays logically maximized throughout the native borderless resize.
        // When maximized -> maximized is a no-op, it can keep its fullscreen layout bounds
        // even after the native HWND is back over the work area.
        if (snapshot.wasMaximized) (window as? Frame)?.extendedState = Frame.NORMAL
        val borderless = user.GetWindowLong(hwnd, WinUser.GWL_STYLE) and
            (WinUser.WS_OVERLAPPEDWINDOW or WinUser.WS_MAXIMIZE).inv()
        check(user.SetWindowLong(hwnd, WinUser.GWL_STYLE, borderless) != 0) { "Cannot remove the window frame" }
        check(user.SetWindowPos(hwnd, null, display.left, display.top,
            display.right - display.left, display.bottom - display.top,
            WinUser.SWP_FRAMECHANGED or WinUser.SWP_NOOWNERZORDER)) { "Cannot cover the current monitor" }
        // A different shell may not support the COM notification; borderless mode still works.
        runCatching { notifyShell(hwnd, true) }
        // Some shells leave their topmost taskbar in place. Raise only the focused player;
        // Alt+Tab and fullscreen exit must immediately restore the previous policy.
        window.addWindowFocusListener(snapshot.focusListener)
        if (user.GetForegroundWindow() == hwnd || window.isFocused) setTopmost(hwnd, true)
    }

    private fun restoreBounds(snapshot: Snapshot, work: RECT): Rectangle {
        val outer = snapshot.bounds.toRectangle()
        val edge = snapshot.invisibleFrame
        val left = work.left - edge.left
        val top = work.top - edge.top
        val right = work.right + edge.right
        val bottom = work.bottom + edge.bottom
        val width = outer.width.coerceAtMost(right - left)
        val height = outer.height.coerceAtMost(bottom - top)
        return Rectangle(outer.x.coerceIn(left, right - width), outer.y.coerceIn(top, bottom - height), width, height)
    }

    private fun keepClientInWorkArea(hwnd: HWND, work: RECT) {
        val user = User32.INSTANCE
        val outer = RECT()
        val client = RECT()
        val origin = POINT(0, 0)
        if (!user.GetWindowRect(hwnd, outer) || !user.GetClientRect(hwnd, client) ||
            !coordinates.ClientToScreen(hwnd, origin)) return
        // A maximized frame can have its non-client margins clipped by DWM, making
        // its visible rectangle look valid even though the canvas is under the taskbar.
        val left = (work.left - origin.x).coerceAtLeast(0)
        val top = (work.top - origin.y).coerceAtLeast(0)
        val right = (origin.x + client.right - work.right).coerceAtLeast(0)
        val bottom = (origin.y + client.bottom - work.bottom).coerceAtLeast(0)
        if (left + top + right + bottom == 0) return
        val width = outer.right - outer.left - left - right
        val height = outer.bottom - outer.top - top - bottom
        if (width > 0 && height > 0) {
            user.SetWindowPos(hwnd, null, outer.left + left, outer.top + top, width, height,
                FRAME_FLAGS or WinUser.SWP_FRAMECHANGED or 0x0400 /* SWP_NOSENDCHANGING */)
        }
    }

    fun exit() {
        val original = saved ?: return
        val user = User32.INSTANCE
        saved = null
        original.window.removeWindowFocusListener(original.focusListener)
        val hwnd = original.hwnd
        if (!user.IsWindow(hwnd)) return
        pendingRestore = original
        settleRestore.restart()

        val display = WinUser.MONITORINFO().apply { cbSize = size() }
        val monitor = user.MonitorFromRect(original.bounds, WinUser.MONITOR_DEFAULTTONEAREST)
        val hasWorkArea = user.GetMonitorInfo(monitor, display).booleanValue()
        val bounds = if (hasWorkArea) restoreBounds(original, display.rcWork) else original.bounds.toRectangle()
        fun applyBounds() = user.SetWindowPos(hwnd, null, bounds.x, bounds.y, bounds.width, bounds.height,
            FRAME_FLAGS or WinUser.SWP_FRAMECHANGED)

        val frame = original.window as? Frame
        if (original.wasMaximized && frame != null) {
            // Let the normal -> maximized AWT transition update the Compose viewport.
            // WindowPlacement's normal rectangle is the user's pre-maximize size.
            user.SetWindowLong(hwnd, WinUser.GWL_STYLE, original.style and WinUser.WS_MAXIMIZE.inv())
            user.SetWindowPos(hwnd, null, 0, 0, 0, 0,
                FRAME_FLAGS or WinUser.SWP_NOMOVE or WinUser.SWP_NOSIZE or WinUser.SWP_FRAMECHANGED)
            original.placement.showCmd = WinUser.SW_SHOWNORMAL
            try {
                user.SetWindowPlacement(hwnd, original.placement)
            } finally {
                original.placement.showCmd = WinUser.SW_SHOWMAXIMIZED
            }
            frame.extendedState = Frame.MAXIMIZED_BOTH
        } else {
            user.SetWindowLong(hwnd, WinUser.GWL_STYLE, original.style)
            // Recalculate decorations and restore the original placement before applying
            // the usable rectangle, including when a normal window hung over the taskbar.
            applyBounds()
            user.SetWindowPlacement(hwnd, original.placement)
            applyBounds()
        }
        if (hasWorkArea) keepClientInWorkArea(hwnd, display.rcWork)
        runCatching { notifyShell(hwnd, false) }
        setTopmost(hwnd, original.wasAlwaysOnTop)

        checkRestore?.stop()
        checkRestore = Timer(80) {
            // A late native resize can still report the fullscreen rectangle. Repair only
            // that stale geometry, not ordinary user moves or resizes after restoration.
            if (saved == null && pendingRestore === original && user.IsWindow(hwnd) && original.window.isShowing) {
                val actual = RECT()
                if (hasWorkArea && user.GetWindowRect(hwnd, actual) &&
                    actual.toRectangle() == display.rcMonitor.toRectangle()) keepClientInWorkArea(hwnd, display.rcWork)
                if (original.wasMaximized && frame?.extendedState == Frame.MAXIMIZED_BOTH &&
                    original.window.bounds != original.awtBounds && user.GetWindowRect(hwnd, actual) &&
                    actual.toRectangle() == original.bounds.toRectangle()) {
                    // The physical frame is already correct, but AWT can still report the
                    // previous fullscreen size until its own bounds setter runs.
                    original.window.bounds = original.awtBounds
                }
                original.window.invalidate()
                original.window.validate()
                original.window.repaint()
            }
        }.apply { isRepeats = false; start() }
    }
}
