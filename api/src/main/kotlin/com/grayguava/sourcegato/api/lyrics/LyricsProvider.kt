package com.grayguava.sourcegato.api.lyrics

/** One lyrics lookup, as scalars: the identity every catalogue matches on. */
public data class LyricsQuery(
    val videoId: String,
    val title: String,
    val artist: String,
    /** The track's length in ms, or 0 when unknown. */
    val durationMs: Long,
)

/**
 * A lyrics source the host app supplies itself. [id] is its place in a
 * [LyricsConfig]: listed in `sources` it is asked in that position, like a
 * bundled source.
 */
public interface LyricsProvider {
    public val id: String

    /** The lyrics for [query], or null when this source has none. */
    public suspend fun lyrics(query: LyricsQuery): Lyrics?
}
