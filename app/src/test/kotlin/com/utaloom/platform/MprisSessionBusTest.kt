package com.utaloom.platform

import com.utaloom.data.Paths
import com.utaloom.data.Song
import com.utaloom.data.Stores
import com.utaloom.playback.Player
import com.utaloom.playback.PlayerState
import java.awt.image.BufferedImage
import java.io.File
import java.net.URI
import java.nio.file.Files
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import javax.imageio.ImageIO
import kotlinx.coroutines.flow.MutableStateFlow
import org.freedesktop.dbus.connections.impl.DBusConnectionBuilder
import org.freedesktop.dbus.interfaces.Properties
import org.freedesktop.dbus.types.Variant
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test

/** Opt-in only: UTALOOM_TEST_MPRIS=1 dbus-run-session -- ./gradlew :app:test --tests '*MprisSessionBusTest' */
class MprisSessionBusTest {
    @Test
    fun privateBusPublishesLocalCoverAndReceivesCommands() {
        val isolated = File("build").canonicalFile.toPath()
        val data = System.getenv("XDG_DATA_HOME")
        assumeTrue("Run only under a private Linux D-Bus session with isolated Gradle test data",
            System.getProperty("os.name").contains("linux", ignoreCase = true)
                && System.getenv("UTALOOM_TEST_MPRIS") == "1" && !System.getenv("DBUS_SESSION_BUS_ADDRESS").isNullOrBlank()
                && data != null && File(data).canonicalFile.toPath().startsWith(isolated))
        val state = Player::class.java.getDeclaredField("_state").apply { isAccessible = true }.get(Player)
            as MutableStateFlow<PlayerState>
        val oldState = state.value
        val oldSettings = Stores.settings.value
        val cover = Files.createTempFile(Paths.dir.toPath(), "mpris-test-", ".png").toFile()
        val raised = CountDownLatch(1)
        val seeked = CountDownLatch(1)
        val busName = "org.mpris.MediaPlayer2.utaloom"
        val root = "org.mpris.MediaPlayer2"
        val player = "$root.Player"
        val objectPath = "/org/mpris/MediaPlayer2"
        try {
            val fixture = BufferedImage(28, 28, BufferedImage.TYPE_INT_RGB)
            fixture.setRGB(0, 0, 28, 28, IntArray(28 * 28) { 0xFF3366CC.toInt() }, 0, 28)
            assertTrue(ImageIO.write(fixture, "png", cover))
            Stores.settings.update { it.copy(offlineMode = true) }
            state.value = PlayerState(queue = listOf(Song("linuxsmoke1", "Linux media fixture", listOf("Utaloom"),
                thumbnail = cover.absolutePath, duration = 50)), index = 0, durationMs = 50_000)
            assertTrue("register isolated MPRIS service", Mpris.start(onRaise = { raised.countDown() }))
            DBusConnectionBuilder.forSessionBus().withShared(false).build().use { client ->
                val props = client.getRemoteObject(busName, objectPath, Properties::class.java)
                val controls = client.getRemoteObject(busName, objectPath, MediaPlayer2::class.java)
                fun meta() = props.GetAll(player).getValue("Metadata").value as Map<*, *>
                val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(12)
                var art: String? = null
                while (art == null && System.nanoTime() < deadline) {
                    art = (meta()["mpris:artUrl"] as? Variant<*>)?.value as? String
                    if (art == null) Thread.sleep(50)
                }
                val image = ImageIO.read(File(URI(checkNotNull(art) { "D-Bus did not publish artwork" })))
                assertEquals(0xFF3366CC.toInt(), image.getRGB(image.width / 2, image.height / 2))
                assertEquals("Linux media fixture", (meta()["xesam:title"] as Variant<*>).value)
                controls.Raise()
                assertTrue("Raise travelled over D-Bus to the service", raised.await(5, TimeUnit.SECONDS))
                client.addSigHandler(MediaPlayer2Player.Seeked::class.java) { signal ->
                    if (signal.position == 14_000_000L) seeked.countDown()
                }.use {
                    state.value = state.value.copy(positionMs = 14_000, positionRevision = 1)
                    assertTrue("Seeked travelled over D-Bus", seeked.await(5, TimeUnit.SECONDS))
                }
            }
        } finally {
            Mpris.stop()
            state.value = oldState
            Stores.settings.update { oldSettings }
            DesktopMediaArtwork.cached(cover.absolutePath)?.delete()
            cover.delete()
        }
    }
}