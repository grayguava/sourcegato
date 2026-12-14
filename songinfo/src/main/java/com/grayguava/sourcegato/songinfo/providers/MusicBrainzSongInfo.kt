package com.grayguava.sourcegato.songinfo

import com.grayguava.sourcegato.api.metadata.SongInfoQuery
import com.grayguava.sourcegato.net.Http
import java.text.Normalizer
import java.util.Locale
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.*
import okhttp3.HttpUrl.Companion.toHttpUrl

/** One recording's credits and release data as MusicBrainz states them. */
internal data class TrackMetadata(
    val recordingId: String,
    val title: String,
    val credits: String,
    val isrcs: List<String>,
    val album: String?,
    val releaseDate: String?,
    val durationMs: Long,
)

/**
 * Recording lookup against MusicBrainz. Requests are gated to at most one a
 * second (their usage policy) and serialised per instance; matches and
 * misses are cached, network failures are never cached.
 */
internal class MusicBrainzSongInfo(private val http: Http) {
    private val gate = Mutex()
    private var last = 0L
    private val cache = object : LinkedHashMap<String, TrackMetadata?>() {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, TrackMetadata?>?) = size > 200
    }
    private val lock = Mutex()
    private val headers = mapOf("User-Agent" to "sourcegato (https://github.com/grayguava/sourcegato)")

    suspend fun lookup(query: SongInfoQuery): TrackMetadata? = lock.withLock {
        if (query.durationMs <= 0 || query.artist.isBlank() || query.title.isBlank()) return@withLock null
        val key = "${query.videoId}|${query.title}|${query.artist}|${query.albumName}|${query.durationMs}"
        if (cache.containsKey(key)) return@withLock cache[key]
        val searchQuery = "recording:\"${escape(query.title)}\" AND artist:\"${escape(query.artist)}\""
        val url = "https://musicbrainz.org/ws/2/recording/".toHttpUrl().newBuilder()
            .addQueryParameter("query", searchQuery).addQueryParameter("fmt", "json")
            .addQueryParameter("limit", "10").build()
        val response = politely { http.text(url.toString(), headers) }
        val match = select(Json.parseToJsonElement(response).jsonObject, query)
        cache[key] = match
        match
    }

    private suspend fun <T> politely(block: suspend () -> T): T = gate.withLock {
        val wait = 1_100L - (System.nanoTime() - last) / 1_000_000
        if (wait > 0) delay(wait)
        try { block() } finally { last = System.nanoTime() }
    }

    /** Reject ambiguity, different versions and duration/artist mismatches rather than invent credits. */
    internal fun select(response: JsonObject, query: SongInfoQuery): TrackMetadata? {
        if (query.durationMs <= 0) return null
        val wantedArtists = query.artist.split(Regex("[,;&]| feat\\. | ft\\. | & ", RegexOption.IGNORE_CASE))
            .map(::normal).filter(String::isNotEmpty)
        val matches = (response["recordings"] as? JsonArray).orEmpty().mapNotNull { item ->
            val rec = item as? JsonObject ?: return@mapNotNull null
            val title = rec.text("title") ?: return@mapNotNull null
            val length = rec["length"]?.jsonPrimitive?.longOrNull ?: return@mapNotNull null
            if (normal(title) != normal(query.title) || kotlin.math.abs(length - query.durationMs) > 3_000) return@mapNotNull null
            val artists = (rec["artist-credit"] as? JsonArray).orEmpty().mapNotNull { a ->
                (a as? JsonObject)?.let { it.text("name") ?: (it["artist"] as? JsonObject)?.text("name") }
            }
            if (wantedArtists.isEmpty() || wantedArtists.none { it in artists.map(::normal) }) return@mapNotNull null
            val releases = (rec["releases"] as? JsonArray).orEmpty().mapNotNull { it as? JsonObject }
            val album = releases.firstOrNull { normal(it.text("title").orEmpty()) == normal(query.albumName.orEmpty()) }
                ?: if (!query.albumName.isNullOrBlank()) return@mapNotNull null else releases.firstOrNull()
            val id = rec.text("id")?.takeIf { it.matches(Regex("[a-f0-9-]{36}")) } ?: return@mapNotNull null
            TrackMetadata(id, title, artists.joinToString(", "),
                (rec["isrcs"] as? JsonArray).orEmpty().mapNotNull { it.jsonPrimitive.contentOrNull }
                    .filter { it.matches(Regex("[A-Z]{2}[A-Z0-9]{3}[0-9]{7}")) }.distinct(),
                album?.text("title"), album?.text("date") ?: rec.text("first-release-date"), length)
        }.distinctBy { it.recordingId }
        return matches.singleOrNull()
    }

    private fun JsonObject.text(key: String) = (get(key) as? JsonPrimitive)?.contentOrNull
    private fun escape(s: String) = s.replace("\\", "\\\\").replace("\"", "\\\"")
    private fun normal(s: String) = Normalizer.normalize(s, Normalizer.Form.NFKC).lowercase(Locale.ROOT)
        .replace(Regex("[^\\p{L}\\p{N}]"), "")
}
