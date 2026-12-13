package com.utaloom.playback

import com.sun.net.httpserver.HttpServer
import com.utaloom.data.*
import com.utaloom.platform.NativeLibs
import com.utaloom.ui.translateUi
import kotlinx.serialization.json.Json
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.net.InetSocketAddress
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.file.Files
import java.time.LocalDateTime
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

class DesktopPortTest {
    private val song = Song("testSong001", "Home", listOf("Unknown"))
    private val owner = cacheOwner(Settings())
    private fun track(size: Long) = CachedTrack(song, owner, "AUTO", size, -3.5)

    @Test fun cachesOnlyCompleteRenditionsAndRespectsClear() {
        val dir = Files.createTempDirectory("utaloom-cache").toFile()
        try {
            val cache = StreamCache(dir) { 1 }
            val track = track(10)
            cache.writer(track, 4)!!.use {
                it.put(8, byteArrayOf(8, 9))
                it.put(0, byteArrayOf(0, 1, 2, 3))
                assertNull(cache.lookup(song.id, owner, "AUTO", false))
                it.put(4, byteArrayOf(4, 5, 6, 7))
            }
            val restart = StreamCache(dir) { 1 }
            assertArrayEquals(ByteArray(10) { it.toByte() }, restart.lookup(song.id, owner, "AUTO", false)!!.first.readBytes())
            assertNull(restart.lookup(song.id, owner, "LOW", false))
            assertNull(restart.lookup(song.id, cacheOwner(Settings(accountEmail = "other")), "AUTO", true))
            assertEquals(track, restart.lookup(song.id, owner, "LOW", true)?.second)
            restart.writer(track, 10)!!.use {
                restart.trim(clear = true)
                it.put(0, ByteArray(10))
            }
            restart.writer(track, 4)!!.use { it.put(0, ByteArray(4)) }
            assertTrue(dir.listFiles()!!.isEmpty())
            assertNull(restart.writer(track(2_000_000), 512))
        } finally { dir.deleteRecursively() }
    }

    @Test fun stalledAddonRecoversAtFiveSecondsAndIgnoresInterruptedWaits() {
        val watch = BufferWatch()
        val second = 1_000_000_000L
        assertFalse(watch.expired(1, true, 0))
        assertFalse(watch.expired(1, true, 5 * second - 1))
        assertTrue(watch.expired(1, true, 5 * second))
        assertFalse(watch.expired(-1, true, 20 * second))
        assertFalse(watch.expired(1, true, 21 * second))
        assertFalse(watch.expired(2, false, 30 * second))
        assertFalse(watch.expired(2, false, 44 * second))
        assertTrue(watch.expired(2, false, 45 * second))
    }

    @Test fun sleepTimerHasOneWindowAcrossMidnight() {
        val start = LocalDateTime.of(2026, 12, 31, 22, 0)
        val date = start.toLocalDate()
        assertNull(sleepWindowDate(start.minusMinutes(1), 1320, 300))
        assertEquals(date, sleepWindowDate(start, 1320, 300))
        assertEquals(date, sleepWindowDate(start.plusHours(6), 1320, 300))
        assertNull(sleepWindowDate(start.plusHours(7), 1320, 300))
        assertNull(sleepWindowDate(start, 1320, 1320))
        assertEquals(date, sleepWindowDate(start, 1200, 1360))
    }

    @Test fun autoEqValidatesAllTenGainsAndHandlesNativeCenterFrequencies() {
        val item = AutoEq.parseIndex("- [Sony WH-1000XM4](./oratory1990/over-ear/Sony%20WH-1000XM4) by oratory1990").single()
        val profile = "Preamp: -5.8 dB\n" + AudioEffects.defaultBandFreqs.mapIndexed { i, hz ->
            "Filter ${i + 1}: ON PK Fc $hz Hz Gain ${i - 5}.0 dB Q 1.41"
        }.joinToString("\n")
        val preset = AutoEq.parsePreset(item.model, profile, AudioEffects.defaultBandFreqs)
        assertEquals("AutoEq · Sony WH-1000XM4", preset.name)
        assertEquals(-5.8f, preset.preamp)
        assertEquals((-5..4).map(Int::toFloat), preset.bands)
        assertTrue(AutoEq.parsePreset(item.model, profile, listOf(90f)).bands.single() in -4f..-3f)
        assertTrue(runCatching { AutoEq.parsePreset("Bad", "Preamp: 0 dB", listOf(90f)) }.isFailure)
    }

    @Test fun canvasAndPlaylistsAlwaysUseTheSameConnectionStatus() {
        val original = Stores.settings.value
        try {
            Stores.settings.update { Settings() }
            assertFalse(SpotifyLibrary.connected)
            Stores.settings.update { it.copy(spotifySpDc = "test-fixture") }
            assertTrue(Stores.settings.value.spotifyConnected)
            assertTrue(SpotifyLibrary.connected)
            Stores.settings.update { it.copy(offlineMode = true) }
            assertTrue(SpotifyLibrary.connected)
            Stores.settings.update { it.copy(spotifySpDc = null) }
            assertFalse(SpotifyLibrary.connected)
        } finally { Stores.settings.update { original } }
    }

    @Test fun localizesDisplayTextAndKeepsPinIdentifiersSeparate() {
        val pin = HomePin("song", SavedRef(song.id, song.title), song)
        val album = HomePin("album", pin.ref)
        val lib = LibraryState().togglePin(pin).togglePin(album)
        val restored = Json.decodeFromString<LibraryState>(Json.encodeToString(LibraryState.serializer(), lib))
        assertEquals(listOf(pin), restored.togglePin(album).speedDial)
        assertEquals("Home", restored.speedDial.last().song?.title)
        assertEquals("Beranda", translateUi("Home", "id"))
        assertEquals("Home", translateUi("Home", "en"))
        assertEquals("Otomatis\nSumber musik", translateUi("Automatic\nMusic sources", "id"))
        assertEquals("5 lagu", translateUi("5 songs", "id"))
        assertEquals("Prefer Dolby Atmos", translateUi("Prefer Dolby Atmos", "unknown"))
    }

    @Test fun encoreChoosesAReplayPeakAwayFromIntroAndFallsBackWhenFlat() {
        val heat = Heatmap(2_000, List(90) { if (it in 34..39) 0.95f else 0.16f })
        assertTrue(EncoreBestPart.pick(heat) in 60_000L..80_000L)
        assertEquals(54_000L, EncoreBestPart.pick(Heatmap(2000, List(90) { 0.5f })))
        assertEquals(0L, EncoreBestPart.fallbackMs(25_000))
    }

    @Test(timeout = 20_000)
    fun vlcCanSeekAcrossRealBoundedHttpResponses() {
        assumeTrue(NativeLibs.discoverVlc() == null)
        val bytes = ByteBuffer.allocate(160044).order(ByteOrder.LITTLE_ENDIAN).apply {
            put("RIFF".toByteArray()); putInt(160036); put("WAVEfmt ".toByteArray())
            putInt(16); putShort(1); putShort(1); putInt(8000); putInt(16000); putShort(2); putShort(16)
            put("data".toByteArray()); putInt(160000)
        }.array()
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        val reads = CopyOnWriteArrayList<Int>()
        val old = Stores.settings.value
        val engine = createAudioEngine(0)
        val ready = CountDownLatch(1)
        val advanced = CountDownLatch(1)
        try {
            Stores.settings.update { it.copy(offlineMode = false, streamCacheMb = 0) }
            server.createContext("/audio") { exchange ->
                exchange.use {
                    val range = exchange.requestHeaders.getFirst("Range").removePrefix("bytes=").split('-')
                    val start = range.first().toInt()
                    val end = range.last().toInt()
                    reads += end - start + 1
                    exchange.responseHeaders.add("Content-Range", "bytes $start-$end/${bytes.size}")
                    exchange.sendResponseHeaders(206, (end - start + 1).toLong())
                    exchange.responseBody.write(bytes, start, end - start + 1)
                }
            }
            server.start()
            val stream = StreamInput("http://127.0.0.1:${server.address.port}/audio", emptyMap(), track(bytes.size.toLong()), 8192L)
            engine.setVolume(0)
            engine.addListener(object : AudioEngine.Listener {
                override fun playing() { ready.countDown() }
                override fun timeChanged(timeMs: Long) { if (timeMs >= 7100) advanced.countDown() }
            })
            assertTrue(engine.loadStream(stream, false))
            assertTrue("VLC did not play", ready.await(6, TimeUnit.SECONDS))
            assertTrue(engine.isSeekable)
            engine.seek(7000L)
            assertTrue("Seek did not advance", advanced.await(4, TimeUnit.SECONDS))
            assertTrue(reads.size > 2 && reads.all { it in 1..8192 })
        } finally {
            engine.release()
            server.stop(0)
            Stores.settings.update { old }
        }
    }
}
