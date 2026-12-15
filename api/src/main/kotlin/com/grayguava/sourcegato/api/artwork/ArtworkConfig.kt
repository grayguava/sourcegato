package com.grayguava.sourcegato.api.artwork

/** One entry in the consumer-owned cover order: a stable source id, on or off. */
public data class SourceToggle(
    public val sourceId: String,
    public val enabled: Boolean = true,
)

/**
 * Provider priority is the consumer's: an ordered, enable/disable-able list
 * of stable source ids, plus optional custom providers merged after the
 * bundled ones. A source not listed here is appended enabled in
 * [ArtworkSources.DEFAULT_ORDER] order; unknown ids are ignored, duplicates
 * keep the first occurrence. The library never invents an order of its own
 * beyond that append rule.
 */
public data class ArtworkConfig(
    public val sources: List<SourceToggle> = ArtworkSources.DEFAULT_ORDER.map { SourceToggle(it) },
    public val customProviders: List<CoverProvider> = emptyList(),
)
