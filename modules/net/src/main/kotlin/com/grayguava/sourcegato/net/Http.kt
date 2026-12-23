package com.grayguava.sourcegato.net

import java.io.IOException
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response

/**
 * The one HTTP client sourcegato speaks through. It wraps the host app's own
 * [OkHttpClient] — injected, never a second pool — so DNS, connection pooling
 * and any app interceptors apply to source requests exactly as to the app's.
 *
 * Some catalogues allow only a polite request rate: musicbrainz.org at most
 * one request start a second, itunes.apple.com one every 3.1 seconds. Those
 * waits live here, per host, so every caller sharing this instance — bundled
 * providers and the host's own lookups alike — is covered by one timer. The
 * wait holds only a clock lock, never the request itself: spaced requests
 * still run in parallel. All other hosts are never spaced.
 *
 * Failures are typed: a non-success status throws [HttpException] carrying
 * the status code and any `Retry-After`, so callers can tell rate-limited
 * from gone.
 *
 * [maxAttempts] bounds plain-GET retries for transient statuses (429/503):
 * the retry goes through the spacing turn again and waits the server's
 * `Retry-After` (capped at [MAX_RETRY_AFTER_MS]) when it sends one. Default
 * 2 (one retry); these are idempotent GETs, so the absorption is safe by
 * default. Set 1 for the historical one-shot behavior.
 *
 * Concurrent identical GETs (same url + headers + limit) coalesce onto one
 * fetch: the second caller awaits the first's result instead of issuing a
 * duplicate knock. This only collapses work within one shared [Http]
 * instance — which is the documented sharing pattern for multi-surface
 * consumers.
 */
public class Http(
    public val client: OkHttpClient,
    private val spacingMs: Map<String, Long> = DEFAULT_SPACING_MS,
    private val maxAttempts: Int = 2,
) {

    private class HostClock {
        val lock = Mutex()
        var lastStartMs = 0L
    }

    private val clocks = HashMap<String, HostClock>()

    /** In-flight fetches by coalescing key; completed entries are removed at once. */
    private val inFlight = ConcurrentHashMap<String, CompletableDeferred<ByteArray>>()

    /**
     * A GET whose answer is read as text, bounded so an endless or enormous
     * body cannot use up memory. Throws [IOException] when the request fails
     * (a non-success status throws [HttpException]).
     *
     * The body is read to its end, however short it is: asking the reader for
     * exactly `limit` bytes throws when the answer is smaller than that.
     *
     * Concurrent identical GETs (same url + headers + limit) coalesce onto
     * one fetch; the second caller awaits the first's result, failure
     * included. This is in-flight only: a later identical GET re-fetches.
     *
     * Suspends: the call happens off the caller's thread, so it can be asked
     * for from the main one.
     */
    public suspend fun text(url: String, headers: Map<String, String> = emptyMap(), limit: Long = 1_048_576): String =
        bytes(url, headers, limit).toString(Charsets.UTF_8)

    /**
     * A GET whose answer is read as bytes, with the same bounds, spacing,
     * retry and coalescing as [text] (and coalescing with it: a text and a
     * bytes call for the same URL/headers/limit share one fetch). For
     * binary payloads such as cover images. Throws [IOException] when the
     * request fails (a non-success status throws [HttpException]).
     */
    public suspend fun bytes(url: String, headers: Map<String, String> = emptyMap(), limit: Long = 1_048_576): ByteArray {
        val key = url + "\n" + headers.entries.sortedBy { it.key }.joinToString("\n") { "${it.key}\t${it.value}" } + "\n$limit"
        inFlight[key]?.let { return it.await() }
        val mine = CompletableDeferred<ByteArray>()
        val existing = inFlight.putIfAbsent(key, mine)
        if (existing != null) return existing.await()
        try {
            val body = fetchWithRetry(url, headers, limit)
            mine.complete(body)
            return body
        } catch (e: Throwable) {
            mine.completeExceptionally(e)
            throw e
        } finally {
            inFlight.remove(key, mine)
        }
    }

    private suspend fun fetchWithRetry(url: String, headers: Map<String, String>, limit: Long): ByteArray {
        val request = Request.Builder().url(url).apply { headers.forEach { (k, v) -> header(k, v) } }.build()
        var attempt = 0
        while (true) {
            attempt++
            awaitTurn(request.url.host)
            try {
                return withContext(Dispatchers.IO) { fetchOnce(request, url, limit) }
            } catch (e: HttpException) {
                if (attempt >= maxAttempts || e.code !in RETRYABLE_CODES) throw e
                val waitMs = (e.retryAfterMs ?: DEFAULT_RETRY_WAIT_MS).coerceIn(0L, MAX_RETRY_AFTER_MS)
                if (waitMs > 0) delay(waitMs)
            } catch (e: CancellationException) {
                throw e
            }
        }
    }

    private fun fetchOnce(request: Request, url: String, limit: Long): ByteArray =
        client.newCall(request).execute().use { response ->
            if (!response.isSuccessful) throw httpException(url, response)
            val stream = response.body.byteStream()
            val answer = java.io.ByteArrayOutputStream()
            val buffer = ByteArray(16 * 1024)
            var read = 0L
            while (true) {
                val count = stream.read(buffer)
                if (count < 0) break
                read += count
                if (read > limit) throw IOException("The answer from $url is too large")
                answer.write(buffer, 0, count)
            }
            answer.toByteArray()
        }

    /**
     * Waits until [host] may be knocked again, then stamps the knock. The
     * stamp is taken just before executing, failed requests included (the
     * server saw them); a caller cancelled while waiting stamps nothing.
     * Hosts without a spacing rule never wait.
     */
    private suspend fun awaitTurn(host: String) {
        val spacing = spacingMs[host] ?: return
        val clock = synchronized(clocks) { clocks.getOrPut(host) { HostClock() } }
        clock.lock.withLock {
            while (true) {
                val now = System.nanoTime() / 1_000_000
                val wait = spacing - (now - clock.lastStartMs)
                if (clock.lastStartMs == 0L || wait <= 0) break
                delay(wait + 1)
            }
            clock.lastStartMs = System.nanoTime() / 1_000_000
        }
    }

    private fun httpException(url: String, response: Response): HttpException = HttpException(
        code = response.code,
        url = url,
        retryAfterMs = parseRetryAfter(response.header("Retry-After")),
    )

    private fun parseRetryAfter(value: String?): Long? {
        val text = value?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        text.toLongOrNull()?.let { return it.coerceAtLeast(0) * 1_000 }
        val whenMs = runCatching { ZonedDateTime.parse(text, DateTimeFormatter.RFC_1123_DATE_TIME) }.getOrNull()
            ?.toInstant()?.toEpochMilli() ?: return null
        return (whenMs - System.currentTimeMillis()).coerceAtLeast(0)
    }

    public companion object {
        /** Polite-rate hosts and their minimum gap between request starts, in ms. */
        public val DEFAULT_SPACING_MS: Map<String, Long> = mapOf(
            "musicbrainz.org" to 1_100L,
            "itunes.apple.com" to 3_100L,
        )

        /** Statuses worth one more knock: rate-limited or the catalogue is busy. */
        public val RETRYABLE_CODES: Set<Int> = setOf(429, 503)

        /** Wait when a retryable answer carries no `Retry-After`. */
        public const val DEFAULT_RETRY_WAIT_MS: Long = 1_000L

        /** Hard cap on any single retry wait, whatever the server asks for. */
        public const val MAX_RETRY_AFTER_MS: Long = 30_000L
    }
}

/**
 * A non-success HTTP answer: the status [code] plus any `Retry-After` the
 * server sent ([retryAfterMs], null when it sent none). Extends [IOException]
 * so existing catches keep working; branch on [code] (429/503 mean retry,
 * 404 means gone) instead of parsing a message.
 */
public class HttpException(
    public val code: Int,
    public val url: String,
    public val retryAfterMs: Long? = null,
) : IOException("HTTP $code for $url")
