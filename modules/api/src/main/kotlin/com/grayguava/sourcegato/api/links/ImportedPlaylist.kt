package com.grayguava.sourcegato.api.links

/** One track of an imported playlist, as metadata only. */
public data class ImportedTrack(
    public val title: String,
    public val artist: String,
    /** Track length in seconds, when the source states it. */
    public val durationS: Long? = null,
)

/** A public playlist read from another service, as `:links` imported it. */
public data class ImportedPlaylist(
    public val title: String,
    public val tracks: List<ImportedTrack>,
    /** The playlist's cover image, when the source states one. */
    public val coverUrl: String? = null,
    /**
     * The source's stated total track count, when it states one. May exceed
     * [tracks].size when only an embedded prefix was readable.
     */
    public val totalTracks: Int? = null,
)
