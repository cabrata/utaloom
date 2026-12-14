package com.utaloom.lyrics

import com.utaloom.data.Settings
import com.utaloom.data.Song
import com.utaloom.shared.LyricLine
import com.utaloom.shared.LyricWord
import com.utaloom.shared.Lyrics
import com.utaloom.shared.plainLyrics
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancel
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.Assert.*
import org.junit.Test
import java.nio.file.Files

class LyricsRepositoryTest {
    @Test
    fun memoryCacheEvictsLeastRecentlyUsedSongs() {
        val cache = lyricMemoryCache<Int, String>()
        repeat(32) { cache[it] = "Song $it" }
        assertEquals("Song 0", cache[0])
        cache[32] = "New song"
        assertEquals(32, cache.size)
        assertNull(cache[1])
        assertEquals("Song 0", cache[0])
    }

    @Test
    fun cancellingAWaiterDoesNotDetachAnActiveLyricsRequest() = runBlocking {
        val id = "pending-${System.nanoTime()}"
        val providers = listOf("test")
        val release = CompletableDeferred<Unit>()
        val expected = plainLyrics("test", "One lookup")
        val loading = async(start = CoroutineStart.UNDISPATCHED) {
            LyricsRepository.cached(id, providers) { release.await(); expected }
        }
        fun joinLookup() = async(start = CoroutineStart.UNDISPATCHED) {
            LyricsRepository.cached(id, providers) { error("Concurrent duplicate lookup") }
        }
        try {
            joinLookup().cancelAndJoin()
            val waiting = joinLookup()
            release.complete(Unit)
            assertEquals(expected, loading.await())
            assertEquals(expected, waiting.await())
        } finally {
            release.complete(Unit)
            LyricsRepository.invalidate(id)
        }
    }

    @Test
    fun invalidateKeepsVoidJvmApi() {
        assertEquals(Void.TYPE, LyricsRepository::class.java.getMethod("invalidate", String::class.java).returnType)
    }

    @Test
    fun defaultStartsWithLrcRedAndSavedCustomOrderStaysFirst() {
        assertEquals("lrc.red", LyricsRepository.providers.first())
        assertEquals("lrc.red", Settings().lyricsProviders.first())
        val settings = Settings(lyricsOrder = listOf("KuGou", "LrcLib"), lyricsDisabled = setOf("lrc.red"))
        assertEquals(listOf("KuGou", "LrcLib"), settings.lyricsProviderOrder.take(2))
        assertFalse("lrc.red" in settings.lyricsProviders)
        assertEquals(1, settings.lyricsProviderOrder.count { it == "lrc.red" })
    }

    @Test
    fun failuresAndProviderTimeoutsFallBackButCancellationEscapes() = runBlocking {
        val paths = mutableListOf<String>()
        val expected = plainLyrics("test", "Found")
        val result = LyricsRepository.firstAvailable(listOf("error", "timeout", "empty", "hit", "unused"), timeoutMillis = 50) {
            paths += it
            when (it) {
                "error" -> error("provider unavailable")
                "timeout" -> awaitCancellation()
                "empty" -> null
                else -> expected
            }
        }
        assertEquals(expected, result)
        assertEquals(listOf("error", "timeout", "empty", "hit"), paths)
        val cancelled = CancellationException("external cancellation")
        paths.clear()
        try {
            LyricsRepository.firstAvailable(listOf("cancelled", "unused")) { paths += it; throw cancelled }
            fail("Cancellation must escape")
        } catch (e: CancellationException) {
            assertEquals(cancelled.message, e.message)
            assertEquals(listOf("cancelled"), paths)
        }
        assertNull(withTimeoutOrNull(50) {
            LyricsRepository.firstAvailable(listOf("slow", "unused")) { awaitCancellation() }
            error("Outer timeout swallowed")
        })
        try {
            LyricsRepository.lrc("test", Result.failure(cancelled))
            fail("Cancellation inside provider Result must escape")
        } catch (e: CancellationException) {
            assertEquals(cancelled.message, e.message)
        }
    }

    @Test
    fun legacyProviderSwallowingCancellationCannotCacheResultOrContinueFallback() = runBlocking {
        val paths = mutableListOf<String>()
        try {
            LyricsRepository.firstAvailable(listOf("legacy", "unused")) {
                paths += it
                currentCoroutineContext().cancel(CancellationException("cancel legacy child"))
                plainLyrics("legacy", "Must not cache")
            }
            fail("Cancelled provider result must escape")
        } catch (_: CancellationException) {
            assertEquals(listOf("legacy"), paths)
        }
    }

    @Test
    fun lrclibCancellationEscapesAndMalformedResponseStillAllowsQueryFallback() = runBlocking {
        val song = Song("lrclib-test", "Title (Official Video)", listOf("Artist"), duration = 200)
        val cancelled = CancellationException("cancel search")
        var calls = 0
        try {
            LyricsRepository.lrclib(song) { calls++; throw cancelled }
            fail("Cancellation must escape lrclib")
        } catch (e: CancellationException) {
            assertEquals(cancelled.message, e.message)
        }
        assertEquals(1, calls)
        calls = 0
        val result = LyricsRepository.lrclib(song) { params ->
            calls++
            if (calls == 1) {
                assertEquals(listOf("track_name" to "Title", "artist_name" to "Artist"), params)
                "malformed"
            } else {
                assertEquals(listOf("q" to "Artist Title"), params)
                """[{"duration":200.0,"plainLyrics":"Plain fallback","syncedLyrics":" "}]"""
            }
        }
        assertEquals("Plain fallback", result?.plain)
        assertEquals(2, calls)
    }

    @Test
    fun cacheDeduplicatesMissesExpiresThemAndSeparatesProviderLists() = runBlocking {
        val id = "lyrics-test-${System.nanoTime()}"
        var now = 0L
        var calls = 0
        try {
            repeat(2) { assertNull(LyricsRepository.cached(id, listOf("test"), clock = { now }) { calls++; null }) }
            assertEquals(1, calls)
            now = 60_000_000_000L
            val expected = plainLyrics("test", "retry found lyrics")
            assertEquals(expected, LyricsRepository.cached(id, listOf("test"), clock = { now }) { calls++; expected })
            assertEquals(2, calls)
            assertNull(LyricsRepository.cached(id, listOf("other"), clock = { now }) { calls++; null })
            assertEquals(3, calls)
            val ready = CompletableDeferred<Unit>()
            val release = CompletableDeferred<Unit>()
            val loads = List(4) {
                async(Dispatchers.Default) {
                    LyricsRepository.cached(id, listOf("concurrent")) {
                        synchronized(ready) { calls++ }
                        ready.complete(Unit)
                        release.await()
                        expected
                    }
                }
            }
            ready.await()
            release.complete(Unit)
            assertTrue(loads.awaitAll().all { it == expected })
            assertEquals(4, calls)
        } finally {
            LyricsRepository.invalidate(id)
        }
    }

    @Test
    fun retryDuringInFlightLoadCannotRestoreStaleCache() = runBlocking {
        val id = "lyrics-invalidate-${System.nanoTime()}"
        val ready = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        try {
            val old = async {
                LyricsRepository.cached(id, listOf("test")) {
                    ready.complete(Unit)
                    release.await()
                    plainLyrics("test", "Old")
                }
            }
            ready.await()
            LyricsRepository.invalidate(id)
            val expected = plainLyrics("test", "New")
            assertEquals(expected, LyricsRepository.cached(id, listOf("test")) { expected })
            release.complete(Unit)
            old.await()
            assertEquals(expected, LyricsRepository.cached(id, listOf("test")) { error("Stale cache was restored") })
        } finally {
            release.complete(Unit)
            LyricsRepository.invalidate(id)
        }
    }

    @Test
    fun offlineNeverCallsLoaderOrCachesAMissAndCanReadExistingMemory() = runBlocking {
        val id = "lyrics-offline-${System.nanoTime()}"
        val source = listOf("LrcLib")
        try {
            assertNull(LyricsRepository.cached(id, source, offlineMode = true) { error("Offline must not load") })
            val lyrics = plainLyrics("LrcLib", "Available")
            assertEquals(lyrics, LyricsRepository.cached(id, source) { lyrics })
            assertEquals(lyrics, LyricsRepository.cached(id, source, offlineMode = true) { error("Cached must not load") })
            assertNull(LyricsRepository.cached(id, listOf("KuGou"), offlineMode = true) { error("Disabled source must not leak") })
            assertNull(LyricsRepository.get(Song("offline-unknown", "Title", listOf("Artist")), LyricsRepository.providers, offlineMode = true))
        } finally {
            LyricsRepository.invalidate(id)
        }
    }

    @Test
    fun diskCacheSurvivesReopenMatchesExactProviderOrderAndValidatesSource() {
        val directory = Files.createTempDirectory("utaloom-lyrics-cache-test").toFile()
        val file = directory.resolve("lyrics-cache.json")
        val cache = LyricsDiskCache(file)
        val providers = listOf("lrc.red", "LrcLib")
        val lyrics = Lyrics("lrc.red", true, listOf(LyricLine(1500, "Hello", listOf(LyricWord("Hello", 1500, 2000)), agent = "v1")), "Hello")
        // A traversal-shaped ID is safe as an opaque JSON key, never part of the file path.
        cache.put("../song", providers, lyrics)
        assertEquals(lyrics, LyricsDiskCache(file).get("../song", providers))
        assertNull(cache.get("../song", providers.reversed()))
        assertNull(cache.get("../song", listOf("LrcLib")))
        cache.put("wrong-source", listOf("KuGou"), lyrics)
        assertNull(cache.get("wrong-source", listOf("KuGou")))
        cache.put("invalid-time", providers, lyrics.copy(lines = listOf(LyricLine(-1, "Bad"))))
        assertNull(cache.get("invalid-time", providers))
        assertFalse(LyricsDiskCache.validKey("control\n", providers))
        assertFalse(LyricsDiskCache.validKey("song", listOf("unknown")))
        assertFalse(LyricsDiskCache.validKey("song", providers + providers))
        assertTrue(file.isFile)
        assertTrue(file.readText().contains("../song"))
        cache.invalidate("../song")
        assertNull(LyricsDiskCache(file).get("../song", providers))
    }

    @Test
    fun corruptDiskCacheIsPreservedAndTreatedAsMiss() {
        val directory = Files.createTempDirectory("utaloom-lyrics-cache-corrupt").toFile()
        val file = directory.resolve("lyrics-cache.json")
        file.writeText("{truncated")
        assertNull(LyricsDiskCache(file).get("song", listOf("LrcLib")))
        assertEquals("{truncated", file.readText())
        assertEquals("{truncated", directory.listFiles()!!.single { ".corrupt-" in it.name }.readText())
    }
}
