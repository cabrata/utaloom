package com.utaloom.ui

import com.utaloom.data.Settings
import com.utaloom.data.Song
import com.utaloom.innertube.models.WatchEndpoint.WatchEndpointMusicSupportedConfigs.WatchEndpointMusicConfig.Companion.MUSIC_VIDEO_TYPE_ATV
import com.utaloom.innertube.models.YTItem
import com.utaloom.innertube.models.filterExplicit
import com.utaloom.innertube.models.filterVideoSongs
import com.utaloom.innertube.models.filterYoutubeShorts

fun <T : YTItem> List<T>.filterContent(settings: Settings): List<T> =
    filterExplicit(settings.hideExplicit)
        .filterVideoSongs(settings.hideVideoSongs)
        .filterYoutubeShorts(settings.hideYoutubeShorts)

// YouTube Shorts are SS playlists, never inferred from song duration.
@JvmName("filterSongContent")
fun List<Song>.filterContent(settings: Settings): List<Song> = filterNot {
    (settings.hideExplicit && it.explicit) ||
        (settings.hideVideoSongs && it.musicVideoType != null && it.musicVideoType != MUSIC_VIDEO_TYPE_ATV)
}
