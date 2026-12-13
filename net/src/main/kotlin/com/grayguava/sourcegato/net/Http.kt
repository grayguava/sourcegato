package com.grayguava.sourcegato.net

import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request

/**
 * The one HTTP client sourcegato speaks through. It wraps the host app's own
 * [OkHttpClient] — injected, never a second pool — so DNS, connection pooling
 * and any app interceptors apply to source requests exactly as to the app's.
 */
public class Http(public val client: OkHttpClient) {

    /**
     * A GET whose answer is read as text, bounded so an endless or enormous
     * body cannot use up memory. Throws when the request fails.
     *
     * The body is read to its end, however short it is: asking the reader for
     * exactly `limit` bytes throws when the answer is smaller than that.
     *
     * Suspends: the call happens off the caller's thread, so it can be asked
     * for from the main one.
     */
    public suspend fun text(url: String, headers: Map<String, String> = emptyMap(), limit: Long = 1_048_576): String =
        withContext(Dispatchers.IO) {
            val request = Request.Builder().url(url).apply { headers.forEach { (k, v) -> header(k, v) } }.build()
            client.newCall(request).execute().use { response ->
                if (!response.isSuccessful) throw IOException("HTTP ${response.code} for $url")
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
                answer.toByteArray().toString(Charsets.UTF_8)
            }
        }
}
