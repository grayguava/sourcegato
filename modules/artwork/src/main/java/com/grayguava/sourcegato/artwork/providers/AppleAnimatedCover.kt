package com.grayguava.sourcegato.artwork.providers

import com.grayguava.sourcegato.api.artwork.AnimatedCover
import com.grayguava.sourcegato.api.artwork.AnimatedCoverProvider
import com.grayguava.sourcegato.api.artwork.AnimatedCoverSources
import com.grayguava.sourcegato.api.artwork.CoverRequest
import com.grayguava.sourcegato.net.Http
import java.util.Locale
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runInterruptible
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/**
 * Apple Music's motion artwork: the looping clip on an album page
 * (`editorialVideo` in its catalogue). Found by a scored catalogue
 * search with the web player's token: hits are ranked on how well
 * artist/title/album line up, compilations and radio-style playlists
 * are dropped outright, and anything below the floor is skipped —
 * a free-text search will happily return the wrong album, and a wrong
 * clip is worse than none. No duration term: scoring replaces the
 * strict length match the still cover needs. Square clip first, HLS.
 */
internal class AppleAnimatedCover(
    private val http: Http,
    private val token: AppleWebToken,
) : AnimatedCoverProvider {

    override val id: String = AnimatedCoverSources.APPLE

    private val storefront: String by lazy {
        Locale.getDefault().country.takeIf { it.length == 2 }?.lowercase(Locale.ROOT) ?: "us"
    }

    override suspend fun animated(request: CoverRequest): AnimatedCover? {
        val bearer = token.get() ?: return null

        val term = buildString {
            if (!request.title.contains(request.artist, ignoreCase = true)) {
                append(request.artist).append(' ')
            }
            append(request.title)
            val album = request.album
            if (!album.isNullOrBlank() && !request.title.contains(album, ignoreCase = true)) {
                append(' ').append(album)
            }
        }

        val url = "$AMP/$storefront/search".toHttpUrl().newBuilder()
            .addQueryParameter("term", term)
            .addQueryParameter("types", "songs")
            .addQueryParameter("limit", "10")
            .addQueryParameter("extend", "editorialVideo")
            .addQueryParameter("include", "albums")
            .build().toString()

        val body = get(url, bearer) ?: return null
        val root = runCatching { json.parseToJsonElement(body).jsonObject }.getOrNull() ?: return null
        val hits = root["results"]?.jsonObject?.get("songs")?.jsonObject?.get("data")?.jsonArray
            ?: return null

        val ranked = hits.mapNotNull { hit ->
            val song = hit as? JsonObject ?: return@mapNotNull null
            val score = score(song, request.title, request.artist, request.album) ?: return@mapNotNull null
            score to song
        }.sortedByDescending { it.first }

        for ((score, song) in ranked) {
            if (score < MIN_SCORE) break
            val attributes = song["attributes"]?.jsonObject ?: continue
            val songName = attributes.field("name")
            val songArtist = attributes.field("artistName")
            val albumName = attributes.field("albumName")

            attributes["editorialVideo"]?.jsonObject?.let { video ->
                motionClipOf(video)?.let { clip ->
                    return AnimatedCover(
                        url = clip.url,
                        sourceId = id,
                        transport = "hls",
                        title = songName,
                        artist = songArtist,
                        album = albumName,
                        posterUrl = clip.posterUrl,
                    )
                }
            }

            val albumId = albumIdOf(song) ?: continue
            fetchAlbum(albumId, bearer, songName, songArtist)?.let { return it }
        }
        return null
    }

    /**
     * How well a search hit lines up with what's playing, or null to reject
     * it outright. Artist is a gate rather than a score: a clip credited to
     * someone else is never the right one, however well the title reads.
     */
    internal fun score(song: JsonObject, title: String, artist: String, album: String?): Int? {
        val attributes = song["attributes"]?.jsonObject ?: return null
        val hitName = attributes.field("name").orEmpty()
        val hitArtist = attributes.field("artistName").orEmpty()
        val hitAlbum = attributes.field("albumName").orEmpty()

        if (isCompilation(hitName) || isCompilation(hitAlbum)) return null

        val wanted = splitArtists(artist)
        val credited = splitArtists(hitArtist)
        if (wanted.isEmpty() || credited.isEmpty()) return null
        if (!wanted.all { want -> credited.any { it == want } }) return null

        var score = 10

        val wantTitle = normalize(title)
        val hitTitle = normalize(hitName)
        score += when {
            hitTitle == wantTitle -> 15
            hitTitle.contains(wantTitle) || wantTitle.contains(hitTitle) -> 7
            // Same artist, different song: exactly the mismatch to keep out.
            else -> -10
        }

        if (!album.isNullOrBlank() && hitAlbum.isNotBlank()) {
            val wantAlbum = normalize(album)
            val gotAlbum = normalize(hitAlbum)
            score += when {
                gotAlbum == wantAlbum -> 20
                gotAlbum.contains(wantAlbum) || wantAlbum.contains(gotAlbum) -> 10
                else -> 0
            }
        }

        // A "(Deluxe)" or "(Remastered)" on one side only is a different
        // master of the same track, and often a different clip.
        for (word in EDITION_WORDS) {
            val inWanted = title.contains(word, ignoreCase = true)
            val inHit = hitName.contains(word, ignoreCase = true)
            if (inWanted && inHit) score += 5 else if (inHit) score -= 3
        }

        return score
    }

    private fun isCompilation(name: String): Boolean {
        val lower = name.lowercase(Locale.ROOT)
        return COMPILATION_MARKERS.any { lower.contains(it) }
    }

    private fun albumIdOf(song: JsonObject): String? {
        val fromRelationship = song["relationships"]?.jsonObject
            ?.get("albums")?.jsonObject
            ?.get("data")?.jsonArray?.firstOrNull()
            ?.jsonObject?.field("id")
        if (fromRelationship != null) return fromRelationship.takeUnless { it.startsWith("pl.") }

        // Not every hit expands its relationships, but the web URL always
        // ends in the album id: .../album/<slug>/<id>?i=<song id>
        val url = song["attributes"]?.jsonObject?.field("url") ?: return null
        return url.substringAfter("/album/", "")
            .substringBefore("?")
            .substringAfterLast("/")
            .takeIf { it.isNotBlank() && it.all(Char::isDigit) }
    }

    private suspend fun fetchAlbum(
        albumId: String,
        bearer: String,
        songTitle: String?,
        songArtist: String?,
    ): AnimatedCover? {
        val url = "$AMP/$storefront/albums/$albumId".toHttpUrl().newBuilder()
            .addQueryParameter("extend", "editorialVideo")
            .build().toString()
        val body = get(url, bearer) ?: return null
        val album = runCatching {
            json.parseToJsonElement(body).jsonObject["data"]?.jsonArray?.firstOrNull()?.jsonObject
        }.getOrNull() ?: return null

        val attributes = album["attributes"]?.jsonObject ?: return null
        val albumName = attributes.field("name").orEmpty()
        if (isCompilation(albumName)) return null

        val video = attributes["editorialVideo"]?.jsonObject ?: return null
        val clip = motionClipOf(video) ?: return null
        return AnimatedCover(
            url = clip.url,
            sourceId = id,
            transport = "hls",
            title = songTitle,
            artist = songArtist ?: attributes.field("artistName"),
            album = albumName,
            posterUrl = clip.posterUrl,
        )
    }

    internal data class Clip(val url: String, val posterUrl: String?)

    internal fun motionClipOf(video: JsonObject): Clip? {
        val keys = listOf(
            "motionDetailSquare", "motionSquareVideo1x1", "motionDetailRaw",
            "motionDetailTall", "motionTallVideo3x4",
        )
        for (key in keys) {
            val asset = video[key] as? JsonObject ?: continue
            val url = link(asset) ?: continue
            return Clip(url, posterOf(asset))
        }
        return null
    }

    /** Kept for album-shaped bodies (tests and any direct album reads). */
    internal fun motionClip(body: String): Clip? {
        val root = runCatching { json.parseToJsonElement(body) as? JsonObject }.getOrNull() ?: return null
        val album = (root["data"] as? JsonArray)?.firstOrNull() as? JsonObject ?: return null
        val attributes = album["attributes"] as? JsonObject ?: return null
        val video = attributes["editorialVideo"] as? JsonObject ?: return null
        return motionClipOf(video)
    }

    internal fun motionUrls(body: String): String? = motionClip(body)?.url

    private fun posterOf(asset: JsonObject): String? {
        val frame = asset["previewFrame"] as? JsonObject ?: return null
        val raw = (frame["url"] as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() } ?: return null
        return raw
            .replace("{w}", POSTER_SIZE)
            .replace("{h}", POSTER_SIZE)
            .replace("{f}", "jpg")
            .takeIf { "{" !in it }
    }

    private fun link(asset: JsonObject): String? =
        listOf("video", "videoUrl", "hlsUrl", "url").firstNotNullOfOrNull { k ->
            (asset[k] as? JsonPrimitive)?.contentOrNull?.toHttpUrlOrNull()
                ?.takeIf { it.isHttps && (it.host == "apple.com" || it.host.endsWith(".apple.com")) }
                ?.toString()
        }

    private suspend fun get(url: String, bearer: String): String? {
        repeat(2) {
            val (code, body) = try {
                runInterruptible(Dispatchers.IO) {
                    http.client.newCall(token.request(url, bearer)).execute()
                        .use { it.code to it.body?.string() }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                return null
            }
            when {
                code == 401 || code == 403 -> token.forget()
                code in 200..299 -> return body
                else -> return null
            }
        }
        return null
    }

    private fun JsonObject.field(name: String): String? =
        this[name]?.jsonPrimitive?.contentOrNull

    private companion object {
        const val AMP: String = "https://amp-api.music.apple.com/v1/catalog"
        const val POSTER_SIZE: String = "800"
        /** An exact artist + exact title alone reach 25; this only admits hits matching on both. */
        const val MIN_SCORE: Int = 12
        val EDITION_WORDS: List<String> =
            listOf("deluxe", "expanded", "remastered", "remix", "version", "edit", "mix", "bonus")
        val COMPILATION_MARKERS: List<String> = listOf(
            "playlist", "set list", "essentials", "dj mix", "mixed",
            "apple music", "today's hits", "session",
        )
        val json: Json = Json { ignoreUnknownKeys = true; isLenient = true }
    }
}
