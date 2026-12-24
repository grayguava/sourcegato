package com.grayguava.sourcegato.artwork.providers

import com.grayguava.sourcegato.api.artwork.AnimatedCover
import com.grayguava.sourcegato.api.artwork.AnimatedCoverProvider
import com.grayguava.sourcegato.api.artwork.AnimatedCoverSources
import com.grayguava.sourcegato.api.artwork.CoverRequest
import com.grayguava.sourcegato.net.Http
import java.util.Locale
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runInterruptible
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/**
 * Apple Music's motion artwork: the looping clip on an album page
 * (`editorialVideo` in its catalogue). The album is the strict iTunes
 * match the still cover uses (same title, artist, album and length, one
 * album only); its clip is then read from the catalogue with the web
 * player's token. Square clip first, HLS always.
 */
internal class AppleAnimatedCover(
    private val http: Http,
    private val token: AppleWebToken,
    private val cover: AppleCover,
) : AnimatedCoverProvider {

    override val id: String = AnimatedCoverSources.APPLE

    override suspend fun animated(request: CoverRequest): AnimatedCover? {
        if (request.durationMs <= 0) return null
        val release = cover.releaseFor(request, storefront()) ?: return null
        val url = readAlbum(release.albumId, release.storefront) ?: return null
        return AnimatedCover(
            url = url,
            sourceId = id,
            transport = "hls",
            title = request.title,
            artist = request.artist,
            album = request.album ?: release.album,
        )
    }

    private fun storefront(): String =
        Locale.getDefault().country.takeIf { it.length == 2 }?.lowercase(Locale.ROOT) ?: "us"

    private suspend fun readAlbum(albumId: Long, storefront: String): String? {
        val url = "$AMP/$storefront/albums/$albumId".toHttpUrl().newBuilder()
            .addQueryParameter("extend", "editorialVideo")
            .build().toString()
        repeat(2) {
            val bearer = token.get() ?: return null
            val (code, body) = try {
                runInterruptible(Dispatchers.IO) {
                    http.client.newCall(token.request(url, bearer)).execute()
                        .use { it.code to it.body?.string() }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                return null
            }
            when {
                code == 401 || code == 403 -> token.forget()
                code in 200..299 -> return body?.let(::motionUrls)
                else -> return null
            }
        }
        return null
    }

    internal fun motionUrls(body: String): String? {
        val root = runCatching { json.parseToJsonElement(body) as? JsonObject }.getOrNull() ?: return null
        val album = (root["data"] as? JsonArray)?.firstOrNull() as? JsonObject ?: return null
        val attributes = album["attributes"] as? JsonObject ?: return null
        val video = attributes["editorialVideo"] as? JsonObject ?: return null
        return link(video, "motionDetailSquare")
            ?: link(video, "motionSquareVideo1x1")
            ?: link(video, "motionDetailRaw")
            ?: link(video, "motionDetailTall")
            ?: link(video, "motionTallVideo3x4")
    }

    private fun link(video: JsonObject, key: String): String? {
        val asset = video[key] as? JsonObject ?: return null
        return listOf("video", "videoUrl", "hlsUrl", "url").firstNotNullOfOrNull { k ->
            (asset[k] as? JsonPrimitive)?.contentOrNull?.toHttpUrlOrNull()
                ?.takeIf { it.isHttps && (it.host == "apple.com" || it.host.endsWith(".apple.com")) }
                ?.toString()
        }
    }

    private companion object {
        const val AMP: String = "https://amp-api.music.apple.com/v1/catalog"
        val json: Json = Json { ignoreUnknownKeys = true }
    }
}
