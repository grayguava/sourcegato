package com.grayguava.sourcegato.api.artwork

/**
 * A looping animated cover for a song: the clip plus how the player opens
 * it. [url] is a direct media file (mp4) or, when [transport] is `"hls"`,
 * an HLS playlist. [sourceId] names the catalogue that supplied it.
 */
public data class AnimatedCover(
    public val url: String,
    public val sourceId: String,
    /** `"hls"` when [url] is a packaged playlist, null for a direct file. */
    public val transport: String? = null,
    /** The matched title/artist/album, as the source stated them. */
    public val title: String? = null,
    public val artist: String? = null,
    public val album: String? = null,
    /** A sharp still frame from the same clip, for showing while it prepares. */
    public val posterUrl: String? = null,
)

/** One animated-cover catalogue a loop can come from. */
public interface AnimatedCoverProvider {
    /** Stable id (see [ArtworkSources] for bundled ones); stamps every answer. */
    public val id: String

    /** The loop for [request], or null when this catalogue has none (or no confident match). */
    public suspend fun animated(request: CoverRequest): AnimatedCover?
}

/** Stable ids of the bundled animated-cover sources. */
public object AnimatedCoverSources {
    public const val APPLE: String = "apple"
    public const val TIDAL: String = "tidal"
    public const val COMMUNITY: String = "community"

    /** Default order when the caller supplies none. */
    public val DEFAULT_ORDER: List<String> = listOf(APPLE, TIDAL, COMMUNITY)
}

/**
 * Consumer-owned animated-cover configuration, mirroring [ArtworkConfig]:
 * an ordered, enable/disable-able source list plus custom providers merged
 * after the bundled ones. Unlisted bundled sources are appended enabled in
 * [AnimatedCoverSources.DEFAULT_ORDER] order.
 */
public data class AnimatedCoverConfig(
    public val sources: List<SourceToggle> = AnimatedCoverSources.DEFAULT_ORDER.map { SourceToggle(it) },
    public val customProviders: List<AnimatedCoverProvider> = emptyList(),
)
