package com.grayguava.sourcegato.artwork.providers

import com.grayguava.sourcegato.api.TrackNameCleaner
import com.grayguava.sourcegato.api.artwork.ArtworkSources
import com.grayguava.sourcegato.api.artwork.CoverAnswer
import com.grayguava.sourcegato.api.artwork.CoverProvider
import com.grayguava.sourcegato.api.artwork.CoverRequest
import com.grayguava.sourcegato.artwork.normalizeForMatch
import com.grayguava.sourcegato.net.Http
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import okhttp3.HttpUrl.Companion.toHttpUrl

/**
 * Deezer's cover for the same recording: title, credited artist and length
 * within 3 s, and the same album when the song names one. Its covers go to
 * 1200px, and its catalogue carries extended mixes and compilations that
 * Apple's doesn't, which is why the length check is the whole point.
 *
 * Matched on the length, so it is only asked once that is known.
 */
internal class DeezerCover(private val http: Http) : CoverProvider {

    override val id: String = ArtworkSources.DEEZER

    private val json = Json { ignoreUnknownKeys = true }

    override suspend fun cover(request: CoverRequest): CoverAnswer {
        if (request.durationMs <= 0) return CoverAnswer.None(id)
        val url = "https://api.deezer.com/search".toHttpUrl().newBuilder()
            // Plain words: the field syntax (artist:"…" track:"…") answered nothing when tested on 2026-10-24.
            .addQueryParameter("q", "${request.title} ${request.artist}")
            .addQueryParameter("limit", "15")
            .build()
        val body = http.text(url.toString())
        val found = cover(json.parseToJsonElement(body).jsonObject, request.title, request.artist, request.album, request.durationMs)
        return if (found != null) CoverAnswer.Found(id, found) else CoverAnswer.None(id)
    }

    /** The cover among Deezer's search [response] rows, or null when none is this recording. */
    internal fun cover(response: JsonObject, title: String, artist: String, album: String?, durationMs: Long): String? {
        // Over quota Deezer answers 200 with an error object: no answer, not a "no".
        if (response["error"] != null) throw java.io.IOException("Deezer: ${response["error"]}")
        val wanted = normalizeForMatch(artist)
        val matches = response["data"].array().map { it.obj() }.filter { row ->
            val name = row["title_short"].string() ?: row["title"].string() ?: return@filter false
            val credited = row["artist"].obj()["name"].string()?.let(::normalizeForMatch) ?: return@filter false
            val seconds = (row["duration"] as? JsonPrimitive)?.intOrNull ?: return@filter false
            normalizeForMatch(TrackNameCleaner.clean(name, artist).title) == normalizeForMatch(title) &&
                (credited == wanted || credited.contains(wanted) || wanted.contains(credited)) &&
                kotlin.math.abs(seconds * 1000L - durationMs) <= 3_000
        }
        val sameAlbum = album?.takeIf { it.isNotBlank() }?.let { a -> matches.filter { normalizeForMatch(it["album"].obj()["title"].string().orEmpty()) == normalizeForMatch(a) } }
        // With an album named, only that album's sleeve; without one, the top match's.
        val pick = (if (album.isNullOrBlank()) matches else sameAlbum.orEmpty()).firstOrNull() ?: return null
        return pick["album"].obj()["cover_xl"].string()?.takeIf { it.startsWith("https://") }
    }

    private fun JsonElement?.obj(): JsonObject = this as? JsonObject ?: JsonObject(emptyMap())
    private fun JsonElement?.array(): List<JsonElement> = (this as? JsonArray).orEmpty()
    private fun JsonElement?.string(): String? = (this as? JsonPrimitive)?.contentOrNull
}
