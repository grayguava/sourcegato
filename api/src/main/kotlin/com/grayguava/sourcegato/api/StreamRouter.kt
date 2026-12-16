package com.grayguava.sourcegato.api

import com.grayguava.sourcegato.api.audio.AudioSource
import com.grayguava.sourcegato.api.audio.StreamInfo
import com.grayguava.sourcegato.api.audio.StreamQuality
import com.grayguava.sourcegato.api.video.VideoSource

/**
 * A stream/browse failure carrying its normalised [SourceError], so callers
 * branch on the sealed type instead of parsing messages. Providers throw
 * this (or let it propagate); the router throws it for unowned tracks.
 */
public class SourceException(public val error: SourceError) : IllegalStateException(error.toString())

/**
 * Dispatches stream requests to the platform that owns the track, by
 * [Track.sourceId]. This is routing logic over the interfaces, not an
 * engine: the consumer wires the providers it wants and builds one router
 * from them. A track whose source has no wired provider fails as
 * [SourceException] wrapping [SourceError.Unsupported] naming the operation.
 */
public class StreamRouter(
    audioSources: List<AudioSource> = emptyList(),
    videoSources: List<VideoSource> = emptyList(),
) {
    private val audioById: Map<String, AudioSource> = audioSources.associateBy { it.id }
    private val videoById: Map<String, VideoSource> = videoSources.associateBy { it.id }

    /** The audio stream for [track] at [quality], resolved by its owner. */
    public suspend fun audio(track: Track, quality: StreamQuality = StreamQuality.HIGH): StreamInfo {
        val source = audioById[track.sourceId]
            ?: throw SourceException(SourceError.Unsupported("audio:${track.sourceId}"))
        return source.stream(track, quality)
    }

    /** The video stream for [track] at [quality], resolved by its owner. */
    public suspend fun video(track: Track, quality: StreamQuality = StreamQuality.HIGH): StreamInfo {
        val source = videoById[track.sourceId]
            ?: throw SourceException(SourceError.Unsupported("video:${track.sourceId}"))
        return source.videoStream(track, quality)
    }
}
