package com.utaloom.playback

import com.utaloom.data.Library
import com.utaloom.data.Paths
import com.utaloom.data.Song
import com.utaloom.data.Stores
import com.utaloom.platform.NativeLibs
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import uk.co.caprica.vlcj.player.base.MediaPlayer
import java.io.DataOutputStream
import java.io.File
import java.util.UUID
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

/** Local WAVs exercise the real preload factory; fake engines make cancellation races observable. */
class NativeTransitionsTest {
    @Test(timeout = 15_000)
    fun nativeCrossfadeActuallyPlaysBothEnginesBeforePauseCleansUp() = withPlayer(native = true) {
        Stores.settings.update { it.copy(crossfadeSeconds = 2) }
        Player.playQueue(songs)
        await("first WAV playing") { Player.state.value.isPlaying && Player.state.value.positionMs > 0 }
        val outgoing = currentEngine()
        await("second WAV preloaded") { preparedReady() }
        val incoming = preparedEngine()!!
        assertNotSame(outgoing, incoming)
        await("preloaded successor paused and silent") {
            nativeSnapshot(incoming)?.single()?.let { !it.playing && it.volume == 0 } == true
        }

        Player.seekTo(8_200)
        await("two native engines playing at partial gain during crossfade") {
            val pair = nativeSnapshot(outgoing, incoming)
            currentEngine() === incoming && field("fading") === outgoing &&
                pair != null && pair.all { it.playing && it.timeMs > 0 && it.volume in 1 until VOLUME }
        }
        assertEquals(second.id, Player.state.value.current?.id)
        assertEquals(1, Player.state.value.index)
        Player.pause()
        await("native successor paused at normal gain") {
            val status = nativeSnapshot(incoming)?.single()
            status != null && !status.playing && status.volume == VOLUME
        }
        assertFalse(Player.state.value.isPlaying)
        assertTransitionsCleared()
    }

    @Test(timeout = 15_000)
    fun nativeGaplessWaitsForEofThenReusesThePreparedEngine() = withPlayer(native = true) {
        Stores.settings.update { it.copy(crossfadeSeconds = 0) }
        Player.playQueue(songs)
        await("first WAV playing") { Player.state.value.isPlaying && Player.state.value.positionMs > 0 }
        val outgoing = currentEngine()
        val ended = AtomicBoolean()
        outgoing.addListener(object : AudioEngine.Listener {
            override fun finished() { ended.set(true) }
        })
        await("gapless successor preloaded") { preparedReady() }
        val incoming = preparedEngine()!!
        assertNotSame(outgoing, incoming)
        assertFalse(nativeSnapshot(incoming)!!.single().playing)
        Player.seekTo(9_000)
        await("outgoing WAV reached final second") { nativeSnapshot(outgoing)?.single()?.timeMs?.let { it >= 9_000 } == true }
        assertSame("Gapless must not advance early", outgoing, currentEngine())
        assertEquals(0, Player.state.value.index)
        assertFalse(ended.get())
        await("preloaded successor playing after EOF") {
            ended.get() && Player.state.value.index == 1 && Player.state.value.isPlaying
        }
        assertTrue("Gapless swap requires outgoing EOF", ended.get())
        assertSame("Normal reload on the old engine is not a preloaded transition", incoming, currentEngine())
        val status = nativeSnapshot(incoming)!!.single()
        assertTrue(status.playing)
        assertTrue("Successor must contain the second WAV", status.mrl.endsWith(secondFile.name))
        assertEquals(VOLUME, status.volume)
        assertTransitionsCleared()
    }

    @Test(timeout = 15_000)
    fun failedPreloadNeverSkipsTheCurrentTracksTail() = withPlayer {
        Stores.library.update { it.copy(downloaded = it.downloaded - second.id) }
        val outgoing = loadFakeQueue()
        for (position in listOf(9_100L, 9_600L, 9_999L)) {
            outgoing.tick(position)
            advanceAudio()
            (field("prepareJob") as? Job)?.join()
            assertSame(outgoing, currentEngine())
            assertEquals("Missing preload must not trigger early next at $position ms", 0, Player.state.value.index)
            assertEquals(position, Player.state.value.positionMs)
            assertTrue(outgoing.playing)
            assertEquals(1, outgoing.loads.size)
            assertNull(field("prepared"))
            assertNull(field("fading"))
            assertNull(Player.state.value.error)
        }
    }

    @Test(timeout = 15_000)
    fun hostAndGuestBypassPreparedTransitions() {
        for (guest in listOf(false, true)) withPlayer {
            val outgoing = loadFakeQueue()
            val incoming = prepareFake()
            if (guest) Player.remoteControlled = true else Player.hooks = object : PlayerHooks {}
            outgoing.tick(9_500)
            advanceAudio()
            await("room discarded prepared engine") { incoming.releases.get() == 1 }
            assertSame(outgoing, currentEngine())
            assertEquals(0, Player.state.value.index)
            assertEquals(0, incoming.plays.get())
            assertTransitionsCleared()
        }
    }

    @Test(timeout = 15_000)
    fun joiningRoomDuringFadeReleasesOutgoingAndRestoresIncomingGain() {
        for (guest in listOf(false, true)) withPlayer {
            val (outgoing, incoming) = startFakeFade()
            if (guest) Player.remoteControlled = true else Player.hooks = object : PlayerHooks {}
            advanceAudio()
            await("room released fading engine") { outgoing.releases.get() == 1 }
            assertSame(incoming, currentEngine())
            assertTrue(incoming.playing)
            assertTransitionsCleared()
            assertEquals("Room bypass must not leave the successor at partial fade gain", VOLUME, incoming.level)
        }
    }

    @Test(timeout = 15_000)
    fun pauseBeforeTransitionReleasesMutedPreparedEngineExactlyOnce() = withPlayer {
        val outgoing = loadFakeQueue()
        val incoming = prepareFake()
        Player.pause()
        await("paused preload released") { incoming.releases.get() == 1 }
        assertSame(outgoing, currentEngine())
        assertFalse(outgoing.playing)
        assertEquals(0, incoming.plays.get())
        assertEquals(0, outgoing.releases.get())
        assertTransitionsCleared()
        stableFor(150) { assertFalse(Player.state.value.isPlaying); assertEquals(1, incoming.releases.get()) }
    }

    @Test(timeout = 15_000)
    fun pauseDuringFadeCancelsRampAndKeepsSuccessorPausedAtNormalGain() = withPlayer {
        val (outgoing, incoming) = startFakeFade()
        Player.pause()
        await("paused fade released outgoing engine") { outgoing.releases.get() == 1 }
        assertSame(incoming, currentEngine())
        assertFalse(incoming.playing)
        assertEquals(VOLUME, incoming.level)
        assertTransitionsCleared()
        stableFor(200) {
            assertFalse(Player.state.value.isPlaying)
            assertFalse(incoming.playing)
            assertEquals(VOLUME, incoming.level)
            assertEquals(1, outgoing.releases.get())
        }
    }

    @Test(timeout = 15_000)
    fun replacingQueueDuringFadeReleasesOldEngineAndRejectsItsLateEvents() = withPlayer {
        val (outgoing, incoming) = startFakeFade()
        val retiredListeners = outgoing.savedListeners.toList()
        Player.playQueue(listOf(first), play = false)
        await("replacement WAV loaded paused") { incoming.loads.size == 2 && !Player.state.value.isBuffering }
        await("replacement retired old fade engine") { outgoing.releases.get() == 1 }
        assertSame(incoming, currentEngine())
        assertEquals(first.id, Player.state.value.current?.id)
        assertFalse(incoming.playing)
        retiredListeners.forEach { it.timeChanged(9_999); it.finished(); it.playing() }
        stableFor(150) {
            assertEquals(first.id, Player.state.value.current?.id)
            assertEquals(0, Player.state.value.index)
            assertFalse(Player.state.value.isPlaying)
            assertEquals(2, incoming.loads.size)
        }
        assertTransitionsCleared()
    }

    @Test(timeout = 15_000)
    fun repeatOneNeverConsumesPreparedSuccessorAndRestartsCurrentEngine() = withPlayer {
        val outgoing = loadFakeQueue()
        val incoming = prepareFake()
        Player.cycleRepeat()
        Player.cycleRepeat()
        assertEquals(RepeatMode.ONE, Player.state.value.repeat)
        outgoing.tick(9_500)
        advanceAudio()
        assertSame(outgoing, currentEngine())
        assertEquals(0, incoming.plays.get())
        outgoing.finish()
        await("repeat one restarted original WAV") { outgoing.seeks.contains(0L) && outgoing.playing }
        assertSame(outgoing, currentEngine())
        assertEquals(first.id, Player.state.value.current?.id)
        assertEquals(0, Player.state.value.index)
        assertEquals(1, outgoing.loads.size)
        assertEquals(0, incoming.plays.get())
        Player.stop()
        await("unused repeat-one preload released") { incoming.releases.get() == 1 }
        assertTransitionsCleared()
    }

    private fun withPlayer(native: Boolean = false, block: suspend Fixture.() -> Unit): Unit = runBlocking {
        if (native) assumeTrue("libVLC required for native transition fixtures", NativeLibs.discoverVlc() == null)
        val oldSettings = Stores.settings.value
        val oldLibrary = Stores.library.value
        val oldQueue = Stores.queue.value
        val oldHooks = Player.hooks
        val oldRemote = Player.remoteControlled
        val fixture = Fixture()
        try {
            stopPlayer()
            Stores.settings.update { it.copy(volume = VOLUME, crossfadeSeconds = 1, gaplessPlayback = true,
                skipSilence = false, normalizeVolume = false, playbackSpeed = 1f, playbackPitch = 0,
                offlineMode = true, smartShuffle = false, autoRadio = false, autoSkipOnError = false,
                persistentQueue = false, pauseHistory = true) }
            fixture.songs.zip(listOf(fixture.firstFile, fixture.secondFile)).forEach { (song, file) ->
                Library.setDownloaded(song.id, file.absolutePath, song)
                assertEquals("Fixture must pass managed-download validation", file, Downloads.downloadedFile(song.id))
            }
            if (native) assertTrue("Player.init failed: ${Player.state.value.error}", Player.init())
            withTimeout(10_000) { fixture.block() }
        } finally {
            withContext(NonCancellable) {
                try { stopPlayer() } finally {
                    Stores.settings.update { oldSettings }
                    Stores.library.update { oldLibrary }
                    Stores.queue.update { oldQueue }
                    Stores.flushAll()
                    Player.hooks = oldHooks
                    Player.remoteControlled = oldRemote
                    withTimeoutOrNull(1_000) {
                        while (listOf(fixture.firstFile, fixture.secondFile).any { it.exists() && !it.delete() }) delay(25)
                    }
                }
            }
        }
    }

    private class Fixture {
        val first = Song(UUID.randomUUID().toString().replace("-", "").take(11), "First transition fixture", listOf("Utaloom test"), duration = 10)
        val second = Song(UUID.randomUUID().toString().replace("-", "").take(11), "Second transition fixture", listOf("Utaloom test"), duration = 10)
        // VLC sniffs RIFF PCM; paths still obey the managed downloader's 11-character ID and extension policy.
        val firstFile = Paths.downloads.resolve("${first.id}.m4a").also { check(it.createNewFile()); writeWav(it, 20) }
        val secondFile = Paths.downloads.resolve("${second.id}.webm").also { check(it.createNewFile()); writeWav(it, 10) }
        val songs = listOf(first, second)

        suspend fun loadFakeQueue(): RecordingEngine {
            val engine = RecordingEngine()
            setField("mp", engine)
            Player.setVolume(VOLUME)
            Player.playQueue(songs)
            await("fake first WAV loaded") { engine.loads.size == 1 && Player.state.value.isPlaying }
            return engine
        }

        fun prepareFake(): RecordingEngine {
            val engine = RecordingEngine()
            engine.load(secondFile.absolutePath, emptyMap(), startPaused = true)
            // Same private holders used by prepareNext, without invoking its native engine factory.
            val mediaType = Player::class.java.declaredClasses.single { it.simpleName == "ResolvedMedia" }
            val mediaConstructor = mediaType.declaredConstructors.single { !it.isSynthetic }.apply { isAccessible = true }
            val media = mediaConstructor.newInstance(*mediaConstructor.parameterTypes.mapIndexed { index, type ->
                when {
                    index == 0 -> secondFile.absolutePath
                    index == 1 -> emptyMap<String, String>()
                    type == Double::class.javaPrimitiveType -> 1.0
                    else -> null
                }
            }.toTypedArray())
            val preparedType = Player::class.java.declaredClasses.single { it.simpleName == "PreparedTrack" }
            val constructor = preparedType.declaredConstructors.single { !it.isSynthetic }.apply { isAccessible = true }
            val prepared = constructor.newInstance(second, 1, engine, (field("generation") as AtomicLong).get(), media)
            preparedType.getDeclaredField("ready").apply { isAccessible = true }.setBoolean(prepared, true)
            setField("prepared", prepared)
            return engine
        }

        suspend fun startFakeFade(): Pair<RecordingEngine, RecordingEngine> {
            val outgoing = loadFakeQueue()
            val incoming = prepareFake()
            outgoing.tick(9_100)
            advanceAudio()
            await("fake engines overlap at partial gain") {
                field("fading") === outgoing && currentEngine() === incoming &&
                    outgoing.playing && incoming.playing && outgoing.level in 1 until VOLUME && incoming.level in 1 until VOLUME
            }
            return outgoing to incoming
        }
    }

    private class RecordingEngine : AudioEngine {
        val loads = CopyOnWriteArrayList<String>()
        val seeks = CopyOnWriteArrayList<Long>()
        val savedListeners = CopyOnWriteArrayList<AudioEngine.Listener>()
        private val listeners = CopyOnWriteArrayList<AudioEngine.Listener>()
        val plays = AtomicInteger()
        val releases = AtomicInteger()
        @Volatile var playing = false
        @Volatile var level = 0
        @Volatile private var position = 0L
        override fun addListener(listener: AudioEngine.Listener) { listeners += listener; savedListeners += listener }
        override fun removeListener(listener: AudioEngine.Listener) { listeners -= listener }
        override fun submit(task: () -> Unit) = task()
        override fun play() { plays.incrementAndGet(); playing = true; listeners.forEach { it.playing() } }
        override fun setPause(paused: Boolean) {
            if (!paused) { play(); return }
            playing = false
            listeners.forEach { it.paused() }
        }
        override fun seek(positionMs: Long) { seeks += positionMs; tick(positionMs) }
        override fun stop() { playing = false; listeners.forEach { it.stopped() } }
        override fun setVolume(volume: Int) { level = volume }
        override fun load(url: String, headers: Map<String, String>, startPaused: Boolean): Boolean {
            loads += url
            position = 0
            listeners.forEach { it.lengthChanged(10_000) }
            if (startPaused) setPause(true) else play()
            return true
        }
        override val time get() = position
        override val isSeekable = true
        override fun release() { releases.incrementAndGet(); playing = false; listeners.clear() }
        fun tick(ms: Long) { position = ms; listeners.forEach { it.timeChanged(ms) } }
        fun finish() { playing = false; listeners.forEach { it.finished() } }
    }

    private data class NativeSnapshot(val playing: Boolean, val timeMs: Long, val volume: Int, val mrl: String)

    companion object {
        private const val VOLUME = 40
        private fun playerField(name: String) = Player::class.java.getDeclaredField(name).apply { isAccessible = true }
        private fun field(name: String): Any? = playerField(name).get(Player)
        private fun setField(name: String, value: Any?) = playerField(name).set(Player, value)
        private fun currentEngine() = field("mp") as AudioEngine
        private fun preparedEngine(): AudioEngine? = field("prepared")?.let { next ->
            next.javaClass.getDeclaredField("engine").apply { isAccessible = true }.get(next) as AudioEngine
        }
        private fun preparedReady(): Boolean = field("prepared")?.let { next ->
            next.javaClass.getDeclaredField("ready").apply { isAccessible = true }.getBoolean(next)
        } == true
        private fun advanceAudio() { Player::class.java.getDeclaredMethod("advanceAudio").apply { isAccessible = true }.invoke(Player) }

        private fun assertTransitionsCleared() {
            assertNull(field("prepared"))
            assertNull(field("fading"))
            assertFalse("Transition coroutine must not remain active", (field("transitionJob") as? Job)?.isActive == true)
            assertFalse(field("crossfading") as Boolean)
            assertEquals(1.0, field("fadeProgress") as Double, 0.0)
        }

        private suspend fun stopPlayer() {
            Player.hooks = null
            Player.remoteControlled = false
            val jobs = listOf("loadJob", "retryJob", "radioJob", "persistJob", "audioJob", "prepareJob", "transitionJob", "silenceJob")
                .mapNotNull { field(it) as? Job }
            Player.stop(fromRemote = true)
            Player.release()
            withTimeout(2_000) { jobs.forEach { it.cancelAndJoin() } }
        }

        private suspend fun await(message: String, condition: suspend () -> Boolean) {
            val done = withTimeoutOrNull(5_000) {
                while (!condition()) delay(10)
                true
            }
            assertTrue("$message; state=${Player.state.value}", done == true)
        }

        private suspend fun stableFor(durationMs: Long, assertion: () -> Unit) {
            val end = System.nanoTime() + durationMs * 1_000_000
            do { assertion(); delay(10) } while (System.nanoTime() < end)
        }

        private suspend fun nativeSnapshot(vararg engines: AudioEngine): List<NativeSnapshot>? = withTimeout(1_000) {
            val driver = synchronized(Player) { field("mp") as? AudioEngine } ?: return@withTimeout null
            suspendCancellableCoroutine { continuation ->
                driver.submit {
                    try {
                        val result = synchronized(Player) {
                            // Never dereference an engine which releaseLater may already have freed.
                            if (driver !== field("mp") || engines.any { it !== field("mp") && it !== field("fading") && it !== preparedEngine() }) null
                            else engines.map { engine ->
                                val native = engine.javaClass.getDeclaredField("player").apply { isAccessible = true }.get(engine) as MediaPlayer
                                NativeSnapshot(native.status().isPlaying, native.status().time(), native.audio().volume(), native.media().info().mrl().orEmpty())
                            }
                        }
                        if (continuation.isActive) continuation.resumeWith(Result.success(result))
                    } catch (failure: Throwable) {
                        if (continuation.isActive) continuation.resumeWith(Result.failure(failure))
                    }
                }
            }
        }

        private fun writeWav(file: File, halfPeriod: Int) {
            val rate = 8_000
            val samples = rate * 10
            DataOutputStream(file.outputStream().buffered()).use { out ->
                fun int(value: Int) = out.writeInt(Integer.reverseBytes(value))
                fun short(value: Int) = out.writeShort(java.lang.Short.reverseBytes(value.toShort()).toInt())
                out.writeBytes("RIFF"); int(36 + samples * 2); out.writeBytes("WAVEfmt ")
                int(16); short(1); short(1); int(rate); int(rate * 2); short(2); short(16)
                out.writeBytes("data"); int(samples * 2)
                // Quiet distinct PCM tones, no microphone, network, ffmpeg or external fixtures.
                repeat(samples) { short(if ((it / halfPeriod) % 2 == 0) 96 else -96) }
            }
        }
    }
}
