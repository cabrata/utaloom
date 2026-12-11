/**
 * Metrolist Project (C) 2026
 * Licensed under GPL-3.0 | See git history for contributors
 * Adapted from Android bf0723a for desktop Song and LibraryState.
 */
package com.utaloom.playback

import com.utaloom.data.LibraryState
import com.utaloom.data.Song

internal data class RadioSignals(
    val relatedIds: Set<String> = emptySet(),
    val playCounts: Map<String, Int> = emptyMap(),
    val togetherCounts: Map<String, Int> = emptyMap(),
    val skippedIds: Set<String> = emptySet(),
)

internal fun rankSongRadio(
    seed: Song,
    candidates: List<Song>,
    recentIds: Set<String> = emptySet(),
    likedIds: Set<String> = emptySet(),
    favoriteArtistIds: Set<String> = emptySet(),
    previous: Song = seed,
    signals: RadioSignals = RadioSignals(),
): List<Song> {
    val seedArtists = seed.radioArtistIds()
    val seedKey = seed.recordingKey()
    // ponytail: related-track links and co-listens proxy similarity until audio embeddings are available.
    val remaining = candidates.filterNot { it.id == seed.id || (seedKey != null && it.recordingKey() == seedKey) }
        .distinctBy { it.id }
        .mapIndexed { index, song ->
            val artists = song.radioArtistIds()
            val together = signals.togetherCounts[song.id] ?: 0
            val plays = signals.playCounts[song.id] ?: 0
            val similarity = maxOf(
                if (song.id in signals.relatedIds) 30 else 0,
                if (seed.albumId != null && seed.albumId == song.albumId) 28 else 0,
                if (artists.any { it in seedArtists }) 18 else 0,
                together.coerceAtMost(3) * 8,
            )
            val familiarity = if (similarity > 0) plays.coerceAtMost(5) * 3 else 0
            val score = similarity + familiarity - (index / 2).coerceAtMost(12) +
                (if (artists.any { it in favoriteArtistIds }) 3 else 0) +
                (if (song.id in likedIds) 4 else 0) -
                (if (song.id in recentIds) if (plays >= 2 && similarity > 0) 3 else 8 else 0) -
                (if (song.id in signals.skippedIds) 65 else 0)
            Triple(song, artists, score)
        }.sortedByDescending { it.third }.distinctBy { it.first.recordingKey() ?: it.first.id }.toMutableList()

    var previousArtists = previous.radioArtistIds()
    return buildList(remaining.size) {
        while (remaining.isNotEmpty()) {
            val first = remaining.first()
            val alternative = if (first.second.any { it in previousArtists }) {
                remaining.indexOfFirst { (_, artists, score) ->
                    score >= first.third - 8 && artists.isNotEmpty() && artists.none { it in previousArtists }
                }
            } else -1
            val (song, artists) = remaining.removeAt(alternative.coerceAtLeast(0))
            add(song)
            previousArtists = artists
        }
    }
}

private fun Song.radioArtistIds(): Set<String> = artistIds.filterNotNull().toSet()

private val recordingWords = Regex("[^\\p{L}\\p{N}]+")

internal fun Song.recordingKey(): String? {
    val artist = artists.firstOrNull() ?: return null
    val normalized = title.lowercase().replace(recordingWords, " ").trim()
    return normalized.takeIf { it.isNotEmpty() }?.let { "${artistIds.firstOrNull() ?: artist.lowercase()}:$it" }
}

internal data class SongRadioContext(
    val recentIds: Set<String>,
    val likedIds: Set<String>,
    val favoriteArtistIds: Set<String>,
    val familiar: List<Song>,
    val signals: RadioSignals,
)

internal fun songRadioContext(
    seed: Song,
    library: LibraryState,
    relatedIds: Set<String> = emptySet(),
    skippedIds: Set<String> = emptySet(),
): SongRadioContext {
    val known = (library.history + library.liked + library.songCatalog.values).distinctBy { it.id }
    val playCounts = library.playCounts.filterValues { it > 0 }
    val seedArtists = seed.radioArtistIds()
    val artistTime = mutableMapOf<String, Long>()
    known.forEach { song ->
        val time = (library.listenedMsBySong[song.id] ?: 0L).coerceAtLeast(0L)
        if (time > 0) song.radioArtistIds().forEach { artist ->
            val old = artistTime[artist] ?: 0L
            artistTime[artist] = old + time.coerceAtMost(Long.MAX_VALUE - old)
        }
    }
    // ponytail: timestamp-free, deduplicated history uses last 20 songs and lifetime counts; dated events enable 24h/45d windows and co-listens.
    return SongRadioContext(
        recentIds = library.history.take(20).mapTo(mutableSetOf()) { it.id },
        likedIds = library.liked.mapTo(mutableSetOf()) { it.id },
        favoriteArtistIds = artistTime.entries.sortedByDescending { it.value }.take(5).mapTo(mutableSetOf()) { it.key },
        familiar = known.filter { (playCounts[it.id] ?: 0) >= 2 && it.radioArtistIds().any { artist -> artist in seedArtists } }
            .sortedByDescending { playCounts[it.id] }.take(12),
        signals = RadioSignals(relatedIds = relatedIds, playCounts = playCounts, skippedIds = skippedIds),
    )
}

/** Keep YouTube's selected occurrence when explicit filtering shifts its index. */
internal fun filterRadioQueue(
    songs: List<Song>,
    currentIndex: Int?,
    hideExplicit: Boolean,
): Pair<List<Song>, Int> {
    if (songs.isEmpty()) return emptyList<Song>() to 0
    val origin = (currentIndex ?: 0).coerceIn(songs.indices)
    val allowed = songs.withIndex().filterNot { hideExplicit && it.value.explicit }
    val index = allowed.indexOfFirst { it.index >= origin }.takeIf { it >= 0 } ?: allowed.lastIndex.coerceAtLeast(0)
    return allowed.map { it.value } to index
}

/** Existing includes queued and previously offered songs, even if removed from the queue. */
internal fun rankLibrarySongRadio(
    seed: Song,
    candidates: List<Song>,
    library: LibraryState,
    existing: Collection<Song> = emptyList(),
    related: List<Song> = emptyList(),
    relatedIds: Set<String> = emptySet(),
    skippedIds: Set<String> = emptySet(),
    hideExplicit: Boolean = false,
    initial: Boolean = false,
    previous: Song = existing.lastOrNull() ?: seed,
): List<Song> {
    val relatedSongs = related.take(30)
    val context = songRadioContext(seed, library, relatedIds + relatedSongs.map { it.id }, skippedIds)
    val seenIds = existing.mapTo(mutableSetOf()) { it.id }
    val seenRecordings = existing.mapNotNullTo(mutableSetOf()) { it.recordingKey() }
    val supplemental = if (initial) relatedSongs + context.familiar else emptyList()
    val unseen = (candidates + supplemental).filterNot {
        (hideExplicit && it.explicit) || it.id in seenIds || it.recordingKey() in seenRecordings
    }
    return rankSongRadio(
        seed, unseen, context.recentIds, context.likedIds, context.favoriteArtistIds, previous, context.signals,
    )
}
