package com.grayguava.sourcegato.youtube

import com.grayguava.sourcegato.api.artwork.ArtworkSources
import com.grayguava.sourcegato.api.artwork.CoverAnswer
import com.grayguava.sourcegato.api.artwork.CoverRequest
import com.grayguava.sourcegato.api.lyrics.Lyrics
import com.grayguava.sourcegato.net.Http
import kotlinx.coroutines.runBlocking
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class YoutubeSlotsTest {

    /** Answers by URL: player JSON for the player POST, caption XML for the timedtext URL. */
    private class FakeServer : okhttp3.Interceptor {
        var playerBody: String = "{}"
        var captionBody: String = ""
        var sawPlayer = false
        var sawCaption = false

        override fun intercept(chain: okhttp3.Interceptor.Chain): Response {
            val request: Request = chain.request()
            val url = request.url.toString()
            val isCaption = "timedtext" in url
            val body = when {
                "/player" in url -> { sawPlayer = true; playerBody }
                isCaption -> { sawCaption = true; captionBody }
                else -> "{}"
            }
            return Response.Builder()
                .request(request)
                .protocol(Protocol.HTTP_1_1)
                .code(200)
                .message("OK")
                .header("Content-Type", if (isCaption) "text/xml; charset=utf-8" else "application/json; charset=utf-8")
                .body(body.toResponseBody((if (isCaption) "text/xml" else "application/json").toMediaType()))
                .build()
        }
    }

    private fun innertubeWith(server: FakeServer): Innertube =
        Innertube(Http(OkHttpClient.Builder().addInterceptor(server).build()))

    private val playerBody = """
        {"captions":{"playerCaptionsTracklistRenderer":{"captionTracks":[
          {"baseUrl":"https://www.youtube.com/api/timedtext?caption=1","languageCode":"en","kind":"asr"},
          {"baseUrl":"https://www.youtube.com/api/timedtext?v=abc&caption=manual","languageCode":"en"}
        ]}}}
    """.trimIndent()

    private val captionXml = """
        <timedtext><body>
        <p t="0" d="2000">Line one of the song</p><p t="2000" d="2000">Line two of the song</p>
        <p t="4000" d="2000">Line three of the song</p><p t="6000" d="2000">Line four of the song</p>
        <p t="8000" d="2000">Line five of the song</p><p t="10000" d="2000">Line six of the song</p>
        </body></timedtext>
    """.trimIndent()

    @Test fun captionsSlotFetchesManualTrackAndParses() = runBlocking {
        val server = FakeServer().apply { playerBody = this@YoutubeSlotsTest.playerBody; captionBody = captionXml }
        val http = Http(OkHttpClient.Builder().addInterceptor(server).build())
        val provider = YoutubeCaptions(innertubeWith(server), http)
        val lyrics = provider.captions("abc123", 12_000)
        assertTrue("expected Synced, got $lyrics (player=${server.sawPlayer} caption=${server.sawCaption})", lyrics is Lyrics.Synced)
        assertTrue("expected 6 lines, got ${(lyrics as Lyrics.Synced).lines.size}", lyrics.lines.size == 6)
        assertTrue(server.sawPlayer)
        assertTrue(server.sawCaption)
    }

    @Test fun captionsSlotReturnsNullWhenNoManualTrack() = runBlocking {
        val server = FakeServer().apply {
            playerBody = """{"captions":{"playerCaptionsTracklistRenderer":{"captionTracks":[
              {"baseUrl":"https://www.youtube.com/api/timedtext?caption=1","languageCode":"en","kind":"asr"}]}}}"""
        }
        val http = Http(OkHttpClient.Builder().addInterceptor(server).build())
        assertEquals(null, YoutubeCaptions(innertubeWith(server), http).captions("abc123", 12_000))
    }

    @Test fun sleeveAnswersAlreadyThereOnlyWithKnownLength() = runBlocking {
        val cover = YoutubeMusicCover()
        assertEquals(ArtworkSources.YOUTUBE_MUSIC, cover.id)
        val known = cover.cover(CoverRequest(title = "Song", artist = "Artist", durationMs = 200_000))
        assertTrue(known is CoverAnswer.AlreadyThere)
        assertEquals(ArtworkSources.YOUTUBE_MUSIC, known.sourceId)
        val unknown = cover.cover(CoverRequest(title = "Song", artist = "Artist", durationMs = 0))
        assertTrue(unknown is CoverAnswer.None)
    }

    @Test fun sleeveUrlSizesTheTracksOwnThumbnail() {
        val cover = YoutubeMusicCover()
        assertEquals(
            "https://is1-ssl.mzstatic.com/a/1400x1400bb.jpg",
            cover.sleeveUrl("https://is1-ssl.mzstatic.com/a/100x100bb.jpg", 1400),
        )
        assertEquals(null, cover.sleeveUrl(null, 1400))
    }
}
