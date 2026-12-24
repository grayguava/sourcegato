package com.grayguava.sourcegato.artwork.providers

import com.grayguava.sourcegato.artwork.normalizedName
import com.grayguava.sourcegato.net.Http
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.LooperMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
@LooperMode(LooperMode.Mode.PAUSED)
class AppleArtistArtTest {
    private val provider = AppleArtistArtProvider(Http(OkHttpClient()))

    private fun page(header: String) =
        "<html><script type=\"application/json\" id=\"serialized-server-data\">[{\"data\":{\"sections\":[{\"items\":[$header]}]}}]</script></html>"

    @Test fun readsTheHeroAndTheClip() {
        val html = page(
            """{"artistLogo":null,"artwork":{"dictionary":{"url":"https://is1.mzstatic.com/a/{w}x{h}{c}.{f}","width":4000,"height":2000,"bgColor":"1a2b3c"}},""" +
                """"videoArtwork":{"dictionary":{"motionArtistSquare1x1":{"video":"https://mvod.itunes.apple.com/clip.m3u8","previewFrame":{"bgColor":"445566"}}}}}""",
        )
        val art = provider.parse(html)!!
        assertEquals("https://is1.mzstatic.com/a/1200x600bb.jpg", art.heroUrl)
        assertEquals(2f, art.heroAspect)
        assertEquals("https://mvod.itunes.apple.com/clip.m3u8", art.videoUrl)
        // The clip's own colour, since it's what's on screen.
        assertEquals(0xFF445566.toInt(), art.background)
    }

    @Test fun readsTheWideClipAndItsColour() {
        val html = page(
            """{"artistLogo":null,"artwork":{"dictionary":{"url":"https://is1.mzstatic.com/a/{w}x{h}{c}.{f}","width":4000,"height":2000,"bgColor":"1a2b3c"}},""" +
                """"videoArtwork":{"dictionary":{"motionArtistSquare1x1":{"video":"https://mvod.itunes.apple.com/square.m3u8","previewFrame":{"bgColor":"445566"}}}},""" +
                """"wideVideoArtwork":{"dictionary":{"motionArtistFullscreen16x9":{"video":"https://mvod.itunes.apple.com/wide.m3u8","previewFrame":{"bgColor":"778899"}}}}}""",
        )
        val art = provider.parse(html)!!
        assertEquals("https://mvod.itunes.apple.com/square.m3u8", art.videoUrl)
        assertEquals("https://mvod.itunes.apple.com/wide.m3u8", art.wideVideoUrl)
        // The wide clip is what a full-bleed header shows, so its colour wins.
        assertEquals(0xFF778899.toInt(), art.background)
    }

    @Test fun topSongsComeOffTheShelf() {
        val html = page(
            """{"artistLogo":null,"tracksHeader":{"titleLink":{"title":"Top Songs"}},"tracks":[{"title":"All I Want for Christmas Is You"},{"title":"Fantasy"}]}""",
        )
        assertEquals(
            listOf("All I Want for Christmas Is You", "Fantasy"),
            provider.topTitles(html),
        )
        assertEquals(true, provider.sharesTitle(provider.topTitles(html), listOf("fantasy")))
        assertEquals(false, provider.sharesTitle(provider.topTitles(html), listOf("Somebody Else's Hit")))
    }

    @Test fun evidenceRejectsSameNamedWrongArtist() = kotlinx.coroutines.runBlocking {
        fun routed(): AppleArtistArtProvider {
            val search = """{"results":[{"artistName":"Mariah Carey","artistLinkUrl":"https://music.apple.com/us/artist/mariah-carey/91853"}]}"""
            val shelf = page(
                """{"artistLogo":null,"artwork":{"dictionary":{"url":"https://is1.mzstatic.com/a/{w}x{h}{c}.{f}","width":100,"height":100,"bgColor":"000000"}},""" +
                    """"tracksHeader":{"title":"Top Songs"},"tracks":[{"title":"All I Want for Christmas Is You"}]}""",
            )
            val client = OkHttpClient.Builder().addInterceptor { chain ->
                val url = chain.request().url.toString()
                val body = if ("itunes.apple.com" in url) search else shelf
                okhttp3.Response.Builder()
                    .request(chain.request())
                    .protocol(okhttp3.Protocol.HTTP_1_1)
                    .code(200)
                    .message("OK")
                    .header("Content-Type", "application/json")
                    .body(body.toResponseBody("application/json".toMediaType()))
                    .build()
            }.build()
            return AppleArtistArtProvider(Http(client))
        }
        // No shared title: the same-named Apple artist is not this one.
        assertNull(routed().art("Mariah Carey", listOf("Somebody Else's Hit")))
        // A shared title confirms it.
        assertEquals(
            "https://is1.mzstatic.com/a/1200x1200bb.jpg",
            routed().art("Mariah Carey", listOf("All I Want for Christmas Is You"))?.heroUrl,
        )
        // No evidence: name alone, as before.
        assertEquals(
            "https://is1.mzstatic.com/a/1200x1200bb.jpg",
            routed().art("Mariah Carey")?.heroUrl,
        )
    }

    @Test fun aPhotoWithoutAClip() {
        val html = page("""{"artistLogo":null,"artwork":{"dictionary":{"url":"https://x/{w}x{h}{c}.{f}","width":100,"height":100,"bgColor":"000000"}}}""")
        val art = provider.parse(html)!!
        assertNull(art.videoUrl)
        assertEquals(0xFF000000.toInt(), art.background)
    }

    @Test fun aPageWithoutAHeaderHasNoArt() {
        assertNull(provider.parse("<html>nothing here</html>"))
        assertNull(provider.parse(page("""{"title":"no header"}""")))
    }

    @Test fun namesMatchWhateverTheirCaseAndAccents() {
        assertEquals(normalizedName("Beyoncé"), normalizedName("BEYONCE"))
    }
}
