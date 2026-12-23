package com.grayguava.sourcegato.links

import com.grayguava.sourcegato.api.links.ImportedTrack
import com.grayguava.sourcegato.net.Http
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SpotifyTest {

    private val spotify = Spotify(Http(OkHttpClient()))

    @Test fun extractsPlaylistIds() {
        assertEquals(
            "37i9dQZEVXbMXbN3EUUhlg",
            Spotify.extractPlaylistId("37i9dQZEVXbMXbN3EUUhlg"),
        )
        assertEquals(
            "37i9dQZEVXbMXbN3EUUhlg",
            Spotify.extractPlaylistId("https://open.spotify.com/playlist/37i9dQZEVXbMXbN3EUUhlg?si=abc"),
        )
        assertEquals(
            "37i9dQZEVXbMXbN3EUUhlg",
            Spotify.extractPlaylistId("https://open.spotify.com/intl-en/playlist/37i9dQZEVXbMXbN3EUUhlg"),
        )
        assertEquals(
            "37i9dQZEVXbMXbN3EUUhlg",
            Spotify.extractPlaylistId("spotify:playlist:37i9dQZEVXbMXbN3EUUhlg"),
        )
        assertNull(Spotify.extractPlaylistId("https://music.youtube.com/playlist/37i9dQZEVXbMXbN3EUUhlg"))
        assertNull(Spotify.extractPlaylistId("37i9dQZEVXbMXbN3EUUhl"))
        assertNull(Spotify.extractPlaylistId("not a link"))
        assertNull(Spotify.extractPlaylistId(""))
    }

    @Test fun parsesEmbed() {
        val html = """
            <html><head></head><body>
            <script id="__NEXT_DATA__" type="application/json">{"props":{"pageProps":{
              "state":{
                "data":{"entity":{
                  "name":"Top 50 - Brazil",
                  "coverArt":{"sources":[
                    {"height":60,"width":60,"url":"https://img.test/small.jpg"},
                    {"height":640,"width":640,"url":"https://img.test/large.jpg"}
                  ]},
                  "trackList":[
                    {"title":"Song One","subtitle":"Artist A, Artist B","duration":185000},
                    {"title":"","subtitle":"Nobody","duration":1000},
                    {"name":"Song Two","artists":[{"name":"Solo"}],"duration":200000}
                  ]
                }},
                "settings":{"session":{"accessToken":"tok-123"}}
              }
            }},"page":"/playlist/[id]"}</script>
            </body></html>
        """.trimIndent()

        val read = spotify.parseEmbed(html)

        assertEquals("Top 50 - Brazil", read?.playlist?.title)
        assertEquals("https://img.test/large.jpg", read?.playlist?.coverUrl)
        assertEquals(
            listOf(
                ImportedTrack("Song One", "Artist A, Artist B", 185),
                ImportedTrack("Song Two", "Solo", 200),
            ),
            read?.playlist?.tracks,
        )
        assertEquals("tok-123", read?.accessToken)
    }

    @Test fun embedErrorShellIsNotAPlaylist() {
        val html = """<script id="__NEXT_DATA__" type="application/json">{"props":{"pageProps":{"status":500,"title":"Page not available"}}}</script>"""
        assertNull(spotify.parseEmbed(html))
        assertNull(spotify.parseEmbed("<html>no data here</html>"))
    }

    @Test fun parsesPathfinderPage() {
        val body = """{"data":{"playlistV2":{"content":{"totalCount":234,"items":[
          {"itemV2":{"data":{"name":"Track A","artists":{"items":[{"profile":{"name":"Artist X"}},{"profile":{"name":"Artist Y"}}]},"trackDuration":{"totalMilliseconds":193246}}}},
          {"itemV2":{"data":{"name":"Track B","artists":{"items":[]},"trackDuration":{"totalMilliseconds":210002}}}}
        ]}}}}"""
        val (tracks, total) = spotify.parsePathfinder(body)
        assertEquals(234, total)
        assertEquals(
            listOf(
                ImportedTrack("Track A", "Artist X, Artist Y", 193),
                ImportedTrack("Track B", "", 210),
            ),
            tracks,
        )
        assertEquals(emptyList<ImportedTrack>() to null, spotify.parsePathfinder("{}"))
    }
}
