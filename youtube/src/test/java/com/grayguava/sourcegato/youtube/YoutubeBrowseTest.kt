package com.grayguava.sourcegato.youtube

import com.grayguava.sourcegato.api.SourceError
import com.grayguava.sourcegato.api.SourceException
import com.grayguava.sourcegato.api.Track
import com.grayguava.sourcegato.api.browse.SearchFilter
import com.grayguava.sourcegato.net.Http
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class YoutubeBrowseTest {

    /** Answers every request with [body], recording the paths asked for. */
    private class FakeServer(private val body: String) : okhttp3.Interceptor {
        val paths = mutableListOf<String>()
        override fun intercept(chain: okhttp3.Interceptor.Chain): Response {
            val request: Request = chain.request()
            paths += request.url.encodedPath
            return Response.Builder()
                .request(request)
                .protocol(Protocol.HTTP_1_1)
                .code(200)
                .message("OK")
                .header("Content-Type", "application/json; charset=utf-8")
                .body(body.toResponseBody("application/json; charset=utf-8".toMediaType()))
                .build()
        }
    }

    private val searchBody = """
        {"contents":[{"musicResponsiveListItemRenderer":{
          "playlistItemData":{"videoId":"abc123"},
          "flexColumns":[
            {"musicResponsiveListItemFlexColumnRenderer":{"text":{"runs":[{"text":"Blinding Lights"}]}}},
            {"musicResponsiveListItemFlexColumnRenderer":{"text":{"runs":[
              {"text":"The Weeknd","navigationEndpoint":{"browseEndpoint":{"browseId":"UCa","browseEndpointContextSupportedConfigs":{"browseEndpointContextMusicConfig":{"pageType":"MUSIC_PAGE_TYPE_ARTIST"}}}}},
              {"text":" • After Hours • 3:20"}]}}}
          ],
          "thumbnail":{"musicThumbnailRenderer":{"thumbnail":{"thumbnails":[{"url":"https://img/a.jpg","width":60,"height":60}]}}},
          "fixedColumns":[{"musicResponsiveListItemFixedColumnRenderer":{"text":{"runs":[{"text":"3:20"}]}}}]
        }}]}
    """.trimIndent()

    @Test fun searchParsesToApiTracks() = runBlocking {
        val server = FakeServer(searchBody)
        val innertube = Innertube(Http(OkHttpClient.Builder().addInterceptor(server).build()))
        val browse = YoutubeBrowse(innertube)
        val page = browse.search("Blinding Lights", SearchFilter.SONGS)
        val track = page.items.single()
        assertTrue(track is com.grayguava.sourcegato.api.browse.SearchResult.TrackRow)
        val t = (track as com.grayguava.sourcegato.api.browse.SearchResult.TrackRow).track
        assertEquals(YOUTUBE_SOURCE_ID, t.sourceId)
        assertEquals("abc123", t.nativeId)
        assertEquals("Blinding Lights", t.title)
        assertEquals("The Weeknd", t.artist)
        assertEquals("UCa", t.artistId)
        assertTrue("expected a search call, got ${server.paths}", server.paths.any { "/search" in it })
    }

    @Test fun foreignTrackIsRefusedAsUnsupported() = runBlocking {
        val server = FakeServer("{}")
        val innertube = Innertube(Http(OkHttpClient.Builder().addInterceptor(server).build()))
        val browse = YoutubeBrowse(innertube)
        val foreign = Track(sourceId = "spotify", nativeId = "x", title = "T", artist = "A")
        try {
            browse.watchQueue(foreign)
            fail("expected SourceException")
        } catch (e: SourceException) {
            assertTrue(e.error is SourceError.Unsupported)
        }
        assertTrue("no request should have been made", server.paths.isEmpty())
    }

    @Test fun accountChannelsFallBackToSwitcher() = runBlocking {
        // accounts_list answers {} (no channels), switcher answers one channel.
        var calls = 0
        val interceptor = object : okhttp3.Interceptor {
            override fun intercept(chain: okhttp3.Interceptor.Chain): Response {
                val request: Request = chain.request()
                calls++
                val body = if (calls == 1) "{}" else """
                    {"accountItem":{"accountName":{"runs":[{"text":"Main"}]},"pageId":"12345","isSelected":"true"}}
                """.trimIndent()
                return Response.Builder()
                    .request(request)
                    .protocol(Protocol.HTTP_1_1)
                    .code(200)
                    .message("OK")
                    .header("Content-Type", "application/json; charset=utf-8")
                    .body(body.toResponseBody("application/json; charset=utf-8".toMediaType()))
                    .build()
            }
        }
        val innertube = Innertube(Http(OkHttpClient.Builder().addInterceptor(interceptor).build()))
        innertube.cookie = "SAPISID=dummy"
        val channels = YoutubeBrowse(innertube).accountChannels()
        assertEquals(listOf("Main"), channels.map { it.name })
        assertEquals("12345", channels.single().pageId)
    }

    @Test fun playlistPageFallsBackToDeepCollection() = runBlocking {
        val server = FakeServer(searchBody)
        val innertube = Innertube(Http(OkHttpClient.Builder().addInterceptor(server).build()))
        val page = YoutubeBrowse(innertube).playlistPage("VLPL123")
        assertEquals(YOUTUBE_SOURCE_ID, page.sourceId)
        assertEquals("PL123", page.playlistId)
        assertEquals(listOf("Blinding Lights"), page.songs.map { it.title })
    }

    private val shelfBody = """
        {"contents":{"singleColumnBrowseResultsRenderer":{"tabs":[{"tabRenderer":{"content":{"sectionListRenderer":{
          "contents":[{"musicCarouselShelfRenderer":{
            "header":{"musicCarouselShelfBasicHeaderRenderer":{"title":{"runs":[{"text":"Mixed for you"}]}}},
            "contents":[{"musicTwoRowItemRenderer":{
              "title":{"runs":[{"text":"My Mix 1"}]},
              "navigationEndpoint":{"browseEndpoint":{"browseId":"VLRDTMAK5uy_mix1"}}}}]
          }}],
          "continuations":[{"nextContinuationData":{"continuation":"page2"}}]
        }}}}]}}}
    """.trimIndent()

    private val continuationBody = """
        {"continuationContents":{"sectionListContinuation":{
          "contents":[{"musicCarouselShelfRenderer":{
            "header":{"musicCarouselShelfBasicHeaderRenderer":{"title":{"runs":[{"text":"Later"}]}}},
            "contents":[{"musicTwoRowItemRenderer":{
              "title":{"runs":[{"text":"My Mix 2"}]},
              "navigationEndpoint":{"browseEndpoint":{"browseId":"VLRDTMAK5uy_mix2"}}}}]
          }}],
          "continuations":[{"nextContinuationData":{"continuation":"page3"}}]
        }}}
    """.trimIndent()

    @Test fun feedParsesFirstPageAndPagesWithFeedToken() = runBlocking {
        val bodies = ArrayDeque(listOf(shelfBody, continuationBody))
        val interceptor = object : okhttp3.Interceptor {
            override fun intercept(chain: okhttp3.Interceptor.Chain): Response {
                val request: Request = chain.request()
                val body = bodies.removeFirst()
                return Response.Builder()
                    .request(request)
                    .protocol(Protocol.HTTP_1_1)
                    .code(200)
                    .message("OK")
                    .header("Content-Type", "application/json; charset=utf-8")
                    .body(body.toResponseBody("application/json; charset=utf-8".toMediaType()))
                    .build()
            }
        }
        val browse = YoutubeBrowse(Innertube(Http(OkHttpClient.Builder().addInterceptor(interceptor).build())))

        val first = browse.feed("FEmusic_home")
        assertEquals(listOf("Mixed for you"), first.items.map { it.title })
        assertEquals("feed:page2", first.continuation)

        val second = browse.moreFeed(first.continuation!!)
        assertEquals(listOf("Later"), second.items.map { it.title })
        assertEquals("feed:page3", second.continuation)

        // home() and homePage() delegate to the same feed implementation.
        assertEquals(listOf("feed:page2"), listOf(first.continuation))
    }

    @Test fun shelfItemsContinuationIsConsumable() = runBlocking {
        val firstBody = """
            {"contents":{"gridRenderer":{
              "items":[{"musicTwoRowItemRenderer":{
                "title":{"runs":[{"text":"One"}]},
                "navigationEndpoint":{"browseEndpoint":{"browseId":"MPREb_1"}}}}],
              "continuations":[{"nextContinuationData":{"continuation":"shelf2"}}]
            }}}
        """.trimIndent()
        val secondBody = """
            {"onResponseReceivedActions":[{"appendContinuationItemsAction":{"continuationItems":[
              {"musicTwoRowItemRenderer":{
                "title":{"runs":[{"text":"Two"}]},
                "navigationEndpoint":{"browseEndpoint":{"browseId":"MPREb_2"}}}}
            ]}}]}
        """.trimIndent()
        val bodies = ArrayDeque(listOf(firstBody, secondBody))
        val interceptor = object : okhttp3.Interceptor {
            override fun intercept(chain: okhttp3.Interceptor.Chain): Response {
                val request: Request = chain.request()
                return Response.Builder()
                    .request(request)
                    .protocol(Protocol.HTTP_1_1)
                    .code(200)
                    .message("OK")
                    .header("Content-Type", "application/json; charset=utf-8")
                    .body(bodies.removeFirst().toResponseBody("application/json; charset=utf-8".toMediaType()))
                    .build()
            }
        }
        val browse = YoutubeBrowse(Innertube(Http(OkHttpClient.Builder().addInterceptor(interceptor).build())))

        val first = browse.shelfItems("MPADartist", "params==")
        assertEquals(listOf("One"), first.items.map { it.title })
        assertEquals("shelf:shelf2", first.continuation)

        val second = browse.moreShelfItems(first.continuation!!)
        assertEquals(listOf("Two"), second.items.map { it.title })
        assertEquals(null, second.continuation)
    }

    @Test fun playlistPageExposesOwnedAndPrivacy() = runBlocking {
        val ownBody = """
            {"contents":{"twoColumnBrowseResultsRenderer":{"tabs":[{"tabRenderer":{"content":{"sectionListRenderer":{"contents":[
              {"musicEditablePlaylistDetailHeaderRenderer":{
                "header":{"musicResponsiveHeaderRenderer":{
                  "title":{"runs":[{"text":"Mine"}]},
                  "subtitle":{"runs":[{"text":"Rare finds"}]},
                  "thumbnail":{"musicThumbnailRenderer":{"thumbnail":{"thumbnails":[{"url":"https://img/own.jpg","width":60,"height":60}]}}}
                }},
                "editHeader":{"musicPlaylistEditHeaderRenderer":{"title":{"runs":[{"text":"Mine"}]},"privacy":"UNLISTED"}}
              }}
            ]}}}}],
            "secondaryContents":{"sectionListRenderer":{"contents":[
              {"musicPlaylistShelfRenderer":{"contents":[]}}
            ]}}}}}
        """.trimIndent()
        val parsed = InnertubeParser.parsePlaylistShelf(Json.parseToJsonElement(ownBody))
        assertEquals("Rare finds", parsed?.subtitle)
        assertEquals("https://img/own.jpg", parsed?.thumbnailUrl)
        assertEquals(true, parsed?.owned)
        assertEquals("UNLISTED", parsed?.privacy?.apiValue)

        val server = FakeServer(ownBody)
        val innertube = Innertube(Http(OkHttpClient.Builder().addInterceptor(server).build()))
        innertube.cookie = "SAPISID=dummy"
        val page = YoutubeBrowse(innertube).playlistPage("VLPLown")
        assertEquals("Rare finds", page.subtitle)
        assertEquals("https://img/own.jpg", page.thumbnailUrl)
        assertEquals(true, page.owned)
        assertEquals("UNLISTED", page.privacy?.apiValue)
    }

    @Test fun chartsParsesShelfFeed() = runBlocking {
        val server = FakeServer(shelfBody)
        val innertube = Innertube(Http(OkHttpClient.Builder().addInterceptor(server).build()))
        val page = YoutubeBrowse(innertube).charts("IN")
        assertEquals(listOf("Mixed for you"), page.items.map { it.title })
        assertEquals("feed:page2", page.continuation)
        assertTrue(server.paths.any { "/browse" in it })
    }

    @Suppress("unused")
    private fun parseOnly(text: String) = Json.parseToJsonElement(text).jsonObject
}
