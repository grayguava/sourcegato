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

    @Test fun parsesAppleLinks() {
        assertEquals(
            AppleLink("us", "1544494392", "hello"),
            links.parseAppleLink("https://music.apple.com/us/album/hello/1544494115?i=1544494392"),
        )
        assertEquals(
            AppleLink("in", "12345", "jaiye-sajana"),
            links.parseAppleLink("https://music.apple.com/in/song/jaiye-sajana/12345"),
        )
        assertEquals(
            AppleLink("us", "999", "hello"),
            links.parseAppleLink("https://music.apple.com/song/hello?i=999"),
        )
        assertNull(links.parseAppleLink("https://music.youtube.com/watch?v=abc"))
    }

    @Test fun readsAppleLookup() {
        val body = """{"results":[{"kind":"collection","trackName":"Hello"},{"kind":"song","trackName":"Hello","artistName":"Adele"}]}"""
        assertEquals(ResolvedLink("Hello", "Adele"), links.parseAppleLookup(body))
        assertNull(links.parseAppleLookup("""{"results":[{"kind":"song","trackName":"Hello"}]}"""))
    }

    @Test fun readsOgTitle() {
        assertEquals(
            ResolvedLink("Jaiye Sajana", "Shashwat Sachdev, Jasmine Sandlas & Satinder Sartaaj"),
            links.parseOgTitle(
                """<meta property="og:title" content="Jaiye Sajana by Shashwat Sachdev, Jasmine Sandlas &amp; Satinder Sartaaj on Apple Music">""",
            ),
        )
        // Artist names containing "by" split on the last one.
        assertEquals(
            ResolvedLink("Stand by Me", "Ben E. King"),
            links.parseOgTitle("""<meta property="og:title" content="Stand by Me by Ben E. King on Apple Music">"""),
        )
        // Missing suffix still parses.
        assertEquals(
            ResolvedLink("Hello", "Adele"),
            links.parseOgTitle("""<meta content="Hello by Adele" property="og:title">"""),
        )
        // Entities unescape.
        assertEquals(
            ResolvedLink("Don't Stop", "Journey \"Live\""),
            links.parseOgTitle("""<meta property="og:title" content="Don&#39;t Stop by Journey &quot;Live&quot; on Apple Music">"""),
        )
        assertNull(links.parseOgTitle("<html><head><title>Nothing</title></head></html>"))
    }

    @Test fun slugSearchNeedsExactNormalizedMatch() {
        val body = """{"results":[{"trackName":"Hello (Live)","artistName":"Adele"},{"trackName":"Hello!","artistName":"Adele"}]}"""
        assertEquals(ResolvedLink("Hello!", "Adele"), links.parseSlugSearch(body, "hello"))
        assertNull(links.parseSlugSearch(body, "goodbye"))
        assertNull(links.parseSlugSearch(body, "hello-live-version"))
    }
}
