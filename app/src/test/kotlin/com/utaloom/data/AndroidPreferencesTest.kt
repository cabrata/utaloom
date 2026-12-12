package com.utaloom.data

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.*
import org.junit.Test

class AndroidPreferencesTest {
    @Test fun newPreferencesAndMeasuredDaysSurviveBackupWithoutCredentials() {
        val song = Song("test-song01", "Song", listOf("Artist"))
        val library = LibraryState(songCatalog = mapOf(song.id to song), listeningDays = mapOf("2026-12-12" to mapOf(song.id to 1234L)), lyricsOffsets = mapOf(song.id to 250L))
        val settings = Settings(appStyle = "glass", darkMode = "black", offlineMode = true, downloadQuality = "LOW", autoDownloadOnLike = true,
            autoRadio = false, autoSkipOnError = false, persistentQueue = false, persistentShuffleAcrossQueues = true,
            rememberShuffleAndRepeat = true, savedShuffle = true, savedRepeatMode = "ALL", preferDolbyAtmos = false,
            audioQuality = "HI_RES", loudnessLevel = "BALANCED",
            playerBackgroundStyle = "gradient", showLyricsPreview = false, sleepTimerStopAfterCurrentSong = true,
            sleepTimerFadeOut = true, authUser = 2, lyricsTranslate = true, lyricsTargetLanguage = "ID", lyricsTranslationKey = "keep-secret")
        val text = Backup.encode(library, settings)
        val restored = Backup.decode(text)
        assertEquals(library.listeningDays, restored.library.listeningDays)
        assertEquals(library.lyricsOffsets, restored.library.lyricsOffsets)
        assertEquals(JsonPrimitive("glass"), restored.settings["appStyle"])
        assertEquals(JsonPrimitive("black"), restored.settings["darkMode"])
        assertEquals(JsonPrimitive(true), restored.settings["offlineMode"])
        assertEquals(JsonPrimitive("LOW"), restored.settings["downloadQuality"])
        assertEquals(JsonPrimitive("HI_RES"), restored.settings["audioQuality"])
        assertEquals(JsonPrimitive("BALANCED"), restored.settings["loudnessLevel"])
        assertEquals(JsonPrimitive(false), restored.settings["preferDolbyAtmos"])
        assertEquals(JsonPrimitive(false), restored.settings["persistentQueue"])
        assertEquals(JsonPrimitive(true), restored.settings["lyricsTranslate"])
        assertEquals(JsonPrimitive("ID"), restored.settings["lyricsTargetLanguage"])
        assertFalse(text.contains("keep-secret"))
        val merged = Backup.merge(restored.library, restored.library.copy(listeningDays = mapOf("2026-12-12" to mapOf(song.id to 500L, "other" to 500L))))
        assertEquals(1234L, merged.listeningDays["2026-12-12"]?.get(song.id))
        assertEquals(500L, merged.listeningDays["2026-12-12"]?.get("other"))
        assertEquals(merged, Backup.merge(merged, merged))
    }

    @Test fun invalidPreferencesAndDailyStatisticsAreRejectedAtBackupBoundary() {
        for (settings in listOf(Settings(appStyle = "unknown"), Settings(downloadQuality = "FLAC"), Settings(loudnessLevel = "bad"))) {
            assertTrue(runCatching { Backup.encode(LibraryState(), settings) }.isFailure)
        }
        for (day in listOf("2026-02-30", "2026-1-2", "invalid")) {
            assertTrue(runCatching { Backup.encode(LibraryState(listeningDays = mapOf(day to mapOf("song" to 1L)))) }.isFailure)
        }
        assertTrue(runCatching { Backup.encode(LibraryState(listeningDays = mapOf("2026-12-12" to mapOf("song" to -1L)))) }.isFailure)
        assertTrue(runCatching { Backup.encode(LibraryState(lyricsOffsets = mapOf("song" to 10000L))) }.isFailure)
        val old = Json.decodeFromString(Settings.serializer(), "{}")
        assertEquals("material", old.appStyle)
        assertFalse(old.offlineMode)
        assertEquals("HIGH", old.downloadQuality)
    }

    @Test fun listeningRecorderPopulatesMeasuredDayAndClearsItWithHistory() {
        val previousLibrary = Stores.library.value
        val previousSettings = Stores.settings.value
        try {
            Stores.library.update { LibraryState() }
            Stores.settings.update { it.copy(pauseHistory = false) }
            val song = Song("record-day1", "Recorded", listOf("Artist"))
            Library.recordListening(song, 1000)
            Library.recordListening(song, 500)
            val day = java.time.LocalDate.now().toString()
            assertEquals(1500L, Stores.library.value.listeningDays[day]?.get(song.id))
            Stores.settings.update { it.copy(pauseHistory = true) }
            Library.recordListening(song, 2000)
            assertEquals(1500L, Stores.library.value.listeningDays[day]?.get(song.id))
            Library.clearListeningHistory()
            assertTrue(Stores.library.value.listeningDays.isEmpty())
        } finally {
            Stores.library.update { previousLibrary }
            Stores.settings.update { previousSettings }
        }
    }
}
