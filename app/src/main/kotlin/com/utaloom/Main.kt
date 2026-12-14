package com.utaloom

import androidx.compose.runtime.*
import androidx.compose.ui.input.key.*
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.*
import com.utaloom.data.PlaylistImports
import com.utaloom.data.AccountSync
import com.utaloom.data.Stores
import com.utaloom.platform.Mpris
import com.utaloom.platform.NativeLibs
import com.utaloom.platform.DesktopWindows
import com.utaloom.platform.DiscordPresence
import com.utaloom.platform.GlobalHotkeys
import com.utaloom.platform.WindowsFullscreen
import com.utaloom.platform.Scrobbling
import com.utaloom.playback.Player
import com.utaloom.together.ListenTogether
import com.utaloom.ui.Nav
import com.utaloom.ui.UtaloomApp
import com.utaloom.ui.applySession
import com.utaloom.ui.MiniPlayer
import com.utaloom.ui.DynamicIslandDesktop
import com.utaloom.ui.LocalPlayerBackdrop
import com.utaloom.ui.LocalPlayerVisible
import com.utaloom.ui.playerControls
import com.utaloom.ui.rememberPlayerBackdrop
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.swing.Swing
import kotlinx.coroutines.withContext

fun main() = runApp(exitProcessOnExit = true)

private data class WindowedState(
    val placement: WindowPlacement,
    val bounds: java.awt.Rectangle?,
    val insets: java.awt.Insets,
)

internal fun runApp(exitProcessOnExit: Boolean) {
    com.utaloom.ui.configureImageLoader()
    applySession()
    val vlcError = NativeLibs.discoverVlc()
    if (vlcError == null) Player.init() else System.err.println(vlcError)
    Scrobbling.start()
    DiscordPresence.start()
    com.utaloom.playback.MusicAlarms.start()
    Runtime.getRuntime().addShutdownHook(Thread {
        PlaylistImports.cancel(); AccountSync.stop(); GlobalHotkeys.stop(); Scrobbling.stop(); DiscordPresence.stop()
        com.utaloom.playback.MusicAlarms.stop(); Mpris.stop(); Player.release(); Stores.flushAll()
    })
    application(exitProcessOnExit = exitProcessOnExit) {
        var visible by remember { mutableStateOf(true) }
        val settings by Stores.settings.state.collectAsState()
        val miniVisible by DesktopWindows.miniVisible.collectAsState()
        val islandVisible by DesktopWindows.islandVisible.collectAsState()
        val miniState = rememberWindowState(size = DpSize(380.dp, 320.dp))
        // AWT's usable work area is already in logical coordinates, including on HiDPI displays.
        val area = remember { java.awt.GraphicsEnvironment.getLocalGraphicsEnvironment().maximumWindowBounds }
        val minimum = remember { java.awt.Dimension(minOf(380, area.width), minOf(500, area.height)) }
        val windowState = rememberWindowState(
            position = WindowPosition(androidx.compose.ui.Alignment.Center),
            size = DpSize(
                (area.width - 48).coerceIn(minimum.width, 1280).dp,
                (area.height - 48).coerceIn(minimum.height, 820).dp,
            ),
        )
        var awtWindow by remember { mutableStateOf<androidx.compose.ui.awt.ComposeWindow?>(null) }
        var windowed by remember { mutableStateOf<WindowedState?>(null) }
        var transition by remember { mutableIntStateOf(0) }
        // Native resize feedback must never toggle the player or replace the user's windowed bounds.
        var fullscreen by remember { mutableStateOf(false) }
        val windowsFullscreen = remember { if (isWindows) WindowsFullscreen() else null }
        fun setFullscreen(enabled: Boolean) {
            if (enabled == fullscreen) return
            val w = awtWindow ?: return
            if (isWindows) {
                fullscreen = enabled
                return
            }
            // A second F11 during restoration must reuse the snapshot from before the first entry.
            if (enabled && windowed == null) {
                val placement = w.placement
                windowed = WindowedState(placement, w.bounds.takeIf { placement == WindowPlacement.Floating }, w.insets)
            }
            val target = if (enabled) WindowPlacement.Fullscreen else windowed?.placement ?: WindowPlacement.Floating
            fullscreen = enabled
            transition++
            if (isLinux) {
                // On X11 a queued resize may mirror the old native placement back to the state.
                if (!enabled) {
                    val device = w.graphicsConfiguration.device
                    if (device.fullScreenWindow === w) device.fullScreenWindow = null
                }
                if (w.placement != WindowPlacement.Floating) w.placement = WindowPlacement.Floating
                w.placement = target
            }
            windowState.placement = target
        }
        val player = playerControls()
        // Decode, sample and soften a track's artwork once, even with multiple windows open.
        val artwork = rememberPlayerBackdrop(player.current?.thumbnail, settings.offlineMode)
        val icon = painterResource("icon.png")
        val trayState = rememberTrayState()
        val importing by PlaylistImports.progress.collectAsState()
        // Background imports report through the system tray, since the user may have hidden the window.
        LaunchedEffect(Unit) {
            PlaylistImports.events.collect { e ->
                if (isTraySupported && (e.background || !visible)) trayState.sendNotification(
                    Notification(if (e is PlaylistImports.Done) "Playlist imported" else "Playlist import failed", PlaylistImports.summary(e),
                        if (e is PlaylistImports.Done) Notification.Type.Info else Notification.Type.Error))
            }
        }
        fun showMain() {
            if (isWindows) setFullscreen(false)
            visible = true
            windowState.isMinimized = false
            awtWindow?.toFront()
            awtWindow?.requestFocus()
        }
        fun quit() {
            PlaylistImports.cancel(); AccountSync.stop(); ListenTogether.leaveRoom(); GlobalHotkeys.stop(); Scrobbling.stop()
            DiscordPresence.stop(); DesktopWindows.closeMini()
            DesktopWindows.closeIsland()
            com.utaloom.playback.MusicAlarms.stop(); Mpris.stop(); Player.release(); Stores.flushAll(); exitApplication()
        }
        DisposableEffect(Unit) {
            Mpris.start(
                onRaise = { javax.swing.SwingUtilities.invokeLater { showMain() } },
                onQuit = { javax.swing.SwingUtilities.invokeLater { quit() } },
            )
            GlobalHotkeys.start(
                onShow = { javax.swing.SwingUtilities.invokeLater { showMain() } },
                onMiniPlayer = DesktopWindows::showMini,
            )
            onDispose { GlobalHotkeys.stop(); Mpris.stop() }
        }

        if (isTraySupported) Tray(icon, state = trayState, tooltip = importing?.let { p -> if (p.total == 0) "Utaloom: importing playlist…" else "Utaloom: importing ${p.done} / ${p.total}" }
            ?: player.current?.let { "${it.title} • ${it.artistText}" } ?: "Utaloom", onAction = ::showMain, menu = {
            Item(com.utaloom.ui.translateUi(if (player.isPlaying) "Pause" else "Play", settings.interfaceLanguage), onClick = Player::playPause)
            Item(com.utaloom.ui.translateUi("Next", settings.interfaceLanguage), onClick = { Player.next() })
            Item(com.utaloom.ui.translateUi("Previous", settings.interfaceLanguage), onClick = Player::previous)
            if (importing != null) { Separator(); Item(com.utaloom.ui.translateUi("Cancel playlist import", settings.interfaceLanguage), onClick = PlaylistImports::cancel) }
            Separator()
            Item(com.utaloom.ui.translateUi("Show Utaloom", settings.interfaceLanguage), onClick = ::showMain)
            Item(com.utaloom.ui.translateUi("Mini player", settings.interfaceLanguage), onClick = DesktopWindows::showMini)
            Item(com.utaloom.ui.translateUi(if (settings.dynamicIslandEnabled && islandVisible) "Hide Dynamic Island" else "Show Dynamic Island", settings.interfaceLanguage), onClick = {
                if (settings.dynamicIslandEnabled && islandVisible) DesktopWindows.closeIsland()
                else {
                    if (!settings.dynamicIslandEnabled) Stores.settings.update { it.copy(dynamicIslandEnabled = true) }
                    DesktopWindows.showIsland()
                }
            })
            Item(com.utaloom.ui.translateUi("Quit", settings.interfaceLanguage), onClick = ::quit)
        })

        val handleKey: (KeyEvent) -> Boolean = { e ->
            val isFullscreen = fullscreen
            when {
                e.type == KeyEventType.KeyDown && e.key == Key.F11 && (Player.state.value.current != null || isFullscreen) -> {
                    setFullscreen(!isFullscreen)
                    true
                }
                e.type == KeyEventType.KeyDown && e.key == Key.Escape && isFullscreen -> {
                    setFullscreen(false)
                    true
                }
                else -> shortcut(e)
            }
        }
        Window(
            onCloseRequest = {
                if (isTraySupported && settings.minimizeToTray && (player.current != null || importing != null)) {
                    setFullscreen(false)
                    visible = false
                } else quit()
            },
            visible = visible,
            state = windowState,
            title = player.current?.let { "${it.title} • ${it.artistText} - Utaloom" } ?: "Utaloom",
            icon = icon,
            onPreviewKeyEvent = handleKey,
        ) {
            DisposableEffect(window) {
                awtWindow = window
                window.minimumSize = minimum
                onDispose {
                    windowsFullscreen?.exit()
                    awtWindow = null
                }
            }
            LaunchedEffect(window) {
                if (!isWindows) return@LaunchedEffect
                // This is the single main HWND, retained even when minimized to the tray.
                while (!window.isDisplayable) delay(20)
                com.utaloom.platform.WindowsMediaSession.publishFor(window)
            }
            LaunchedEffect(fullscreen) {
                if (windowsFullscreen == null) return@LaunchedEffect
                // Resize between Compose frames. A native WM_SIZE may cause a synchronous redraw.
                withContext(Dispatchers.Swing) {
                    if (!fullscreen) windowsFullscreen.exit()
                    else runCatching { windowsFullscreen.enter(window) }.onFailure {
                        windowsFullscreen.exit()
                        System.err.println("Cannot enter fullscreen: ${it.message}")
                        setFullscreen(false)
                    }
                }
            }
            // Compose may mirror a late native resize back into windowState. Settle only explicit
            // transitions, never a normal startup or an ordinary user resize.
            LaunchedEffect(transition) {
                val saved = windowed ?: return@LaunchedEffect
                if (isLinux && fullscreen) return@LaunchedEffect
                val request = transition
                val target = if (fullscreen) WindowPlacement.Fullscreen else saved.placement
                // A resize can synchronously render a Skia frame. Run between Compose frames on the EDT.
                withContext(Dispatchers.Swing) {
                    var stable = 0
                    repeat(60) {
                        if (request != transition) return@withContext
                        if (window.placement != target) {
                            // Compose 1.12.1 must leave Fullscreen via Floating before restoring Maximized.
                            if (window.placement == WindowPlacement.Fullscreen) window.placement = WindowPlacement.Floating
                            if (window.placement != target) window.placement = target
                        }
                        windowState.placement = target
                        // Wait for decorations before setting the original outer rectangle.
                        when {
                            window.placement != target -> stable = 0
                            !fullscreen && window.insets != saved.insets && (!isLinux || window.insets.top == 0) -> stable = 0
                            !fullscreen && saved.bounds != null && window.bounds != saved.bounds -> {
                                window.bounds = saved.bounds
                                stable = 0
                            }
                            ++stable >= 4 -> {
                                return@withContext
                            }
                        }
                        delay(50)
                    }
                }
                if (request == transition && !fullscreen) windowed = null
            }
            CompositionLocalProvider(
                LocalPlayerVisible provides (visible && !windowState.isMinimized),
                LocalPlayerBackdrop provides artwork,
            ) {
                UtaloomApp(vlcError, fullscreen, ::setFullscreen)
            }
        }
        if (miniVisible) Window(
            onCloseRequest = DesktopWindows::closeMini,
            visible = !fullscreen,
            state = miniState,
            title = "Utaloom Mini player",
            icon = icon,
            alwaysOnTop = settings.miniPlayerAlwaysOnTop,
            onKeyEvent = ::shortcut,
        ) {
            window.minimumSize = java.awt.Dimension(340, 310)
            if (!fullscreen) CompositionLocalProvider(LocalPlayerBackdrop provides artwork) {
                MiniPlayer(::showMain)
            }
        }
        if (settings.dynamicIslandEnabled && islandVisible) CompositionLocalProvider(
            LocalPlayerVisible provides !fullscreen,
            LocalPlayerBackdrop provides artwork,
        ) {
            DynamicIslandDesktop(
                visible = !fullscreen,
                icon = icon,
                settings = settings,
                onShowMain = ::showMain,
                onClose = DesktopWindows::closeIsland,
            )
        }
    }
}

private val isLinux = System.getProperty("os.name").orEmpty().lowercase().contains("linux")
private val isWindows = System.getProperty("os.name").startsWith("Windows", ignoreCase = true)

/** Focused-window shortcuts. System-wide shortcuts are registered separately by GlobalHotkeys. */
private fun shortcut(e: KeyEvent): Boolean {
    if (e.type != KeyEventType.KeyDown) return false
    val ctrl = e.isCtrlPressed || e.isMetaPressed
    when {
        e.key == Key.MediaPlayPause -> Player.playPause()
        e.key == Key.MediaNext -> Player.next()
        e.key == Key.MediaPrevious -> Player.previous()
        ctrl && e.key == Key.Spacebar -> Player.playPause()
        ctrl && e.key == Key.DirectionRight -> Player.next()
        ctrl && e.key == Key.DirectionLeft -> Player.previous()
        ctrl && e.key == Key.DirectionUp -> Player.setVolume(Player.state.value.volume + 5)
        ctrl && e.key == Key.DirectionDown -> Player.setVolume(Player.state.value.volume - 5)
        ctrl && e.key == Key.L -> Player.state.value.current?.let(com.utaloom.data.Library::toggleLike)
        e.isAltPressed && e.key == Key.DirectionLeft -> Nav.back()
        else -> return false
    }
    return true
}
