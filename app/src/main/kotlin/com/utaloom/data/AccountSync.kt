package com.utaloom.data

import com.utaloom.innertube.YouTube
import com.utaloom.innertube.models.AlbumItem
import com.utaloom.innertube.models.ArtistItem
import com.utaloom.innertube.models.PlaylistItem
import com.utaloom.innertube.models.YouTubeClient
import io.ktor.client.statement.bodyAsChannel
import io.ktor.http.isSuccess
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.cancel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.security.MessageDigest
import java.util.UUID

private val youtubeVideoId = Regex("[A-Za-z0-9_-]{11}")
private val pendingAccountJson = Json { ignoreUnknownKeys = true }
internal const val MAX_PENDING_ACCOUNT_LIKES = 10_000

// Cookie rotation deliberately starts a new partition; old pending writes must never follow a new login.
internal fun accountSyncFingerprint(settings: Settings, authUser: String = settings.authUser.toString()): String? {
    if (settings.cookie.isNullOrBlank()) return null
    val auth = authUser.toIntOrNull()?.takeIf { it in 0..99 }?.toString() ?: return null
    val identity = listOf(settings.cookie, settings.dataSyncId, settings.accountEmail, auth)
        .joinToString("") { if (it == null) "-1:" else "${it.length}:$it" }
    return MessageDigest.getInstance("SHA-256").digest(identity.toByteArray(Charsets.UTF_8))
        .joinToString("") { "%02x".format(it) }
}

@Serializable
internal data class PendingAccountLike(val account: String, val videoId: String, val desired: Boolean, val revision: String) {
    fun sameSong(other: PendingAccountLike) = account == other.account && videoId == other.videoId
}

@Serializable
internal data class PendingAccountLikes(val changes: List<PendingAccountLike> = emptyList(), val consentedAccount: String? = null) {
    fun enqueue(change: PendingAccountLike): PendingAccountLikes {
        check(changes.size < MAX_PENDING_ACCOUNT_LIKES || changes.any { it.sameSong(change) }) { "Pending YouTube queue is full" }
        return copy(changes = changes.filterNot { it.sameSong(change) } + change)
    }
    // An older response cannot acknowledge a newer toggle, including like/unlike/like.
    fun acknowledge(change: PendingAccountLike) = copy(changes = changes.filterNot { it == change })
}

internal data class AccountSyncPage<T>(val items: List<T>, val continuation: String?)

internal suspend fun <T> readAccountSyncPages(
    guard: () -> Unit,
    first: suspend () -> AccountSyncPage<T>,
    next: suspend (String) -> AccountSyncPage<T>,
): List<T> {
    suspend fun fetch(block: suspend () -> AccountSyncPage<T>): AccountSyncPage<T> {
        currentCoroutineContext().ensureActive()
        guard()
        val page = withTimeout(30_000) { block() }
        currentCoroutineContext().ensureActive()
        guard()
        return page
    }
    var page = fetch(first)
    val items = page.items.toMutableList()
    val seen = mutableSetOf<String>()
    while (true) {
        val token = page.continuation ?: break
        // ponytail: same 50-page ceiling as InnerTube's completed(); raise only for larger libraries.
        check(seen.size < 50 && seen.add(token)) { "Account pagination did not complete" }
        page = fetch { next(token) }
        items += page.items
    }
    return items
}

internal fun mergeAccountLikes(local: LibraryState, remote: List<Song>, before: Set<String>, pendingUnlikes: Set<String>): LibraryState {
    val existing = local.liked.mapTo(mutableSetOf()) { it.id }
    val blocked = (before - existing) + pendingUnlikes
    return local.copy(liked = local.liked + remote.filter {
        youtubeVideoId.matches(it.id) && it.title.isNotBlank() && it.id !in blocked && existing.add(it.id)
    })
}

internal data class AccountCollections(
    val playlists: List<SavedRef>,
    val albums: List<SavedRef>,
    val artists: List<SavedRef>,
)

internal fun mergeAccountCollections(local: LibraryState, remote: AccountCollections): LibraryState {
    fun merge(saved: List<SavedRef>, incoming: List<SavedRef>): List<SavedRef> {
        val ids = saved.mapTo(mutableSetOf()) { it.id }
        return saved + incoming.filter { it.id.isNotBlank() && it.title.isNotBlank() && ids.add(it.id) }
    }
    return local.copy(
        savedPlaylists = merge(local.savedPlaylists, remote.playlists),
        savedAlbums = merge(local.savedAlbums, remote.albums),
        savedArtists = merge(local.savedArtists, remote.artists),
    )
}

data class AccountSyncState(
    val importing: Boolean = false,
    val importStatus: String? = null,
    val importError: Boolean = false,
    val writing: Boolean = false,
    val writeStatus: String? = null,
    val writeError: Boolean = false,
    val pending: Int = 0,
    val otherAccountPending: Int = 0,
)

/** Explicit imports and per-toggle writes only. Starting the app or signing in never drains the queue. */
object AccountSync {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val lock = Any()
    private val pendingStore = runCatching {
        val file = Paths.dir.resolve("account-sync-pending.json")
        // Reject corrupt/oversized input before JsonStore can fall back to an empty queue.
        if (file.exists()) {
            check(file.length() <= 8L * 1024 * 1024)
            val stored = pendingAccountJson.decodeFromString(PendingAccountLikes.serializer(), file.readText())
            check(stored.changes.size <= MAX_PENDING_ACCOUNT_LIKES)
            check(stored.consentedAccount == null || stored.consentedAccount.matches(Regex("[a-f0-9]{64}")))
            check(stored.changes.all { it.account.matches(Regex("[a-f0-9]{64}")) && youtubeVideoId.matches(it.videoId) && it.revision.length in 1..64 })
        }
        JsonStore(file, ::PendingAccountLikes, PendingAccountLikes.serializer())
    }
    private val pending get() = pendingStore.getOrThrow()
    private val mutableState = MutableStateFlow(AccountSyncState())
    val state = mutableState.asStateFlow()
    private var importJob: Job? = null
    private var writeJob: Job? = null

    private class Session(val settings: Settings) {
        val transport = YouTube.extractionTransport()
        val snapshot = transport.innerTube.sessionSnapshot()
        val account = accountSyncFingerprint(settings, snapshot.authUser) ?: throw CancellationException()

        fun check(write: Boolean = false) {
            val now = Stores.settings.value
            val live = YouTube.extractionTransport()
            val active = live.innerTube.sessionSnapshot()
            if (now.offlineMode || YouTube.offlineMode ||
                accountSyncFingerprint(now, active.authUser) != account ||
                snapshot.cookie != settings.cookie || snapshot.dataSyncId != settings.dataSyncId ||
                active.generation != snapshot.generation || live.innerTube !== transport.innerTube ||
                live.generation != transport.generation || !transport.innerTube.hasSapCookieAuth(snapshot) ||
                write && (!settings.syncAccountLikes || !now.syncAccountLikes || pendingStore.getOrNull()?.value?.consentedAccount != account)
            ) throw CancellationException("Account sync session is no longer active")
        }
    }

    init {
        refreshCounts()
        val initialSettings = Stores.settings.value
        val initialAccount = accountSyncFingerprint(initialSettings, YouTube.authUser)
        if (initialSettings.syncAccountLikes && (initialAccount == null || pendingStore.getOrNull()?.value?.consentedAccount != initialAccount)) {
            Stores.settings.update { if (it == initialSettings) it.copy(syncAccountLikes = false) else it }
        }
        scope.launch {
            var previous = initialSettings
            Stores.settings.state.collect { current ->
                val changed = accountSyncFingerprint(previous) != accountSyncFingerprint(current)
                synchronized(lock) {
                    if (changed || current.offlineMode) importJob?.cancel()
                    if (changed || current.offlineMode || !current.syncAccountLikes) writeJob?.cancel()
                }
                if (changed) {
                    if (current.syncAccountLikes) Stores.settings.update {
                        if (accountSyncFingerprint(it) == accountSyncFingerprint(current)) it.copy(syncAccountLikes = false) else it
                    }
                    synchronized(lock) {
                        try { pendingStore.getOrNull()?.let { queue -> queue.update { it.copy(consentedAccount = null) }; queue.flush() } }
                        catch (_: Exception) { writeFailure("Account changed. Like sync is off; consent could not be saved to disk.") }
                    }
                }
                previous = current
                refreshCounts()
            }
        }
    }

    private fun refreshCounts() {
        val changes = pendingStore.getOrNull()?.value?.changes
        val key = accountSyncFingerprint(Stores.settings.value, YouTube.authUser)
        mutableState.update { s ->
            if (changes == null) s.copy(writeError = true, writeStatus = "Pending YouTube changes could not be loaded. Local likes are unchanged.")
            else s.copy(pending = changes.count { it.account == key }, otherAccountPending = changes.count { it.account != key })
        }
    }

    fun setLikeSync(enabled: Boolean) = synchronized(lock) {
        if (!scope.isActive) return@synchronized
        if (!enabled) {
            writeJob?.cancel()
            Stores.settings.update { it.copy(syncAccountLikes = false) }
            try {
                pendingStore.getOrNull()?.let { queue -> queue.update { it.copy(consentedAccount = null) }; queue.flush() }
            } catch (_: Exception) { writeFailure("Like sync is off. Account consent could not be saved to disk; check disk space.") }
            return@synchronized
        }
        val settings = Stores.settings.value
        if (settings.offlineMode || settings.cookie.isNullOrBlank()) return@synchronized
        val account = accountSyncFingerprint(settings, YouTube.authUser) ?: return@synchronized
        try {
            pending.update { it.copy(consentedAccount = account) }
            pending.flush()
            Stores.settings.update {
                if (!it.offlineMode && accountSyncFingerprint(it, YouTube.authUser) == account) it.copy(syncAccountLikes = true) else it
            }
        } catch (_: Exception) {
            Stores.settings.update { it.copy(syncAccountLikes = false) }
            writeFailure("Like sync remains off. Account consent could not be saved; check disk space before enabling it.")
        }
        // Enabling consent never uploads existing likes or retries old changes.
    }

    fun importLikedSongs() = startImport("Reading YouTube liked songs") { session ->
        val before = Stores.library.value.liked.mapTo(mutableSetOf()) { it.id }
        val context = currentCoroutineContext()
        val songs = readAccountSyncPages({ session.check() }, {
            val page = YouTube.playlist("LM").getOrThrow()
            AccountSyncPage(page.songs, page.songsContinuation)
        }, { token ->
            val page = YouTube.playlistContinuation(token).getOrThrow()
            AccountSyncPage(page.songs, page.continuation)
        }).map { it.toSong() }
        currentCoroutineContext().ensureActive()
        session.check()
        synchronized(Library) {
            Stores.library.update { local ->
                context.ensureActive()
                session.check()
                val unlikes = pendingStore.getOrNull()?.value?.changes.orEmpty()
                    .filter { it.account == session.account && !it.desired }.mapTo(mutableSetOf()) { it.videoId }
                mergeAccountLikes(local, songs, before, unlikes)
            }
        }
        Stores.library.flush()
        if (songs.isEmpty()) "YouTube returned no liked songs. Local likes kept."
        else "Read ${songs.distinctBy { it.id }.size} YouTube liked songs. Added missing songs; local likes kept."
    }

    fun importSavedCollections() = startImport("Reading YouTube saved collections") { session ->
        suspend fun read(browseId: String) = readAccountSyncPages({ session.check() }, {
            val page = YouTube.library(browseId).getOrThrow()
            AccountSyncPage(page.items, page.continuation)
        }, { token ->
            val page = YouTube.libraryContinuation(token).getOrThrow()
            AccountSyncPage(page.items, page.continuation)
        })
        val playlists = read("FEmusic_liked_playlists").filterIsInstance<PlaylistItem>()
            .filterNot { it.id == "LM" || it.id == "SE" }
            .map { SavedRef(it.id, it.title, it.author?.name, it.thumbnail) }
        val albums = read("FEmusic_liked_albums").filterIsInstance<AlbumItem>()
            .map { SavedRef(it.id, it.title, it.artists?.joinToString(", ") { artist -> artist.name }, it.thumbnail, it.playlistId) }
        val artists = read("FEmusic_library_corpus_artists").filterIsInstance<ArtistItem>()
            .map { SavedRef(it.id, it.title, thumbnail = it.thumbnail) }
        val context = currentCoroutineContext()
        context.ensureActive()
        session.check()
        Stores.library.update { local ->
            context.ensureActive()
            session.check()
            mergeAccountCollections(local, AccountCollections(playlists, albums, artists))
        }
        Stores.library.flush()
        "Read ${playlists.distinctBy { it.id }.size} playlists, ${albums.distinctBy { it.id }.size} albums and ${artists.distinctBy { it.id }.size} subscribed artists. Local bookmarks kept."
    }

    private fun startImport(label: String, action: suspend (Session) -> String) = synchronized(lock) {
        if (!scope.isActive || importJob != null || writeJob != null) return@synchronized
        val session = try {
            Session(Stores.settings.value).also { it.check() }
        } catch (_: Exception) {
            mutableState.update { it.copy(importStatus = "Go online and sign in to YouTube Music before importing.", importError = true) }
            return@synchronized
        }
        mutableState.update { it.copy(importing = true, importStatus = label, importError = false) }
        importJob = scope.launch(start = CoroutineStart.LAZY) {
            try {
                val result = withTimeout(300_000) { action(session) }
                mutableState.update { it.copy(importStatus = result, importError = false) }
            } catch (_: TimeoutCancellationException) {
                mutableState.update { it.copy(importStatus = "Import timed out. Local data kept. Check your connection and retry.", importError = true) }
            } catch (e: CancellationException) {
                mutableState.update { it.copy(importStatus = "Import stopped. Existing local data and any saved additions are kept.", importError = false) }
                throw e
            } catch (_: Exception) {
                mutableState.update { it.copy(importStatus = "Import failed. Local data kept. Check your connection, sign-in and disk space, then retry.", importError = true) }
            } finally {
                synchronized(lock) {
                    importJob = null
                    mutableState.update { it.copy(importing = false) }
                }
            }
        }.also { it.start() }
    }

    /** Pass settings captured BEFORE the atomic local toggle; never infer intent from a later library read. */
    fun enqueueLike(song: Song, desired: Boolean, account: Settings) = synchronized(lock) {
        if (!scope.isActive || !account.syncAccountLikes || account.cookie.isNullOrBlank()) return@synchronized
        if (!youtubeVideoId.matches(song.id)) {
            writeFailure("Saved locally. This song has no supported YouTube video ID.")
            return@synchronized
        }
        val session = try { Session(account) } catch (_: Exception) { return@synchronized }
        val current = Stores.settings.value
        if (accountSyncFingerprint(current, session.snapshot.authUser) != session.account || !current.syncAccountLikes) {
            writeFailure("Saved locally. Account changed before the YouTube update; no change sent.")
            return@synchronized
        }
        val queue = pendingStore.getOrNull()
        if (queue == null) {
            writeFailure("Saved locally. Pending YouTube queue could not be loaded; this change was not queued or sent. Keep account-sync-pending.json and check disk space before restarting.")
            return@synchronized
        }
        if (queue.value.consentedAccount != session.account) {
            Stores.settings.update { it.copy(syncAccountLikes = false) }
            writeFailure("Saved locally. Like sync consent belongs to another login. Enable it explicitly for this account before making more changes.")
            return@synchronized
        }
        val change = PendingAccountLike(session.account, song.id, desired, UUID.randomUUID().toString())
        if (queue.value.changes.size >= MAX_PENDING_ACCOUNT_LIKES && queue.value.changes.none { it.sameSong(change) }) {
            writeFailure("Saved locally. Pending YouTube queue is full (10,000 changes); this change was not queued or sent. Stop sending, retry pending changes to free space, then toggle this song again.")
            return@synchronized
        }
        try {
            queue.update { it.enqueue(change) }
            queue.flush()
        } catch (_: Exception) {
            writeFailure("Saved locally. Pending YouTube change is kept in memory but could not be saved to disk. Check disk space, then retry before closing.")
            refreshCounts()
            return@synchronized
        }
        refreshCounts()
        if (current.offlineMode || YouTube.offlineMode) {
            mutableState.update { it.copy(writeStatus = "Saved locally. YouTube change is pending; go online and choose Retry pending changes.", writeError = false) }
        } else startWrites(session)
    }

    fun retryPendingLikes() = synchronized(lock) {
        val session = try { Session(Stores.settings.value).also { it.check(write = true) } }
        catch (_: Exception) {
            writeFailure("Pending changes kept. Go online, sign in and enable like sync before retrying.")
            return@synchronized
        }
        startWrites(session)
    }

    private fun startWrites(session: Session) {
        if (!scope.isActive || writeJob != null) return
        mutableState.update { it.copy(writing = true, writeStatus = "Sending pending like changes to YouTube", writeError = false) }
        writeJob = scope.launch(start = CoroutineStart.LAZY) {
            try {
                // Persist unsent intent before any mutation; never send a whole local likes list.
                synchronized(lock) { pending.flush() }
                var sent = 0
                while (true) {
                    currentCoroutineContext().ensureActive()
                    session.check(write = true)
                    val change = synchronized(lock) {
                        // Persist toggles added during the previous request before sending their intent.
                        pending.flush()
                        pending.value.changes.firstOrNull { it.account == session.account }.also { next ->
                            if (next == null) {
                                writeJob = null
                                mutableState.update { it.copy(writing = false, writeStatus = if (sent == 0) "No pending like changes for this login." else "Local like changes sent to YouTube.", writeError = false) }
                            }
                        }
                    } ?: break
                    check(youtubeVideoId.matches(change.videoId))
                    withTimeout(30_000) {
                        session.check(write = true)
                        // Bound overload keeps a racing sign-in from redirecting a mutation to another account.
                        val response = if (change.desired) session.transport.innerTube.likeVideo(YouTubeClient.WEB_REMIX, change.videoId, session.snapshot)
                        else session.transport.innerTube.unlikeVideo(YouTubeClient.WEB_REMIX, change.videoId, session.snapshot)
                        try { check(response.status.isSuccess()) } finally { response.bodyAsChannel().cancel(null) }
                        currentCoroutineContext().ensureActive()
                        session.check(write = true)
                    }
                    synchronized(lock) {
                        val previous = pending.value
                        pending.update { it.acknowledge(change) }
                        try { pending.flush() } catch (e: Exception) { pending.update { previous }; throw e }
                        sent++
                        refreshCounts()
                    }
                }
            } catch (_: TimeoutCancellationException) {
                writeFailure("Saved locally. YouTube update timed out; pending changes kept. Retry to confirm their status.")
            } catch (e: CancellationException) {
                mutableState.update { it.copy(writeStatus = "Sending stopped. Pending changes kept; an in-flight change may already be on YouTube. Retry to confirm.", writeError = false) }
                throw e
            } catch (_: Exception) {
                writeFailure("Saved locally. YouTube update failed or could not be saved; pending changes kept. Check connection, sign-in and disk space, then retry.")
            } finally {
                val finished = currentCoroutineContext()[Job]
                synchronized(lock) {
                    if (writeJob === finished) {
                        writeJob = null
                        mutableState.update { it.copy(writing = false) }
                        refreshCounts()
                    }
                }
            }
        }.also { it.start() }
    }

    private fun writeFailure(message: String) = mutableState.update { it.copy(writeStatus = message, writeError = true) }

    fun cancelImport() = synchronized(lock) { importJob?.cancel() }
    fun cancelLikeWrites() = synchronized(lock) { writeJob?.cancel() }

    /** Final app shutdown only. No cancelled job can start another network request. */
    fun stop() = synchronized(lock) {
        scope.cancel()
        try { pendingStore.getOrNull()?.flush() }
        catch (_: Exception) { writeFailure("Pending YouTube changes could not be saved. Local likes are kept.") }
    }
}
