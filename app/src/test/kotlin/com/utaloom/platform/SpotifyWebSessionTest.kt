package com.utaloom.platform

import org.junit.Assert.*
import org.junit.Test

class SpotifyWebSessionTest {
    private val id = "1234567890ABCDEFGHIJKL"

    @Test fun onlyAcceptWebPlayerPagesAndKnownCollectionIdentifiers() {
        assertEquals("/collection/playlists", spotifyCollectionPath(null))
        assertEquals("/collection/tracks", spotifyCollectionPath("liked"))
        assertEquals("/playlist/$id", spotifyCollectionPath(id))
        assertEquals("/playlist/$id", spotifyWebPath("https://open.spotify.com/intl-id/playlist/$id?test=1"))
        assertNull(spotifyWebPath("https://accounts.spotify.com/login"))
        assertNull(spotifyWebPath("https://open.spotify.com.invalid/playlist/$id"))
        assertNull(spotifyWebPath("http://open.spotify.com/collection/tracks"))
        assertNull(spotifyWebPath("https://name@open.spotify.com/"))
        assertTrue(runCatching { spotifyCollectionPath("../anything") }.isFailure)
    }

    @Test fun mergesWindowedTrackListsAndPreservesRepeatedSongs() {
        val track = SpotifyWebItem(id, "Ghost", "Justin Bieber", "https://i.scdn.co/image/abc123", 153, 4)
        val next = SpotifyWebItem(id.reversed(), "Hold On", "Justin Bieber", "https://outside.invalid/test", 170, 5)
        val page = SpotifyWebRows(false)
        assertTrue(page.append(listOf(track, next)))
        assertFalse(page.append(listOf(next)))
        assertTrue(page.append(listOf(next, track.copy(index = 6))))
        assertEquals(listOf("Ghost", "Hold On", "Ghost"), page.items.map { it.name })
        assertEquals(153, page.items.first().seconds)
        assertEquals(track.image, page.items.first().image)
        assertNull(page.items[1].image)
    }

    @Test fun playlistRowsAreUniqueAndInvalidLabelsAreDiscarded() {
        val playlist = SpotifyWebItem(id, "Favorite songs")
        val page = SpotifyWebRows(true)
        assertTrue(page.append(listOf(playlist, playlist.copy(index = 7))))
        assertFalse(page.append(listOf(playlist.copy(id = "bad"), playlist.copy(id = id.reversed(), name = " "))))
        assertEquals(1, page.items.size)
    }
}
