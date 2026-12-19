package com.grayguava.sourcegato.youtube

import com.grayguava.sourcegato.api.SourceError
import com.grayguava.sourcegato.api.SourceException
import com.grayguava.sourcegato.api.Track
import com.grayguava.sourcegato.api.audio.AudioSource
import com.grayguava.sourcegato.api.audio.StreamInfo
import com.grayguava.sourcegato.api.audio.StreamQuality
import com.grayguava.sourcegato.api.video.VideoSource

/** Ceilings per [StreamQuality], in kbps. */
public fun StreamQuality.maxKbps(): Int = when (this) {
    StreamQuality.LOW -> 64
    StreamQuality.MEDIUM -> 128
    StreamQuality.HIGH -> 192
    StreamQuality.LOSSLESS -> Int.MAX_VALUE
}

/** Height ceilings per [StreamQuality], in pixels (0 = no ceiling). */
public fun StreamQuality.maxHeightPx(): Int = when (this) {
    StreamQuality.LOW -> 360
    StreamQuality.MEDIUM -> 540
    StreamQuality.HIGH -> 1080
    StreamQuality.LOSSLESS -> 0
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
        return resolve(track.nativeId, ceiling).toInfo(track.nativeId)
    }

    override suspend fun videoStream(track: Track, quality: StreamQuality): StreamInfo {
        requireOwned(track)
        // Muxed progressive ladder (resolution/codec ranked, probed like
        // audio), not the audio walk: a video row must carry picture.
        val maxHeight = minOf(quality.maxHeightPx(), resolver.maxHeightFor(qualityCeilingQuality()))
        return resolver.resolveVideoStream(track.nativeId, maxHeight).toInfo(track.nativeId)
    }

    override suspend fun videoPair(track: Track, quality: StreamQuality): com.grayguava.sourcegato.api.video.VideoPair {
        requireOwned(track)
        // The YouTube ladder is muxed: the video stream already carries
        // audio, so the audio side stays null. Resolving a second audio
        // stream here would only make a merging consumer download the
        // same sound twice.
        val video = videoStream(track, quality)
        return com.grayguava.sourcegato.api.video.VideoPair(video = video, audio = null)
    }

    private fun qualityCeilingQuality(): StreamQuality = when {
        qualityCeiling() <= 64 -> StreamQuality.LOW
        qualityCeiling() <= 128 -> StreamQuality.MEDIUM
        qualityCeiling() >= Int.MAX_VALUE -> StreamQuality.LOSSLESS
        else -> StreamQuality.HIGH
    }

    /**
     * A kept file rather than a streamed one: the download ladder (Opus
     * app-private, AAC when [requireM4a]). Does not touch the playback cache.
     * Errors are already mapped to [SourceException] inside the resolver.
     */
    public suspend fun download(
        track: Track,
        maxKbps: Int,
        requireM4a: Boolean = false,
    ): StreamInfo {
        requireOwned(track)
        return resolver.resolveForDownload(track.nativeId, maxKbps, requireM4a).toInfo(track.nativeId)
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

    private fun StreamResolver.Stream.toInfo(nativeId: String? = null): StreamInfo = StreamInfo(
        url = url,
        headers = resolver.mediaHeadersFor(url),
        expiresAtMs = resolver.urlExpiresAtMs(url),
        mimeType = mimeType,
        codec = codec ?: codecOf(mimeType),
        bitrateKbps = kbps.takeIf { it > 0 },
        contentLength = resolver.urlContentLength(url),
        loudnessDb = nativeId?.let { resolver.loudnessDbFor(it) },
        heightPx = heightPx,
        widthPx = widthPx,
        fps = fps,
    )

    private fun codecOf(mimeType: String): String? = when {
        "opus" in mimeType -> "opus"
        "mp4a" in mimeType || "aac" in mimeType -> "aac"
        "vorbis" in mimeType -> "vorbis"
        else -> null
    }

    private suspend fun resolve(nativeId: String, ceilingKbps: Int): StreamResolver.Stream {
        // The resolver's playback walk ranks by its configured ceiling; when
        // the caller asks for less, the walk still returns its best probed
        // stream — the ceiling shapes ranking, it does not hard-cap. Kept
        // honest here: StreamInfo reports what was actually minted.
        // Errors are already mapped to SourceException inside the resolver.
        return resolver.resolveStream(nativeId)
    }

    private fun requireOwned(track: Track) {
        if (track.sourceId != YOUTUBE_SOURCE_ID) {
            throw SourceException(SourceError.Unsupported("stream:$id:${track.sourceId}"))
        }
    }
}
