package com.grayguava.sourcegato.artwork.providers

import com.grayguava.sourcegato.api.artwork.ArtworkSources
import com.grayguava.sourcegato.api.artwork.CoverAnswer
import com.grayguava.sourcegato.api.artwork.CoverProvider
import com.grayguava.sourcegato.api.artwork.CoverRequest
import com.grayguava.sourcegato.net.Http
import java.text.Normalizer
import java.time.Instant
import java.util.Locale
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.*
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/**
 * Apple Music's cover for the exact recording, as its catalogue lookup
 * matched it: title, credited artist, length and album all have to agree,
 * and only one album may match. Apple's masters run to 3000px, the sharpest
 * of the catalogues, and its match is the strictest.
 *
 * The lookup is keyed on the length, so it is only asked once that is known.
 * Requests go through the caller's [Http], whose per-host spacing covers
 * Apple's one-every-3.1s rule; matches and misses are cached a day per
 * provider instance, transient failures propagate so the caller can retry.
 */
internal class AppleCover(private val http: Http) : CoverProvider {

    override val id: String = ArtworkSources.APPLE

    private data class Entry(val release: AppleRelease?, val at: Long)
    internal data class Candidate(val track: AppleTrackMetadata, val albumId: Long?, val artworkUrl: String?)

    private val gate = Mutex()
    private val cache = object : LinkedHashMap<String, Entry>() {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Entry>?) = size > 200
    }

    override suspend fun cover(request: CoverRequest): CoverAnswer {
        if (request.durationMs <= 0) return CoverAnswer.None(id)
        val url = release(request)?.artworkUrl
        return if (url != null) CoverAnswer.Found(id, url) else CoverAnswer.None(id)
    }

    /** The album [request] is on, for its cover; null unless the match is certain. */
    private suspend fun release(request: CoverRequest, country: String = Locale.getDefault().country): AppleRelease? =
        search(request, country)?.release

    /** The matched release for animated-cover lookups; same strict match as [cover]. */
    internal suspend fun releaseFor(request: CoverRequest, country: String): AppleRelease? =
        search(request, country)?.release

    private suspend fun search(request: CoverRequest, country: String): Entry? = gate.withLock {
        if (request.durationMs <= 0 || request.title.isBlank() || request.artist.isBlank()) return@withLock null
        val storefront = country.uppercase(Locale.ROOT).takeIf { it in Locale.getISOCountries() } ?: "US"
        val key = "${request.title}|${request.artist}|${request.album}|${request.durationMs}|$storefront"
        val now = System.nanoTime() / 1_000_000
        cache[key]?.takeIf { now - it.at < 86_400_000 }?.let { return@withLock it }
        var release: AppleRelease? = null
        for (store in listOf(storefront, "US").distinct()) {
            val url = "https://itunes.apple.com/search".toHttpUrl().newBuilder()
                .addQueryParameter("term", "${request.title} ${request.artist}")
                .addQueryParameter("country", store).addQueryParameter("media", "music")
                .addQueryParameter("entity", "song").addQueryParameter("limit", "25").build()
            val response = http.text(url.toString())
            val found = candidates(Json.parseToJsonElement(response).jsonObject, request)
            release = release ?: releaseOf(found, store)
            // Clean and explicit copies leave the track ambiguous everywhere; the album is then enough.
            if (release != null || found.distinctBy { it.track.id }.singleOrNull() != null) break
        }
        Entry(release, System.nanoTime() / 1_000_000).also { cache[key] = it }
    }

    internal fun selectRelease(response: JsonObject, request: CoverRequest, storefront: String = "US"): AppleRelease? =
        releaseOf(candidates(response, request), storefront)

    /** Every match on one album (by name): its art and id. Two albums is a guess, so none. */
    private fun releaseOf(found: List<Candidate>, storefront: String): AppleRelease? {
        if (found.isEmpty() || found.map { normalAlbum(it.track.album) }.distinct().size != 1) return null
        val pick = found.firstOrNull { it.albumId != null } ?: return null
        return AppleRelease(pick.albumId!!, pick.track.album, pick.artworkUrl, storefront.lowercase(Locale.ROOT))
    }

    internal fun candidates(response: JsonObject, request: CoverRequest): List<Candidate> {
        if (request.durationMs <= 0 || request.title.isBlank() || request.artist.isBlank()) return emptyList()
        val wantedArtists = artists(request.artist)
        return (response["results"] as? JsonArray).orEmpty().mapNotNull { item ->
            val row = item as? JsonObject ?: return@mapNotNull null
            if (row.text("kind") != "song") return@mapNotNull null
            val title = row.text("trackName") ?: return@mapNotNull null
            val artist = row.text("artistName") ?: return@mapNotNull null
            val album = row.text("collectionName") ?: return@mapNotNull null
            val duration = (row["trackTimeMillis"] as? JsonPrimitive)?.longOrNull ?: return@mapNotNull null
            if (normal(title) != normal(request.title) || duration <= 0 || kotlin.math.abs(duration - request.durationMs) > 3_000) return@mapNotNull null
            if (wantedArtists.isEmpty() || !artists(artist).containsAll(wantedArtists)) return@mapNotNull null
            val songAlbum = request.album
            if (!songAlbum.isNullOrBlank() && normalAlbum(album) != normalAlbum(songAlbum)) return@mapNotNull null
            val trackId = (row["trackId"] as? JsonPrimitive)?.longOrNull?.takeIf { it > 0 } ?: return@mapNotNull null
            val url = row.text("trackViewUrl")?.toHttpUrlOrNull()?.takeIf {
                it.isHttps && it.host in setOf("music.apple.com", "itunes.apple.com") && it.username.isEmpty() && it.password.isEmpty()
            } ?: return@mapNotNull null
            val track = AppleTrackMetadata(trackId, artist, album,
                row.text("releaseDate")?.let { runCatching { Instant.parse(it).toString().take(10) }.getOrNull() },
                row.text("primaryGenreName"), row.text("trackExplicitness")?.takeIf { it in setOf("explicit", "cleaned", "notExplicit") },
                row.positiveInt("trackNumber"), row.positiveInt("discNumber"), url.toString())
            Candidate(
                track,
                (row["collectionId"] as? JsonPrimitive)?.longOrNull?.takeIf { it > 0 },
                row.text("artworkUrl100")?.toHttpUrlOrNull()?.takeIf { it.isHttps && it.host.endsWith(".mzstatic.com") }?.toString(),
            )
        }
    }

    private fun JsonObject.text(key: String) = (get(key) as? JsonPrimitive)?.contentOrNull
    private fun JsonObject.positiveInt(key: String) = (get(key) as? JsonPrimitive)?.intOrNull?.takeIf { it > 0 }
    private fun artists(value: String) = value.split(Regex("[,;&]|\\s+(?:feat\\.|ft\\.)\\s+", RegexOption.IGNORE_CASE)).map(::normal).filter(String::isNotEmpty).toSet()
    private fun normalAlbum(value: String) = normal(value.replace(Regex("(?:\\s*(?:\\(Original (?:Motion Picture )?Soundtrack\\)|- (?:Single|EP)))+$", RegexOption.IGNORE_CASE), ""))
    private fun normal(value: String) = Normalizer.normalize(value, Normalizer.Form.NFKC).lowercase(Locale.ROOT).replace(Regex("[^\\p{L}\\p{N}]"), "")
}

/** Catalog information only: Apple previews and catalog badges never describe our audio stream. */
internal data class AppleTrackMetadata(
    val id: Long,
    val artist: String,
    val album: String,
    val releaseDate: String?,
    val genre: String?,
    val explicitness: String?,
    val trackNumber: Int?,
    val discNumber: Int?,
    val url: String,
)

/**
 * The album a song was matched to in Apple's catalogue: enough to show its
 * sharp cover. Clean and explicit copies of one album are separate albums to
 * Apple with the same art, so either stands for both.
 */
internal data class AppleRelease(
    val albumId: Long,
    val album: String,
    /** The cover at Apple's 100px size; any size up to the 3000px master is a change of the last path part. */
    val artworkUrl: String?,
    /** The storefront (lower case) the match came from. */
    val storefront: String,
)
