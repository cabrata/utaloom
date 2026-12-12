package com.utaloom

import com.utaloom.data.Library
import com.utaloom.data.Paths
import com.utaloom.data.Song
import com.utaloom.data.Stores
import com.utaloom.playback.Player
import java.awt.Window
import java.io.ByteArrayInputStream
import java.io.File
import java.util.UUID
import java.util.concurrent.TimeUnit
import javax.sound.sampled.AudioFileFormat
import javax.sound.sampled.AudioFormat
import javax.sound.sampled.AudioInputStream
import javax.sound.sampled.AudioSystem
import javax.swing.SwingUtilities
import kotlin.concurrent.thread

/** Drives the real Windows session manager against the packaged Utaloom window and two silent tracks. */
internal object WindowsMediaAcceptance {
    fun run() {
        val marker = "Utaloom SMTC " + UUID.randomUUID()
        val tracks = listOf(Song("smtc-test01", marker + " A", listOf("Utaloom fixture"), album = "Windows acceptance", duration = 60),
            Song("smtc-test02", marker + " B", listOf("Utaloom fixture"), album = "Windows acceptance", duration = 60))
        for (track in tracks) {
            // Match the downloader's managed filenames. VLC detects the RIFF container
            // by signature, so the smoke test can use silent PCM without an encoder.
            val file = Paths.downloads.resolve(track.id + ".m4a")
            val silence = ByteArrayInputStream(ByteArray(60 * 8_000 * 2))
            AudioInputStream(silence, AudioFormat(8_000f, 16, 1, true, false), 60 * 8_000L).use {
                AudioSystem.write(it, AudioFileFormat.Type.WAVE, file)
            }
            Library.setDownloaded(track.id, file.absolutePath, track)
            check(com.utaloom.playback.Downloads.isDownloaded(track.id))
        }
        Stores.settings.update {
            it.copy(offlineMode = true, persistentQueue = false, globalHotkeysEnabled = false,
                dynamicIslandEnabled = false, minimizeToTray = false)
        }
        thread(name = "windows-media-test", isDaemon = true) { runApp(exitProcessOnExit = false) }
        await("App window") { Player.available && Window.getWindows().any { it.isShowing } }
        SwingUtilities.invokeAndWait { Player.playQueue(tracks) }
        try {
            await("Silent offline fixture is playing") { Player.state.value.isPlaying }
        } catch (failure: IllegalStateException) {
            val state = Player.state.value
            error("SMTC setup does not yet have a playing track: " + state.current?.id + "; " + state.error)
        }
        val powershell = File(System.getenv("SystemRoot"), "System32/WindowsPowerShell/v1.0/powershell.exe")
        val probe = File("../scripts/test-windows-media.ps1").canonicalFile
        check(probe.isFile) { "Missing Windows SMTC probe" }
        fun windows(action: String, track: Song) {
            val p = ProcessBuilder(powershell.absolutePath, "-NoProfile", "-NonInteractive", "-File", probe.absolutePath,
                "-Operation", action, "-Title", track.title, "-Marker", marker).redirectErrorStream(true).start()
            if (!p.waitFor(25, TimeUnit.SECONDS)) {
                p.destroyForcibly()
                error("Windows SMTC probe timed out: " + action)
            }
            val report = p.inputStream.bufferedReader().use { it.readText() }.trim()
            check(p.exitValue() == 0) { report }
            println(report)
        }
        windows("Playing", tracks[0])
        windows("Pause", tracks[0])
        await("Windows Pause reaches the player") { !Player.state.value.isPlaying }
        windows("Paused", tracks[0])
        windows("Play", tracks[0])
        await("Windows Play reaches the player") { Player.state.value.isPlaying }
        windows("Next", tracks[0])
        await("Windows Next reaches the player") { Player.state.value.current?.id == tracks[1].id }
        windows("Playing", tracks[1])
        SwingUtilities.invokeAndWait { Player.pause(); Player.seekTo(0) }
        windows("Previous", tracks[1])
        await("Windows Previous reaches the player") { Player.state.value.current?.id == tracks[0].id }
        windows("Playing", tracks[0])
        SwingUtilities.invokeAndWait { Player.stop() }
        windows("Absent", tracks[0])
        println("PASS Windows SMTC: metadata, playback status, four controls and session cleanup")
    }

    private fun await(label: String, ready: () -> Boolean) {
        val until = System.nanoTime() + 12_000_000_000L
        while (!ready()) {
            check(System.nanoTime() < until) { "Timed out: " + label }
            Thread.sleep(30)
        }
    }
}
