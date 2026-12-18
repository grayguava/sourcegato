package com.grayguava.sourcegato.links

import com.grayguava.sourcegato.api.links.ResolvedLink
import com.grayguava.sourcegato.net.Http
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class MusicLinksTest {

    private val links = MusicLinks(Http(OkHttpClient()))
    private val deezer = Deezer(Http(OkHttpClient()))

    @Test fun knowsOtherServicesLinks() {
        assertEquals(
            "https://music.apple.com/us/album/hello/1544494115?i=1544494392",
            links.linkIn("Listen: https://music.apple.com/us/album/hello/1544494115?i=1544494392"),
        )
        assertEquals("https://www.deezer.com/en/track/3135556", links.linkIn("https://www.deezer.com/en/track/3135556"))
        assertEquals("https://music.amazon.co.uk/albums/B0", links.linkIn("https://music.amazon.co.uk/albums/B0"))
        assertNull(links.linkIn("https://music.youtube.com/watch?v=abc"))
        assertNull(links.linkIn("no link here"))
    }

    @Test fun readsUniTunesAnswer() {
        val body = """{"entityUniqueId":"APPLEMUSIC::TRACK::1","entitiesByUniqueId":{"APPLEMUSIC::TRACK::1":{"title":"Hello","artistName":"Adele"}}}"""
        assertEquals(ResolvedLink("Hello", "Adele"), links.parseUniTune(body))
        assertNull(links.parseUniTune("""{"statusCode":404}"""))
    }

    @Test fun readsDeezerSearch() {
        val body = """{"data":[{"id":3135556,"title":"Harder, Better, Faster, Stronger","isrc":"GBDUW0000059","duration":226,"artist":{"name":"Daft Punk"},"album":{"cover_xl":"https://e/x.jpg"}}]}"""
        assertEquals(
            listOf(DeezerTrack(3135556, "Harder, Better, Faster, Stronger", "Daft Punk", 226, "GBDUW0000059", "https://e/x.jpg")),
            deezer.parseSearch(body),
        )
    }
}
