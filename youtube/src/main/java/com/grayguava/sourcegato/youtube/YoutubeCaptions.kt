package com.grayguava.sourcegato.youtube

import com.grayguava.sourcegato.api.lyrics.CaptionProvider
import com.grayguava.sourcegato.api.lyrics.Lyrics
import com.grayguava.sourcegato.net.Http
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import okhttp3.Request

/**
 * The captions slot (`api/lyrics.CaptionProvider`) for YouTube: a hand-made
 * caption track read as lyrics, via the VR player client and the shared
 * [Http]. Parsing/vetting is [Captions] (pure); this class only fetches.
 */
public class YoutubeCaptions(
    private val innertube: Innertube,
    private val http: Http,
) : CaptionProvider {

    override suspend fun captions(videoId: String, durationMs: Long): Lyrics? {
        val player = innertube.player(videoId, PlayerClient.ANDROID_VR)
        val track = Captions.pick(Captions.tracks(player)) ?: return null
        val url = (track["baseUrl"] as? JsonPrimitive)?.contentOrNull ?: return null
        val body = withContext(Dispatchers.IO) {
            http.client.newCall(
                Request.Builder().url(url).header("User-Agent", PlayerClient.ANDROID_VR.userAgent).build(),
            ).execute().use {
                if (!it.isSuccessful) return@withContext null
                it.body?.string().orEmpty()
            }
        } ?: return null
        return Captions.toLyrics(body, durationMs)
    }
}
