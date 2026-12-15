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
import okhttp3.Request

/**
 * The Cover Art Archive's front cover, reached through MusicBrainz.
 *
 * MusicBrainz needs a recording scoring [MIN_SCORE] or more whose credited
 * artist matches and, when the length is known, is within 3 s of it. Release
 * kinds whose cover isn't the song's own album's are skipped, official
 * albums, singles and EPs lead, and the archive is then asked whether it
 * actually holds an image before its URL is taken.
 *
 * The search goes through the caller's [Http], whose per-host spacing keeps
 * MusicBrainz's one-request-a-second rule across every caller sharing the
 * instance, and it names the app in its User-Agent, as MusicBrainz asks.
 * The existence probe is a HEAD on the caller's own OkHttp client.
 */
internal class CoverArtArchiveCover(
    private val http: Http,
    private val userAgent: String,
) : CoverProvider {

    override val id: String = ArtworkSources.COVER_ART_ARCHIVE

    private val json = Json { ignoreUnknownKeys = true }

    override suspend fun cover(request: CoverRequest): CoverAnswer {
        val query = "recording:\"${escape(request.title)}\" AND artist:\"${escape(request.artist)}\""
        val url = "https://musicbrainz.org/ws/2/recording".toHttpUrl().newBuilder()
            .addQueryParameter("query", query)
            .addQueryParameter("fmt", "json")
            .addQueryParameter("limit", "5")
            .build()
        // "Busy" (503) and the like are no answer at all, so they throw and aren't cached.
        val body = http.text(url.toString(), headers = mapOf("User-Agent" to userAgent))
        if (body.isBlank()) return CoverAnswer.None(id)
        val groups = releaseGroups(json.parseToJsonElement(body).jsonObject, request.artist, request.album, request.durationMs)
        for (group in groups.take(3)) {
            // The archive answers 404 for an album it has no front cover for; older covers may lack the 1200px copy.
            for (size in listOf(1200, 500)) {
                val cover = "https://coverartarchive.org/release-group/$group/front-$size"
                val exists = runCatching {
                    http.client.newCall(Request.Builder().url(cover).head().header("User-Agent", userAgent).build()).execute()
                        .use { it.isSuccessful }
                }.getOrDefault(false)
                if (exists) return CoverAnswer.Found(id, cover)
            }
        }
        return CoverAnswer.None(id)
    }

    /**
     * Release groups of confident matches, best first: recordings scoring
     * [MIN_SCORE]+ whose credited artist matches and, when the length is
     * known, within 3 s of it. Compilations, DJ mixes, live and remix
     * releases are left out: a song's copy on "World Music Day" carries that
     * compilation's cover, not its own. With an [album] named, only release
     * groups of that name count. Official albums, singles and EPs lead.
     */
    internal fun releaseGroups(response: JsonObject, artist: String, album: String? = null, durationMs: Long = 0): List<String> {
        val wanted = normalizeForMatch(artist)
        val wantAlbum = album?.let { normalizeForMatch(TrackNameCleaner.clean(it, artist).title) }?.takeIf { it.isNotEmpty() }
        val ranked = mutableListOf<Pair<Int, String>>()
        response["recordings"].array().map { it.obj() }
            .filter { ((it["score"] as? JsonPrimitive)?.intOrNull ?: 0) >= MIN_SCORE }
            .filter { rec ->
                val credited = rec["artist-credit"].array().mapNotNull { it.obj()["name"].string() ?: it.obj()["artist"].obj()["name"].string() }
                credited.any { normalizeForMatch(it) == wanted || normalizeForMatch(it).contains(wanted) || wanted.contains(normalizeForMatch(it)) }
            }
            .filter { rec ->
                val length = (rec["length"] as? JsonPrimitive)?.intOrNull ?: return@filter true
                durationMs <= 0 || kotlin.math.abs(length - durationMs) <= 3_000
            }
            .forEach { rec ->
                rec["releases"].array().map { it.obj() }.forEach { rel ->
                    val group = rel["release-group"].obj()
                    val groupId = group["id"].string() ?: return@forEach
                    val secondary = group["secondary-types"].array().mapNotNull { it.string() }
                    if (secondary.any { it in SKIPPED_TYPES }) return@forEach
                    val title = normalizeForMatch(TrackNameCleaner.clean(group["title"].string() ?: rel["title"].string().orEmpty(), artist).title)
                    if (wantAlbum != null && title != wantAlbum && !title.contains(wantAlbum) && !wantAlbum.contains(title)) return@forEach
                    val primary = group["primary-type"].string()
                    val official = rel["status"].string() == "Official"
                    val rank = when {
                        official && secondary.isEmpty() && (primary == "Album" || primary == "Single" || primary == "EP") -> 0
                        official && secondary.isEmpty() -> 1
                        official -> 2
                        else -> 3
                    }
                    ranked += rank to groupId
                }
            }
        return ranked.sortedBy { it.first }.map { it.second }.distinct()
    }

    /** Lucene's special characters, escaped for a quoted phrase. */
    private fun escape(s: String) = s.replace("\\", "\\\\").replace("\"", "\\\"")

    private fun JsonElement?.obj(): JsonObject = this as? JsonObject ?: JsonObject(emptyMap())
    private fun JsonElement?.array(): List<JsonElement> = (this as? JsonArray).orEmpty()
    private fun JsonElement?.string(): String? = (this as? JsonPrimitive)?.contentOrNull

    private companion object {
        const val MIN_SCORE = 90
        /** Release kinds whose cover isn't the song's own album's. */
        val SKIPPED_TYPES = setOf("Compilation", "DJ-mix", "Live", "Remix", "Mixtape/Street", "Demo")
    }
}
