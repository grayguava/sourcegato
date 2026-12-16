package com.grayguava.sourcegato.youtube

import com.grayguava.sourcegato.api.metadata.SongCredit
import com.grayguava.sourcegato.api.metadata.SongInfo
import com.grayguava.sourcegato.api.metadata.SongInfoProvider
import com.grayguava.sourcegato.api.metadata.SongInfoQuery
import com.grayguava.sourcegato.api.metadata.SongInfoSources
import com.grayguava.sourcegato.net.Http
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import okhttp3.HttpUrl.Companion.toHttpUrl

/**
 * YouTube Music's own account of an upload, wired into sourcegato's song-info
 * service as its YouTube provider: plays, the release date it states, and the
 * credits page. Counts belong to this exact video, never a search match, so
 * nothing here is inferred from another row.
 *
 * Fetching goes through the shared [Http] (watch page) and the [Innertube]
 * instance (credits/album); parsing is [WatchPage] / [InnertubeParser].
 */
public class YoutubeSongInfo(
    private val innertube: Innertube,
    private val http: Http,
) : SongInfoProvider {

    public override val id: String = SongInfoSources.YOUTUBE

    private companion object {
        const val USER_AGENT =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"
    }

    /** This provider's partial info for [query]: only the fields YouTube states. */
    public override suspend fun info(query: SongInfoQuery): SongInfo? {
        val watch = runCatching { watch(query.videoId) }
        // The credits page is separate and often absent; a miss there is not a
        // failure of the watch page's own fields, and vice versa.
        val credits = runCatching { credits(query.videoId) }.getOrDefault(emptyList())
        // A song reached from somewhere that carried no album still has one on
        // YouTube Music, linked from the video's own page.
        val album = runCatching { album(query) }.getOrNull()
        val found = watch.getOrNull()
        if (found == null && credits.isEmpty() && album == null) {
            throw watch.exceptionOrNull() ?: IllegalStateException("YouTube Music returned nothing")
        }
        return SongInfo(
            album = album,
            lengthMs = found?.lengthMs ?: 0,
            releaseDate = found?.releaseDate,
            plays = found?.plays,
            credits = credits,
        )
    }

    private suspend fun watch(videoId: String): WatchPage.Watch {
        val url = "https://www.youtube.com/watch".toHttpUrl().newBuilder()
            .addQueryParameter("v", videoId)
            .addQueryParameter("hl", innertube.currentLanguage)
            .build()
        // Without a consent answer an EU request is redirected to
        // consent.youtube.com, whose page carries no player response. SOCS=CAI
        // is "reject all": it answers the question and opts into nothing.
        val html = http.text(
            url.toString(),
            headers = mapOf("User-Agent" to USER_AGENT, "Cookie" to "SOCS=CAI"),
            // A catalogue page with a long description runs well past a couple
            // of megabytes; too tight a bound failed the whole read and lost
            // the release date and views with it.
            limit = 16_000_000,
        )
        return WatchPage.parse(html, videoId)
    }

    private suspend fun credits(videoId: String): List<SongCredit> {
        // Direct credits browse: reliable for catalogue tracks on YouTube Music.
        val direct = runCatching { WatchPage.parseCredits(innertube.browse("MPTC$videoId")) }.getOrDefault(emptyList())
        if (direct.isNotEmpty()) return direct
        val next = runCatching { innertube.next(videoId) }.getOrNull() ?: return emptyList()
        val endpoint = WatchPage.findCreditsEndpoint(next, videoId) ?: return emptyList()
        val browseId = endpoint.str("browseId") ?: return emptyList()
        return runCatching { WatchPage.parseCredits(innertube.browse(browseId, endpoint.str("params"))) }
            .getOrDefault(emptyList())
    }

    /**
     * The album the video belongs to, when the caller arrived without one.
     * YouTube Music's `next` response links the release page (`MPRE…`), whose
     * header carries the name. One request pair, and only when it's needed.
     */
    private suspend fun album(query: SongInfoQuery): String? {
        if (!query.albumName.isNullOrBlank()) return null
        val id = objectsNamed(innertube.next(query.videoId), "browseEndpoint")
            .mapNotNull { it.str("browseId") }
            .firstOrNull { it.startsWith("MPRE") }
            ?: return null
        return InnertubeParser.parseBrowseHeader(innertube.browse(id))?.title
    }

    private fun objectsNamed(root: JsonElement, name: String): Sequence<JsonObject> = sequence {
        when (root) {
            is JsonObject -> for ((key, value) in root) {
                if (key == name && value is JsonObject) yield(value)
                yieldAll(objectsNamed(value, name))
            }
            is kotlinx.serialization.json.JsonArray -> for (value in root) yieldAll(objectsNamed(value, name))
            else -> Unit
        }
    }

    private fun JsonObject.str(key: String) = (this[key] as? JsonPrimitive)?.contentOrNull
}
