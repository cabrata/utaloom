package com.utaloom.playback

import com.utaloom.data.Song
import com.utaloom.data.PersistedQueue
import com.utaloom.data.Stores
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.*
import org.junit.Test
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicLong

class AndroidPlaybackPreferencesTest {
    private val songs = listOf(
        Song("androidsong1", "One", listOf("Artist")),
        Song("androidsong2", "Two", listOf("Artist")),
        Song("androidsong3", "Three", listOf("Artist")),
    )

    @Test fun persistentShuffleAndRepeatRoundTripWithDuplicateOccurrences() {
        val original = listOf(songs[0], songs[1], songs[0], songs[2])
        val shuffled = listOf(songs[0], songs[2], songs[1], songs[0])
        val saved = persistedQueueSnapshot(PlayerState(queue = shuffled, index = 2, positionMs = 3210,
            shuffle = true, repeat = RepeatMode.ALL), originalOrder = original)
        assertEquals(shuffled, saved.songs)
        assertEquals(original, saved.originalOrder)
        assertEquals(2, saved.index)
        assertEquals(3210L, saved.positionMs)
        assertTrue(saved.shuffle)
        assertEquals("ALL", saved.repeatMode)
        assertEquals(PersistedQueue(), persistedQueueSnapshot(PlayerState()))
    }

    @Test fun boundedWindowKeepsCurrentSongAndItsRelativeUnshuffledOccurrence() {
        val queue = List(1100) { Song("track${it.toString().padStart(7, '0')}", "Track $it", listOf("Artist")) }
        val saved = persistedQueueSnapshot(PlayerState(queue = queue, index = 800, shuffle = true), originalOrder = queue)
        assertEquals(500, saved.songs.size)
        assertEquals(queue[800], saved.songs[saved.index])
        assertEquals(saved.songs, saved.originalOrder)
        val invalidOriginal = persistedQueueSnapshot(PlayerState(queue = queue.take(3), index = 1, shuffle = true), originalOrder = queue.take(2))
        assertTrue(invalidOriginal.originalOrder.isEmpty())
    }

    @Test fun restoredShuffleUsesQueueSnapshotAndKeepsCurrentDuplicateOccurrence() = withPlayer {
        val original = listOf(songs[0], songs[1], songs[0], songs[2])
        val shuffled = listOf(songs[0], songs[2], songs[1], songs[0])
        Stores.settings.update { it.copy(savedShuffle = false, savedRepeatMode = "OFF") }
        Stores.queue.update { PersistedQueue(shuffled, 3, 3210, "Saved", true, "ALL", original) }
        invoke("restoreQueue")
        assertTrue(Player.state.value.shuffle)
        assertEquals(RepeatMode.ALL, Player.state.value.repeat)
        assertEquals(3210L, Player.state.value.positionMs)
        Player.toggleShuffle()
        assertEquals(original, Player.state.value.queue)
        assertEquals("Current duplicate must not jump to its first occurrence", 2, Player.state.value.index)
        assertFalse(Player.state.value.shuffle)
    }

    @Test fun disablingRestoredShuffleDoesNotResurrectRemovedDuplicates() = withPlayer {
        val original = listOf(songs[0], songs[1], songs[0], songs[2])
        Stores.queue.update { PersistedQueue(listOf(songs[0], songs[2], songs[1], songs[0]), 3,
            shuffle = true, originalOrder = original) }
        invoke("restoreQueue")
        Player.removeFromQueue(0)
        Player.toggleShuffle()
        assertEquals(listOf(songs[0], songs[1], songs[2]), Player.state.value.queue)
        assertEquals("Current duplicate must retain occurrence identity", 0, Player.state.value.index)
        assertEquals(1, Player.state.value.queue.count { it.id == songs[0].id })
    }

    @Test fun rememberModesOffRestoresQueueWithoutShuffleOrRepeat() = withPlayer {
        Stores.settings.update { it.copy(rememberShuffleAndRepeat = false, savedShuffle = true, savedRepeatMode = "ALL") }
        Stores.queue.update { PersistedQueue(songs, 1, 1234, shuffle = true, repeatMode = "ONE", originalOrder = songs) }
        invoke("restoreQueue")
        assertEquals(songs, Player.state.value.queue)
        assertEquals(1, Player.state.value.index)
        assertFalse(Player.state.value.shuffle)
        assertEquals(RepeatMode.OFF, Player.state.value.repeat)
        assertNull(field("originalOrder"))
    }

    @Test fun invalidRestoredOrderAndRepeatKeepSafeQueueDefaults() = withPlayer {
        Stores.queue.update { PersistedQueue(songs, 1, -500, shuffle = true, repeatMode = "invalid",
            originalOrder = listOf(songs[0], songs[0], songs[0])) }
        invoke("restoreQueue")
        assertNull(field("originalOrder"))
        assertEquals(RepeatMode.OFF, Player.state.value.repeat)
        assertEquals(0L, Player.state.value.positionMs)
        Player.toggleShuffle()
        assertEquals(songs, Player.state.value.queue)
        assertEquals(1, Player.state.value.index)
    }

    @Test fun disabledQueuePersistenceKeepsSavedQueueIntact() = withPlayer {
        val saved = PersistedQueue(songs, 1, 1234, shuffle = true, repeatMode = "ONE", originalOrder = songs)
        Stores.queue.update { saved }
        Stores.settings.update { it.copy(persistentQueue = false) }
        invoke("restoreQueue")
        assertTrue(Player.state.value.queue.isEmpty())
        Player.playQueue(songs.reversed())
        invoke("persist")
        Player.stop()
        assertEquals(saved, Stores.queue.value)
        Stores.settings.update { it.copy(persistentQueue = true) }
        invoke("restoreQueue")
        assertEquals(songs, Player.state.value.queue)
        assertTrue(Player.state.value.shuffle)
        assertEquals(RepeatMode.ONE, Player.state.value.repeat)
    }

    @Test fun backupRestoreDoesNotPersistEmptyQueueOverRestoredSnapshot() = withPlayer {
        val saved = PersistedQueue(songs, 1, 1234, shuffle = true, repeatMode = "ALL", originalOrder = songs)
        Stores.queue.update { saved }
        Player.restoreAfterBackup()
        assertEquals(saved, Stores.queue.value)
        assertEquals(songs, Player.state.value.queue)
        assertEquals(1, Player.state.value.index)
        assertTrue(Player.state.value.shuffle)
        assertEquals(RepeatMode.ALL, Player.state.value.repeat)
    }

    @Test fun rememberModesDoesNotEnableKeepShuffleAcrossQueues() = withPlayer {
        state().value = PlayerState(queue = songs, index = 1, shuffle = true)
        Stores.settings.update { it.copy(persistentShuffleAcrossQueues = false, rememberShuffleAndRepeat = true) }
        Player.playQueue(songs)
        assertFalse(Player.state.value.shuffle)
        state().value = Player.state.value.copy(shuffle = true)
        Stores.settings.update { it.copy(persistentShuffleAcrossQueues = true) }
        Player.playQueue(songs, startIndex = 1)
        assertTrue(Player.state.value.shuffle)
        assertEquals(songs[1], Player.state.value.current)
        assertEquals(songs, field("originalOrder"))
    }

    @Test fun waitingTimerBlocksPreloadCrossfadeAndStopsAtEof() = withPlayer {
        val outgoing = playingQueue()
        val incoming = preparedTrack()
        state().value = Player.state.value.copy(sleepTimerEndsAt = 1, sleepTimerWaitingForTrackEnd = true)
        assertNull(nextPreparedIndex(Player.state.value))
        assertEquals(false, invoke("usePrepared", 100L))
        invoke("advanceAudio")
        assertSame(outgoing, field("mp"))
        assertEquals(0, incoming.plays)
        outgoing.finish()
        await { outgoing.pauses > 0 && incoming.releases > 0 && Player.state.value.sleepTimerEndsAt == null }
        assertEquals(0, Player.state.value.index)
        assertFalse(Player.state.value.isPlaying)
        assertFalse(Player.state.value.sleepTimerWaitingForTrackEnd)
        assertNull(Player.state.value.sleepTimerEndsAt)
        assertEquals(0, incoming.plays)
        assertNull(field("prepared"))
    }

    @Test fun expiredDeadlineStopsEofBeforeTimerJobRunsEvenWithRepeatOne() = withPlayer {
        for (repeat in RepeatMode.entries) {
            val outgoing = playingQueue(repeat)
            val incoming = preparedTrack()
            state().value = Player.state.value.copy(sleepTimerEndsAt = System.currentTimeMillis() - 1)
            setField("sleepDeadlineNanos", System.nanoTime() - 1)
            assertEquals(false, invoke("usePrepared", 0L))
            outgoing.finish()
            await { outgoing.pauses > 0 && incoming.releases > 0 && Player.state.value.sleepTimerEndsAt == null }
            assertSame(outgoing, field("mp"))
            assertEquals(0, Player.state.value.index)
            assertEquals(0, outgoing.plays)
            assertTrue(outgoing.seeks.isEmpty())
            assertEquals(0, incoming.plays)
            assertNull(Player.state.value.sleepTimerEndsAt)
        }
    }

    @Test fun timerExpiryWaitsThroughBufferingInsteadOfStartingPreparedTrack() = withPlayer {
        Stores.settings.update { it.copy(sleepTimerStopAfterCurrentSong = true, sleepTimerFadeOut = true) }
        val outgoing = playingQueue()
        val incoming = preparedTrack()
        state().value = Player.state.value.copy(isPlaying = false, isBuffering = true, sleepTimerEndsAt = 1)
        assertEquals(true, invoke("updateSleepTimer", 0L))
        await { incoming.releases > 0 }
        assertTrue(Player.state.value.sleepTimerWaitingForTrackEnd)
        assertEquals(0, outgoing.pauses)
        assertEquals(80, outgoing.level)
        assertEquals(0, incoming.plays)
        assertNull(field("prepared"))
    }

    @Test fun timerFadeUsesTransientGainAndRestoresVolumeAfterPause() = withPlayer {
        Stores.settings.update { it.copy(sleepTimerStopAfterCurrentSong = false, sleepTimerFadeOut = true) }
        val engine = playingQueue()
        val savedVolume = Stores.settings.value.volume
        state().value = Player.state.value.copy(sleepTimerEndsAt = 1)
        assertEquals(false, invoke("updateSleepTimer", 2_500L))
        assertEquals(0.5, Math.pow(engine.level / 80.0, 3.0), 0.02)
        assertEquals(80, Player.state.value.volume)
        assertEquals(savedVolume, Stores.settings.value.volume)
        assertEquals(true, invoke("updateSleepTimer", 0L))
        assertEquals(1, engine.pauses)
        assertEquals(80, engine.level)
        assertFalse(Player.state.value.isPlaying)
        assertNull(Player.state.value.sleepTimerEndsAt)
    }

    @Test fun cancellingStoppingAndReleasingTimerRestoreNormalGain() = withPlayer {
        val engine = playingQueue()
        for (action in listOf<() -> Unit>({ Player.setSleepTimer(null) }, { Player.stop() }, { Player.release() })) {
            setField("sleepGain", 0.2)
            setField("sleepDeadlineNanos", System.nanoTime() - 1)
            state().value = Player.state.value.copy(sleepTimerEndsAt = 1, sleepTimerWaitingForTrackEnd = true)
            action()
            assertEquals(1.0, field("sleepGain") as Double, 0.0)
            assertNull(field("sleepDeadlineNanos"))
            assertFalse(Player.state.value.sleepTimerWaitingForTrackEnd)
            assertNull(Player.state.value.sleepTimerEndsAt)
        }
        assertEquals(80, engine.level)
    }

    @Test fun sleepTimerModesRemainBoundedAndOnlyFadeWhenRequested() {
        assertEquals(1.0, sleepTimerGain(20_000, false), 0.0)
        assertEquals(1.0, sleepTimerGain(20_000, true), 0.0)
        assertEquals(0.5, sleepTimerGain(2_500, true), 0.0)
        assertEquals(0.0, sleepTimerGain(0, true), 0.0)
        assertEquals(0.0, sleepTimerGain(-1, true), 0.0)
    }

    private fun withPlayer(block: suspend () -> Unit): Unit = runBlocking {
        val settings = Stores.settings.value
        val queue = Stores.queue.value
        val hooks = Player.hooks
        val remote = Player.remoteControlled
        try {
            resetPlayer()
            Stores.settings.update { it.copy(offlineMode = true, smartShuffle = false, autoRadio = false,
                autoSkipOnError = false, persistentQueue = true, rememberShuffleAndRepeat = true,
                persistentShuffleAcrossQueues = false, crossfadeSeconds = 1, gaplessPlayback = true,
                skipSilence = false, pauseHistory = true) }
            withTimeout(5_000) { block() }
        } finally {
            resetPlayer()
            Stores.settings.update { settings }
            Stores.queue.update { queue }
            Stores.settings.flush()
            Stores.queue.flush()
            Player.hooks = hooks
            Player.remoteControlled = remote
        }
    }

    private suspend fun resetPlayer() {
        Player.remoteControlled = false
        Player.hooks = null
        val jobs = listOf("loadJob", "retryJob", "radioJob", "persistJob", "audioJob", "prepareJob", "transitionJob", "silenceJob", "sleepJob")
            .mapNotNull { field(it) as? Job }
        Player.stop(fromRemote = true)
        Player.release()
        jobs.forEach { it.cancelAndJoin() }
    }

    private fun playingQueue(repeat: RepeatMode = RepeatMode.OFF): RecordingEngine {
        val engine = RecordingEngine()
        setField("mp", engine)
        setField("playWhenReady", true)
        setField("sleepGain", 1.0)
        setField("sleepDeadlineNanos", null)
        state().value = PlayerState(queue = songs, index = 0, isPlaying = true, positionMs = 9_500,
            durationMs = 10_000, repeat = repeat)
        val generation = (field("generation") as AtomicLong).get()
        setField("loadedId", songs[0].id)
        setField("loadedGeneration", generation)
        val events = Player::class.java.declaredClasses.single { it.simpleName == "Events" }
            .declaredConstructors.single { !it.isSynthetic }.apply { isAccessible = true }
            .newInstance(engine, songs[0].id, generation) as AudioEngine.Listener
        setField("events", events)
        engine.addListener(events)
        return engine
    }

    private fun preparedTrack(): RecordingEngine {
        val engine = RecordingEngine()
        val mediaType = Player::class.java.declaredClasses.single { it.simpleName == "ResolvedMedia" }
        val mediaConstructor = mediaType.declaredConstructors.single { !it.isSynthetic }.apply { isAccessible = true }
        val media = mediaConstructor.newInstance(*mediaConstructor.parameterTypes.mapIndexed { index, type ->
            when {
                index == 0 -> "https://example.invalid/not-requested"
                index == 1 -> emptyMap<String, String>()
                type == Double::class.javaPrimitiveType -> 1.0
                else -> null
            }
        }.toTypedArray())
        val preparedType = Player::class.java.declaredClasses.single { it.simpleName == "PreparedTrack" }
        val prepared = preparedType.declaredConstructors.single { !it.isSynthetic }.apply { isAccessible = true }
            .newInstance(songs[1], 1, engine, (field("generation") as AtomicLong).get(), media, PlaybackQuality(Stores.settings.value))
        preparedType.getDeclaredField("ready").apply { isAccessible = true }.setBoolean(prepared, true)
        setField("prepared", prepared)
        return engine
    }

    private class RecordingEngine : AudioEngine {
        private val listeners = CopyOnWriteArrayList<AudioEngine.Listener>()
        val seeks = CopyOnWriteArrayList<Long>()
        @Volatile var plays = 0
        @Volatile var pauses = 0
        @Volatile var releases = 0
        @Volatile var level = 0
        override fun addListener(listener: AudioEngine.Listener) { listeners += listener }
        override fun removeListener(listener: AudioEngine.Listener) { listeners -= listener }
        override fun submit(task: () -> Unit) = task()
        override fun play() { plays++; listeners.forEach { it.playing() } }
        override fun setPause(paused: Boolean) { if (paused) { pauses++; listeners.forEach { it.paused() } } else play() }
        override fun seek(positionMs: Long) { seeks += positionMs }
        override fun stop() = Unit
        override fun setVolume(volume: Int) { level = volume }
        override fun load(url: String, headers: Map<String, String>, startPaused: Boolean): Boolean = error("No fixture may load audio")
        override val time = 9_500L
        override val isSeekable = true
        override fun release() { releases++; listeners.clear() }
        fun finish() { listeners.forEach { it.finished() } }
    }

    @Suppress("UNCHECKED_CAST")
    private fun state() = field("_state") as MutableStateFlow<PlayerState>
    private fun field(name: String): Any? = Player::class.java.getDeclaredField(name).apply { isAccessible = true }.get(Player)
    private fun setField(name: String, value: Any?) { Player::class.java.getDeclaredField(name).apply { isAccessible = true }.set(Player, value) }
    private fun invoke(name: String, vararg args: Any): Any? = Player::class.java.declaredMethods
        .single { it.name == name && it.parameterCount == args.size }.apply { isAccessible = true }.invoke(Player, *args)
    private suspend fun await(condition: () -> Boolean) = withTimeout(2_000) { while (!condition()) delay(10) }
}
