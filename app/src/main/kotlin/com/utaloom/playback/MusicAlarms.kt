package com.utaloom.playback

import com.utaloom.data.JsonStore
import com.utaloom.data.LibraryState
import com.utaloom.data.Paths
import com.utaloom.data.Settings
import com.utaloom.data.Song
import com.utaloom.data.Stores
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.serialization.KSerializer
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.encoding.Decoder
import kotlinx.serialization.encoding.Encoder
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZonedDateTime
import java.util.UUID
import kotlin.random.Random

internal const val MAX_MUSIC_ALARMS = 16
internal const val MUSIC_ALARM_LIMITATION = "Utaloom must be running; does not wake a sleeping or powered-off computer."

/** Empty days means daily; otherwise ISO weekdays, Monday = 1 and Sunday = 7. No credentials or URLs. */
@Serializable
internal data class MusicAlarm(
    val id: String = UUID.randomUUID().toString(),
    val enabled: Boolean = true,
    val hour: Int = 7,
    val minute: Int = 0,
    val playlistId: String = "",
    val days: Set<Int> = emptySet(),
    val randomSong: Boolean = false,
    val lastTriggeredDate: String? = null,
)

internal fun validateMusicAlarm(alarm: MusicAlarm) {
    require(alarm.id.matches(Regex("[A-Za-z0-9_-]{1,80}"))) { "Invalid music alarm ID." }
    require(alarm.hour in 0..23 && alarm.minute in 0..59) { "Enter a time from 00:00 to 23:59." }
    require(alarm.playlistId.isNotBlank() && alarm.playlistId.length <= 160 && alarm.playlistId.none { it.isISOControl() }) { "Choose a local playlist." }
    require(alarm.days.all { it in 1..7 }) { "Choose valid days of the week." }
    alarm.lastTriggeredDate?.let { date ->
        require(date.matches(Regex("\\d{4}-\\d{2}-\\d{2}")) && runCatching { LocalDate.parse(date) }.isSuccess) { "Invalid previous alarm date." }
    }
}

internal fun validateMusicAlarms(alarms: List<MusicAlarm>) {
    require(alarms.size <= MAX_MUSIC_ALARMS) { "Remove an alarm before adding another (maximum $MAX_MUSIC_ALARMS)." }
    alarms.forEach(::validateMusicAlarm)
    require(alarms.map { it.id }.distinct().size == alarms.size) { "Duplicate music alarm ID." }
    alarms.forEachIndexed { index, alarm ->
        require(!alarm.enabled || alarms.take(index).none { other ->
            other.enabled && other.hour == alarm.hour && other.minute == alarm.minute &&
                (other.days.isEmpty() || alarm.days.isEmpty() || other.days.any { it in alarm.days })
        }) { "Another enabled alarm uses this time on these days. Choose another time or disable it." }
    }
}

/** Validate persisted JSON too, not just editor input. JsonStore preserves rejected files as .corrupt copies. */
internal class MusicAlarmListSerializer : KSerializer<List<MusicAlarm>> {
    private val delegate = ListSerializer(MusicAlarm.serializer())
    override val descriptor = delegate.descriptor
    var loadFailed = false
        private set

    override fun serialize(encoder: Encoder, value: List<MusicAlarm>) {
        validateMusicAlarms(value)
        delegate.serialize(encoder, value)
    }

    override fun deserialize(decoder: Decoder): List<MusicAlarm> = try {
        delegate.deserialize(decoder).also(::validateMusicAlarms)
    } catch (failure: Exception) {
        loadFailed = true
        throw failure
    }
}

/** Strictly future, in local wall time. Gaps move forward; overlaps use only the earlier offset. */
internal fun nextMusicAlarmOccurrence(alarm: MusicAlarm, after: Instant, zone: ZoneId): ZonedDateTime? {
    validateMusicAlarm(alarm)
    if (!alarm.enabled) return null
    val previous = alarm.lastTriggeredDate?.let(LocalDate::parse)
    val today = after.atZone(zone).toLocalDate()
    val start = if (previous != null && !today.isAfter(previous)) previous.plusDays(1) else today
    for (offset in 0L..7L) {
        val date = start.plusDays(offset)
        if (alarm.days.isNotEmpty() && date.dayOfWeek.value !in alarm.days) continue
        val occurrence = date.atTime(LocalTime.of(alarm.hour, alarm.minute)).atZone(zone)
        // A timezone can skip an entire date. Do not turn that weekday's alarm into another weekday.
        if (occurrence.toLocalDate() == date && occurrence.toInstant().isAfter(after)) return occurrence
    }
    return null
}

internal data class MusicAlarmSlot(val alarm: MusicAlarm, val at: ZonedDateTime)

/** In-memory arming prevents catch-up on restart or edit. Consumption happens before any playback attempt. */
internal class MusicAlarmSchedule(alarms: List<MusicAlarm>, startedAt: Instant, private var zone: ZoneId) {
    private var lastCheck = startedAt
    private val pending = mutableMapOf<String, MusicAlarmSlot>()
    private val consumed = mutableMapOf<Triple<String, Int, Int>, String>()

    init { arm(alarms, startedAt) }

    private fun key(alarm: MusicAlarm) = Triple(alarm.id, alarm.hour, alarm.minute)

    private fun next(alarm: MusicAlarm, after: Instant): ZonedDateTime? {
        val previous = listOfNotNull(alarm.lastTriggeredDate, consumed[key(alarm)]).maxOrNull()
        return nextMusicAlarmOccurrence(alarm.copy(lastTriggeredDate = previous), after, zone)
    }

    private fun arm(alarms: List<MusicAlarm>, after: Instant) {
        pending.clear()
        alarms.forEach { alarm -> next(alarm, after)?.let { pending[alarm.id] = MusicAlarmSlot(alarm, it) } }
    }

    fun poll(alarms: List<MusicAlarm>, now: Instant, currentZone: ZoneId): List<MusicAlarmSlot> {
        if (zone != currentZone || now.isBefore(lastCheck)) {
            zone = currentZone
            arm(alarms, now)
            lastCheck = now
            return emptyList()
        }
        consumed.keys.retainAll(alarms.map(::key).toSet())
        val active = alarms.filter { it.enabled }.associateBy { it.id }
        pending.keys.retainAll(active.keys)
        active.values.forEach { alarm ->
            if (pending[alarm.id]?.alarm != alarm) {
                next(alarm, now)?.let { pending[alarm.id] = MusicAlarmSlot(alarm, it) }
            }
        }
        val due = pending.values.filter { !it.at.toInstant().isAfter(now) }.sortedBy { it.at.toInstant() }
        due.forEach { slot ->
            pending.remove(slot.alarm.id)
            consumed[key(slot.alarm)] = slot.at.toLocalDate().toString()
            next(slot.alarm, now)?.let { pending[slot.alarm.id] = MusicAlarmSlot(slot.alarm, it) }
        }
        lastCheck = now
        // ponytail: 30 seconds tolerates scheduler jitter, not sleep catch-up; use an OS service only if wake support is requested.
        return due.filter { Duration.between(it.at.toInstant(), now) < Duration.ofSeconds(30) }
    }
}

internal data class MusicAlarmQueue(val songs: List<Song>, val title: String)

internal fun musicAlarmQueue(
    alarm: MusicAlarm,
    library: LibraryState,
    settings: Settings,
    remoteControlled: Boolean,
    isDownloaded: (String) -> Boolean = Downloads::isDownloaded,
): MusicAlarmQueue {
    check(!remoteControlled) { "Alarm skipped: Listen Together controls playback. Leave the guest room before the next alarm." }
    val playlist = library.playlists.firstOrNull { it.id == alarm.playlistId }
        ?: error("Alarm playlist is unavailable. Edit this alarm and choose a local playlist.")
    check(playlist.songs.isNotEmpty()) { "Alarm playlist is empty. Add songs to it or edit this alarm." }
    val allowed = playlist.songs.filter { it.id.isNotBlank() && (!settings.hideExplicit || !it.explicit) }.distinctBy { it.id }
    check(allowed.isNotEmpty()) { "No songs in this playlist pass the explicit-content setting. Choose another playlist or change Hide explicit content." }
    val songs = if (settings.offlineMode) allowed.filter { isDownloaded(it.id) } else allowed
    check(songs.isNotEmpty()) { "No downloaded songs are available for this alarm. Download this playlist's songs or turn off offline mode." }
    val first = if (alarm.randomSong) Random.nextInt(songs.size) else 0
    return MusicAlarmQueue(songs.drop(first) + songs.take(first), playlist.name)
}

internal object MusicAlarms {
    private val _error = MutableStateFlow<String?>(null)
    val error = _error.asStateFlow()
    private val serializer = MusicAlarmListSerializer()
    private val store = runCatching {
        JsonStore(Paths.dir.resolve("alarms.json"), { emptyList<MusicAlarm>() }, serializer)
    }.getOrElse {
        _error.value = "Couldn't read music alarms. Check permissions for the Utaloom data folder, then restart. Existing data was kept."
        null
    }
    val state = store?.state ?: MutableStateFlow(emptyList<MusicAlarm>()).asStateFlow()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var job: Job? = null
    private var activeRun: Any? = null
    val isRunning: Boolean @Synchronized get() = job?.isActive == true

    init {
        if (serializer.loadFailed && store != null) _error.value = "Saved music alarms were invalid. A .corrupt copy was kept in the Utaloom data folder. Add your alarms again."
    }

    fun clearError() { _error.value = null }

    @Synchronized
    fun save(alarm: MusicAlarm): String? {
        val saved = state.value.firstOrNull { it.id == alarm.id }
        // Changing time intentionally creates a new slot; other edits must not replay today's alarm.
        val updated = alarm.copy(lastTriggeredDate = saved?.takeIf { it.hour == alarm.hour && it.minute == alarm.minute }?.lastTriggeredDate)
        val alarms = state.value.filterNot { it.id == updated.id } + updated
        return try {
            validateMusicAlarms(alarms)
            if (updated.enabled) {
                val playlist = Stores.library.value.playlists.firstOrNull { it.id == updated.playlistId }
                require(playlist != null) { "Choose an available local playlist before enabling this alarm." }
                require(playlist.songs.isNotEmpty()) { "Add songs to the selected playlist before enabling this alarm." }
            }
            persist(alarms)
        } catch (failure: IllegalArgumentException) { failure.message ?: "Invalid alarm. Check time, days and playlist, then retry." }
    }

    @Synchronized
    fun setEnabled(id: String, enabled: Boolean): String? {
        val alarm = state.value.firstOrNull { it.id == id } ?: return "Alarm no longer exists. Reopen the alarm editor."
        return save(alarm.copy(enabled = enabled))
    }

    @Synchronized
    fun remove(id: String): String? = persist(state.value.filterNot { it.id == id })

    private fun persist(alarms: List<MusicAlarm>): String? {
        val target = store ?: return "Music alarms could not be loaded. Check the Utaloom data folder permissions, then restart."
        val previous = target.value
        return try {
            target.update { alarms }
            target.flush()
            null
        } catch (_: Exception) {
            target.update { previous }
            "Couldn't save music alarms. Check disk space and permissions for the Utaloom data folder, then retry."
        }
    }

    @Synchronized
    fun start() {
        if (job?.isActive == true || store == null) return
        val run = Any()
        activeRun = run
        val schedule = MusicAlarmSchedule(state.value, Instant.now(), ZoneId.systemDefault())
        job = scope.launch {
            while (isActive) {
                synchronized(this@MusicAlarms) {
                    if (activeRun === run) schedule.poll(state.value, Instant.now(), ZoneId.systemDefault()).forEach(::trigger)
                }
                delay(1_000)
            }
        }
    }

    @Synchronized
    fun stop() {
        activeRun = null
        job?.cancel()
        job = null
        runCatching { store?.flush() }.onFailure { _error.value = "Couldn't save music alarms. Check disk space and data folder permissions." }
    }

    private fun trigger(slot: MusicAlarmSlot) {
        val alarm = state.value.firstOrNull { it.id == slot.alarm.id && it == slot.alarm } ?: return
        val marked = alarm.copy(lastTriggeredDate = slot.at.toLocalDate().toString())
        // Persist before side effects so a crash cannot replay an already attempted local-date slot.
        persist(state.value.map { if (it.id == alarm.id) marked else it })?.let { _error.value = it; return }
        try {
            synchronized(Player) {
                val queue = musicAlarmQueue(alarm, Stores.library.value, Stores.settings.value, Player.remoteControlled)
                check(Player.available) { "Alarm skipped: audio playback is unavailable. Check your audio setup, then restart Utaloom." }
                Player.playQueue(queue.songs, title = "Alarm: ${queue.title}")
            }
        } catch (failure: Exception) {
            _error.value = failure.message ?: "Music alarm failed. Check its playlist and audio setup before the next alarm."
        }
    }
}
