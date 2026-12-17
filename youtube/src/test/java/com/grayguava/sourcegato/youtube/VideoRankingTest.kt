package com.grayguava.sourcegato.youtube

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Test

class VideoRankingTest {

    private fun player(formats: String) = Json.parseToJsonElement(
        """{"streamingData":{"formats":[$formats],"adaptiveFormats":[]},"videoDetails":{"videoId":"v1"}}""",
    ).jsonObject

    private fun muxed(
        height: Int,
        kbps: Int,
        mime: String,
        url: String? = "https://cdn/v$height",
        cipher: String? = null,
    ): String {
        // mime carries embedded quotes (codecs="..."); escape for JSON text.
        val escapedMime = mime.replace("\\", "\\\\").replace("\"", "\\\"")
        val urlPart = url?.let { """"url":"$it",""" } ?: ""
        val cipherPart = cipher?.let { """"signatureCipher":"$it",""" } ?: ""
        return """{"mimeType":"$escapedMime","bitrate":${kbps * 1000},"width":${height * 16 / 9},"height":$height,"fps":30,$urlPart$cipherPart"itag":$height}"""
    }

    @Test fun muxedFormatsRankByHeightThenCodecThenBitrate() {
        val ranking = FormatRanking()
        val response = player(
            listOf(
                muxed(360, 800, "video/mp4; codecs=\"avc1.64001f\""),
                muxed(720, 2500, "video/mp4; codecs=\"avc1.640028\""),
                muxed(720, 1800, "video/webm; codecs=\"vp9\""),
                muxed(1080, 4500, "video/webm; codecs=\"vp9\""),
                muxed(2160, 12000, "video/webm; codecs=\"av01.0.08M.08\""),
            ).joinToString(","),
        )
        val ranked = ranking.rankVideo(response, 1080)
        // 1080 first, then 720 vp9 over 720 avc1 (codec), then 360, then over-budget 2160 last.
        assertEquals(listOf(1080, 720, 720, 360, 2160), ranked.map { it.height })
        assertEquals("vp9", ranked[1].codec)
        assertEquals("avc1.640028", ranked[2].codec)
    }

    @Test fun noCeilingRanksStrictlyByHeight() {
        val ranking = FormatRanking()
        val response = player(
            listOf(
                muxed(360, 800, "video/mp4; codecs=\"avc1\""),
                muxed(1080, 4500, "video/webm; codecs=\"vp9\""),
            ).joinToString(","),
        )
        assertEquals(listOf(1080, 360), ranking.rankVideo(response, 0).map { it.height })
    }

    @Test fun cipheredVideoFormatsAreStillRanked() {
        val ranking = FormatRanking()
        val response = player(
            muxed(720, 2000, "video/mp4; codecs=\"avc1\"", url = null, cipher = "s=x&sp=signature&url=https://cdn/x"),
        )
        val ranked = ranking.rankVideo(response, 1080)
        assertEquals(1, ranked.size)
        assertEquals(null, ranked.single().url)
        assertEquals(720, ranked.single().height)
    }

    @Test fun qualityHeightsAreMonotonic() {
        val resolver = StreamResolver(
            http = com.grayguava.sourcegato.net.Http(okhttp3.OkHttpClient()),
            innertube = Innertube(com.grayguava.sourcegato.net.Http(okhttp3.OkHttpClient())),
        )
        assertEquals(360, resolver.maxHeightFor(com.grayguava.sourcegato.api.audio.StreamQuality.LOW))
        assertEquals(540, resolver.maxHeightFor(com.grayguava.sourcegato.api.audio.StreamQuality.MEDIUM))
        assertEquals(1080, resolver.maxHeightFor(com.grayguava.sourcegato.api.audio.StreamQuality.HIGH))
        assertEquals(0, resolver.maxHeightFor(com.grayguava.sourcegato.api.audio.StreamQuality.LOSSLESS))
    }
}
