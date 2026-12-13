package com.grayguava.sourcegato.lyrics

import com.grayguava.sourcegato.api.TrackNameCleaner
import com.grayguava.sourcegato.api.lyrics.*
import com.grayguava.sourcegato.net.Http
import kotlin.math.abs
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.Request

/**
 * LRCLIB (lrclib.net): free, keyless, mostly line-synced, word sync for
 * some tracks. An exact match on title, artist and duration first; then a
 * search on title and artist, preferring synced results whose duration is
 * closest; then a free-text search on the cleaned title.
 */
internal object Lrclib {
    private const val BASE = "https://lrclib.net/api"
    private const val USER_AGENT = "sourcegato (https://github.com/grayguava/sourcegato)"

    /** A search hit further than this from the track's duration is a different recording. */
    private const val DURATION_TOLERANCE_S = 8.0
    /** Within this, a hit is the same recording. */
    private const val CLOSE_S = 2.0

    private const val RETRIES = 2
    private const val RETRY_WAIT_MS = 900L

    private val json = Json { ignoreUnknownKeys = true }

    suspend fun lookup(http: Http, title: String, artist: String, durationMs: Long): Lyrics? = coroutineScope {
        val cleaned = TrackNameCleaner.clean(title, artist)
        val durationS = durationMs / 1000.0

        // Each step returns at once with synced lyrics that fit the track;
        // plain text is kept in case no later step finds them in time.
        var plain: Lyrics? = null
        fun take(found: Lyrics?): Lyrics? {
            if (found is Lyrics.Synced && lyricsProblem(found, durationMs) == null) return found
            if (plain == null && found is Lyrics.Plain) plain = found
            return null
        }

        // The exact match and the search by fields go out together, so a slow
        // or busy exact lookup doesn't hold up the search behind it.
        val exact = if (durationMs > 0) async(Dispatchers.IO) {
            runCatching {
                request(
                    http,
                    "get",
                    "track_name" to cleaned.title,
                    "artist_name" to cleaned.artist,
                    "duration" to durationS.toLong().toString(),
                ) as? JsonObject
            }
        } else null
        val byFields = async(Dispatchers.IO) { runCatching { request(http, "search", "track_name" to cleaned.title, "artist_name" to cleaned.artist) } }
        val e = exact?.await()
        take(e?.getOrNull()?.let { toLyrics(it, durationMs) })?.let { return@coroutineScope it }
        val f = byFields.await()
        take(pick(f.getOrNull(), durationS, cleaned.title)?.let { toLyrics(it, durationMs) })?.let { return@coroutineScope it }
        // Both turned away rather than empty: LRCLIB is down, which the caller counts.
        if ((e == null || e.isFailure) && f.isFailure) throw f.exceptionOrNull()!!

        val byQuery = request(http, "search", "q" to "${cleaned.artist} ${cleaned.title}")
        take(pick(byQuery, durationS, cleaned.title, cleaned.artist)?.let { toLyrics(it, durationMs) })?.let { return@coroutineScope it }

        // The title alone, for an artist LRCLIB spells another way (accents, a
        // transliteration, a "feat." in the artist field). Only a hit by the
        // same artist counts, so a cover's words never sync to this song.
        val byTitle = request(http, "search", "track_name" to cleaned.title)
        take(pick(sameArtist(byTitle, cleaned.artist), durationS, cleaned.title)?.let { toLyrics(it, durationMs) })?.let { return@coroutineScope it }
        plain
    }

    /** The results whose artist matches [artist] loosely: one name inside the other, ignoring case, accents and punctuation. */
    internal fun sameArtist(results: JsonElement?, artist: String): JsonArray {
        val want = looseName(artist)
        if (want.length < 2) return JsonArray(emptyList())
        return JsonArray((results as? JsonArray).orEmpty().filterIsInstance<JsonObject>().filter { o ->
            val got = looseName(o.str("artistName").orEmpty())
            got.length >= 2 && (got.contains(want) || want.contains(got))
        })
    }

    private fun looseName(s: String): String =
        java.text.Normalizer.normalize(s, java.text.Normalizer.Form.NFD).replace(Regex("\\p{M}+"), "")
            .lowercase(java.util.Locale.ROOT).filter { it.isLetterOrDigit() }

    /**
     * The best search hit for a track [durationS] long: the synced result
     * closest in length within [CLOSE_S], else the closest synced one within
     * [DURATION_TOLERANCE_S], else the closest plain one. A recording a few
     * seconds longer (an intro, a radio edit) puts every line off by that
     * much, so length matters more than the order LRCLIB lists them in.
     * A hit under another [title] (or, for a free-text search, by another
     * [artist]), or marked instrumental, is passed over.
     */
    internal fun pick(results: JsonElement?, durationS: Double, title: String? = null, artist: String? = null): JsonObject? {
        val all = (results as? JsonArray).orEmpty().filterIsInstance<JsonObject>()
            .filter { title == null || LyricsQuality.sameTitle(title, it.str("trackName")) }
            .filter { artist == null || LyricsQuality.sameArtist(artist, it.str("artistName")) }
            .filterNot { (it["instrumental"] as? JsonPrimitive)?.booleanOrNull == true }
        fun gap(o: JsonObject) = if (durationS <= 0) 0.0 else abs((o.num("duration") ?: durationS) - durationS)
        val near = all.filter { durationS <= 0 || gap(it) <= DURATION_TOLERANCE_S }.sortedBy(::gap)
        val synced = near.filter { !it.str("syncedLyrics").isNullOrBlank() }
        return synced.firstOrNull { gap(it) <= CLOSE_S }
            ?: synced.firstOrNull()
            ?: near.firstOrNull { !it.str("plainLyrics").isNullOrBlank() }
    }

    private fun toLyrics(obj: JsonObject, durationMs: Long): Lyrics? {
        if ((obj["instrumental"] as? JsonPrimitive)?.booleanOrNull == true) return null
        obj.str("syncedLyrics")?.takeIf { it.isNotBlank() }?.let { lrc ->
            val lines = LrcParser.parse(lrc, durationMs)
            val recordingMs = obj.num("duration")?.takeIf { it > 0 }?.let { (it * 1000).toLong() } ?: 0
            if (lines.isNotEmpty()) return Lyrics.Synced(lines, "LRCLIB", recordingMs = recordingMs)
        }
        return obj.str("plainLyrics")?.takeIf { it.isNotBlank() }?.let { Lyrics.Plain(it.trim(), "LRCLIB") }
    }

    private fun request(http: Http, path: String, vararg params: Pair<String, String>): JsonElement? {
        val url = "$BASE/$path".toHttpUrl().newBuilder().apply {
            params.forEach { (k, v) -> addQueryParameter(k, v) }
        }.build()
        // LRCLIB is often busy (503) or rate-limits (429) for a moment; a
        // short wait and another try usually gets through.
        for (attempt in 0..RETRIES) {
            val call = http.client.newCall(Request.Builder().url(url).header("User-Agent", USER_AGENT).build())
            val busy = call.execute().use { response ->
                if (response.code == 404) return null
                if (response.code == 429 || response.code in 500..599) {
                    if (attempt == RETRIES) throw java.io.IOException("LRCLIB answered ${response.code}")
                    true
                } else {
                    if (!response.isSuccessful) throw java.io.IOException("LRCLIB answered ${response.code}")
                    return response.body?.string()?.let(json::parseToJsonElement)
                }
            }
            if (busy) Thread.sleep(RETRY_WAIT_MS * (attempt + 1))
        }
        return null
    }

    private fun JsonObject.str(key: String): String? = (this[key] as? JsonPrimitive)?.contentOrNull
    private fun JsonObject.num(key: String): Double? = (this[key] as? JsonPrimitive)?.doubleOrNull
}
