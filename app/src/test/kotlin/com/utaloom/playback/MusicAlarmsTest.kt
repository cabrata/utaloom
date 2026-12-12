package com.utaloom.playback

import com.utaloom.data.JsonStore
import com.utaloom.data.LibraryState
import com.utaloom.data.LocalPlaylist
import com.utaloom.data.Settings
import com.utaloom.data.Song
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.file.Files
import java.time.Instant
import java.time.ZoneId

class MusicAlarmsTest {
    private val utc = ZoneId.of("UTC")
    private val alarm = MusicAlarm(id = "morning", hour = 7, minute = 0, playlistId = "local")
    private val clean = Song("clean", "Clean", listOf("Artist"))
    private val explicit = Song("explicit", "Explicit", listOf("Artist"), explicit = true)
    private val second = Song("second", "Second", listOf("Artist"))
    private val library = LibraryState(playlists = listOf(LocalPlaylist("local", "Morning", listOf(clean, explicit, second))))
    private fun at(time: String) = Instant.parse(time)

    @Test
    fun dailyAndSelectedWeekdaysAlwaysUseFutureLocalSlot() {
        assertEquals(at("2026-12-12T07:00:00Z"), nextMusicAlarmOccurrence(alarm, at("2026-12-12T06:59:59Z"), utc)?.toInstant())
        assertEquals(at("2026-12-13T07:00:00Z"), nextMusicAlarmOccurrence(alarm, at("2026-12-12T07:00:00Z"), utc)?.toInstant())
        assertEquals(at("2026-12-14T07:00:00Z"), nextMusicAlarmOccurrence(alarm.copy(days = setOf(1, 3)), at("2026-12-12T06:00:00Z"), utc)?.toInstant())
        assertNull(nextMusicAlarmOccurrence(alarm.copy(enabled = false), at("2026-12-12T06:00:00Z"), utc))
    }

    @Test
    fun dstGapMovesForwardAndOverlapDoesNotCreateSecondDailySlot() {
        val newYork = ZoneId.of("America/New_York")
        val spring = nextMusicAlarmOccurrence(alarm.copy(hour = 2, minute = 30), at("2026-03-08T05:00:00Z"), newYork)!!
        assertEquals(3, spring.hour)
        assertEquals(30, spring.minute)
        assertEquals(at("2026-03-08T07:30:00Z"), spring.toInstant())
        val fallAlarm = alarm.copy(hour = 1, minute = 30)
        assertEquals(at("2026-11-01T05:30:00Z"), nextMusicAlarmOccurrence(fallAlarm, at("2026-11-01T04:00:00Z"), newYork)?.toInstant())
        assertEquals(at("2026-11-02T06:30:00Z"), nextMusicAlarmOccurrence(fallAlarm, at("2026-11-01T05:45:00Z"), newYork)?.toInstant())
    }

    @Test
    fun schedulerConsumesSameSlotOnceAndRejectsRestartCatchUp() {
        val scheduler = MusicAlarmSchedule(listOf(alarm), at("2026-12-12T06:59:59Z"), utc)
        assertEquals(1, scheduler.poll(listOf(alarm), at("2026-12-12T07:00:00Z"), utc).size)
        assertTrue(scheduler.poll(listOf(alarm), at("2026-12-12T07:00:00Z"), utc).isEmpty())
        assertTrue(scheduler.poll(listOf(alarm), at("2026-12-12T07:00:01Z"), utc).isEmpty())
        assertTrue(scheduler.poll(listOf(alarm), at("2026-12-12T06:59:59Z"), utc).isEmpty())
        assertTrue(scheduler.poll(listOf(alarm), at("2026-12-12T07:00:00Z"), utc).isEmpty())
        val restart = MusicAlarmSchedule(listOf(alarm), at("2026-12-12T07:00:01Z"), utc)
        assertTrue(restart.poll(listOf(alarm), at("2026-12-12T07:00:02Z"), utc).isEmpty())
        assertEquals(1, restart.poll(listOf(alarm), at("2026-12-13T07:00:00Z"), utc).size)
    }

    @Test
    fun overdueSleepSlotsAreNotPlayedAndDisablingOrEditingCancelsArmedSlot() {
        val started = at("2026-12-12T06:59:50Z")
        val overdue = MusicAlarmSchedule(listOf(alarm), started, utc)
        assertTrue(overdue.poll(listOf(alarm), at("2026-12-12T07:05:00Z"), utc).isEmpty())
        assertEquals(1, overdue.poll(listOf(alarm), at("2026-12-13T07:00:00Z"), utc).size)
        val disabled = MusicAlarmSchedule(listOf(alarm), started, utc)
        assertTrue(disabled.poll(listOf(alarm.copy(enabled = false)), at("2026-12-12T07:00:00Z"), utc).isEmpty())
        assertTrue(disabled.poll(listOf(alarm), at("2026-12-12T07:00:01Z"), utc).isEmpty())
        val edited = MusicAlarmSchedule(listOf(alarm), started, utc)
        assertTrue(edited.poll(listOf(alarm.copy(playlistId = "changed")), at("2026-12-12T07:00:00Z"), utc).isEmpty())
    }

    @Test
    fun persistedAttemptAndClockRollbackNeverReplayDailySlot() {
        val attempted = alarm.copy(lastTriggeredDate = "2026-12-12")
        assertEquals(at("2026-12-13T07:00:00Z"), nextMusicAlarmOccurrence(attempted, at("2026-12-12T06:00:00Z"), utc)?.toInstant())
        val scheduler = MusicAlarmSchedule(listOf(alarm), at("2026-12-12T06:59:59Z"), utc)
        assertEquals(1, scheduler.poll(listOf(alarm), at("2026-12-12T07:00:00Z"), utc).size)
        assertTrue(scheduler.poll(listOf(attempted), at("2026-12-12T06:59:59Z"), utc).isEmpty())
        assertTrue(scheduler.poll(listOf(attempted), at("2026-12-12T07:00:00Z"), utc).isEmpty())
    }

    @Test
    fun timezoneChangeRearmsFutureSlotWithoutCatchUp() {
        val scheduler = MusicAlarmSchedule(listOf(alarm), at("2026-12-12T06:59:59Z"), utc)
        val tokyo = ZoneId.of("Asia/Tokyo")
        assertTrue(scheduler.poll(listOf(alarm), at("2026-12-12T07:00:00Z"), tokyo).isEmpty())
        assertEquals(1, scheduler.poll(listOf(alarm), at("2026-12-12T22:00:00Z"), tokyo).size)
    }

    @Test
    fun validationRejectsBadTimeDaysDuplicatesAndOverLimitWithoutClamping() {
        for (invalid in listOf(alarm.copy(hour = 24), alarm.copy(minute = -1), alarm.copy(days = setOf(0)), alarm.copy(playlistId = ""), alarm.copy(id = "../alarm"), alarm.copy(lastTriggeredDate = "2026-99-10"))) {
            assertTrue(runCatching { validateMusicAlarm(invalid) }.isFailure)
        }
        assertTrue(runCatching { validateMusicAlarms(listOf(alarm, alarm)) }.isFailure)
        assertTrue(runCatching { validateMusicAlarms(listOf(alarm, alarm.copy(id = "other", days = setOf(2)))) }.isFailure)
        validateMusicAlarms(listOf(alarm.copy(days = setOf(1)), alarm.copy(id = "other", days = setOf(2))))
        validateMusicAlarms(listOf(alarm, alarm.copy(id = "disabled", enabled = false)))
        val maximum = (0 until MAX_MUSIC_ALARMS).map { alarm.copy(id = "alarm-$it", hour = it) }
        validateMusicAlarms(maximum)
        assertTrue(runCatching { validateMusicAlarms(maximum + alarm.copy(id = "excess", hour = 23)) }.isFailure)
    }

    @Test
    fun jsonStorePersistsDedicatedValidatedAlarmListWithoutSecrets() {
        val file = Files.createTempDirectory("utaloom-alarms-test").resolve("alarms.json").toFile()
        val entry = alarm.copy(days = setOf(1, 3, 5), randomSong = true, lastTriggeredDate = "2026-12-11")
        val store = JsonStore(file, { emptyList<MusicAlarm>() }, MusicAlarmListSerializer())
        store.update { listOf(entry) }
        store.flush()
        val restored = JsonStore(file, { emptyList<MusicAlarm>() }, MusicAlarmListSerializer())
        assertEquals(listOf(entry), restored.value)
        val json = file.readText()
        assertFalse(json.contains("cookie"))
        assertFalse(json.contains("token"))
        assertFalse(json.contains("http"))
        val serializer = MusicAlarmListSerializer()
        assertTrue(runCatching { Json.decodeFromString(serializer, "[{\"id\":\"bad\",\"hour\":99,\"playlistId\":\"local\"}]") }.isFailure)
        assertTrue(serializer.loadFailed)
        val invalidFile = Files.createTempDirectory("utaloom-alarms-corrupt-test").resolve("alarms.json").toFile()
        val invalidJson = "[{\"id\":\"bad\",\"hour\":99,\"playlistId\":\"local\"}]"
        invalidFile.writeText(invalidJson)
        val invalidSerializer = MusicAlarmListSerializer()
        val rejected = JsonStore(invalidFile, { emptyList<MusicAlarm>() }, invalidSerializer)
        assertTrue(rejected.value.isEmpty())
        assertTrue(invalidSerializer.loadFailed)
        assertEquals(invalidJson, invalidFile.readText())
        assertTrue(invalidFile.parentFile.listFiles().orEmpty().any { it.name.startsWith("alarms.json.corrupt-") && it.readText() == invalidJson })
    }

    @Test
    fun offlineAndExplicitFiltersNeverSendUnplayableCandidates() {
        val online = musicAlarmQueue(alarm, library, Settings(hideExplicit = true), false) { error("Online selection must not query downloads") }
        assertEquals(listOf("clean", "second"), online.songs.map { it.id })
        val offline = musicAlarmQueue(alarm, library, Settings(offlineMode = true, hideExplicit = true), false) { it == "second" }
        assertEquals(listOf(second), offline.songs)
        assertTrue(runCatching { musicAlarmQueue(alarm, library, Settings(offlineMode = true), false) { false } }.exceptionOrNull()?.message.orEmpty().contains("Download"))
        repeat(20) {
            val random = musicAlarmQueue(alarm.copy(randomSong = true), library, Settings(hideExplicit = true), false)
            assertEquals(setOf("clean", "second"), random.songs.map { it.id }.toSet())
            assertEquals(2, random.songs.size)
        }
    }

    @Test
    fun schedulerStartAndStopAreIdempotentAndDoNotStartAudio() {
        MusicAlarms.stop()
        assertFalse(MusicAlarms.isRunning)
        MusicAlarms.start()
        MusicAlarms.start()
        try { assertTrue(MusicAlarms.isRunning) }
        finally { MusicAlarms.stop(); MusicAlarms.stop() }
        assertFalse(MusicAlarms.isRunning)
    }

    @Test
    fun missingEmptyFilteredAndGuestPlaylistsFailBeforeAnyQueueReplacement() {
        val missing = runCatching { musicAlarmQueue(alarm.copy(playlistId = "missing"), library, Settings(), false) }.exceptionOrNull()
        assertNotNull(missing)
        assertTrue(missing!!.message.orEmpty().contains("Edit this alarm"))
        assertTrue(runCatching { musicAlarmQueue(alarm, library.copy(playlists = listOf(LocalPlaylist("local", "Empty"))), Settings(), false) }.exceptionOrNull()?.message.orEmpty().contains("Add songs"))
        assertTrue(runCatching { musicAlarmQueue(alarm, library.copy(playlists = listOf(LocalPlaylist("local", "Explicit", listOf(explicit)))), Settings(hideExplicit = true), false) }.isFailure)
        assertTrue(runCatching { musicAlarmQueue(alarm, library, Settings(), true) { error("Guest must be rejected first") } }.exceptionOrNull()?.message.orEmpty().contains("Leave the guest room"))
        assertEquals(listOf(clean, explicit, second), library.playlists.single().songs)
    }
}
