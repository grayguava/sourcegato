package com.grayguava.sourcegato.local

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class LocalLibraryTest {

    @Test fun rowMapsToTrack() {
        val track = trackFromRow(
            LocalRow(
                id = 42,
                title = "Song",
                artist = "<unknown>",
                album = "Album",
                albumId = 7,
                durationMs = 65_000,
            ),
        )
        assertEquals("local", track.sourceId)
        assertEquals("42", track.nativeId)
        assertEquals("local:42", track.ref)
        assertEquals("Song", track.title)
        assertEquals("Unknown artist", track.artist)
        assertEquals("Album", track.albumName)
        assertNull(track.albumId)
        assertEquals("content://media/external/audio/albumart/7", track.thumbnailUrl)
        assertEquals("1:05", track.durationText)
    }

    @Test fun nullArtistIsUnknownToo() {
        val track = trackFromRow(
            LocalRow(id = 1, title = null, artist = null, album = null, albumId = 0, durationMs = 0),
        )
        assertEquals("Unknown artist", track.artist)
        assertEquals("", track.title)
        assertEquals("0:00", track.durationText)
    }

    @Test fun durationMinutesAreUnbounded() {
        assertEquals("60:00", formatDuration(3_600_000))
        assertEquals("95:04", formatDuration(5_704_000))
    }
}
