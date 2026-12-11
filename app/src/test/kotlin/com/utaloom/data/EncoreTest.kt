package com.utaloom.data

import org.junit.Assert.*
import org.junit.Test
import java.time.LocalDate

class EncoreTest {
    private val today = LocalDate.of(2026, 12, 12)
    private val alpha = Song("alpha", "Alpha", listOf("Artist One", " artist one ", "Artist Two"))
    private val beta = Song("beta", "Beta", listOf("Artist One"), explicit = true)

    @Test
    fun yearsUseOnlyValidPositiveDatedRecordsNotLifetimeCountsOrGaps() {
        val library = LibraryState(
            playCounts = mapOf(alpha.id to 1000),
            listenedMsBySong = mapOf(alpha.id to 9_000_000),
            listeningByDay = mapOf("2022-12-31" to 60L, "2024-01-01" to 0L, "2027-01-01" to 9L,
                "2026-12-13" to 1L, "2024-02-30" to 1L, "2020-1-01" to 1L, "0000-01-01" to 1L),
            listeningDays = mapOf("2025-01-01" to mapOf(alpha.id to 20L), "2023-01-01" to mapOf(alpha.id to -1L),
                "2021-01-01" to mapOf(" " to 50L), "bad" to mapOf(alpha.id to 1L)),
        )
        assertEquals(listOf(2025, 2022), encoreYears(library, today))
        assertTrue(encoreYears(LibraryState(playCounts = mapOf(alpha.id to 100)), today).isEmpty())
    }

    @Test
    fun yearBoundariesAndLeapDaysStayWithinRecordedCalendarYear() {
        val library = LibraryState(songCatalog = mapOf(alpha.id to alpha), listeningDays = mapOf(
            "2023-12-31" to mapOf(alpha.id to 10L),
            "2024-01-01" to mapOf(alpha.id to 20L),
            "2024-02-29" to mapOf(alpha.id to 30L),
            "2024-12-31" to mapOf(alpha.id to 40L),
            "2025-01-01" to mapOf(alpha.id to 50L),
            "2025-02-29" to mapOf(alpha.id to 90L),
        ))
        val recap = encoreRecap(library, 2024, today = today)
        assertEquals(90L, recap.totalMs)
        assertEquals(90L, recap.tracks.single().listenedMs)
        assertEquals(setOf("2024-01-01", "2024-02-29", "2024-12-31"), recap.days.map { it.date.toString() }.toSet())
        assertEquals(50L, encoreRecap(library, 2025, today = today).totalMs)
    }

    @Test
    fun malformedFutureAndNonpositiveRecordsDoNotContribute() {
        val library = LibraryState(songCatalog = mapOf(alpha.id to alpha),
            listeningByDay = mapOf("invalid" to Long.MAX_VALUE, "2026-12-12" to -10L, "2026-12-13" to 50L),
            listeningDays = mapOf(
                "2026-12-12" to mapOf(alpha.id to 100L, "negative" to -1L, "zero" to 0L, "" to 500L),
                "2026-11-31" to mapOf(alpha.id to 500L),
                "2026-12-13" to mapOf(alpha.id to 500L),
                "2026-12-12T12:00:00" to mapOf(alpha.id to 500L),
            ))
        val recap = encoreRecap(library, 2026, today = today)
        assertEquals(100L, recap.totalMs)
        assertEquals(listOf(alpha.id), recap.tracks.map { it.id })
        assertEquals(1, recap.days.size)
    }

    @Test
    fun dailyTotalsAndDetailedRecordsAreNotDoubleCountedOrBackfilledFromLifetimeData() {
        val library = LibraryState(songCatalog = mapOf(alpha.id to alpha, beta.id to beta),
            listenedMsBySong = mapOf(beta.id to 9_000_000), playCounts = mapOf(beta.id to 999),
            listeningByDay = mapOf("2024-01-01" to 100L, "2024-01-02" to 200L, "2024-01-03" to 10L),
            listeningDays = mapOf("2024-01-01" to mapOf(alpha.id to 40L), "2024-01-03" to mapOf(alpha.id to 30L)))
        val recap = encoreRecap(library, 2024, today = today)
        assertEquals(330L, recap.totalMs)
        assertEquals(70L, recap.rankedMs)
        assertEquals(260L, recap.unrankedMs)
        assertEquals(listOf(alpha.id), recap.tracks.map { it.id })
        assertTrue(encoreSourceNote(recap).contains("daily totals only"))
    }

    @Test
    fun legacyOnlyYearStillHasMeasuredTimeAndDaysButNoTrackOrArtistRanking() {
        val library = LibraryState(liked = listOf(alpha), playCounts = mapOf(alpha.id to 100),
            listenedMsBySong = mapOf(alpha.id to 6_000_000), listeningByDay = mapOf("2024-01-01" to 120_000L))
        val recap = encoreRecap(library, 2024, today = today)
        assertEquals(120_000L, recap.totalMs)
        assertEquals(120_000L, recap.unrankedMs)
        assertTrue(recap.tracks.isEmpty())
        assertTrue(recap.artists.isEmpty())
        assertTrue(encoreSummaryText(recap).contains("Track rankings unavailable"))
    }

    @Test
    fun unknownSongsKeepMeasuredRankWithoutInventedArtistAndCatalogWins() {
        val library = LibraryState(history = listOf(alpha.copy(title = "Old title")), liked = listOf(beta),
            downloadedSongs = mapOf("download" to Song("download", "Downloaded", listOf("Offline Artist"))),
            songCatalog = mapOf(alpha.id to alpha), listeningDays = mapOf("2024-01-01" to mapOf(
                "missing" to 200L, alpha.id to 100L, beta.id to 10L, "download" to 5L)))
        val recap = encoreRecap(library, 2024, today = today)
        assertEquals("missing", recap.tracks.first().id)
        assertNull(recap.tracks.first().song)
        assertEquals("Alpha", recap.tracks.first { it.id == alpha.id }.song?.title)
        assertTrue(recap.artists.none { it.name.contains("Unknown") })
        assertTrue(recap.artists.any { it.name == "Offline Artist" })
    }

    @Test
    fun explicitFilterExcludesUnknownStatusAndLegacyTimeFromEveryMetric() {
        val library = LibraryState(songCatalog = mapOf(alpha.id to alpha, beta.id to beta),
            listeningByDay = mapOf("2024-01-01" to 9_000L, "2024-01-02" to 1_000L),
            listeningDays = mapOf("2024-01-01" to mapOf(alpha.id to 100L, beta.id to 200L, "unknown" to 300L)))
        val recap = encoreRecap(library, 2024, hideExplicit = true, today = today)
        assertEquals(100L, recap.totalMs)
        assertEquals(100L, recap.rankedMs)
        assertEquals(0L, recap.unrankedMs)
        assertEquals(1, recap.days.size)
        assertEquals(listOf(alpha.id), recap.tracks.map { it.id })
        assertEquals(100L, recap.artists.first { it.name == "Artist One" }.listenedMs)
        assertTrue(encoreSourceNote(recap).contains("only known, non-explicit tracks"))
        val excludedOverflow = library.copy(listeningDays = mapOf("2024-01-01" to mapOf(alpha.id to 100L, beta.id to Long.MAX_VALUE, "unknown" to Long.MAX_VALUE)))
        val filtered = encoreRecap(excludedOverflow, 2024, hideExplicit = true, today = today)
        assertFalse(filtered.overflowed)
        assertEquals(100L, filtered.totalMs)
    }

    @Test
    fun creditedArtistsDeduplicateNamesAndOrderingIsDeterministic() {
        val days = linkedMapOf("2024-01-02" to linkedMapOf(beta.id to 100L), "2024-01-01" to linkedMapOf(alpha.id to 100L))
        val catalog = linkedMapOf(beta.id to beta, alpha.id to alpha)
        val first = encoreRecap(LibraryState(listeningDays = days, songCatalog = catalog), 2024, today = today)
        val reversed = encoreRecap(LibraryState(listeningDays = days.entries.reversed().associate { it.key to it.value },
            songCatalog = catalog.entries.reversed().associate { it.key to it.value }), 2024, today = today)
        assertEquals(first, reversed)
        assertEquals(listOf(alpha.id, beta.id), first.tracks.map { it.id })
        assertEquals(200L, first.artists.first { it.name == "Artist One" }.listenedMs)
        assertEquals(100L, first.artists.first { it.name == "Artist Two" }.listenedMs)
        assertEquals(LocalDate.of(2024, 1, 1), first.days.first().date)
        assertEquals(200L, first.totalMs)
    }

    @Test
    fun overflowSaturatesWithoutWrappingAndPreventsMisleadingExport() {
        val library = LibraryState(songCatalog = mapOf(alpha.id to alpha, beta.id to beta), listeningDays = mapOf(
            "2024-01-01" to mapOf(alpha.id to Long.MAX_VALUE, beta.id to 1L),
            "2024-01-02" to mapOf(alpha.id to 20L)))
        val recap = encoreRecap(library, 2024, today = today)
        assertTrue(recap.overflowed)
        assertEquals(Long.MAX_VALUE, recap.totalMs)
        assertEquals(Long.MAX_VALUE, recap.tracks.first().listenedMs)
        assertTrue(recap.days.all { it.listenedMs > 0 })
        assertThrows(IllegalArgumentException::class.java) { encoreSummaryText(recap) }
    }

    @Test
    fun invalidYearIsRejectedAndShortMeasuredDurationsAreNotRoundedToMinutes() {
        assertThrows(IllegalArgumentException::class.java) { encoreRecap(LibraryState(), 0, today = today) }
        assertThrows(IllegalArgumentException::class.java) { encoreRecap(LibraryState(), 2027, today = today) }
        assertEquals("<1 sec", encoreDuration(999))
        assertEquals("59 sec", encoreDuration(59_999))
        assertEquals("1 min 1 sec", encoreDuration(61_000))
        assertEquals("1 h 1 min", encoreDuration(3_660_000))
    }
}
