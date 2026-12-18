package com.grayguava.sourcegato.youtube

import com.grayguava.sourcegato.api.SourceError
import com.grayguava.sourcegato.api.SourceException
import com.grayguava.sourcegato.api.Track
import com.grayguava.sourcegato.api.browse.Account
import com.grayguava.sourcegato.api.browse.AccountChannel
import com.grayguava.sourcegato.api.browse.ArtistPage
import com.grayguava.sourcegato.api.browse.BrowsePage
import com.grayguava.sourcegato.api.browse.BrowseProvider
import com.grayguava.sourcegato.api.browse.HomeShelf
import com.grayguava.sourcegato.api.browse.LikeStatus
import com.grayguava.sourcegato.api.browse.LibraryState
import com.grayguava.sourcegato.api.browse.MoodGenreSection
import com.grayguava.sourcegato.api.browse.PlaylistPage
import com.grayguava.sourcegato.api.browse.PlaylistPrivacy
import com.grayguava.sourcegato.api.browse.SearchFilter
import com.grayguava.sourcegato.api.browse.SearchResult
import com.grayguava.sourcegato.api.browse.SubscriptionState
import com.grayguava.sourcegato.api.browse.UserPlaylist
import io.ktor.client.plugins.HttpRequestTimeoutException
import java.io.IOException
import kotlinx.serialization.json.JsonObject

/**
 * The `api/browse` surface for YouTube / YouTube Music, over an [Innertube]
 * instance and [InnertubeParser]. Continuations are opaque: a token issued
 * by one method goes back to the same method's `more*` counterpart, and
 * search/home tokens are namespaced by kind so a stray token fails loudly
 * instead of fetching the wrong page shape.
 *
 * Transport failures surface as [SourceException] wrapping the matching
 * [SourceError] (`Offline` for I/O, `Refused` for HTTP status, `BotCheck`
 * for a refused player verdict). Session-gated writes without a session
 * throw `Innertube.NotSignedInException`, which is not a [SourceError]:
 * sign-in is the consumer's flow to drive.
 */
public class YoutubeBrowse(
    private val innertube: Innertube,
) : BrowseProvider {

    override val id: String = YOUTUBE_SOURCE_ID

    override suspend fun search(query: String, filter: SearchFilter): BrowsePage<SearchResult> {
        val page = InnertubeParser.parseSearchPage(
            runInnertube { innertube.search(query, filter.params) },
            includeVideos = filter == SearchFilter.VIDEOS,
        )
        return page.copy(continuation = page.continuation?.let { "search:$it" })
    }

    override suspend fun moreSearch(continuation: String): BrowsePage<SearchResult> {
        val token = requireKind(continuation, "search")
        val response = runInnertube { innertube.browseContinuation(token) }
        val page = InnertubeParser.parseSearchPage(response)
        // Continuation responses lack the card-shelf top results; treat all
        // returned rows as ordinary results (includeVideos=false keeps the
        // music-only rule for the All/mixed pages).
        return page.copy(continuation = page.continuation?.let { "search:$it" })
    }

    override suspend fun suggestions(input: String): List<String> =
        InnertubeParser.parseSearchSuggestions(runInnertube { innertube.searchSuggestions(input) })

    override suspend fun feed(browseId: String, params: String?): BrowsePage<HomeShelf> {
        val response = runInnertube { innertube.browse(browseId, params) }
        val shelves = InnertubeParser.parseHome(response)
            .ifEmpty { InnertubeParser.parseHomeContinuation(response) }
        val next = InnertubeParser.sectionListContinuation(response)
        return BrowsePage(
            sourceId = YOUTUBE_SOURCE_ID,
            items = shelves,
            continuation = next?.let { "feed:$it" },
        )
    }

    override suspend fun moreFeed(continuation: String): BrowsePage<HomeShelf> {
        val token = requireKind(continuation, "feed")
        val response = runInnertube { innertube.browseContinuation(token) }
        val shelves = InnertubeParser.parseHomeContinuation(response)
        val next = InnertubeParser.sectionListContinuation(response)
        return BrowsePage(
            sourceId = YOUTUBE_SOURCE_ID,
            items = shelves,
            continuation = next?.let { "feed:$it" },
        )
    }

    /**
     * The charts feed for [country] (an ISO code, or null for the default
     * region's charts). Charts select their country through the client's
     * `charts` call rather than a plain browse, so this stays a
     * `YoutubeBrowse` convenience instead of part of the generic feed.
     */
    public suspend fun charts(country: String?): BrowsePage<HomeShelf> {
        val response = runInnertube { innertube.charts(country) }
        val shelves = InnertubeParser.parseHome(response)
            .ifEmpty { InnertubeParser.parseHomeContinuation(response) }
        val next = InnertubeParser.sectionListContinuation(response)
        return BrowsePage(
            sourceId = YOUTUBE_SOURCE_ID,
            items = shelves,
            continuation = next?.let { "feed:$it" },
        )
    }

    override suspend fun home(): List<HomeShelf> = feed("FEmusic_home").items

    override suspend fun homePage(): BrowsePage<HomeShelf> = feed("FEmusic_home")

    override suspend fun shelfItems(browseId: String, params: String?): BrowsePage<com.grayguava.sourcegato.api.browse.ShelfItem> {
        val response = runInnertube { innertube.browse(browseId, params) }
        val page = InnertubeParser.parseShelfItemsPage(response)
        return BrowsePage(page.sourceId, page.items, page.continuation?.let { "shelf:$it" })
    }

    override suspend fun moreShelfItems(continuation: String): BrowsePage<com.grayguava.sourcegato.api.browse.ShelfItem> {
        val token = requireKind(continuation, "shelf")
        val response = runInnertube { innertube.browseContinuation(token) }
        val page = InnertubeParser.parseShelfItemsPage(response)
        return BrowsePage(page.sourceId, page.items, page.continuation?.let { "shelf:$it" })
    }

    override suspend fun trackMenu(track: Track): com.grayguava.sourcegato.api.browse.TrackMenu? {
        requireOwned(track)
        val next = runInnertube { innertube.next(track.nativeId) }
        return InnertubeParser.parseSongMenu(next, track.nativeId)
    }

    override suspend fun moreHome(continuation: String): BrowsePage<com.grayguava.sourcegato.api.browse.ShelfItem> {
        // `feed:` is the current spelling; `home:` tokens minted by 0.8.0
        // keep working for the rest of this release (session-scoped anyway).
        val token = when {
            continuation.startsWith("feed:") -> continuation.removePrefix("feed:")
            else -> requireKind(continuation, "home")
        }
        val page = moreFeed("feed:$token")
        return BrowsePage(
            sourceId = page.sourceId,
            items = page.items.flatMap { it.items },
            continuation = page.continuation,
        )
    }

    override suspend fun moodsAndGenres(): List<MoodGenreSection> =
        InnertubeParser.parseMoodAndGenres(runInnertube { innertube.browse("FEmusic_moods_and_genres") })

    override suspend fun artistPage(browseId: String): ArtistPage =
        InnertubeParser.parseArtistPage(runInnertube { innertube.browse(browseId) })

    override suspend fun playlistPage(browseId: String): PlaylistPage {
        val response = runInnertube { innertube.browse(browseId) }
        val header = InnertubeParser.parseBrowseHeader(response)
        val page = InnertubeParser.parsePlaylistShelf(response)
            ?: PlaylistPage(
                sourceId = YOUTUBE_SOURCE_ID,
                playlistId = browseId.removePrefix("VL"),
                title = header?.title,
                subtitle = header?.subtitle,
                thumbnailUrl = header?.thumbnailUrl,
                songs = InnertubeParser.collectSongsDeep(response),
                suggested = emptyList(),
                owned = InnertubeParser.parsePlaylistOwned(response),
                privacy = InnertubeParser.parsePlaylistPrivacy(response),
            )
        // Signed out, no page has a save button, which would read as
        // "owned"; leave it unknown rather than guessing (see Legato).
        val owned = if (innertube.cookie != null && InnertubeParser.isEditablePlaylist(browseId)) {
            InnertubeParser.parsePlaylistOwned(response)
        } else {
            null
        }
        return page.copy(
            playlistId = page.playlistId ?: browseId.removePrefix("VL"),
            title = page.title ?: header?.title,
            subtitle = page.subtitle ?: header?.subtitle,
            thumbnailUrl = page.thumbnailUrl ?: header?.thumbnailUrl,
            continuation = page.continuation?.let { "playlist:$it" },
            libraryState = InnertubeParser.parseLibraryState(response) ?: page.libraryState,
            owned = owned,
            privacy = if (owned == true) InnertubeParser.parsePlaylistPrivacy(response) else null,
        )
    }

    override suspend fun morePlaylist(continuation: String): BrowsePage<Track> {
        val token = requireKind(continuation, "playlist")
        val response = runInnertube { innertube.browseContinuation(token) }
        val page = InnertubeParser.parsePlaylistContinuation(response)
        return BrowsePage(
            sourceId = YOUTUBE_SOURCE_ID,
            items = page.songs,
            continuation = page.continuation?.let { "playlist:$it" },
        )
    }

    override suspend fun watchQueue(track: Track): List<Track> {
        requireOwned(track)
        return InnertubeParser.parseWatchQueue(runInnertube { innertube.next(track.nativeId) })
    }

    override suspend fun account(): Account? =
        InnertubeParser.parseAccount(runInnertube { innertube.accountMenu() })

    override suspend fun accountChannels(): List<AccountChannel> {
        val fromList = runCatchingInnertube { innertube.accountsList() }
            ?.let { InnertubeParser.parseAccountChannels(it) }
            .orEmpty()
        if (fromList.isNotEmpty()) return fromList
        return runInnertube { innertube.accountSwitcher() }
            .let { InnertubeParser.parseAccountChannels(it) }
    }

    override suspend fun userPlaylists(): List<UserPlaylist> =
        InnertubeParser.parseUserPlaylists(runInnertube { innertube.browse("FEmusic_liked_playlists") })

    override suspend fun libraryState(browseId: String): LibraryState? =
        InnertubeParser.parseLibraryState(runInnertube { innertube.browse(browseId) })

    override suspend fun subscriptionState(browseId: String): SubscriptionState? =
        InnertubeParser.parseArtistPage(runInnertube { innertube.browse(browseId) }).subscription

    override suspend fun rate(track: Track, status: LikeStatus) {
        requireOwned(track)
        runInnertube { innertube.rate(track.nativeId, status) }
    }

    override suspend fun setSubscribed(channelId: String, subscribed: Boolean) {
        runInnertube { innertube.setSubscribed(channelId, subscribed) }
    }

    override suspend fun createPlaylist(title: String, description: String?): String =
        runInnertube { innertube.createPlaylist(title, PlaylistPrivacy.PRIVATE, description) }

    override suspend fun deletePlaylist(playlistId: String) {
        runInnertube { innertube.deletePlaylist(playlistId) }
    }

    override suspend fun addToPlaylist(playlistId: String, tracks: List<Track>): Map<String, String> {
        tracks.forEach(::requireOwned)
        return runInnertube { innertube.addToPlaylist(playlistId, tracks.map { it.nativeId }) }
    }

    override suspend fun removeFromPlaylist(playlistId: String, entries: List<Pair<String, String>>) {
        runInnertube { innertube.removeFromPlaylist(playlistId, entries) }
    }

    override suspend fun renamePlaylist(playlistId: String, title: String) {
        runInnertube { innertube.renamePlaylist(playlistId, title) }
    }

    override suspend fun setPlaylistPrivacy(playlistId: String, privacy: PlaylistPrivacy) {
        runInnertube { innertube.setPlaylistPrivacy(playlistId, privacy) }
    }

    // ---- helpers ------------------------------------------------------------

    private fun requireOwned(track: Track) {
        if (track.sourceId != YOUTUBE_SOURCE_ID) {
            throw SourceException(SourceError.Unsupported("browse:$id:${track.sourceId}"))
        }
    }

    private fun requireKind(continuation: String, kind: String): String {
        val prefix = "$kind:"
        require(continuation.startsWith(prefix)) { "continuation is for a different page kind" }
        return continuation.removePrefix(prefix)
    }

    private suspend fun <T> runInnertube(block: suspend () -> T): T =
        try {
            block()
        } catch (e: Innertube.NotSignedInException) {
            throw e
        } catch (e: Innertube.UnplayableException) {
            throw SourceException(
                if (e.looksLikeBotCheck) SourceError.BotCheck else SourceError.Unavailable(e.message ?: "unavailable"),
            )
        } catch (e: HttpRequestTimeoutException) {
            throw SourceException(SourceError.Offline)
        } catch (e: IOException) {
            throw SourceException(SourceError.Offline)
        }

    private suspend fun runCatchingInnertube(block: suspend () -> JsonObject): JsonObject? =
        runCatching { runInnertube(block) }.getOrNull()
}
