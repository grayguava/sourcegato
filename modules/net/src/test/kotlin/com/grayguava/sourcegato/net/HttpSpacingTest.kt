package com.grayguava.sourcegato.net

import java.util.Collections
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.runBlocking
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertTrue
import org.junit.Test

class HttpSpacingTest {

    /** Records each request start (nanoTime) per host; answers offline. */
    private class Recorder : okhttp3.Interceptor {
        val starts = Collections.synchronizedList(mutableListOf<Pair<String, Long>>())

        override fun intercept(chain: okhttp3.Interceptor.Chain): Response {
            val request: Request = chain.request()
            starts += request.url.host to System.nanoTime()
            return Response.Builder()
                .request(request)
                .protocol(Protocol.HTTP_1_1)
                .code(200)
                .message("OK")
                .body("ok".toResponseBody("text/plain".toMediaType()))
                .build()
        }
    }

    private fun httpWith(recorder: Recorder) = Http(OkHttpClient.Builder().addInterceptor(recorder).build())

    @Test
    fun catalogueHostStartsAreSpaced() = runBlocking {
        val recorder = Recorder()
        val http = httpWith(recorder)
        // Distinct URLs: identical concurrent GETs coalesce onto one fetch,
        // which would mask the spacing this test proves.
        val answers = listOf(
            "https://musicbrainz.org/ws/2/recording/?x=1",
            "https://musicbrainz.org/ws/2/recording/?x=2",
        ).map { async(Dispatchers.Default) { http.text(it) } }.awaitAll()
        assertTrue(answers.all { it == "ok" })
        val times = recorder.starts.filter { it.first == "musicbrainz.org" }.map { it.second }.sorted()
        assertTrue("expected 2 starts, got $times", times.size == 2)
        val gapMs = (times[1] - times[0]) / 1_000_000
        assertTrue("starts ${gapMs}ms apart, want >= 1100ms", gapMs >= 1_100)
    }

    @Test
    fun nonSuccessAnswersThrowTypedHttpException() = runBlocking {
        val failing = object : okhttp3.Interceptor {
            override fun intercept(chain: okhttp3.Interceptor.Chain): Response {
                val request: Request = chain.request()
                return Response.Builder()
                    .request(request)
                    .protocol(Protocol.HTTP_1_1)
                    .code(503)
                    .message("Service Unavailable")
                    .header("Retry-After", "7")
                    .body("busy".toResponseBody("text/plain".toMediaType()))
                    .build()
            }
        }
        val http = Http(OkHttpClient.Builder().addInterceptor(failing).build())
        val error = try {
            http.text("https://musicbrainz.org/ws/2/recording/")
            null
        } catch (e: HttpException) {
            e
        }
        assertTrue("expected HttpException, got $error", error != null)
        assertTrue("code ${error!!.code}, want 503", error.code == 503)
        assertTrue("retry-after ${error.retryAfterMs}ms, want 7000ms", error.retryAfterMs == 7_000L)
    }

    @Test
    fun transientStatusIsRetriedOnceWhenConfigured() = runBlocking {
        var calls = 0
        val flaky = object : okhttp3.Interceptor {
            override fun intercept(chain: okhttp3.Interceptor.Chain): Response {
                val request: Request = chain.request()
                calls++
                val ok = calls > 1
                return Response.Builder()
                    .request(request)
                    .protocol(Protocol.HTTP_1_1)
                    .code(if (ok) 200 else 503)
                    .message(if (ok) "OK" else "Service Unavailable")
                    .header("Retry-After", "0")
                    .body((if (ok) "ok" else "busy").toResponseBody("text/plain".toMediaType()))
                    .build()
            }
        }
        val http = Http(OkHttpClient.Builder().addInterceptor(flaky).build(), maxAttempts = 2)
        val answer = http.text("https://musicbrainz.org/ws/2/recording/")
        assertTrue("answer $answer after $calls calls, want ok after 2", answer == "ok" && calls == 2)
    }

    @Test
    fun otherHostsAreNotSpaced() = runBlocking {
        val recorder = Recorder()
        val http = httpWith(recorder)
        val began = System.nanoTime()
        // Distinct URLs: identical concurrent GETs coalesce (see below).
        listOf("https://example.com/a", "https://example.com/b")
            .map { async(Dispatchers.Default) { http.text(it) } }.awaitAll()
        val totalMs = (System.nanoTime() - began) / 1_000_000
        assertTrue("expected 2 starts, got ${recorder.starts}", recorder.starts.size == 2)
        assertTrue("two unspaced calls took ${totalMs}ms, want < 1100ms", totalMs < 1_100)
    }

    @Test
    fun identicalConcurrentGetsCoalesce() = runBlocking {
        var calls = 0
        val slow = object : okhttp3.Interceptor {
            override fun intercept(chain: okhttp3.Interceptor.Chain): Response {
                val request: Request = chain.request()
                calls++
                Thread.sleep(150)
                return Response.Builder()
                    .request(request)
                    .protocol(Protocol.HTTP_1_1)
                    .code(200)
                    .message("OK")
                    .body("ok".toResponseBody("text/plain".toMediaType()))
                    .build()
            }
        }
        val http = Http(OkHttpClient.Builder().addInterceptor(slow).build())
        val url = "https://example.com/same"
        val answers = (1..3).map { async(Dispatchers.Default) { http.text(url) } }.awaitAll()
        assertTrue("answers $answers after $calls calls, want 3x ok after 1", answers.all { it == "ok" } && calls == 1)
    }

    @Test
    fun bytesReturnsRawBodyUndecoded() = runBlocking {
        val payload = byteArrayOf(0xFF.toByte(), 0x00, 0x01, 0x02, 0x80.toByte())
        val binary = object : okhttp3.Interceptor {
            override fun intercept(chain: okhttp3.Interceptor.Chain): Response {
                val request: Request = chain.request()
                return Response.Builder()
                    .request(request)
                    .protocol(Protocol.HTTP_1_1)
                    .code(200)
                    .message("OK")
                    .body(payload.toResponseBody("application/octet-stream".toMediaType()))
                    .build()
            }
        }
        val http = Http(OkHttpClient.Builder().addInterceptor(binary).build())
        val bytes = http.bytes("https://example.com/cover.jpg")
        assertTrue("bytes content differs", payload.contentEquals(bytes))
    }

    @Test
    fun bytesEnforcesLimit() = runBlocking {
        val big = object : okhttp3.Interceptor {
            override fun intercept(chain: okhttp3.Interceptor.Chain): Response {
                val request: Request = chain.request()
                return Response.Builder()
                    .request(request)
                    .protocol(Protocol.HTTP_1_1)
                    .code(200)
                    .message("OK")
                    .body("0123456789".toResponseBody("text/plain".toMediaType()))
                    .build()
            }
        }
        val http = Http(OkHttpClient.Builder().addInterceptor(big).build())
        val error = try {
            http.bytes("https://example.com/big", limit = 4)
            null
        } catch (e: java.io.IOException) {
            e
        }
        assertTrue("expected IOException, got $error", error != null)
        assertTrue("message: ${error?.message}", error?.message?.contains("too large") == true)
    }

    @Test
    fun textAndBytesCoalesceOntoOneFetch() = runBlocking {
        var calls = 0
        val slow = object : okhttp3.Interceptor {
            override fun intercept(chain: okhttp3.Interceptor.Chain): Response {
                val request: Request = chain.request()
                calls++
                Thread.sleep(150)
                return Response.Builder()
                    .request(request)
                    .protocol(Protocol.HTTP_1_1)
                    .code(200)
                    .message("OK")
                    .body("ok".toResponseBody("text/plain".toMediaType()))
                    .build()
            }
        }
        val http = Http(OkHttpClient.Builder().addInterceptor(slow).build())
        val url = "https://example.com/shared"
        val textDeferred = async(Dispatchers.Default) { http.text(url) }
        val bytesDeferred = async(Dispatchers.Default) { http.bytes(url) }
        val text = textDeferred.await()
        val bytes = bytesDeferred.await()
        assertTrue("text=$text bytes=${bytes.toString(Charsets.UTF_8)} calls=$calls, want one fetch", text == "ok" && bytes.toString(Charsets.UTF_8) == "ok" && calls == 1)
    }
}
