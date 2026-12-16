package com.grayguava.sourcegato.api.metadata

/** One entry in a [SongInfoConfig]: a merge-priority [sourceId] (see [SongInfoSources]), and whether it may be asked. */
public data class SourceToggle(
    public val sourceId: String,
    public val enabled: Boolean = true,
)

/**
 * What the host app wants from the song-info service: which providers may be
 * asked, in what merge-priority order. The first enabled provider supplying
 * a field wins it; a caller-supplied album still outranks every provider.
 * Sources missing from [sources] are appended enabled in
 * [SongInfoSources.DEFAULT_ORDER] order; unknown ids are ignored.
 */
public data class SongInfoConfig(
    public val sources: List<SourceToggle> = SongInfoSources.DEFAULT_ORDER.map { SourceToggle(it) },
)
