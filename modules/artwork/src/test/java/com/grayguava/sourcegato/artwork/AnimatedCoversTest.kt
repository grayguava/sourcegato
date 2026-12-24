package com.grayguava.sourcegato.artwork

import com.grayguava.sourcegato.api.artwork.AnimatedCover
import com.grayguava.sourcegato.api.artwork.AnimatedCoverConfig
import com.grayguava.sourcegato.api.artwork.AnimatedCoverProvider
import com.grayguava.sourcegato.api.artwork.CoverRequest
import com.grayguava.sourcegato.api.artwork.SourceToggle
import com.grayguava.sourcegato.artwork.providers.AppleAnimatedCover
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

    private fun routedHttp(searchBody: String, albumBody: String): Http {
        val interceptor = object : okhttp3.Interceptor {
            override fun intercept(chain: okhttp3.Interceptor.Chain): Response {
                val request: Request = chain.request()
                val body = if ("/albums/" in request.url.encodedPath) albumBody else searchBody
                return Response.Builder()
                    .request(request)
                    .protocol(Protocol.HTTP_1_1)
                    .code(200)
                    .message("OK")
                    .header("Content-Type", "application/json")
                    .body(body.toResponseBody("application/json".toMediaType()))
                    .build()
            }
        }
        return Http(OkHttpClient.Builder().addInterceptor(interceptor).build())
    }

    @Test fun appleMotionUrlsPickSquareFirst() {
        val provider = AppleAnimatedCover(http("{}"), AppleWebToken(http("{}")))
        val body = """{"data":[{"attributes":{"editorialVideo":{
          "motionDetailSquare":{"video":"https://vod.apple.com/square.m3u8","previewFrame":{"url":"https://img.apple.com/poster.png/{w}x{h}bb.jpg"}},
          "motionDetailTall":{"video":"https://vod.apple.com/tall.m3u8"}
        }}}]}"""
        assertEquals("https://vod.apple.com/square.m3u8", provider.motionUrls(body))
        assertEquals(
            "https://img.apple.com/poster.png/800x800bb.jpg",
            provider.motionClip(body)?.posterUrl,
        )
        assertNull(provider.motionUrls("""{"data":[{"attributes":{}}]}"""))
    }

    @Test fun appleScoredSearchPicksOriginalOverCompilation() = runBlocking {
        val search = """{"results":{"songs":{"data":[
          {"id":"111","attributes":{"name":"All I Want for Christmas Is You","artistName":"Mariah Carey","albumName":"Today's Hits Playlist","editorialVideo":{"motionDetailSquare":{"video":"https://vod.apple.com/wrong.m3u8"}}}},
          {"id":"222","attributes":{"name":"All I Want for Christmas Is You","artistName":"Mariah Carey","albumName":"Merry Christmas","editorialVideo":{"motionDetailSquare":{"video":"https://vod.apple.com/right.m3u8","previewFrame":{"url":"https://img.apple.com/p.png/{w}x{h}bb.jpg"}}}}}
        ]}}}"""
        val provider = AppleAnimatedCover(
            routedHttp(search, "{}"),
            object : AppleWebToken(http("{}")) {
                override suspend fun get(): String = "tok"
            },
        )
        val hit = provider.animated(
            CoverRequest("All I Want for Christmas Is You", "Mariah Carey", null, 0),
        )
        assertEquals("https://vod.apple.com/right.m3u8", hit?.url)
        assertEquals("Merry Christmas", hit?.album)
        assertEquals("https://img.apple.com/p.png/800x800bb.jpg", hit?.posterUrl)
        assertEquals("hls", hit?.transport)
    }

    @Test fun appleSearchFallsBackToAlbumRead() = runBlocking {
        val search = """{"results":{"songs":{"data":[
          {"id":"222","attributes":{"name":"All I Want for Christmas Is You","artistName":"Mariah Carey","albumName":"Merry Christmas","url":"https://music.apple.com/us/album/merry-christmas/585972750?i=585972803"},
           "relationships":{"albums":{"data":[{"id":"585972750"}]}}}
        ]}}}"""
        val album = """{"data":[{"attributes":{"name":"Merry Christmas","editorialVideo":{
          "motionSquareVideo1x1":{"video":"https://vod.apple.com/album.m3u8"}
        }}}]}"""
        val provider = AppleAnimatedCover(
            routedHttp(search, album),
            object : AppleWebToken(http("{}")) {
                override suspend fun get(): String = "tok"
            },
        )
        val hit = provider.animated(
            CoverRequest("All I Want for Christmas Is You", "Mariah Carey", null, 0),
        )
        assertEquals("https://vod.apple.com/album.m3u8", hit?.url)
        assertEquals("Merry Christmas", hit?.album)
    }

    @Test fun appleScoringRejectsWrongArtistAndLowScores() {
        val provider = AppleAnimatedCover(http("{}"), AppleWebToken(http("{}")))
        fun song(name: String, artist: String, album: String) =
            kotlinx.serialization.json.Json.parseToJsonElement(
                """{"attributes":{"name":"$name","artistName":"$artist","albumName":"$album"}}""",
            ).let { it as kotlinx.serialization.json.JsonObject }

        // Wrong artist: gated out entirely.
        assertNull(provider.score(song("Song", "Someone Else", "Alb"), "Song", "Mariah Carey", null))
        // Same artist, different song whose name contains ours: 10 + 7 = 17.
        assertEquals(17, provider.score(song("Other Song", "Mariah Carey", "Alb"), "Song", "Mariah Carey", null))
        // Unrelated title: 10 - 10 = 0, below the floor.
        assertEquals(0, provider.score(song("Zebra", "Mariah Carey", "Alb"), "Song", "Mariah Carey", null))
        // Exact artist + exact title, albums unknown: 10 + 15 = 25.
        assertEquals(25, provider.score(song("Song", "Mariah Carey", ""), "Song", "Mariah Carey", null))
        // Compilation markers reject outright.
        assertNull(provider.score(song("Song", "Mariah Carey", "Today's Hits"), "Song", "Mariah Carey", null))
    }

    @Test fun hitsPersistAndMissesStayInMemory() = runBlocking {
        val dir = java.io.File.createTempFile("animated", "").parentFile
        val file = java.io.File(dir, "animated-cache-test.json")
        file.delete()
        try {
            var calls = 0
            val counting = object : AnimatedCoverProvider {
                override val id: String = "counting"
                override suspend fun animated(request: CoverRequest): AnimatedCover? {
                    calls++
                    return if (request.title == "Song") {
                        AnimatedCover(
                            url = "https://cdn.test/loop.m3u8",
                            sourceId = id,
                            transport = "hls",
                            posterUrl = "https://cdn.test/poster.jpg",
                            title = request.title,
                            artist = request.artist,
                        )
                    } else {
                        null
                    }
                }
            }
            val service = AnimatedCovers(
                configValue = AnimatedCoverConfig(customProviders = listOf(counting)),
                http = http("{}"),
                cacheFile = file,
                customProviders = listOf(counting),
            )
            val request = CoverRequest("Song", "Artist", "Alb", 1000)
            val first = service.animatedFor(request)
            assertEquals("https://cdn.test/loop.m3u8", first?.url)
            assertEquals("hls", first?.transport)
            assertEquals("https://cdn.test/poster.jpg", first?.posterUrl)
            assertEquals("https://cdn.test/loop.m3u8", service.animatedFor(request)?.url)
            assertEquals(1, calls)
            // Cache round-trip keeps transport + poster.
            val cached = service.cached("Song", "Artist", "Alb")
            assertEquals("hls", cached?.transport)
            assertEquals("https://cdn.test/poster.jpg", cached?.posterUrl)

            val missRequest = CoverRequest("Other", "Artist", null, 1000)
            assertNull(service.animatedFor(missRequest))
            assertNull(service.animatedFor(missRequest))
            assertEquals(2, calls) // second miss served from memory, not disk
            // Cache save runs async; give it a moment to land.
            var persisted = ""
            repeat(20) {
                if (file.exists()) {
                    persisted = file.readText()
                    if (persisted.isNotBlank()) return@repeat
                }
                kotlinx.coroutines.delay(50)
            }
            assertTrue("hit should persist, miss must not: $persisted", persisted.contains("loop.m3u8") && !persisted.contains("other"))
        } finally {
            file.delete()
        }
    }

    @Test fun wrongTitleHitsAreRejectedByService() = runBlocking {
        val wrong = object : AnimatedCoverProvider {
            override val id: String = "counting"
            override suspend fun animated(request: CoverRequest): AnimatedCover =
                AnimatedCover(
                    url = "https://cdn.test/wrong.mp4",
                    sourceId = id,
                    title = "Different Song",
                    artist = request.artist,
                )
        }
        val service = AnimatedCovers(
            configValue = AnimatedCoverConfig(customProviders = listOf(wrong)),
            http = http("{}"),
            customProviders = listOf(wrong),
        )
        assertNull(service.animatedFor(CoverRequest("Song", "Artist", null, 0)))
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
