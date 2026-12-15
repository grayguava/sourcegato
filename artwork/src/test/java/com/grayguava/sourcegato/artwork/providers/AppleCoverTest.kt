package com.grayguava.sourcegato.artwork.providers

import com.grayguava.sourcegato.api.artwork.CoverRequest
import com.grayguava.sourcegato.net.Http
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import okhttp3.OkHttpClient
import org.junit.Assert.*
import org.junit.Test

class AppleCoverTest {
    private val cover = AppleCover(Http(OkHttpClient()))
    private val wanted = CoverRequest(title = "Uyi Amma", artist = "Madhubanti Bagchi", album = "Azaad", durationMs = 253_000)
    private val entry = """{"kind":"song","trackId":123,"trackName":"Uyi Amma",
        "artistName":"Amit Trivedi, Madhubanti Bagchi & Amitabh Bhattacharya","collectionName":"Azaad (Original Motion Picture Soundtrack) - EP",
        "trackTimeMillis":253833,"releaseDate":"2025-01-04T12:00:00Z","primaryGenreName":"Bollywood",
        "trackExplicitness":"notExplicit","trackNumber":2,"discNumber":1,
        "trackViewUrl":"https://music.apple.com/in/album/azaad/122?i=123"}"""
    private fun candidates(rows: String = entry, request: CoverRequest = wanted) =
        cover.candidates(Json.parseToJsonElement("""{"results":[$rows]}""").jsonObject, request)

    @Test fun rejectsWrongArtistAlbumDurationAndVersion() {
        assertTrue(candidates(request = wanted.copy(artist = "Someone else")).isEmpty())
        assertTrue(candidates(request = wanted.copy(album = "Another album")).isEmpty())
        assertTrue(candidates(request = wanted.copy(durationMs = 270_000)).isEmpty())
        assertTrue(candidates(request = wanted.copy(durationMs = 0)).isEmpty())
        assertTrue(candidates(entry.replace("\"Uyi Amma\"", "\"Uyi Amma (Remix)\"")).isEmpty())
        assertTrue(candidates(entry.replace("\"song\"", "\"music-video\"")).isEmpty())
    }
    @Test fun rejectsUntrustedCatalogLinksAndMalformedRows() {
        assertTrue(candidates(entry.replace("music.apple.com", "music.apple.com.evil.example")).isEmpty())
        assertTrue(candidates(entry.replace("https://", "http://")).isEmpty())
        assertTrue(candidates(entry.replace("253833", "-1")).isEmpty())
        assertTrue(candidates("null,{},$entry").isNotEmpty())
        assertTrue(candidates(entry.replace("\"trackId\":123", "\"trackId\":{}")).isEmpty())
    }
    @Test fun ignoresMalformedOptionalFields() {
        val match = candidates(entry.replace("2025-01-04T12:00:00Z", "bad date").replace("\"trackNumber\":2", "\"trackNumber\":-2")).single()
        assertNull(match.track.releaseDate)
        assertNull(match.track.trackNumber)
    }
    @Test fun cleanAndExplicitCopiesShareTheirAlbumForTheCover() {
        val withArt = entry.replace("\"trackId\":123", "\"trackId\":123,\"collectionId\":122,\"artworkUrl100\":\"https://is1-ssl.mzstatic.com/image/thumb/a/100x100bb.jpg\"")
        val clean = withArt.replace("\"trackId\":123", "\"trackId\":124").replace("\"collectionId\":122", "\"collectionId\":121")
        val response = Json.parseToJsonElement("""{"results":[$withArt,$clean]}""").jsonObject
        val release = cover.selectRelease(response, wanted, "IN")!!
        assertEquals(122L, release.albumId)
        assertEquals("in", release.storefront)
        assertEquals("https://is1-ssl.mzstatic.com/image/thumb/a/100x100bb.jpg", release.artworkUrl)
        // Two different albums with the song on them: no guess.
        val other = clean.replace("Azaad (Original Motion Picture Soundtrack) - EP", "Azaad Deluxe")
        val noAlbum = wanted.copy(album = null)
        assertNull(cover.selectRelease(Json.parseToJsonElement("""{"results":[$withArt,$other]}""").jsonObject, noAlbum))
    }
}
