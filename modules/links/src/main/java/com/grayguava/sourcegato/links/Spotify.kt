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
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import okhttp3.HttpUrl.Companion.toHttpUrl

/**
 * Public Spotify playlists, read anonymously: the embed page's embedded
 * JSON for the first tracks, then the web player's own Pathfinder query
 * (with the anonymous session token the embed itself hands out) for the
 * rest. Metadata only — resolving tracks to a playable catalogue is the
 * consumer's matching work. Failures answer null; a paging failure keeps
 * the tracks already read.
 */
public class Spotify(private val http: Http) {

    /** The public playlist [idOrUrl] names (raw id, spotify URL, or `spotify:playlist:` URI), or null. */
    public suspend fun playlist(idOrUrl: String): ImportedPlaylist? {
        val id = extractPlaylistId(idOrUrl) ?: return null
        val html = get("$EMBED_BASE/$id", BROWSER_HEADERS, EMBED_LIMIT_BYTES) ?: return null
        val embed = parseEmbed(html) ?: return null

        var playlist = embed.playlist
        if (playlist.tracks.size >= EMBED_TRACK_LIMIT) {
            val token = embed.accessToken
            if (token != null) {
                val remaining = runCatching { fetchRemaining(id, token, playlist.tracks.size) }
                    .getOrNull()
                if (remaining != null) {
                    playlist = playlist.copy(
                        tracks = playlist.tracks + remaining.first,
                        totalTracks = remaining.second ?: playlist.totalTracks,
                    )
                }
            }
        }
        return playlist
    }

    /** Everything the embed page carried: the playlist so far, plus its session token. */
    internal data class EmbedRead(
        public val playlist: ImportedPlaylist,
        public val accessToken: String?,
    )

    internal fun parseEmbed(html: String): EmbedRead? {
        val script = NEXT_DATA.find(html)?.groupValues?.get(1) ?: return null
        val root = runCatching { json.parseToJsonElement(script) as? JsonObject }.getOrNull() ?: return null
        val pageProps = root.obj("props")?.obj("pageProps") ?: return null
        // Spotify's error shell for missing/private playlists.
        if (pageProps["status"] != null) return null
        val stateData = pageProps.obj("state")?.obj("data")?.obj("entity")
            ?: pageProps.obj("entity")
            ?: return null
        val title = stateData.field("name") ?: stateData.field("title") ?: return null
        if (title.isBlank()) return null
        val token = pageProps.obj("state")?.obj("settings")?.obj("session")?.field("accessToken")
            ?.takeIf { it.isNotBlank() }

        val rows = stateData["trackList"] as? JsonArray
            ?: stateData["tracks"] as? JsonArray
            ?: JsonArray(emptyList())
        val tracks = rows.mapNotNull { (it as? JsonObject)?.let(::embedTrackOf) }
        if (tracks.isEmpty()) return null
        return EmbedRead(
            playlist = ImportedPlaylist(
                title = title,
                tracks = tracks,
                coverUrl = coverUrlOf(stateData.obj("coverArt")),
            ),
            accessToken = token,
        )
    }

    private fun embedTrackOf(o: JsonObject): ImportedTrack? {
        val title = (o.field("title") ?: o.field("name"))?.takeIf { it.isNotBlank() } ?: return null
        val artist = o.field("subtitle")?.takeIf { it.isNotBlank() }
            ?: (o["artists"] as? JsonArray)?.mapNotNull { (it as? JsonObject)?.field("name") }
                ?.joinToString(", ")?.takeIf { it.isNotBlank() }
            ?: ""
        val durationS = o["duration"]?.jsonPrimitive?.longOrNull?.let { it / 1000 }?.takeIf { it > 0 }
        return ImportedTrack(title = title.trim(), artist = artist.trim(), durationS = durationS)
    }

    internal fun parsePathfinder(body: String): Pair<List<ImportedTrack>, Int?> {
        val root = runCatching { json.parseToJsonElement(body) as? JsonObject }.getOrNull()
            ?: return emptyList<ImportedTrack>() to null
        val content = root.obj("data")?.obj("playlistV2")?.obj("content") ?: return emptyList<ImportedTrack>() to null
        val items = content["items"] as? JsonArray ?: return emptyList<ImportedTrack>() to null
        val tracks = items.mapNotNull { item ->
            val data = (item as? JsonObject)?.obj("itemV2")?.obj("data") ?: return@mapNotNull null
            val title = data.field("name")?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
            val artist = data.obj("artists")?.arr("items")?.mapNotNull {
                (it as? JsonObject)?.obj("profile")?.field("name")
            }?.joinToString(", ")?.takeIf { it.isNotBlank() } ?: ""
            val durationS = data.obj("trackDuration")?.get("totalMilliseconds")
                ?.jsonPrimitive?.longOrNull?.let { it / 1000 }?.takeIf { it > 0 }
            ImportedTrack(title = title.trim(), artist = artist.trim(), durationS = durationS)
        }
        val total = content["totalCount"]?.jsonPrimitive?.longOrNull?.toInt()
        return tracks to total
    }

    private suspend fun fetchRemaining(id: String, token: String, start: Int): Pair<List<ImportedTrack>, Int?> {
        val out = mutableListOf<ImportedTrack>()
        var total: Int? = null
        var offset = start
        while (true) {
            val variables = """{"uri":"spotify:playlist:$id","offset":$offset,"limit":$PAGE_SIZE,"enableWatchFeedEntrypoint":false}"""
            val extensions = """{"persistedQuery":{"version":1,"sha256Hash":"$FETCH_PLAYLIST_HASH"}}"""
            val url = PATHFINDER_URL.toHttpUrl().newBuilder()
                .addQueryParameter("operationName", "fetchPlaylist")
                .addQueryParameter("variables", variables)
                .addQueryParameter("extensions", extensions)
                .build().toString()
            val body = http.text(
                url,
                headers = mapOf(
                    "User-Agent" to USER_AGENT,
                    "Authorization" to "Bearer $token",
                    "App-platform" to "WebPlayer",
                    "Accept" to "application/json",
                ),
            )
            val (page, pageTotal) = parsePathfinder(body)
            if (page.isEmpty()) break
            total = pageTotal ?: total
            out += page
            offset += page.size
            if (total == null || offset >= total) break
        }
        return out to total
    }

    private suspend fun get(url: String, headers: Map<String, String>, limit: Long): String? = try {
        http.text(url, headers = headers, limit = limit)
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        null
    }

    private fun coverUrlOf(coverArt: JsonObject?): String? {
        val sources = coverArt?.arr("sources") ?: return null
        val rows = sources.mapNotNull { (it as? JsonObject)?.let { row ->
            val url = row.field("url")?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
            val width = row["width"]?.jsonPrimitive?.longOrNull ?: 0L
            url to width
        } }
        return rows.maxByOrNull { it.second }?.first
    }

    private fun JsonObject?.obj(key: String): JsonObject? = this?.get(key) as? JsonObject

    private fun JsonObject?.arr(key: String): List<kotlinx.serialization.json.JsonElement> =
        (this?.get(key) as? JsonArray) ?: emptyList()

    private fun JsonObject.field(name: String): String? = this[name]?.jsonPrimitive?.contentOrNull

    public companion object {
        /** Parses a raw id, a spotify playlist URL, or a `spotify:playlist:` URI into its id. */
        public fun extractPlaylistId(input: String): String? {
            val trimmed = input.trim()
            if (trimmed.isEmpty()) return null
            if (PLAYLIST_ID.matches(trimmed)) return trimmed
            if (trimmed.startsWith("spotify:playlist:")) {
                val id = trimmed.removePrefix("spotify:playlist:")
                    .substringBefore("?").substringBefore("/")
                return id.takeIf { PLAYLIST_ID.matches(it) }
            }
            val uri = runCatching { URI(trimmed) }.getOrNull() ?: return null
            if (uri.scheme?.lowercase(Locale.ROOT) !in setOf("http", "https")) return null
            val host = uri.host?.lowercase(Locale.ROOT).orEmpty()
            if (!isSpotifyHost(host)) return null
            val segments = uri.path.orEmpty().split('/').filter { it.isNotEmpty() }
            val idx = segments.indexOf("playlist")
            if (idx == -1 || idx + 1 >= segments.size) return null
            return segments[idx + 1].takeIf { PLAYLIST_ID.matches(it) }
        }

        private fun isSpotifyHost(host: String): Boolean = host == "spotify.com" || host.endsWith(".spotify.com")

        private val PLAYLIST_ID = Regex("""[A-Za-z0-9]{22}""")
        private val NEXT_DATA = Regex("""<script id="__NEXT_DATA__"[^>]*>(.*?)</script>""", RegexOption.DOT_MATCHES_ALL)
        private const val EMBED_BASE: String = "https://open.spotify.com/embed/playlist"
        private const val PATHFINDER_URL: String = "https://api-partner.spotify.com/pathfinder/v1/query"
        private const val FETCH_PLAYLIST_HASH: String = "19ff1327c29e99c208c86d7a9d8f1929cfdf3d3202a0ff4253c821f1901aa94d"
        private const val EMBED_TRACK_LIMIT: Int = 100
        private const val PAGE_SIZE: Int = 100
        private const val EMBED_LIMIT_BYTES: Long = 4_194_304L
        private const val USER_AGENT: String =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 " +
                "(KHTML, like Gecko) Chrome/120.0.0.0 Safari/537.36"
        private val BROWSER_HEADERS: Map<String, String> = mapOf("User-Agent" to USER_AGENT)
        private val json: Json = Json {
            ignoreUnknownKeys = true
            isLenient = true
        }
    }
}
