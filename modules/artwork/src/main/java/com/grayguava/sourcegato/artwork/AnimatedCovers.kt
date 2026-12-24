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
import com.grayguava.sourcegato.artwork.providers.AppleCover
import com.grayguava.sourcegato.artwork.providers.AppleWebToken
import com.grayguava.sourcegato.artwork.providers.CommunityAnimatedCover
import com.grayguava.sourcegato.artwork.providers.TidalAnimatedCover
import com.grayguava.sourcegato.net.Http
import java.util.Locale
import kotlinx.coroutines.CancellationException

/**
 * Animated covers, from the catalogues the caller switched on, in their
 * order. The first source with a confident match wins; a source that
 * cannot be reached is skipped (and logged) rather than failing the
 * lookup, so the still cover always stands underneath. Spotify Canvas
 * is deliberately not a bundled source: it needs the listener's own
 * Spotify sign-in, which is app plumbing, not library plumbing.
 *
 * [communityManifestUrls] is configuration, not UI: declare the
 * community indexes to use (possibly several), or none to disable the
 * community source.
 */
public class AnimatedCovers(
    public val config: () -> AnimatedCoverConfig,
    private val http: Http,
    private val logger: SourceLogger = SourceLogger.None,
    communityManifestUrls: List<String> = emptyList(),
    customProviders: List<AnimatedCoverProvider> = emptyList(),
) {
    /**
     * Value-constructor kept for callers that freeze their config.
     */
    public constructor(
        configValue: AnimatedCoverConfig,
        http: Http,
        logger: SourceLogger = SourceLogger.None,
        communityManifestUrls: List<String> = emptyList(),
        customProviders: List<AnimatedCoverProvider> = emptyList(),
    ) : this({ configValue }, http, logger, communityManifestUrls, customProviders)

    private val bundled: Map<String, AnimatedCoverProvider> = buildMap {
        put(AnimatedCoverSources.APPLE, AppleAnimatedCover(http, AppleWebToken(http), AppleCover(http)))
        put(AnimatedCoverSources.TIDAL, TidalAnimatedCover(http))
        if (communityManifestUrls.isNotEmpty()) {
            put(AnimatedCoverSources.COMMUNITY, CommunityAnimatedCover(http, communityManifestUrls))
        }
        customProviders.forEach { put(it.id, it) }
    }

    /** The animated cover for [request] (already cleaned), or null when no source has one. */
    public suspend fun animatedFor(request: CoverRequest): AnimatedCover? {
        if (request.title.isBlank() || request.artist.isBlank()) return null
        for (provider in resolveAnimatedOrder(config(), bundled)) {
            val hit = try {
                provider.animated(request)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                logger.w("covers", "animated lookup failed via ${provider.id}", e)
                null
            }
            if (hit != null) return hit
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
        return ordered
    }
}
