package com.grayguava.sourcegato.api

import com.grayguava.sourcegato.api.audio.AudioSource
import com.grayguava.sourcegato.api.audio.StreamInfo
import com.grayguava.sourcegato.api.audio.StreamQuality
import com.grayguava.sourcegato.api.video.VideoSource
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class StreamRouterTest {

    private class FakeAudio : AudioSource {
        override val id = "fake"
        var askedFor: String? = null
        override suspend fun stream(track: Track, quality: StreamQuality): StreamInfo {
            askedFor = track.nativeId
            return StreamInfo(url = "https://cdn/fake/${track.nativeId}", mimeType = "audio/webm")
        }
    }

    private class FakeVideo : VideoSource {
        override val id = "fake"
        override suspend fun videoStream(track: Track, quality: StreamQuality): StreamInfo =
            StreamInfo(url = "https://cdn/fake/${track.nativeId}.mp4", mimeType = "video/mp4")
    }

    private val owned = Track(sourceId = "fake", nativeId = "abc123", title = "Song", artist = "Artist")
    private val foreign = Track(sourceId = "youtube", nativeId = "xyz789", title = "Song", artist = "Artist")

    @Test
    fun ownedTrackRoutesToItsSource() = runBlocking {
        val audio = FakeAudio()
        val router = StreamRouter(audioSources = listOf(audio), videoSources = listOf(FakeVideo()))
        val info = router.audio(owned)
        assertEquals("abc123", audio.askedFor)
        assertEquals("https://cdn/fake/abc123", info.url)
        assertEquals("audio/webm", info.mimeType)

        val video = router.video(owned)
        assertEquals("https://cdn/fake/abc123.mp4", video.url)
    }

    @Test
    fun foreignTrackFailsAsUnsupported() = runBlocking {
        val router = StreamRouter(audioSources = listOf(FakeAudio()), videoSources = listOf(FakeVideo()))
        val audioError = try {
            router.audio(foreign)
            null
        } catch (e: SourceException) {
            e.error
        }
        assertTrue("expected Unsupported, got $audioError", audioError is SourceError.Unsupported)
        assertTrue("operation ${(audioError as SourceError.Unsupported).operation}, want audio:youtube",
            audioError.operation == "audio:youtube")

        val videoError = try {
            router.video(foreign)
            null
        } catch (e: SourceException) {
            e.error
        }
        assertTrue("expected Unsupported, got $videoError", videoError is SourceError.Unsupported)
    }

    @Test
    fun trackRefRoundTripsIdentity() {
        assertEquals(TrackRefLike("fake", "abc123"), TrackRefLike(owned.sourceId, owned.nativeId))
        assertEquals("fake:abc123", owned.ref)
    }

    private data class TrackRefLike(val sourceId: String, val nativeId: String)
}
