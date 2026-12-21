package com.grayguava.sourcegato.addons

import com.grayguava.sourcegato.api.addons.AddonQualityTier
import com.grayguava.sourcegato.api.addons.AddonSourceConfig
import com.grayguava.sourcegato.net.Http
import kotlinx.coroutines.runBlocking
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AddonClientTest {

    /** Answers by host: a.test is a healthy addon, b.test is down, c.test is not an addon. */
    private class FakeAddon : okhttp3.Interceptor {
        val requests = mutableListOf<String>()

        override fun intercept(chain: okhttp3.Interceptor.Chain): Response {
            val request: Request = chain.request()
            requests += request.url.toString()
            val (code, body) = when (request.url.host) {
                "a.test" -> when (request.url.encodedPath) {
                    "/manifest.json" -> 200 to MANIFEST
                    "/search" -> 200 to SEARCH
                    "/stream/track1" -> 200 to STREAM
                    else -> 404 to "{}"
                }
                "b.test" -> 500 to "{}"
                "d.test" -> when (request.url.encodedPath) {
                    "/manifest.json" -> 200 to MANIFEST
                    "/search" -> 200 to """{"error":"Device check did not pass.","code":"denied"}"""
                    else -> 404 to "{}"
                }
                "e.test" -> when (request.url.encodedPath) {
                    "/manifest.json" -> 404 to "{}"
                    "/search" -> 200 to SEARCH
                    "/stream/track1" -> 200 to STREAM
                    else -> 404 to "{}"
                }
                "f.test" -> when (request.url.encodedPath) {
                    "/manifest.json" -> 200 to MANIFEST
                    "/search" -> 200 to """{"tracks":[{"id":"row1","title":"Row Song","artist":"Row Artist","streamURL":"https://cdn.test/row.flac","format":"flac"}]}"""
                    "/stream/row1" -> 200 to """{"error":"No stream here"}"""
                    else -> 404 to "{}"
                }
                "g.test" -> when (request.url.encodedPath) {
                    "/manifest.json" -> 200 to MANIFEST
                    "/search" -> 200 to SEARCH
                    "/stream/track1" -> 200 to PACKAGED
                    else -> 404 to "{}"
                }
                else -> 404 to "{}"
            }
            return Response.Builder()
                .request(request)
                .protocol(Protocol.HTTP_1_1)
                .code(code)
                .message("OK")
                .header("Content-Type", "application/json; charset=utf-8")
                .body(body.toResponseBody("application/json; charset=utf-8".toMediaType()))
                .build()
        }

        fun countPath(path: String): Int = requests.count { it.contains(path) }

        private companion object {
            const val MANIFEST = """{"id":"dev.example.a","name":"Addon A","version":"1.0","resources":["search","stream"],"allowDownloads":0,"checkValidLossless":1,"settings":[{"key":"quality","default":"high","options":[{"value":"low","label":"Low"},{"value":"high","label":"High"},{"value":"lossless","label":"Lossless"}]},{"key":"region","default":"us"}]}"""
            const val SEARCH = """{"tracks":[{"id":"track1","title":"Midnight","artist":"Example","album":"Night","duration":242.5,"artworkURL":"https://img.test/a.jpg","format":"flac","sampleRate":44100,"bitDepth":16}]}"""
            const val STREAM = """{"url":"https://cdn.test/track1.flac","codec":"flac","sampleRate":44100,"bitDepth":16,"bitrate":1411,"encrypted":false}"""
            const val PACKAGED = """{"url":"https://cdn.test/manifest.mpd","format":"dash","quality":"Hi-Res FLAC · 24-bit / 96 kHz","streamQuality":"HI_RES_LOSSLESS","container":"flac"}"""
        }
    }

    private fun http(fake: FakeAddon) = Http(OkHttpClient.Builder().addInterceptor(fake).build())

    @Test fun manifestParsesAndCaches() = runBlocking {
        val fake = FakeAddon()
        val client = AddonClient("http://a.test/", http(fake))

        val first = client.manifest()
        val second = client.manifest()

        assertEquals(first, second)
        assertEquals("dev.example.a", first.id)
        assertFalse(first.allowDownloads)
        assertTrue(first.checkValidLossless)
        assertEquals(1, fake.countPath("/manifest.json"))

        client.evict()
        client.manifest()
        assertEquals(2, fake.countPath("/manifest.json"))
    }

    @Test fun searchAndStreamNegotiateTier() = runBlocking {
        val fake = FakeAddon()
        val client = AddonClient("http://a.test/manifest.json", http(fake))

        val rows = client.search("midnight")
        assertEquals(listOf("track1"), rows.map { it.id })
        assertEquals(242_500L, rows.single().durationMs)
        assertEquals("flac", rows.single().declaredFormat?.codec)
        assertTrue("expected lossless tier param in ${fake.requests}", fake.requests.any { "quality=lossless" in it })
        assertTrue(fake.requests.any { "region=us" in it })

        val stream = client.stream("track1")
        assertEquals("https://cdn.test/track1.flac", stream.url)
        assertEquals("flac", stream.format.codec)
        assertEquals(16, stream.format.bitDepth)
        assertEquals(1411, stream.format.kbps)
        assertTrue(stream.format.isLossless == true)
    }

    @Test fun probeClassifiesFailures() = runBlocking {
        val fake = FakeAddon()
        val http = http(fake)
        assertTrue(AddonClient("http://a.test", http).probe() is AddonProbeResult.Healthy)
        assertTrue(AddonClient("http://b.test", http).probe() is AddonProbeResult.Unavailable)
        assertTrue(AddonClient("http://c.test", http).probe() is AddonProbeResult.Rejected)
    }

    @Test fun catalogSearchFallsThroughInOrder() = runBlocking {
        val fake = FakeAddon()
        val down = AddonSourceConfig("http://b.test")
        val good = AddonSourceConfig("http://a.test")
        val catalog = AddonCatalog(http(fake), listOf(down, good, AddonSourceConfig("http://a.test", enabled = false)))

        val outcomes = catalog.searchAll("midnight", AddonQualityTier.LOSSLESS)

        assertEquals(2, outcomes.size)
        assertEquals(down, outcomes[0].config)
        assertTrue(outcomes[0].candidates.isEmpty())
        assertTrue(outcomes[0].error != null)
        assertEquals(good, outcomes[1].config)
        assertEquals(listOf("Midnight"), outcomes[1].candidates.map { it.title })
        assertEquals(null, outcomes[1].error)
    }

    @Test fun catalogSearchSurfacesAddonRefusals() = runBlocking {
        val fake = FakeAddon()
        val denied = AddonSourceConfig("http://d.test")
        val good = AddonSourceConfig("http://a.test")
        val catalog = AddonCatalog(http(fake), listOf(denied, good))

        val outcomes = catalog.searchAll("midnight", AddonQualityTier.LOSSLESS)

        assertEquals("Device check did not pass.", outcomes[0].error)
        assertEquals(listOf("Midnight"), outcomes[1].candidates.map { it.title })
    }

    @Test fun manifestlessAddonIsSynthesised() = runBlocking {
        val fake = FakeAddon()
        val client = AddonClient("http://e.test", http(fake))

        val manifest = client.manifest()

        assertEquals("http://e.test", manifest.id)
        assertEquals("e.test", manifest.name)
        assertTrue(manifest.playable)
        assertEquals(listOf("track1"), client.search("midnight").map { it.id })
        assertEquals("https://cdn.test/track1.flac", client.stream("track1").url)
    }

    @Test fun rowStreamUrlIsFallback() = runBlocking {
        val fake = FakeAddon()
        val config = AddonSourceConfig("http://f.test")
        val catalog = AddonCatalog(http(fake), listOf(config))

        val outcomes = catalog.searchAll("row", AddonQualityTier.LOSSLESS)
        assertEquals("row1", outcomes.single().candidates.single().id)

        val stream = catalog.stream(config, "row1")
        assertEquals("https://cdn.test/row.flac", stream.url)
        assertEquals("No stream here", stream.error)
    }

    @Test fun packagedStreamParsesTransportAndLabels() = runBlocking {
        val fake = FakeAddon()
        val client = AddonClient("http://g.test", http(fake))

        val stream = client.stream("track1")

        assertEquals("https://cdn.test/manifest.mpd", stream.manifestUrl)
        assertEquals(null, stream.url)
        assertEquals("dash", stream.transport)
        assertEquals("flac", stream.format.container)
        assertEquals(96_000, stream.format.sampleRateHz)
        assertEquals(24, stream.format.bitDepth)
        assertEquals(null, stream.format.kbps)
    }

    @Test fun protocolParsesAliasesAndHints() {
        val searchBody = """{"tracks":[
          {"id":"t1","title":"Tidal Cut","artist":"A","audioQuality":"HI_RES_LOSSLESS","audioModes":["STEREO"],"format":"flac","streamURL":"https://cdn.test/t1.flac"},
          {"id":"t2","title":"Spatial Cut","artist":"B","audioQuality":"LOW","audioModes":["DOLBY_ATMOS"],"atmos":true}
        ]}"""
        val rows = AddonProtocol.parseSearch(searchBody)
        assertEquals(2, rows.size)
        assertTrue(rows[0].hiRes)
        assertFalse(rows[0].atmos)
        assertEquals("https://cdn.test/t1.flac", rows[0].streamUrl)
        assertTrue(rows[1].atmos)

        val streamBody = """{"url":"https://cdn.test/song.m4a","fileCodec":"ALAC","containerFormat":"MP4","encrypted":"Widevine","bitrate":320000,"sampleRate":48.0,"bitDepth":24.0,"audioModes":["DOLBY_ATMOS"]}"""
        val stream = AddonProtocol.parseStream(streamBody)
        assertEquals("alac", stream.format.codec)
        assertEquals("mp4", stream.format.container)
        assertTrue(stream.format.encrypted)
        assertEquals(320, stream.format.kbps)
        assertEquals(48_000, stream.format.sampleRateHz)
        assertEquals(24, stream.format.bitDepth)
        assertTrue(stream.format.atmos)
    }
}
