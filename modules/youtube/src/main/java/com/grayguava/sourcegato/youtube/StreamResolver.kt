package com.grayguava.sourcegato.youtube

import android.os.SystemClock
import com.grayguava.sourcegato.api.SourceError
import com.grayguava.sourcegato.api.SourceException
import com.grayguava.sourcegato.api.SourceLogger
import com.grayguava.sourcegato.net.Http
import io.ktor.client.plugins.HttpRequestTimeoutException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.ConnectionPool
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.RequestBody.Companion.toRequestBody
import org.schabi.newpipe.extractor.MediaFormat
import org.schabi.newpipe.extractor.NewPipe
import org.schabi.newpipe.extractor.ServiceList
import org.schabi.newpipe.extractor.downloader.Downloader
import org.schabi.newpipe.extractor.downloader.Request
import org.schabi.newpipe.extractor.downloader.Response
import org.schabi.newpipe.extractor.exceptions.AccountTerminatedException
import org.schabi.newpipe.extractor.exceptions.AgeRestrictedContentException
import org.schabi.newpipe.extractor.exceptions.GeographicRestrictionException
import org.schabi.newpipe.extractor.exceptions.PaidContentException
import org.schabi.newpipe.extractor.exceptions.PrivateContentException
import org.schabi.newpipe.extractor.exceptions.ReCaptchaException
import org.schabi.newpipe.extractor.exceptions.SoundCloudGoPlusContentException
import org.schabi.newpipe.extractor.exceptions.UnsupportedContentInCountryException
import org.schabi.newpipe.extractor.exceptions.YoutubeMusicPremiumContentException
import org.schabi.newpipe.extractor.services.youtube.YoutubeJavaScriptPlayerManager
import org.schabi.newpipe.extractor.stream.AudioStream
import org.schabi.newpipe.extractor.stream.DeliveryMethod
import java.io.IOException
import java.net.URLDecoder
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import java.util.Locale

/**
 * Turns a videoId into a URL ExoPlayer can actually stream.
 *
 * Three things make or break this, and the order they are attempted in matters
 * as much as the mechanics of each:
 *
 *  1. **Which endpoint asks.** The `youtubei/v1/player` POST is one small JSON
 *     round trip. The watch page — what a full extractor scrape fetches — is
 *     several hundred kilobytes of HTML and is rate-shaped: under load Google
 *     answers its headers immediately and then feeds the body out over tens of
 *     seconds, or simply stops sending and never closes. That shaping is
 *     invisible as an error and reads to a listener as endless buffering, so
 *     the scrape is kept off the hot path entirely — see [newPipeUrl], the
 *     failsafe of last resort.
 *
 *  2. **Which client asks.** Google turns identities away without notice and
 *     without pattern: the client that works today answers `LOGIN_REQUIRED`
 *     next month. So [CLIENTS] is walked rather than trusted, the one that last
 *     worked is tried first, and one that is refused for a track is stood down
 *     for that track for a while.
 *
 *  3. **Whether the URL is real.** Every googlevideo URL carries an `n`
 *     parameter which, sent as-is, gets the response throttled to a crawl or
 *     refused with 403; it has to be transformed by running YouTube's own
 *     player JavaScript, which is what NewPipe's [YoutubeJavaScriptPlayerManager]
 *     does. That can fail quietly, and a URL can be dead on arrival for reasons
 *     no amount of care predicts — so nothing is handed to the player, or
 *     cached, until a single byte has been fetched from it. See [probe].
 */
public class StreamResolver(
    private val http: Http,
    private val innertube: Innertube,
    private val innerTubeX: InnerTubeXResolver? = null,
    private val logger: SourceLogger = SourceLogger.None,
    private val debugEnabled: Boolean = false,
    private val audioQualityCeiling: () -> Int = { 0 },
    private val onStreamPicked: ((String, Int) -> Unit)? = null,
    private val onEngine: ((String) -> Unit)? = null,
    private val signatureSolver: SignatureSolver = SignatureSolver(logger),
    private val upgraded: UpgradedTracks = UpgradedTracks(),
    private val loudnessStore: LoudnessStore = LoudnessStore.None,
    private val formatRanking: FormatRanking = FormatRanking(loudnessStore, signatureSolverBroken = { signatureSolver.broken }),
) {
    private fun audioQualityCeiling(): Int = audioQualityCeiling.invoke()

    private val TAG = "StreamResolver"

    /** Past this, an extractor fetch is worth flagging rather than just noting. */
    private val SLOW_FETCH_MS = 2000L

    /** See [OkHttpDownloader.execute] — the one request the extractor is not allowed to make. */
    private val NEXT_ENDPOINT = "/youtubei/v1/next"

    /** Well-formed, empty, and over the library's fifty-character floor. */
    private val EMPTY_NEXT_RESPONSE =
        """{"responseContext":{},"contents":{},"currentVideoEndpoint":{},"trackingParams":""}"""

    /**
     * Player clients in the order they are worth asking, cheapest and most
     * reliable first — an order taken from what the live endpoint actually
     * answers, not from what ought to work.
     *
     * The four at the top return plain `url` fields, so a stream is one POST
     * away with no player JavaScript involved at all. [PlayerClient.ANDROID]
     * below them hands back ciphered formats, costing a download of that
     * JavaScript and a signature to solve. See each entry in [PlayerClient].
     *
     * No web client appears here. `WEB_REMIX` was the tail of this list and
     * paid for itself in neither reliability nor speed — always ciphered,
     * usually refused, and reached only on tracks that were already failing,
     * where the one thing left worth spending is time. [newPipeUrl] is the
     * last resort instead.
     *
     * The gating that decides which of these answers is applied per network,
     * not globally — an identity refused on one connection is served on
     * another — which is the whole reason this is a list and why the order is
     * only a starting guess that [clientOrder] corrects from experience.
     *
     * TVHTML5 (Cobalt v7) is first because it works on flagged IPs without
     * PO Token — the most reliable client as of July 2026.
     */
    private val CLIENTS = listOf(
        PlayerClient.ANDROID_MUSIC,
        PlayerClient.TVHTML5,
        PlayerClient.ANDROID_VR,
        PlayerClient.ANDROID_VR_LEGACY,
        PlayerClient.IOS,
        PlayerClient.IOS_RECENT,
        PlayerClient.ANDROID,
    )

    /** NewPipe needs a Downloader; reuse the app's single OkHttp client. */
    private inner class OkHttpDownloader : Downloader() {
        override fun execute(request: Request): Response {
            // The `next` endpoint answers "what plays after this" — related
            // videos and the autoplay queue. `fetchPage()` asks for it
            // unconditionally while building a StreamExtractor, and this app
            // never reads the answer: it is here for [audioStreams] and gets
            // its own up-next from [Innertube.next] on a different client.
            //
            // Declining it is worth a special case because of what it costs.
            // Measured across extractions, every other request in the chain
            // lands in 110-670ms, while this one takes seven seconds or simply
            // hangs — it was the single request behind
            // `extractor fetch FAILED after 12004ms`, and since one hung call
            // fails the whole attempt, an endpoint nothing here reads was
            // deciding whether a track played at all.
            //
            // Answered with an empty-but-well-formed envelope rather than an
            // error, so nothing downstream treats it as a failed fetch; NewPipe
            // finds no related items, which is exactly as many as are wanted.
            // It has to be this padded: the library rejects any JSON body under
            // fifty characters outright with "JSON response is too short", so a
            // bare `{}` fails the whole extraction rather than quietly
            // returning nothing.
            if (NEXT_ENDPOINT in request.url()) {
                return Response(200, "OK", emptyMap(), EMPTY_NEXT_RESPONSE, request.url())
            }
            val builder = okhttp3.Request.Builder()
                .method(request.httpMethod(), request.dataToSend()?.toRequestBody())
                .url(request.url())

            var hasUserAgent = false
            request.headers().forEach { (name, values) ->
                if (name.equals("User-Agent", ignoreCase = true) && values.isNotEmpty()) {
                    hasUserAgent = true
                }
                when {
                    values.size > 1 -> {
                        builder.removeHeader(name)
                        values.forEach { builder.addHeader(name, it) }
                    }
                    values.size == 1 -> builder.header(name, values[0])
                }
            }
            if (!hasUserAgent) {
                // Chrome, not Firefox: NewPipe's own internal fetches — the
                // player JS included — go out under whatever this default is.
                // PixelMusic-ref's equivalent downloader defaults to this same
                // Chrome UA and does not hit the "Could not parse
                // deobfuscation function" failure this app was getting on the
                // identical video and NewPipeExtractor version; a Firefox UA
                // here is the one input that differed.
                builder.header(
                    "User-Agent",
                    "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 " +
                        "(KHTML, like Gecko) Chrome/141.0.0.0 Safari/537.36",
                )
            }

            // Every byte NewPipe fetches passes through here, and until this
            // line none of it was visible: an extraction that took thirty
            // seconds reported thirty seconds, with nothing to say whether that
            // was one shaped watch page, a player POST, or the player
            // JavaScript. Naming the request and its size is what makes the
            // difference between measuring the step and guessing at it.
            val requestStart = SystemClock.elapsedRealtime()
            val response = try {
                extractorClient.newCall(builder.build()).execute()
            } catch (e: Exception) {
                // The one that matters most, and the one a log written only on
                // the way out never sees: a request that times out or is torn
                // down produces no line at all, so an extraction killed by a
                // single hung call looks like an extraction that was slow for
                // no reason. Named here, then rethrown unchanged.
                logger.w(
                    TAG,
                    "extractor fetch FAILED after ${SystemClock.elapsedRealtime() - requestStart}ms " +
                        "${request.httpMethod()} ${request.url()}: ${e.javaClass.simpleName}: ${e.message}",
                )
                throw e
            }
            val took = SystemClock.elapsedRealtime() - requestStart
            if (took > SLOW_FETCH_MS) {
                logger.w(TAG, "extractor fetch ${took}ms ${request.httpMethod()} ${request.url()}")
            } else {
                logger.d(TAG, "extractor fetch ${took}ms ${request.httpMethod()} ${request.url()}")
            }
            if (response.code == 429) {
                response.close()
                throw ReCaptchaException("reCaptcha Challenge requested", request.url())
            }
            return Response(
                response.code,
                response.message,
                response.headers.toMultimap(),
                response.body?.string(),
                response.request.url.toString(),
            )
        }
    }

    private val init by lazy { NewPipe.init(OkHttpDownloader()) }

    /**
     * The extractor's own leash on [http.client].
     *
     * Everything NewPipe fetches — the watch page above all — goes out through
     * here, and [http.client] sets no `callTimeout` at all. Its 30-second read
     * timeout does not stand in for one: a read timeout is per read, so a
     * response that yields a few bytes at a time resets it forever and the call
     * never ends. That is not a hypothetical failure mode but the exact shaping
     * this file's header describes Google applying to the watch page, and it
     * was observed doing it — an extraction that simply never returned, twice
     * in a row, leaving a track buffering until ExoPlayer gave up and retried
     * into the same wall. Unbounded is the one thing this call must not be,
     * because it is the failsafe: nothing runs after it.
     *
     * It gets its **own connection pool**, and that is the point of it rather
     * than a detail. Sharing [http.client]'s pool means the watch-page GET can
     * be handed a connection to `www.youtube.com` left over from an Innertube
     * `player` POST, and a pooled connection that the far end has quietly
     * stopped answering does not fail — it hangs, silently, until something
     * times it out. `retryOnConnectionFailure` cannot save it, because nothing
     * is failing. That is exactly the shape the measurements have: a first
     * attempt that burns the whole ceiling and a second, on a fresh connection,
     * that succeeds in 2.2 seconds. Its own pool means extraction never
     * inherits a socket some other part of the app finished with.
     *
     * Sharing the pool was never required, either. The address-family argument
     * in [Http] is about a googlevideo media fetch matching the `player`
     * request that minted its URL; this fetches HTML from `www.youtube.com`,
     * and the googlevideo URL it comes back with is fetched later through
     * [http.client] regardless.
     *
     * The ceiling is sized against a healthy extraction — about two seconds —
     * rather than against patience. Twelve is generous enough that a merely
     * slow page still completes, and short enough that a hung one costs a few
     * seconds before [EXTRACTION_ATTEMPTS] tries again on a new connection,
     * instead of half a minute of silence.
     */
    private val extractorClient by lazy {
        http.client.newBuilder()
            // Short, because a connection this app is *not* using is a
            // connection going stale. The observed failure is a request that
            // gets no response at all and dies on the ceiling exactly — twelve
            // thousand and one milliseconds, over and over, on three different
            // endpoints. That is not a slow server, it is a socket the far side
            // (or a NAT on the way) has silently dropped while it sat idle
            // between tracks, being handed to the next request as though it
            // were good. Half a minute of keepalive is short enough that most
            // are re-established rather than resurrected.
            .connectionPool(ConnectionPool(4, 30, TimeUnit.SECONDS))
            // And for the ones that go stale while held: HTTP/2 pings make the
            // client notice a dead peer itself, in seconds, instead of waiting
            // out a response that is never coming. These endpoints are all
            // HTTP/2, so this is the mechanism actually available for detecting
            // it rather than merely giving up on it.
            .pingInterval(PING_INTERVAL_SECONDS, TimeUnit.SECONDS)
            .callTimeout(EXTRACTOR_TIMEOUT_SECONDS, TimeUnit.SECONDS)
            .build()
    }

    private val PING_INTERVAL_SECONDS = 5L

    /**
     * Sized so that giving up and trying again is cheaper than waiting.
     *
     * A healthy extractor request lands in 100-700ms and the retry that follows
     * a hung one has, every time it has been watched, succeeded immediately —
     * so the ceiling is not protecting a slow-but-viable request, it is deciding
     * how long a dead connection costs. At twelve seconds one stall turned a
     * four-second start into twenty-six; at five, the same stall costs about
     * six seconds all in.
     */
    private val EXTRACTOR_TIMEOUT_SECONDS = 5L

    /**
     * @return a directly streamable URL that has been proven to serve bytes,
     *   or throws with a reason worth showing.
     *
     * Results are held briefly — see [recent]. Resolving is the slow part of
     * starting a track, and ExoPlayer asks again for every re-open: each seek
     * outside the buffer, and each range the cache fills in.
     */
    public suspend fun resolve(videoId: String): String = resolveStream(videoId).url

    /**
     * The resolved [Stream]: URL plus the bitrate/mime the walk actually
     * minted, without recovering them from session state afterwards.
     *
     * Falls back to the recent-URL cache on a hit (URL only, details from
     * [served] when still remembered).
     *
     * @throws SourceException wrapping the matching [SourceError] on failure.
     */
    public suspend fun resolveStream(videoId: String): Stream {
        init

        recent[videoId]
            ?.takeIf { SystemClock.elapsedRealtime() - it.at < URL_TTL_MS }
            ?.let { cached ->
                served[videoId]?.let { return it }
                return Stream(cached.url, 0, "")
            }

        // A verdict, not a failure: asking again cannot change the answer, so
        // every caller after the first is told so without a request being sent.
        // See [rememberUnplayable] for why this is the fix for "stuck loading".
        unplayableReason(videoId)?.let {
            throw SourceException(SourceError.Unavailable(it))
        }

        val stream = try {
            coalescedResolve(videoId)
        } catch (e: CancellationException) {
            throw e
        } catch (e: PermanentlyUnplayableException) {
            throw SourceException(SourceError.Unavailable(e.message ?: "unavailable"))
        } catch (e: Innertube.UnplayableException) {
            throw SourceException(
                if (e.looksLikeBotCheck) SourceError.BotCheck else SourceError.Unavailable(e.message ?: "unavailable"),
            )
        } catch (e: HttpRequestTimeoutException) {
            throw SourceException(SourceError.Offline)
        } catch (e: IOException) {
            throw SourceException(SourceError.Offline)
        }

        // The container carries no bitrate field, so this is the only place the
        // real figure is ever known.
        onStreamPicked?.invoke(videoId, stream.kbps)
        remember(videoId, stream.url)
        served[videoId] = stream
        return stream
    }

    // ---- Quality upgrade ------------------------------------------------------

    /** The stream each track started on, so a better one can be recognised. */
    private val served = ConcurrentHashMap<String, Stream>()
    private val sourceEngines = ConcurrentHashMap<String, String>()
    private val upgradeInfo = ConcurrentHashMap<String, Pair<Stream, String>>()
    public fun engineFor(videoId: String, upgraded: Boolean = false): String? =
        if (upgraded) upgradeInfo[videoId]?.second else sourceEngines[videoId]
    public fun bitrateFor(videoId: String, upgraded: Boolean = false): Int? =
        (if (upgraded) upgradeInfo[videoId]?.first else served[videoId])?.kbps

    /** Better streams found while a track played, ready for the swap. */
    private val upgrades = ConcurrentHashMap<String, Resolved>()

    /** An upgrade has to gain this much, in AAC-equivalent kbps, to be worth a swap. */
    private val UPGRADE_MIN_GAIN = 64.0

    private fun Stream.score(): Double =
        if ("opus" in mimeType.lowercase(Locale.ROOT)) kbps * OPUS_EFFICIENCY else kbps.toDouble()

    /** A lossy alternative must beat the actual YouTube rendition and respect its network ceiling. */
    public fun worthExternalUpgrade(videoId: String, kbps: Int): Boolean {
        if (kbps > audioQualityCeiling()) return false
        val current = served[videoId] ?: return false
        if (upgrades.containsKey(videoId)) return false // Do not replace a pinned Premium upgrade.
        return kbps - current.score() >= UPGRADE_MIN_GAIN
    }

    /**
     * Looks for a clearly better copy of [videoId] than the one it started on:
     * the signed-in account's own formats (Premium's 256 kbps Opus and AAC
     * only come that way) and, when the start was AAC, InnerTubeX's Opus.
     * "Clearly" is [UPGRADE_MIN_GAIN] in AAC-equivalent kbps, so a swap is
     * always one you can hear. Every candidate is probed like any stream.
     *
     * @return true when an upgrade is pinned for [resolveUpgrade].
     */
    public suspend fun findUpgrade(videoId: String, force: Boolean = false): Boolean {
        val current = served[videoId] ?: return false
        if (upgrades[videoId]?.let { SystemClock.elapsedRealtime() - it.at < URL_TTL_MS } == true) return true
        val maxKbps = audioQualityCeiling()
        val candidates = buildList {
            runCatching { authenticatedWebRemixStream(videoId, { r -> formatRanking.rankForPlayback(r, audioQualityCeiling()) }) }.getOrNull()?.let { add(it to "Innertube · your account") }
            if ("opus" !in current.mimeType.lowercase(Locale.ROOT)) innerTubeXStream(videoId, maxKbps)?.let { add(it to Engine.INNERTUBEX.label) }
        }.filter { it.first.kbps <= maxKbps && it.first.url != current.url }
        val selected = candidates.maxByOrNull { it.first.score() } ?: return false
        val best = selected.first
        val gain = best.score() - current.score()
        if (!force && gain < UPGRADE_MIN_GAIN || gain <= 0) return false
        logger.d(TAG, "upgrade for $videoId: ${current.kbps} kbps ${current.mimeType} -> ${best.kbps} kbps ${best.mimeType}")
        upgrades[videoId] = Resolved(best.url, SystemClock.elapsedRealtime())
        upgradeInfo[videoId] = selected
        upgraded.add(videoId)
        return true
    }

    /**
     * The URL for an upgraded track: the pinned one while it's fresh,
     * otherwise a new search, otherwise the normal stream.
     */
    public suspend fun resolveUpgrade(videoId: String): String {
        upgrades[videoId]?.takeIf { SystemClock.elapsedRealtime() - it.at < URL_TTL_MS }?.let { return it.url }
        if (served[videoId] == null) resolve(videoId)
        if (findUpgrade(videoId, force = true)) upgrades[videoId]?.let { return it.url }
        return resolve(videoId)
    }

    /**
     * Forgets [videoId]'s upgrade after its better stream failed in play, so
     * the track goes back to, and stays on, the stream it started on.
     */
    public fun dropUpgrade(videoId: String) {
        upgrades.remove(videoId)
        upgradeInfo.remove(videoId)
        upgraded.remove(videoId)
    }

    /** Kbps and codec the current stream started on, for the menu's "Upgrade quality" row. */
    public fun servedLabel(videoId: String): String? = served[videoId]?.let { "${it.kbps} kbps ${if ("opus" in it.mimeType) "Opus" else "AAC"}" }

    /** The stream [videoId] started on, when one was served this session. */
    public fun servedStream(videoId: String): Stream? = served[videoId]

    /**
     * A track this app cannot play, for a reason that will read the same in ten
     * seconds — an age gate no session gets past, a takedown, a region block.
     *
     * Its own type because everything above the resolver has to be able to tell
     * it apart from a failure worth retrying, and the layers in between are
     * ExoPlayer's: a load error carries whatever exception it was given and
     * nothing else, so the distinction has to travel in the type. See
     * [PlaybackService][the playback service]'s load-error
     * policy and `recoverFrom`.
     */
    public class PermanentlyUnplayableException(reason: String) : IOException(reason)

    /**
     * Tracks that have already failed for a reason retrying cannot fix, and
     * until when.
     *
     * This is the single change that turns the observed failure — a track that
     * sits in BUFFERING for minutes on end, hammering youtubei — back into a
     * failure that happens once. Nothing above this object retries *less* than
     * three deep: ExoPlayer's own load-error policy retries the source, this
     * service's `recoverFrom` retries the player, and read-ahead resolves the
     * same track again on its own schedule. Against a permanent refusal every
     * one of those is a full client walk plus a triple extraction — measured in
     * the report at roughly twenty-seven walks and fifty youtubei requests in a
     * 2m41s window, for a track whose answer was settled by the first one.
     *
     * Entries expire rather than being permanent, because the reasons behind
     * them do: an age gate stops mattering the moment the listener signs in
     * (see [forgetUnplayable], called from the login flow), and Google's region
     * and bot verdicts are measured in hours, not sessions. Ten minutes is the
     * same budget [STAND_DOWN_MS] uses, for the same reason — long enough that
     * the storm cannot re-form, short enough that a listener who fixes the
     * cause does not have to restart the app.
     */
    private val unplayable = ConcurrentHashMap<String, Verdict>()

    private class Verdict(val reason: String, val at: Long)

    private fun unplayableReason(videoId: String): String? {
        val entry = unplayable[videoId] ?: return null
        if (SystemClock.elapsedRealtime() - entry.at < UNPLAYABLE_TTL_MS) return entry.reason
        unplayable.remove(videoId)
        return null
    }

    private fun rememberUnplayable(videoId: String, reason: String) {
        if (unplayable.size > MAX_REMEMBERED) unplayable.clear()
        unplayable[videoId] = Verdict(reason, SystemClock.elapsedRealtime())
    }

    /**
     * Forget every verdict recorded above.
     *
     * Signing in is the one event that can turn an age-gated track playable,
     * and signing out the one that can turn it back — so both have to clear
     * this, or the listener who signs in specifically to play a track is told
     * for the next ten minutes that it still cannot be played. The stand-downs
     * go with it: a client refused while anonymous is owed a fresh hearing now
     * that there is a session to send.
     */
    public fun onSessionChanged() {
        unplayable.clear()
        standDownUntil.clear()
        refusalsByClient.clear()
        preferred = null
        upgrades.clear()
        innerTubeX?.onSessionChanged()
    }

    private val UNPLAYABLE_TTL_MS = 10 * 60 * 1000L

    /**
     * One walk per videoId at a time.
     *
     * [AudioCache]'s read-ahead resolves the queued track before it is
     * reached, to warm the cache; if the queue advances faster than that
     * walk finishes, playback calls [resolve] for the same track a second
     * time before the first walk has populated [recent]. Left alone, that is
     * two full client walks in flight for the same track at once, each
     * paying for the other's requests — round trips measured elsewhere in
     * this file at ~250ms stretched past 3s under exactly this contention.
     * A second caller for a videoId already being resolved waits on the
     * first walk instead of starting its own.
     *
     * Parented to [resolverScope] rather than the caller's own coroutine, so
     * that a caller giving up on its own timeout — see
     * [PlaybackService][the playback service] —
     * cancels only its own wait, not the walk a second caller may still be
     * waiting on. Being parented elsewhere is also why the walk has to be told
     * whose it is — the caller's context — rather than inheriting it: this is the
     * single largest producer of lines in the log, and every one of them was
     * previously filed against whatever happened to be playing while the walk
     * ran, which for read-ahead is the track before this one.
     */    private suspend fun coalescedResolve(videoId: String): Stream {
        inFlight[videoId]?.let { return it.await() }
        // Started lazily so that losing the race below costs nothing: the walk
        // that gets discarded has not run a line, so cancelling it fires no
        // requests and leaves no half-finished deferred behind.
        val walk = resolverScope.async(start = CoroutineStart.LAZY) {
            resolveUncached(videoId)
        }
        val running = inFlight.putIfAbsent(videoId, walk)
        if (running != null) {
            walk.cancel()
            return running.await()
        }
        // Unregistered by the walk's own completion rather than by the awaiter,
        // which is the difference between coalescing and only appearing to.
        //
        // This used to be `try { deferred.await() } finally { inFlight.remove }`,
        // and the finally is the bug: the walk is parented to [resolverScope]
        // precisely so a caller giving up does not kill it, so a caller that
        // gives up — which is every read-ahead resolve the queue moves past, and
        // every [PlaybackService] resolve that hits its own timeout — took the
        // still-running walk out of the map on its way out. The next caller then
        // found nothing in flight and started a second full walk against the
        // same videoId, which is exactly what the logs show: two overlapping
        // resolves for one track, 4472ms and 4620ms, 2.8s of them concurrent,
        // each paying for the other's round trips. The doc comment above
        // promised one walk per videoId and the finally guaranteed the opposite.
        walk.invokeOnCompletion { inFlight.remove(videoId, walk) }
        walk.start()
        return walk.await()
    }

    private val inFlight = ConcurrentHashMap<String, Deferred<Stream>>()

    private val resolverScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    /** The ways to a stream that [resolveUncached] switches between. Labels are display strings for [engineFor] and the engine callback. */
    public enum class Engine(public val label: String) {
        OWN("Innertube walk"),
        INNERTUBEX("InnerTubeX"),
        NEWPIPE("NewPipe"),
    }

    /**
     * The engine the next track starts on. InnerTubeX by default, as it picks
     * Opus and carries YouTube's loudness figure; after it fails, the walk
     * leads until [ENGINE_RETRY_MS] has passed, then InnerTubeX gets its turn
     * back.
     */
    @Volatile
    private var engine = Engine.INNERTUBEX
        get() {
            if (field == Engine.OWN && SystemClock.elapsedRealtime() - switchedAt > ENGINE_RETRY_MS) field = Engine.INNERTUBEX
            return field
        }

    private var switchedAt = 0L

    private fun onEngineWorked(e: Engine, videoId: String) {
        if (engine != e) {
            logger.d(TAG, "switching to ${e.label}")
            switchedAt = SystemClock.elapsedRealtime()
        }
        engine = e
        sourceEngines[videoId] = e.label
        onEngine?.invoke(e.label)
    }

    /**
     * Asks InnerTubeX for a stream and probes it like any other URL. A client
     * variant whose URL fails the probe is excluded and the next one asked,
     * up to [INNERTUBEX_ATTEMPTS] times. Any failure is a null, so the other
     * engine gets its turn.
     */
    private suspend fun innerTubeXStream(videoId: String, maxKbps: Int, requireM4a: Boolean = false): Stream? {
        val skip = mutableSetOf<String>()
        repeat(INNERTUBEX_ATTEMPTS) {
            val found = try {
                withTimeoutOrNull(INNERTUBEX_TIMEOUT_MS) { innerTubeX?.extract(videoId, maxKbps, skip, requireM4a) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                // Errors as well as exceptions: it is third-party code, and a
                // linkage error here must not take the track down with it.
                logger.w(TAG, "InnerTubeX failed for $videoId: ${e.javaClass.simpleName}: ${e.message}")
                return null
            } ?: return null
            if (probe(found.url) == Probe.OK) {
                found.loudnessDb?.let { formatRanking.keepLoudness(videoId, it) }
                logger.d(TAG, "InnerTubeX served $videoId via ${found.clientName} at ${found.kbps} kbps")
                return Stream(found.url, found.kbps, found.mimeType)
            }
            innerTubeX?.exclude(videoId, found.profileId)
            skip += found.profileId
        }
        return null
    }

    /**
     * The headers a media fetch for [url] has to send: InnerTubeX's own for a
     * URL it minted, otherwise the minting client's, read off the URL.
     */
    public fun mediaHeadersFor(url: String): Map<String, String> =
        innerTubeX?.headersFor(url) ?: PlayerClient.forStreamUrl(url).mediaHeaders()

    private suspend fun resolveUncached(videoId: String): Stream {
        val resolveStart = SystemClock.elapsedRealtime()
        val stream = try {
            val own: suspend () -> Stream? = {
                timed("$videoId playerStream") { playerStream(videoId, { r -> formatRanking.rankForPlayback(r, audioQualityCeiling()) }) }
                    ?: timed("$videoId authenticatedWebRemixStream") { authenticatedWebRemixStream(videoId, { r -> formatRanking.rankForPlayback(r, audioQualityCeiling()) }) }
            }
            val itx: suspend () -> Stream? = {
                timed("$videoId innerTubeXStream") { innerTubeXStream(videoId, audioQualityCeiling()) }
            }
            // Auto switch: whichever engine served the last track goes first,
            // the other is the fallback, and NewPipe's extraction is the last resort.
            val first = if (engine == Engine.INNERTUBEX) itx else own
            val second = if (engine == Engine.INNERTUBEX) own else itx
            first()?.also { onEngineWorked(if (first === itx) Engine.INNERTUBEX else Engine.OWN, videoId) }
                ?: second()?.also { onEngineWorked(if (second === itx) Engine.INNERTUBEX else Engine.OWN, videoId) }
                ?: run {
                    logger.w(TAG, "every player client and InnerTubeX failed for $videoId; falling back to extraction")
                    timed("$videoId newPipeStream") { newPipeStream(videoId, ::pickForQuality) }
                        .also { onEngineWorked(Engine.NEWPIPE, videoId) }
                }
        } catch (e: CancellationException) {
            throw e
        } catch (e: LinkageError) {
            // Every strategy above either runs third-party extraction code or
            // drives YouTube's player JavaScript, so any of them can turn out to
            // have been compiled against an API this OS version does not carry.
            // That arrives as an Error, which the clause below does not catch and
            // no caller of this function catches either — ExoPlayer's loader
            // thread least of all, which is where it surfaced as a process kill
            // rather than a failed track. Converted here, at the one point every
            // strategy passes through, so the answer is the same wherever the
            // linkage failure came from.
            logger.w(
                TAG,
                "resolve hit a linkage failure for $videoId after " +
                    "${SystemClock.elapsedRealtime() - resolveStart}ms: ${e.javaClass.name}: ${e.message}",
                e,
            )
            throw IOException("Stream resolution cannot run on this device: $e", e)
        } catch (e: Exception) {
            // The one path out of here that said nothing at all. A resolve that
            // throws is handed to ExoPlayer as a load error, which retries it on
            // a backoff of its own — so the symptom is a track that sits in
            // BUFFERING and walks the clients again every thirty seconds, with
            // no line anywhere naming what actually went wrong. The stack trace
            // is the point: the failure is usually several frames inside
            // NewPipe, where the message alone ("null", commonly) identifies
            // nothing.
            logger.w(
                TAG,
                "resolve failed for $videoId after ${SystemClock.elapsedRealtime() - resolveStart}ms: " +
                    "${e.javaClass.name}: ${e.message}",
                e,
            )
            // Recorded before it is rethrown, so the retries stacked above this
            // — ExoPlayer's, the service's, read-ahead's — are answered from
            // memory instead of each one walking seven clients and extracting
            // three times against a refusal that is never going to soften.
            permanentReason(e)?.let { reason ->
                rememberUnplayable(videoId, reason)
                logger.w(TAG, "$videoId is not playable: $reason; not asking again for 10 minutes")
                throw PermanentlyUnplayableException(reason)
            }
            throw e
        }
        logger.d(TAG, "TIMING $videoId total resolve: ${SystemClock.elapsedRealtime() - resolveStart}ms")
        return stream
    }

    /** Logs how long [block] took, whatever it returns — a timing probe, not a control flow change. */
    private suspend inline fun <T> timed(label: String, block: suspend () -> T): T {
        val start = SystemClock.elapsedRealtime()
        return block().also { logger.d(TAG, "TIMING $label: ${SystemClock.elapsedRealtime() - start}ms") }
    }

    /**
     * Tried after [playerStream] and before extraction, and only when there is
     * a session to send: [PlayerClient.WEB_REMIX] carrying the signed-in
     * listener's own cookie.
     *
     * The anonymous walk in [playerStream] is refused on sight far more often
     * than not right now — every device client answering "sign in to confirm
     * you're not a bot" to a request that, honestly, isn't signed in. A real
     * session cookie on a browser-shaped client is the one case that isn't an
     * anonymous device pretending otherwise, which is why it is asked at all,
     * rather than left at the reputation an earlier cookie-less attempt earned
     * it — the one that got it dropped from [CLIENTS] entirely.
     *
     * It is asked *after* that walk rather than ahead of it because of what it
     * costs when it doesn't work. WEB_REMIX is a web client, so its formats
     * come back ciphered without exception, so this is the one path that has to
     * solve a signature on every single track — and a signature that cannot be
     * solved is not a cheap no. Ahead of the walk that made every track pay for
     * the most expensive failure available before anything cheaper was tried;
     * behind it, the clients that answer in one round trip get their say first
     * and this is reached only on tracks that were already failing. See
     * [jsPlayerMutex] for what the expensive failure actually was.
     *
     * Anything short of a working URL — no cookie, a refusal, a format that
     * won't unlock, a probe that fails — falls through to null rather than
     * throwing, so a bad guess here never costs more than the one round trip.
     */
    private suspend fun authenticatedWebRemixStream(
        videoId: String,
        select: (JsonObject) -> List<Audio>,
    ): Stream? {
        if (innertube.cookie == null) return null
        // Every format this client returns is ciphered, so with the solver
        // broken there is nothing here but a round trip and a log line. The
        // signed-in device clients in [playerStream] are the route that works.
        if (signatureSolver.broken) return null
        return try {
            timed("$videoId WEB_REMIX ensureVisitorData") { innertube.ensureVisitorData() }
            val timestamp = timed("$videoId WEB_REMIX getSignatureTimestamp") {
                signatureSolver.signatureTimestamp(videoId)
            }
            val response = timed("$videoId WEB_REMIX player()") {
                innertube.player(videoId, PlayerClient.WEB_REMIX, timestamp, authenticated = true)
            }
            val candidates = select(response)
            if (candidates.isEmpty()) return null
            var format: Audio? = null
            var url: String? = null
            timed("$videoId WEB_REMIX streamUrl") {
                for (candidate in candidates) {
                    val unlocked = signatureSolver.streamUrl(videoId, candidate)
                        ?.let { signatureSolver.patchClientVersion(it, PlayerClient.WEB_REMIX.clientVersion) }
                    if (unlocked != null) {
                        format = candidate
                        url = unlocked
                        break
                    }
                }
            }
            val picked = format ?: return null
            val playable = url ?: return null
            if (timed("$videoId WEB_REMIX probe") { probe(playable) } != Probe.OK) return null
            logger.d(TAG, "resolved $videoId via authenticated WEB_REMIX @ ${picked.kbps}kbps")
            Stream(playable, picked.kbps, picked.mimeType)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            logger.d(TAG, "authenticated WEB_REMIX failed for $videoId: ${e.message}")
            null
        }
    }

    /**
     * A resolved stream: the URL, and what the format behind it turned out to
     * be. Playback only ever needs the URL; a download needs the rest of it to
     * name the file and declare its type.
     */
    public class Stream(
        public val url: String,
        public val kbps: Int,
        public val mimeType: String,
        public val heightPx: Int? = null,
        public val widthPx: Int? = null,
        public val fps: Int? = null,
        public val codec: String? = null,
    ) {

        /**
         * The container these bytes are actually in, which is not always what
         * names them.
         *
         * Nothing here transcodes or remuxes — what googlevideo sends is what
         * lands on disk — so the extension has to describe the bytes rather
         * than the codec inside them. YouTube's Opus is Opus-in-WebM, and the
         * two sources disagree about how to say so: the player endpoint calls
         * it `audio/webm; codecs="opus"` and NewPipe calls it `audio/opus`.
         * Taking the latter at face value would write a WebM file named
         * `.opus`, and an `.opus` file is expected to be Ogg — which is how a
         * perfectly good download ends up refusing to open in half the players
         * on the device.
         *
         * Downloads no longer reach the WebM branch — [resolveForDownload]
         * takes MP4 or nothing — but playback still hands Opus around, and a
         * file an older build already wrote is still a `.webm` this app has to
         * be able to describe.
         */
        public val downloadExtension: String
            get() = when {
                "mp4" in mimeType || "m4a" in mimeType -> "m4a"
                else -> "webm"
            }

        /** What the media store should be told this file is. */
        public val downloadMimeType: String
            get() = if (downloadExtension == "m4a") "audio/mp4" else "audio/webm"
    }

    /**
     * As [resolve], but for a file being kept rather than a stream being heard:
     * the best format the *download* setting allows, and no connection has a
     * say. Opus-in-WebM is preferred for app-private downloads; exported files
     * require AAC-in-MP4 because Android's Music collection rejects WebM.
     *
     * Every adaptive audio format YouTube offers is either AAC in MP4 or Opus
     * (or Vorbis) in WebM. Android's media store will not mint an audio row for
     * `audio/webm` — measured on-device as
     * `IllegalArgumentException: Unsupported MIME type audio/webm` out of
     * `ContentResolver.insert`, thrown before a single byte has been fetched.
     * App-private storage has no such restriction, so it keeps Opus; an export
     * asks for MP4 from the start instead of discovering the restriction when
     * it creates the destination.
     *
     * There is no "best available" fallback below. A walk that takes another
     * container can no longer fulfil the destination already chosen: WebM
     * cannot be exported through the Music collection, and silently replacing
     * a requested private Opus download with AAC changes its codec. Running out
     * of the required ladder is therefore a failure with a sentence attached.
     *
     * The required format is demanded across *every* client before any of them
     * is allowed to give up, because a per-client walk cannot tell a client
     * without that format from a client that has been refused the track.
     *
     * Nothing here touches [recent]. That cache exists to keep ExoPlayer's
     * re-opens off the network, and its entries are picked under the *playback*
     * ceiling — seeding it from here would hand a capped connection a stream it
     * was capped to avoid, and reading from it would hand a download whatever
     * bitrate playback happened to settle for. Both directions are wrong, and
     * they are wrong independently of what [maxKbps] says.
     *
     * The whole thing is attempted twice, for the case where a client is turned
     * away with "Sign in to confirm you're not a bot": [playerStream] mints a
     * fresh visitor id and retries that one client, but `mintedFreshVisitor` is
     * scoped to a single walk, so a bot check late in the list burns the retry
     * and the new id benefits only the *next* resolve. The second walk is what
     * turns that into one download that works. It is worth knowing what it
     * cannot do: a client whose URL failed to probe was stood down by that
     * failure and is skipped on the way round again, so the second attempt is
     * the same walk minus its refusals, not a clean one. Bot checks it can fix;
     * refusals it cannot.
     *
     * Which is why extraction sits behind both. When every client is refusing
     * — the observed state, with the VR clients bot-checked and iOS minting
     * URLs that 403 — [resolve] still gets audio, because it falls through to
     * NewPipe and re-derives the URL itself. A download reaching the same wall
     * has to do the same thing or it fails while the track it is refusing to
     * save is audibly playing.
     *
     * @param maxKbps the ceiling from
     *   the audio quality setting.
     *   Passed in rather than read here so that one fetch resolves at one
     *   bitrate: a setting changed mid-fetch, or a re-resolve after a refusal,
     *   must not splice two different renditions into one file.
     */
    public suspend fun resolveForDownload(
        videoId: String,
        maxKbps: Int,
        requireM4a: Boolean = false,
    ): Stream {
        val stream = try {
            downloadStream(videoId, maxKbps, requireM4a)
        } catch (e: CancellationException) {
            throw e
        } catch (e: PermanentlyUnplayableException) {
            throw SourceException(SourceError.Unavailable(e.message ?: "unavailable"))
        } catch (e: Innertube.UnplayableException) {
            throw SourceException(
                if (e.looksLikeBotCheck) SourceError.BotCheck else SourceError.Unavailable(e.message ?: "unavailable"),
            )
        } catch (e: HttpRequestTimeoutException) {
            throw SourceException(SourceError.Offline)
        } catch (e: IOException) {
            throw SourceException(SourceError.Offline)
        }
        val allowed = if (requireM4a) setOf("m4a") else setOf("m4a", "webm")
        check(stream.downloadExtension in allowed) {
            "Can't save ${stream.mimeType} — try again"
        }
        return stream
    }

    private suspend fun downloadStream(videoId: String, maxKbps: Int, requireM4a: Boolean): Stream {
        init

            // Whether any client offered AAC at all, as distinct from whether one
            // could be turned into a working URL. Those are different failures and
            // only one of them is worth telling someone to try again about: a track
            // no client has an MP4 for will not have one in five minutes either,
            // while an MP4 that won't probe is a bad afternoon on Google's side.
            var offered = false

            repeat(DOWNLOAD_ATTEMPTS) { attempt ->
                if (attempt > 0) delay(DOWNLOAD_RETRY_MS)
                // Fresh each time. Responses are only cached once a client has
                // answered, and re-deriving a URL from a cached response produces
                // the same URL that just failed to probe — so carrying the map
                // across attempts would make every attempt after the first a
                // no-op.
                val responses = mutableMapOf<PlayerClient, JsonObject>()
                playerStream(
                    videoId,
                    { response ->
                        val candidates = if (requireM4a) {
                            formatRanking.pickAac(response, maxKbps)
                        } else {
                            formatRanking.pickOpus(response, maxKbps)
                        }
                        candidates.also { if (it.isNotEmpty()) offered = true }
                    },
                    responses,
                )?.let { return it }
            }

            // Not "try again later" — every client being refused at once is a state
            // that lasts hours, and it is precisely the state [resolve] extracts its
            // way out of. The failsafe changes how the URL is found, not which
            // container the destination can accept.
            innerTubeXStream(videoId, maxKbps, requireM4a)
                ?.takeIf { if (requireM4a) it.downloadExtension == "m4a" else true }
                ?.let { return it }

            val format = if (requireM4a) "MP4" else "Opus"
            logger.w(TAG, "no client or InnerTubeX minted a usable $format URL for $videoId; extracting")
            runCatching {
                newPipeStream(videoId) { candidates ->
                    // Capped the same way as the player-response selection, off
                    // the same setting, or the failsafe would quietly hand back
                    // a rendition the user said they didn't want to keep.
                    val matching = candidates.filter {
                        if (requireM4a) it.second.isM4a else it.second.isWebmOpus
                    }
                    underCeiling(matching, maxKbps)
                        ?.also { offered = true }
                }
            }.onSuccess { return it }
                .onFailure { logger.w(TAG, "extraction found no $format for $videoId: ${it.message}") }

            if (offered) error("Couldn't reach a downloadable copy just now — try again")
            throw IllegalStateException("No downloadable audio for this track")
        }

    /**
     * Walks [CLIENTS] until one produces a URL that actually serves audio.
     *
     * Every step is allowed to fail without taking the attempt with it: a
     * client can be refused the track, hand back formats none of which [select]
     * accepts or none of which can be unciphered, or mint a URL that turns out
     * to be dead. Only running out of clients is a failure.
     *
     * [responses] memoises the player response per client for the caller that
     * walks twice — see [resolveForDownload]. A client that is asked again
     * inside one walk is a bug, not a cost, so the default is a fresh map.
     *
     * @return the validated stream, or null to fall through to [newPipeStream].
     */
    /**
     * One client's player response, with the session recovery the audio walk
     * relies on: one signed-in retry on an age gate, one fresh visitor id on
     * a bot check. Shared by the audio and video walks so their refusal
     * handling cannot drift apart. Throws [Innertube.UnplayableException]
     * (or a transport failure) for the caller to stand the client down on.
     */
    private class WalkState {
        var timestamp: Int? = null
        var mintedFreshVisitor = false
        val triedSignedIn = mutableSetOf<PlayerClient>()
    }

    private suspend fun playerResponseFor(
        videoId: String,
        client: PlayerClient,
        state: WalkState,
        responses: MutableMap<PlayerClient, JsonObject>,
    ): JsonObject? {
        // Only fetched once, and only if a client that needs it is
        // reached — it costs a download of YouTube's player JavaScript.
        // No timestamp, no ciphered client: skip it this walk.
        if (client.needsSignatureTimestamp && state.timestamp == null) {
            state.timestamp = timed("$videoId getSignatureTimestamp") {
                signatureSolver.signatureTimestamp(videoId)
            } ?: return null
        }
        val timestamp = state.timestamp
        responses[client]?.let { return it }
        val response = try {
            timed("$videoId ${client.clientName} player()") { innertube.player(videoId, client, timestamp) }
        } catch (e: Innertube.UnplayableException) {
            when {
                // The fix for the reported bug, and the only one that
                // makes an age-restricted track actually play.
                //
                // The refusal here is "Sign in to confirm your age" (or,
                // from the iOS and Android clients, "This video may be
                // inappropriate for some users"), and it is a statement
                // about the *request*, not the track: the same client
                // asked again carrying the listener's session is
                // answered OK. Worth doing on these clients in
                // particular because they return plain `url` fields — so
                // this route never touches YouTube's player JavaScript,
                // which is the thing that is currently broken. Before
                // this, the only path with a hope of an age-gated track
                // was [authenticatedWebRemixStream], whose formats are
                // ciphered without exception, so a track YouTube was
                // perfectly willing to serve failed on the signature
                // solve instead. See [onSignatureSolverBroken].
                e.isAgeGate && innertube.cookie != null && !state.triedSignedIn.contains(client) -> {
                    state.triedSignedIn.add(client)
                    logger.d(
                        TAG,
                        "${client.clientName} wants an age check for $videoId; asking again signed in",
                    )
                    timed("$videoId ${client.clientName} player() signed in") {
                        innertube.player(videoId, client, timestamp, authenticated = true)
                    }
                }
                // A visitor id can be burned while the session around it
                // is fine, and the only symptom is being called a bot.
                // Worth one fresh id and one more try, once per resolve.
                e.looksLikeBotCheck && !state.mintedFreshVisitor -> {
                    state.mintedFreshVisitor = true
                    logger.d(TAG, "bot check from ${client.clientName}; minting a fresh visitor id")
                    timed("$videoId ensureVisitorData(refresh)") { innertube.ensureVisitorData(refresh = true) }
                    timed("$videoId ${client.clientName} player() retry") {
                        innertube.player(videoId, client, timestamp)
                    }
                }
                else -> throw e
            }
        }
        responses[client] = response
        return response
    }

    private suspend fun playerStream(
        videoId: String,
        select: (JsonObject) -> List<Audio>,
        responses: MutableMap<PlayerClient, JsonObject> = mutableMapOf(),
    ): Stream? {
        // Before anything asks. Without one, the good clients refuse outright
        // and the rest hand back URLs that only *look* like they work — see
        // [innertube.ensureVisitorData].
        timed("$videoId ensureVisitorData") { innertube.ensureVisitorData() }
        val state = WalkState()

        for (client in clientOrder()) {
            if (isStoodDown(videoId, client)) continue
            val clientStart = SystemClock.elapsedRealtime()
            try {
                val response = playerResponseFor(videoId, client, state, responses) ?: continue

                // Answered, but with nothing this app can use. Logged because
                // the two ways that happens are worth telling apart and the
                // timings alone cannot: a client that offers no acceptable
                // format never reaches [streamUrl], so both cases look
                // identical from outside — a `player()` line and then silence.
                val candidates = select(response)
                if (candidates.isEmpty()) {
                    logger.d(TAG, "${client.clientName} offered no usable format for $videoId")
                    refused(videoId, client)
                    continue
                }
                // Down the ladder rather than one shot at the top of it.
                //
                // [select] used to return a single format, and a format that
                // would not unlock ended the client's turn — which conflates two
                // different things: a client being refused the track, and the
                // one format that happened to win on bitrate being the one whose
                // URL could not be unlocked. A response is routinely a mix, some
                // entries with a plain `url` and some ciphered, and ranking by
                // bitrate alone is blind to which is which — so a broken
                // signature solver threw away whole clients that were offering a
                // perfectly serviceable unciphered rung one step down.
                var format: Audio? = null
                var url: String? = null
                timed("$videoId ${client.clientName} streamUrl") {
                    for (candidate in candidates) {
                        val unlocked = signatureSolver.streamUrl(videoId, candidate)
                            ?.let { signatureSolver.patchClientVersion(it, client.clientVersion) }
                        if (unlocked != null) {
                            format = candidate
                            url = unlocked
                            break
                        }
                    }
                }
                val picked = format
                val playable = url
                if (picked == null || playable == null) {
                    logger.d(
                        TAG,
                        "${client.clientName} offered ${candidates.size} format(s) for $videoId but none " +
                            "could be unlocked (${candidates.joinToString { "${it.mimeType} @ ${it.kbps}kbps" }})",
                    )
                    refused(videoId, client)
                    continue
                }

                val verdict = timed("$videoId ${client.clientName} probe") { probe(playable) }
                logger.d(TAG, "TIMING $videoId ${client.clientName} total: ${SystemClock.elapsedRealtime() - clientStart}ms")
                when (verdict) {
                    Probe.OK -> {
                        logger.d(TAG, "resolved $videoId via ${client.clientName} @ ${picked.kbps}kbps")
                        served(client)
                        preferred = client
                        return Stream(playable, picked.kbps, picked.mimeType)
                    }
                    // The client itself is being refused this track; don't
                    // spend another round trip on it for a while.
                    Probe.REFUSED -> {
                        standDown(videoId, client)
                        refused(videoId, client)
                    }
                    // Nobody answered, so this says nothing about the client —
                    // deliberately not counted as a refusal, or a bad minute on
                    // the connection would stand down clients that are fine.
                    Probe.UNREACHABLE -> Unit
                }
                // Which format was rejected, not just that one was: the same
                // client can mint a good URL for one itag and a dead one for
                // another, so without the format this line cannot tell a track
                // being refused from a codec being refused.
                logger.w(
                    TAG,
                    "${client.clientName} minted an unusable URL for $videoId: " +
                        "$verdict for ${picked.mimeType} @ ${picked.kbps}kbps",
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // A client turned away with "Please sign in" or "confirm you're
                // not a bot" is not being told something about this track. It is
                // being told something about this app's session, and the answer
                // will be the same for the next track and the one after that —
                // which is exactly what the logs show: the same five clients
                // refusing, every track, for a whole session, while the walk
                // asks all of them again each time.
                //
                // That is worth more than the two seconds it spends. Each pass
                // is roughly ten requests, several of them minting a fresh
                // visitor id, and churning identities at that rate is itself
                // the behaviour Google throttles — measured here as every
                // request in a resolve going four to twenty times slower for a
                // stretch, which is the difference between a track starting in
                // three seconds and in twenty. Standing a refused client down
                // for everything, not just for one video, cuts both the wait
                // and the volume that provokes the throttling.
                //
                // A phrase match is the right test only when it matches, and it
                // is one sentence of Google's wording away from not. On this
                // emulator TVHTML5 is turned away with "The page needs to be
                // reloaded." every track — the same refusal, worded so as to
                // contain none of "bot", "unusual traffic" or "sign in" — and so
                // was asked again for every track of the session. Any refusal
                // therefore also counts toward [refused], which needs no
                // vocabulary because it waits for the repetition instead.
                if (e is Innertube.UnplayableException) {
                    if (e.looksLikeBotCheck) standDownEverywhere(client) else refused(videoId, client)
                }
                logger.w(TAG, "${client.clientName} failed for $videoId: ${e.message}")
            }
        }
        return null
    }

    /**
     * The muxed video stream for [videoId]: one progressive file with picture
     * and sound together, ranked by resolution/codec under [maxHeightPx]
     * (<= 0 = no ceiling). Same walk discipline as audio — player clients in
     * learned order, authenticated fallback, NewPipe muxed extraction last —
     * but a dedicated ladder and probe, because an audio rung answering
     * `audio/` says nothing about picture.
     *
     * @throws SourceException wrapping the matching [SourceError] on failure.
     */
    public suspend fun resolveVideoStream(videoId: String, maxHeightPx: Int = 0): Stream {
        init
        unplayableReason(videoId)?.let {
            throw SourceException(SourceError.Unavailable(it))
        }
        val stream = try {
            videoPlayerStream(videoId, maxHeightPx)
                ?: videoAuthenticatedStream(videoId, maxHeightPx)
                ?: newPipeVideoStream(videoId, maxHeightPx)
        } catch (e: CancellationException) {
            throw e
        } catch (e: PermanentlyUnplayableException) {
            throw SourceException(SourceError.Unavailable(e.message ?: "unavailable"))
        } catch (e: Innertube.UnplayableException) {
            throw SourceException(
                if (e.looksLikeBotCheck) SourceError.BotCheck else SourceError.Unavailable(e.message ?: "unavailable"),
            )
        } catch (e: HttpRequestTimeoutException) {
            throw SourceException(SourceError.Offline)
        } catch (e: IOException) {
            throw SourceException(SourceError.Offline)
        }
        served[videoId] = stream
        return stream
    }

    /** Height ceilings per quality tier, in pixels. */
    public fun maxHeightFor(quality: com.grayguava.sourcegato.api.audio.StreamQuality): Int = when (quality) {
        com.grayguava.sourcegato.api.audio.StreamQuality.LOW -> 360
        com.grayguava.sourcegato.api.audio.StreamQuality.MEDIUM -> 540
        com.grayguava.sourcegato.api.audio.StreamQuality.HIGH -> 1080
        com.grayguava.sourcegato.api.audio.StreamQuality.LOSSLESS -> 0
    }

    private suspend fun videoPlayerStream(videoId: String, maxHeightPx: Int): Stream? {
        timed("$videoId ensureVisitorData") { innertube.ensureVisitorData() }
        val state = WalkState()
        val responses = mutableMapOf<PlayerClient, JsonObject>()
        for (client in clientOrder()) {
            if (isStoodDown(videoId, client)) continue
            val clientStart = SystemClock.elapsedRealtime()
            try {
                val response = playerResponseFor(videoId, client, state, responses) ?: continue
                val candidates = formatRanking.rankVideo(response, maxHeightPx)
                if (candidates.isEmpty()) {
                    logger.d(TAG, "${client.clientName} offered no usable video format for $videoId")
                    refused(videoId, client)
                    continue
                }
                var format: Video? = null
                var url: String? = null
                timed("$videoId ${client.clientName} videoStreamUrl") {
                    for (candidate in candidates) {
                        val unlocked = signatureSolver.streamUrl(videoId, candidate)
                            ?.let { signatureSolver.patchClientVersion(it, client.clientVersion) }
                        if (unlocked != null) {
                            format = candidate
                            url = unlocked
                            break
                        }
                    }
                }
                val picked = format
                val playable = url
                if (picked == null || playable == null) {
                    logger.d(
                        TAG,
                        "${client.clientName} offered ${candidates.size} video format(s) for $videoId but none could be unlocked",
                    )
                    refused(videoId, client)
                    continue
                }
                val verdict = timed("$videoId ${client.clientName} videoProbe") { probe(playable, expectVideo = true) }
                logger.d(TAG, "TIMING $videoId ${client.clientName} video total: ${SystemClock.elapsedRealtime() - clientStart}ms")
                when (verdict) {
                    Probe.OK -> {
                        logger.d(TAG, "resolved video $videoId via ${client.clientName} @ ${picked.height}p ${picked.codec} ${picked.kbps}kbps")
                        served(client)
                        preferred = client
                        return Stream(playable, picked.kbps, picked.mimeType, picked.height, picked.width, picked.fps, picked.codec)
                    }
                    Probe.REFUSED -> {
                        standDown(videoId, client)
                        refused(videoId, client)
                    }
                    Probe.UNREACHABLE -> Unit
                }
                logger.w(
                    TAG,
                    "${client.clientName} minted an unusable video URL for $videoId: " +
                        "$verdict for ${picked.mimeType} @ ${picked.kbps}kbps ${picked.height}p",
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (e is Innertube.UnplayableException) {
                    if (e.looksLikeBotCheck) standDownEverywhere(client) else refused(videoId, client)
                }
                logger.w(TAG, "${client.clientName} video failed for $videoId: ${e.message}")
            }
        }
        return null
    }

    private suspend fun videoAuthenticatedStream(videoId: String, maxHeightPx: Int): Stream? {
        if (innertube.cookie == null) return null
        if (signatureSolver.broken) return null
        return try {
            timed("$videoId WEB_REMIX ensureVisitorData") { innertube.ensureVisitorData() }
            val timestamp = timed("$videoId WEB_REMIX getSignatureTimestamp") {
                signatureSolver.signatureTimestamp(videoId)
            }
            val response = timed("$videoId WEB_REMIX player()") {
                innertube.player(videoId, PlayerClient.WEB_REMIX, timestamp, authenticated = true)
            }
            val candidates = formatRanking.rankVideo(response, maxHeightPx)
            if (candidates.isEmpty()) return null
            var format: Video? = null
            var url: String? = null
            timed("$videoId WEB_REMIX videoStreamUrl") {
                for (candidate in candidates) {
                    val unlocked = signatureSolver.streamUrl(videoId, candidate)
                        ?.let { signatureSolver.patchClientVersion(it, PlayerClient.WEB_REMIX.clientVersion) }
                    if (unlocked != null) {
                        format = candidate
                        url = unlocked
                        break
                    }
                }
            }
            val picked = format ?: return null
            val playable = url ?: return null
            if (timed("$videoId WEB_REMIX videoProbe") { probe(playable, expectVideo = true) } != Probe.OK) return null
            logger.d(TAG, "resolved video $videoId via authenticated WEB_REMIX @ ${picked.height}p")
            Stream(playable, picked.kbps, picked.mimeType, picked.height, picked.width, picked.fps, picked.codec)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            logger.d(TAG, "authenticated WEB_REMIX video failed for $videoId: ${e.message}")
            null
        }
    }

    /**
     * [CLIENTS], led by whichever one last worked.
     *
     * Google's decisions apply to the whole app for as long as they last, not
     * to one track, so the client that served the previous song is overwhelmingly
     * likely to serve this one — and starting there is what keeps the common
     * case at a single round trip.
     */
    private fun clientOrder(): List<PlayerClient> {
        val first = preferred ?: return CLIENTS
        return listOf(first) + CLIENTS.filterNot { it == first }
    }

    @Volatile
    private var preferred: PlayerClient? = null

    /**
     * YouTube's loudness figure for a track, in dB relative to its playback
     * reference: the gain the player applies, the way YouTube itself
     * normalizes. The player turns it into one fixed gain per track.
     */
    public fun loudnessDbFor(videoId: String): Double? = formatRanking.loudnessDbFor(videoId)

    /**
     * YouTube's current player revision, as the number a client quotes to
     * prove it is running that player.
     */
    public suspend fun signatureTimestamp(videoId: String): Int? = signatureSolver.signatureTimestamp(videoId)

    /**
     * Highest stream at or under the ceiling set for the connection in use; if
     * everything is above it (e.g. Low on a track that only has 130kbps+), take
     * the cheapest available rather than failing.
     */
    private fun <T> pickForQuality(candidates: List<Pair<Int, T>>): T? =
        underCeiling(candidates, audioQualityCeiling())

    /**
     * Highest of [candidates] at or under [maxKbps]; if everything is above it
     * — Standard on a track whose AAC ladder starts at 256, say — the cheapest
     * available, because a rung over budget still beats no audio at all.
     */
    private fun <T> underCeiling(candidates: List<Pair<Int, T>>, maxKbps: Int): T? {
        if (candidates.isEmpty()) return null
        val withinBudget = candidates.filter { it.first <= maxKbps }
        return (withinBudget.maxByOrNull { it.first } ?: candidates.minByOrNull { it.first })
            ?.second
    }

    // ---- Validation ---------------------------------------------------------

    private enum class Probe {
        /** Served media bytes; safe to play and to cache. */
        OK,

        /** Answered, but refused this request — the client is the problem. */
        REFUSED,

        /** Never got an answer worth interpreting; blame nothing in particular. */
        UNREACHABLE,
    }

    /**
     * Read the end of a URL before trusting it.
     *
     * This is the whole difference between a track that fails and a track that
     * fails *visibly and instantly*. A URL that 403s is indistinguishable from
     * a good one until something reads from it; hand it to ExoPlayer and the
     * failure surfaces as a track that spins and never starts.
     *
     * The range has to be as large as the real fetch will ask for, not a token
     * one. A URL minted for a session Google has reservations about serves
     * small ranges to anybody — enough to pass a small probe — and then refuses
     * the multi-megabyte ranges actual listening is made of with a 403.
     * [PROBE_RANGE_BYTES] matches the chunk size the player and read-ahead
     * fetch with, so a grudging URL fails here instead of on the playback path.
     * Sixteen kilobytes of the answer still have to actually arrive, so a
     * response that stalls after its headers is a failure too.
     *
     * The headers are the ones the media fetch will really use — see
     * [PlayerClient.forStreamUrl] — so this tests the request that matters
     * rather than a more favourable version of it.
     */
    private fun probe(url: String, expectVideo: Boolean = false): Probe {
        val builder = okhttp3.Request.Builder().url(url)
            .header("Range", "bytes=0-${PROBE_RANGE_BYTES - 1}")
        mediaHeadersFor(url).forEach { (name, value) ->
            builder.header(name, value)
        }
        return try {
            prober.newCall(builder.build()).execute().use { response ->
                when {
                    response.code in REFUSAL_CODES -> Probe.REFUSED
                    response.code !in 200..299 && response.code != 416 -> Probe.UNREACHABLE
                    // A refusal dressed as a success: an error page, or the
                    // consent/captcha interstitial, rather than media.
                    !mediaContentTypeOk(response.header("Content-Type"), expectVideo) -> Probe.REFUSED
                    // Headers can arrive long before a body that never does —
                    // exactly the shaping this whole path exists to sidestep.
                    // Insisting on the bytes is the point: a trickle that
                    // yields its first byte and stalls is a failure too.
                    response.body?.source()?.request(PROBE_READ_BYTES) != true -> Probe.UNREACHABLE
                    else -> Probe.OK
                }
            }
        } catch (e: Exception) {
            logger.w(TAG, "probe failed: ${e.message}")
            Probe.UNREACHABLE
        }
    }

    private fun mediaContentTypeOk(contentType: String?, expectVideo: Boolean): Boolean {
        val type = contentType?.substringBefore(";")?.trim()?.lowercase(Locale.ROOT) ?: return false
        return if (expectVideo) {
            type.startsWith("video/") || type.startsWith("audio/")
        } else {
            type.startsWith("audio/")
        }
    }

    private val REFUSAL_CODES = setOf(403, 404, 410)

    /**
     * The probe's own client: the app's, but on a short leash.
     *
     * [http.client]'s 30-second read timeout is right for a stream being
     * consumed as it arrives and far too patient for a yes/no question —
     * waiting it out is indistinguishable from the stall being tested for.
     * Built from the shared client, so the connection pool and DNS are the
     * same ones the real fetch will use.
     */
    private val prober by lazy {
        http.client.newBuilder()
            .callTimeout(PROBE_TIMEOUT_SECONDS, TimeUnit.SECONDS)
            .build()
    }

    private val PROBE_TIMEOUT_SECONDS = 6L

    /**
     * How much the probe asks for, in one range.
     *
     * Has to match what the real fetch asks for ([ChunkedDataSource] and
     * [AudioCache] both fetch two-megabyte ranges), or a URL that grudges real
     * listening-sized requests — while still serving token ones — sails through
     * the probe and dies on the playback path instead.
     */
    private val PROBE_RANGE_BYTES = 2L * 1024 * 1024

    /** How much of the answer must actually arrive, to catch a stalled body. */
    private val PROBE_READ_BYTES = 16L * 1024

    // ---- Clients stood down -------------------------------------------------

    /**
     * Clients refused a given track, and until when.
     *
     * A refusal is rarely about the track alone — it usually means Google has
     * stopped answering that identity — but it is recorded per track because
     * that is the granularity it can be observed at. Keyed the same way it is
     * looked up, so a stale entry costs one retry rather than a lasting hole.
     */
    private val standDownUntil = ConcurrentHashMap<String, Long>()

    private val STAND_DOWN_MS = 10 * 60 * 1000L

    private fun key(videoId: String, client: PlayerClient) =
        "$videoId|${client.clientName}@${client.clientVersion}"

    private fun standDown(videoId: String, client: PlayerClient) {
        standDownUntil[key(videoId, client)] = SystemClock.elapsedRealtime() + STAND_DOWN_MS
    }

    private fun isStoodDown(videoId: String, client: PlayerClient): Boolean =
        isStoodDown(key(videoId, client)) || isStoodDown(key(client))

    private fun isStoodDown(k: String): Boolean {
        val until = standDownUntil[k] ?: return false
        if (until > SystemClock.elapsedRealtime()) return true
        standDownUntil.remove(k)
        return false
    }

    /**
     * Which tracks each client has been refused since it last served one.
     *
     * [standDownEverywhere] is the right answer for a client that has stopped
     * being served, and reading the refusal is the hard part: Google says no in
     * whatever words it likes, and only some of them are recognisable. So this
     * does not try to read it. A client asked for one track and refused has
     * told us about that track; a client asked for three different tracks and
     * refused all three, without serving anything in between, has told us about
     * itself — whatever the wording. Videos rather than a count because one
     * track can put the same client through this twice (see [resolveForDownload],
     * which walks for AAC and then for anything), and two refusals of the same
     * track are one piece of evidence.
     */
    private val refusalsByClient = ConcurrentHashMap<String, MutableSet<String>>()

    /**
     * How much evidence is enough. Low, because the cost of being wrong is
     * bounded by [STAND_DOWN_MS] and the cost of being slow is paid on every
     * track: three tracks of the walk, then the rest of the ten minutes going
     * straight to what works.
     */
    private val REFUSALS_BEFORE_STANDING_DOWN = 3

    /** A client answered about [videoId], and the answer was no use. */
    private fun refused(videoId: String, client: PlayerClient) {
        val refusedTracks = refusalsByClient.computeIfAbsent(key(client)) {
            ConcurrentHashMap.newKeySet<String>()
        }
        refusedTracks.add(videoId)
        if (refusedTracks.size >= REFUSALS_BEFORE_STANDING_DOWN) {
            // Cleared as it escalates, so that when the stand-down expires the
            // client is owed a fresh [REFUSALS_BEFORE_STANDING_DOWN] tracks
            // rather than being stood down again by the first one.
            refusalsByClient.remove(key(client))
            standDownEverywhere(client)
        }
    }

    /**
     * A client served a track, so what came before it was about those tracks
     * rather than about the client.
     */
    private fun served(client: PlayerClient) {
        refusalsByClient.remove(key(client))
    }

    /**
     * A client refused the session rather than the track — see [playerStream].
     *
     * Shares [standDownUntil] and its expiry with the per-track case, under a
     * key naming no video. The expiry is the whole reason this is safe to do
     * app-wide: Google's decisions here last hours but not forever, so one
     * track every [STAND_DOWN_MS] pays for a full walk and finds out whether
     * the client is being served again, while the rest go straight to what
     * works.
     */
    private fun standDownEverywhere(client: PlayerClient) {
        val k = key(client)
        if (!isStoodDown(k)) {
            logger.d(TAG, "${client.clientName} is refusing this session; standing it down app-wide")
        }
        standDownUntil[k] = SystemClock.elapsedRealtime() + STAND_DOWN_MS
        // The walk starts from whichever client last worked; a client that is
        // now being skipped everywhere must not be that one.
        if (preferred == client) preferred = null
    }

    private fun key(client: PlayerClient) = "*|${client.clientName}@${client.clientVersion}"

    /**
     * A URL that [probe] cleared has been refused while actually playing.
     *
     * Everything above assumes a URL that served bytes once will keep serving
     * them, and mostly that holds. When it doesn't, nothing here would ever
     * find out: [probe] runs before playback and not again, so a client that
     * goes bad mid-session stays [preferred], and [recent] keeps handing back
     * the same dead URL for the rest of its TTL. Every following track then
     * fails the same way, and the app can only be talked out of it by being
     * restarted — which is the one symptom users actually report.
     *
     * So the refusal is fed back: forget the URL, stand the client down for
     * that track, and give up the preference so the next resolve starts from
     * the top of [CLIENTS] rather than from the client that just failed.
     *
     * Called from the playback path — see
     * [SongSources][the playback layer].
     */
    public fun onPlaybackRefused(url: String, responseCode: Int) {
        if (responseCode !in REFUSAL_CODES) return
        // Only googlevideo's URLs say anything about a [PlayerClient]. Anything
        // else — a module's stream URL, a downloaded file — carries no `c`
        // parameter, and [PlayerClient.forStreamUrl] answers IOS for a URL it
        // can't read rather than nothing. So without this, a Tidal URL
        // answering 404 stands down the client that mints most of YouTube's,
        // and the next YouTube track pays for a failure on a different server.
        if (url.toHttpUrlOrNull()?.host?.endsWith("googlevideo.com") != true) return
        // A URL InnerTubeX minted is its refusal, not one of [CLIENTS]': it
        // excludes that client variant, and the next track starts on our walk.
        innerTubeX?.onRefused(url)?.let { videoId ->
            recent.remove(videoId)
            if (engine == Engine.INNERTUBEX) {
                engine = Engine.OWN
                switchedAt = SystemClock.elapsedRealtime()
            }
            return
        }
        val client = PlayerClient.forStreamUrl(url)
        // Keyed by videoId, and the fetch only knows the googlevideo URL it was
        // handed; the map is a latency cache of a few dozen entries, so finding
        // the way back costs nothing worth measuring.
        recent.entries.firstOrNull { it.value.url == url }?.key?.let { videoId ->
            recent.remove(videoId)
            standDown(videoId, client)
        }
        // Independent of that lookup on purpose: standing down the preference
        // is what breaks the loop, and it must still happen if the URL has
        // already aged out of the cache.
        if (preferred == client) {
            logger.w(TAG, "${client.clientName} refused a URL it had already served; standing it down")
            preferred = null
        }
    }

    // ---- Failsafe -----------------------------------------------------------

    /**
     * NewPipe's full extractor, kept for the case where every player client has
     * been turned away — it re-derives everything itself and is updated
     * upstream when YouTube changes, so it works when nothing else does.
     *
     * Last rather than first because of what it costs: it scrapes the watch
     * page, which is the request Google shapes hardest, and a shaped response
     * can hold this call open for the better part of a minute. Worth waiting
     * out when the alternative is silence; not worth paying for every track.
     *
     * Driven through [StreamExtractor][org.schabi.newpipe.extractor.stream.StreamExtractor]
     * directly rather than through `StreamInfo.getInfo`, which is the obvious
     * call and the expensive one. `getInfo` assembles everything a video page
     * has — it drives forty-odd extractor methods, among them `getVideoStreams`
     * and `getVideoOnlyStreams`, and YouTube answers those with twenty to
     * thirty formats whose `n` parameter each has to be transformed by running
     * YouTube's player JavaScript. This app then discards every one of them and
     * keeps the audio. Fetching the page and asking only for [audioStreams]
     * pays that transform four or five times instead: measured on-device at
     * 49.8s against 2.3s for the same track over the same connection.
     */
    private suspend fun newPipeStream(
        videoId: String,
        select: (List<Pair<Int, AudioStream>>) -> AudioStream?,
    ): Stream {
        var failure: Exception? = null
        repeat(EXTRACTION_ATTEMPTS) { attempt ->
            if (attempt > 0) delay(EXTRACTION_RETRY_MS * attempt)
            try {
                return extractStream(videoId, select)
            } catch (e: CancellationException) {
                throw e
            } catch (e: LinkageError) {
                // Not a failed extraction — a method or class the extractor was
                // compiled against that this OS version does not have, which is
                // the same answer every time and so is not worth the remaining
                // attempts. It reaches here as an Error rather than an Exception,
                // and an Error let past this point does not fail the track: it
                // unwinds through ExoPlayer's loader thread, where nothing is
                // catching it, and takes the process with it. That is what a
                // NoSuchMethodError out of NewPipe's URL codec did on every
                // Android below 13 — see the note in the vendored
                // `org.schabi.newpipe.extractor.utils.Utils`. Reported as an
                // Exception so the layers above treat it as the load failure it
                // is, with the type name kept because the message alone ("No
                // static method ...") reads like nothing.
                throw IOException("Extractor cannot run on this device: $e", e)
            } catch (e: Exception) {
                // A verdict about the content, not about this minute. There was
                // no classification here at all, so the most expensive retry in
                // the app was spent on the one class of failure that cannot
                // benefit from it: an age-restricted track threw
                // AgeRestrictedContentException, which extends
                // ContentNotAvailableException extends ParsingException extends
                // Exception, landed in this clause, and was granted all three
                // attempts with 1s and 2s backoffs — each one re-fetching the
                // watch page and holding [extractionGate] against every other
                // resolve in the process while it did. Three identical refusals
                // per walk, and the walk itself repeated. Named and rethrown on
                // the first one instead.
                permanentReason(e)?.let { reason ->
                    logger.w(TAG, "extraction will not succeed for $videoId: $reason")
                    throw e
                }
                // Worth another go rather than worth giving up on: the common
                // failure here is a shaped or cut-off watch page, which is a
                // fact about this minute rather than about the track, and this
                // is the last thing standing between the listener and silence.
                logger.w(
                    TAG,
                    "extraction attempt ${attempt + 1} of $EXTRACTION_ATTEMPTS failed for $videoId: ${e.message}",
                )
                failure = e
            }
        }
        throw failure ?: IllegalStateException("Track unavailable: no audio streams")
    }

    /**
     * Why [e] means "never", or null if it only means "not just now".
     *
     * The distinction is the difference between one failed track and a request
     * storm, and it is not available from the exception hierarchy: NewPipe files
     * a takedown, a region block and a truncated watch page under the same
     * [ParsingException] ancestry, so a `catch (e: Exception)` treats "this
     * video does not exist" exactly like "the page arrived cut in half". Every
     * retry in this app sat downstream of that conflation.
     *
     * Kept as a message rather than a boolean because the message is what the
     * listener eventually sees, and "This video is age-restricted" is a
     * different thing to be told than `ERROR_CODE_IO_UNSPECIFIED`.
     */
    private fun permanentReason(e: Throwable): String? = when (e) {
        is PermanentlyUnplayableException -> e.message ?: "This track cannot be played"
        // The whole reason this function exists — see [newPipeStream].
        is AgeRestrictedContentException ->
            if (innertube.cookie == null) {
                "This track is age-restricted. Sign in to YouTube to play it."
            } else {
                "YouTube will not serve this age-restricted track to this app."
            }
        is GeographicRestrictionException -> "This track isn't available in your country"
        is UnsupportedContentInCountryException -> "This track isn't available in your country"
        is PaidContentException -> "This track is paid content"
        is YoutubeMusicPremiumContentException -> "This track needs YouTube Music Premium"
        is PrivateContentException -> "This track is private"
        is AccountTerminatedException -> "The channel behind this track was terminated"
        is SoundCloudGoPlusContentException -> "This track needs SoundCloud Go+"
        is Innertube.UnplayableException ->
            when {
                // An age gate is only permanent once the session that could get
                // past it has been tried and refused. Signed out it is a
                // sentence with an action attached, and [resolve] must not cache
                // it in a way that survives the listener taking that action —
                // hence [onSessionChanged].
                e.isAgeGate ->
                    if (innertube.cookie == null) {
                        "This track is age-restricted. Sign in to YouTube to play it."
                    } else {
                        null
                    }
                e.isPermanent -> e.message
                else -> null
            }
        // ExoPlayer and the coroutine machinery both wrap freely, and the
        // classification has to survive being wrapped or it never fires: the
        // failure that reaches [resolveUncached] arrives as whatever the last
        // layer chose to throw it as.
        else -> e.cause?.takeIf { it !== e }?.let(::permanentReason)
    }

    /** How many times the watch page is worth asking for before giving up. */
    private val EXTRACTION_ATTEMPTS = 3

    /** Multiplied by the attempt number, so the wait grows if the first retry doesn't take. */
    private val EXTRACTION_RETRY_MS = 1000L

    /**
     * One extraction at a time, across the whole app.
     *
     * Extraction is not the network-bound step it looks like. Fetching the
     * watch page is the small part; the expensive part is running YouTube's
     * player JavaScript through Rhino to transform each format's `n`
     * parameter, which is CPU work on a phone against static state NewPipe
     * shares process-wide. Run concurrently it does not share out, it
     * collapses — measured on-device at 1.8s alone, 16.2s with two in flight
     * (both finishing within 35ms of each other, which is the tell), and 30.3s
     * with three. Read-ahead is what puts three or four in flight: the track
     * being waited on plus [AudioCache][the playback cache]'s
     * queue warm-up, every one of them an extraction now that no player client
     * is being served.
     *
     * So they are queued rather than raced. Serialised, three cost about two
     * seconds each in turn instead of thirty seconds each at once, and the one
     * a listener is actually waiting on is behind at most one other — see
     * `QUEUE_LOOKAHEAD`, kept at one for exactly this reason. The bound on how
     * long a single holder can keep the gate is [EXTRACTOR_TIMEOUT_SECONDS].
     */
    private val extractionGate = Mutex()

    private suspend fun extractStream(
        videoId: String,
        select: (List<Pair<Int, AudioStream>>) -> AudioStream?,
    ): Stream = extractionGate.withLock {
        withContext(Dispatchers.IO) {
            val waited = SystemClock.elapsedRealtime()
            val extractor = ServiceList.YouTube.getStreamExtractor(
                "https://www.youtube.com/watch?v=$videoId",
            )
            extractor.fetchPage()
            val candidates = extractor.audioStreams
                // Progressive only — DASH/HLS entries carry a manifest, not a URL.
                .filter {
                    !it.content.isNullOrBlank() &&
                        it.deliveryMethod == DeliveryMethod.PROGRESSIVE_HTTP
                }
            val stream = select(candidates.map { it.averageBitrate to it })
                ?: error("Track unavailable: no audio streams")
            logger.d(
                TAG,
                "NewPipe picked ${stream.format?.name} @ ${stream.averageBitrate}kbps " +
                    "(extraction held the gate ${SystemClock.elapsedRealtime() - waited}ms)",
            )
            // stream.content is already playable, not raw: YoutubeStreamExtractor
            // resolves the signature cipher and the `n` parameter itself while
            // building audioStreams, through the same YoutubeJavaScriptPlayerManager
            // this file also calls directly. Running it through deobfuscate() again
            // was a second, redundant trip through that same machinery on every
            // fallback — real latency (and a second chance to hit whatever's
            // currently failing it) spent solving something already solved.
            Stream(
                url = stream.content,
                kbps = stream.bitrate,
                mimeType = stream.mime,
            )
        }
    }

    /** Muxed NewPipe fallback for video: progressive `videoStreams` only, height-ranked. */
    private suspend fun newPipeVideoStream(videoId: String, maxHeightPx: Int): Stream {
        var failure: Exception? = null
        repeat(EXTRACTION_ATTEMPTS) { attempt ->
            if (attempt > 0) delay(EXTRACTION_RETRY_MS * attempt)
            try {
                return extractVideoStream(videoId, maxHeightPx)
            } catch (e: CancellationException) {
                throw e
            } catch (e: LinkageError) {
                throw IOException("Extractor cannot run on this device: $e", e)
            } catch (e: Exception) {
                permanentReason(e)?.let { reason ->
                    logger.w(TAG, "video extraction will not succeed for $videoId: $reason")
                    throw e
                }
                logger.w(
                    TAG,
                    "video extraction attempt ${attempt + 1} of $EXTRACTION_ATTEMPTS failed for $videoId: ${e.message}",
                )
                failure = e
            }
        }
        throw failure ?: IllegalStateException("Track unavailable: no video streams")
    }

    private suspend fun extractVideoStream(videoId: String, maxHeightPx: Int): Stream = extractionGate.withLock {
        withContext(Dispatchers.IO) {
            val waited = SystemClock.elapsedRealtime()
            val extractor = ServiceList.YouTube.getStreamExtractor(
                "https://www.youtube.com/watch?v=$videoId",
            )
            extractor.fetchPage()
            // Muxed only: video-only entries need a separate audio track.
            val candidates = extractor.videoStreams
                .filter {
                    !it.content.isNullOrBlank() &&
                        it.deliveryMethod == DeliveryMethod.PROGRESSIVE_HTTP &&
                        !it.isVideoOnly
                }
            val ranked = candidates.sortedWith(
                compareByDescending<org.schabi.newpipe.extractor.stream.VideoStream> { it.height }
                    .thenByDescending { it.bitrate },
            )
            val within = if (maxHeightPx > 0) ranked.filter { it.height <= maxHeightPx } else ranked
            val stream = (within.firstOrNull() ?: ranked.firstOrNull())
                ?: error("Track unavailable: no video streams")
            logger.d(
                TAG,
                "NewPipe picked video ${stream.format?.name} @ ${stream.height}p ${stream.bitrate}kbps " +
                    "(extraction held the gate ${SystemClock.elapsedRealtime() - waited}ms)",
            )
            Stream(
                url = stream.content,
                kbps = stream.bitrate,
                mimeType = stream.format?.mimeType.orEmpty(),
                heightPx = stream.height.takeIf { it > 0 },
                widthPx = stream.width.takeIf { it > 0 },
                fps = stream.fps.takeIf { it > 0 },
                codec = stream.codec,
            )
        }
    }

    /**
     * The container, which is all NewPipe's mime type reports.
     *
     * `MediaFormat.WEBMA_OPUS` — what YouTube's Opus arrives as — carries the
     * mime type `audio/webm`, identical to the Vorbis-in-WebM entry beside it.
     * Accurate about the bytes, and useless for telling the codec apart, which
     * is what [isM4a] is asked of the format for instead.
     */
    private val AudioStream.mime: String get() = format?.mimeType.orEmpty()

    /**
     * Whether these bytes are AAC in MP4, asked of the format rather than its
     * name.
     *
     * The name would in fact do here — `MediaFormat.M4A` reports `audio/mp4`,
     * the same thing the player endpoint calls it — but the enum is what
     * actually carries the answer, and the sibling case is a standing warning
     * against reading these mime types as codecs: the format that means Opus
     * says `audio/webm`, so a download demanding Opus by name concluded the
     * track hadn't any and fell through, while playback took the very same
     * stream and played it as Opus.
     */
    private val AudioStream.isM4a: Boolean
        get() = format == MediaFormat.M4A

    private val AudioStream.isWebmOpus: Boolean
        get() = format == MediaFormat.WEBMA_OPUS

    // ---- Cache --------------------------------------------------------------

    /**
     * How many bytes the whole track is, or null if the URL doesn't say.
     *
     * Every progressive googlevideo URL carries the figure as `clen`. It is
     * worth reading from there because the alternative is an HTTP request that
     * reaches the end of the resource: a bounded range never reveals the total,
     * so read-ahead would have no way to know when it was finished. Resolving
     * is memoised, so asking costs nothing beyond the first time.
     */
    public suspend fun contentLength(videoId: String): Long? =
        resolveStream(videoId).url.toHttpUrlOrNull()?.queryParameter("clen")?.toLongOrNull()

    /** Expiry (epoch ms) from a minted URL's `expire` parameter, when it states one. */
    public fun urlExpiresAtMs(url: String): Long? =
        url.toHttpUrlOrNull()?.queryParameter("expire")?.toLongOrNull()?.let { it * 1_000 }

    /** Total bytes a minted URL states (`clen`), without resolving. */
    public fun urlContentLength(url: String): Long? =
        url.toHttpUrlOrNull()?.queryParameter("clen")?.toLongOrNull()

    private class Resolved(val url: String, val at: Long)

    /**
     * Stream URLs already resolved, by videoId — and, since [resolve] only ever
     * stores one that has served bytes, already known good rather than merely
     * recent.
     *
     * Google issues them with several hours of validity, so the ceiling here is
     * chosen for a different reason: a URL is tied to the playback session that
     * minted it, and holding one indefinitely means a stale entry survives long
     * enough to fail a play. Twenty minutes covers a track and the seeking
     * around it while staying well inside the window where the URL is good.
     */
    private val recent = ConcurrentHashMap<String, Resolved>()

    private val URL_TTL_MS = 20 * 60 * 1000L

    /** Enough for the queue in hand; this is a latency cache, not a store. */
    private val MAX_REMEMBERED = 32

    /** See [resolveForDownload]: one walk to burn a stale visitor id, one to use its replacement. */
    private val DOWNLOAD_ATTEMPTS = 2

    private val ENGINE_RETRY_MS = 10 * 60 * 1000L

    /** Client variants InnerTubeX may try per track before the other engine is asked. */
    private val INNERTUBEX_ATTEMPTS = 3

    /** A cold InnerTubeX start (player solve plus BotGuard) runs to several seconds. */
    private val INNERTUBEX_TIMEOUT_MS = 15_000L

    /** Long enough for a freshly minted visitor id to be worth anything, short enough not to be felt. */
    private val DOWNLOAD_RETRY_MS = 500L

    private fun remember(videoId: String, url: String) {
        if (recent.size >= MAX_REMEMBERED) {
            val cutoff = SystemClock.elapsedRealtime() - URL_TTL_MS
            recent.entries.removeAll { it.value.at < cutoff }
            if (recent.size >= MAX_REMEMBERED) recent.clear()
        }
        recent[videoId] = Resolved(url, SystemClock.elapsedRealtime())
    }

    public companion object {
        /**
         * A fully wired resolver: InnerTubeX (+ PoToken WebView) assembled from
         * [context] when one is given, omitted when this is a JVM/desktop host
         * without a WebView.
         *
         * This is the assembly the guide shows by hand; the factory makes the
         * InnerTubeX/PoToken path impossible to silently lose. The caller still
         * owns the [Innertube] instance (cookie, region, channel selection) and
         * the call to `init()` is made here.
         */
        public fun create(
            http: Http,
            innertube: Innertube,
            context: android.content.Context? = null,
            logger: SourceLogger = SourceLogger.None,
            debugEnabled: Boolean = false,
            audioQualityCeiling: () -> Int = { 0 },
            onStreamPicked: ((String, Int) -> Unit)? = null,
            onEngine: ((String) -> Unit)? = null,
            upgraded: UpgradedTracks = UpgradedTracks(),
            loudnessStore: LoudnessStore = LoudnessStore.None,
            signatureSolver: SignatureSolver = SignatureSolver(logger),
        ): StreamResolver {
            val innerTubeX = context?.let { ctx ->
                val app = ctx.applicationContext
                InnerTubeXResolver(
                    http = http,
                    innertube = innertube,
                    logger = logger,
                    debugEnabled = debugEnabled,
                    prefs = app.getSharedPreferences("innertubex_player_config", android.content.Context.MODE_PRIVATE),
                    poTokens = com.grayguava.sourcegato.youtube.potoken.PoTokenGenerator(
                        app, logger, http.client, debugEnabled,
                    ),
                    playerDir = java.io.File(app.filesDir, "innertubex_players").apply { mkdirs() },
                ).apply { init() }
            }
            return StreamResolver(
                http = http,
                innertube = innertube,
                innerTubeX = innerTubeX,
                logger = logger,
                debugEnabled = debugEnabled,
                audioQualityCeiling = audioQualityCeiling,
                onStreamPicked = onStreamPicked,
                onEngine = onEngine,
                signatureSolver = signatureSolver,
                upgraded = upgraded,
                loudnessStore = loudnessStore,
                formatRanking = FormatRanking(loudnessStore, signatureSolverBroken = { signatureSolver.broken }),
            )
        }
    }
}
