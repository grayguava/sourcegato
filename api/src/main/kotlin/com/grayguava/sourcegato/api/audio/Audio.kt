package com.grayguava.sourcegato.api.audio

import com.grayguava.sourcegato.api.Track

/** How a stream should be picked, as the consumer states it. */
public enum class StreamQuality { LOW, MEDIUM, HIGH, LOSSLESS }

/**
 * One resolved media stream: where the bytes are, how to ask for them, and
 * what they are. [expiresAtMs] is epoch ms when known; signed URLs die, so
 * consumers re-resolve rather than persist.
 *
 * [loudnessDb] is the platform's loudness normalization value for this
 * format, when it states one (playback gain compensation is the consumer's
 * to apply).
 */
public data class StreamInfo(
    public val url: String,
    public val headers: Map<String, String> = emptyMap(),
    public val expiresAtMs: Long? = null,
    public val mimeType: String? = null,
    public val codec: String? = null,
    public val bitrateKbps: Int? = null,
    public val contentLength: Long? = null,
    public val loudnessDb: Double? = null,
    /** Picture height in pixels for video-carrying streams; null for audio-only. */
    public val heightPx: Int? = null,
    /** Picture width in pixels for video-carrying streams; null when unstated. */
    public val widthPx: Int? = null,
    /** Frames per second for video-carrying streams; null when unstated. */
    public val fps: Int? = null,
)

/** A reference to one track on one platform, resolved by its owner. */
public data class TrackRef(
    public val sourceId: String,
    public val nativeId: String,
)

/**
 * One platform's audio streaming surface. Implementations resolve only
 * their own tracks: a [Track] whose [Track.sourceId] is not [id] is refused
 * with [com.grayguava.sourcegato.api.SourceException] wrapping
 * [com.grayguava.sourcegato.api.SourceError.Unsupported] — the router
 * dispatches by `sourceId`, so crossing wires is a bug the type system
 * cannot catch but the contract forbids.
 */
public interface AudioSource {
    /** Stable platform id; must match the [Track.sourceId] it resolves. */
    public val id: String

    /** The audio stream for [track] at [quality]. */
    public suspend fun stream(track: Track, quality: StreamQuality = StreamQuality.HIGH): StreamInfo
}
