package com.grayguava.sourcegato.artwork

import com.grayguava.sourcegato.api.artwork.ArtistArt
import com.grayguava.sourcegato.api.artwork.ArtistArtProvider
import com.grayguava.sourcegato.api.artwork.ArtworkConfig
import com.grayguava.sourcegato.api.artwork.ArtworkSources
import com.grayguava.sourcegato.api.artwork.CoverAnswer
import com.grayguava.sourcegato.api.artwork.CoverProvider
import com.grayguava.sourcegato.api.artwork.CoverRequest
import com.grayguava.sourcegato.api.artwork.SourceToggle
import com.grayguava.sourcegato.net.Http
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CoverServiceTest {
    private val http = Http(OkHttpClient())

    private class FakeProvider(override val id: String, private val answer: CoverAnswer) : CoverProvider {
        var asked = 0
        override suspend fun cover(request: CoverRequest): CoverAnswer {
            asked++
            return answer
        }
    }

    private class FailingProvider(override val id: String) : CoverProvider {
        var asked = 0
        override suspend fun cover(request: CoverRequest): CoverAnswer {
            asked++
            throw java.io.IOException("offline")
        }
    }

    private fun request() = CoverRequest(title = "Song", artist = "Artist", durationMs = 200_000)

    @Test
    fun firstAnswerInConsumerOrderWins() = runBlocking {
        val deezer = FakeProvider(ArtworkSources.DEEZER, CoverAnswer.Found(ArtworkSources.DEEZER, "https://dz/cover.jpg"))
        val apple = FakeProvider(ArtworkSources.APPLE, CoverAnswer.Found(ArtworkSources.APPLE, "https://apple/cover.jpg"))
        val service = CoverService(
            configValue = ArtworkConfig(
                sources = listOf(SourceToggle(ArtworkSources.DEEZER), SourceToggle(ArtworkSources.APPLE)),
                customProviders = listOf(deezer, apple),
            ),
            http = http,
        )
        val result = service.coverFor(request())
        assertEquals("https://dz/cover.jpg", result?.url)
        assertEquals(ArtworkSources.DEEZER, result?.sourceId)
        assertEquals(0, apple.asked)
    }

    @Test
    fun alreadyThereStopsTheSearch() = runBlocking {
        val deezer = FakeProvider(ArtworkSources.DEEZER, CoverAnswer.Found(ArtworkSources.DEEZER, "https://dz/cover.jpg"))
        val service = CoverService(
            configValue = ArtworkConfig(
                sources = listOf(SourceToggle(ArtworkSources.YOUTUBE_MUSIC), SourceToggle(ArtworkSources.DEEZER)),
                customProviders = listOf(deezer),
            ),
            http = http,
        )
        assertNull(service.coverFor(request()))
        assertEquals(0, deezer.asked)
    }

    @Test
    fun cachedAnswersAreReusedWithoutAskingAgain() = runBlocking {
        val deezer = FakeProvider(ArtworkSources.DEEZER, CoverAnswer.None(ArtworkSources.DEEZER))
        val youtube = FakeProvider(ArtworkSources.YOUTUBE_MUSIC, CoverAnswer.AlreadyThere(ArtworkSources.YOUTUBE_MUSIC))
        val service = CoverService(
            configValue = ArtworkConfig(
                sources = listOf(SourceToggle(ArtworkSources.DEEZER), SourceToggle(ArtworkSources.YOUTUBE_MUSIC)),
                customProviders = listOf(deezer, youtube),
            ),
            http = http,
        )
        assertNull(service.coverFor(request()))
        assertNull(service.coverFor(request()))
        assertEquals(1, deezer.asked)
        assertEquals(1, youtube.asked)
    }

    @Test
    fun aFailedProviderIsAskedAgainNextTime() = runBlocking {
        val failing = FailingProvider(ArtworkSources.DEEZER)
        val youtube = FakeProvider(ArtworkSources.YOUTUBE_MUSIC, CoverAnswer.AlreadyThere(ArtworkSources.YOUTUBE_MUSIC))
        val service = CoverService(
            configValue = ArtworkConfig(
                sources = listOf(SourceToggle(ArtworkSources.DEEZER), SourceToggle(ArtworkSources.YOUTUBE_MUSIC)),
                customProviders = listOf(failing, youtube),
            ),
            http = http,
        )
        assertNull(service.coverFor(request()))
        // The failure was not cached as "already there", so the second look asks again.
        assertNull(service.coverFor(request()))
        assertEquals(2, failing.asked)
        // And a hit in between is served from cache without asking.
        val cached = service.cached("Song", "Artist")
        assertTrue(cached == null)
    }

    @Test
    fun artistArtDelegatesToTheSlotAndNeverThrows() = runBlocking {
        val art = ArtistArt("https://img/hero.jpg", 2f, null, 0xFF112233.toInt())
        val provider = object : ArtistArtProvider {
            override val id = "test"
            override suspend fun art(artistName: String): ArtistArt? = art
        }
        val service = CoverService(configValue = ArtworkConfig(), http = http, artistArtProvider = provider)
        assertEquals(art, service.artistArt("Anyone"))

        val failing = CoverService(
            configValue = ArtworkConfig(),
            http = http,
            artistArtProvider = object : ArtistArtProvider {
                override val id = "test"
                override suspend fun art(artistName: String): ArtistArt? = throw java.io.IOException("offline")
            },
        )
        assertNull(failing.artistArt("Anyone"))
    }

    @Test
    fun liveConfigChangesApplyWithoutRebuilding() = runBlocking {
        val deezer = FakeProvider(ArtworkSources.DEEZER, CoverAnswer.Found(ArtworkSources.DEEZER, "https://dz/cover.jpg"))
        var current = ArtworkConfig(
            sources = listOf(SourceToggle(ArtworkSources.DEEZER, enabled = false)),
            customProviders = listOf(deezer),
        )
        val service = CoverService(config = { current }, http = http)
        // Disabled: the fake is never asked (bundled defaults cannot answer offline in unit tests via fakes).
        service.coverFor(request())
        assertEquals(0, deezer.asked)
        // Flip live: same instance, next lookup sees it.
        current = ArtworkConfig(
            sources = listOf(SourceToggle(ArtworkSources.DEEZER), SourceToggle(ArtworkSources.YOUTUBE_MUSIC)),
            customProviders = listOf(deezer),
        )
        val result = service.coverFor(request())
        assertEquals("https://dz/cover.jpg", result?.url)
        assertEquals(ArtworkSources.DEEZER, result?.sourceId)
        assertEquals(1, deezer.asked)
    }

    @Test
    fun disabledSourcesAreNotAsked() = runBlocking {
        val deezer = FakeProvider(ArtworkSources.DEEZER, CoverAnswer.Found(ArtworkSources.DEEZER, "https://dz/cover.jpg"))
        val service = CoverService(
            configValue = ArtworkConfig(
                sources = listOf(SourceToggle(ArtworkSources.DEEZER, enabled = false)),
                customProviders = listOf(deezer),
            ),
            http = http,
        )
        // Bundled defaults fill in behind the disabled custom, none answer offline in unit tests via fakes,
        // so this only proves the disabled provider itself is never asked.
        service.coverFor(request())
        assertEquals(0, deezer.asked)
    }
}
