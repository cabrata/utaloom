/**
 * Metrolist Project (C) 2026
 * Licensed under GPL-3.0 | See git history for contributors
 * Ranking cases adapted from Android bf0723a.
 */
package com.utaloom.playback

import com.utaloom.data.LibraryState
import com.utaloom.data.Song
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SongRadioRankingTest {
    private val seed = song("seed", "seed-artist")

    @Test
    fun preservesYouTubeOrderWithoutSignals() {
        val candidates = listOf(song("third"), song("first"), song("second"))
        assertEquals(candidates, rankSongRadio(seed, candidates))
    }

    @Test
    fun boostsSeedArtistWhenPreviousArtistDiffers() {
        val candidates = listOf(song("other", "other-artist"), song("related", "seed-artist"))
        assertEquals(listOf("related", "other"), rankSongRadio(seed, candidates, previous = song("previous", "previous-artist")).ids())
    }

    @Test
    fun boostsFavoriteArtist() {
        val candidates = listOf(song("other", "other-artist"), song("favorite", "favorite-artist"))
        assertEquals(listOf("favorite", "other"), rankSongRadio(seed, candidates, favoriteArtistIds = setOf("favorite-artist")).ids())
    }

    @Test
    fun boostsLikedTrack() {
        val candidates = listOf(song("other"), song("liked"))
        assertEquals(listOf("liked", "other"), rankSongRadio(seed, candidates, likedIds = setOf("liked")).ids())
    }

    @Test
    fun demotesRecentTrackWithoutDroppingIt() {
        val candidates = listOf(song("recent"), song("other"))
        assertEquals(listOf("other", "recent"), rankSongRadio(seed, candidates, recentIds = setOf("recent")).ids())
    }

    @Test
    fun separatesAdjacentArtistsWhenNearbyAlternativeExists() {
        val candidates = listOf(song("first", "shared"), song("second", "shared"), song("other", "different"))
        assertEquals(listOf("first", "other", "second"), rankSongRadio(seed, candidates).ids())
        assertEquals(listOf("other", "first", "second"), rankSongRadio(seed, candidates, previous = song("previous", "shared")).ids())
    }

    @Test
    fun removesSeedAndDuplicateIds() {
        val track = song("track")
        val candidates = listOf(seed.copy(title = "Seed from radio"), track, song("other"), track.copy(title = "Duplicate"))
        assertEquals(listOf("track", "other"), rankSongRadio(seed, candidates).ids())
    }

    @Test
    fun directlyRelatedBeatsLikedFavoriteArtist() {
        val candidates = listOf(song("favorite", "favorite-artist"), song("related", "related-artist"))
        val ranked = rankSongRadio(
            seed, candidates, likedIds = setOf("favorite"), favoriteArtistIds = setOf("favorite-artist"),
            signals = RadioSignals(relatedIds = setOf("related")),
        )
        assertEquals(listOf("related", "favorite"), ranked.ids())
    }

    @Test
    fun frequentRelevantTrackBeatsColdTrackDespiteRecentPlay() {
        val candidates = listOf(song("cold", "seed-artist"), song("frequent", "seed-artist"))
        val ranked = rankSongRadio(seed, candidates, recentIds = setOf("frequent"), signals = RadioSignals(playCounts = mapOf("frequent" to 5)))
        assertEquals(listOf("frequent", "cold"), ranked.ids())
    }

    @Test
    fun boostsCoListenedTrack() {
        val candidates = listOf(song("other", "other-artist"), song("together", "together-artist"))
        assertEquals(listOf("together", "other"), rankSongRadio(seed, candidates, signals = RadioSignals(togetherCounts = mapOf("together" to 3))).ids())
    }

    @Test
    fun demotesSkippedTrackWithoutDroppingIt() {
        val candidates = listOf(song("skipped", "seed-artist"), song("other", "seed-artist"))
        assertEquals(listOf("other", "skipped"), rankSongRadio(seed, candidates, signals = RadioSignals(skippedIds = setOf("skipped"))).ids())
    }

    @Test
    fun boostsSeedAlbumWithDifferentArtist() {
        val candidates = listOf(song("other", "other-artist").copy(albumId = "other-album"), song("album-track", "album-artist").copy(albumId = "album"))
        assertEquals(listOf("album-track", "other"), rankSongRadio(seed.copy(albumId = "album"), candidates).ids())
    }

    @Test
    fun deduplicatesNormalizedTitleAndArtistButKeepsCovers() {
        val candidates = listOf(
            song("original", "artist").copy(title = "Blue Moon"),
            song("cover", "other-artist").copy(title = "Blue Moon"),
            song("duplicate", "artist").copy(title = "  BLUE-MOON!  "),
            seed.copy(id = "seed-version", title = "SEED!"),
        )
        assertEquals(listOf("original", "cover"), rankSongRadio(seed, candidates).ids())
    }

    @Test
    fun recordingKeyFallsBackToArtistNameWithoutInventingMissingMetadata() {
        val first = song("first").copy(title = "Blue Moon", artists = listOf("Artist"))
        val duplicate = first.copy(id = "second", title = "  BLUE-MOON!  ", artists = listOf("ARTIST"))
        assertEquals(first.recordingKey(), duplicate.recordingKey())
        assertEquals(listOf(first), rankSongRadio(seed, listOf(first, duplicate)))
        assertNull(song("unknown").recordingKey())
        assertNull(first.copy(title = "! ").recordingKey())
    }

    @Test
    fun unrelatedPlayCountDoesNotDisplaceFreshDiscovery() {
        val candidates = listOf(song("fresh", "new-artist"), song("frequent", "unrelated-artist"))
        val ranked = rankSongRadio(seed, candidates, signals = RadioSignals(playCounts = mapOf("frequent" to 1000)))
        assertEquals(candidates, ranked)
    }

    @Test
    fun libraryContextUsesListeningTimeLikesAndBoundedRecentHistory() {
        val history = (0..20).map { song("history-$it", "artist-$it") }
        val favorite = song("favorite", "favorite-artist").copy(artistIds = listOf("favorite-artist", "favorite-artist"))
        val library = LibraryState(
            history = history,
            liked = listOf(favorite),
            playCounts = mapOf("favorite" to 9, "ignored" to -1),
            listenedMsBySong = mapOf("favorite" to 9000L) + history.associate { it.id to 1000L },
            songCatalog = mapOf(favorite.id to favorite),
        )
        val context = songRadioContext(seed, library, relatedIds = setOf("related"), skippedIds = setOf("skipped"))
        assertEquals(history.take(20).map { it.id }.toSet(), context.recentIds)
        assertEquals(setOf("favorite"), context.likedIds)
        assertEquals(setOf("favorite-artist", "artist-0", "artist-1", "artist-2", "artist-3"), context.favoriteArtistIds)
        assertEquals(mapOf("favorite" to 9), context.signals.playCounts)
        assertEquals(setOf("related"), context.signals.relatedIds)
        assertEquals(setOf("skipped"), context.signals.skippedIds)
        assertTrue(context.signals.togetherCounts.isEmpty())
    }

    @Test
    fun favoriteArtistListeningTimeSaturatesInsteadOfOverflowing() {
        val first = song("first", "shared")
        val second = song("second", "shared")
        val others = (0..4).map { song("other-$it", "other-artist-$it") }
        val all = listOf(first, second) + others
        val library = LibraryState(
            songCatalog = all.associateBy { it.id },
            listenedMsBySong = mapOf(first.id to Long.MAX_VALUE, second.id to 1L) + others.associate { it.id to 1L },
        )
        assertTrue("shared" in songRadioContext(seed, library).favoriteArtistIds)
    }

    @Test
    fun librarySupplementsOnlyRelevantRepeatedSongsAndOnlyInitially() {
        val familiar = (0..13).map { song("familiar-$it", "seed-artist") }
        val unrelated = song("unrelated", "other-artist")
        val once = song("once", "seed-artist")
        val known = familiar + unrelated + once
        val library = LibraryState(
            liked = listOf(unrelated),
            playCounts = familiar.associate { it.id to 2 } + mapOf("unrelated" to 1000, "once" to 1),
            songCatalog = known.associateBy { it.id },
        )
        assertEquals(familiar.take(12), songRadioContext(seed, library).familiar)
        val candidates = listOf(song("fresh", "new-artist"))
        val initial = rankLibrarySongRadio(seed, candidates, library, initial = true)
        assertEquals(13, initial.size)
        assertTrue("fresh" in initial.ids())
        assertFalse("unrelated" in initial.ids())
        assertEquals(candidates, rankLibrarySongRadio(seed, candidates, library))
    }

    @Test
    fun adapterFiltersExplicitAndSeenRecordingsAcrossPages() {
        val existing = song("existing", "artist").copy(title = "Blue Moon")
        val duplicate = existing.copy(id = "version", title = "BLUE-MOON!")
        val explicit = song("explicit").copy(explicit = true)
        val fresh = song("fresh")
        val candidates = listOf(seed, existing, duplicate, explicit, fresh, fresh)
        val ranked = rankLibrarySongRadio(seed, candidates, LibraryState(), existing = listOf(seed, existing), hideExplicit = true)
        assertEquals(listOf(fresh), ranked)
        assertEquals(listOf(explicit, fresh), rankLibrarySongRadio(seed, candidates, LibraryState(), existing = listOf(existing)))
        assertTrue(rankLibrarySongRadio(seed, candidates, LibraryState(), existing = candidates, hideExplicit = true).isEmpty())
    }

    @Test
    fun adapterUsesRelatedSongsAndLiveSkipSignals() {
        val liked = song("liked", "favorite-artist")
        val related = song("related", "related-artist")
        val library = LibraryState(liked = listOf(liked))
        val initial = rankLibrarySongRadio(seed, listOf(liked), library, related = listOf(related), initial = true)
        assertEquals(listOf(related, liked), initial)
        val skipped = rankLibrarySongRadio(seed, listOf(liked), library, related = listOf(related), skippedIds = setOf("related"), initial = true)
        assertEquals(listOf(liked, related), skipped)
        assertEquals(listOf(liked), rankLibrarySongRadio(seed, listOf(liked), library, related = listOf(related)))
    }

    @Test
    fun adapterUsesQueueTailToSeparateArtistsOnContinuation() {
        val candidates = listOf(song("first", "shared"), song("second", "different"))
        val ranked = rankLibrarySongRadio(seed, candidates, LibraryState(), existing = listOf(song("previous", "shared")))
        assertEquals(listOf("second", "first"), ranked.ids())
    }

    @Test
    fun explicitFilteringPreservesOriginOccurrenceAndOrder() {
        val repeated = song("repeated")
        val explicit = song("explicit").copy(explicit = true)
        val songs = listOf(explicit, repeated, song("middle"), repeated, song("last"))
        assertEquals(songs to 3, filterRadioQueue(songs, 3, hideExplicit = false))
        assertEquals(songs.drop(1) to 2, filterRadioQueue(songs, 3, hideExplicit = true))
        assertEquals(songs.drop(1) to 0, filterRadioQueue(songs, 0, hideExplicit = true))
        assertEquals(listOf(repeated) to 0, filterRadioQueue(listOf(repeated, explicit), 1, hideExplicit = true))
        assertEquals(emptyList<Song>() to 0, filterRadioQueue(listOf(explicit), null, hideExplicit = true))
        assertEquals(emptyList<Song>() to 0, filterRadioQueue(emptyList(), null, hideExplicit = true))
        assertEquals(songs to 4, filterRadioQueue(songs, 99, hideExplicit = false))
    }

    private fun song(id: String, artistId: String? = null) = Song(
        id = id,
        title = id,
        artists = listOfNotNull(artistId),
        artistIds = listOfNotNull(artistId),
        duration = 180,
    )

    private fun List<Song>.ids() = map { it.id }
}
