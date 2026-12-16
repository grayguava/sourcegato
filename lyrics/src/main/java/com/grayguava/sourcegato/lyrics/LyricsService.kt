package com.grayguava.sourcegato.lyrics

import com.grayguava.sourcegato.api.SourceLogger
import com.grayguava.sourcegato.api.lyrics.*
import com.grayguava.sourcegato.net.Http
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.launch
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.withTimeoutOrNull

/** Why the automatic choice passes over [lyrics] for a track [durationMs] long; null when it doesn't. */
internal fun lyricsProblem(lyrics: Lyrics, durationMs: Long): String? =
    if (lyrics is Lyrics.Synced && LyricsQuality.untimed(lyrics)) "Not really timed"
    else LyricsQuality.problem(LyricsQuality.tidy(lyrics, durationMs), durationMs)

/** [this] stamped with the stable [id] of the source it was asked from. */
private fun Lyrics.stamped(id: String): Lyrics = when (this) {
    is Lyrics.Synced -> copy(sourceId = id)
    is Lyrics.Plain -> copy(sourceId = id)
}

/**
 * Lyrics from every enabled source in [config], asked at once: LRCLIB,
 * lrc.red, Paxsenix (Apple), LyricsPlus, Better Lyrics, SimpMusic, KuGou,
 * NetEase and Unison (see the `providers/` sources), plus YouTube captions
 * when a [CaptionProvider] is wired in.
 *
 * Each answer is tidied and checked against the track (see [LyricsQuality]):
 * one timed for another length, running past the song's end, saying only
 * "instrumental", or with words the other sources don't share is left out.
 * Of the rest, word-by-word lyrics beat line-synced ones, which beat plain
 * text, and the order in [LyricsConfig] decides between equals. Plain text
 * never stops the search, and while it's all there is, sources that were
 * down are asked again a little later (see [lyricsUpdates]). When the other
 * sources agree the chosen lyrics run early or late by a steady amount,
 * that's corrected through [Lyrics.Synced.autoOffsetMs].
 */
public class LyricsService(
    public val config: () -> LyricsConfig,
    private val http: Http,
    private val logger: SourceLogger = SourceLogger.None,
    private val captionProvider: CaptionProvider? = null,
    /** Whether an id is a streamable video id (as opposed to a local file); video-matched sources are skipped otherwise. */
    private val isYouTubeId: (String) -> Boolean = { !it.startsWith("local:") },
) {
    /**
     * Value-constructor kept for callers that freeze their config: pass one
     * [LyricsConfig] and it is queried as-is on every lookup.
     */
    public constructor(
        configValue: LyricsConfig,
        http: Http,
        logger: SourceLogger = SourceLogger.None,
        captionProvider: CaptionProvider? = null,
        isYouTubeId: (String) -> Boolean = { !it.startsWith("local:") },
    ) : this({ configValue }, http, logger, captionProvider, isYouTubeId)

    private val appleToken = AppleWebToken(http)

    /** Every source id that can be asked: bundled, captions when wired in, and custom providers. */
    private val knownIds: List<String> =
        LyricsSources.DEFAULT_ORDER +
            (if (captionProvider != null) listOf(LyricsSources.YOUTUBE_CAPTIONS) else emptyList())

    /** Enabled ids in priority order for [cfg], customs included. */
    private fun enabledIds(cfg: LyricsConfig): List<String> {
        val all = knownIds + cfg.customProviders.map { it.id }
        val supplied = cfg.sources.distinctBy { it.id }.filter { it.id in all }
        val resolved = supplied + all.filter { id -> supplied.none { it.id == id } }.map(::SourceToggle)
        return resolved.filter { it.enabled }.map { it.id }
    }

    private val cache = ConcurrentHashMap<String, Lyrics>()

    /** Lookups outlive the caller's wait: one still out finishes in the background, for the next ask. */
    private val lookups = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    /** Lyrics each source found, by source and song, so asking again only asks the ones that hadn't. */
    private val found = ConcurrentHashMap<String, Result<Lyrics?>>()
    /** Lookups still out, so a second ask waits on the same one rather than starting another. */
    private val running = ConcurrentHashMap<String, Deferred<Result<Lyrics?>>>()

    private val RETRY_WAITS_MS = listOf(15_000L, 45_000L)

    public suspend fun lyricsFor(
        videoId: String,
        title: String,
        artist: String,
        durationMs: Long,
        chosenSourceId: String? = null,
    ): Lyrics? = find(videoId, title, artist, durationMs, chosenSourceId).lyrics

    /**
     * The lyrics for a song, then better ones if they turn up: when only
     * plain text (or nothing, or line sync where word sync is wanted) was
     * found while a source was down or slow, the sources are asked again
     * after each of [RETRY_WAITS_MS], answers already in being reused.
     */
    public fun lyricsUpdates(
        videoId: String,
        title: String,
        artist: String,
        durationMs: Long,
        chosenSourceId: String? = null,
    ): Flow<Lyrics?> = flow {
        var found = find(videoId, title, artist, durationMs, chosenSourceId)
        emit(found.lyrics)
        for (wait in RETRY_WAITS_MS) {
            if (found.settled) break
            delay(wait)
            val again = find(videoId, title, artist, durationMs, chosenSourceId)
            if (rank(again.lyrics) > rank(found.lyrics)) {
                found = again
                emit(again.lyrics)
            } else {
                found = Found(found.lyrics, again.settled)
            }
        }
    }

    /** What a search came to; [settled] when asking again can't do better. */
    private class Found(val lyrics: Lyrics?, val settled: Boolean)

    private suspend fun find(videoId: String, title: String, credited: String, durationMs: Long, chosen: String?): Found {
        val cfg = config()
        val enabled = enabledIds(cfg)
        // Songs saved before the fix carry a card's "Song" or "Video" as their artist: looked up
        // under it, the lyrics found were another song's.
        val artist = credited.takeUnless { it.trim().lowercase() in NOT_AN_ARTIST }.orEmpty()
        // The duration is in the key: lyrics found for one length aren't reused for another.
        val key = "$videoId|${durationMs / 1000}|${enabled.joinToString(",")}|${cfg.preferWordSynced}|$chosen"
        cache[key]?.let { return Found(it, true) }
        // A source picked for this song goes first, on its own, as it comes.
        if (chosen != null) {
            answerOf(chosen, videoId, title, artist, durationMs, cfg).await().getOrNull()?.let { LyricsQuality.tidy(it, durationMs) }?.let { picked ->
                if (durationMs > 0) cache[key] = picked
                return Found(picked, true)
            }
        }
        val target = if (cfg.preferWordSynced) WORD_SYNCED else LINE_SYNCED
        // Every source is asked at once, and the answers are read in the
        // configured order: a slow source no longer holds up the ones after
        // it, and the order still decides between them.
        val pending = enabled.map { source -> source to answerOf(source, videoId, title, artist, durationMs, cfg) }
        val vetted = HashMap<Int, LyricsQuality.Candidate?>()
        // The answers in so far, each tidied and checked once.
        suspend fun inHand(): List<LyricsQuality.Candidate> = pending.indices.mapNotNull { i ->
            val (source, answer) = pending[i]
            if (!answer.isCompleted) return@mapNotNull null
            if (i !in vetted) vetted[i] = answer.await().getOrNull()?.let { vet(i, source, it, durationMs, videoId) }
            vetted[i]
        }
        val deadline = System.nanoTime() + BUDGET_MS * 1_000_000
        var failed = false
        for ((i, entry) in pending.withIndex()) {
            val (source, answer) = entry
            val wait = (deadline - System.nanoTime()) / 1_000_000
            // Past the budget, only answers already in are read.
            val outcome = if (answer.isCompleted || wait > 0) withTimeoutOrNull(wait.coerceAtLeast(1)) { answer.await() } else null
            if (outcome == null || outcome.isFailure) {
                failed = true
                outcome?.exceptionOrNull()?.let { logger.w(TAG, "$source lookup failed for $videoId", it) }
                continue
            }
            if (rank(outcome.getOrNull()) < target) continue
            // Good enough to stop at, unless it doesn't fit the track or the
            // answers in hand say it's another song.
            val best = LyricsQuality.choose(inHand(), target)
            if (best != null && best.order <= i && rank(best.lyrics) >= target) break
        }
        val all = inHand()
        val best = LyricsQuality.choose(all, target)
        fun references(of: LyricsQuality.Candidate) = all.filter { it !== of }.mapNotNull { it.lyrics as? Lyrics.Synced }
        // Steady early or late timing, as the other sources see it; the
        // per-song offset, once set, is used instead (see [lyricsOffset]).
        fun shifted(c: LyricsQuality.Candidate): Lyrics? {
            val synced = c.lyrics as? Lyrics.Synced ?: return c.lyrics
            if (durationMs <= 0) return synced
            val shift = LyricsQuality.autoOffset(synced, references(c), durationMs)
            if (shift == 0L) return synced
            logger.d(TAG, "${synced.source} lyrics for $videoId moved ${-shift} ms to match the other sources")
            return synced.copy(autoOffsetMs = shift)
        }
        var result = best?.let(::shifted)
        // Word timing that can't be trusted on this track shows wrong words lit:
        // another source's that can be, or these same lyrics a line at a time.
        if (best != null && result is Lyrics.Synced && rank(result) == WORD_SYNCED &&
            !LyricsQuality.wordsTrusted(result, references(best), durationMs)
        ) {
            val other = all.asSequence()
                .filter { it !== best && rank(it.lyrics) == WORD_SYNCED && !LyricsQuality.outlier(it, all) }
                .sortedBy { it.order }
                .firstOrNull { LyricsQuality.wordsTrusted(it.lyrics as Lyrics.Synced, references(it), durationMs) }
            logger.d(TAG, "${result.source} word timing for $videoId not trusted; ${other?.source ?: "showing lines"}")
            result = other?.let(::shifted) ?: LyricsQuality.asLines(result)
        }
        // Only remember answers matched on the song's length (without it any
        // version's lyrics can match, timed for another cut), and only ones
        // asking again couldn't better.
        val settled = !failed || rank(result) >= target
        if (result != null && durationMs > 0 && settled) cache[key] = result
        return Found(result, settled)
    }

    /** [lyrics] tidied, or null (with the reason logged) when it doesn't fit this track. */
    private fun vet(order: Int, source: String, lyrics: Lyrics, durationMs: Long, videoId: String): LyricsQuality.Candidate? {
        val problem = problemWith(lyrics, durationMs)
        if (problem != null) {
            logger.d(TAG, "$source lyrics for $videoId left out: $problem")
            return null
        }
        return LyricsQuality.Candidate(order, source, LyricsQuality.tidy(lyrics, durationMs))
    }

    /** Why the automatic choice passes over [lyrics] for a track [durationMs] long; null when it doesn't. */
    public fun problemWith(lyrics: Lyrics, durationMs: Long): String? = lyricsProblem(lyrics, durationMs)

    /**
     * Every source's answer for one song, as each comes in, for a
     * "Lyrics source" picker. Sources switched off in the config are asked
     * too: this is where to see whether one would help.
     */
    public fun everySource(videoId: String, title: String, artist: String, durationMs: Long): Flow<Pair<String, Result<Lyrics?>>> = channelFlow {
        val cfg = config()
        (knownIds + cfg.customProviders.map { it.id }).distinct().forEach { source ->
            launch { send(source to answerOf(source, videoId, title, artist, durationMs, cfg).await()) }
        }
    }

    private fun answerOf(source: String, videoId: String, title: String, artist: String, durationMs: Long, cfg: LyricsConfig): Deferred<Result<Lyrics?>> {
        val k = "$source|$videoId|${durationMs / 1000}|$title|$artist"
        found[k]?.let { return CompletableDeferred(it) }
        running[k]?.takeIf { it.isActive }?.let { return it }
        if (found.size > 400) found.clear()
        return lookups.async {
            ask(source, videoId, title, artist, durationMs, cfg).also { r ->
                // Nothing found, or a failure, may be a source that was down: those are asked again.
                if (r.getOrNull() != null) found[k] = r
                running.remove(k)
            }
        }.also { running[k] = it }
    }

    private suspend fun ask(source: String, videoId: String, title: String, artist: String, durationMs: Long, cfg: LyricsConfig): Result<Lyrics?> = runCatching {
        when (source) {
            LyricsSources.LRC_RED -> LrcRed.lookup(http, title, artist, durationMs)
            LyricsSources.PAXSENIX -> Paxsenix.lookup(http, appleToken, title, artist, durationMs)
            LyricsSources.LRCLIB -> Lrclib.lookup(http, title, artist, durationMs)
            LyricsSources.LYRICSPLUS -> LyricsPlus.lookup(http, title, artist, durationMs)
            LyricsSources.BETTERLYRICS -> BetterLyrics.lookup(http, title, artist, durationMs)
            LyricsSources.SIMPMUSIC -> if (!isYouTubeId(videoId)) null else runInterruptible { SimpMusic.lookup(http, videoId, durationMs) }
            LyricsSources.KUGOU -> runInterruptible { KuGou.lookup(http, title, artist, durationMs) }
            LyricsSources.NETEASE -> runInterruptible { NetEase.lookup(http, title, artist, durationMs) }
            LyricsSources.UNISON -> if (!isYouTubeId(videoId)) null else runInterruptible { Unison.lookup(http, videoId, title, artist, durationMs) }
            LyricsSources.YOUTUBE_CAPTIONS -> if (!isYouTubeId(videoId)) null else captionProvider?.captions(videoId, durationMs)
            else -> cfg.customProviders.firstOrNull { it.id == source }?.lyrics(LyricsQuery(videoId, title, artist, durationMs))
        }?.let(LyricsQuality::unescaped)?.stamped(source)
    }

    internal companion object {
        internal fun rank(lyrics: Lyrics?): Int = when (lyrics) {
            null -> 0
            is Lyrics.Plain -> 1
            is Lyrics.Synced -> if (lyrics.lines.any { it.wordSynced }) WORD_SYNCED else LINE_SYNCED
        }

        internal const val LINE_SYNCED: Int = 2
        internal const val WORD_SYNCED: Int = 3

        /** How long the sources get, all together, before the best answer in hand is shown. */
        private const val BUDGET_MS = 12_000L

        private const val TAG = "Lyrics"
        /** A card's kind of item, once mistaken for the artist. */
        private val NOT_AN_ARTIST = setOf("song", "video", "single", "ep", "album")
    }
}
