package com.grayguava.sourcegato.api

/**
 * One playable track, as every platform module speaks it: the shared
 * primitive browse and stream surfaces exchange.
 *
 * Identity is two-part and stable: [sourceId] names the platform that owns
 * the track (`"youtube"`, `"local"`, a future service id), [nativeId] is that
 * platform's own id for it (a video id on YouTube). Stream resolution
 * dispatches on [sourceId]; a provider only ever resolves its own tracks.
 *
 * App-only state never enters this type: queue position/tier, smart-shuffle
 * membership, playback origin, local-file paths, playlist set-video-ids and
 * download format are the consumer's business. A consumer with a richer
 * track model adapts at its own boundary.
 */
public data class Track(
    public val sourceId: String,
    public val nativeId: String,
    public val title: String,
    public val artist: String,
    public val thumbnailUrl: String? = null,
    public val durationText: String? = null,
    public val artistId: String? = null,
    public val albumId: String? = null,
    public val albumName: String? = null,
    /** A video upload rather than the catalogue track. */
    public val isVideo: Boolean = false,
    /** Explicit-content state from the catalogue; null when the source does not say. */
    public val isExplicit: Boolean? = null,
) {
    /** [durationText] ("3:45") in milliseconds, or 0 when it is not one. */
    public val durationMs: Long get() = durationText.durationMillis()

    /** Stable full identity: `"<sourceId>:<nativeId>"`. */
    public val ref: String get() = "$sourceId:$nativeId"
}

/** [String] duration text ("M:SS" / "H:MM:SS") in milliseconds, or 0 when it is not one. */
public fun String?.durationMillis(): Long {
    val parts = this?.trim()?.takeIf { it.isNotEmpty() }?.split(":") ?: return 0L
    val numbers = parts.map { it.trim().toLongOrNull() ?: return 0L }
    val seconds = when (numbers.size) {
        2 -> numbers[0] * 60 + numbers[1]
        3 -> numbers[0] * 3_600 + numbers[1] * 60 + numbers[2]
        else -> return 0L
    }
    return (seconds * 1_000).coerceAtLeast(0L)
}
