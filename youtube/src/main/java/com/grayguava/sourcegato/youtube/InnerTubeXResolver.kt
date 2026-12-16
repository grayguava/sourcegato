package com.grayguava.sourcegato.youtube

import android.content.Context
import android.content.SharedPreferences
import android.os.SystemClock
import androidx.core.content.edit
import com.metrolist.innertubex.InnerTube
import com.metrolist.innertubex.InnerTubeLogLevel
import com.metrolist.innertubex.InnerTubeLogger
import com.metrolist.innertubex.cipher.PlayerConfigRepository
import com.metrolist.innertubex.cipher.RemotePlayerConfigStore
import com.metrolist.innertubex.cipher.YouTubeCipherService
import com.metrolist.innertubex.extraction.AudioQuality
import com.metrolist.innertubex.extraction.ContentHints
import com.metrolist.innertubex.extraction.InnerTubeExtractor
import com.metrolist.innertubex.extraction.PoTokenResult
import com.metrolist.innertubex.extraction.TokenProvider
import com.metrolist.innertubex.extraction.TokenProviderCapabilities
import com.metrolist.innertubex.extraction.YtConfigParserImpl
import com.metrolist.innertubex.extraction.generateClientPlaybackNonce
import com.metrolist.innertubex.extraction.strategy.PoTokenProviderKind
import com.metrolist.innertubex.models.YouTubeLocale
import com.grayguava.sourcegato.api.SourceLogger
import com.grayguava.sourcegato.net.Http
import com.grayguava.sourcegato.youtube.potoken.PoTokenGenerator
import io.ktor.client.HttpClient
import io.ktor.client.engine.okhttp.OkHttp
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.serialization.kotlinx.json.json
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json

/**
 * The second way to a stream: InnerTubeX's client catalog, cipher tiers and
 * BotGuard PoTokens. [StreamResolver] switches between it and its own client
 * walk, starting each track with whichever served the last one.
 *
 * Ported from BitChord's resolver (github.com/kushagrasinghx/BitChord), with
 * the PoToken order corrected; see [PoTokenGenerator].
 */
public class InnerTubeXResolver(
    private val http: Http,
    private val innertube: Innertube,
    private val logger: SourceLogger = SourceLogger.None,
    private val debugEnabled: Boolean = false,
    private val prefs: SharedPreferences? = null,
    private val poTokens: PoTokenGenerator? = null,
    private val playerDir: File? = null,
) {

    private val TAG = "InnerTubeX"

    /** A stream InnerTubeX found, and the identity its media fetch has to wear. */
    public class Extracted(
        public val videoId: String,
        public val url: String,
        public val kbps: Int,
        public val mimeType: String,
        public val loudnessDb: Double?,
        public val clientName: String,
        /** InnerTubeX's catalog id for the exact client variant; what exclusions key on. */
        public val profileId: String,
        public val headers: Map<String, String>,
    )

    private var warmup: Job? = null

    /**
     * Wires the cipher cache (over the injected prefs/player dir) and schedules
     * the cold-cost warm-up. Call once after construction; the host creates the
     * prefs, PoToken generator and player directory and passes them in.
     */
    public fun init() {
        scope.launch {
            cipherService.setPreprocessedPlayerCache(::readPlayer, ::writePlayer)
            warm(WARM_DELAY_MS)
        }
    }

    /**
     * Pays the cold costs before a track needs them: the player config, the
     * signature solver and the BotGuard WebView. Done a little after launch so
     * it stays off the app's own start.
     */
    private fun warm(delayMs: Long) {
        warmup?.cancel()
        warmup = scope.launch {
            delay(delayMs)
            val start = SystemClock.elapsedRealtime()
            runCatching {
                bindSession()
                extractor.prewarm()
            }.onFailure { if (it is CancellationException) throw it }
                .onFailure { logger.w(TAG, "warm-up failed: ${it.message}") }
                .onSuccess { logger.d(TAG, "warmed in ${SystemClock.elapsedRealtime() - start}ms") }
        }
    }

    private suspend fun bindSession() {
        innerTube.cookie = innertube.cookie
        innerTube.visitorData = innertube.ensureVisitorData()
        innerTube.locale = YouTubeLocale(gl = "US", hl = innertube.currentLanguage)
    }

    /** Solved players, kept across launches; only a new YouTube player pays the solve again. */
    private fun readPlayer(key: String): String? =
        playerDir?.let { File(it, key) }?.takeIf { it.isFile }?.readText()

    private fun writePlayer(key: String, value: String?) {
        val dir = playerDir ?: return
        val file = File(dir, key)
        if (value == null) {
            file.delete()
            return
        }
        val tmp = File(dir, "$key.tmp")
        tmp.writeText(value)
        tmp.renameTo(file)
        // Players rotate every few days; only the newest are worth their megabytes.
        dir.listFiles()?.filter { !it.name.endsWith(".tmp") }?.sortedByDescending { it.lastModified() }
            ?.drop(KEPT_PLAYERS)?.forEach { it.delete() }
    }

    private val tokenProvider = object : TokenProvider {
        override val capabilities = TokenProviderCapabilities(
            providers = setOf(PoTokenProviderKind.WEB_BOTGUARD),
            usesWebView = true,
        )

        override suspend fun getPoToken(videoId: String, visitorData: String, cookie: String?): PoTokenResult? =
            poTokens?.getWebClientPoToken(videoId, visitorData)?.let { token ->
                PoTokenResult(
                    playerRequestToken = token.playerRequestPoToken,
                    streamingDataToken = token.streamingDataPoToken,
                    visitorData = visitorData,
                )
            }

        override suspend fun close() {
            poTokens?.close()
        }
    }

    // The app's own OkHttp client underneath, so the stream URL is minted on
    // the same connection setup that will fetch it.
    private val httpClient = HttpClient(OkHttp) {
        engine { preconfigured = http.client }
        install(ContentNegotiation) {
            json(Json { ignoreUnknownKeys = true; explicitNulls = false; encodeDefaults = true })
        }
        install(HttpTimeout) {
            requestTimeoutMillis = 30_000
            connectTimeoutMillis = 15_000
            socketTimeoutMillis = 20_000
        }
        expectSuccess = false
    }

    private val innerTubeXLogger = InnerTubeLogger { event ->
        if (event.level == InnerTubeLogLevel.DEBUG && !debugEnabled) return@InnerTubeLogger
        val details = if (event.details.isEmpty()) "" else event.details.entries.joinToString(prefix = " [", postfix = "]") { "${it.key}=${it.value}" }
        val line = "${event.tag}: ${event.message}$details"
        if (event.level == InnerTubeLogLevel.INFO || event.level == InnerTubeLogLevel.DEBUG) logger.d(TAG, line) else logger.w(TAG, line)
    }

    private companion object {
        const val PLAYER_CONFIG_URL =
            "https://raw.githubusercontent.com/ZemerTeam/zemer-cipher/master/library/src/main/assets/player_configs.json"
    }

    private val repository = object : PlayerConfigRepository {
        override val enabled: Boolean get() = prefs != null
        override val sourceUrl: String = PLAYER_CONFIG_URL
        override val defaultSourceUrl: String = PLAYER_CONFIG_URL
        override var cachedJson: String
            get() = prefs?.getString("json", "").orEmpty()
            set(value) { prefs?.edit { putString("json", value) } }
        override var cachedAtMs: Long
            get() = prefs?.getLong("cached_at_ms", 0L) ?: 0L
            set(value) { prefs?.edit { putLong("cached_at_ms", value) } }
        override var cachedSourceUrl: String
            get() = prefs?.getString("source_url", "").orEmpty()
            set(value) { prefs?.edit { putString("source_url", value) } }
        override var cachedEtag: String
            get() = prefs?.getString("etag", "").orEmpty()
            set(value) { prefs?.edit { putString("etag", value) } }
    }

    private val innerTube = InnerTube(httpClient, logger = innerTubeXLogger)
    private val remoteStore = RemotePlayerConfigStore(httpClient, repository, innerTubeXLogger)
    private val cipherService = YouTubeCipherService(httpClient, remoteStore, innerTubeXLogger)
    private val extractor = InnerTubeExtractor(
        configParser = YtConfigParserImpl(httpClient, innerTube, remoteStore, innerTubeXLogger, cipherService),
        cipherService = cipherService,
        innerTube = innerTube,
        tokenProvider = tokenProvider,
        logger = innerTubeXLogger,
    )

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    /** What each minted URL was, so its fetch can be dressed and its refusal attributed. */
    private val minted = ConcurrentHashMap<String, Extracted>()

    /** Client variants refused a track, by videoId, and until when. */
    private val excluded = ConcurrentHashMap<String, ConcurrentHashMap<String, Long>>()

    /**
     * InnerTubeX picks one format per ask and has no bitrate ceiling of its
     * own: [maxKbps] only chooses between its smallest and best rungs, and
     * [requireM4a] asks for its best AAC.
     *
     * @return a stream, or null when every client it would try is ruled out.
     */
    public suspend fun extract(
        videoId: String,
        maxKbps: Int,
        skipClients: Set<String> = emptySet(),
        requireM4a: Boolean = false,
    ): Extracted? {
        if (prefs == null) return null
        bindSession()
        val stream = extractor.extract(
            videoId = videoId,
            hints = ContentHints().withStreamCapabilities(allowHls = false, allowSabr = false, allowBoundedRange = true),
            excludedClients = excludedFor(videoId) + skipClients,
            audioQuality = when {
                requireM4a -> AudioQuality.MP4
                maxKbps <= LOW_KBPS -> AudioQuality.LOW
                else -> AudioQuality.AUTO
            },
            clientPlaybackNonce = generateClientPlaybackNonce(),
        ) ?: return null
        check(stream.sabrBootstrap == null) { "SABR is not supported by this player" }
        val mime = stream.mimeType.orEmpty()
        val extracted = Extracted(
            videoId = videoId,
            url = stream.audioUrl,
            kbps = (stream.bitrate ?: 0) / 1000,
            mimeType = if (stream.codecs.isNullOrBlank()) mime else "$mime; codecs=\"${stream.codecs}\"",
            loudnessDb = stream.loudnessDb,
            clientName = stream.clientName,
            profileId = stream.profileId,
            headers = stream.headers,
        )
        if (minted.size >= MAX_REMEMBERED) minted.clear()
        minted[extracted.url] = extracted
        return extracted
    }

    /** Headers the media fetch for [url] must carry, when InnerTubeX minted it. */
    public fun headersFor(url: String): Map<String, String>? = minted[url]?.headers

    /**
     * Records that googlevideo refused [url].
     *
     * @return the videoId it was minted for, or null when InnerTubeX did not mint it.
     */
    public fun onRefused(url: String): String? {
        val refused = minted.remove(url) ?: return null
        exclude(refused.videoId, refused.profileId)
        // A refused ciphered URL can mean the remote cipher config is stale; it has its own cooldown.
        scope.launch { runCatching { cipherService.refreshAfterStreamRejection() } }
        return refused.videoId
    }

    public fun exclude(videoId: String, profileId: String) {
        logger.w(TAG, "$profileId refused $videoId; skipping it for this track")
        excluded.getOrPut(videoId) { ConcurrentHashMap() }[profileId] = SystemClock.elapsedRealtime() + EXCLUDE_MS
    }

    public fun onSessionChanged() {
        excluded.clear()
        minted.clear()
        // A new cookie or visitor means a new player config and PoToken binding.
        if (prefs != null) warm(0)
    }

    private fun excludedFor(videoId: String): Set<String> {
        val entries = excluded[videoId] ?: return emptySet()
        val now = SystemClock.elapsedRealtime()
        entries.entries.removeAll { it.value <= now }
        return entries.keys.toSet()
    }

    private val LOW_KBPS = 64
    private val EXCLUDE_MS = 10 * 60 * 1000L
    private val MAX_REMEMBERED = 64
    private val WARM_DELAY_MS = 2_000L
    private val KEPT_PLAYERS = 3
}
