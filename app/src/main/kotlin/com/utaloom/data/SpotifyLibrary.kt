package com.utaloom.data

import com.utaloom.innertube.YouTube
import com.utaloom.innertube.models.SongItem
import com.utaloom.platform.SpotifyWebSession

internal data class SpotifyRow(val id: String, val name: String, val subtitle: String, val image: String?, val seconds: Int = 0)

/** Canvas and the library share the account selected in Settings. The library uses only rendered pages. */
internal object SpotifyLibrary {
    val connected: Boolean get() = Stores.settings.value.spotifyConnected

    suspend fun load(playlist: String?, onPage: (List<SpotifyRow>) -> Unit) {
        check(!Stores.settings.value.offlineMode && connected)
        SpotifyWebSession.readCollection(playlist) { rows -> if (connected) onPage(rows) }
    }

    suspend fun match(row: SpotifyRow): Song? {
        if (Stores.settings.value.offlineMode) return null
        val hits = YouTube.search("${row.name} ${row.subtitle}", YouTube.SearchFilter.FILTER_SONG)
            .getOrNull()?.items?.filterIsInstance<SongItem>() ?: return null
        val settings = Stores.settings.value
        return bestMatch(hits.filter { (!settings.hideExplicit || !it.explicit) && it.title.contains(row.name, true) },
            row.seconds, row.subtitle)?.toSong()
    }
}
