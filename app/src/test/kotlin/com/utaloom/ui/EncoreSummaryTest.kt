package com.utaloom.ui

import com.utaloom.data.*
import org.junit.Assert.*
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.time.LocalDate
import javax.imageio.ImageIO

class EncoreSummaryTest {
    @Test
    fun summaryPngUsesFixedReadableCanvasAndDoesNotNeedArtwork() {
        val song = Song("track", "Long title ".repeat(500) + "\uD83C\uDFB5", listOf("Artist"), thumbnail = "https://invalid.example/never-fetched")
        val recap = encoreRecap(LibraryState(songCatalog = mapOf(song.id to song),
            listeningDays = mapOf("2024-01-01" to mapOf(song.id to 120_000L))), 2024, today = LocalDate.of(2026, 12, 12))
        val image = encoreSummaryImage(recap)
        assertEquals(1080, image.width)
        assertEquals(1520, image.height)
        assertEquals(0x4A1F2E, image.getRGB(0, 0) and 0xFFFFFF)
        val bytes = ByteArrayOutputStream()
        assertTrue(ImageIO.write(image, "png", bytes))
        val decoded = ImageIO.read(ByteArrayInputStream(bytes.toByteArray()))
        assertEquals(image.width, decoded.width)
        assertEquals(image.height, decoded.height)
    }

    @Test
    fun dailyOnlyAndFilteredEmptyRecapsProduceHonestSummaryImages() {
        val legacy = encoreRecap(LibraryState(listeningByDay = mapOf("2024-01-01" to 120_000L)), 2024,
            today = LocalDate.of(2026, 12, 12))
        assertTrue(legacy.tracks.isEmpty())
        assertTrue(encoreSummaryText(legacy).contains("rankings unavailable"))
        assertEquals(1080, encoreSummaryImage(legacy).width)
        assertEquals(1520, encoreSummaryImage(legacy.copy(totalMs = 0, hideExplicit = true)).height)
    }
}
