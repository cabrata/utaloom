package com.utaloom.lyrics

import com.utaloom.data.Song
import com.utaloom.shared.LyricLine
import com.utaloom.shared.Lyrics
import org.junit.Assert.*
import org.junit.Test
import java.nio.file.Files
import javax.imageio.ImageIO

class LyricsShareTest {
    private val song = Song("dQw4w9WgXcQ", "Song title", listOf("First artist", "Second artist"))
    private val lyrics = Lyrics("LrcLib", true, listOf(LyricLine(0, "First line"), LyricLine(1000, " "), LyricLine(2000, "Third line")), "First line\n\nThird line")

    @Test
    fun shareKeepsSelectedRealLinesInSongOrderWithMetadataAndValidatedLink() {
        assertEquals("First line\nThird line\n\nSong title - First artist, Second artist\nhttps://music.youtube.com/watch?v=dQw4w9WgXcQ",
            LyricsShare.text(song, lyrics, linkedSetOf(2, 0)))
        for (id in listOf("../unsafe", "short", "dQw4w9WgXcQ&x=1", "https://example.org")) {
            val text = LyricsShare.text(song.copy(id = id), lyrics, setOf(0))
            assertFalse(text.contains("https://"))
            assertFalse(text.contains(id))
        }
    }

    @Test
    fun shareRejectsEmptyBlankOutOfRangeAndTooManySelections() {
        for (selection in listOf(emptySet(), setOf(1), setOf(-1), setOf(3))) {
            assertTrue(runCatching { LyricsShare.text(song, lyrics, selection) }.isFailure)
        }
        val many = lyrics.copy(lines = List(7) { LyricLine(it * 1000L, "Line $it") })
        assertTrue(runCatching { LyricsShare.text(song, many, (0..6).toSet()) }.isFailure)
        assertEquals(6, LyricsShare.selected(many, (0..5).toSet()).size)
    }

    @Test
    fun pngRendersUnicodeWrapsWithoutNetworkAndRoundTripsAtomicReplacement() {
        val unicode = lyrics.copy(lines = listOf(LyricLine(0, "日本語 한글 العربية हिन्दी " + "Long lyric ".repeat(18))))
        val image = LyricsShare.image(song, unicode, setOf(0))
        assertEquals(1080, image.width)
        assertTrue(image.height in 640..4096)
        assertEquals(java.awt.image.BufferedImage.TYPE_INT_RGB, image.type)
        val directory = Files.createTempDirectory("utaloom-lyrics-share").toFile()
        try {
            val file = directory.resolve("lyrics.png")
            file.writeText("old file remains until replacement")
            LyricsShare.writePngAtomically(file, image)
            val decoded = ImageIO.read(file)
            assertEquals(image.width, decoded.width)
            assertEquals(image.height, decoded.height)
            assertEquals(listOf("lyrics.png"), directory.listFiles()!!.map { it.name })
            val destinationDirectory = directory.resolve("keep").apply { mkdir() }
            val keep = destinationDirectory.resolve("keep.txt").apply { writeText("Keep") }
            assertTrue(runCatching { LyricsShare.writePngAtomically(destinationDirectory, image) }.isFailure)
            assertEquals("Keep", keep.readText())
        } finally { directory.deleteRecursively() }
    }

    @Test
    fun oversizedImageFailsInsteadOfSilentlyCuttingSelectedText() {
        val oversized = lyrics.copy(lines = listOf(LyricLine(0, "x".repeat(4_001))))
        assertTrue(runCatching { LyricsShare.image(song, oversized, setOf(0)) }.isFailure)
        assertTrue(LyricsShare.text(song, oversized, setOf(0)).startsWith("x".repeat(4_001)))
    }
}
