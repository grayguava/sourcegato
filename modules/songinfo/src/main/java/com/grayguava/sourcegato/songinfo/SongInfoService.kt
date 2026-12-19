package com.grayguava.sourcegato.songinfo

import com.grayguava.sourcegato.api.SourceLogger
import com.grayguava.sourcegato.api.metadata.*
import com.grayguava.sourcegato.net.Http
import java.util.Locale
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

private const val DAY_MS = 86_400_000L
private const val TAG = "SongInfo"

/** [this] duration text ("3:45", "1:02:03") in milliseconds, or 0 when it is not one. */
private fun String?.durationTextMs(): Long {
    val parts = this?.trim()?.takeIf { it.isNotEmpty() }?.split(":") ?: return 0L
    val numbers = parts.map { it.trim().toLongOrNull() ?: return 0L }
    val seconds = when (numbers.size) {
        2 -> numbers[0] * 60 + numbers[1]
        3 -> numbers[0] * 3_600 + numbers[1] * 60 + numbers[2]
        else -> return 0L
    }
    return (seconds * 1_000).coerceAtLeast(0L)
}

/**
 * Merge per-provider partials into one [SongInfo], stamping every field with
 * the stable id of the provider that supplied it. Priority is [order] (the
 * resolved config order, then any extra attempt ids in encounter order); a
 * caller-supplied [albumName] outranks every provider for the album.
 * [attempts] maps provider id to its outcome; a failure lands in the merged
 * [SongInfo.failed] only when fields that provider could have supplied are
 * still missing afterwards.
 */
internal fun mergeSongInfo(
    albumName: String?,
    effectiveLengthMs: Long,
    attempts: Map<String, Result<SongInfo?>>,
    order: List<String> = SongInfoSources.DEFAULT_ORDER,
): SongInfo {
    val resolved = (order + attempts.keys).distinct().filter { it in attempts }
    fun partial(id: String): SongInfo? = attempts[id]?.getOrNull()

    val callerAlbum = albumName?.takeIf { it.isNotBlank() }
    val albumPick = resolved.firstNotNullOfOrNull { id -> partial(id)?.album?.takeIf { it.isNotBlank() }?.let { id to it } }
    val datePick = resolved.firstNotNullOfOrNull { id -> partial(id)?.releaseDate?.let { id to it } }
    val playsPick = resolved.firstNotNullOfOrNull { id -> partial(id)?.plays?.let { id to it } }
    val creditsPick = resolved.firstNotNullOfOrNull { id -> partial(id)?.credits?.takeIf { it.isNotEmpty() }?.let { id to it } }
    val lengthPick = resolved.firstNotNullOfOrNull { id -> partial(id)?.lengthMs?.takeIf { it > 0 }?.let { id to it } }

    val album = callerAlbum ?: albumPick?.second
    val releaseDate = datePick?.second
    val plays = playsPick?.second
    val credits = creditsPick?.second.orEmpty()
    val length = effectiveLengthMs.takeIf { it > 0 } ?: lengthPick?.second ?: 0

    fun failed(id: String) = attempts[id]?.isFailure == true
    val failedIds = buildSet {
        if (failed(SongInfoSources.YOUTUBE) && (releaseDate == null || plays == null)) add(SongInfoSources.YOUTUBE)
        if (failed(SongInfoSources.APPLE) && (album == null || releaseDate == null)) add(SongInfoSources.APPLE)
        if (failed(SongInfoSources.MUSICBRAINZ) && (album == null || releaseDate == null || credits.isEmpty())) {
            add(SongInfoSources.MUSICBRAINZ)
        }
        for (id in attempts.keys) {
            if (id !in SongInfoSources.DEFAULT_ORDER && id !in order && failed(id) &&
                (album == null || releaseDate == null || credits.isEmpty())
            ) {
                add(id)
            }
        }
    }

    return SongInfo(
        album = album,
        lengthMs = length,
        releaseDate = releaseDate,
        plays = plays,
        credits = credits,
        failed = failedIds,
        albumSourceId = if (callerAlbum != null) null else albumPick?.first,
        releaseDateSourceId = datePick?.first,
        playsSourceId = playsPick?.first,
        creditsSourceId = creditsPick?.first,
        lengthSourceId = if (effectiveLengthMs > 0) null else lengthPick?.first,
    )
}

/**
 * One song's information from every source that has it, each asked on its own.
 * A provider that fails only loses its own fields: the sheet still shows what
 * the others returned, and offers a single retry when a provider that could
 * still supply a missing field actually failed. Every returned field names
 * its provider by stable id (see [SongInfo.albumSourceId] and friends).
 *
 * Bundled providers are Apple Music and MusicBrainz. YouTube credits and
 * plays arrive when a [youtubeProvider] is wired in, plus any
 * [customProviders] appended after the bundled ones in merge priority.
 *
 * [config] is queried on every lookup, so the host can change provider order
 * or enablement live without rebuilding the service (caches survive).
 */
public class SongInfoService(
    public val config: () -> SongInfoConfig,
    private val http: Http,
    private val logger: SourceLogger = SourceLogger.None,
    private val youtubeProvider: SongInfoProvider? = null,
    private val customProviders: List<SongInfoProvider> = emptyList(),
    /** Whether an id is a streamable video id (as opposed to a local file); YouTube-backed providers are skipped otherwise. */
    private val isYouTubeId: (String) -> Boolean = { !it.startsWith("local:") },
) {
    /**
     * Value-constructor kept for callers that freeze their config: pass one
     * [SongInfoConfig] and it is queried as-is on every lookup.
     */
    public constructor(
        http: Http,
        configValue: SongInfoConfig = SongInfoConfig(),
        logger: SourceLogger = SourceLogger.None,
        youtubeProvider: SongInfoProvider? = null,
        customProviders: List<SongInfoProvider> = emptyList(),
        isYouTubeId: (String) -> Boolean = { !it.startsWith("local:") },
    ) : this({ configValue }, http, logger, youtubeProvider, customProviders, isYouTubeId)

    private data class Entry(val info: SongInfo, val at: Long)

    private val apple = AppleSongInfo(http)
    private val brainz = MusicBrainzSongInfo(http)

    /** Every provider id that can be asked: bundled, YouTube when wired in, and customs. */
    private val knownIds: List<String> =
        listOfNotNull(if (youtubeProvider != null) SongInfoSources.YOUTUBE else null) +
            listOf(SongInfoSources.APPLE, SongInfoSources.MUSICBRAINZ) +
            customProviders.map { it.id }

    /** [SongInfoConfig] with unknown ids dropped and missing known ones appended enabled. */
    private fun resolvedConfig(): SongInfoConfig {
        val supplied = config().sources.distinctBy { it.sourceId }.filter { it.sourceId in knownIds }
        val toggles = supplied + knownIds.filter { id -> supplied.none { it.sourceId == id } }.map { SourceToggle(it) }
        return SongInfoConfig(toggles)
    }

    /** Enabled provider ids in merge-priority order for the current config. */
    private fun enabledOrder(cfg: SongInfoConfig): List<String> =
        cfg.sources.filter { it.enabled }.map { it.sourceId }

    private val cache = object : LinkedHashMap<String, Entry>() {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Entry>?) = size > 200
    }
    private val lock = Mutex()

    /** [durationMs] wins when known; [durationText] ("3:45") is the fallback, as rows carry it. */
    public suspend fun load(
        videoId: String,
        title: String,
        artist: String,
        albumName: String? = null,
        durationMs: Long = 0,
        durationText: String? = null,
        country: String = Locale.getDefault().country,
    ): SongInfo {
        val query = queryOf(videoId, title, artist, albumName, durationMs, durationText, country)
        val cfg = resolvedConfig()
        val order = enabledOrder(cfg)
        val key = "$videoId|$durationMs|$country|${order.joinToString(",")}"
        val now = System.nanoTime() / 1_000_000
        lock.withLock { cache[key]?.takeIf { now - it.at < DAY_MS } }?.let { return it.info }
        val info = fetch(query, order)
        // Only complete answers are cached; a failed source must be asked again.
        if (info.failed.isEmpty()) lock.withLock { cache[key] = Entry(info, now) }
        return info
    }

    /**
     * Every known provider's partial answer for one song, as each comes in,
     * for a picker or retry UI. Providers switched off by not existing here
     * (YouTube without a wired provider) are absent; partials carry only the
     * fields that provider supplied.
     */
    public fun everySource(
        videoId: String,
        title: String,
        artist: String,
        albumName: String? = null,
        durationMs: Long = 0,
        durationText: String? = null,
        country: String = Locale.getDefault().country,
    ): Flow<Pair<String, Result<SongInfo?>>> = channelFlow {
        val query = queryOf(videoId, title, artist, albumName, durationMs, durationText, country)
        // Asked regardless of enablement: this is the picker/retry view.
        knownIds.forEach { id ->
            launch { send(id to attempt { providerInfo(id, query) }) }
        }
    }

    private fun queryOf(
        videoId: String,
        title: String,
        artist: String,
        albumName: String?,
        durationMs: Long,
        durationText: String?,
        country: String,
    ): SongInfoQuery {
        val effective = durationMs.takeIf { it > 0 } ?: durationText.durationTextMs()
        return SongInfoQuery(videoId, title, artist, albumName, effective, country)
    }

    private suspend fun fetch(query: SongInfoQuery, order: List<String>): SongInfo {
        if (!isYouTubeId(query.videoId)) {
            return SongInfo(album = query.albumName, lengthMs = query.durationMs)
        }
        val attempts = coroutineScope {
            val pending = order.map { id -> id to async { attempt { providerInfo(id, query) } } }
            val map = LinkedHashMap<String, Result<SongInfo?>>()
            for ((id, deferred) in pending) {
                val result = deferred.await()
                result.exceptionOrNull()?.let { logger.w(TAG, "$id lookup failed for ${query.videoId}", it) }
                map[id] = result
            }
            map
        }
        return mergeSongInfo(query.albumName, query.durationMs, attempts, order)
    }

    private suspend fun providerInfo(id: String, query: SongInfoQuery): SongInfo? = when (id) {
        SongInfoSources.APPLE -> apple.lookup(query)?.let {
            SongInfo(album = it.album, releaseDate = it.releaseDate)
        }
        SongInfoSources.MUSICBRAINZ -> brainz.lookup(query)?.let { data ->
            val names = data.credits.split(',').map(String::trim).filter(String::isNotEmpty)
            SongInfo(
                album = data.album,
                releaseDate = data.releaseDate,
                credits = if (names.isEmpty()) emptyList() else listOf(SongCredit("Performed by", names)),
            )
        }
        SongInfoSources.YOUTUBE -> if (!isYouTubeId(query.videoId)) null else youtubeProvider?.info(query)
        else -> customProviders.firstOrNull { it.id == id }?.info(query)
    }

    private suspend fun <T> attempt(block: suspend () -> T): Result<T> = try {
        Result.success(block())
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        Result.failure(e)
    }
}
