package com.grayguava.sourcegato.api.metadata

/** One song-info lookup, as scalars: the identity every catalogue matches on. */
public data class SongInfoQuery(
    val videoId: String,
    val title: String,
    val artist: String,
    val albumName: String? = null,
    /** Effective track length in ms (caller supplied or parsed from duration text), 0 when unknown. */
    val durationMs: Long = 0,
    /** Lower or upper case country code for catalogue storefronts; empty or invalid means US. */
    val country: String = "",
)

/** The bundled song-info providers, by stable id. Ids never change; labels are the host app's business. */
public object SongInfoSources {
    public const val YOUTUBE: String = "youtube"
    public const val APPLE: String = "apple"
    public const val MUSICBRAINZ: String = "musicbrainz"

    /** Merge priority order: YouTube first where it has an opinion, then Apple, then MusicBrainz. */
    public val DEFAULT_ORDER: List<String> = listOf(YOUTUBE, APPLE, MUSICBRAINZ)
}

/**
 * A song-info source. Implementations return only the fields they can supply
 * (a partial [SongInfo]); the service merges partials and stamps each field
 * with the winning provider's id. [id] is the provider's stable place in
 * merge priority when listed after the bundled ids.
 */
public interface SongInfoProvider {
    public val id: String

    /** This provider's partial info for [query], or null when it has none. Throwing counts as failure. */
    public suspend fun info(query: SongInfoQuery): SongInfo?
}
