package com.grayguava.sourcegato.artwork

import com.grayguava.sourcegato.api.artwork.AnimatedCoverConfig
import com.grayguava.sourcegato.api.artwork.CoverRequest
import com.grayguava.sourcegato.api.artwork.SourceToggle
import com.grayguava.sourcegato.artwork.providers.AppleAnimatedCover
import com.grayguava.sourcegato.artwork.providers.AppleCover
import com.grayguava.sourcegato.artwork.providers.AppleWebToken
import com.grayguava.sourcegato.artwork.providers.CommunityAnimatedCover
import com.grayguava.sourcegato.artwork.providers.TidalAnimatedCover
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

class AnimatedCoversTest {

    private fun http(body: String, code: Int = 200): Http {
        val interceptor = object : okhttp3.Interceptor {
            override fun intercept(chain: okhttp3.Interceptor.Chain): Response {
                val request: Request = chain.request()
                return Response.Builder()
                    .request(request)
                    .protocol(Protocol.HTTP_1_1)
                    .code(code)
                    .message("OK")
                    .header("Content-Type", "application/json")
                    .body(body.toResponseBody("application/json".toMediaType()))
                    .build()
            }
        }
        return Http(OkHttpClient.Builder().addInterceptor(interceptor).build())
    }

    @Test fun appleMotionUrlsPickSquareFirst() {
        val provider = AppleAnimatedCover(http("{}"), AppleWebToken(http("{}")), AppleCover(http("{}")))
        val body = """{"data":[{"attributes":{"editorialVideo":{
          "motionDetailSquare":{"video":"https://vod.apple.com/square.m3u8"},
          "motionDetailTall":{"video":"https://vod.apple.com/tall.m3u8"}
        }}}]}"""
        assertEquals("https://vod.apple.com/square.m3u8", provider.motionUrls(body))
        assertNull(provider.motionUrls("""{"data":[{"attributes":{}}]}"""))
    }

    @Test fun tidalSearchParsesVideoCover() = runBlocking {
        val provider = TidalAnimatedCover(
            http(
                """{"tracks":{"items":[
                  {"title":"Other Song","artists":[{"name":"Someone Else"}],"album":{"title":"X","videoCover":"aaaa-bbbb-cccc-dddd-eeee"}},
                  {"title":"The Night's Coming","artists":[{"name":"Justice"},{"name":"Djo"}],"album":{"title":"Al","videoCover":"1111-2222-3333-4444-5555"}}
                ]}}""",
            ),
        )
        val hit = provider.animated(CoverRequest("The Night's Coming", "Justice & Djo", "Al", 259_000))
        assertEquals("tidal", hit?.sourceId)
        assertEquals(
            "https://resources.tidal.com/videos/1111/2222/3333/4444/5555/1280x1280.mp4",
            hit?.url,
        )
        assertNull(hit?.transport)
    }

    @Test fun communityManifestMatchesLoosely() = runBlocking {
        val provider = CommunityAnimatedCover(
            http(
                """{"items":[
                  {"song":"Song One","artist":"Artist A","album":"Alb","url":"https://cdn.test/one.mp4"},
                  {"song":"Song Two","artist":"Artist B","url":"https://cdn.test/two.mp4"}
                ]}""",
            ),
            listOf("https://index.test/canvas.json"),
        )
        val hit = provider.animated(CoverRequest("Song One (Official Video)", "Artist A", "Alb", 0))
        assertEquals("community", hit?.sourceId)
        assertEquals("https://cdn.test/one.mp4", hit?.url)
        assertNull(provider.animated(CoverRequest("Missing", "Nobody", null, 0)))
    }

    @Test fun serviceFallsThroughInOrder() = runBlocking {
        val tidalOnly = AnimatedCovers(
            configValue = AnimatedCoverConfig(
                sources = listOf(
                    SourceToggle("apple", enabled = false),
                    SourceToggle("tidal"),
                    SourceToggle("community", enabled = false),
                ),
            ),
            http = http(
                """{"tracks":{"items":[
                  {"title":"BBG","artists":[{"name":"Kayan"}],"album":{"title":"Al","videoCover":"1111-2222-3333-4444-5555"}}
                ]}}""",
            ),
        )
        val hit = tidalOnly.animatedFor(CoverRequest("BBG", "Kayan", "Al", 145_000))
        assertEquals("tidal", hit?.sourceId)
        assertTrue(hit?.url?.contains("1280x1280.mp4") == true)
    }
}
