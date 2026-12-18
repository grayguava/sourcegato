package com.grayguava.sourcegato.links

import com.grayguava.sourcegato.net.Http
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import okhttp3.HttpUrl.Companion.toHttpUrl

/**
 * Deezer's public catalogue (developers.deezer.com): a track's title,
 * artist, length, ISRC and a 1000px cover, by search or by id. No key is
 * needed; nothing is played from Deezer. Requests go through the shared
 * spaced [Http]; failures answer empty/null rather than throwing.
 */
/** One Deezer catalogue track. */
public data class DeezerTrack(
    public val id: Long,
    public val title: String,
    public val artist: String,
    public val durationS: Long,
    public val isrc: String?,
    public val coverUrl: String?,
)

public class Deezer(private val http: Http) {

    /** Catalogue search for [query]; empty when Deezer cannot be asked or knows nothing. */
    public suspend fun search(query: String, limit: Int = 10): List<DeezerTrack> {
        val url = "$API/search".toHttpUrl().newBuilder()
            .addQueryParameter("q", query)
            .addQueryParameter("limit", limit.toString())
            .build().toString()
        val body = get(url) ?: return emptyList()
        return parseSearch(body)
    }

    /** The track with Deezer id [id], or null when Deezer does not know it. */
    public suspend fun track(id: Long): DeezerTrack? = get("$API/track/$id")?.let { body ->
        runCatching { json.parseToJsonElement(body) as? JsonObject }.getOrNull()?.let(::trackOf)
    }

    internal fun parseSearch(body: String): List<DeezerTrack> {
        val data = (runCatching { json.parseToJsonElement(body) as? JsonObject }.getOrNull())
            ?.get("data") as? JsonArray ?: return emptyList()
        return data.mapNotNull { (it as? JsonObject)?.let(::trackOf) }
    }

    private fun trackOf(o: JsonObject): DeezerTrack? {
        // An error comes back as {"error":{...}} with status 200.
        if (o["error"] != null) return null
        val id = o["id"]?.jsonPrimitive?.longOrNull ?: return null
        val title = o["title"]?.jsonPrimitive?.contentOrNull ?: return null
        val artist = (o["artist"] as? JsonObject)?.get("name")?.jsonPrimitive?.contentOrNull.orEmpty()
        val cover = (o["album"] as? JsonObject)?.get("cover_xl")?.jsonPrimitive?.contentOrNull
        return DeezerTrack(
            id = id,
            title = title,
            artist = artist,
            durationS = o["duration"]?.jsonPrimitive?.longOrNull ?: 0,
            isrc = o["isrc"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() },
            coverUrl = cover,
        )
    }

    private suspend fun get(url: String): String? = try {
        http.text(url)
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        null
    }

    private companion object {
        const val API: String = "https://api.deezer.com"
        val json: Json = Json { ignoreUnknownKeys = true }
    }
}
