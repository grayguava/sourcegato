package com.grayguava.sourcegato.links

import com.grayguava.sourcegato.api.links.ImportedTrack
import com.grayguava.sourcegato.net.Http
import kotlinx.coroutines.runBlocking
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class TidalPlaylistsTest {

    private val page = """
        <html><head>
        <meta property="og:image" content="https://img.test/og.jpg">
        <script type="application/ld+json">{"@type":"MusicPlaylist","name":"DJ Hits","numTracks":50}</script>
        </head><body>
          <meta property="og:image" content="unused">
          <img class="cover-art" src="https://img.test/160.jpg" srcset="https://img.test/160.jpg 160w, https://img.test/320.jpg 320w, https://img.test/1080.jpg 1080w">
          <h1 class="media-album" title="Album: DJ Hits"><a href="https://tidal.com/playlist/2a943025-3673-4599-b62b-12c9614c0c05">DJ Hits</a></h1>
          <media-item-list>
            <list-item tabindex="1" role="listitem" product-id="532796069" product-type="track">
              <span slot="index">1</span>
              <span slot="title">WTF GOIN (feat. 21 Savage)</span>
              <span slot="artist"><a href="https://tidal.com/artist/36589538">Belly Gang Kushington</a><a href="https://tidal.com/artist/7279286">21 Savage</a></span>
              <time slot="duration">3:05</time>
            </list-item><list-item tabindex="1" role="listitem" product-id="516681628" product-type="track">
              <span slot="index">2</span>
              <span slot="title">Spend Dat</span>
              <span slot="artist"><a href="https://tidal.com/artist/15783216">Yung Miami</a></span>
              <time slot="duration">3:01</time>
            </list-item><list-item tabindex="1" role="listitem" product-type="video">
              <span slot="title">Not A Track</span>
              <span slot="artist"><a href="https://tidal.com/artist/1">Nobody</a></span>
              <time slot="duration">1:00</time>
            </list-item>
          </media-item-list>
        </body></html>
    """.trimIndent()

    @Test fun extractsPlaylistIds() {
        assertEquals(
            TidalPlaylists.TidalPlaylistLink(
                "2a943025-3673-4599-b62b-12c9614c0c05",
                "https://embed.tidal.com/playlists/2a943025-3673-4599-b62b-12c9614c0c05",
            ),
            TidalPlaylists.extractPlaylistId("https://tidal.com/playlist/2a943025-3673-4599-b62b-12c9614c0c05"),
        )
        assertEquals(
            "13f9d6c8-58e6-4869-8d9b-000d0ff95f0b",
            TidalPlaylists.extractPlaylistId("13f9d6c8-58e6-4869-8d9b-000d0ff95f0b")?.id,
        )
        assertEquals(
            "7da79d8b-32d5-4d0e-be93-5021761805c4",
            TidalPlaylists.extractPlaylistId("https://embed.tidal.com/playlists/7da79d8b-32d5-4d0e-be93-5021761805c4")?.id,
        )
        assertNull(TidalPlaylists.extractPlaylistId("https://music.youtube.com/playlist/2a943025-3673-4599-b62b-12c9614c0c05"))
        assertNull(TidalPlaylists.extractPlaylistId("https://tidal.com/track/12345"))
        assertNull(TidalPlaylists.extractPlaylistId("garbage"))
    }

    @Test fun parsesEmbed() {
        val playlists = TidalPlaylists(Http(OkHttpClient()))
        val playlist = playlists.parseEmbed(page)

        assertEquals("DJ Hits", playlist?.title)
        assertEquals("https://img.test/1080.jpg", playlist?.coverUrl)
        assertEquals(50, playlist?.totalTracks)
        assertEquals(
            listOf(
                ImportedTrack("WTF GOIN (feat. 21 Savage)", "Belly Gang Kushington, 21 Savage", 185),
                ImportedTrack("Spend Dat", "Yung Miami", 181),
            ),
            playlist?.tracks,
        )

        assertNull(playlists.parseEmbed("<html>no embed here</html>"))
    }

    @Test fun fetchesBareUuidFromEmbed() = runBlocking {
        val fake = object : okhttp3.Interceptor {
            var lastUrl: String? = null
            override fun intercept(chain: okhttp3.Interceptor.Chain): Response {
                val request: Request = chain.request()
                lastUrl = request.url.toString()
                return Response.Builder()
                    .request(request)
                    .protocol(Protocol.HTTP_1_1)
                    .code(200)
                    .message("OK")
                    .header("Content-Type", "text/html; charset=utf-8")
                    .body(page.toResponseBody("text/html; charset=utf-8".toMediaType()))
                    .build()
            }
        }
        val playlists = TidalPlaylists(Http(OkHttpClient.Builder().addInterceptor(fake).build()))

        val playlist = playlists.playlist("2a943025-3673-4599-b62b-12c9614c0c05")

        assertEquals(
            "https://embed.tidal.com/playlists/2a943025-3673-4599-b62b-12c9614c0c05",
            fake.lastUrl,
        )
        assertEquals("DJ Hits", playlist?.title)
        assertEquals(2, playlist?.tracks?.size)
    }

    @Test fun ogImageIsCoverFallback() {
        val html = page.replace(
            """<img class="cover-art" src="https://img.test/160.jpg" srcset="https://img.test/160.jpg 160w, https://img.test/320.jpg 320w, https://img.test/1080.jpg 1080w">""",
            "",
        )
        val playlists = TidalPlaylists(Http(OkHttpClient()))
        assertEquals("https://img.test/og.jpg", playlists.parseEmbed(html)?.coverUrl)
    }
}
