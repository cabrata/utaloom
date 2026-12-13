package com.utaloom

import androidx.compose.ui.awt.ComposeWindow
import androidx.compose.ui.window.WindowPlacement
import com.sun.jna.Native
import com.sun.jna.platform.win32.User32
import com.sun.jna.platform.win32.WinDef
import com.sun.jna.platform.win32.WinUser
import com.sun.jna.win32.StdCallLibrary
import com.utaloom.data.PersistedQueue
import com.utaloom.data.Library
import com.utaloom.data.Paths
import com.utaloom.data.Song
import com.utaloom.data.Stores
import com.utaloom.platform.NativeLibs
import com.utaloom.platform.DesktopWindows
import com.utaloom.playback.Player
import com.utaloom.ui.Nav
import com.utaloom.ui.Screen
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.awt.GraphicsEnvironment
import java.awt.Robot
import java.awt.Window
import java.awt.event.KeyEvent
import java.awt.event.WindowEvent
import javax.accessibility.Accessible
import javax.accessibility.AccessibleContext
import javax.swing.SwingUtilities
import kotlin.concurrent.thread

/** Run under an isolated display and D-Bus session: dbus-run-session -- xvfb-run -a ./gradlew --no-daemon :app:test --tests com.utaloom.FullscreenTest. */
class FullscreenTest {
    @Test
    @OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)
    fun playerControlsAndKeyboardRestoreWindow() {
        assumeTrue("Needs a graphical display and VLC", !GraphicsEnvironment.isHeadless() && NativeLibs.discoverVlc() == null)
        val windows = System.getProperty("os.name").startsWith("Windows", ignoreCase = true)
        val settings = Stores.settings.value
        val offline = com.utaloom.innertube.YouTube.offlineMode
        val queue = Stores.queue.value
        val cover = System.getenv("UTALOOM_TEST_COVER")
        val track = Song("screen00001", "A long song title for small windows", listOf("Utaloom"), thumbnail = cover, duration = 60)
        Stores.settings.update { it.copy(interfaceLanguage = "en", appStyle = "material", minimizeToTray = false, persistentQueue = true, offlineMode = true, visitorData = "fullscreen-test", lyricsDisabled = it.lyricsProviderOrder.toSet(), dynamicIslandEnabled = false) }
        Stores.queue.update { PersistedQueue(listOf(track), title = "Fullscreen test") }
        Nav.root(Screen.Settings)
        val app = thread(name = "fullscreen-test-app", isDaemon = true) { runApp(exitProcessOnExit = false) }
        var window: ComposeWindow? = null
        try {
            await("Desktop window") { onEdt { Window.getWindows().filterIsInstance<ComposeWindow>().firstOrNull { it.isShowing && it.title != "Utaloom Dynamic Island" && it.title != "Utaloom Mini player" }?.also { window = it } != null } }
            val w = checkNotNull(window)
            onEdt { w.renderImmediately() }
            Thread.sleep(500)
            val original = onEdt { w.bounds }
            val originalHandle = if (windows) onEdt { WinDef.HWND(Native.getWindowPointer(w)) } else null
            val originalInsets = onEdt { w.insets }
            val originalDecoration = onEdt { w.isUndecorated }
            val originalSurface = onEdt { checkNotNull(canvas(w)).size }
            val originalButton = onEdt { checkNotNull(find(w, "Full screen (F11)")).accessibleComponent.size }
            fun dimensions() = onEdt {
                "bounds=${w.bounds}, insets=${w.insets}, client=${clientSize(w)}, pane=${w.contentPane.size}, canvas=${canvas(w)?.size}, button=${find(w, "Full screen (F11)")?.accessibleComponent?.size}, overlay=${find(w, "Close player") != null}"
            }
            println("Before fullscreen: ${dimensions()}")
            fun displayPlayer(): ComposeWindow? = w.takeIf {
                if (originalHandle == null) it.placement == WindowPlacement.Fullscreen
                else User32.INSTANCE.GetWindowLong(originalHandle, WinUser.GWL_STYLE) and WinUser.WS_CAPTION == 0
            }
            fun restoredBrowseView(requireOriginalButton: Boolean = true) = onEdt {
                displayPlayer() == null && w.placement == WindowPlacement.Floating && w.bounds == original && w.insets == originalInsets &&
                    w.isUndecorated == originalDecoration && w.graphicsConfiguration.device.fullScreenWindow != w &&
                    w.contentPane.size == clientSize(w) && canvas(w)?.size == originalSurface && find(w, "Close player") == null &&
                    find(w, "Full screen (F11)")?.accessibleComponent?.size?.let { button ->
                        if (requireOriginalButton) button == originalButton else button.width >= 44 && button.height >= 44
                    } == true
            }
            val paused = Player.state.value
            val artifacts = System.getenv("UTALOOM_WM_ARTIFACTS")?.takeIf { it.isNotBlank() }?.let { java.io.File(it).also { dir -> dir.mkdirs() } }
            fun capture(name: String) {
                artifacts?.let { dir ->
                    val shot = Robot().createScreenCapture(onEdt { w.graphicsConfiguration.bounds })
                    javax.imageio.ImageIO.write(shot, "png", java.io.File(dir, "$name.png"))
                }
            }
            fun fillsDisplay() = onEdt {
                val full = displayPlayer() ?: return@onEdt false
                val boundsMatch = if (originalHandle == null) full.bounds == w.graphicsConfiguration.bounds
                    else coversMonitor(originalHandle)
                boundsMatch && full.insets.top == 0 && full.insets.bottom == 0 &&
                    (!windows || (full.contentPane.size == full.size && canvas(full)?.size?.let { surface ->
                        // AWT and Skia round fractional DPI independently; never accept an undersized surface.
                        surface.width - full.width in 0..1 && surface.height - full.height in 0..1
                    } == true)) &&
                    find(full, "Exit full screen (Esc)") != null && find(full, "Settings") == null
            }
            capture("windowed")
            val firstEntry = System.nanoTime()
            click(w, "Full screen (F11)")
            await("Player fills the display without titlebar", condition = ::fillsDisplay)
            val firstWindow = onEdt { checkNotNull(displayPlayer()).also { it.renderImmediately() } }
            if (originalHandle != null) {
                check(onEdt { firstWindow === w && originalHandle.pointer == Native.getWindowPointer(w) })
                check(onEdt { Window.getWindows().filterIsInstance<ComposeWindow>().none { it !== w && it.isDisplayable } }) {
                    "Fullscreen created a second native window"
                }
                try {
                    await("Player covers the Windows taskbar") { taskbarCovered(originalHandle) }
                } catch (failure: IllegalStateException) {
                    taskbarCovered(originalHandle, describe = true)
                    throw failure
                }
                println("PASS: the same Windows handle covers the monitor and taskbar")
            }
            println("First fullscreen frame after ${(System.nanoTime() - firstEntry) / 1_000_000} ms")
            Thread.sleep(2000)
            check(Player.state.value == paused) { "Fullscreen must preserve paused playback and queue" }
            capture("fullscreen")
            println(onEdt { find(checkNotNull(displayPlayer()), "Exit full screen (Esc)")?.accessibleComponent?.let { "Fullscreen exit control: ${it.locationOnScreen}, ${it.size}, visible=${it.isVisible}, showing=${it.isShowing}" } })
            println("PASS: native player covers display, window titlebar insets removed, paused playback unchanged")
            click(onEdt { checkNotNull(displayPlayer()) }, "Exit full screen (Esc)")
            await("Button restores browsing, render surface and button scale", stableMillis = 300, condition = { restoredBrowseView() })
            println("After exit: ${dimensions()}")
            check(Player.state.value == paused) { "Exiting fullscreen must preserve paused playback and queue" }
            capture("restored")
            println("PASS: fullscreen button restores original window bounds and decorations")
            // ponytail: direct Canvas events test shortcuts; use an isolated desktop for OS key delivery.
            fun key(code: Int) = onEdt {
                val target = checkNotNull(canvas(displayPlayer() ?: w)) { "Compose render surface missing" }
                val focus = java.awt.KeyboardFocusManager.getCurrentKeyboardFocusManager()
                for (type in listOf(KeyEvent.KEY_PRESSED, KeyEvent.KEY_RELEASED)) {
                    focus.redispatchEvent(target, KeyEvent(target, type, System.currentTimeMillis(), 0, code, KeyEvent.CHAR_UNDEFINED))
                }
            }
            val secondEntry = System.nanoTime()
            key(KeyEvent.VK_F11)
            await("F11 enters fullscreen", condition = ::fillsDisplay)
            if (originalHandle != null) check(onEdt { Native.getWindowPointer(w) == originalHandle.pointer }) { "F11 recreated the player window" }
            onEdt { checkNotNull(displayPlayer()).renderImmediately() }
            println("Second fullscreen frame after ${(System.nanoTime() - secondEntry) / 1_000_000} ms")
            key(KeyEvent.VK_F11)
            await("F11 restores browsing", stableMillis = 300, condition = { restoredBrowseView() })
            key(KeyEvent.VK_F11)
            await("Re-enter with F11", condition = ::fillsDisplay)
            key(KeyEvent.VK_ESCAPE)
            await("Escape restores browsing", stableMillis = 300, condition = { restoredBrowseView() })
            println("PASS: repeated F11 toggles and Escape restore window")
            key(KeyEvent.VK_F11)
            await("Enter for rapid toggle", condition = ::fillsDisplay)
            key(KeyEvent.VK_ESCAPE)
            await("Exit for rapid toggle") { onEdt { displayPlayer() == null && w.placement == WindowPlacement.Floating } }
            key(KeyEvent.VK_F11)
            await("Re-enter before restore finishes", condition = ::fillsDisplay)
            key(KeyEvent.VK_ESCAPE)
            await("Rapid toggle restores original bounds", stableMillis = 300) { onEdt { displayPlayer() == null && w.placement == WindowPlacement.Floating && w.bounds == original && w.insets == originalInsets } }
            println("PASS: rapid re-entry cancels old restore without saving transient bounds")
            click(w, "Open player")
            await("Expanded player") { onEdt { find(w, "Close player") != null } }
            key(KeyEvent.VK_F11)
            await("Fullscreen from expanded player", condition = ::fillsDisplay)
            key(KeyEvent.VK_ESCAPE)
            await("Expanded player remains open on exit", stableMillis = 300) { onEdt {
                displayPlayer() == null && w.placement == WindowPlacement.Floating && w.bounds == original && canvas(w)?.size == originalSurface &&
                    find(w, "Close player") != null
            } }
            click(w, "Close player")
            await("Collapse to browsing", condition = { restoredBrowseView() })
            click(w, "Full screen (F11)")
            await("Re-enter fullscreen", condition = ::fillsDisplay)
            click(onEdt { checkNotNull(displayPlayer()) }, "Close player")
            await("Close player exits fullscreen", stableMillis = 300) { onEdt { displayPlayer() == null && w.placement == WindowPlacement.Floating && w.bounds == original && w.insets == originalInsets } }
            await("Player overlay is closed") { onEdt { find(w, "Close player") == null } }
            println("PASS: Close player removes overlay and leaves fullscreen")
            if (cover != null) {
                Stores.settings.update { it.copy(appStyle = "glass") }
                click(w, "Play")
                await("Local track playing") { Player.state.value.positionMs > 200 && Player.state.value.isPlaying }
                key(KeyEvent.VK_F11)
                await("Enter during playback", condition = ::fillsDisplay)
                val active = onEdt { checkNotNull(displayPlayer()) }
                val position = Player.state.value.positionMs
                click(active, "Queue")
                click(active, "Now playing")
                click(active, "Lyrics")
                click(active, "Expand lyrics")
                click(active, "Restore player controls")
                click(active, "Now playing")
                await("Position advances in fullscreen") { Player.state.value.positionMs > position }
                click(active, "Pause")
                await("Playback paused") { !Player.state.value.isPlaying }
                key(KeyEvent.VK_ESCAPE)
                await("Restore while paused") { restoredBrowseView(requireOriginalButton = false) }
                println("PASS: Glass playback, queue, expanded lyrics and pause in fullscreen")
            }
            if (java.awt.Toolkit.getDefaultToolkit().isFrameStateSupported(java.awt.Frame.MAXIMIZED_BOTH)) {
                onEdt { w.placement = WindowPlacement.Maximized }
                await("Maximized window", stableMillis = 300) { onEdt { w.placement == WindowPlacement.Maximized && w.insets == originalInsets } }
                val maximized = onEdt { w.bounds }
                val maximizedWasSafe = originalHandle == null || clientInWorkArea(originalHandle, describe = true)
                fun restoredMaximized() = onEdt {
                    val size = clientSize(w)
                    displayPlayer() == null && w.placement == WindowPlacement.Maximized && (!maximizedWasSafe || w.bounds == maximized) &&
                        w.insets == originalInsets && w.graphicsConfiguration.device.fullScreenWindow != w &&
                        w.contentPane.size == size && canvas(w)?.size?.let {
                            kotlin.math.abs(it.width - size.width) <= 1 && kotlin.math.abs(it.height - size.height) <= 1
                        } == true && (originalHandle == null || clientInWorkArea(originalHandle))
                }
                key(KeyEvent.VK_F11)
                await("Fullscreen from maximized", condition = ::fillsDisplay)
                key(KeyEvent.VK_ESCAPE)
                try {
                    await("Restore maximized placement, taskbar clearance and canvas", stableMillis = 300, condition = ::restoredMaximized)
                } catch (failure: IllegalStateException) {
                    println("Maximized before=$maximized, taskbar clearance before=$maximizedWasSafe")
                    originalHandle?.let { clientInWorkArea(it, describe = true) }
                    throw failure
                }
                key(KeyEvent.VK_F11)
                await("Enter for maximized rapid toggle", condition = ::fillsDisplay)
                key(KeyEvent.VK_ESCAPE)
                await("Exit for maximized rapid toggle", condition = ::restoredMaximized)
                key(KeyEvent.VK_F11)
                await("Re-enter before maximized restore finishes", condition = ::fillsDisplay)
                key(KeyEvent.VK_ESCAPE)
                await("Rapid toggle restores maximized window", stableMillis = 300, condition = ::restoredMaximized)
                onEdt { w.placement = WindowPlacement.Floating }
                await("Return to floating after maximized", stableMillis = 300) { onEdt { w.placement == WindowPlacement.Floating && w.insets == originalInsets } }
                println("PASS: fullscreen and rapid re-entry restore maximized placement and decorations")
            }
            if (originalHandle != null) {
                val user = User32.INSTANCE
                val work = monitor(originalHandle).rcWork
                val outer = WinDef.RECT().also { check(user.GetWindowRect(originalHandle, it)) }
                val width = minOf(outer.toRectangle().width, 1000)
                val height = minOf(outer.toRectangle().height, 740)
                // Recreate a painted client already hanging off the bottom edge. Exit should
                // fit it back above the taskbar instead of blindly restoring the bad rectangle.
                onEdt {
                    check(user.SetWindowPos(originalHandle, null, work.left + 50, work.bottom - height / 2,
                        width, height, WinUser.SWP_NOZORDER or WinUser.SWP_NOACTIVATE))
                }
                await("Fixture overlaps the taskbar") { !clientInWorkArea(originalHandle) }
                key(KeyEvent.VK_F11)
                await("Fullscreen with oversized restore bounds", condition = ::fillsDisplay)
                key(KeyEvent.VK_ESCAPE)
                await("Exit restores full client above taskbar", stableMillis = 400) { onEdt {
                    val size = clientSize(w)
                    displayPlayer() == null && w.placement == WindowPlacement.Floating && clientInWorkArea(originalHandle) &&
                        w.contentPane.size == size && canvas(w)?.size?.let {
                            kotlin.math.abs(it.width - size.width) <= 1 && kotlin.math.abs(it.height - size.height) <= 1
                        } == true
                } }
                onEdt { w.bounds = original }
                await("Reset fixture bounds") { onEdt { w.bounds == original } }
                println("PASS: an overlapping window exits with the whole canvas above the taskbar")
            }
            // Windows clamps requested bounds to the display, especially at high display scales.
            fun resize(width: Int, height: Int) {
                val size = java.awt.Dimension(minOf(width, original.width), minOf(height, original.height))
                onEdt { w.size = size }
                await("Window settles at $size", stableMillis = 300) { onEdt { w.size == size && w.insets == originalInsets } }
            }
            resize(400, 560)
            val compactBounds = onEdt { w.bounds }
            click(w, "Full screen (F11)")
            await("Fullscreen from compact bar", condition = ::fillsDisplay)
            key(KeyEvent.VK_ESCAPE)
            await("Compact layout and bounds restored", stableMillis = 300) { onEdt {
                displayPlayer() == null && w.bounds == compactBounds && w.insets == originalInsets && find(w, "Close player") == null && find(w, "Open player") != null
            } }
            resize(900, 600)
            await("Fullscreen button at medium window size") {
                onEdt {
                    find(w, "Full screen (F11)")?.accessibleComponent?.let {
                        it.size.width > 0 && it.size.height > 0 && w.bounds.contains(java.awt.Rectangle(it.locationOnScreen, it.size))
                    } == true
                }
            }
            val small = onEdt { w.bounds }
            // Native accessibility avoids Robot's physical/logical pixel mismatch on scaled Windows displays.
            click(w, "Full screen (F11)")
            await("Enter before stopping", condition = ::fillsDisplay)
            println("PASS: fullscreen control is onscreen and activates at ${small.width}x${small.height}")
            Player.stop()
            await("Stopping restores window", stableMillis = 300) { onEdt { displayPlayer() == null && w.placement == WindowPlacement.Floating && w.bounds == small && w.insets == originalInsets } }
            key(KeyEvent.VK_F11)
            check(onEdt { displayPlayer() == null && w.placement == WindowPlacement.Floating }) { "No current song must not enter fullscreen" }
            println("PASS: stopping exits fullscreen; no current song cannot enter it")
            val stopped = Player.state.value
            DesktopWindows.showMini()
            var mini: ComposeWindow? = null
            await("Mini player window") { onEdt {
                Window.getWindows().filterIsInstance<ComposeWindow>().firstOrNull { it.isShowing && it.title == "Utaloom Mini player" }?.also { mini = it } != null
            } }
            val smallPlayer = checkNotNull(mini)
            onEdt { smallPlayer.renderImmediately() }
            await("Mini player is always on top") { onEdt { smallPlayer.isAlwaysOnTop } }
            click(smallPlayer, "Always on top")
            await("Pin toggles native always-on-top") { onEdt { !smallPlayer.isAlwaysOnTop } }
            check(!Stores.settings.value.miniPlayerAlwaysOnTop)
            click(smallPlayer, "Always on top")
            await("Pin restores native always-on-top") { onEdt { smallPlayer.isAlwaysOnTop } }
            click(smallPlayer, "Show Utaloom")
            check(Player.state.value == stopped) { "Mini player visibility/pin changes must not change playback or the queue" }
            onEdt { smallPlayer.dispatchEvent(WindowEvent(smallPlayer, WindowEvent.WINDOW_CLOSING)) }
            await("Closing mini leaves main window alive") { onEdt { !smallPlayer.isShowing && w.isShowing } }
            check(Player.state.value == stopped) { "Closing the mini player must not stop or reset playback" }
            println("PASS: mini window opens, pin changes native placement, show-main works and close preserves shared player")
        } catch (e: Exception) {
            System.getenv("UTALOOM_WM_ARTIFACTS")?.takeIf { it.isNotBlank() }?.let { dir -> runCatching { javax.imageio.ImageIO.write(Robot().createScreenCapture(java.awt.Rectangle(java.awt.Toolkit.getDefaultToolkit().screenSize)), "png", java.io.File(dir, "failure.png")) } }
            println(onEdt { window?.let { "placement=${it.placement}, bounds=${it.bounds}, focused=${it.isFocused}, focusOwner=${it.focusOwner}, insets=${it.insets}, client=${clientSize(it)}, undecorated=${it.isUndecorated}, exclusive=${it.graphicsConfiguration.device.fullScreenWindow === it}, display=${it.graphicsConfiguration.device.iDstring}, scale=${it.graphicsConfiguration.defaultTransform}" } })
            onEdt {
                Window.getWindows().filterIsInstance<ComposeWindow>().filter { it.isShowing }.forEach {
                    println("Window=${it.title}, bounds=${it.bounds}, display=${it.graphicsConfiguration.bounds}, client=${clientSize(it)}, pane=${it.contentPane.size}, surface=${canvas(it)?.size}, exit=${find(it, "Exit full screen (Esc)") != null}")
                }
            }
            throw e
        } finally {
            window?.let { w -> onEdt { w.dispatchEvent(WindowEvent(w, WindowEvent.WINDOW_CLOSING)) } }
            app.join(5000)
            Stores.settings.update { settings }
            com.utaloom.innertube.YouTube.offlineMode = offline
            Stores.queue.update { queue }
            Stores.flushAll()
        }
    }

    private interface HitTest : StdCallLibrary {
        fun WindowFromPoint(point: WinDef.POINT.ByValue): WinDef.HWND?
        fun ClientToScreen(hwnd: WinDef.HWND, point: WinDef.POINT): Boolean
    }

    private val hitTest by lazy { Native.load("user32", HitTest::class.java) }

    private fun clientInWorkArea(hwnd: WinDef.HWND, describe: Boolean = false): Boolean {
        val client = WinDef.RECT()
        val origin = WinDef.POINT(0, 0)
        if (!User32.INSTANCE.GetClientRect(hwnd, client) || !hitTest.ClientToScreen(hwnd, origin)) return false
        val work = monitor(hwnd).rcWork
        if (describe) {
            val outer = WinDef.RECT().also { User32.INSTANCE.GetWindowRect(hwnd, it) }
            println("Native outer=$outer; client at $origin size ${client.right}x${client.bottom}; work area=$work")
        }
        return origin.x >= work.left - 1 && origin.y >= work.top - 1 &&
            origin.x + client.right <= work.right + 1 && origin.y + client.bottom <= work.bottom + 1
    }

    private fun monitor(hwnd: WinDef.HWND) = WinUser.MONITORINFO().apply {
        cbSize = size()
        val user = User32.INSTANCE
        check(user.GetMonitorInfo(user.MonitorFromWindow(hwnd, WinUser.MONITOR_DEFAULTTONEAREST), this).booleanValue())
    }

    private fun coversMonitor(hwnd: WinDef.HWND): Boolean {
        val user = User32.INSTANCE
        val expected = monitor(hwnd).rcMonitor.toRectangle()
        val outer = WinDef.RECT()
        val client = WinDef.RECT()
        return user.GetWindowRect(hwnd, outer) && user.GetClientRect(hwnd, client) &&
            outer.toRectangle() == expected && client.toRectangle().size == expected.size
    }

    // Hit test the strip outside the work area, in physical pixels. Matching the outer
    // rectangle alone cannot detect a taskbar drawn over the bottom of the player.
    private fun taskbarCovered(hwnd: WinDef.HWND, describe: Boolean = false): Boolean {
        val info = monitor(hwnd)
        val display = info.rcMonitor
        val work = info.rcWork
        val x = when {
            display.left < work.left -> (display.left + work.left) / 2
            display.right > work.right -> (display.right + work.right) / 2
            else -> (display.left + display.right) / 2
        }
        val y = when {
            display.top < work.top -> (display.top + work.top) / 2
            display.bottom > work.bottom -> (display.bottom + work.bottom) / 2
            x == (display.left + display.right) / 2 -> display.bottom - 3
            else -> (display.top + display.bottom) / 2
        }
        val hit = hitTest.WindowFromPoint(WinDef.POINT.ByValue(x, y)) ?: return false
        val user = User32.INSTANCE
        val root = user.GetAncestor(hit, WinUser.GA_ROOT)
        if (describe) {
            val name = CharArray(256)
            user.GetClassName(root ?: hit, name, name.size)
            val topmost = user.GetWindowLong(hwnd, WinUser.GWL_EXSTYLE) and 0x00000008 /* WS_EX_TOPMOST */ != 0
            println("Taskbar probe ($x,$y): root class=" + Native.toString(name) + ", player=" + hwnd +
                ", foreground=" + user.GetForegroundWindow() + ", topmost=" + topmost)
        }
        return root == hwnd
    }

    private fun click(window: ComposeWindow, name: String) {
        await(name) { onEdt { find(window, name)?.accessibleAction != null } }
        check(onEdt { find(window, name)?.accessibleAction?.doAccessibleAction(0) == true }) { "Click failed: $name" }
    }

    private fun clientSize(w: ComposeWindow) = java.awt.Dimension(
        w.bounds.width - w.insets.left - w.insets.right,
        w.bounds.height - w.insets.top - w.insets.bottom,
    )

    private fun canvas(node: java.awt.Component): java.awt.Canvas? = when (node) {
        is java.awt.Canvas -> node
        is java.awt.Container -> node.components.firstNotNullOfOrNull(::canvas)
        else -> null
    }

    private fun find(node: Accessible, name: String): AccessibleContext? {
        val ctx = node.accessibleContext ?: return null
        if (ctx.accessibleName == name && ctx.accessibleAction != null) return ctx
        return (0 until ctx.accessibleChildrenCount).firstNotNullOfOrNull { i -> ctx.getAccessibleChild(i)?.let { find(it, name) } }
    }

    private fun await(label: String, stableMillis: Long = 0, condition: () -> Boolean) {
        val deadline = System.nanoTime() + 25_000_000_000L
        var since = 0L
        while (true) {
            if (condition()) {
                if (since == 0L) since = System.nanoTime()
                if (System.nanoTime() - since >= stableMillis * 1_000_000) return
            } else since = 0L
            check(System.nanoTime() < deadline) { "Timed out: $label" }
            Thread.sleep(if (stableMillis == 0L) 12 else 50)
        }
    }

    private fun <T> onEdt(block: () -> T): T {
        var result: Result<T>? = null
        SwingUtilities.invokeAndWait { result = runCatching(block) }
        return checkNotNull(result).getOrThrow()
    }
}

/** Test-only launcher for the packaged app. Use silent audio and an isolated library. */
object PackagedPlayerCheck {
    @JvmStatic fun main(args: Array<String>) {
        val profile = java.io.File(System.getenv("APPDATA"))
        check(profile.name == "profile" && profile.parentFile.name == "packaged-test")
        val mediaTest = System.getenv("UTALOOM_SMTC_TEST") == "1"
        val logName = if (mediaTest) "windows-media.log" else "fullscreen.log"
        val output = java.io.PrintStream(profile.resolve(logName), Charsets.UTF_8)
        System.setOut(output)
        System.setErr(output)
        val result = runCatching {
            println("Testing Utaloom ${System.getProperty("utaloom.version")} with ${System.getProperty("java.home")}")
            if (mediaTest) {
                WindowsMediaAcceptance.run()
                return@runCatching
            }
            val file = Paths.downloads.resolve("screen00001.m4a")
            val silence = java.io.ByteArrayInputStream(ByteArray(60 * 8000 * 2))
            val format = javax.sound.sampled.AudioFormat(8000f, 16, 1, true, false)
            javax.sound.sampled.AudioInputStream(silence, format, 60 * 8000L).use {
                javax.sound.sampled.AudioSystem.write(it, javax.sound.sampled.AudioFileFormat.Type.WAVE, file)
            }
            Library.setDownloaded("screen00001", file.absolutePath)
            com.utaloom.playback.NativeTransitionsTest().nativeNormalizationTracksTheCurrentSongAtFullVolume()
            FullscreenTest().playerControlsAndKeyboardRestoreWindow()
            com.utaloom.ui.AndroidParityUiTest().apply {
                storesMustUseBuildTestData()
                pipelineCanRestoreOriginalLevelForTheCurrentTrack()
                resizeHomePlayerAndPanelsWithoutResettingTheTrack()
            }
            println("PASS: packaged Home, bottom bar and full player resize in both styles")
            println("PASS packaged player")
        }.onFailure { it.printStackTrace(output) }
        output.flush()
        kotlin.system.exitProcess(if (result.isSuccess) 0 else 1)
    }
}
