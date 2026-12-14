package com.utaloom.playback

import com.utaloom.data.Library
import com.utaloom.data.PersistedQueue
import com.utaloom.data.Song
import com.utaloom.data.SpotifyLibrary
import com.utaloom.data.SpotifyRow
import com.utaloom.data.Stores
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.first
import com.utaloom.data.toSong
import com.utaloom.innertube.YouTube
import com.utaloom.innertube.models.WatchEndpoint
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withContext
import java.io.File
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.abs
import kotlin.math.roundToInt

enum class RepeatMode { OFF, ALL, ONE }

internal fun nextPreparedIndex(state: PlayerState): Int? = when {
    state.repeat == RepeatMode.ONE || state.current == null || state.sleepTimerWaitingForTrackEnd -> null
    state.index < state.queue.lastIndex -> state.index + 1
    state.repeat == RepeatMode.ALL && state.queue.size > 1 -> 0
    else -> null
}

/** VLC's DirectSound and software outputs cube the volume control. The user's slider
 * already uses that scale. Only convert the linear normalization and fade amplitudes. */
internal fun transitionVolume(volume: Int, muted: Boolean, gain: Double, fraction: Double): Int {
    if (muted || !gain.isFinite() || !fraction.isFinite()) return 0
    val amplitude = gain.coerceIn(0.0, 1.0) * fraction.coerceIn(0.0, 1.0)
    return (volume.coerceIn(0, 100) * Math.cbrt(amplitude)).roundToInt()
}

internal fun movedQueueIndex(index: Int, from: Int, to: Int): Int = when {
    index == from -> to
    index in (from + 1)..to -> index - 1
    index in to until from -> index + 1
    else -> index
}

internal fun persistedQueueSnapshot(state: PlayerState, recommendations: Set<String> = emptySet(), originalOrder: List<Song>? = null): PersistedQueue {
    val indexed = state.queue.withIndex().filter { it.value.id !in recommendations || it.index == state.index }
    val current = indexed.indexOfFirst { it.index == state.index }.coerceAtLeast(0)
    val start = (current - 250).coerceAtLeast(0)
    val saved = indexed.drop(start).take(500)
    val index = saved.indexOfFirst { it.index == state.index }.coerceAtLeast(0)
    val songs = saved.map { it.value }
    val remaining = songs.groupingBy { it.id }.eachCount().toMutableMap()
    val unshuffled = originalOrder.orEmpty().filter { song ->
        val count = remaining[song.id] ?: 0
        if (count == 0) false else { remaining[song.id] = count - 1; true }
    }
    return PersistedQueue(songs, index, state.positionMs.coerceAtLeast(0), state.queueTitle,
        state.shuffle, state.repeat.name, unshuffled.takeIf { it.size == songs.size }.orEmpty())
}

internal fun sleepTimerGain(remainingMs: Long, fade: Boolean): Double =
    if (fade) (remainingMs / 5_000.0).coerceIn(0.0, 1.0) else 1.0

data class PlayerState(
    val queue: List<Song> = emptyList(),
    val index: Int = -1,
    val isPlaying: Boolean = false,
    val isBuffering: Boolean = false,
    val positionMs: Long = 0,
    val positionSampledAtNanos: Long = 0,
    val positionRevision: Long = 0,
    val durationMs: Long = 0,
    val volume: Int = 80,
    val muted: Boolean = false,
    val shuffle: Boolean = false,
    val repeat: RepeatMode = RepeatMode.OFF,
    val queueTitle: String? = null,
    val error: String? = null,
    val sleepTimerEndsAt: Long? = null,
    val sleepTimerWaitingForTrackEnd: Boolean = false,
    val speed: Float = 1f,
    val pitch: Int = 0,
    /** Add-on label (name and format) when the current track streams from an add-on. */
    val addonSource: String? = null,
    val audioQuality: AudioQualityInfo? = null,
    val audioOutput: AudioOutputDevice = AudioOutputDevice.DEFAULT,
    val isUpgrading: Boolean = false,
) {
    val current: Song? get() = queue.getOrNull(index)
    val hasNext get() = index < queue.lastIndex || repeat == RepeatMode.ALL
}

/** Listener used by Listen Together to observe local user actions (only fired for user-initiated changes). */
interface PlayerHooks {
    fun onTrackChanged(song: Song, queue: List<Song>, index: Int) {}
    /** Fired whenever audio actually starts/resumes playing. */
    fun onPlaying(positionMs: Long) {}
    fun onPause(positionMs: Long) {}
    fun onSeek(positionMs: Long) {}
    fun onQueueChanged(queue: List<Song>, index: Int) {}
    fun onBufferReady(songId: String) {}
    fun onVolume(volume: Int) {}
}

object Player {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val _state = MutableStateFlow(PlayerState())
    val state: StateFlow<PlayerState> = _state.asStateFlow()

    @Volatile var hooks: PlayerHooks? = null
    /** When true, playback controls are driven remotely (Listen Together guest). */
    @Volatile var remoteControlled: Boolean = false

    @Volatile private var mp: AudioEngine? = null
    private var loadJob: Job? = null
    private var retryJob: Job? = null
    private var radioJob: Job? = null
    private var spotifyJob: Job? = null
    private var queueRevision = 0L
    private var persistJob: Job? = null
    private val generation = AtomicLong()
    @Volatile private var loadedGeneration = -1L
    @Volatile private var events: AudioEngine.Listener? = null
    private var sleepJob: Job? = null
    private var sleepDeadlineNanos: Long? = null
    private var originalOrder: List<Song>? = null
    private var smartShuffleJob: Job? = null
    private var smartShuffleRevision = 0L
    @Volatile private var smartShuffleIds = emptySet<String>()
    @Volatile private var sleepGain = 1.0
    @Volatile private var pendingSeek: Long? = null
    @Volatile private var playWhenReady = true
    private var retried = false
    @Volatile private var loadedId: String? = null
    private var radioEndpoint: WatchEndpoint? = null
    private var radioContinuation: String? = null
    private var radioSeed: Song? = null
    private var radioOffered = emptyList<Song>()
    private var radioSkipped = emptySet<String>()
    private var radioFirstBatch = true
    private data class ResolvedMedia(val url: String, val headers: Map<String, String>, val addon: MusicAddons.Stream? = null, val client: String? = null, val quality: AudioQualityInfo? = null,
        val input: StreamInput? = null,
    ) {
        fun loadOn(engine: AudioEngine, paused: Boolean) = input?.let { engine.loadStream(it, paused) }
            ?: engine.load(url, headers, paused)
    }
    private data class PreparedTrack(val song: Song, val index: Int, val engine: AudioEngine, val gen: Long, val media: ResolvedMedia, val preferences: PlaybackQuality) {
        @Volatile var ready = false
        @Volatile var failed = false
        @Volatile var promoted = false
        @Volatile var positionMs = -1L
        @Volatile var durationMs = -1L
        var listener: AudioEngine.Listener? = null
    }
    @Volatile private var prepared: PreparedTrack? = null
    @Volatile private var fading: AudioEngine? = null
    @Volatile private var crossfading = false
    @Volatile private var fadeProgress = 1.0
    @Volatile private var fadingLoudnessDb: Double? = null
    private var prepareJob: Job? = null
    private var prepareAttempt: Pair<Long, Int>? = null
    private var upgradeJob: Job? = null
    private var upgradeRevision = 0L
    private var upgradeAttempt: Pair<Long, PlaybackQuality>? = null
    private var changingOutput = 0
    private var transitionJob: Job? = null
    private var silenceJob: Job? = null
    @Volatile private var silenceRanges: List<SilenceRange> = emptyList()
    private val silenceCache = java.util.concurrent.ConcurrentHashMap<String, List<SilenceRange>>()
    private var audioJob: Job? = null
    private var backendPitch = 0
    private var listeningSong: Song? = null
    private var listeningTick = 0L
    private var listeningActive = false
    private var listenedPending = 0L

    val available: Boolean get() = mp != null

    @Synchronized fun init(): Boolean {
        if (mp != null) return true
        return runCatching {
            val s = Stores.settings.value
            backendPitch = s.playbackPitch.coerceIn(-12, 12)
            mp = createAudioEngine(backendPitch)
            _state.update { it.copy(volume = s.volume, speed = validSpeed(s.playbackSpeed), pitch = backendPitch) }
            restoreQueue()
            persistJob = scope.launch { positionPersistLoop() }
            audioJob = scope.launch { audioLoop() }
            true
        }.getOrElse {
            System.err.println("Audio backend unavailable: ${it.message}")
            _state.update { s -> s.copy(error = "Audio playback is unavailable.") }
            false
        }
    }

    fun release() {
        val old: AudioEngine?
        synchronized(this) {
            persist()
            finishListening()
            cancelTransitions()
            cancelSmartShuffle()
            cancelLoading()
            setSleepTimer(null)
            persistJob?.cancel(); audioJob?.cancel()
            old = mp
            mp = null; events = null
        }
        // release may wait for backend event dispatch, so never hold Player's monitor here.
        old?.release()
    }

    private fun cancelLoading() {
        endSpotifyQueue()
        generation.incrementAndGet()
        loadJob?.cancel(); retryJob?.cancel(); radioJob?.cancel()
        loadedGeneration = -1
        loadedId = null
        loadingId = null
        pendingSeek = null
    }

    // region queue

    private fun endSpotifyQueue() {
        queueRevision++
        spotifyJob?.cancel()
        spotifyJob = null
    }

    /** Match just a few upcoming songs. A replaced queue must never receive late search results. */
    internal suspend fun playSpotify(title: String, tracks: List<SpotifyRow>): Boolean {
        val revision = synchronized(this) { queueRevision }
        suspend fun match(batch: List<SpotifyRow>) = coroutineScope {
            batch.map { async { SpotifyLibrary.match(it) } }.awaitAll().filterNotNull()
        }
        val pages = tracks.asSequence().chunked(6).iterator()
        while (pages.hasNext() && SpotifyLibrary.connected && !Stores.settings.value.offlineMode) {
            val songs = match(pages.next())
            currentCoroutineContext().ensureActive()
            if (songs.isEmpty()) continue
            synchronized(this) {
                if (remoteControlled || revision != queueRevision || !SpotifyLibrary.connected || Stores.settings.value.offlineMode) return false
                playQueue(songs, title = title)
                val active = queueRevision
                spotifyJob = scope.launch {
                    while (pages.hasNext()) {
                        state.first { it.queue.lastIndex - it.index <= 4 }
                        if (!SpotifyLibrary.connected || Stores.settings.value.offlineMode) break
                        val next = match(pages.next())
                        currentCoroutineContext().ensureActive()
                        synchronized(Player) {
                            if (queueRevision != active || remoteControlled || !SpotifyLibrary.connected) return@launch
                            if (next.isNotEmpty()) addToQueue(next)
                        }
                    }
                }
            }
            return true
        }
        return false
    }

    @Synchronized fun playQueue(songs: List<Song>, startIndex: Int = 0, title: String? = null, radio: WatchEndpoint? = null, fromRemote: Boolean = false, play: Boolean = true, startAt: Long = 0, shuffle: Boolean = false) {
        if (songs.isEmpty() || remoteControlled && !fromRemote) return
        endSpotifyQueue()
        val keepShuffle = !fromRemote && Stores.settings.value.persistentShuffleAcrossQueues && _state.value.shuffle
        cancelSmartShuffle()
        smartShuffleIds = emptySet()
        originalOrder = null
        radioEndpoint = radio
        radioContinuation = null
        radioSeed = songs.getOrNull(startIndex.coerceIn(songs.indices)).takeIf { radio?.videoId != null }
        radioOffered = songs
        radioSkipped = emptySet()
        radioFirstBatch = true
        _state.update { it.copy(queue = songs, index = startIndex.coerceIn(songs.indices), queueTitle = title, shuffle = false) }
        if ((shuffle || keepShuffle) && !fromRemote) toggleShuffle()
        rememberPlaybackModes()
        load(play = play, notify = !fromRemote, startAt = startAt)
    }

    /** Play a single song and fill the queue with a YouTube Music radio for it. */
    fun playRadio(song: Song) {
        if (remoteControlled) return
        playQueue(listOf(song), 0, title = "Radio: ${song.title}", radio = WatchEndpoint(videoId = song.id).takeUnless { Stores.settings.value.offlineMode })
        radioJob = scope.launch { extendRadio() }
    }

    @Synchronized fun startRadio(endpoint: WatchEndpoint, title: String?) {
        if (remoteControlled) return
        if (Stores.settings.value.offlineMode) {
            _state.update { it.copy(error = "Radio needs a connection. Turn off offline mode in Settings > Downloads.") }
            return
        }
        removeSmartShuffleRecommendations()
        radioJob?.cancel()
        val gen = generation.get()
        radioJob = scope.launch {
            YouTube.next(endpoint).onSuccess { r ->
                currentCoroutineContext().ensureActive()
                val (songs, index) = filterRadioQueue(r.items.map { it.toSong() }, r.currentIndex, Stores.settings.value.hideExplicit)
                synchronized(Player) {
                    if (remoteControlled || gen != generation.get() || songs.isEmpty()) return@synchronized
                    playQueue(songs, index, title ?: r.title, radio = r.endpoint)
                    radioContinuation = r.continuation
                }
            }.onFailure { e ->
                if (e is CancellationException) throw e
                if (gen == generation.get()) _state.update { it.copy(error = e.message?.takeIf { message -> message.isNotBlank() } ?: "Couldn't load radio.") }
            }
        }
    }

    private suspend fun extendRadio() {
        if (remoteControlled || Stores.settings.value.offlineMode || !Stores.settings.value.autoRadio) return
        val ep = radioEndpoint ?: return
        val gen = generation.get()
        YouTube.next(ep, radioContinuation).onSuccess { r ->
            currentCoroutineContext().ensureActive()
            if (remoteControlled || gen != generation.get()) return@onSuccess
            synchronized(Player) {
                if (remoteControlled || gen != generation.get()) return@synchronized
                radioContinuation = r.continuation
                val live = _state.value
                val seed = radioSeed
                val candidates = r.items.map { it.toSong() }
                val add = if (seed != null) rankLibrarySongRadio(seed, candidates, Stores.library.value,
                    existing = live.queue + radioOffered, skippedIds = radioSkipped, hideExplicit = Stores.settings.value.hideExplicit,
                    initial = radioFirstBatch, previous = live.queue.lastOrNull() ?: seed)
                else candidates.filter { song -> live.queue.none { it.id == song.id } && (!Stores.settings.value.hideExplicit || !song.explicit) }.distinctBy { it.id }
                radioFirstBatch = false
                if (add.isNotEmpty()) {
                    radioOffered = (radioOffered + add).takeLast(500)
                    _state.update { it.copy(queue = it.queue + add) }
                    notifyQueue()
                }
                if (r.continuation == null) radioEndpoint = null
            }
        }
    }

    fun playNext(songs: List<Song>) = mutateQueue { q, i ->
        val clean = songs.filter { s -> q.none { it.id == s.id } || q.getOrNull(i)?.id == s.id }.filter { it.id != q.getOrNull(i)?.id }
        val rest = q.toMutableList().apply { removeAll { s -> clean.any { it.id == s.id } } }
        val ci = rest.indexOfFirst { it.id == q.getOrNull(i)?.id }.coerceAtLeast(0)
        rest.addAll(if (rest.isEmpty()) 0 else ci + 1, clean)
        rest to ci
    }

    fun addToQueue(songs: List<Song>) = mutateQueue { q, i ->
        (q + songs.filter { s -> q.none { it.id == s.id } }) to i
    }

    @Synchronized fun removeFromQueue(pos: Int) {
        if (remoteControlled) return
        val s = _state.value
        if (pos !in s.queue.indices) return
        if (pos == s.index) {
            if (s.queue.size == 1) return stop()
            _state.update { it.copy(queue = it.queue.toMutableList().apply { removeAt(pos) }, index = pos.coerceAtMost(it.queue.size - 2)) }
            load(play = playWhenReady)
        } else {
            mutateQueue { q, i -> q.toMutableList().apply { removeAt(pos) } to if (pos < i) i - 1 else i }
        }
    }

    fun moveInQueue(from: Int, to: Int) = mutateQueue { q, i ->
        if (from !in q.indices || i !in q.indices) return@mutateQueue q to i
        val list = q.toMutableList()
        val target = to.coerceIn(q.indices)
        list.add(target, list.removeAt(from))
        list to movedQueueIndex(i, from, target)
    }

    @Synchronized fun clearQueue() {
        if (remoteControlled) return
        endSpotifyQueue()
        cancelSmartShuffle()
        mutateQueue { q, i -> listOfNotNull(q.getOrNull(i)) to 0 }
    }

    /** Replace queue keeping the current song (used for Listen Together guest syncing). */
    @Synchronized fun setQueueFromRemote(songs: List<Song>, currentId: String?) {
        endSpotifyQueue()
        cancelSmartShuffle()
        smartShuffleIds = emptySet()
        originalOrder = null
        val idx = songs.indexOfFirst { it.id == currentId }
        _state.update { it.copy(queue = songs, index = if (idx >= 0) idx else it.index.coerceAtMost(songs.lastIndex), shuffle = false) }
    }

    @Synchronized private fun mutateQueue(f: (List<Song>, Int) -> Pair<List<Song>, Int>) {
        if (remoteControlled) return
        _state.update { s -> f(s.queue, s.index).let { (q, i) -> s.copy(queue = q, index = i) } }
        notifyQueue()
    }

    private fun notifyQueue() {
        persist()
        if (!remoteControlled) _state.value.let { hooks?.onQueueChanged(it.queue, it.index) }
    }

    @Synchronized fun toggleShuffle() {
        if (remoteControlled) return
        val s = _state.value
        if (s.queue.isEmpty()) return
        val cur = s.current ?: return
        if (!s.shuffle) {
            originalOrder = s.queue
            val rest = s.queue.filterIndexed { i, _ -> i != s.index }.shuffled()
            _state.update { it.copy(queue = listOf(cur) + rest, index = 0, shuffle = true) }
            startSmartShuffle()
        } else {
            removeSmartShuffleRecommendations()
            val live = _state.value
            val remaining = live.queue.indices.toMutableList()
            val order = buildList {
                (originalOrder ?: live.queue).forEach { song ->
                    val position = remaining.indexOfFirst { live.queue[it].id == song.id }
                    if (position >= 0) add(remaining.removeAt(position))
                }
                addAll(remaining)
            }
            val queue = order.map(live.queue::get)
            val occurrence = live.queue.take(live.index + 1).count { it.id == cur.id } - 1
            val index = queue.indices.filter { queue[it].id == cur.id }.getOrNull(occurrence)
                ?: order.indexOf(live.index).coerceAtLeast(0)
            _state.update { it.copy(queue = queue, index = index, shuffle = false) }
            originalOrder = null
        }
        rememberPlaybackModes()
        notifyQueue()
    }

    @Synchronized fun setSmartShuffle(enabled: Boolean) {
        Stores.settings.update { it.copy(smartShuffle = enabled) }
        if (remoteControlled) return
        if (enabled) startSmartShuffle() else removeSmartShuffleRecommendations()
    }

    private fun cancelSmartShuffle() {
        smartShuffleRevision++
        smartShuffleJob?.cancel()
        smartShuffleJob = null
    }

    private fun removeSmartShuffleRecommendations() {
        cancelSmartShuffle()
        if (smartShuffleIds.isEmpty()) return
        val s = _state.value
        val queue = s.queue.withIndex().filter { it.value.id !in smartShuffleIds || it.index == s.index }
        _state.update { it.copy(queue = queue.map { song -> song.value }, index = queue.indexOfFirst { song -> song.index == s.index }) }
        smartShuffleIds = smartShuffleIds.intersect(setOfNotNull(s.current?.id))
        notifyQueue()
    }

    // ponytail: one bounded radio batch per finite queue, paginate only if continuous discovery is needed.
    private fun startSmartShuffle() {
        val s = _state.value
        if (remoteControlled || Stores.settings.value.offlineMode || !Stores.settings.value.smartShuffle || !s.shuffle || radioEndpoint != null ||
            smartShuffleJob?.isActive == true || s.queue.any { it.id in smartShuffleIds }
        ) return
        val seed = s.current ?: return
        val revision = smartShuffleRevision
        val count = (s.queue.size / 3).coerceIn(1, 30)
        smartShuffleJob = scope.launch {
            try {
                val result = withTimeout(30_000) {
                    YouTube.next(WatchEndpoint(videoId = seed.id, playlistId = "RDAMVM${seed.id}")).getOrThrow()
                }
                currentCoroutineContext().ensureActive()
                synchronized(Player) {
                    val live = _state.value
                    if (revision != smartShuffleRevision || remoteControlled || !live.shuffle ||
                        !Stores.settings.value.smartShuffle || live.current == null || radioEndpoint != null
                    ) return@synchronized
                    val additions = rankLibrarySongRadio(seed, result.items.map { it.toSong() }, Stores.library.value,
                        existing = live.queue, skippedIds = radioSkipped, hideExplicit = Stores.settings.value.hideExplicit,
                        initial = true, previous = live.current ?: seed).take(count)
                    if (additions.isEmpty()) return@synchronized
                    val queue = live.queue.take(live.index + 1).toMutableList()
                    val recommendations = additions.iterator()
                    live.queue.drop(live.index + 1).forEachIndexed { i, song ->
                        queue += song
                        if ((i + 1) % 3 == 0 && recommendations.hasNext()) queue += recommendations.next()
                    }
                    recommendations.forEachRemaining { queue += it }
                    smartShuffleIds = additions.map { it.id }.toSet()
                    _state.update { it.copy(queue = queue) }
                    notifyQueue()
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                System.err.println("Smart shuffle unavailable, keeping normal shuffle: ${e.message}")
            }
        }
    }

    @Synchronized fun cycleRepeat() {
        if (remoteControlled) return
        _state.update { it.copy(repeat = RepeatMode.entries[(it.repeat.ordinal + 1) % RepeatMode.entries.size]) }
        rememberPlaybackModes()
        persist()
    }

    private fun rememberPlaybackModes() {
        if (remoteControlled || hooks != null || !Stores.settings.value.rememberShuffleAndRepeat) return
        val state = _state.value
        Stores.settings.update { it.copy(savedShuffle = state.shuffle, savedRepeatMode = state.repeat.name) }
    }

    // endregion

    // region transport

    @Synchronized fun playPause() {
        if (remoteControlled) return
        val s = _state.value
        if (s.current == null) return
        if (s.isPlaying || s.isBuffering && playWhenReady) pause() else play()
    }

    @Synchronized fun play(fromRemote: Boolean = false) {
        if (remoteControlled && !fromRemote) return
        val p = mp ?: return
        playWhenReady = true
        val cur = _state.value.current ?: return
        if (loadedId != cur.id) {
            // Still resolving this song: it will start playing once ready.
            if (loadJob?.isActive == true && loadingId == cur.id) return
            return load(play = true, notify = false, startAt = _state.value.positionMs)
        }
        val gen = generation.get()
        p.submit { if (gen == generation.get() && p === mp) p.play() }
    }

    @Synchronized fun pause(fromRemote: Boolean = false) {
        if (remoteControlled && !fromRemote) return
        val p = mp ?: return
        playWhenReady = false
        cancelTransitions()
        applyVolume()
        val gen = generation.get()
        p.submit { if (gen == generation.get() && p === mp) p.setPause(true) }
        _state.update { it.copy(isPlaying = false) }
        if (!fromRemote) hooks?.onPause(_state.value.positionMs)
    }

    @Synchronized fun seekTo(ms: Long, fromRemote: Boolean = false) {
        if (remoteControlled && !fromRemote) return
        val p = mp ?: return
        val target = ms.coerceAtLeast(0)
        cancelUpgrade()
        if (crossfading) { cancelTransitions(); applyVolume() }
        _state.update { it.copy(positionMs = target, positionSampledAtNanos = System.nanoTime(), positionRevision = it.positionRevision + 1) }
        if (loadedId != _state.value.current?.id || !p.isSeekable) pendingSeek = target
        else {
            val gen = generation.get()
            p.submit { if (gen == generation.get() && p === mp) p.seek(target) }
        }
        if (!fromRemote) hooks?.onSeek(target)
    }

    @Synchronized fun next(auto: Boolean = false) {
        if (remoteControlled) return
        val s = _state.value
        if (auto && stopForSleepTimer()) return
        if (!auto && radioSeed != null && s.positionMs < 30_000) s.current?.let { radioSkipped = (radioSkipped + it.id).toList().takeLast(100).toSet() }
        when {
            auto && s.repeat == RepeatMode.ONE -> { seekTo(0, fromRemote = true); play(fromRemote = true); return }
            s.index < s.queue.lastIndex -> _state.update { it.copy(index = it.index + 1) }
            s.repeat == RepeatMode.ALL && s.queue.isNotEmpty() -> _state.update { it.copy(index = 0) }
            else -> {
                if (auto) { pause(fromRemote = true); seekTo(0, fromRemote = true) }
                return
            }
        }
        load(play = true)
        if (_state.value.queue.size - _state.value.index < 4) radioJob = scope.launch { extendRadio() }
    }

    @Synchronized fun previous() {
        if (remoteControlled) return
        val s = _state.value
        if (s.current == null) return
        if (s.positionMs > 3000 || s.index == 0) { seekTo(0); return }
        _state.update { it.copy(index = it.index - 1) }
        load(play = true)
    }

    @Synchronized fun selectQueueIndex(index: Int): Boolean {
        if (remoteControlled || index !in _state.value.queue.indices || index == _state.value.index) return false
        skipTo(index)
        return true
    }

    @Synchronized fun skipTo(index: Int, fromRemote: Boolean = false) {
        if (remoteControlled && !fromRemote) return
        if (index !in _state.value.queue.indices) return
        _state.update { it.copy(index = index) }
        load(play = !fromRemote || playWhenReady, notify = !fromRemote)
        if (_state.value.queue.size - _state.value.index < 4) radioJob = scope.launch { extendRadio() }
    }

    @Synchronized fun stop(fromRemote: Boolean = false) {
        if (remoteControlled && !fromRemote) return
        cancelSmartShuffle()
        smartShuffleIds = emptySet()
        originalOrder = null
        finishListening()
        cancelTransitions()
        cancelLoading()
        setSleepTimer(null)
        playWhenReady = false
        radioEndpoint = null; radioContinuation = null
        val gen = generation.get()
        mp?.let { p -> p.submit { if (gen == generation.get() && p === mp) p.stop() } }
        loadedId = null
        _state.update { PlayerState(volume = it.volume, speed = it.speed, pitch = it.pitch, audioOutput = it.audioOutput) }
        persist()
    }

    fun setVolume(v: Int, fromRemote: Boolean = false) {
        val vol = v.coerceIn(0, 100)
        _state.update { it.copy(volume = vol, muted = false) }
        applyVolume()
        Stores.settings.update { it.copy(volume = vol) }
        if (!fromRemote) hooks?.onVolume(vol)
    }

    fun toggleMute() {
        _state.update { it.copy(muted = !it.muted) }
        applyVolume()
    }

    private fun validSpeed(value: Float) = if (value.isFinite()) value.coerceIn(0.5f, 2f) else 1f

    @Synchronized fun setSpeed(speed: Float) {
        require(speed.isFinite() && speed in 0.5f..2f) { "Speed must be between 0.5x and 2x" }
        if (remoteControlled || hooks != null) return
        cancelUpgrade()
        Stores.settings.update { it.copy(playbackSpeed = speed) }
        _state.update { it.copy(speed = speed, positionRevision = it.positionRevision + 1) }
        updateAudioEffects()
    }

    @Synchronized fun setPitch(semitones: Int) {
        require(semitones in -12..12) { "Pitch must be between -12 and +12 semitones" }
        if (remoteControlled || hooks != null) return
        cancelUpgrade()
        Stores.settings.update { it.copy(playbackPitch = semitones) }
        // VLC's pitch filter is a factory option. The audio loop rebuilds at the live seek position.
    }

    fun updateAudioEffects() {
        val settings = Stores.settings.value
        val speed = if (remoteControlled || hooks != null) 1f else validSpeed(settings.playbackSpeed)
        _state.update { it.copy(speed = speed) }
        listOfNotNull(mp, prepared?.engine, fading).forEach { engine ->
            engine.submit {
                if (engine === mp || engine === prepared?.engine || engine === fading) {
                    engine.setEqualizer(settings.equalizerEnabled,
                        settings.equalizerPreamp.takeIf { it.isFinite() }?.coerceIn(-20f, 20f) ?: 0f,
                        List(10) { settings.equalizerBands.getOrNull(it)?.takeIf { n -> n.isFinite() }?.coerceIn(-20f, 20f) ?: 0f })
                    engine.setRate(speed)
                }
            }
        }
    }

    private fun playbackVolume(outgoing: Boolean = false): Int {
        val s = _state.value
        val loudness = if (outgoing) fadingLoudnessDb else s.audioQuality?.loudnessDb
        val gain = Stores.settings.value.normalizationLevel?.gain(loudness) ?: 1.0
        return transitionVolume(s.volume, s.muted, gain * sleepGain, if (outgoing) 1.0 - fadeProgress else fadeProgress)
    }

    private fun applyVolume() {
        val p = mp ?: return
        // A queued fade step may run after a seek, pause or volume change. Read the latest state.
        p.submit { if (p === mp) p.setVolume(playbackVolume()) }
        fading?.let { old ->
            old.submit { if (old === fading) old.setVolume(playbackVolume(outgoing = true)) }
        }
    }

    @Synchronized fun setSleepTimer(minutes: Int?) {
        if (remoteControlled && minutes != null) return
        require(minutes == null || minutes in 1..1440) { "Sleep timer must be between 1 minute and 24 hours" }
        sleepJob?.cancel()
        sleepJob = null
        sleepDeadlineNanos = null
        sleepGain = 1.0
        _state.update { it.copy(sleepTimerEndsAt = null, sleepTimerWaitingForTrackEnd = false) }
        applyVolume()
        if (minutes == null) return
        val durationMs = minutes * 60_000L
        val end = System.currentTimeMillis() + durationMs
        val deadline = System.nanoTime() + durationMs * 1_000_000L
        sleepDeadlineNanos = deadline
        _state.update { it.copy(sleepTimerEndsAt = end) }
        sleepJob = scope.launch {
            val context = currentCoroutineContext()
            while (true) {
                val remaining = ((deadline - System.nanoTime()) / 1_000_000).coerceAtLeast(0)
                synchronized(Player) {
                    if (!context.isActive || updateSleepTimer(remaining)) return@launch
                }
                delay(100)
            }
        }
    }

    private fun updateSleepTimer(remaining: Long): Boolean {
        val settings = Stores.settings.value
        val finishTrack = settings.sleepTimerStopAfterCurrentSong
        sleepGain = sleepTimerGain(remaining, settings.sleepTimerFadeOut && !finishTrack)
        applyVolume()
        if (remaining > 0) return false
        if (finishTrack && playWhenReady && _state.value.current != null) {
            sleepDeadlineNanos = null
            sleepGain = 1.0
            _state.update { it.copy(sleepTimerWaitingForTrackEnd = true) }
            cancelTransitions()
            applyVolume()
        } else {
            pause()
            setSleepTimer(null)
        }
        return true
    }

    private fun sleepTimerDue(): Boolean = _state.value.sleepTimerWaitingForTrackEnd ||
        sleepDeadlineNanos?.let { System.nanoTime() - it >= 0 } == true

    @Synchronized private fun stopForSleepTimer(): Boolean {
        if (!sleepTimerDue()) return false
        cancelTransitions()
        pause(fromRemote = true)
        setSleepTimer(null)
        return true
    }

    suspend fun audioOutputs(): AudioOutputState = kotlinx.coroutines.withTimeout(5_000) {
        val engine = mp ?: return@withTimeout AudioOutputState(error = "Audio playback is unavailable.")
        kotlinx.coroutines.suspendCancellableCoroutine { continuation ->
            engine.submit {
                val outputs = runCatching { engine.audioOutputs() }.getOrElse { AudioOutputState(error = "Could not read audio devices.") }
                if (engine === mp) _state.update { it.copy(audioOutput = outputs.current) }
                if (continuation.isActive) continuation.resumeWith(Result.success(outputs))
            }
        }
    }

    suspend fun selectAudioOutputDevice(id: String?): Boolean = kotlinx.coroutines.withTimeout(5_000) {
        val engine = synchronized(Player) {
            cancelUpgrade()
            changingOutput++
            mp
        }
        try {
            if (engine == null) return@withTimeout false
            engine.onPlaybackThread {
                val selected = engine === mp && runCatching { engine.selectAudioOutputDevice(id) }.getOrDefault(false) && engine === mp
                if (selected) {
                    _state.update { it.copy(audioOutput = engine.currentAudioOutput) }
                    listOfNotNull(prepared?.engine, fading).forEach { other -> other.submit {
                        if (other === prepared?.engine || other === fading) other.selectAudioOutputDevice(id)
                    } }
                }
                selected
            }
        } finally {
            withContext(NonCancellable) { runCatching { engine?.onPlaybackThread {} } }
            synchronized(Player) { changingOutput-- }
        }
    }

    fun clearError() = _state.update { it.copy(error = null) }

    // endregion

    // region loading

    @Synchronized private fun load(play: Boolean, notify: Boolean = true, startAt: Long = 0, countHistory: Boolean = true) {
        val song = _state.value.current ?: return
        val p = mp ?: return
        if (countHistory) finishListening() else accountListening()
        cancelTransitions()
        loadJob?.cancel()
        retryJob?.cancel()
        val gen = generation.incrementAndGet()
        playWhenReady = play
        retried = false
        loadedId = null
        loadedGeneration = -1
        loadingId = song.id
        readyFor = null
        pendingSeek = startAt.takeIf { it > 0 }
        _state.update { it.copy(isPlaying = false, isBuffering = true, positionMs = startAt, positionSampledAtNanos = System.nanoTime(), positionRevision = it.positionRevision + 1, durationMs = (song.duration ?: 0) * 1000L, error = null, addonSource = null, audioQuality = null) }
        p.submit { if (currentLoad(p, song.id, gen)) p.stop() }
        if (countHistory) Library.addHistory(song)
        if (notify && !remoteControlled) _state.value.let { hooks?.onTrackChanged(song, it.queue, it.index) }
        persist()
        loadJob = scope.launch { startMedia(p, song, gen) }
    }

    private fun currentLoad(p: AudioEngine, songId: String, gen: Long): Boolean =
        p === mp && gen == generation.get() && _state.value.current?.id == songId

    /** Explicitly apply a new quality without advancing the queue or counting a second play. */
    @Synchronized fun reloadStream() {
        val state = _state.value
        val song = state.current ?: return
        if (remoteControlled || hooks != null || Stores.settings.value.offlineMode || Downloads.isDownloaded(song.id)) return
        load(play = state.isPlaying || (state.isBuffering && playWhenReady), notify = false,
            startAt = state.positionMs, countHistory = false)
    }

    private suspend fun resolveMedia(song: Song, preferences: PlaybackQuality = PlaybackQuality(Stores.settings.value), retry: Boolean = false): ResolvedMedia {
        val local = Downloads.downloadedFile(song.id)
        if (local != null) {
            val header = if (local.extension == "flac") readFlacStreamInfo(local) else null
            return ResolvedMedia(local.absolutePath, emptyMap(), quality = audioQualityOf(source = "Downloaded file", reported = header ?: PlayedAudio()))
        }
        val settings = Stores.settings.value
        val owner = cacheOwner(settings)
        val quality = preferences.quality.youtube.name
        if (!retry && settings.streamCacheMb > 0) {
            val hit = withContext(Dispatchers.IO) { streamCache.lookup(song.id, owner, quality, settings.offlineMode) }
            if (hit != null) return ResolvedMedia(hit.first.absolutePath, emptyMap(),
                quality = audioQualityOf(source = "YouTube Music", loudnessDb = hit.second.loudnessDb, reported = PlayedAudio()))
        }
        check(!Stores.settings.value.offlineMode) { "This song is not downloaded. Turn off offline mode to stream it." }
        // Add-on lookup must never delay a playable YouTube stream or the next-track prebuffer.
        val stream = try { StreamResolver.resolve(song.id, preferences.quality.youtube, allowBoundedRange = !retry) }
        catch (e: CancellationException) { throw e }
        catch (e: Exception) {
            if (remoteControlled || hooks != null) throw e
            val addon = MusicAddons.resolve(song.id, preferences.addons, song.title, song.artists, song.duration,
                atmos = preferences.atmos, quality = preferences.quality) ?: throw e
            currentCoroutineContext().ensureActive()
            check(!Stores.settings.value.offlineMode) { "Offline mode is enabled." }
            return ResolvedMedia(addon.url, emptyMap(), addon = addon, quality = audioQualityOf(addonStream = addon))
        }
        currentCoroutineContext().ensureActive()
        check(!Stores.settings.value.offlineMode) { "Offline mode is enabled." }
        val loudness = youtubeLoudnessDb(stream.loudnessDb, stream.perceptualLoudnessDb)
        val input = stream.contentLengthBytes?.takeIf { !retry && it > 0 }?.let {
            StreamInput(stream.audioUrl, stream.headers, CachedTrack(song, owner, quality, it, loudness), stream.rangeChunkSizeBytes)
        }
        return ResolvedMedia(stream.audioUrl, stream.headers, client = stream.clientName, input = input,
            quality = audioQualityOf(loudnessDb = loudness, reported = PlayedAudio(
                sampleRateHz = stream.sampleRate, bitrateKbps = stream.bitrate?.div(1000), mimeType = stream.codecs ?: stream.mimeType)))
    }

    private suspend fun startMedia(p: AudioEngine, song: Song, gen: Long, directRetry: Boolean = false) {
        val media = try { resolveMedia(song, retry = directRetry) } catch (e: CancellationException) { throw e } catch (_: Exception) {
            if (!currentLoad(p, song.id, gen)) return
            _state.update { it.copy(isBuffering = false, isPlaying = false, addonSource = null,
                error = if (Stores.settings.value.offlineMode) "\"${song.title}\" is not downloaded. Turn off offline mode to stream it." else "Can't play \"${song.title}\". Check your connection or try another source.") }
            delay(1500)
            if (currentLoad(p, song.id, gen) && !Stores.settings.value.offlineMode && Stores.settings.value.autoSkipOnError) next(auto = true)
            return
        }
        currentCoroutineContext().ensureActive()
        if (!currentLoad(p, song.id, gen)) return
        p.submit {
            synchronized(Player) {
                if (!currentLoad(p, song.id, gen)) return@submit
                lastClient = media.client
                _state.update { it.copy(addonSource = media.addon?.label, audioQuality = media.quality) }
                events?.let { p.removeListener(it) }
                val listener = Events(p, song.id, gen)
                events = listener
                p.addListener(listener)
                loadedId = song.id
                loadedGeneration = gen
                p.setVolume(playbackVolume())
                // start-paused avoids a burst of audio while a guest waits for the host's play message.
                val accepted = media.loadOn(p, !playWhenReady)
                if (!accepted && currentLoad(p, song.id, gen)) onError(gen)
                if (currentLoad(p, song.id, gen)) {
                    _state.value.audioOutput.id?.let { p.selectAudioOutputDevice(it) }
                    applyVolume()
                    updateAudioEffects()
                    analyzeSilence(media.url, media.headers, song, gen)
                }
            }
        }
    }

    private var lastClient: String? = null
    @Volatile private var readyFor: String? = null
    @Volatile private var loadingId: String? = null

    @Synchronized private fun onError(gen: Long) {
        if (gen != generation.get()) return
        val song = _state.value.current ?: return
        cancelTransitions()
        applyVolume()
        val failedAddon = _state.value.addonSource != null
        if (failedAddon) {
            MusicAddons.markFailed(song.id)
            upgradeAttempt = gen to PlaybackQuality(Stores.settings.value)
        }
        lastClient?.let { StreamResolver.markFailed(song.id, it) }
        if (!retried) {
            retried = true
            val resume = _state.value.positionMs
            // A stalled add-on can start producing audio again while the fallback is being resolved.
            loadedGeneration = -1L
            if (failedAddon) mp?.let { player ->
                player.submit { if (currentLoad(player, song.id, gen) && loadedGeneration == -1L) player.stop() }
            }
            readyFor = null
            _state.update { it.copy(isPlaying = false, isBuffering = true, audioQuality = null, addonSource = null) }
            retryJob = scope.launch {
                if (!failedAddon && !Stores.settings.value.offlineMode) runCatching { StreamResolver.refreshAfterRejection() }
                currentCoroutineContext().ensureActive()
                if (gen != generation.get()) return@launch
                pendingSeek = resume
                mp?.let { startMedia(it, song, gen, directRetry = !failedAddon) }
            }
        } else {
            _state.update { it.copy(isBuffering = false, error = "Playback failed for \"${song.title}\"") }
            retryJob = scope.launch { delay(1500); if (gen == generation.get() && Stores.settings.value.autoSkipOnError) next(auto = true) }
        }
    }

    private class Events(private val p: AudioEngine, private val songId: String, private val gen: Long) : AudioEngine.Listener {
        private fun active() = events === this && currentLoad(p, songId, gen) && loadedGeneration == gen && loadedId == songId

        /** A paused/prebuffered guest must signal ready even though it has never played. */
        private fun ready() {
            if (!active()) return
            val seek: Long?
            synchronized(Player) {
                if (!active() || readyFor == songId) return
                readyFor = songId
                seek = pendingSeek
                pendingSeek = null
            }
            _state.update { if (active()) it.copy(isBuffering = false) else it }
            if (seek != null) p.submit { if (active()) p.seek(seek) }
            hooks?.onBufferReady(songId)
        }

        override fun playing() {
            if (!active()) return
            val seek = pendingSeek
            _state.update { if (active()) it.copy(isPlaying = playWhenReady, isBuffering = false, positionSampledAtNanos = System.nanoTime()) else it }
            ready()
            applyVolume()
            updateAudioEffects()
            p.submit {
                if (active()) {
                    val played = runCatching { p.playedAudio() }.getOrNull()
                    val old = _state.value.audioQuality
                    if (played != null) _state.update { state -> if (active()) state.copy(audioQuality = audioQualityOf(
                        reported = old?.reported, played = played, source = old?.source ?: "Audio file", loudnessDb = old?.loudnessDb)?.let { info ->
                            info.copy(reportedQuality = old?.reportedQuality, reportedAtmos = old?.reportedAtmos == true, manifestMimeType = old?.manifestMimeType)
                        }, audioOutput = p.currentAudioOutput) else state }
                }
            }
            if (playWhenReady) {
                synchronized(Player) { beginListening(_state.value.current) }
                if (!remoteControlled) hooks?.onPlaying(seek ?: p.time)
            } else {
                p.submit { if (active() && !playWhenReady) p.setPause(true) }
            }
        }

        override fun paused() {
            synchronized(Player) {
                if (!active()) return
                accountListening()
                _state.update { it.copy(isPlaying = false) }
            }
            ready()
        }
        override fun stopped() {
            _state.update { if (active()) it.copy(isPlaying = false) else it }
        }
        override fun buffering(percent: Float) {
            if (!active()) return
            _state.update { if (active()) it.copy(isBuffering = percent < 100f) else it }
            if (percent >= 100f) ready()
        }
        override fun timeChanged(timeMs: Long) {
            _state.update { if (active()) it.copy(positionMs = timeMs, positionSampledAtNanos = System.nanoTime()) else it }
        }
        override fun lengthChanged(lengthMs: Long) {
            if (lengthMs > 0) _state.update { if (active()) it.copy(durationMs = lengthMs) else it }
        }
        override fun finished() {
            synchronized(Player) {
                if (!active()) return
                accountListening()
                _state.update { it.copy(isPlaying = false) }
            }
            scope.launch { synchronized(Player) { if (active() && !stopForSleepTimer() && !usePrepared(crossfadeMs = 0)) next(auto = true) } }
        }
        override fun error() { synchronized(Player) { if (active()) onError(gen) } }
    }

    // endregion

    // region persistence

    private fun persist() {
        if (remoteControlled || hooks != null) return
        if (!Stores.settings.value.persistentQueue) return
        Stores.queue.update { persistedQueueSnapshot(_state.value, smartShuffleIds, originalOrder) }
    }

    private suspend fun positionPersistLoop() {
        while (scope.isActive) {
            delay(5000)
            if (_state.value.isPlaying) persist()
        }
    }

    @Synchronized private fun beginListening(song: Song?) {
        if (song == null) return
        if (listeningSong == null) {
            listeningSong = song
            listenedPending = 0
        }
        listeningTick = System.nanoTime()
        listeningActive = true
    }

    /** Wall-clock audio time, not seek position. Buffering and paused intervals never count. */
    @Synchronized private fun accountListening() {
        val now = System.nanoTime()
        val s = _state.value
        val active = s.isPlaying && !s.isBuffering && listeningSong != null
        if (listeningActive && active && listeningTick != 0L) {
            listenedPending += ((now - listeningTick) / 1_000_000).coerceIn(0, 2_000)
        }
        listeningTick = now
        listeningActive = active
        if (listenedPending >= 1000) flushListening()
    }

    private fun flushListening() {
        val song = listeningSong ?: return
        if (listenedPending <= 0) return
        Library.recordListening(song, listenedPending)
        listenedPending = 0
    }

    @Synchronized private fun finishListening() {
        accountListening()
        flushListening()
        listeningSong = null
        listeningActive = false
        listeningTick = 0
    }

    private suspend fun audioLoop() {
        var previousEffects: Triple<Boolean, Float, List<Float>>? = null
        var previousNormalization = Stores.settings.value.normalizationLevel
        var previousSpeed = Float.NaN
        var wasOffline = Stores.settings.value.offlineMode
        while (scope.isActive && mp != null) {
            delay(100)
            if (!currentCoroutineContext().isActive) return
            accountListening()
            val settings = Stores.settings.value
            val normalization = settings.normalizationLevel
            if (normalization != previousNormalization) {
                previousNormalization = normalization
                applyVolume()
            }
            if (settings.offlineMode != wasOffline) {
                wasOffline = settings.offlineMode
                YouTube.offlineMode = settings.offlineMode
                if (settings.offlineMode) synchronized(Player) {
                    cancelTransitions()
                    applyVolume()
                    val current = _state.value.current
                    if (current != null && Downloads.downloadedFile(current.id) == null) {
                        val cached = settings.streamCacheMb > 0 && streamCache.tracks.value.any {
                            it.song.id == current.id && it.owner == cacheOwner(settings)
                        }
                        if (cached) {
                            load(play = playWhenReady, notify = false, startAt = _state.value.positionMs, countHistory = false)
                            return@synchronized
                        }
                        cancelLoading()
                        playWhenReady = false
                        mp?.let { engine -> engine.submit { engine.stop() } }
                        _state.update { it.copy(isPlaying = false, isBuffering = false, addonSource = null, audioQuality = null, error = "Offline mode enabled. Select a downloaded song to continue.") }
                    }
                }
            }
            val room = remoteControlled || hooks != null
            val speed = if (room) 1f else validSpeed(settings.playbackSpeed)
            val effects = Triple(settings.equalizerEnabled, settings.equalizerPreamp, settings.equalizerBands)
            if (speed != previousSpeed || effects != previousEffects) {
                previousSpeed = speed; previousEffects = effects
                updateAudioEffects()
            }
            val pitch = if (room) 0 else settings.playbackPitch.coerceIn(-12, 12)
            if (pitch != backendPitch) rebuildAudio(pitch)
            advanceAudio()
        }
    }

    private suspend fun rebuildAudio(pitch: Int) {
        val old = mp ?: return
        val output = _state.value.audioOutput.id
        val replacement = runCatching { createAudioEngine(pitch) }.getOrElse {
            _state.update { s -> s.copy(error = "Couldn't change pitch. Current audio was kept.") }
            Stores.settings.update { it.copy(playbackPitch = backendPitch) }
            return
        }
        if (output != null) replacement.submit { replacement.selectAudioOutputDevice(output) }
        val swapped = synchronized(Player) {
            val desired = if (remoteControlled || hooks != null) 0 else Stores.settings.value.playbackPitch.coerceIn(-12, 12)
            if (old !== mp || pitch != desired) false else {
                events?.let { old.removeListener(it) }
                events = null
                mp = replacement
                backendPitch = pitch
                _state.update { it.copy(pitch = pitch) }
                load(playWhenReady, notify = false, startAt = _state.value.positionMs, countHistory = false)
                true
            }
        }
        if (swapped) old.release() else replacement.release()
    }

    @Synchronized fun restoreAfterBackup() {
        val queue = Stores.queue.value
        stop(fromRemote = true)
        Stores.queue.update { queue }
        restoreQueue()
        Stores.settings.value.let { s ->
            setVolume(s.volume)
            updateAudioEffects()
        }
    }

    private fun releaseLater(engine: AudioEngine?) {
        if (engine != null) scope.launch(Dispatchers.IO) { runCatching { engine.release() } }
    }

    private fun cancelUpgrade() {
        upgradeRevision++
        upgradeJob?.cancel(); upgradeJob = null; upgradeAttempt = null
        _state.update { it.copy(isUpgrading = false) }
    }

    private fun cancelTransitions() {
        cancelUpgrade()
        prepareJob?.cancel(); prepareJob = null; prepareAttempt = null
        transitionJob?.cancel(); transitionJob = null
        silenceJob?.cancel(); silenceJob = null; silenceRanges = emptyList()
        val next = prepared
        prepared = null
        releaseLater(next?.engine)
        val old = fading
        fading = null
        fadingLoudnessDb = null
        releaseLater(old)
        crossfading = false
        fadeProgress = 1.0
    }

    private fun analyzeSilence(mrl: String, headers: Map<String, String>, song: Song, gen: Long) {
        if (!Stores.settings.value.skipSilence || remoteControlled || hooks != null) return
        // ponytail: cache analysis of downloaded audio only; streaming decode needs a live PCM tap.
        val file = File(mrl)
        if (!file.isFile) return
        val key = "${file.absolutePath}:${file.length()}:${file.lastModified()}"
        silenceCache[key]?.let { silenceRanges = it; return }
        silenceJob?.cancel()
        silenceJob = scope.launch {
            val ranges = try { analyze(mrl, headers, (song.duration ?: 0) * 1000L) { range ->
                if (gen == generation.get()) silenceRanges = silenceRanges + range
            } } catch (e: CancellationException) { throw e } catch (_: Exception) { emptyList() }
            currentCoroutineContext().ensureActive()
            if (gen == generation.get()) {
                silenceRanges = ranges
                if (silenceCache.size >= 50) silenceCache.clear()
                silenceCache[key] = ranges
            }
        }
    }

    private fun startUpgrade() {
        val s = _state.value
        val settings = Stores.settings.value
        val preferences = PlaybackQuality(settings)
        val old = mp ?: return
        val song = s.current ?: return
        val gen = generation.get()
        if (upgradeJob?.isActive == true || upgradeAttempt == (gen to preferences) || changingOutput > 0 ||
            remoteControlled || hooks != null || settings.offlineMode || crossfading || sleepTimerDue() ||
            !s.canUpgradeAudio(preferences, settings.crossfadeSeconds)) return
        val revision = ++upgradeRevision
        val positionRevision = s.positionRevision
        val speed = s.speed
        val pitch = backendPitch
        val output = s.audioOutput
        fun valid(): Boolean {
            val live = _state.value
            val now = Stores.settings.value
            return revision == upgradeRevision && currentLoad(old, song.id, gen) && loadedGeneration == gen &&
                !remoteControlled && hooks == null && !now.offlineMode && changingOutput == 0 && !crossfading && !sleepTimerDue() &&
                preferences == PlaybackQuality(now) && live.positionRevision == positionRevision && live.speed == speed &&
                validSpeed(now.playbackSpeed) == speed && backendPitch == pitch && now.playbackPitch.coerceIn(-12, 12) == pitch &&
                live.audioOutput == output && live.canUpgradeAudio(preferences, now.crossfadeSeconds)
        }
        upgradeAttempt = gen to preferences
        _state.update { it.copy(isUpgrading = true) }
        upgradeJob = scope.launch {
            var engine: AudioEngine? = null
            var candidateTrack: PreparedTrack? = null
            try {
                val stream = MusicAddons.resolveUpgrade(preferences, song.title, song.artists,
                    (s.durationMs / 1000).toInt(), s.audioQuality?.bitrateKbps) ?: return@launch
                currentCoroutineContext().ensureActive()
                if (!synchronized(Player) { valid() }) return@launch
                val candidate = createAudioEngine(pitch)
                engine = candidate
                currentCoroutineContext().ensureActive()
                val next = PreparedTrack(song, s.index, candidate, gen,
                    ResolvedMedia(stream.url, emptyMap(), addon = stream), preferences)
                candidateTrack = next
                val probe = object : AudioEngine.Listener {
                    override fun timeChanged(timeMs: Long) { next.positionMs = timeMs }
                    override fun lengthChanged(lengthMs: Long) { if (lengthMs > 0) next.durationMs = lengthMs }
                    override fun error() { next.failed = true }
                    override fun finished() { next.failed = true }
                }
                next.listener = probe
                candidate.onPlaybackThread { candidate.addListener(probe) }
                val played = candidate.prepareUpgrade(stream, s.durationMs, s.audioQuality?.bitrateKbps, output, speed,
                    position = { _state.value.positionMs }, quality = preferences.quality) ?: return@launch
                currentCoroutineContext().ensureActive()
                if (!preferences.atmos && audioCodec(played.mimeType) == "eac3-joc") return@launch
                old.onPlaybackThread { useUpgrade(next, old, played, ::valid) }
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) { /* Keep YouTube audible when lookup, decoding or seeking fails. */ }
            finally {
                withContext(NonCancellable) { runCatching { engine?.onPlaybackThread {} } }
                synchronized(Player) {
                    if (candidateTrack?.promoted != true) releaseLater(engine)
                    if (revision == upgradeRevision) {
                        if (!valid()) upgradeAttempt = null
                        _state.update { it.copy(isUpgrading = false) }
                    }
                }
            }
        }
    }

    /** Called on the outgoing engine's playback thread, never from a native event callback. */
    @Synchronized private fun useUpgrade(next: PreparedTrack, old: AudioEngine, played: PlayedAudio, valid: () -> Boolean): Boolean {
        val s = _state.value
        if (!valid() || next.failed || next.positionMs < 0 || abs(next.positionMs - s.positionMs) > 500) return false
        val stream = next.media.addon ?: return false
        prepareJob?.cancel(); prepareJob = null; prepareAttempt = null
        val successor = prepared
        prepared = null
        releaseLater(successor?.engine)
        accountListening()
        // No track change: keep radio/history generations; engine identity rejects retired events.
        val gen = generation.get()
        val listener = Events(next.engine, next.song.id, gen)
        next.engine.addListener(listener)
        next.listener?.let { next.engine.removeListener(it) }
        events?.let { old.removeListener(it) }
        old.setVolume(0)
        next.promoted = true
        mp = next.engine
        events = listener
        loadedId = next.song.id; loadedGeneration = gen
        loadingId = next.song.id; readyFor = next.song.id; pendingSeek = null
        retried = false; lastClient = null
        // Same recording: retain its YouTube normalization reference to avoid an unmeasured gain jump.
        val quality = audioQualityOf(addonStream = stream, played = played)?.copy(loudnessDb = s.audioQuality?.loudnessDb)
        _state.update { it.copy(addonSource = stream.label, audioQuality = quality, isUpgrading = false,
            durationMs = next.durationMs.takeIf { duration -> duration > 0 } ?: it.durationMs,
            positionSampledAtNanos = System.nanoTime(), positionRevision = it.positionRevision + 1) }
        updateAudioEffects()
        next.engine.submit { if (currentLoad(next.engine, next.song.id, gen)) next.engine.setVolume(playbackVolume()) }
        releaseLater(old)
        return true
    }

    private fun prepareNext() {
        val s = _state.value
        val index = nextPreparedIndex(s) ?: return
        val gen = generation.get()
        if (prepareAttempt == (gen to index) || prepareJob?.isActive == true || prepared != null) return
        prepareAttempt = gen to index
        val song = s.queue[index]
        prepareJob = scope.launch {
            var engine: AudioEngine? = null
            var retained = false
            try {
                val preferences = PlaybackQuality(Stores.settings.value)
                val media = resolveMedia(song, preferences)
                currentCoroutineContext().ensureActive()
                engine = createAudioEngine(backendPitch)
                val next = PreparedTrack(song, index, engine, gen, media, preferences)
                val listener = object : AudioEngine.Listener {
                    override fun playing() { next.ready = true }
                    override fun paused() { next.ready = true }
                    override fun buffering(percent: Float) { if (percent >= 100f) next.ready = true }
                    override fun error() { next.failed = true }
                }
                next.listener = listener
                val accepted = synchronized(Player) {
                    if (gen != generation.get() || remoteControlled || hooks != null || sleepTimerDue() ||
                        nextPreparedIndex(_state.value) != index || _state.value.queue.getOrNull(index)?.id != song.id) false else {
                        prepared = next
                        retained = true
                        true
                    }
                }
                if (!accepted) return@launch
                next.engine.submit {
                    if (prepared !== next) return@submit
                    _state.value.audioOutput.id?.let { next.engine.selectAudioOutputDevice(it) }
                    next.engine.addListener(listener)
                    next.engine.setVolume(0)
                    if (!media.loadOn(next.engine, true)) next.failed = true
                }
                updateAudioEffects()
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) { /* Normal loading remains the fallback when prefetch fails. */ }
            finally { if (!retained) releaseLater(engine) }
        }
    }

    @Synchronized private fun usePrepared(crossfadeMs: Long): Boolean {
        val next = prepared ?: return false
        if (next.preferences != PlaybackQuality(Stores.settings.value)) return false
        val old = mp ?: return false
        val s = _state.value
        if (remoteControlled || hooks != null || sleepTimerDue() || !next.ready || next.failed || next.gen != generation.get() ||
            nextPreparedIndex(s) != next.index || s.queue.getOrNull(next.index)?.id != next.song.id || s.repeat == RepeatMode.ONE) return false
        finishListening()
        cancelUpgrade()
        prepareJob?.cancel(); prepareJob = null
        silenceJob?.cancel(); silenceRanges = emptyList()
        prepared = null
        events?.let { old.removeListener(it) }
        next.listener?.let { next.engine.removeListener(it) }
        val gen = generation.incrementAndGet()
        mp = next.engine
        loadedId = next.song.id; loadedGeneration = gen
        loadingId = next.song.id; readyFor = null; pendingSeek = null
        lastClient = next.media.client
        playWhenReady = true; retried = false
        fading = old.takeIf { crossfadeMs > 0 }
        fadingLoudnessDb = s.audioQuality?.loudnessDb.takeIf { crossfadeMs > 0 }
        fadeProgress = if (crossfadeMs > 0) 0.0 else 1.0
        crossfading = crossfadeMs > 0
        _state.update { it.copy(index = next.index, positionMs = 0, positionSampledAtNanos = System.nanoTime(), positionRevision = it.positionRevision + 1, durationMs = (next.song.duration ?: 0) * 1000L,
            isPlaying = false, isBuffering = true, error = null, addonSource = next.media.addon?.label, audioQuality = next.media.quality) }
        val listener = Events(next.engine, next.song.id, gen)
        events = listener
        next.engine.addListener(listener)
        Library.addHistory(next.song)
        next.engine.submit {
            if (currentLoad(next.engine, next.song.id, gen)) {
                next.engine.setVolume(playbackVolume())
                next.engine.play()
            }
        }
        updateAudioEffects()
        analyzeSilence(next.media.url, next.media.headers, next.song, gen)
        persist()
        if (crossfadeMs <= 0) releaseLater(old) else transitionJob = scope.launch {
            val start = System.nanoTime()
            while (true) {
                synchronized(Player) {
                    if (gen != generation.get() || fading !== old) return@launch
                    fadeProgress = ((System.nanoTime() - start) / 1_000_000.0 / crossfadeMs).coerceIn(0.0, 1.0)
                    if (fadeProgress >= 1.0) {
                        fading = null
                        fadingLoudnessDb = null
                        crossfading = false
                        releaseLater(old)
                    }
                    applyVolume()
                    if (!crossfading) return@launch
                }
                delay(25)
            }
        }
        return true
    }

    private val stalls = BufferWatch()
    private var sleepWindow: java.time.LocalDate? = null

    @Synchronized private fun advanceAudio() {
        val s = _state.value
        val settings = Stores.settings.value
        if (remoteControlled || hooks != null) {
            stalls.expired(-1, false, 0)
            if (prepared != null || fading != null || upgradeJob?.isActive == true) { cancelTransitions(); applyVolume() }
            return
        }
        val autoWindow = if (settings.autoSleepEnabled) sleepWindowDate(java.time.LocalDateTime.now(),
            settings.autoSleepStart, settings.autoSleepEnd) else null
        if (autoWindow == null) sleepWindow = null
        else if (s.isPlaying && autoWindow != sleepWindow) {
            sleepWindow = autoWindow
            if (sleepJob == null && !sleepTimerDue()) setSleepTimer(settings.autoSleepMinutes.coerceIn(1, 1440))
        }
        val watch = playWhenReady && s.isBuffering && !settings.offlineMode && !retried &&
            (s.addonSource != null || lastClient != null && s.positionMs < 5000) && !sleepTimerDue()
        if (stalls.expired(if (watch) loadedGeneration else -1, s.addonSource != null, System.nanoTime())) {
            onError(loadedGeneration)
            return
        }
        if (upgradeJob?.isActive == true && (settings.offlineMode || !s.isPlaying || s.isBuffering ||
                upgradeAttempt != (generation.get() to PlaybackQuality(settings)) ||
                !s.canUpgradeAudio(PlaybackQuality(settings), settings.crossfadeSeconds))) cancelUpgrade()
        if (!settings.gaplessPlayback && settings.crossfadeSeconds <= 0 && prepared != null) cancelTransitions()
        prepared?.let { next ->
            if (next.gen != generation.get() || nextPreparedIndex(s) != next.index || s.queue.getOrNull(next.index)?.id != next.song.id ||
                next.preferences != PlaybackQuality(settings)) {
                prepared = null
                releaseLater(next.engine)
                prepareAttempt = null
            }
        }
        if (sleepTimerDue() || !s.isPlaying || s.isBuffering || s.durationMs <= 0) return
        if (settings.skipSilence) silenceRanges.firstOrNull { s.positionMs in it.startMs until it.endMs }?.let { seekTo(it.endMs) }
        val remaining = s.durationMs - s.positionMs
        val fadeMs = settings.crossfadeSeconds.coerceIn(0, 12) * 1000L
        if ((settings.gaplessPlayback || fadeMs > 0) && remaining in 1..maxOf(15_000L, fadeMs + 5_000)) prepareNext()
        if (fadeMs > 0 && !crossfading && remaining in 1..fadeMs) {
            usePrepared(minOf(fadeMs, remaining))
        }
        startUpgrade()
    }

    private fun restoreQueue() {
        if (!Stores.settings.value.persistentQueue) return
        val q = Stores.queue.value
        if (q.songs.isEmpty()) return
        val settings = Stores.settings.value
        val restoredShuffle = settings.rememberShuffleAndRepeat && q.shuffle
        val restoredRepeat = if (settings.rememberShuffleAndRepeat) runCatching { RepeatMode.valueOf(q.repeatMode) }.getOrDefault(RepeatMode.OFF) else RepeatMode.OFF
        _state.update { it.copy(queue = q.songs, index = q.index.coerceIn(q.songs.indices), positionMs = q.positionMs.coerceAtLeast(0), queueTitle = q.title,
            shuffle = restoredShuffle, repeat = restoredRepeat) }
        originalOrder = q.originalOrder.takeIf { restoredShuffle &&
            it.groupingBy { song -> song.id }.eachCount() == q.songs.groupingBy { song -> song.id }.eachCount() }
        pendingSeek = q.positionMs.coerceAtLeast(0)
        playWhenReady = false
    }

    // endregion
}
