package com.grayguava.sourcegato.songinfo

import com.grayguava.sourcegato.api.metadata.SongCredit
import com.grayguava.sourcegato.api.metadata.SongInfo
import com.grayguava.sourcegato.api.metadata.SongInfoConfig
import com.grayguava.sourcegato.api.metadata.SongInfoProvider
import com.grayguava.sourcegato.api.metadata.SongInfoQuery
import com.grayguava.sourcegato.api.metadata.SongInfoSources
import com.grayguava.sourcegato.api.metadata.SourceToggle
import com.grayguava.sourcegato.api.metadata.compactCount
import com.grayguava.sourcegato.net.Http
import java.io.IOException
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SongInfoServiceTest {
    @Test fun mergeStampsEveryFieldWithItsProvider() {
        val attempts = linkedMapOf<String, Result<SongInfo?>>(
            SongInfoSources.YOUTUBE to Result.failure(IOException("down")),
            SongInfoSources.APPLE to Result.success(
                SongInfo(album = "Apple Album", releaseDate = "2020-01-01", lengthMs = 200_000),
            ),
            SongInfoSources.MUSICBRAINZ to Result.success(
                SongInfo(
                    album = "MB Album",
                    releaseDate = "2019-01-01",
                    credits = listOf(SongCredit("Performed by", listOf("Someone"))),
                ),
            ),
        )
        val merged = mergeSongInfo(albumName = null, effectiveLengthMs = 0, attempts = attempts)
        assertEquals("Apple Album", merged.album)
        assertEquals(SongInfoSources.APPLE, merged.albumSourceId)
        assertEquals("2020-01-01", merged.releaseDate)
        assertEquals(SongInfoSources.APPLE, merged.releaseDateSourceId)
        assertEquals(200_000L, merged.lengthMs)
        assertEquals(SongInfoSources.APPLE, merged.lengthSourceId)
        assertEquals(listOf(SongCredit("Performed by", listOf("Someone"))), merged.credits)
        assertEquals(SongInfoSources.MUSICBRAINZ, merged.creditsSourceId)
        // YouTube failed and plays are still missing, so it stays retryable.
        assertEquals(setOf(SongInfoSources.YOUTUBE), merged.failed)
    }

    @Test fun callerAlbumWinsAndCarriesNoProvider() {
        val attempts = mapOf(
            SongInfoSources.APPLE to Result.success(SongInfo(album = "Apple Album")),
        )
        val merged = mergeSongInfo(albumName = "Mine", effectiveLengthMs = 180_000, attempts = attempts)
        assertEquals("Mine", merged.album)
        assertEquals(null, merged.albumSourceId)
        assertEquals(null, merged.lengthSourceId)
    }

    @Test fun localIdsShortCircuitWithoutProviders() {
        val service = SongInfoService(Http(OkHttpClient()))
        val info = runBlocking {
            service.load(
                videoId = "local:42",
                title = "Local Song",
                artist = "Local Artist",
                albumName = "Local Album",
                durationMs = 190_000,
            )
        }
        assertEquals("Local Album", info.album)
        assertEquals(190_000L, info.lengthMs)
        assertTrue(info.failed.isEmpty())
    }

    @Test fun configReordersAndDisablesProvidersLive() {
        // Custom ids: bundled ids route to the real providers, which need network.
        val alpha = object : SongInfoProvider {
            override val id = "alpha"
            override suspend fun info(query: SongInfoQuery): SongInfo? = SongInfo(album = "Alpha Album")
        }
        val beta = object : SongInfoProvider {
            override val id = "beta"
            override suspend fun info(query: SongInfoQuery): SongInfo? = SongInfo(album = "Beta Album")
        }
        var current = SongInfoConfig(
            sources = listOf(
                SourceToggle("beta"),
                SourceToggle("alpha", enabled = false),
            ),
        )
        val service = SongInfoService(config = { current }, http = Http(OkHttpClient()), customProviders = listOf(alpha, beta))
        val first = runBlocking {
            service.load(videoId = "v1", title = "Song", artist = "Artist", durationMs = 200_000)
        }
        assertEquals("Beta Album", first.album)
        assertEquals("beta", first.albumSourceId)

        current = SongInfoConfig(
            sources = listOf(
                SourceToggle("alpha"),
                SourceToggle("beta"),
            ),
        )
        val second = runBlocking {
            service.load(videoId = "v1", title = "Song", artist = "Artist", durationMs = 200_000)
        }
        assertEquals("Alpha Album", second.album)
        assertEquals("alpha", second.albumSourceId)
    }

    @Test fun compactCountTruncatesLikeYouTube() {
        assertEquals("950", compactCount("950"))
        assertEquals("1.2K", compactCount("1234"))
        assertEquals("999K", compactCount("999999"))
        assertEquals("2.3M", compactCount("2345678"))
        assertEquals("not a count", compactCount("not a count"))
    }
}
