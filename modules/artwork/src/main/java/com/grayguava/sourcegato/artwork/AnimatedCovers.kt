package com.grayguava.sourcegato.artwork

import com.grayguava.sourcegato.api.SourceLogger
import com.grayguava.sourcegato.api.TrackNameCleaner
import com.grayguava.sourcegato.api.artwork.AnimatedCover
import com.grayguava.sourcegato.api.artwork.AnimatedCoverConfig
import com.grayguava.sourcegato.api.artwork.AnimatedCoverProvider
import com.grayguava.sourcegato.api.artwork.AnimatedCoverSources
import com.grayguava.sourcegato.api.artwork.CoverRequest
import com.grayguava.sourcegato.api.artwork.SourceToggle
import com.grayguava.sourcegato.artwork.providers.AppleAnimatedCover
import com.grayguava.sourcegato.artwork.providers.AppleWebToken
import com.grayguava.sourcegato.artwork.providers.CommunityAnimatedCover
import com.grayguava.sourcegato.artwork.providers.TidalAnimatedCover
import com.grayguava.sourcegato.artwork.providers.normalize
import com.grayguava.sourcegato.artwork.providers.splitArtists
import com.grayguava.sourcegato.net.Http
import java.io.File
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/**
 * Animated covers, from the catalogues the caller switched on, in their
 * order. The first source with a confident match wins; a source that
 * cannot be reached is skipped (and logged) rather than failing the
 * lookup, so the still cover always stands underneath. Spotify Canvas
 * is deliberately not a bundled source: it needs the listener's own
 * Spotify sign-in, which is app plumbing, not library plumbing.
 *
 * Answers are cached like [CoverService]: hits persist to [cacheFile]
 * when given (per source, so re-ordering asks only unanswered sources),
 * while misses are remembered for the session only — providers report
 * miss and failure alike as null, so a network-caused miss must not be
 * persisted as "no cover exists". Providers search by free text and
 * can return the wrong record, so every hit is re-checked against the
 * request here before it is accepted or cached.
 *
 * [communityManifestUrls] is configuration, not UI: declare the
 * community indexes to use (possibly several), or none to disable the
 * community source.
 */
public class AnimatedCovers(
    public val config: () -> AnimatedCoverConfig,
    private val http: Http,
    private val cacheFile: File? = null,
    private val logger: SourceLogger = SourceLogger.None,
    communityManifestUrls: List<String> = emptyList(),
    customProviders: List<AnimatedCoverProvider> = emptyList(),
    appleToken: AppleWebToken? = null,
) {
    /**
     * Value-constructor kept for callers that freeze their config.
     */
    public constructor(
        configValue: AnimatedCoverConfig,
        http: Http,
        cacheFile: File? = null,
        logger: SourceLogger = SourceLogger.None,
        communityManifestUrls: List<String> = emptyList(),
        customProviders: List<AnimatedCoverProvider> = emptyList(),
        appleToken: AppleWebToken? = null,
    ) : this(
        { configValue }, http, cacheFile, logger, communityManifestUrls, customProviders, appleToken,
    )

    private val bundled: Map<String, AnimatedCoverProvider> = buildMap {
        put(AnimatedCoverSources.APPLE, AppleAnimatedCover(http, appleToken ?: AppleWebToken(http)))
        put(AnimatedCoverSources.TIDAL, TidalAnimatedCover(http))
        if (communityManifestUrls.isNotEmpty()) {
            put(AnimatedCoverSources.COMMUNITY, CommunityAnimatedCover(http, communityManifestUrls))
        }
        customProviders.forEach { put(it.id, it) }
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    /** Per-source hits (disk-persisted, full encoding). Misses live only in [misses]. */
    private val hits = ConcurrentHashMap<String, String>()

    /** Per-source misses remembered for this process only; never persisted. */
    private val misses: MutableSet<String> = ConcurrentHashMap.newKeySet()

    init {
        cacheFile?.let { f ->
            scope.launch {
                withContext(Dispatchers.IO) {
                    runCatching {
                        JSON.decodeFromString(MapSerializer(String.serializer(), String.serializer()), f.readText())
                    }.getOrNull()?.let(hits::putAll)
                }
            }
        }
    }

    /** The animated cover for [request] (already cleaned), or null when no source has one. */
    public suspend fun animatedFor(request: CoverRequest): AnimatedCover? {
        if (request.title.isBlank() || request.artist.isBlank()) return null
        val key = keyOf(request.title, request.artist, request.album)
        for (provider in resolveAnimatedOrder(config(), bundled)) {
            val cacheKey = cacheKey(key, provider.id)
            hits[cacheKey]?.let { return decodeHit(it, provider.id) }
            if (cacheKey in misses) continue
            val hit = try {
                provider.animated(request)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                logger.w("covers", "animated lookup failed for $key via ${provider.id}", e)
                null
            }
            if (hit == null || !accepts(hit, request)) {
                misses += cacheKey
                continue
            }
            hits[cacheKey] = encodeHit(hit)
            misses.remove(cacheKey)
            save()
            return hit
        }
        return null
    }

    /** Cleaned convenience path, mirroring [CoverService.coverFor]. */
    public suspend fun animatedFor(
        title: String,
        artist: String,
        album: String? = null,
        durationMs: Long = 0,
    ): AnimatedCover? {
        val cleaned = TrackNameCleaner.clean(title, artist)
        return animatedFor(CoverRequest(cleaned.title, cleaned.artist, album, durationMs))
    }

    /** A previously resolved loop, ready before anything displays. */
    public fun cached(title: String, artist: String, album: String? = null): AnimatedCover? {
        val cleaned = TrackNameCleaner.clean(title, artist)
        val key = keyOf(cleaned.title, cleaned.artist, album)
        for (provider in resolveAnimatedOrder(config(), bundled)) {
            val cacheKey = cacheKey(key, provider.id)
            hits[cacheKey]?.let { return decodeHit(it, provider.id) }
            if (cacheKey in misses) continue
            return null
        }
        return null
    }

    /**
     * Whether a provider's answer really belongs to [request]. Providers
     * stamp the fields they matched on; a stated title must equal the
     * asked title (normalized), every wanted artist must be credited,
     * and the album must agree when both sides know it.
     */
    internal fun accepts(hit: AnimatedCover, request: CoverRequest): Boolean {
        val hitTitle = hit.title
        val hitAlbum = hit.album
        val titleOk = hitTitle == null || request.title.isBlank() ||
            normalize(hitTitle) == normalize(request.title)
        val wanted = splitArtists(request.artist)
        val credited = splitArtists(hit.artist.orEmpty())
        val artistOk = hit.artist == null || request.artist.isBlank() ||
            (wanted.isNotEmpty() && credited.isNotEmpty() && wanted.all { want -> credited.any { it == want } })
        val albumOk = hitAlbum.isNullOrBlank() || request.album.isNullOrBlank() ||
            normalize(hitAlbum) == normalize(request.album.orEmpty())
        return titleOk && artistOk && albumOk
    }

    private fun encodeHit(hit: AnimatedCover): String =
        listOf(hit.url, hit.transport ?: "", hit.posterUrl ?: "").joinToString(SEP)

    private fun decodeHit(encoded: String, sourceId: String): AnimatedCover {
        val parts = encoded.split(SEP)
        return AnimatedCover(
            url = parts.firstOrNull().orEmpty(),
            sourceId = sourceId,
            transport = parts.getOrNull(1)?.takeIf { it.isNotBlank() },
            posterUrl = parts.getOrNull(2)?.takeIf { it.isNotBlank() },
        )
    }

    private fun save() {
        val f = cacheFile ?: return
        scope.launch {
            runCatching {
                if (hits.size > MAX_ENTRIES) hits.keys.take(hits.size - MAX_ENTRIES).forEach(hits::remove)
                val tmp = File(f.parentFile, "${f.name}.tmp")
                tmp.writeText(JSON.encodeToString(MapSerializer(String.serializer(), String.serializer()), HashMap(hits)))
                tmp.renameTo(f)
            }
        }
    }

    private fun keyOf(title: String, artist: String, album: String?): String = listOf(
        primaryArtist(artist), title, album.orEmpty(),
    ).joinToString("|") { it.lowercase(Locale.ROOT) }

    private fun cacheKey(songKey: String, sourceId: String): String = songKey + SEP + sourceId

    private fun resolveAnimatedOrder(
        config: AnimatedCoverConfig,
        providers: Map<String, AnimatedCoverProvider>,
    ): List<AnimatedCoverProvider> {
        val seen = mutableSetOf<String>()
        val ordered = mutableListOf<AnimatedCoverProvider>()
        fun add(id: String) {
            if (!seen.add(id)) return
            providers[id]?.let { ordered += it }
        }
        for (toggle in config.sources) {
            if (toggle.enabled) add(toggle.sourceId)
        }
        for (id in AnimatedCoverSources.DEFAULT_ORDER) {
            if (config.sources.none { it.sourceId == id && !it.enabled }) add(id)
        }
        config.customProviders.forEach { add(it.id) }
        return ordered
    }

    private companion object {
        const val MAX_ENTRIES: Int = 3_000
        const val SEP: String = ""
        val JSON: Json = Json { ignoreUnknownKeys = true }
    }
}
