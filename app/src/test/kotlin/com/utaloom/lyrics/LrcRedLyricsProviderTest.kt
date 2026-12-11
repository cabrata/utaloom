package com.utaloom.lyrics

import com.utaloom.music.lyrics.LrcRedLyricsProvider
import com.utaloom.shared.parseLrc
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import java.io.IOException
import java.net.SocketTimeoutException

class LrcRedLyricsProviderTest {
    private val ttml = """
        <tt xmlns="http://www.w3.org/ns/ttml"><body><div>
          <p begin="1.5s"><span begin="1.5s" end="2s">Hello </span><span begin="2s" end="3s">world</span></p>
        </div></body></tt>
    """.trimIndent()

    private fun hit(
        isrc: String,
        title: String = "Deja Vu",
        artist: String = "Beyonce",
        album: String? = "Album",
        duration: Double? = 200.0,
    ) = """{"isrc":"$isrc","title":"$title","artist":"$artist","album":${album?.let { "\"$it\"" }},"duration":$duration}"""

    @Test
    fun searchMatchesNormalizedMetadataAndRanksAlbumThenDuration() {
        val hits = listOf(
            hit("USAAA0000001", title = "Unrelated"),
            hit("USAAA0000002", artist = "Someone Else"),
            hit("USAAA0000003", duration = 230.0),
            hit("USAAA0000004", title = "Deja Vu Live"),
            hit("USAAA0000005", album = "Other"),
            hit("USAAA0000006", duration = 205.0),
            hit("USAAA0000007", title = "Déjà-Vu", artist = "BEYONCÉ", duration = 201.0),
            hit("USAAA0000007"), // Duplicate ISRC cannot consume another request.
            hit("USAAA0000008", duration = null),
            hit("USAAA0000009", duration = 0.0),
            hit("../invalid"),
        )
        val matches = LrcRedLyricsProvider.candidates("""{"hits":[${hits.joinToString()}],"next":"ignored"}""", "Déjà Vu", "Beyoncé", 200, " ALBUM ")
        assertEquals(listOf("USAAA0000007", "USAAA0000006", "USAAA0000008", "USAAA0000005"), matches)
        assertEquals(listOf("USAAA0000002", "USAAA0000001"), LrcRedLyricsProvider.candidates(
            """{"hits":[${hit("USAAA0000001", duration = null)},${hit("USAAA0000002", duration = 202.0)}]}""",
            "Deja Vu", "Beyonce", 200, null,
        ))
    }

    @Test
    fun timedTtmlConvertsThroughSharedParserWithWordTimes() {
        val lrc = LrcRedLyricsProvider.parseLyrics(ttml)
        assertTrue(lrc.contains("[00:01.50]Hello world"))
        assertTrue(lrc.contains("<Hello:1.5:2.0|world:2.0:3.0>"))
        val lyrics = parseLrc("lrc.red", lrc)
        assertTrue(lyrics.synced)
        assertEquals(1_500L, lyrics.lines.first().timeMs)
        assertEquals(2_000L, lyrics.lines.first().words.first().endMs)
    }

    @Test
    fun malformedOrEmptyResponsesFailWithoutAcceptingUnrelatedText() = runBlocking {
        for (body in listOf("", "not json", "[]", "{}", """{"hits":null}""", """{"hits":[{"isrc":"USAAA0000001"}]}""", """{"hits":[]}""")) {
            var calls = 0
            assertTrue(LrcRedLyricsProvider.getLyrics("Deja Vu", "Beyonce", 200, null) { _, _ -> calls++; body }.isFailure)
            assertEquals(1, calls)
        }
        for (body in listOf("", "not XML", "<tt><body>", "<tt><body><p>Untimed lyric</p></body></tt>", "<tt><body/></tt>",
            "<!DOCTYPE tt [<!ENTITY x 'text'>]><tt><body><p begin='1s'>&x;</p></body></tt>")) {
            assertTrue(runCatching { LrcRedLyricsProvider.parseLyrics(body) }.isFailure)
        }
        var calls = 0
        assertTrue(LrcRedLyricsProvider.getLyrics(" ", "Beyonce", 200, null) { _, _ -> calls++; error("must not fetch") }.isFailure)
        assertEquals(0, calls)
    }

    @Test
    fun candidateFailuresAndTimeoutsRetryAndEmptyLyricsStopAtThree() = runBlocking {
        val paths = mutableListOf<String>()
        val response = """{"hits":[${(1..5).joinToString { hit("USAAA000000$it") }}]}"""
        val result = LrcRedLyricsProvider.getLyrics("Deja Vu", "Beyonce", 200, null) { path, query ->
            if (path == "/search.json") {
                assertEquals("Deja Vu Beyonce", query)
                response
            } else {
                paths += path
                when (paths.size) {
                    1 -> throw SocketTimeoutException("deterministic timeout")
                    2 -> throw IOException("404")
                    else -> ttml
                }
            }
        }
        assertTrue(result.isSuccess)
        assertEquals(listOf("/s/USAAA0000001.ttml", "/s/USAAA0000002.ttml", "/s/USAAA0000003.ttml"), paths)
        paths.clear()
        assertTrue(LrcRedLyricsProvider.getLyrics("Deja Vu", "Beyonce", 200, null) { path, _ ->
            if (path == "/search.json") response else { paths += path; "<tt><body/></tt>" }
        }.isFailure)
        assertEquals(3, paths.size)
        assertTrue(LrcRedLyricsProvider.getLyrics("Deja Vu", "Beyonce", 200, null) { _, _ ->
            throw SocketTimeoutException("search timed out")
        }.exceptionOrNull() is SocketTimeoutException)
    }

    @Test
    fun cancellationEscapesBothSearchAndTtmlRequests() = runBlocking {
        for (cancelSearch in listOf(true, false)) {
            val cancelled = CancellationException("cancelled")
            try {
                LrcRedLyricsProvider.getLyrics("Deja Vu", "Beyonce", 200, null) { path, _ ->
                    if (!cancelSearch && path == "/search.json") """{"hits":[${hit("USAAA0000001")}]}""" else throw cancelled
                }
                fail("Cancellation must escape")
            } catch (e: CancellationException) {
                assertEquals(cancelled.message, e.message)
            }
        }
    }
}
