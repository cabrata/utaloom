package com.utaloom.data

import java.time.LocalDate
import java.time.format.DateTimeParseException
import java.util.Locale

data class EncoreTrack(val id: String, val song: Song?, val listenedMs: Long)
data class EncoreArtist(val name: String, val listenedMs: Long)
data class EncoreDay(val date: LocalDate, val listenedMs: Long)
data class EncoreRecap(
    val year: Int,
    val totalMs: Long,
    val rankedMs: Long,
    val unrankedMs: Long,
    val tracks: List<EncoreTrack>,
    val artists: List<EncoreArtist>,
    val days: List<EncoreDay>,
    val hideExplicit: Boolean,
    val overflowed: Boolean,
)

private val encoreDatePattern = Regex("[0-9]{4}-[0-9]{2}-[0-9]{2}")

private fun recordedDate(value: String, today: LocalDate): LocalDate? {
    if (!encoreDatePattern.matches(value)) return null
    val date = try { LocalDate.parse(value) } catch (_: DateTimeParseException) { return null }
    return date.takeIf { it.year >= 1 && it <= today }
}

/** Only years with dated measured time, never years inferred from lifetime counts. */
fun encoreYears(library: LibraryState, today: LocalDate = LocalDate.now()): List<Int> =
    (library.listeningByDay.filterValues { it > 0 }.keys +
        library.listeningDays.filterValues { day -> day.any { (id, ms) -> id.isNotBlank() && ms > 0 } }.keys)
        .mapNotNull { recordedDate(it, today)?.year }.distinct().sortedDescending()

/** Daily totals include newer per-track records too, so take their maximum rather than adding them. */
fun encoreRecap(library: LibraryState, year: Int, hideExplicit: Boolean = false, today: LocalDate = LocalDate.now()): EncoreRecap {
    require(year in 1..today.year) { "Encore year must be a recorded calendar year, not a future year" }
    val catalog = (library.history + library.liked + library.playlists.flatMap { it.songs } +
        library.downloadedSongs.values + library.songCatalog.values).associateBy { it.id }
    var overflowed = false
    fun add(a: Long, b: Long): Long = if (a > Long.MAX_VALUE - b) {
        overflowed = true
        Long.MAX_VALUE
    } else a + b

    val trackMs = mutableMapOf<String, Long>()
    val days = mutableListOf<EncoreDay>()
    var unrankedMs = 0L
    (library.listeningByDay.keys + library.listeningDays.keys).sorted().forEach { key ->
        val date = recordedDate(key, today)?.takeIf { it.year == year } ?: return@forEach
        var detailedMs = 0L
        var visibleMs = 0L
        for ((id, ms) in library.listeningDays[key].orEmpty()) {
            if (id.isBlank() || ms <= 0) continue
            if (!hideExplicit) detailedMs = add(detailedMs, ms)
            val song = catalog[id]
            // Unknown explicit status cannot safely pass Hide explicit.
            if (!hideExplicit || song != null && !song.explicit) {
                trackMs[id] = add(trackMs[id] ?: 0, ms)
                visibleMs = add(visibleMs, ms)
            }
        }
        val dailyMs = library.listeningByDay[key]?.coerceAtLeast(0) ?: 0
        if (!hideExplicit) unrankedMs = add(unrankedMs, (dailyMs - detailedMs).coerceAtLeast(0))
        val total = if (hideExplicit) visibleMs else maxOf(dailyMs, detailedMs)
        if (total > 0) days += EncoreDay(date, total)
    }
    val tracks = trackMs.map { (id, ms) -> EncoreTrack(id, catalog[id], ms) }
        .sortedWith(compareByDescending<EncoreTrack> { it.listenedMs }.thenBy { it.id })
    val artistMs = mutableMapOf<String, Long>()
    val artistNames = mutableMapOf<String, String>()
    tracks.forEach { track ->
        track.song?.artists.orEmpty().map { it.trim() }.filter { it.isNotEmpty() }
            .groupBy { it.lowercase(Locale.ROOT) }.forEach { (key, names) ->
                artistMs[key] = add(artistMs[key] ?: 0, track.listenedMs)
                artistNames[key] = minOf(artistNames[key] ?: names.min(), names.min())
            }
    }
    val artists = artistMs.map { (key, ms) -> EncoreArtist(artistNames.getValue(key), ms) }
        .sortedWith(compareByDescending<EncoreArtist> { it.listenedMs }.thenBy { it.name.lowercase(Locale.ROOT) }.thenBy { it.name })
    val totalMs = days.fold(0L) { sum, day -> add(sum, day.listenedMs) }
    val rankedMs = tracks.fold(0L) { sum, track -> add(sum, track.listenedMs) }
    return EncoreRecap(year, totalMs, rankedMs, unrankedMs, tracks, artists,
        days.sortedWith(compareByDescending<EncoreDay> { it.listenedMs }.thenBy { it.date }), hideExplicit, overflowed)
}

fun encoreDuration(ms: Long): String = when {
    ms <= 0 -> "0 sec"
    ms < 1_000 -> "<1 sec"
    ms < 60_000 -> "${ms / 1_000} sec"
    ms < 3_600_000 -> "${ms / 60_000} min ${ms / 1_000 % 60} sec"
    else -> "${ms / 3_600_000} h ${ms / 60_000 % 60} min"
}

fun encoreSourceNote(recap: EncoreRecap): String = buildString {
    append("Measured active playback on this device, by calendar year. ")
    if (recap.hideExplicit) append("Hide explicit: only known, non-explicit tracks count. Older daily totals and tracks without metadata are omitted. ")
    else if (recap.unrankedMs > 0) append("${encoreDuration(recap.unrankedMs)} has daily totals only and cannot contribute to track or artist rankings. ")
    append("Each credited artist receives a track's full time; artist totals overlap. No lifetime play counts or estimated time are used.")
}

fun encoreSummaryText(recap: EncoreRecap): String {
    require(!recap.overflowed) { "Recorded counters exceed the supported range" }
    return buildString {
        appendLine("Utaloom Encore ${recap.year}")
        appendLine("Measured listening: ${encoreDuration(recap.totalMs)}")
        appendLine("Recorded listening days: ${recap.days.size}")
        appendLine("Tracks with dated listening records: ${recap.tracks.size}")
        appendLine("Top tracks by measured time:")
        recap.tracks.take(5).forEachIndexed { index, track ->
            appendLine("${index + 1}. ${track.song?.title ?: "Unknown song (${track.id})"} (${encoreDuration(track.listenedMs)})")
        }
        if (recap.tracks.isEmpty()) appendLine("Track rankings unavailable: no per-track time recorded for this year.")
        appendLine("Top artists by measured time:")
        recap.artists.take(5).forEachIndexed { index, artist -> appendLine("${index + 1}. ${artist.name} (${encoreDuration(artist.listenedMs)})") }
        if (recap.artists.isEmpty()) appendLine("Artist rankings unavailable: no credited artists in dated track records.")
        recap.days.firstOrNull()?.let { appendLine("Most listened day: ${it.date} (${encoreDuration(it.listenedMs)})") }
        append(encoreSourceNote(recap))
    }
}
