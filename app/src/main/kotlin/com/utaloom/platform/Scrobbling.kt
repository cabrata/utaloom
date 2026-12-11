package com.utaloom.platform

import com.utaloom.data.JsonStore
import com.utaloom.data.Paths
import com.utaloom.data.Settings
import com.utaloom.data.Song
import com.utaloom.data.Stores
import com.utaloom.playback.Player
import com.utaloom.playback.PlayerState
import com.utaloom.playback.RepeatMode
import io.ktor.client.HttpClient
import io.ktor.client.engine.okhttp.OkHttp
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.contentType
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.*
import java.net.URLEncoder
import java.security.MessageDigest
import kotlin.math.min

internal fun lastFmSignature(parameters: Map<String, String>, secret: String): String =
    MessageDigest.getInstance("MD5").digest((parameters.filterKeys { it !in setOf("format", "callback", "api_sig") }
        .toSortedMap().entries.joinToString("") { it.key + it.value } + secret).toByteArray(Charsets.UTF_8))
        .joinToString("") { "%02x".format(it.toInt() and 255) }

internal fun scrobbleThreshold(durationMs: Long, maximumDelayMs: Long = 240_000L): Long? =
    durationMs.takeIf { it > 0 }?.let { min(it / 2, maximumDelayMs) }

internal data class ListenProgress(val song: Song, val startedAt: Long, val durationMs: Long, val listenedMs: Long, val nowPlaying: Boolean, val eligible: Boolean)

/** Counts monotonic playing time, never seeks. Each consent/credential change gets a fresh tracker. */
internal class ListenTracker(private val minimumDurationMs: Long = 30_000, private val maximumDelayMs: Long = 240_000) {
    private var previous: PlayerState? = null
    private var previousTime = 0L
    private var startedAt = 0L
    private var listenedMs = 0L
    private var submitted = false
    private var naturalEnd = false
    private var lastProgressAt = 0L

    fun sample(state: PlayerState, monotonicMs: Long, epochSeconds: Long): ListenProgress? {
        val song = state.current
        val old = previous
        val duration = state.durationMs.takeIf { it > 0 } ?: (song?.duration ?: 0) * 1000L
        val elapsed = (monotonicMs - previousTime).coerceAtLeast(0)
        val playing = state.isPlaying && !state.isBuffering && state.error == null
        val oldPlaying = old?.let { it.isPlaying && !it.isBuffering && it.error == null } == true
        // ponytail: without a playback generation, only a naturally reached end + repeat can prove a same-song restart.
        val restarted = old?.current?.id == song?.id && naturalEnd && state.repeat != RepeatMode.OFF &&
            state.positionMs <= 1500 && (old?.positionMs ?: 0) > 3000 && playing
        val changed = old?.current?.id != song?.id || old?.index != state.index || restarted
        if (changed || song == null) {
            listenedMs = 0
            startedAt = 0
            submitted = false
            naturalEnd = false
            lastProgressAt = monotonicMs
        }
        val nowPlaying = song != null && playing && startedAt == 0L
        if (nowPlaying) startedAt = epochSeconds.coerceAtLeast(1)
        if (!changed && song != null) {
            val positionDelta = state.positionMs - old.positionMs
            val seek = positionDelta < 0 || positionDelta > elapsed + 1500
            if (positionDelta > 0 && !seek) lastProgressAt = monotonicMs
            // Suspend/sleep, pauses, buffering, stalls and seek jumps do not buy listening time.
            if (playing && oldPlaying && !seek && elapsed <= 1500 && monotonicMs - lastProgressAt <= 2000) {
                listenedMs += elapsed
                if (duration > 0 && state.positionMs >= duration - 1500 && positionDelta > 0) naturalEnd = true
            }
            if (seek && !restarted) naturalEnd = false
        }
        previous = state
        previousTime = monotonicMs
        if (song == null || startedAt == 0L) return null
        val threshold = scrobbleThreshold(duration, maximumDelayMs)
        val eligible = !submitted && duration > minimumDurationMs && threshold != null && listenedMs >= threshold &&
            song.title.isNotBlank() && song.artistText.isNotBlank()
        if (eligible) submitted = true
        return ListenProgress(song, startedAt, duration, listenedMs, nowPlaying, eligible)
    }
}

@Serializable
internal data class PendingScrobble(
    val id: String, val service: String, val account: String, val song: Song, val startedAt: Long,
    val durationMs: Long, val attempts: Int = 0, val retryAt: Long = 0,
)

internal class ScrobbleFailure(val retryable: Boolean, val authentication: Boolean = false, message: String, val deferred: Boolean = false) : Exception(message)

internal fun integrationCredentialValid(value: String): Boolean = value.isNotBlank() && value.length <= 512 && value.all { it.code in 33..126 }
internal fun lastFmConfigured(s: Settings): Boolean = integrationCredentialValid(s.lastFmApiKey) &&
    integrationCredentialValid(s.lastFmSecret) && integrationCredentialValid(s.lastFmSessionKey)

internal fun scrobblingEnabled(service: String, s: Settings): Boolean = when (service) {
    "lastfm" -> s.lastFmEnabled && lastFmConfigured(s)
    "listenbrainz" -> s.listenBrainzEnabled && integrationCredentialValid(s.listenBrainzToken)
    else -> false
}

internal fun scrobbleAccount(service: String, s: Settings): String {
    val value = when (service) {
        "lastfm" -> "${s.lastFmApiKey}\u0000${s.lastFmSessionKey}\u0000${s.lastFmSecret}"
        "listenbrainz" -> s.listenBrainzToken
        else -> return ""
    }
    return MessageDigest.getInstance("SHA-256").digest(value.toByteArray(Charsets.UTF_8)).joinToString("") { "%02x".format(it.toInt() and 255) }
}

// ponytail: retain up to 500 listens for seven days; use a DB if longer history becomes necessary.
internal fun retainPendingScrobbles(list: List<PendingScrobble>, s: Settings, now: Long): List<PendingScrobble> =
    list.filter { it.startedAt > 0 && it.startedAt <= now + 300 && now - it.startedAt <= 7 * 24 * 3600 &&
        scrobblingEnabled(it.service, s) && it.account == scrobbleAccount(it.service, s) }.takeLast(500)

internal fun pendingAfterFailure(entry: PendingScrobble, failure: Throwable?, now: Long): PendingScrobble? = when {
    failure == null -> null
    failure is ScrobbleFailure && (failure.deferred || failure.authentication) -> entry
    failure is ScrobbleFailure && !failure.retryable -> null
    else -> entry.copy(attempts = entry.attempts.coerceIn(0, 30) + 1,
        retryAt = now + min(3600L, 30L * (1L shl entry.attempts.coerceIn(0, 7))))
}

internal fun scrobbleResponseFailure(httpStatus: Int, lastFmCode: Int? = null): ScrobbleFailure? {
    val service = if (lastFmCode == null) "Scrobbling service" else "Last.fm"
    if (httpStatus == 429 || httpStatus >= 500)
        return ScrobbleFailure(true, message = "$service request failed (HTTP $httpStatus), retry scheduled")
    if (lastFmCode != null) {
        val message = when (lastFmCode) {
            9 -> "Last.fm session expired, sign in again"
            10, 26 -> "Last.fm API key rejected"
            13 -> "Last.fm signature rejected, check API secret"
            14 -> "Approve Last.fm access in the browser first"
            15 -> "Last.fm token expired, restart sign in"
            29 -> "Last.fm rate limited, retry scheduled"
            else -> "Last.fm request failed (code $lastFmCode)"
        }
        return ScrobbleFailure(lastFmCode in setOf(8, 11, 16, 29), httpStatus in setOf(401, 403) || lastFmCode in setOf(4, 9, 10, 13, 26), message)
    }
    return if (httpStatus in 200..299) null else ScrobbleFailure(false, httpStatus in setOf(401, 403), "$service request failed (HTTP $httpStatus)")
}

internal fun lastFmScrobbleFailure(body: JsonObject): ScrobbleFailure? {
    val result = body["scrobbles"] as? JsonObject
    val accepted = ((result?.get("@attr") as? JsonObject)?.get("accepted") as? JsonPrimitive)?.intOrNull
    if (accepted == 1) return null
    val ignored = ((result?.get("scrobble") as? JsonObject)?.get("ignoredMessage") as? JsonObject)?.get("code") as? JsonPrimitive
    return when {
        accepted == 0 && ignored?.intOrNull == 5 -> ScrobbleFailure(true, message = "Last.fm daily limit reached, retry scheduled")
        accepted == 0 -> ScrobbleFailure(false, message = "Last.fm ignored this listen")
        else -> ScrobbleFailure(true, message = "Invalid Last.fm scrobble response")
    }
}

/** Guard every request, including auth, and cancel in-flight work when offline or consent/account changes. */
internal suspend fun <T> withScrobbleNetwork(settings: StateFlow<Settings>, expected: Settings, service: String,
    consent: Boolean = true, block: suspend () -> T): T = supervisorScope {
    val expectedAccount = scrobbleAccount(service, expected)
    fun allowed(live: Settings = settings.value): Boolean = !live.offlineMode &&
        scrobbleAccount(service, live) == expectedAccount && (!consent || scrobblingEnabled(service, live))
    fun deferred() = ScrobbleFailure(true, message = if (settings.value.offlineMode) "Offline, pending listens saved" else "Consent or credentials changed, request stopped", deferred = true)
    if (!allowed()) throw deferred()
    val request = async(start = CoroutineStart.LAZY) {
        if (!allowed()) throw deferred()
        block()
    }
    val guard = launch(start = CoroutineStart.UNDISPATCHED) {
        settings.collect { if (!allowed(it)) request.cancel() }
    }
    try {
        val result = try { request.await() } catch (e: CancellationException) {
            currentCoroutineContext().ensureActive()
            throw deferred()
        }
        if (!allowed()) throw deferred()
        result
    } finally { guard.cancel() }
}

internal fun listenBrainzPayload(song: Song, durationMs: Long, startedAt: Long? = null): JsonObject = buildJsonObject {
    put("listen_type", if (startedAt == null) "playing_now" else "single")
    putJsonArray("payload") {
        add(buildJsonObject {
            if (startedAt != null) put("listened_at", startedAt)
            putJsonObject("track_metadata") {
                put("artist_name", song.artistText.take(1024))
                put("track_name", song.title.take(1024))
                song.album?.takeIf { it.isNotBlank() }?.let { put("release_name", it.take(1024)) }
                putJsonObject("additional_info") {
                    put("submission_client", "Utaloom Desktop")
                    if (durationMs > 0) put("duration_ms", durationMs)
                }
            }
        })
    }
}

/** Opt-in observer independent of Listen Together's single Player.hooks slot. */
object Scrobbling {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val _lastFmStatus = MutableStateFlow("Disabled")
    private val _listenBrainzStatus = MutableStateFlow("Disabled")
    val lastFmStatus: StateFlow<String> = _lastFmStatus.asStateFlow()
    val listenBrainzStatus: StateFlow<String> = _listenBrainzStatus.asStateFlow()
    private var job: Job? = null
    private val json = Json { ignoreUnknownKeys = true }
    private val pending by lazy { JsonStore(Paths.dir.resolve("scrobbles.json"), { emptyList<PendingScrobble>() }, kotlinx.serialization.builtins.ListSerializer(PendingScrobble.serializer())) }
    val lastFmPendingCount: Flow<Int> by lazy { pending.state.map { list -> list.count { it.service == "lastfm" } }.distinctUntilChanged() }
    val listenBrainzPendingCount: Flow<Int> by lazy { pending.state.map { list -> list.count { it.service == "listenbrainz" } }.distinctUntilChanged() }
    private var client: HttpClient? = null
    private var stopped = false
    private val blocked = java.util.concurrent.ConcurrentHashMap<String, String>()
    private val trackerVersions = java.util.concurrent.ConcurrentHashMap<String, Long>()

    @Synchronized private fun http(): HttpClient {
        if (stopped) throw ScrobbleFailure(true, message = "Scrobbling stopped", deferred = true)
        return client ?: HttpClient(OkHttp) {
            expectSuccess = false
            install(HttpTimeout) { requestTimeoutMillis = 15_000; connectTimeoutMillis = 5_000; socketTimeoutMillis = 10_000 }
        }.also { client = it }
    }

    @Synchronized fun start() {
        if (job?.isActive == true) return
        stopped = false
        job = scope.launch {
            try {
                supervisorScope {
                    launch { observe() }
                    launch { retryLoop() }
                }
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) { _lastFmStatus.value = "Integration unavailable"; _listenBrainzStatus.value = "Integration unavailable" }
        }
    }

    fun stop() {
        val running = synchronized(this) { stopped = true; job.also { it?.cancel(); job = null } }
        runBlocking { running?.join() }
        synchronized(this) { client?.close(); client = null; clearLastFmAuth() }
        runCatching {
            pending.update { retainPendingScrobbles(it, Stores.settings.value, System.currentTimeMillis() / 1000) }
            pending.flush()
        }.onFailure {
            _lastFmStatus.value = "Could not save pending listens"
            _listenBrainzStatus.value = "Could not save pending listens"
        }.onSuccess {
            _lastFmStatus.value = "Stopped"
            _listenBrainzStatus.value = "Stopped"
        }
    }

    fun retryPending(service: String) {
        val s = Stores.settings.value
        if (!scrobblingEnabled(service, s)) return
        if (s.offlineMode) { status(service).value = "Offline, pending listens saved"; return }
        blocked.remove(service)
        pending.update { list -> list.map { if (it.service == service && it.account == scrobbleAccount(service, s)) it.copy(retryAt = 0) else it } }
        status(service).value = "Retry scheduled"
    }

    fun setLastFmEnabled(enabled: Boolean) {
        Stores.settings.update { it.copy(lastFmEnabled = enabled) }
        if (!enabled) { clearLastFmAuth(); clearPending("lastfm") }
    }

    fun setListenBrainzEnabled(enabled: Boolean) {
        Stores.settings.update { it.copy(listenBrainzEnabled = enabled) }
        if (!enabled) clearPending("listenbrainz")
    }

    fun disconnectLastFm() {
        Stores.settings.update { it.copy(lastFmEnabled = false, lastFmSessionKey = "", lastFmUsername = "") }
        clearLastFmAuth()
        clearPending("lastfm")
    }

    fun clearListenBrainzToken() {
        Stores.settings.update { it.copy(listenBrainzEnabled = false, listenBrainzToken = "") }
        clearPending("listenbrainz")
    }

    private fun clearPending(service: String) {
        trackerVersions.merge(service, 1L) { old, increment -> old + increment }
        blocked.remove(service)
        pending.update { list -> list.filterNot { it.service == service } }
        status(service).value = "Disabled"
    }

    @Synchronized private fun clearLastFmAuth() { authToken = null; authSecret = ""; authApiKey = "" }

    /** Returns the authorization URL. The UI opens it, then calls finishLastFmAuth after approval. */
    suspend fun beginLastFmAuth(): Result<String> = safeResult {
        val s = Stores.settings.value
        val version = trackerVersions["lastfm"] ?: 0
        requireCredentials(s.lastFmApiKey, s.lastFmSecret)
        val response = lastFmRequest("auth.getToken", s, emptyMap(), session = false)
        val token = response["token"]?.jsonPrimitive?.content?.takeIf(::integrationCredentialValid)
            ?: throw ScrobbleFailure(false, message = "Last.fm returned no authentication token")
        synchronized(this) {
            if (Stores.settings.value.offlineMode || scrobbleAccount("lastfm", Stores.settings.value) != scrobbleAccount("lastfm", s) ||
                (trackerVersions["lastfm"] ?: 0) != version)
                throw ScrobbleFailure(true, message = "Offline or credentials changed, restart sign in", deferred = true)
            authToken = token; authApiKey = s.lastFmApiKey; authSecret = s.lastFmSecret
        }
        _lastFmStatus.value = "Approve in your browser, then finish sign in"
        "https://www.last.fm/api/auth/?api_key=${encode(s.lastFmApiKey)}&token=${encode(token)}"
    }.also { result -> result.exceptionOrNull()?.let { _lastFmStatus.value = publicError(it) } }

    private var authToken: String? = null
    private var authApiKey = ""
    private var authSecret = ""

    suspend fun finishLastFmAuth(): Result<String> = safeResult {
        val s = Stores.settings.value
        val token = synchronized(this) {
            authToken?.takeIf { authApiKey == s.lastFmApiKey && authSecret == s.lastFmSecret }
        } ?: throw ScrobbleFailure(false, message = "Start browser sign in first")
        val session = lastFmRequest("auth.getSession", s, mapOf("token" to token), session = false)["session"]?.jsonObject
            ?: throw ScrobbleFailure(false, message = "Last.fm returned no session")
        val key = session["key"]?.jsonPrimitive?.content.orEmpty()
        val name = session["name"]?.jsonPrimitive?.content.orEmpty()
        requireCredentials(key)
        if (name.isBlank() || name.length > 256) throw ScrobbleFailure(false, message = "Last.fm returned no username")
        currentCoroutineContext().ensureActive()
        Stores.settings.update {
            if (it.offlineMode || scrobbleAccount("lastfm", it) != scrobbleAccount("lastfm", s) || synchronized(this) { authToken != token })
                throw ScrobbleFailure(false, message = "Credentials changed, restart sign in")
            it.copy(lastFmSessionKey = key, lastFmUsername = name)
        }
        clearLastFmAuth()
        _lastFmStatus.value = "Signed in. Enable scrobbling to share listens"
        name
    }.also { result -> result.exceptionOrNull()?.let { _lastFmStatus.value = publicError(it) } }

    suspend fun validateListenBrainzToken(token: String = Stores.settings.value.listenBrainzToken): Result<String> = safeResult {
        requireCredentials(token)
        val s = Stores.settings.value.copy(listenBrainzToken = token)
        val name = withScrobbleNetwork(Stores.settings.state, s, "listenbrainz", consent = false) {
            val response = http().get("https://api.listenbrainz.org/1/validate-token") { header("Authorization", "Token $token") }
            val body = parseResponse(response)
            if (body["valid"]?.jsonPrimitive?.booleanOrNull != true) throw ScrobbleFailure(false, true, "Invalid ListenBrainz token")
            body["user_name"]?.jsonPrimitive?.content?.take(256).orEmpty()
        }
        blocked.remove("listenbrainz")
        _listenBrainzStatus.value = "Token valid. Enable scrobbling to share listens"
        name
    }.also { result -> result.exceptionOrNull()?.let { _listenBrainzStatus.value = publicError(it) } }

    private suspend fun observe() = supervisorScope {
        var lastFmIdentity = ""
        var brainzIdentity = ""
        var wasOffline = false
        // Match Android's default Last.fm cap; ListenBrainz retains its existing four-minute cap.
        var fmTracker = ListenTracker(maximumDelayMs = 180_000)
        var brainzTracker = ListenTracker(0)
        while (isActive) {
            val s = Stores.settings.value
            if (wasOffline && !s.offlineMode) {
                for (service in listOf("lastfm", "listenbrainz")) if (scrobblingEnabled(service, s))
                    status(service).value = if (blocked[service] == scrobbleAccount(service, s)) "Sign in or retry pending listens" else "Online, pending listens retry automatically"
            }
            wasOffline = s.offlineMode
            val fm = if (scrobblingEnabled("lastfm", s)) scrobbleAccount("lastfm", s) else ""
            val lb = if (scrobblingEnabled("listenbrainz", s)) scrobbleAccount("listenbrainz", s) else ""
            val fmIdentity = "$fm:${trackerVersions["lastfm"] ?: 0}"
            val lbIdentity = "$lb:${trackerVersions["listenbrainz"] ?: 0}"
            if (fmIdentity != lastFmIdentity) {
                fmTracker = ListenTracker(maximumDelayMs = 180_000); lastFmIdentity = fmIdentity
                blocked.remove("lastfm")
                _lastFmStatus.value = if (fm.isEmpty()) if (s.lastFmEnabled) "API key, secret and session required" else "Disabled" else "Ready"
            }
            if (lbIdentity != brainzIdentity) {
                brainzTracker = ListenTracker(0); brainzIdentity = lbIdentity
                blocked.remove("listenbrainz")
                _listenBrainzStatus.value = if (lb.isEmpty()) if (s.listenBrainzEnabled) "Token required" else "Disabled" else "Ready"
            }
            val state = Player.state.value
            val now = System.currentTimeMillis() / 1000
            val tick = System.nanoTime() / 1_000_000
            listOf("lastfm" to fm, "listenbrainz" to lb).forEach { (service, identity) ->
                if (identity.isNotEmpty()) {
                    val progress = (if (service == "lastfm") fmTracker else brainzTracker).sample(state, tick, now)
                    if (progress?.nowPlaying == true && !s.offlineMode) launch {
                        safeResult { send(service, s, progress, nowPlaying = true) }.exceptionOrNull()?.let { status(service).value = publicError(it) }
                    }
                    if (progress?.eligible == true) {
                        try {
                            val entry = PendingScrobble(java.util.UUID.randomUUID().toString(), service, identity, progress.song, progress.startedAt, progress.durationMs)
                            currentCoroutineContext().ensureActive()
                            pending.update { list ->
                                val live = Stores.settings.value
                                if (scrobblingEnabled(service, live) && scrobbleAccount(service, live) == identity &&
                                    (if (service == "lastfm") fmIdentity else lbIdentity) == "$identity:${trackerVersions[service] ?: 0}")
                                    (list + entry).takeLast(500) else list
                            }
                            pending.flush()
                            status(service).value = if (s.offlineMode) "Offline, pending listens saved" else "Listen queued"
                        } catch (e: CancellationException) { throw e }
                        catch (_: Exception) { status(service).value = "Could not save pending listen" }
                    }
                    if (s.offlineMode) status(service).value = "Offline, pending listens saved"
                } else status(service).value = if (service == "lastfm" && s.lastFmEnabled || service == "listenbrainz" && s.listenBrainzEnabled) "Credentials required" else "Disabled"
            }
            delay(250)
        }
    }

    private suspend fun retryLoop() {
        while (currentCoroutineContext().isActive) {
            try {
                val now = System.currentTimeMillis() / 1000
                val before = pending.value
                // Filter the live CAS value, never replace it with a filtered snapshot that loses concurrent appends.
                pending.update { list -> retainPendingScrobbles(list, Stores.settings.value, now) }
                if (before != pending.value) pending.flush()
                for (service in listOf("lastfm", "listenbrainz")) {
                    val entry = pending.value.firstOrNull { it.service == service } ?: continue
                    if (entry.retryAt > now || blocked[service] == entry.account) continue
                    val live = Stores.settings.value
                    if (live.offlineMode || !scrobblingEnabled(service, live) || scrobbleAccount(service, live) != entry.account) continue
                    val failure = safeResult {
                        send(service, live, ListenProgress(entry.song, entry.startedAt, entry.durationMs, 0, false, true), false)
                    }.exceptionOrNull()
                    if (failure is ScrobbleFailure && failure.authentication) blocked[service] = entry.account
                    val completedAt = System.currentTimeMillis() / 1000
                    pending.update { list -> list.mapNotNull { item -> if (item.id == entry.id) pendingAfterFailure(item, failure, completedAt) else item } }
                    pending.flush()
                    status(service).value = if (failure == null) "Listen submitted" else publicError(failure)
                }
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) { _lastFmStatus.value = "Pending listen storage unavailable"; _listenBrainzStatus.value = "Pending listen storage unavailable" }
            delay(1000)
        }
    }

    private suspend fun send(service: String, s: Settings, progress: ListenProgress, nowPlaying: Boolean) =
        withScrobbleNetwork(Stores.settings.state, s, service) {
            if (service == "lastfm") {
                val fields = buildMap {
                    put("artist", progress.song.artistText.take(1024))
                    put("track", progress.song.title.take(1024))
                    progress.song.album?.takeIf { it.isNotBlank() }?.let { put("album", it.take(1024)) }
                    if (progress.durationMs > 0) put("duration", (progress.durationMs / 1000).toString())
                    if (!nowPlaying) put("timestamp", progress.startedAt.toString())
                }
                val response = lastFmRequest(if (nowPlaying) "track.updateNowPlaying" else "track.scrobble", s, fields)
                if (!nowPlaying) lastFmScrobbleFailure(response)?.let { throw it }
            } else {
                val response = http().post("https://api.listenbrainz.org/1/submit-listens") {
                    header("Authorization", "Token ${s.listenBrainzToken}")
                    contentType(ContentType.Application.Json)
                    setBody(listenBrainzPayload(progress.song, progress.durationMs, if (nowPlaying) null else progress.startedAt).toString())
                }
                val body = parseResponse(response)
                if (body["status"]?.jsonPrimitive?.content != "ok") throw ScrobbleFailure(false, message = "ListenBrainz did not accept this listen")
            }
            if (nowPlaying) status(service).value = "Now playing shared"
        }

    private suspend fun lastFmRequest(method: String, s: Settings, extra: Map<String, String>, session: Boolean = true): JsonObject =
        withScrobbleNetwork(Stores.settings.state, s, "lastfm", consent = session) {
            requireCredentials(s.lastFmApiKey, s.lastFmSecret)
            if (session) requireCredentials(s.lastFmSessionKey)
            val parameters = buildMap { put("method", method); put("api_key", s.lastFmApiKey); if (session) put("sk", s.lastFmSessionKey); putAll(extra) }
            val body = (parameters + mapOf("api_sig" to lastFmSignature(parameters, s.lastFmSecret), "format" to "json")).entries.joinToString("&") { "${encode(it.key)}=${encode(it.value)}" }
            val response = http().post("https://ws.audioscrobbler.com/2.0/") { contentType(ContentType.Application.FormUrlEncoded); setBody(body) }
            parseResponse(response, lastFm = true)
        }

    private suspend fun parseResponse(response: io.ktor.client.statement.HttpResponse, lastFm: Boolean = false): JsonObject {
        val text = response.bodyAsText()
        if (text.toByteArray(Charsets.UTF_8).size > 65_536) throw ScrobbleFailure(true, message = "Service response too large")
        val body = runCatching { json.parseToJsonElement(text).jsonObject }.getOrNull()
        val code = if (lastFm) (body?.get("error") as? JsonPrimitive)?.intOrNull else null
        scrobbleResponseFailure(response.status.value, code)?.let { throw it }
        return body ?: throw ScrobbleFailure(true, message = "Invalid service response")
    }

    private fun status(service: String) = if (service == "lastfm") _lastFmStatus else _listenBrainzStatus
    private fun encode(value: String) = URLEncoder.encode(value, Charsets.UTF_8)
    private fun requireCredentials(vararg values: String) { if (values.any { !integrationCredentialValid(it) }) throw ScrobbleFailure(false, message = "Valid credentials required") }
    private fun publicError(error: Throwable) = (error as? ScrobbleFailure)?.message ?: "Could not reach service, please try again"
    private suspend fun <T> safeResult(block: suspend () -> T): Result<T> = try { Result.success(block()) } catch (e: CancellationException) { throw e } catch (e: Exception) { Result.failure(e) }
}
