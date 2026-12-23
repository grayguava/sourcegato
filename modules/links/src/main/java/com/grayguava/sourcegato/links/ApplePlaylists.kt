package com.grayguava.sourcegato.links

import com.grayguava.sourcegato.api.links.ImportedPlaylist
import com.grayguava.sourcegato.api.links.ImportedTrack
import com.grayguava.sourcegato.net.Http
import java.net.URI
import java.util.Locale
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/**
 * Public Apple Music playlists, read from the server-rendered page: its
 * `serialized-server-data` JSON carries the header (title, cover) and the
 * track lockups (title, artist, duration). Metadata only — resolving
 * tracks to a playable catalogue is the consumer's matching work.
 * Failures answer null (cancellation aside).
 *
 * The page embeds its first tracks server-side (100 observed); longer
 * playlists return the embedded prefix. Counts are storefront-local, so
 * the playlist is fetched from the URL as given, never re-stored.
 */
public class ApplePlaylists(private val http: Http) {

    /** The public playlist [idOrUrl] names (bare `pl.…` id or an Apple playlist URL), or null. */
    public suspend fun playlist(idOrUrl: String): ImportedPlaylist? {
        val parsed = extractPlaylistId(idOrUrl) ?: return null
        val pageUrl = parsed.pageUrl
        val html = try {
            http.text(pageUrl, headers = BROWSER_HEADERS, limit = PAGE_LIMIT_BYTES)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            return null
        }
        return parsePage(html)
    }

    /** Everything [playlist] needs from a link: storefront, id, and the page URL to fetch. */
    public data class ApplePlaylistLink(
        public val storefront: String,
        public val id: String,
        public val pageUrl: String,
    )

    internal fun parsePage(html: String): ImportedPlaylist? {
        val script = SERVER_DATA.find(html)?.groupValues?.get(1) ?: return null
        val root = runCatching { json.parseToJsonElement(script) as? JsonObject }.getOrNull() ?: return null
        val first = root.arr("data").firstOrNull() as? JsonObject ?: return null
        val intent = first.obj("intent") ?: return null
        if (intent.field("\$kind") != "PlaylistDetailPageIntent") return null
        if (intent.obj("contentDescriptor")?.field("kind") != "playlist") return null
        val sections = first.obj("data")?.arr("sections") ?: return null

        val sectionObjects = sections.mapNotNull { it as? JsonObject }
        val header = sectionObjects.firstOrNull { it.field("itemKind") == "containerDetailHeaderLockup" }
            ?.arr("items")?.firstOrNull() as? JsonObject
            ?: return null
        val title = header.field("title")?.takeIf { it.isNotBlank() } ?: return null

        val trackSection = sectionObjects.firstOrNull { it.field("itemKind") == "trackLockup" } ?: return null
        val tracks = trackSection.arr("items").mapNotNull { (it as? JsonObject)?.let(::trackOf) }
        if (tracks.isEmpty()) return null

        return ImportedPlaylist(
            title = title,
            tracks = tracks,
            coverUrl = coverUrlOf(header) ?: ogImage(html),
            totalTracks = countOf(header) ?: ogCount(html),
        )
    }

    /** Stated track count from the header line under the title ("234 Songs"), when present. */
    private fun countOf(header: JsonObject): Int? {
        val line = header.field("quaternaryTitle") ?: return null
        val match = Regex("""([\d,]+)\s*(?:Songs?|Tracks?)""", RegexOption.IGNORE_CASE).find(line) ?: return null
        return match.groupValues[1].replace(",", "").toIntOrNull()?.takeIf { it > 0 }
    }

    private fun ogCount(html: String): Int? {
        val description = OG_DESCRIPTION.find(html)?.groupValues?.get(1) ?: return null
        val match = Regex("""([\d,]+)\s*(?:Songs?|Tracks?)""", RegexOption.IGNORE_CASE).find(description) ?: return null
        return match.groupValues[1].replace(",", "").toIntOrNull()?.takeIf { it > 0 }
    }

    private fun trackOf(o: JsonObject): ImportedTrack? {
        if (o.obj("contentDescriptor")?.field("kind") != "song") return null
        val title = o.field("title")?.takeIf { it.isNotBlank() } ?: return null
        val artist = o.field("artistName")?.takeIf { it.isNotBlank() }
            ?: o.arr("subtitleLinks").mapNotNull { (it as? JsonObject)?.field("title") }
                .joinToString(", ").takeIf { it.isNotBlank() }
            ?: ""
        val durationS = o["duration"]?.jsonPrimitive?.longOrNull?.let { it / 1000 }?.takeIf { it > 0 }
        return ImportedTrack(title = title.trim(), artist = artist.trim(), durationS = durationS)
    }

    private fun coverUrlOf(header: JsonObject): String? {
        for (key in listOf("artwork", "tallArtwork")) {
            val raw = header.obj(key)?.obj("dictionary")?.field("url") ?: continue
            val sized = raw
                .replace("{w}", COVER_SIZE)
                .replace("{h}", COVER_SIZE)
                .replace("{f}", "jpg")
            if (sized.isNotBlank()) return sized
        }
        return null
    }

    private fun ogImage(html: String): String? =
        OG_IMAGE.find(html)?.groupValues?.get(1)?.takeIf { it.isNotBlank() }

    private fun JsonObject?.obj(key: String): JsonObject? = this?.get(key) as? JsonObject

    private fun JsonObject?.arr(key: String): List<kotlinx.serialization.json.JsonElement> =
        (this?.get(key) as? JsonArray) ?: emptyList()

    private fun JsonObject.field(name: String): String? = this[name]?.jsonPrimitive?.contentOrNull

    public companion object {
        /**
         * Parses a bare `pl.…` id, an Apple playlist URL (any storefront,
         * slug optional: bare ids redirect server-side to the slugged URL),
         * into storefront, id and fetch URL.
         */
        public fun extractPlaylistId(input: String): ApplePlaylistLink? {
            val trimmed = input.trim()
            if (trimmed.isEmpty()) return null
            if (PLAYLIST_ID.matches(trimmed)) {
                return ApplePlaylistLink("us", trimmed, "https://music.apple.com/us/playlist/$trimmed")
            }
            val httpUrl = trimmed.toHttpUrlOrNull() ?: return null
            val host = httpUrl.host.lowercase(Locale.ROOT).removePrefix("www.")
            if (host !in APPLE_HOSTS) return null
            val segments = httpUrl.pathSegments.filter { it.isNotBlank() }
            val first = segments.firstOrNull()
            val hasStorefront = first != null && first.matches(Regex("[A-Za-z]{2}"))
            val storefront = if (hasStorefront) first!!.lowercase(Locale.ROOT) else "us"
            val rest = if (hasStorefront) segments.drop(1) else segments
            if (rest.firstOrNull()?.lowercase(Locale.ROOT) != "playlist") return null
            val id = rest.lastOrNull()?.takeIf { PLAYLIST_ID.matches(it) } ?: return null
            // Fetch the URL as pasted (storefront-local contents), not a rebuilt one.
            return ApplePlaylistLink(storefront, id, trimmed.substringBefore("?"))
        }

        private fun isAppleHost(host: String): Boolean = host in APPLE_HOSTS

        private val PLAYLIST_ID = Regex("""pl\.[A-Za-z0-9]+""")
        private val APPLE_HOSTS = setOf("music.apple.com", "itunes.apple.com")
        private val SERVER_DATA =
            Regex("""<script[^>]*id="serialized-server-data"[^>]*>(.*?)</script>""", RegexOption.DOT_MATCHES_ALL)
        private val OG_IMAGE =
            Regex("""<meta[^>]*property="og:image"[^>]*content="([^"]+)"""", RegexOption.IGNORE_CASE)
        private val OG_DESCRIPTION =
            Regex("""<meta[^>]*property="og:description"[^>]*content="([^"]+)"""", RegexOption.IGNORE_CASE)
        private const val PAGE_LIMIT_BYTES: Long = 4_194_304L
        private const val COVER_SIZE: String = "1200"
        private const val USER_AGENT: String =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 " +
                "(KHTML, like Gecko) Chrome/126.0.0.0 Safari/537.36"
        private val BROWSER_HEADERS: Map<String, String> = mapOf("User-Agent" to USER_AGENT)
        private val json: Json = Json {
            ignoreUnknownKeys = true
            isLenient = true
        }
    }
}
