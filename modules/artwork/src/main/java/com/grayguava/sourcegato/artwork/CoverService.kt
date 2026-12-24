package com.grayguava.sourcegato.artwork

import com.grayguava.sourcegato.api.SourceLogger
import com.grayguava.sourcegato.api.TrackNameCleaner
import com.grayguava.sourcegato.api.artwork.ArtistArt
import com.grayguava.sourcegato.api.artwork.ArtistArtProvider
import com.grayguava.sourcegato.api.artwork.ArtworkConfig
import com.grayguava.sourcegato.api.artwork.ArtworkSources
import com.grayguava.sourcegato.api.artwork.CoverAnswer
import com.grayguava.sourcegato.api.artwork.CoverProvider
import com.grayguava.sourcegato.api.artwork.CoverRequest
import com.grayguava.sourcegato.api.artwork.SourceToggle
import com.grayguava.sourcegato.artwork.providers.AppleArtistArtProvider
import com.grayguava.sourcegato.artwork.providers.AppleCover
import com.grayguava.sourcegato.artwork.providers.CoverArtArchiveCover
import com.grayguava.sourcegato.artwork.providers.DeezerCover
import com.grayguava.sourcegato.artwork.providers.YoutubeMusicCover
import com.grayguava.sourcegato.net.Http
import java.io.File
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json

/**
 * Sharp album covers, from the catalogues the caller switched on and in their
 * order. The order is the whole rule: the first source with an answer wins,
 * and YouTube Music answers "keep what the song came with", so a catalogue
 * placed above it may replace the cover and one placed below it never will.
 *
 * One instance per process. Answers, including "no cover" and "nothing
 * better", are kept on disk per source when a [cacheFile] is given, so
 * re-ordering the list asks only sources that have not answered yet. A source
 * that could not be reached is not an answer and is asked again next time.
 * Results always name their supplier by stable id ([CoverResult.sourceId]).
 *
 * Scalar-in like the lyrics service: pass cleaned/primary title and artist
 * (see [coverFor] for the convenience path that cleans for you). The caller
 * owns ordering, enabling, and persistence policy beyond the cache file.
 */
public class CoverService(
    public val config: () -> ArtworkConfig,
    private val http: Http,
    private val cacheFile: File? = null,
    private val logger: SourceLogger = SourceLogger.None,
    private val userAgent: String = "sourcegato (https://github.com/grayguava/sourcegato)",
    youtubeProvider: CoverProvider? = null,
    artistArtProvider: ArtistArtProvider? = null,
    appleCover: AppleCover? = null,
) {
    /**
     * Value-constructor kept for callers that freeze their config: pass one
     * [ArtworkConfig] and it is queried as-is on every lookup.
     */
    public constructor(
        configValue: ArtworkConfig,
        http: Http,
        cacheFile: File? = null,
        logger: SourceLogger = SourceLogger.None,
        userAgent: String = "sourcegato (https://github.com/grayguava/sourcegato)",
        youtubeProvider: CoverProvider? = null,
        artistArtProvider: ArtistArtProvider? = null,
        appleCover: AppleCover? = null,
    ) : this({ configValue }, http, cacheFile, logger, userAgent, youtubeProvider, artistArtProvider, appleCover)

    private val bundled: Map<String, CoverProvider> = mapOf<String, CoverProvider>(
        ArtworkSources.APPLE to (appleCover ?: AppleCover(http)),
        ArtworkSources.YOUTUBE_MUSIC to (youtubeProvider ?: YoutubeMusicCover()),
        ArtworkSources.DEEZER to DeezerCover(http),
        ArtworkSources.COVER_ART_ARCHIVE to CoverArtArchiveCover(http, userAgent),
    )

    /** The artist-photo source behind [artistArt]; bundled Apple art by default. */
    private val artistArtSource: ArtistArtProvider =
        artistArtProvider ?: AppleArtistArtProvider(http)

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val cache = ConcurrentHashMap<String, String>()

    init {
        cacheFile?.let { f ->
            scope.launch {
                withContext(Dispatchers.IO) {
                    runCatching {
                        JSON.decodeFromString(MapSerializer(String.serializer(), String.serializer()), f.readText())
                    }.getOrNull()?.let(cache::putAll)
                }
            }
        }
    }

    /**
     * The cover for [request], or null when the song's own art is the answer
     * (or nothing matched). [CoverResult] always names the winning source.
     */
    public suspend fun coverFor(request: CoverRequest): CoverResult? {
        if (request.artist.isBlank() || request.title.isBlank()) return null
        val key = keyOf(request.title, request.artist, request.album)
        var unreachable = false
        for (provider in resolveCoverOrder(config(), bundled)) {
            val cacheKey = cacheKey(key, provider.id)
            cache[cacheKey]?.let { known ->
                return when (known) {
                    THERE -> null
                    NONE -> continue
                    else -> CoverResult(url = known, sourceId = provider.id)
                }
            }
            val answer = runCatching { provider.cover(request) }
                .onFailure {
                    unreachable = true
                    logger.w("covers", "cover lookup failed for $key via ${provider.id}", it)
                }
                .getOrNull() ?: continue
            when (answer) {
                is CoverAnswer.Found -> {
                    cache[cacheKey] = answer.url
                    save()
                    return CoverResult(url = answer.url, sourceId = provider.id)
                }
                is CoverAnswer.AlreadyThere -> {
                    // Nothing above this answered, so there is nothing better to look for - unless
                    // one of them merely could not be reached, in which case it is asked again.
                    if (!unreachable) {
                        cache[cacheKey] = THERE
                        save()
                    }
                    return null
                }
                is CoverAnswer.None -> {
                    cache[cacheKey] = NONE
                    save()
                }
            }
        }
        return null
    }

    /**
     * Convenience path: cleans [title]/[artist] the way the catalogues expect
     * and reduces the credit to its primary artist, then asks [coverFor].
     */
    public suspend fun coverFor(
        title: String,
        artist: String,
        album: String? = null,
        durationMs: Long = 0,
    ): CoverResult? {
        val cleaned = TrackNameCleaner.clean(title, artist)
        return coverFor(
            CoverRequest(
                title = cleaned.title,
                artist = primaryArtist(cleaned.artist),
                album = album,
                durationMs = durationMs,
            ),
        )
    }

    /**
     * A previously resolved cover, ready before anything displays: the first
     * answer in the current order that has one.
     */
    public fun cached(title: String, artist: String, album: String? = null): CoverResult? {
        val cleaned = TrackNameCleaner.clean(title, artist)
        val key = keyOf(cleaned.title, primaryArtist(cleaned.artist), album)
        for (provider in resolveCoverOrder(config(), bundled)) {
            when (val answer = cache[cacheKey(key, provider.id)]) {
                null -> return null
                THERE -> return null
                NONE -> continue
                else -> return CoverResult(url = answer, sourceId = provider.id)
            }
        }
        return null
    }

    /**
     * The header art for [artistName] (hero photo or looping clip, with the
     * colour behind it), or null when the source has none or could not be
     * asked. Never throws. Answers, misses included, are remembered for the
     * session by the provider; a failed request is not.
     */
    public suspend fun artistArt(
        artistName: String,
        evidenceTitles: List<String> = emptyList(),
    ): ArtistArt? =
        runCatching { artistArtSource.art(artistName, evidenceTitles) }
            .onFailure { logger.w("covers", "artist art lookup failed for $artistName", it) }
            .getOrNull()

    /**
     * What is already known for [artistName] without asking: the session
     * answer, or null when never asked (or when the source has none).
     */
    public fun cachedArtistArt(artistName: String): ArtistArt? =
        artistArtSource.cached(artistName)

    /**
     * Every enabled provider's answer, as each comes in, for a picker UI.
     * Providers run concurrently and emit in completion order (not config
     * order); each partial is paired with its stable source id.
     */
    public fun everySource(request: CoverRequest): Flow<Pair<String, Result<CoverAnswer>>> = channelFlow {
        val providers = resolveCoverOrder(config(), bundled)
        providers.forEach { provider ->
            launch {
                send(provider.id to runCatching { provider.cover(request) })
            }
        }
    }

    private fun save() {
        val f = cacheFile ?: return
        scope.launch {
            runCatching {
                if (cache.size > MAX_ENTRIES) cache.keys.take(cache.size - MAX_ENTRIES).forEach(cache::remove)
                val tmp = File(f.parentFile, "${f.name}.tmp")
                tmp.writeText(JSON.encodeToString(MapSerializer(String.serializer(), String.serializer()), HashMap(cache)))
                tmp.renameTo(f)
            }
        }
    }

    private fun keyOf(title: String, artist: String, album: String?): String = listOf(
        primaryArtist(artist), title, album.orEmpty(),
    ).joinToString("|") { it.lowercase(Locale.ROOT) }

    private fun cacheKey(songKey: String, sourceId: String): String = songKey + SEP + sourceId

    private companion object {
        const val MAX_ENTRIES = 3_000
        /** A source's answer, stored per song: no match. */
        const val NONE = ""
        /** A source's answer, stored per song: the art the song already has. */
        const val THERE = "~"
        const val SEP = ""
        val JSON = Json { ignoreUnknownKeys = true }
    }
}

/** The winning cover and the stable id of the source that supplied it. */
public data class CoverResult(
    public val url: String,
    public val sourceId: String,
)

/** The caller's order, with the library invariants applied (see [ArtworkConfig]). */
internal fun resolveCoverOrder(config: ArtworkConfig, bundled: Map<String, CoverProvider>): List<CoverProvider> {
    val known = bundled.keys + config.customProviders.map { it.id }
    val toggles = (config.sources.distinctBy { it.sourceId } + ArtworkSources.DEFAULT_ORDER.map { SourceToggle(it) })
        .filter { it.sourceId in known }
        .distinctBy { it.sourceId }
    fun providerFor(id: String): CoverProvider? =
        config.customProviders.firstOrNull { it.id == id } ?: bundled[id]
    return toggles.filter { it.enabled }.mapNotNull { providerFor(it.sourceId) }
}

internal fun primaryArtist(artist: String): String =
    artist.split(", ", " & ", " x ", " feat. ", " ft. ").first().trim().ifEmpty { artist }
