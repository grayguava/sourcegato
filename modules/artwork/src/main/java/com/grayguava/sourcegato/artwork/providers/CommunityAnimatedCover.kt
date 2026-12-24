package com.grayguava.sourcegato.artwork.providers

import com.grayguava.sourcegato.api.artwork.AnimatedCover
import com.grayguava.sourcegato.api.artwork.AnimatedCoverProvider
import com.grayguava.sourcegato.api.artwork.AnimatedCoverSources
import com.grayguava.sourcegato.api.artwork.CoverRequest
import com.grayguava.sourcegato.net.Http
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/**
 * A community-curated song+artist to looping-video index, published as one
 * JSON file per manifest URL and mirrored by whoever maintains it. The
 * consumer declares which manifests to use (URLs are configuration, not
 * UI); each is fetched once and held for [TTL_MS], and a failed fetch
 * keeps serving whatever was last read.
 */
internal class CommunityAnimatedCover(
    private val http: Http,
    private val manifestUrls: List<String>,
) : AnimatedCoverProvider {

    override val id: String = AnimatedCoverSources.COMMUNITY

    internal data class Entry(
        val song: String,
        val artist: String,
        val album: String,
        val url: String,
    )

    private val gate = Mutex()
    @Volatile private var entries: List<Entry> = emptyList()
    @Volatile private var fetchedAtMs: Long = 0L

    override suspend fun animated(request: CoverRequest): AnimatedCover? {
        val index = manifest().ifEmpty { return null }
        val wantTitle = normalize(request.title)
        val wantArtist = normalize(request.artist)
        val wantAlbum = request.album?.let(::normalize)

        // Contributors write titles as they please, so match on containment
        // rather than equality; the album check keeps it honest when known.
        val hit = index.firstOrNull { entry ->
            val song = normalize(entry.song)
            val credited = normalize(entry.artist)
            val listed = normalize(entry.album)
            val titleOk = song.isNotBlank() && (song in wantTitle || wantTitle in song)
            val artistOk = credited.isNotBlank() && (credited in wantArtist || wantArtist in credited)
            val albumOk = listed.isBlank() || wantAlbum.isNullOrBlank() || listed == wantAlbum
            titleOk && artistOk && albumOk
        } ?: return null
        return AnimatedCover(
            url = hit.url,
            sourceId = id,
            title = hit.song,
            artist = hit.artist,
            album = hit.album.takeIf { it.isNotBlank() },
        )
    }

    private suspend fun manifest(): List<Entry> = gate.withLock {
        val now = System.currentTimeMillis()
        if (entries.isNotEmpty() && now - fetchedAtMs < TTL_MS) return entries
        if (now - fetchedAtMs < TTL_MS && entries.isEmpty()) return entries
        val parsed = manifestUrls.flatMap { url ->
            val body = try {
                http.text(url)
            } catch (e: Exception) {
                null
            } ?: return@flatMap emptyList()
            parseManifest(body)
        }
        if (parsed.isNotEmpty()) entries = parsed
        fetchedAtMs = now
        entries
    }

    internal fun parseManifest(body: String): List<Entry> {
        val root = runCatching { json.parseToJsonElement(body) as? JsonObject }.getOrNull() ?: return emptyList()
        val items = root["items"] as? JsonArray ?: return emptyList()
        return items.mapNotNull { item ->
            val obj = item as? JsonObject ?: return@mapNotNull null
            val song = obj.field("song") ?: return@mapNotNull null
            val artist = obj.field("artist") ?: return@mapNotNull null
            val url = obj.field("url") ?: return@mapNotNull null
            Entry(song, artist, obj.field("album").orEmpty(), url)
        }
    }

    private fun JsonObject.field(name: String): String? =
        this[name]?.jsonPrimitive?.contentOrNull

    private companion object {
        const val TTL_MS: Long = 30L * 60 * 1000
        val json: Json = Json { ignoreUnknownKeys = true; isLenient = true }
    }
}
