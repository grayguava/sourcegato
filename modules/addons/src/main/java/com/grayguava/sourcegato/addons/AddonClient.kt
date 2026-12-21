package com.grayguava.sourcegato.addons

import com.grayguava.sourcegato.api.addons.AddonCandidate
import com.grayguava.sourcegato.api.addons.AddonManifest
import com.grayguava.sourcegato.api.addons.AddonQualityTier
import com.grayguava.sourcegato.api.addons.AddonStream
import com.grayguava.sourcegato.net.Http
import com.grayguava.sourcegato.net.HttpException
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/** Something about this addon or its URL that trying again will not fix. */
public class AddonRejectedException(message: String) : Exception(message)

/** The addon is momentarily not answering: down, overloaded, rate limiting. */
public class AddonUnavailableException(message: String, cause: Throwable? = null) : Exception(message, cause)

/** The addon answered, and does not have what was asked for. A miss, not a fault. */
public class AddonNotFoundException : Exception("Not held by this addon")

/** The outcome of testing one addon source, as a settings screen would show it. */
public sealed interface AddonProbeResult {
    /** The addon answered; [manifest] is published or synthesised from a working search. */
    public data class Healthy(public val manifest: AddonManifest) : AddonProbeResult

    /** The URL is not a usable addon (bad manifest, refused access). */
    public data class Rejected(public val reason: String) : AddonProbeResult

    /** The addon could not be reached or is busy; worth asking again later. */
    public data class Unavailable(public val reason: String) : AddonProbeResult
}

/**
 * One addon server over the shared spaced [Http]: manifest, search and
 * stream, with successful answers cached (manifests/searches 10 minutes,
 * streams 5) and identical concurrent requests coalesced. Failures are
 * never cached.
 *
 * The manifest is a *description* of an addon; the endpoints are the
 * addon. A server that never published one is identified by probing
 * `/search` instead and given a synthesised manifest, and search/stream
 * still run (best-effort) when the manifest alone is briefly unreachable.
 * This client only *supplies*; whether a stream really is lossless is
 * for the consumer to verify from the bytes.
 */
public class AddonClient(
    baseUrl: String,
    private val http: Http,
    private val pickedQuality: String? = null,
) {
    /** Where this addon lives, with `/manifest.json` and trailing slashes off. */
    public val baseUrl: String = normalizeAddonBase(baseUrl)

    private data class Cached(val atMs: Long, val text: String)

    private val cache = ConcurrentHashMap<String, Cached>()
    private val locks = ConcurrentHashMap<String, Mutex>()

    @Volatile
    private var synthesisedManifest: AddonManifest? = null

    @Volatile
    private var limitedUntilMs: Long = 0L

    /**
     * The addon's manifest, published or synthesised from a working search.
     * @throws AddonRejectedException / AddonUnavailableException
     */
    public suspend fun manifest(fresh: Boolean = false): AddonManifest {
        if (!fresh) synthesisedManifest?.let { return it }
        val body = try {
            get(listOf("manifest.json"), emptyMap(), MANIFEST_TTL_MS, fresh)
        } catch (e: AddonNotFoundException) {
            probeSearchOrNull()?.let { return synthesise() }
            throw AddonRejectedException("No manifest at that URL")
        }
        return try {
            AddonProtocol.parseManifest(body).also { parsed ->
                if (!parsed.playable) {
                    throw AddonRejectedException(
                        "This addon declares ${parsed.resources.joinToString(", ")} — search is needed",
                    )
                }
            }
        } catch (e: AddonRejectedException) {
            // The endpoints are the addon: a missing/odd manifest is not a
            // refusal when /search answers. Fall back to probing it.
            probeSearchOrNull()?.let { synthesise() } ?: throw e
        }
    }

    /** Whether `/search` answers (any track count), without needing a manifest. */
    public suspend fun probeSearch(): Int {
        val body = get(listOf("search"), mapOf("q" to PROBE_QUERY), SEARCH_TTL_MS, fresh = false)
        return AddonProtocol.parseSearch(body).size
    }

    /** Catalogue search at [tier]; empty when the addon holds nothing for [query]. */
    public suspend fun search(
        query: String,
        tier: AddonQualityTier = AddonQualityTier.LOSSLESS,
        title: String = "",
        artist: String = "",
    ): List<AddonCandidate> {
        val trimmed = query.trim()
        if (trimmed.isBlank()) return emptyList()
        val manifest = manifestOrNull()
        val params = LinkedHashMap<String, String>()
        if (manifest != null) params.putAll(AddonProtocol.parameters(manifest, tier, pickedQuality))
        else pickedQuality?.let { params["quality"] = it }
        if (title.isNotBlank()) params["title"] = title.trim()
        if (artist.isNotBlank()) params["artist"] = artist.trim()
        params["q"] = trimmed
        val body = get(listOf("search"), params, SEARCH_TTL_MS, fresh = false)
        return AddonProtocol.parseSearch(body)
    }

    /**
     * The stream for catalogue [id] at [tier].
     * @throws AddonNotFoundException when the addon does not hold it.
     */
    public suspend fun stream(
        id: String,
        tier: AddonQualityTier = AddonQualityTier.LOSSLESS,
        fresh: Boolean = false,
    ): AddonStream {
        val manifest = manifestOrNull()
        val params = if (manifest != null) {
            AddonProtocol.parameters(manifest, tier, pickedQuality)
        } else {
            pickedQuality?.let { mapOf("quality" to it) } ?: emptyMap()
        }
        val body = get(listOf("stream", id), params, STREAM_TTL_MS, fresh)
        return AddonProtocol.parseStream(body)
    }

    /**
     * The published/synthesised manifest when known, for settings screens.
     * Null when the manifest alone cannot be read right now.
     */
    public suspend fun manifestOrNull(): AddonManifest? = try {
        manifest()
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        null
    }

    /** Tests this addon without throwing: healthy, rejected, or unavailable. */
    public suspend fun probe(): AddonProbeResult = try {
        AddonProbeResult.Healthy(manifest(fresh = true))
    } catch (e: CancellationException) {
        throw e
    } catch (e: AddonRejectedException) {
        AddonProbeResult.Rejected(e.message ?: "Rejected")
    } catch (e: AddonUnavailableException) {
        AddonProbeResult.Unavailable(e.message ?: "Unavailable")
    } catch (e: Exception) {
        AddonProbeResult.Unavailable(e.message ?: "Unavailable")
    }

    /** Forgets every cached answer; the next call goes back to the server. */
    public fun evict() {
        cache.clear()
        locks.clear()
        synthesisedManifest = null
        limitedUntilMs = 0L
    }

    private fun synthesise(): AddonManifest {
        val host = baseUrl.toHttpUrlOrNull()?.host.orEmpty().ifBlank { baseUrl }
        return AddonManifest(id = baseUrl, name = host, resources = listOf("search", "stream"))
            .also { synthesisedManifest = it }
    }

    private suspend fun probeSearchOrNull(): Int? = try {
        probeSearch()
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        null
    }

    private suspend fun get(
        segments: List<String>,
        params: Map<String, String>,
        ttlMs: Long,
        fresh: Boolean,
    ): String {
        val builder = baseUrl.toHttpUrl().newBuilder()
        segments.forEach { builder.addPathSegment(it) }
        params.forEach { (key, value) -> builder.addQueryParameter(key, value) }
        val url = builder.build().toString()
        if (locks.size > 512) locks.clear()
        return locks.computeIfAbsent(url) { Mutex() }.withLock {
            if (!fresh) {
                cache[url]?.takeIf { nowMs() - it.atMs < ttlMs }?.let { return@withLock it.text }
            }
            val text = fetchText(url)
            if (cache.size > 256) cache.clear()
            cache[url] = Cached(nowMs(), text)
            text
        }
    }

    private suspend fun fetchText(url: String): String {
        var attempt = 0
        while (true) {
            attempt++
            val waitMs = limitedUntilMs - nowMs()
            if (waitMs > 0) delay(waitMs)
            try {
                return http.text(url)
            } catch (e: CancellationException) {
                throw e
            } catch (e: HttpException) {
                when {
                    e.code == 404 -> throw AddonNotFoundException()
                    e.code == 401 || e.code == 403 -> throw AddonRejectedException("HTTP ${e.code} for $url")
                    e.code == 429 -> {
                        val wait = (e.retryAfterMs ?: DEFAULT_RETRY_WAIT_MS).coerceIn(0L, MAX_RETRY_WAIT_MS)
                        limitedUntilMs = nowMs() + wait
                        if (attempt >= MAX_RETRIES) {
                            throw AddonUnavailableException("This addon is rate limiting", e)
                        }
                        delay(wait)
                    }
                    e.code >= 500 -> throw AddonUnavailableException("HTTP ${e.code} for $url", e)
                    else -> throw AddonRejectedException("HTTP ${e.code} for $url")
                }
            } catch (e: IOException) {
                throw AddonUnavailableException(e.message ?: "Unavailable", e)
            }
        }
    }

    private fun nowMs(): Long = System.nanoTime() / 1_000_000

    private companion object {
        const val MANIFEST_TTL_MS: Long = 600_000L
        const val SEARCH_TTL_MS: Long = 600_000L
        const val STREAM_TTL_MS: Long = 300_000L
        const val MAX_RETRIES: Int = 2
        const val DEFAULT_RETRY_WAIT_MS: Long = 1_000L
        const val MAX_RETRY_WAIT_MS: Long = 30_000L
        const val PROBE_QUERY: String = "test"
    }
}

/** Strips a trailing `/manifest.json` and trailing slashes from a pasted addon URL. */
public fun normalizeAddonBase(raw: String): String =
    raw.trim().removeSuffix("/manifest.json").trimEnd('/')
