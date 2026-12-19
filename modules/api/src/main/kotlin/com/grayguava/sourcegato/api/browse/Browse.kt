package com.grayguava.sourcegato.api.browse

import com.grayguava.sourcegato.api.Track
import kotlinx.serialization.Serializable

/** What can be browsed to: an album, artist, playlist, or something else entirely. */
public enum class BrowseType { ALBUM, ARTIST, PLAYLIST, OTHER }

/**
 * A non-track browse result: an album, artist, or playlist card.
 * [sourceId] names the platform that owns [browseId]; [browseId] is that
 * platform's own page id for it.
 */
public data class BrowseItem(
    public val sourceId: String,
    public val browseId: String,
    public val title: String,
    public val subtitle: String,
    public val thumbnailUrl: String?,
    public val type: BrowseType,
    /** The platform's explicit-content badge on this card. */
    public val explicit: Boolean = false,
)

/** One row of a search result page. */
public sealed interface SearchResult {
    /** Stable id of the platform that produced this row. */
    public val sourceId: String

    /** The promoted card returned only at the head of an unfiltered search. */
    public data class TopTrack(
        override val sourceId: String,
        public val track: Track,
    ) : SearchResult

    /** A track row. */
    public data class TrackRow(
        override val sourceId: String,
        public val track: Track,
    ) : SearchResult

    /** A non-track row (album, artist, playlist). */
    public data class Browse(
        override val sourceId: String,
        public val item: BrowseItem,
    ) : SearchResult
}

/**
 * Search scope. [params] is the platform's wire encoding of the scope
 * (YouTube Music's `params` string); consumers treat values as opaque and
 * pass them back unchanged.
 */
public enum class SearchFilter(public val params: String?) {
    ALL(null),
    SONGS("EgWKAQIIAWoKEAkQChAFEAMQBA=="),
    VIDEOS("EgWKAQIQAWoKEAkQChAFEAMQBA=="),
    ALBUMS("EgWKAQIYAWoKEAkQChAFEAMQBA=="),
    ARTISTS("EgWKAQIgAWoKEAkQChAFEAMQBA=="),
    PLAYLISTS("EgWKAQIoAWoKEAkQChAFEAMQBA=="),
}

/**
 * A card in a home-feed carousel. [videoId] is a track's native id on
 * [sourceId]'s platform; [browseId] is a page id. Both null never happens
 * from a real provider.
 */
@Serializable
public data class ShelfItem(
    public val sourceId: String,
    public val title: String,
    public val subtitle: String,
    public val thumbnailUrl: String?,
    public val videoId: String?,
    public val browseId: String?,
    /** The platform's explicit-content badge on the card. */
    public val explicit: Boolean = false,
)

/** One shelf (carousel) on a home feed or browse page. */
@Serializable
public data class HomeShelf(
    public val sourceId: String,
    public val title: String,
    public val items: List<ShelfItem>,
    public val subtitle: String = "",
    /** Browse id for "more" of this shelf, when the platform offers one. */
    public val moreBrowseId: String? = null,
    /** Opaque platform params for the "more" request. */
    public val moreParams: String? = null,
    /**
     * The account's own shelf (YouTube Music's Speed dial): picked for the
     * account itself, its photo by the heading. Most consumers do not show it.
     */
    public val personal: Boolean = false,
)

/** One server-defined group of browsing buttons (moods, genres). */
public data class MoodGenreSection(
    public val sourceId: String,
    public val title: String,
    public val items: List<MoodGenre>,
)

/** A mood or genre button and the exact browse request that it represents. */
public data class MoodGenre(
    public val sourceId: String,
    public val title: String,
    public val browseId: String,
    /** Opaque platform params for the browse request. */
    public val params: String?,
    /** First real cover from the category's shelves, loaded in the background. */
    public val thumbnailUrl: String? = null,
)

/** The signed-in account, as the platform reports it. Session state like
 * cookies and tokens never enters this type. */
public data class Account(
    public val sourceId: String,
    public val name: String,
    public val email: String,
    public val thumbnailUrl: String?,
)

/**
 * One identity the signed-in session can act as: the account's own channel,
 * plus any brand channel it owns. [pageId] is the platform's delegation id
 * (`null` for the account's own channel); [dataSyncId] is the sync token the
 * platform ties the selection to.
 */
public data class AccountChannel(
    public val sourceId: String,
    public val name: String,
    public val subtitle: String,
    public val thumbnailUrl: String?,
    public val pageId: String?,
    public val dataSyncId: String?,
    /** Whether the platform's switcher marks this as the session's active one. */
    public val activeOnWeb: Boolean,
) {
    /** Identity of the selection, stable across refetches of the list. */
    public val key: String get() = pageId ?: dataSyncId ?: name
}

/**
 * Whether a browsable page is in the library, and the id that changes that.
 * Platforms rarely expose a "save" verb for a page: the id that accepts the
 * change is read off the page rather than derived from what was asked for.
 */
public data class LibraryState(
    public val sourceId: String,
    public val playlistId: String,
    public val saved: Boolean,
)

/**
 * Whether an artist's channel is subscribed to, and the channel that changes.
 * The button state is read off the page, because it also says whether the
 * platform offers the action here at all.
 */
public data class SubscriptionState(
    public val sourceId: String,
    public val channelId: String,
    public val subscribed: Boolean,
)

/** Parsed artist landing page. */
public data class ArtistPage(
    public val sourceId: String,
    public val songs: List<Track>,
    /** Playlist holding the artist's full song list, when the page links one. */
    public val moreSongsBrowseId: String?,
    public val sections: List<HomeShelf>,
    /** The artist's own picture, off the page header. */
    public val thumbnailUrl: String? = null,
    /** The single artist this page is for, as the header bills them. */
    public val name: String? = null,
    /** The artist bio the platform writes for the page, when it has one. */
    public val description: String? = null,
    /** "1.2M subscribers" — the artist's channel, when counts are shown. */
    public val subscriberCountText: String? = null,
    /** "3.4M monthly listeners", off the same header. */
    public val monthlyListenerCount: String? = null,
    /** The header's subscribe button, when the page carries one. */
    public val subscription: SubscriptionState? = null,
)

/**
 * A track's thumbs rating on the signed-in account. [INDIFFERENT] is "neither",
 * and is a real state rather than the absence of one.
 */
public enum class LikeStatus { LIKE, DISLIKE, INDIFFERENT }

/** Who can see a playlist. Wire values are the platform's own three, sent verbatim. */
public enum class PlaylistPrivacy(public val apiValue: String) {
    PUBLIC("PUBLIC"),
    UNLISTED("UNLISTED"),
    PRIVATE("PRIVATE");

    /** Whether a link to this playlist works for anyone. */
    public val linkWorks: Boolean get() = this != PRIVATE

    public companion object {
        public fun fromApi(value: String?): PlaylistPrivacy? =
            entries.firstOrNull { it.apiValue == value }
    }
}

/**
 * A playlist the signed-in account owns or follows, as the library lists it.
 *
 * [playlistId] is the raw id (no page prefix), because that is what edit
 * endpoints take; [browseId] is the same playlist addressed as a page.
 * Keeping both spares every caller from remembering which prefix each side wants.
 */
public data class UserPlaylist(
    public val sourceId: String,
    public val playlistId: String,
    public val title: String,
    public val subtitle: String,
    public val thumbnailUrl: String?,
) {
    /** The same playlist addressed as a page (`"VL<playlistId>"` on YouTube). */
    public val browseId: String get() = "VL$playlistId"
}

/**
 * The account's per-track state, read off the track's own row menu: its
 * thumbs rating and the feedback tokens that toggle library membership.
 * Membership is only ever expressed as opaque per-direction tokens minted
 * per row, so both arrive together from one lookup.
 */
public data class TrackMenu(
    public val sourceId: String,
    /**
     * The rating stated on this row, or null when the row states none —
     * which is common, and is *not* the same as [LikeStatus.INDIFFERENT].
     */
    public val likeStatus: LikeStatus?,
    public val inLibrary: Boolean,
    public val addToLibraryToken: String?,
    public val removeFromLibraryToken: String?,
)
