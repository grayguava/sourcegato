package com.grayguava.sourcegato.api.browse

import com.grayguava.sourcegato.api.Track

/**
 * One page of browse results. [continuation] is opaque: pass it back to the
 * same provider ([BrowseProvider.more]) to load the next page; never parse
 * or store it across sessions.
 */
public data class BrowsePage<T>(
    public val sourceId: String,
    public val items: List<T>,
    public val continuation: String? = null,
)

/**
 * One platform's browse surface: search, home, moods, artist and playlist
 * pages, watch queue, account. A provider implements only what its platform
 * offers; unsupported calls throw [com.grayguava.sourcegato.api.SourceException]
 * wrapping [com.grayguava.sourcegato.api.SourceError.Unsupported].
 *
 * Continuations are opaque and single-owner: tokens issued here go back to
 * this provider only. Results merge per source with attribution; dedupe
 * happens within a source only (the same song on two platforms is two
 * results, and grouping is the consumer UI's decision).
 */
public interface BrowseProvider {
    /** Stable platform id, stamped on every result. */
    public val id: String

    /** Search results for [query] under [filter]; first page. */
    public suspend fun search(query: String, filter: SearchFilter = SearchFilter.ALL): BrowsePage<SearchResult>

    /** Next search page for [continuation] from [search]/[more]. */
    public suspend fun moreSearch(continuation: String): BrowsePage<SearchResult>

    /** Live search suggestions for [input]. */
    public suspend fun suggestions(input: String): List<String>

    /** The home feed: shelves of tracks and cards. */
    public suspend fun home(): List<HomeShelf>

    /** Next page of a home shelf for [continuation] from [home]/[moreHome]. */
    public suspend fun moreHome(continuation: String): BrowsePage<ShelfItem>

    /** Server-defined mood/genre groups for browsing. */
    public suspend fun moodsAndGenres(): List<MoodGenreSection>

    /** The landing page for artist [browseId]. */
    public suspend fun artistPage(browseId: String): ArtistPage

    /**
     * A playlist page: its tracks, suggested tracks for when it runs out,
     * and the token for the next page of the playlist itself.
     */
    public suspend fun playlistPage(browseId: String): PlaylistPage

    /** Next page of a playlist for [continuation] from [playlistPage]/[morePlaylist]. */
    public suspend fun morePlaylist(continuation: String): BrowsePage<Track>

    /**
     * The queue that follows [track]: the platform's radio/mix for it.
     * [track] must belong to this provider (see [Track.sourceId]).
     */
    public suspend fun watchQueue(track: Track): List<Track>

    /** The signed-in account, or null when signed out. */
    public suspend fun account(): Account?

    /** Every identity the session can act as (own channel plus brand channels). */
    public suspend fun accountChannels(): List<AccountChannel>

    /** Playlists the signed-in account owns or follows. */
    public suspend fun userPlaylists(): List<UserPlaylist>

    /** Whether [browseId]'s page is saved in the library, and the id that changes it. */
    public suspend fun libraryState(browseId: String): LibraryState?

    /** Whether the artist at [browseId] is subscribed to, when the page offers it. */
    public suspend fun subscriptionState(browseId: String): SubscriptionState?

    /** Rates [track] on the signed-in account. [track] must belong to this provider. */
    public suspend fun rate(track: Track, status: LikeStatus)

    /** Subscribes/unsubscribes the session's channel identity to [channelId]. */
    public suspend fun setSubscribed(channelId: String, subscribed: Boolean)

    /** Creates a playlist; returns its new id. */
    public suspend fun createPlaylist(title: String, description: String? = null): String

    /** Deletes the playlist with [playlistId]. */
    public suspend fun deletePlaylist(playlistId: String)

    /** Appends [tracks] to the playlist; returns per-track results keyed by native id. */
    public suspend fun addToPlaylist(playlistId: String, tracks: List<Track>): Map<String, String>

    /**
     * Removes entries from the playlist. [entries] are (setVideoId, videoId)
     * pairs as the platform page presented them — playlist membership is by
     * entry, not by track, so the same track added twice is two entries.
     */
    public suspend fun removeFromPlaylist(playlistId: String, entries: List<Pair<String, String>>)

    /** Renames the playlist with [playlistId]. */
    public suspend fun renamePlaylist(playlistId: String, title: String)

    /** Sets who can see the playlist with [playlistId]. */
    public suspend fun setPlaylistPrivacy(playlistId: String, privacy: PlaylistPrivacy)
}

/** One playlist page: its tracks, follow-up suggestions, and library state. */
public data class PlaylistPage(
    public val sourceId: String,
    public val playlistId: String?,
    public val title: String?,
    public val songs: List<Track>,
    /** Tracks the platform suggests when this playlist runs out. */
    public val suggested: List<Track>,
    public val continuation: String? = null,
    public val libraryState: LibraryState? = null,
)
