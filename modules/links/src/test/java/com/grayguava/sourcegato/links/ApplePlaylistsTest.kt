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
import org.junit.Assert.assertTrue
import org.junit.Test

class ApplePlaylistsTest {

    private val page = """
        <html><head>
        <meta property="og:title" content="Future Hits on Apple Music">
        <meta property="og:image" content="https://img.test/og.jpg">
        </head><body>
        <script type="application/json" id="serialized-server-data">{"data":[{
          "intent":{"${'$'}kind":"PlaylistDetailPageIntent","contentDescriptor":{"kind":"playlist","identifiers":{"storeAdamID":"pl.a0214a4b459d4f79a991d1151e6f211f"},"locale":{"storefront":"in"}}},
          "data":{"sections":[
            {"id":"playlist-detail-header-section - pl.a0214a4b459d4f79a991d1151e6f211f","itemKind":"containerDetailHeaderLockup","items":[
              {"id":"playlist-detail-header - pl.a0214a4b459d4f79a991d1151e6f211f","title":"Future Hits","quaternaryTitle":"234 Songs",
               "artwork":{"dictionary":{"url":"https://img.test/cover.png/{w}x{h}SC.DN02.{f}?l=en-GB"}},
               "tallArtwork":{"dictionary":{"url":"https://img.test/tall.png/{w}x{h}bb.{f}"}}}
            ]},
            {"id":"track-list - pl.a0214a4b459d4f79a991d1151e6f211f","itemKind":"trackLockup","items":[
              {"id":"track-lockup - pl.a0214a4b459d4f79a991d1151e6f211f - 6844984512","title":"The Night's Coming","duration":258701,"contentDescriptor":{"kind":"song","identifiers":{"storeAdamID":"6844984512"}},"artistName":"Justice and Djo"},
              {"id":"track-lockup - pl.a0214a4b459d4f79a991d1151e6f211f - 6838268962","title":"BBG","duration":145116,"contentDescriptor":{"kind":"song","identifiers":{"storeAdamID":"6838268962"}},"subtitleLinks":[{"title":"Kayan"}]},
              {"id":"track-lockup - pl.a0214a4b459d4f79a991d1151e6f211f - 6838268963","title":"Video Interlude","duration":90000,"contentDescriptor":{"kind":"music-video","identifiers":{"storeAdamID":"6838268963"}},"artistName":"Nope"}
            ]}
          ]}
        }]}</script>
        </body></html>
    """.trimIndent()

    private class FakeApple : okhttp3.Interceptor {
        var lastUrl: String? = null
        override fun intercept(chain: okhttp3.Interceptor.Chain): Response {
            val request: Request = chain.request()
            lastUrl = request.url.toString()
            val body = PAGE
            return Response.Builder()
                .request(request)
                .protocol(Protocol.HTTP_1_1)
                .code(200)
                .message("OK")
                .header("Content-Type", "text/html; charset=utf-8")
                .body(body.toResponseBody("text/html; charset=utf-8".toMediaType()))
                .build()
        }

        private companion object {
            const val PAGE = "PAGE"
        }
    }

    @Test fun extractsPlaylistIds() {
        assertEquals(
            ApplePlaylists.ApplePlaylistLink(
                "in",
                "pl.a0214a4b459d4f79a991d1151e6f211f",
                "https://music.apple.com/in/playlist/future-hits/pl.a0214a4b459d4f79a991d1151e6f211f",
            ),
            ApplePlaylists.extractPlaylistId(
                "https://music.apple.com/in/playlist/future-hits/pl.a0214a4b459d4f79a991d1151e6f211f",
            ),
        )
        assertEquals(
            "pl.a0214a4b459d4f79a991d1151e6f211f",
            ApplePlaylists.extractPlaylistId("https://music.apple.com/in/playlist/pl.a0214a4b459d4f79a991d1151e6f211f")?.id,
        )
        assertEquals(
            "us",
            ApplePlaylists.extractPlaylistId("pl.a0214a4b459d4f79a991d1151e6f211f")?.storefront,
        )
        assertNull(ApplePlaylists.extractPlaylistId("https://music.youtube.com/playlist/pl.a0214a4b459d4f79a991d1151e6f211f"))
        assertNull(ApplePlaylists.extractPlaylistId("https://music.apple.com/us/song/x/12345"))
        assertNull(ApplePlaylists.extractPlaylistId("garbage"))
    }

    @Test fun parsesPage() {
        val playlists = ApplePlaylists(Http(OkHttpClient()))
        val playlist = playlists.parsePage(page)

        assertEquals("Future Hits", playlist?.title)
        assertEquals("https://img.test/cover.png/1200x1200SC.DN02.jpg?l=en-GB", playlist?.coverUrl)
        assertEquals(234, playlist?.totalTracks)
        assertEquals(
            listOf(
                ImportedTrack("The Night's Coming", "Justice and Djo", 258),
                ImportedTrack("BBG", "Kayan", 145),
            ),
            playlist?.tracks,
        )

        // Non-playlist intent and missing data both fail closed.
        assertNull(playlists.parsePage("<html>no server data</html>"))
        assertNull(
            playlists.parsePage(
                """<script type="application/json" id="serialized-server-data">{"data":[{"intent":{"${'$'}kind":"AlbumDetailPageIntent"}}]}</script>""",
            ),
        )
    }

    @Test fun fetchesBareIdFromUsStorefront() = runBlocking {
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
        val playlists = ApplePlaylists(Http(OkHttpClient.Builder().addInterceptor(fake).build()))

        val playlist = playlists.playlist("pl.a0214a4b459d4f79a991d1151e6f211f")

        assertEquals(
            "https://music.apple.com/us/playlist/pl.a0214a4b459d4f79a991d1151e6f211f",
            fake.lastUrl,
        )
        assertEquals("Future Hits", playlist?.title)
        assertEquals(2, playlist?.tracks?.size)
    }

    @Test fun ogImageIsCoverFallback() {
        val html = page
            .replace("https://img.test/cover.png/{w}x{h}SC.DN02.{f}?l=en-GB", "")
            .replace("https://img.test/tall.png/{w}x{h}bb.{f}", "")
        val playlist = ApplePlaylists(Http(OkHttpClient())).parsePage(html)
        assertEquals("https://img.test/og.jpg", playlist?.coverUrl)
        assertTrue(playlist?.tracks?.size == 2)
    }
}
