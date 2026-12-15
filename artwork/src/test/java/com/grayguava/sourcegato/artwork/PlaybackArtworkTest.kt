package com.grayguava.sourcegato.artwork

import com.grayguava.sourcegato.api.artwork.artworkAt
import org.junit.Assert.assertEquals
import org.junit.Test

class PlaybackArtworkTest {
    @Test fun laterMetadataCannotReplaceThePlayingCover() {
        var preferred: String? = null
        val art = PlaybackArtwork { preferred }
        assertEquals("https://images.test/cover=w1400-h1400", art.choose("one", "https://images.test/cover=w120-h120"))
        preferred = "https://images.test/other"
        assertEquals("https://images.test/cover=w1400-h1400", art.choose("one", "https://images.test/new"))
        art.choose("two", null)
        assertEquals(preferred, art.choose("one", "https://images.test/cover=w120-h120"))
    }

    @Test fun aSharperCoverForTheSameTrackReplacesTheFirstOnce() {
        val art = PlaybackArtwork { null }
        assertEquals("https://images.test/cover=w1400-h1400", art.choose("one", "https://images.test/cover=w120-h120"))
        val apple = "https://is1-ssl.mzstatic.com/image/thumb/Music/x.jpg/100x100bb.jpg"
        assertEquals("https://is1-ssl.mzstatic.com/image/thumb/Music/x.jpg/1400x1400bb.jpg", art.choose("one", "https://images.test/cover=w120-h120", apple))
        // Later metadata still can't move it.
        assertEquals("https://is1-ssl.mzstatic.com/image/thumb/Music/x.jpg/1400x1400bb.jpg", art.choose("one", "https://images.test/new"))
        // A downloaded song keeps the cover saved with it.
        val saved = PlaybackArtwork { "file:/saved-cover.jpg" }
        assertEquals("file:/saved-cover.jpg", saved.choose("one", "https://images.test/cover=w120-h120", apple))
    }

    @Test fun missingCoverAcceptsLaterMetadataForTheSameTrack() {
        val art = PlaybackArtwork { null }
        assertEquals(null, art.choose("late", null))
        assertEquals("https://images.test/cover", art.choose("late", "https://images.test/cover"))
        assertEquals("https://images.test/cover", art.choose("late", "https://images.test/different"))
    }

    @Test fun eachImageHostIsResizedItsOwnWay() {
        assertEquals("https://is1-ssl.mzstatic.com/a.jpg/3000x3000bb.jpg", "https://is1-ssl.mzstatic.com/a.jpg/100x100bb.jpg".artworkAt(4000))
        assertEquals("https://cdn-images.dzcdn.net/images/cover/a/160x160-000000-80-0-0.jpg", "https://cdn-images.dzcdn.net/images/cover/a/1000x1000-000000-80-0-0.jpg".artworkAt(160))
        assertEquals("https://cdn-images.dzcdn.net/images/cover/a/1200x1200-000000-80-0-0.jpg", "https://cdn-images.dzcdn.net/images/cover/a/1000x1000-000000-80-0-0.jpg".artworkAt(2000))
        assertEquals("https://coverartarchive.org/release-group/g/front-250", "https://coverartarchive.org/release-group/g/front-1200".artworkAt(160))
        // A cover the archive has only at 500px isn't asked for at 1200.
        assertEquals("https://coverartarchive.org/release-group/g/front-500", "https://coverartarchive.org/release-group/g/front-500".artworkAt(1200))
    }

    @Test fun switchingTracksWithoutAResolvedCoverNeverShowsTheLastSongsCover() {
        val art = PlaybackArtwork { if (it == "one") "file:/saved-cover.jpg" else null }
        assertEquals("file:/saved-cover.jpg", art.choose("one", null))
        assertEquals("https://images.test/two", art.choose("two", "https://images.test/two"))
    }
}
