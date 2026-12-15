package com.grayguava.sourcegato.artwork

import com.grayguava.sourcegato.api.artwork.ArtworkConfig
import com.grayguava.sourcegato.api.artwork.ArtworkSources
import com.grayguava.sourcegato.api.artwork.CoverAnswer
import com.grayguava.sourcegato.api.artwork.CoverProvider
import com.grayguava.sourcegato.api.artwork.CoverRequest
import com.grayguava.sourcegato.net.Http
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CoverSourcesCompletenessTest {
    /**
     * Every bundled id has a provider in the default order, answers with its
     * own id, and stops at YouTube Music exactly where the order says it should.
     */
    @Test
    fun everyBundledSourceAnswersWithItsOwnId() = runBlocking {
        val bundled = listOf(
            ArtworkSources.APPLE,
            ArtworkSources.YOUTUBE_MUSIC,
            ArtworkSources.DEEZER,
            ArtworkSources.COVER_ART_ARCHIVE,
        )
        assertEquals(bundled, ArtworkSources.DEFAULT_ORDER)

        val asked = mutableListOf<String>()
        val probes = bundled.map { id ->
            object : CoverProvider {
                override val id = id
                override suspend fun cover(request: CoverRequest): CoverAnswer {
                    asked += id
                    return if (id == ArtworkSources.YOUTUBE_MUSIC) CoverAnswer.AlreadyThere(id) else CoverAnswer.None(id)
                }
            }
        }
        val service = CoverService(
            config = ArtworkConfig(customProviders = probes),
            http = Http(OkHttpClient()),
        )
        // Apple (duration-gated fake still answers None): nothing matches, YouTube Music stops it there.
        val result = service.coverFor(CoverRequest(title = "Song", artist = "Artist", durationMs = 200_000, existingUrl = "https://img/own.jpg"))
        assertEquals(null, result)
        assertTrue("Deezer and archive sit below YouTube Music and are never reached", asked.none { it == ArtworkSources.DEEZER || it == ArtworkSources.COVER_ART_ARCHIVE })
    }
}
