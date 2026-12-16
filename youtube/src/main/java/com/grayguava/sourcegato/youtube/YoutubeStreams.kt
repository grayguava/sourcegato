package com.grayguava.sourcegato.youtube

import com.grayguava.sourcegato.api.SourceError
import com.grayguava.sourcegato.api.SourceException
import com.grayguava.sourcegato.api.Track
import com.grayguava.sourcegato.api.audio.AudioSource
import com.grayguava.sourcegato.api.audio.StreamInfo
import com.grayguava.sourcegato.api.audio.StreamQuality
import com.grayguava.sourcegato.api.video.VideoSource
import java.io.IOException

/** Ceilings per [StreamQuality], in kbps. */
public fun StreamQuality.maxKbps(): Int = when (this) {
    StreamQuality.LOW -> 64
    StreamQuality.MEDIUM -> 128
    StreamQuality.HIGH -> 192
    StreamQuality.LOSSLESS -> Int.MAX_VALUE
}

/**
 * The `api/audio` + `api/video` surfaces for YouTube, over one
 * [StreamResolver] instance. The resolver walks its player clients, then
 * InnerTubeX, then NewPipe extraction; this facade maps its
 * `Stream(url, kbps, mime)` onto [StreamInfo] and refuses foreign tracks
 * before any request is sent.
 *
 * [qualityCeiling] is consulted per resolve (live settings apply next
 * lookup); downloads pass their own ceiling explicitly via [download].
 */
public class YoutubeStreams(
    private val resolver: StreamResolver,
    private val qualityCeiling: () -> Int = { StreamQuality.HIGH.maxKbps() },
) : AudioSource, VideoSource {

    override val id: String = YOUTUBE_SOURCE_ID

    override suspend fun stream(track: Track, quality: StreamQuality): StreamInfo {
        requireOwned(track)
        val ceiling = minOf(quality.maxKbps(), qualityCeiling())
        return resolve(track.nativeId, ceiling).toInfo()
    }

    override suspend fun videoStream(track: Track, quality: StreamQuality): StreamInfo {
        requireOwned(track)
        // The resolver's walk is audio-first (its probe and ranking are tuned
        // for audio formats); YouTube Music video rows resolve through the
        // same player walk. A dedicated video ladder is a later refinement.
        val ceiling = minOf(quality.maxKbps(), qualityCeiling())
        return resolve(track.nativeId, ceiling).toInfo()
    }

    /**
     * A kept file rather than a streamed one: the download ladder (Opus
     * app-private, AAC when [requireM4a]). Does not touch the playback cache.
     */
    public suspend fun download(
        track: Track,
        maxKbps: Int,
        requireM4a: Boolean = false,
    ): StreamInfo {
        requireOwned(track)
        return runCatchingStream { resolver.resolveForDownload(track.nativeId, maxKbps, requireM4a) }.toInfo()
    }

    /** The media-fetch headers a resolved URL needs (its minting client's identity). */
    public fun mediaHeadersFor(url: String): Map<String, String> = resolver.mediaHeadersFor(url)

    /** Forgets every recorded verdict; call on sign-in/sign-out (see [StreamResolver.onSessionChanged]). */
    public fun onSessionChanged(): Unit = resolver.onSessionChanged()

    /** Feeds a playback refusal back so the minting client is stood down (see [StreamResolver.onPlaybackRefused]). */
    public fun onPlaybackRefused(url: String, responseCode: Int): Unit =
        resolver.onPlaybackRefused(url, responseCode)

    /** YouTube's loudness figure for [track], in dB, when stated. */
    public fun loudnessDbFor(track: Track): Double? =
        if (track.sourceId == YOUTUBE_SOURCE_ID) resolver.loudnessDbFor(track.nativeId) else null

    private fun StreamResolver.Stream.toInfo(): StreamInfo = StreamInfo(
        url = url,
        mimeType = mimeType,
        bitrateKbps = kbps,
        contentLength = null,
    )

    private suspend fun resolve(nativeId: String, ceilingKbps: Int): StreamResolver.Stream {
        // The resolver's playback walk ranks by its configured ceiling; when
        // the caller asks for less, the walk still returns its best probed
        // stream — the ceiling shapes ranking, it does not hard-cap. Kept
        // honest here: StreamInfo reports what was actually minted.
        // `resolver.resolve` returns the URL; the probed details ride along
        // in the resolver's own Stream via its internal walk — recover them
        // from the served map the resolver keeps.
        val url = runCatchingStream { resolver.resolve(nativeId) }
        val served = resolver.servedStream(nativeId)
        return served ?: StreamResolver.Stream(url, 0, "")
    }

    private suspend fun <T> runCatchingStream(block: suspend () -> T): T =
        try {
            block()
        } catch (e: StreamResolver.PermanentlyUnplayableException) {
            throw SourceException(SourceError.Unavailable(e.message ?: "unavailable"))
        } catch (e: Innertube.UnplayableException) {
            throw SourceException(
                if (e.looksLikeBotCheck) SourceError.BotCheck else SourceError.Unavailable(e.message ?: "unavailable"),
            )
        } catch (e: IOException) {
            throw SourceException(SourceError.Offline)
        }

    private fun requireOwned(track: Track) {
        if (track.sourceId != YOUTUBE_SOURCE_ID) {
            throw SourceException(SourceError.Unsupported("stream:$id:${track.sourceId}"))
        }
    }
}
