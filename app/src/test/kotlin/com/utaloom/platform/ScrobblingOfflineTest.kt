package com.utaloom.platform

import com.utaloom.data.JsonStore
import com.utaloom.data.Settings
import com.utaloom.data.Song
import com.utaloom.playback.PlayerState
import java.io.IOException
import java.nio.file.Files
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import kotlin.concurrent.thread
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.*
import org.junit.Test

class ScrobblingOfflineTest {
    private val settings = Settings(lastFmEnabled = true, lastFmApiKey = "test-key", lastFmSecret = "test-secret",
        lastFmSessionKey = "test-session", listenBrainzEnabled = true, listenBrainzToken = "test-token")
    private val now = 2_000_000L
    private val song = Song("test-song", "Track", listOf("Artist"), duration = 600)
    private fun entry(id: String = "1", service: String = "lastfm") =
        PendingScrobble(id, service, scrobbleAccount(service, settings), song, now - 600, 600_000)

    @Test fun `offline retains queue after six failures and consent or account changes discard it`() {
        val queue = listOf(entry().copy(attempts = 30), entry("2", "listenbrainz"))
        assertEquals(queue, retainPendingScrobbles(queue, settings.copy(offlineMode = true), now))
        assertTrue(retainPendingScrobbles(queue, settings.copy(lastFmEnabled = false, listenBrainzEnabled = false), now).isEmpty())
        assertTrue(retainPendingScrobbles(queue, settings.copy(lastFmSessionKey = "other", listenBrainzToken = "other"), now).isEmpty())
        assertTrue(retainPendingScrobbles(listOf(entry().copy(startedAt = now - 7 * 24 * 3600 - 1)), settings, now).isEmpty())
        assertTrue(retainPendingScrobbles(listOf(entry().copy(service = "unknown")), settings, now).isEmpty())
        val bounded = retainPendingScrobbles((0..500).map { entry(it.toString()) }, settings, now)
        assertEquals(500, bounded.size)
        assertEquals("1", bounded.first().id)
    }

    @Test fun `retry classification retains transient authentication and offline failures`() {
        val item = entry()
        assertNull(pendingAfterFailure(item, null, now))
        assertNull(pendingAfterFailure(item, ScrobbleFailure(false, message = "Rejected"), now))
        assertEquals(item, pendingAfterFailure(item, ScrobbleFailure(false, true, "Sign in"), now))
        assertEquals(item, pendingAfterFailure(item, ScrobbleFailure(true, message = "Offline", deferred = true), now))
        val retry = pendingAfterFailure(item, IOException("Test failure"), now)!!
        assertEquals(1, retry.attempts)
        assertEquals(now + 30, retry.retryAt)
        val capped = pendingAfterFailure(item.copy(attempts = Int.MAX_VALUE), IOException(), now)!!
        assertEquals(now + 3600, capped.retryAt)
        assertEquals(1, retainPendingScrobbles(listOf(capped), settings, now).size)
        for (status in listOf(429, 500, 503)) assertTrue(scrobbleResponseFailure(status)!!.retryable)
        for (code in listOf(8, 11, 16, 29)) assertTrue(scrobbleResponseFailure(200, code)!!.retryable)
        assertTrue(scrobbleResponseFailure(403)!!.authentication)
        assertTrue(scrobbleResponseFailure(200, 9)!!.authentication)
        assertFalse(scrobbleResponseFailure(400)!!.retryable)
        assertFalse(scrobbleResponseFailure(200, 6)!!.retryable)
        assertTrue(scrobbleResponseFailure(503, 6)!!.retryable)
        assertNull(scrobbleResponseFailure(200))
    }

    @Test fun `Last fm malformed acknowledgement retained and ignored daily limit retries`() {
        fun body(accepted: Int, code: Int) = Json.parseToJsonElement(
            """{"scrobbles":{"@attr":{"accepted":"$accepted"},"scrobble":{"ignoredMessage":{"code":"$code"}}}}""").jsonObject
        assertNull(lastFmScrobbleFailure(body(1, 0)))
        assertTrue(lastFmScrobbleFailure(body(0, 5))!!.retryable)
        assertFalse(lastFmScrobbleFailure(body(0, 1))!!.retryable)
        assertTrue(lastFmScrobbleFailure(Json.parseToJsonElement("{}").jsonObject)!!.retryable)
    }

    @Test fun `live atomic pruning keeps append racing with retention and persists restart`() {
        val file = Files.createTempDirectory("utaloom-scrobble-test").resolve("scrobbles.json").toFile()
        val serializer = ListSerializer(PendingScrobble.serializer())
        val store = JsonStore(file, { emptyList<PendingScrobble>() }, serializer)
        store.update { listOf(entry().copy(startedAt = now - 8 * 24 * 3600)) }
        val filtering = CountDownLatch(1)
        val appended = CountDownLatch(1)
        val failure = AtomicReference<Throwable?>()
        val worker = thread {
            try {
                var first = true
                store.update { live ->
                    if (first) {
                        first = false
                        filtering.countDown()
                        check(appended.await(3, TimeUnit.SECONDS))
                    }
                    retainPendingScrobbles(live, settings.copy(offlineMode = true), now)
                }
            } catch (error: Throwable) { failure.set(error) }
        }
        try {
            assertTrue(filtering.await(3, TimeUnit.SECONDS))
            store.update { it + entry("fresh") }
        } finally { appended.countDown() }
        worker.join(3000)
        assertFalse(worker.isAlive)
        failure.get()?.let { throw AssertionError(it) }
        assertEquals(listOf("fresh"), store.value.map { it.id })
        store.flush()
        assertEquals(store.value, JsonStore(file, { emptyList<PendingScrobble>() }, serializer).value)
    }

    @Test fun `offline guards submit auth and validation without entering network block`() = runBlocking {
        val live = MutableStateFlow(settings.copy(offlineMode = true))
        var calls = 0
        for (service in listOf("lastfm", "listenbrainz")) for (consent in listOf(true, false)) {
            val failure = runCatching { withScrobbleNetwork(live, live.value, service, consent) { calls++ } }.exceptionOrNull()
            assertTrue(failure is ScrobbleFailure && failure.deferred)
        }
        assertEquals(0, calls)
        val disabled = settings.copy(lastFmEnabled = false)
        live.value = disabled
        assertTrue(runCatching { withScrobbleNetwork(live, disabled, "lastfm") { calls++ } }.isFailure)
        withScrobbleNetwork(live, disabled, "lastfm", consent = false) { calls++ }
        live.value = settings
        withScrobbleNetwork(live, settings, "listenbrainz") { calls++ }
        assertEquals(2, calls)
    }

    @Test fun `offline consent and account change cancel running requests and retain item`() = runBlocking {
        for (change in listOf<(Settings) -> Settings>(
            { it.copy(offlineMode = true) }, { it.copy(lastFmEnabled = false) }, { it.copy(lastFmSessionKey = "other") })) {
            val live = MutableStateFlow(settings)
            val entered = CompletableDeferred<Unit>()
            val cancelled = CompletableDeferred<Unit>()
            val request = async {
                runCatching {
                    withScrobbleNetwork(live, settings, "lastfm") {
                        entered.complete(Unit)
                        try { awaitCancellation() } finally { cancelled.complete(Unit) }
                    }
                }
            }
            withTimeout(3000) { entered.await() }
            live.update(change)
            val failure = withTimeout(3000) { request.await().exceptionOrNull() }
            withTimeout(3000) { cancelled.await() }
            assertTrue(failure is ScrobbleFailure && failure.deferred)
            assertEquals(entry(), pendingAfterFailure(entry(), failure, now))
        }
    }

    @Test fun `Last fm Android cap counts actual listening once while pauses seeks and stalls do not`() {
        val tracker = ListenTracker(maximumDelayMs = 180_000)
        var tick = 0L
        var position = 0L
        fun sample(playing: Boolean = true, buffering: Boolean = false, elapsed: Long = 1000,
            advance: Long = if (playing && !buffering) elapsed else 0): ListenProgress {
            tick += elapsed
            position += advance
            return tracker.sample(PlayerState(queue = listOf(song), index = 0, isPlaying = playing,
                isBuffering = buffering, positionMs = position, durationMs = 600_000), tick, now + tick / 1000)!!
        }
        assertTrue(sample(elapsed = 0).nowPlaying)
        repeat(10) { sample() }
        assertEquals(10_000L, sample(playing = false).listenedMs)
        repeat(5) { sample(playing = false) }
        assertEquals(10_000L, sample().listenedMs)
        assertEquals(10_000L, sample(advance = 100_000).listenedMs)
        assertEquals(10_000L, sample(buffering = true).listenedMs)
        assertEquals(10_000L, sample(elapsed = 10_000).listenedMs)
        repeat(4) { sample(advance = 0) }
        assertEquals(12_000L, sample(advance = 0).listenedMs)
        repeat(167) { assertFalse(sample().eligible) }
        val eligible = sample()
        assertEquals(180_000L, eligible.listenedMs)
        assertTrue(eligible.eligible)
        assertFalse(sample().eligible)
        assertEquals(180_000L, scrobbleThreshold(600_000, 180_000))
        val short = song.copy(duration = 30)
        val shortTracker = ListenTracker(maximumDelayMs = 180_000)
        repeat(31) { second ->
            assertFalse(shortTracker.sample(PlayerState(queue = listOf(short), index = 0, isPlaying = true,
                positionMs = second * 1000L, durationMs = 30_000), second * 1000L, now + second)!!.eligible)
        }
    }
}
