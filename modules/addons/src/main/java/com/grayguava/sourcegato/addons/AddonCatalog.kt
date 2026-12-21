package com.grayguava.sourcegato.addons

import com.grayguava.sourcegato.api.addons.AddonCandidate
import com.grayguava.sourcegato.api.addons.AddonQualityTier
import com.grayguava.sourcegato.api.addons.AddonSourceConfig
import com.grayguava.sourcegato.api.addons.AddonStream
import com.grayguava.sourcegato.api.addons.DeclaredFormat
import com.grayguava.sourcegato.net.Http
import java.util.Collections
import java.util.LinkedHashMap
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CancellationException

/** One enabled source's search outcome within [AddonCatalog.searchAll]. */
public data class AddonSearchOutcome(
    public val config: AddonSourceConfig,
    public val candidates: List<AddonCandidate> = emptyList(),
    /** Why this source contributed nothing, when it did not. */
    public val error: String? = null,
)

/**
 * The consumer's ordered addon list, asked as one catalogue. Order,
 * enablement and persistence stay with the consumer: build a new catalog
 * when the list changes. Searches fall through per source, so one addon
 * being down never hides another's answer; choosing which candidate is
 * the same recording remains the consumer's matcher.
 */
public class AddonCatalog(
    private val http: Http,
    configs: List<AddonSourceConfig>,
) {
    private val configs: List<AddonSourceConfig> = configs.toList()
    private val clients = ConcurrentHashMap<String, AddonClient>()

    // Search rows each source handed over, by catalogue id: the row's own
    // streamURL is the fallback when its /stream endpoint has nothing.
    private val rows: MutableMap<String, AddonCandidate> =
        Collections.synchronizedMap(LinkedHashMap<String, AddonCandidate>())

    private fun rememberRows(config: AddonSourceConfig, candidates: List<AddonCandidate>) {
        synchronized(rows) {
            for (candidate in candidates) {
                rows["${normalizeAddonBase(config.baseUrl)}:${candidate.id}"] = candidate
                val eldest = rows.keys.firstOrNull() ?: break
                if (rows.size > MAX_ROWS) rows.remove(eldest)
                while (rows.size > MAX_ROWS) rows.remove(rows.keys.first())
            }
        }
    }

    private fun rowFor(config: AddonSourceConfig, id: String): AddonCandidate? =
        synchronized(rows) { rows["${normalizeAddonBase(config.baseUrl)}:$id"] }

    /** Tests one configured source without throwing. */
    public suspend fun probe(config: AddonSourceConfig): AddonProbeResult = clientFor(config).probe()

    /** Tests every enabled source, in list order. */
    public suspend fun probeAll(): List<AddonProbeResult> =
        configs.filter { it.enabled }.map { probe(it) }

    /** Searches every enabled source in list order; per-source failures come back as [AddonSearchOutcome.error]. */
    public suspend fun searchAll(
        query: String,
        tier: AddonQualityTier = AddonQualityTier.LOSSLESS,
        title: String = "",
        artist: String = "",
    ): List<AddonSearchOutcome> = configs.filter { it.enabled }.map { config ->
        try {
            val candidates = clientFor(config).search(query, tier, title, artist)
            rememberRows(config, candidates)
            AddonSearchOutcome(config, candidates)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            AddonSearchOutcome(config, error = e.message)
        }
    }

    /**
     * Resolves one catalogue track id on its own source. When `/stream`
     * has nothing playable, a search row's own `streamURL` is the fallback.
     */
    public suspend fun stream(
        config: AddonSourceConfig,
        id: String,
        tier: AddonQualityTier = AddonQualityTier.LOSSLESS,
        fresh: Boolean = false,
    ): AddonStream {
        val answer = try {
            clientFor(config).stream(id, tier, fresh)
        } catch (e: CancellationException) {
            throw e
        } catch (e: AddonNotFoundException) {
            null
        }
        if (answer != null && answer.playable) return answer
        val rowUrl = rowFor(config, id)?.streamUrl?.takeIf { it.isNotBlank() } ?: return answer ?: throw AddonNotFoundException()
        return AddonStream(
            url = rowUrl,
            format = rowFor(config, id)?.declaredFormat ?: DeclaredFormat(codec = "flac"),
            error = answer?.error,
        )
    }

    /** Forgets one source's cached answers (call when its config is edited or removed). */
    public fun evict(baseUrl: String) {
        val base = normalizeAddonBase(baseUrl)
        clients.remove(base)?.evict()
        synchronized(rows) { rows.keys.removeAll { it.startsWith("$base:") } }
    }

    /** Forgets every source's cached answers. */
    public fun clear() {
        clients.values.forEach { it.evict() }
        clients.clear()
        synchronized(rows) { rows.clear() }
    }

    private companion object {
        const val MAX_ROWS: Int = 256
    }

    private fun clientFor(config: AddonSourceConfig): AddonClient =
        clients.computeIfAbsent(normalizeAddonBase(config.baseUrl)) {
            AddonClient(config.baseUrl, http, config.pickedQuality)
        }
}
