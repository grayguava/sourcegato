package com.grayguava.sourcegato.api.artwork

/**
 * One cover lookup, scalar-in: everything a catalogue matches on, already in
 * the shape every source searches with ([title]/[artist] cleaned, one primary
 * artist). No track model: a caller with one extracts these fields itself.
 *
 * [durationMs] is the caller's exact length, or 0 when unknown yet.
 */
public data class CoverRequest(
    public val title: String,
    public val artist: String,
    public val album: String? = null,
    public val durationMs: Long = 0,
)

/**
 * What one catalogue had to say about a song, and which catalogue said it
 * ([sourceId] is the stable id, see [ArtworkSources]).
 *
 * Three answers rather than a nullable URL, because "no match here" and "the
 * song's own cover is the answer" are not the same thing: the first lets the
 * next source be asked, the second stops the search where it is.
 */
public sealed interface CoverAnswer {
    /** Stable id of the provider that supplied this answer. */
    public val sourceId: String

    /** A cover to show instead of the one the song came with. */
    public data class Found(
        override val sourceId: String,
        public val url: String,
    ) : CoverAnswer

    /** This catalogue's answer is the art already on screen. */
    public data class AlreadyThere(
        override val sourceId: String,
    ) : CoverAnswer

    /** No confident match here. */
    public data class None(
        override val sourceId: String,
    ) : CoverAnswer
}

/**
 * One catalogue a cover can come from.
 *
 * A source owns everything about its own answer: the request it makes, the
 * rules that decide a match, the size it asks for. A source that cannot be
 * reached throws rather than answering [CoverAnswer.None], so its silence is
 * never mistaken for "no cover exists".
 */
public interface CoverProvider {
    /** Stable id (see [ArtworkSources] for bundled ones); stamps every answer. */
    public val id: String

    public suspend fun cover(request: CoverRequest): CoverAnswer
}

/** Stable ids of the bundled cover sources. */
public object ArtworkSources {
    public const val APPLE: String = "apple"
    public const val YOUTUBE_MUSIC: String = "youtube_music"
    public const val DEEZER: String = "deezer"
    public const val COVER_ART_ARCHIVE: String = "cover_art_archive"

    /**
     * Default order when the caller supplies none. YouTube Music sits second,
     * as the point where "keep what the song came with" is decided: a catalogue
     * above it may replace the cover, one below it never will.
     */
    public val DEFAULT_ORDER: List<String> = listOf(APPLE, YOUTUBE_MUSIC, DEEZER, COVER_ART_ARCHIVE)
}

/**
 * What an artist-page header needs: a hero photograph (and, for some artists,
 * a looping video clip in its place) with the colour behind it already worked
 * out. [background] is ARGB, so a page can match it at once.
 */
public data class ArtistArt(
    public val heroUrl: String,
    public val heroAspect: Float,
    public val videoUrl: String?,
    public val background: Int,
    /** The wide (16:9) header clip, when the artist has one; play this in a full-bleed header. */
    public val wideVideoUrl: String? = null,
)

/** One artist-photo source: the header art for an artist's name, or null. */
public interface ArtistArtProvider {
    /** Stable id; bundled Apple art answers `"apple"`. */
    public val id: String

    /**
     * The header art for [artistName]. [evidenceTitles] is an optional
     * same-name guard: song titles the caller already knows belong to
     * this artist (e.g. from the page being shown); when supplied, a
     * source that can check them must find at least one on the artist it
     * matched, so a same-named different artist is rejected. Empty means
     * "no evidence", matching on the name alone.
     */
    public suspend fun art(artistName: String, evidenceTitles: List<String> = emptyList()): ArtistArt?

    /**
     * What is already known for [artistName] without asking, or null when
     * never asked (or when this source has none). Default null: a source
     * without a session cache has nothing to report.
     */
    public fun cached(artistName: String): ArtistArt? = null
}
