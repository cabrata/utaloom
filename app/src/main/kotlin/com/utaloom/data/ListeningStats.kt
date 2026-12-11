package com.utaloom.data

import java.util.Locale

data class SongListeningStat(val song: Song, val plays: Long, val listenedMs: Long)
data class ArtistListeningStat(val name: String, val plays: Long, val listenedMs: Long)
data class AggregatedListeningStats(val totalMs: Long, val plays: Long, val songs: List<SongListeningStat>, val artists: List<ArtistListeningStat>)

private fun sumTimes(values: Iterable<Long>): Long = values.fold(0L) { a, b ->
    val positive = b.coerceAtLeast(0)
    if (a > Long.MAX_VALUE - positive) Long.MAX_VALUE else a + positive
}

fun listeningStats(library: LibraryState, byTime: Boolean = true): AggregatedListeningStats {
    val catalog = (library.history + library.liked + library.playlists.flatMap { it.songs } + library.downloadedSongs.values + library.songCatalog.values).associateBy { it.id }
    val songs = (library.playCounts.keys + library.listenedMsBySong.keys).map { id ->
        SongListeningStat(catalog[id] ?: Song(id, "Unknown song ($id)", emptyList()), (library.playCounts[id] ?: 0).toLong().coerceAtLeast(0), (library.listenedMsBySong[id] ?: 0).coerceAtLeast(0))
    }.filter { it.plays > 0 || it.listenedMs > 0 }.sortedWith(
        compareByDescending<SongListeningStat> { if (byTime) it.listenedMs else it.plays }.thenByDescending { if (byTime) it.plays else it.listenedMs }.thenBy { it.song.title.lowercase(Locale.ROOT) },
    )
    val artistSongs = mutableMapOf<String, MutableList<SongListeningStat>>()
    songs.forEach { stat -> stat.song.artists.filter { it.isNotBlank() }.distinctBy { it.trim().lowercase(Locale.ROOT) }.forEach { name ->
        artistSongs.getOrPut(name.trim().lowercase(Locale.ROOT)) { mutableListOf() }.add(stat)
    } }
    val artists = artistSongs.map { (key, tracks) ->
        ArtistListeningStat(tracks.first().song.artists.first { it.trim().lowercase(Locale.ROOT) == key }.trim(), sumTimes(tracks.map { it.plays }), sumTimes(tracks.map { it.listenedMs }))
    }.sortedWith(compareByDescending<ArtistListeningStat> { if (byTime) it.listenedMs else it.plays }.thenByDescending { if (byTime) it.plays else it.listenedMs }.thenBy { it.name.lowercase(Locale.ROOT) })
    return AggregatedListeningStats(sumTimes(library.listenedMsBySong.values), sumTimes(library.playCounts.values.map { it.toLong() }), songs, artists)
}

// Player owns the sole monotonic listening clock; this file only aggregates saved measurements.
