package com.grayguava.sourcegato.api.video

import com.grayguava.sourcegato.api.Track
import com.grayguava.sourcegato.api.audio.StreamInfo
import com.grayguava.sourcegato.api.audio.StreamQuality
import com.grayguava.sourcegato.api.audio.TrackRef

/**
 * One platform's video streaming surface. Implementations resolve only
 * their own tracks: a [Track] whose [Track.sourceId] is not [id] is refused
 * with [com.grayguava.sourcegato.api.SourceException] wrapping
 * [com.grayguava.sourcegato.api.SourceError.Unsupported].
 */
public interface VideoSource {
    /** Stable platform id; must match the [Track.sourceId] it resolves. */
    public val id: String

    /** The video stream for [track] at [quality] (audio included, unless the platform says otherwise in [StreamInfo]). */
    public suspend fun videoStream(track: Track, quality: StreamQuality = StreamQuality.HIGH): StreamInfo

    /**
     * An adaptive pair for [track] at [quality]: separate video-only and
     * audio-only streams for muxing by the player.
     *
     * Default derives the pair from [videoStream] + the audio surface when
     * the platform also implements audio; providers without a separate
     * audio surface should override. Throws Unsupported by default so a
     * platform that only serves muxed streams fails loudly instead of
     * silently returning the same URL twice.
     */
    public suspend fun videoPair(
        track: Track,
        quality: StreamQuality = StreamQuality.HIGH,
    ): VideoPair = throw com.grayguava.sourcegato.api.SourceException(
        com.grayguava.sourcegato.api.SourceError.Unsupported("videoPair:$id"),
    )
}

/**
 * An adaptive video+audio pair: [video] carries picture (usually without
 * sound), [audio] carries sound. Either side may be null only when the
 * platform serves the other muxed; a pair with both null never happens.
 */
public data class VideoPair(
    public val video: StreamInfo? = null,
    public val audio: StreamInfo? = null,
)

/** Helpers shared by the stream surfaces: building a [TrackRef] from a [Track]. */
public fun Track.ref(): TrackRef = TrackRef(sourceId, nativeId)
