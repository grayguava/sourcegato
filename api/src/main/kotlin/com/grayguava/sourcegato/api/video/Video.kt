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
}

/** Helpers shared by the stream surfaces: building a [TrackRef] from a [Track]. */
public fun Track.ref(): TrackRef = TrackRef(sourceId, nativeId)
