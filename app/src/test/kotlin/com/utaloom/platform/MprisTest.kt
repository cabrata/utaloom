package com.utaloom.platform

import com.utaloom.data.Song
import com.utaloom.playback.PlayerState
import org.freedesktop.dbus.DBusPath
import org.freedesktop.dbus.types.Variant
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class MprisTest {
    private val track = Song("example-id", "Track", listOf("First", "Second"), album = "Album", duration = 45)

    @Test
    fun coverPrefersLocalUriAndNeverReusesPreviousTracksCover() {
        val remote = "https://i.ytimg.com/vi/example-id/hqdefault.jpg?format=webp"
        val other = "https://i.ytimg.com/vi/next-id/hqdefault.jpg"
        val local = "file:///tmp/example%20album.png"
        val cached = MprisArtwork(remote, local)
        assertEquals(local, mprisArtUrl(remote, cached, offline = false))
        assertEquals(local, mprisArtUrl(remote, cached, offline = true))
        assertEquals(other, mprisArtUrl(other, cached, offline = false))
        assertNull(mprisArtUrl(other, cached, offline = true))
        assertNull(mprisArtUrl("file:///etc/passwd", null, offline = false))
        assertNull(mprisArtUrl("https://someone:secret@example.invalid/cover.jpg", null, offline = false))
        assertNull(mprisArtUrl(null, cached, offline = false))
    }

    @Test
    fun metadataUsesTypedValuesAndClearsArtworkWhenNoTrackRemains() {
        val local = "file:///tmp/cover.png"
        val playing = PlayerState(queue = listOf(track), index = 0, isPlaying = true, positionMs = 320)
        val props = Mpris.playerProps(playing, local)
        val meta = props.getValue("Metadata").value as Map<*, *>
        assertEquals("Playing", props.getValue("PlaybackStatus").value)
        assertEquals(null, props["Position"])
        assertEquals(local, (meta["mpris:artUrl"] as Variant<*>).value)
        assertEquals(45_000_000L, (meta["mpris:length"] as Variant<*>).value)
        assertEquals("as", (meta["xesam:artist"] as Variant<*>).sig)
        assertEquals(track.artists, (meta["xesam:artist"] as Variant<*>).value)
        assertEquals("o", (meta["mpris:trackid"] as Variant<*>).sig)
        val stopped = Mpris.playerProps(PlayerState(), local).getValue("Metadata").value as Map<*, *>
        assertEquals("/org/mpris/MediaPlayer2/TrackList/NoTrack",
            ((stopped["mpris:trackid"] as Variant<*>).value as DBusPath).path)
        assertNull(stopped["mpris:artUrl"])
    }

    @Test
    fun publishesSeekedOnlyForSameTrackDiscontinuities() {
        val playing = PlayerState(queue = listOf(track, track.copy(id = "next")), index = 0,
            isPlaying = true, positionMs = 1_000, positionRevision = 10)
        assertNull(mprisSeeked(playing, playing.copy(positionMs = 1_250)))
        assertEquals(17_000_000L, mprisSeeked(playing, playing.copy(positionMs = 17_000, positionRevision = 11)))
        assertNull(mprisSeeked(playing, playing.copy(index = 1, positionMs = 0, positionRevision = 11)))
        assertNull(mprisSeeked(playing, PlayerState(positionRevision = 11)))
    }
}