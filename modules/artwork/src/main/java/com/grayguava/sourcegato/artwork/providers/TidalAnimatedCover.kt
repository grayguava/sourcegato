package com.grayguava.sourcegato.artwork.providers

import com.grayguava.sourcegato.api.artwork.AnimatedCover
import com.grayguava.sourcegato.api.artwork.AnimatedCoverProvider
import com.grayguava.sourcegato.api.artwork.AnimatedCoverSources
import com.grayguava.sourcegato.api.artwork.CoverRequest
import com.grayguava.sourcegato.net.Http
import java.util.Locale
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.HttpUrl.Companion.toHttpUrl

/**
 * TIDAL's video cover: the square looping clip some albums ship instead of
 * a still sleeve. Read through the public search endpoint the embed player
 * uses (its static read-only token, no account): a track search returns
 * the album object, the album carries a `videoCover` id, and that id
 * expands to a fixed 1280px mp4 on TIDAL's CDN.
 */
internal class TidalAnimatedCover(private val http: Http) : AnimatedCoverProvider {

    override val id: String = AnimatedCoverSources.TIDAL

    private val countryCode: String by lazy {
        Locale.getDefault().country.takeIf { it.length == 2 }?.uppercase(Locale.ROOT) ?: "US"
    }

    override suspend fun animated(request: CoverRequest): AnimatedCover? {
        val query = if (request.album.isNullOrBlank()) {
            "${request.artist} ${request.title}"
        } else {
            "${request.album} ${request.artist} ${request.title}"
        }
        val url = SEARCH.toHttpUrl().newBuilder()
            .addQueryParameter("query", query)
            .addQueryParameter("limit", "10")
            .addQueryParameter("types", "TRACKS")
            .addQueryParameter("countryCode", countryCode)
            .build().toString()
        val body = try {
            http.text(url, headers = mapOf("X-Tidal-Token" to EMBED_TOKEN))
        } catch (e: Exception) {
            return null
        }
        return parseSearch(body, request)
    }

    internal fun parseSearch(body: String, request: CoverRequest): AnimatedCover? {
        val root = runCatching { json.parseToJsonElement(body) as? JsonObject }.getOrNull() ?: return null
        val items = root["tracks"]?.jsonObject?.get("items")?.jsonArray ?: return null
        for (item in items) {
            val track = item as? JsonObject ?: continue
            val trackTitle = track["title"]?.jsonPrimitive?.contentOrNull ?: continue
            val artists = track["artists"]?.jsonArray
                ?.mapNotNull { (it as? JsonObject)?.field("name") }
                .orEmpty()
            if (!isMatch(trackTitle, artists, request.title, request.artist)) continue
            val album = track["album"]?.jsonObject
            val videoCover = album?.field("videoCover") ?: continue
            val videoUrl = coverUrl(videoCover) ?: continue
            return AnimatedCover(
                url = videoUrl,
                sourceId = id,
                title = trackTitle,
                artist = artists.joinToString(", ").ifBlank { null },
                album = album.field("title"),
            )
        }
        return null
    }

    /** Exact on the name (normalized), and every credited artist we asked for present. */
    private fun isMatch(
        gotName: String,
        gotArtists: List<String>,
        wantName: String,
        wantArtist: String,
    ): Boolean {
        if (normalize(gotName) != normalize(wantName)) return false
        val wanted = splitArtists(wantArtist).map { normalize(it) }.filter { it.isNotBlank() }
        val credited = gotArtists.map { normalize(it) }.filter { it.isNotBlank() }
        if (wanted.isEmpty() || credited.isEmpty()) return false
        return wanted.all { want -> credited.any { it == want } }
    }

    /** A cover id is five dash-separated segments that spell out its CDN path. */
    internal fun coverUrl(id: String): String? {
        val parts = id.split("-")
        if (parts.size != 5) return null
        return "https://resources.tidal.com/videos/${parts.joinToString("/")}/1280x1280.mp4"
    }

    private fun JsonObject.field(name: String): String? =
        this[name]?.jsonPrimitive?.contentOrNull

    private companion object {
        const val SEARCH: String = "https://api.tidal.com/v1/search"
        /** The token TIDAL's public embed player ships; read-only, no account. */
        const val EMBED_TOKEN: String = "vNVdglQOjFJJGG2U"
        val json: Json = Json { ignoreUnknownKeys = true; isLenient = true }
    }
}
