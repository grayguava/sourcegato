package com.grayguava.sourcegato.songinfo

import com.grayguava.sourcegato.api.metadata.SongInfoQuery
import com.grayguava.sourcegato.net.Http
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class AppleSongInfoTest {
    private val apple = AppleSongInfo(Http(OkHttpClient()))
    private val song = SongInfoQuery(videoId = "video", title = "Uyi Amma", artist = "Madhubanti Bagchi", albumName = "Azaad")
    private val entry = """{"kind":"song","trackId":123,"trackName":"Uyi Amma",
        "artistName":"Amit Trivedi, Madhubanti Bagchi & Amitabh Bhattacharya","collectionName":"Azaad (Original Motion Picture Soundtrack) - EP",
        "trackTimeMillis":253833,"releaseDate":"2025-01-04T12:00:00Z","primaryGenreName":"Bollywood",
        "trackExplicitness":"notExplicit","trackNumber":2,"discNumber":1,
        "trackViewUrl":"https://music.apple.com/in/album/azaad/122?i=123"}"""
    private fun select(rows: String = entry, wanted: SongInfoQuery = song, duration: Long = 253000) =
        apple.select(Json.parseToJsonElement("""{"results":[$rows]}""").jsonObject, wanted.copy(durationMs = duration))

    @Test fun matchesCatalogWithoutInventingAudioQualityOrIsrc() {
        val match = select()!!
        assertEquals("Bollywood", match.genre)
        assertEquals("2025-01-04", match.releaseDate)
        assertEquals(2, match.trackNumber)
    }
    @Test fun rejectsWrongArtistAlbumDurationAndVersion() {
        assertNull(select(wanted = song.copy(artist = "Someone else")))
        assertNull(select(wanted = song.copy(albumName = "Another album")))
        assertNull(select(duration = 270000))
        assertNull(select(duration = 0))
        assertNull(select(entry.replace("\"Uyi Amma\"", "\"Uyi Amma (Remix)\"")))
        assertNull(select(entry.replace("\"song\"", "\"music-video\"")))
    }
    @Test fun rejectsAmbiguityButAcceptsRepeatedSameId() {
        assertNull(select("$entry," + entry.replace("\"trackId\":123", "\"trackId\":124")))
        assertNotNull(select("$entry,$entry"))
    }
    @Test fun rejectsUntrustedCatalogLinksAndMalformedRows() {
        assertNull(select(entry.replace("music.apple.com", "music.apple.com.evil.example")))
        assertNull(select(entry.replace("https://", "http://")))
        assertNull(select(entry.replace("253833", "-1")))
        assertNotNull(select("null,{},$entry"))
        assertNull(select(entry.replace("\"trackId\":123", "\"trackId\":{}")))
    }
    @Test fun ignoresMalformedOptionalFields() {
        val match = select(entry.replace("2025-01-04T12:00:00Z", "bad date").replace("\"trackNumber\":2", "\"trackNumber\":-2"))!!
        assertNull(match.releaseDate)
        assertNull(match.trackNumber)
    }
    @Test fun cleanAndExplicitCopiesShareTheirAlbumForTheCover() {
        val withArt = entry.replace("\"trackId\":123", "\"trackId\":123,\"collectionId\":122,\"artworkUrl100\":\"https://is1-ssl.mzstatic.com/image/thumb/a/100x100bb.jpg\"")
        val clean = withArt.replace("\"trackId\":123", "\"trackId\":124").replace("\"collectionId\":122", "\"collectionId\":121")
        val response = Json.parseToJsonElement("""{"results":[$withArt,$clean]}""").jsonObject
        assertNull(apple.select(response, song.copy(durationMs = 253000)))
        val release = apple.selectRelease(response, song.copy(durationMs = 253000), "IN")!!
        assertEquals(122L, release.albumId)
        assertEquals("in", release.storefront)
        assertEquals("https://is1-ssl.mzstatic.com/image/thumb/a/100x100bb.jpg", release.artworkUrl)
        // Two different albums with the song on them: no guess.
        val other = clean.replace("Azaad (Original Motion Picture Soundtrack) - EP", "Azaad Deluxe")
        val noAlbum = song.copy(albumName = null, durationMs = 253000)
        assertNull(apple.selectRelease(Json.parseToJsonElement("""{"results":[$withArt,$other]}""").jsonObject, noAlbum))
    }
}
