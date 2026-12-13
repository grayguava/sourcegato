package com.grayguava.sourcegato.lyrics

import com.grayguava.sourcegato.api.lyrics.*
import com.grayguava.sourcegato.net.Http
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import okhttp3.Request

/**
 * Better Lyrics' Unison: a community database of lyrics people have
 * written and timed, voted on by its users, looked up by video id. Entries
 * hidden by votes or marked low-confidence without any votes are passed
 * over. Lines can be timed word by word (TTML or enhanced LRC).
 */
internal object Unison {
    fun lookup(http: Http, videoId: String, title: String, artist: String, durationMs: Long): Lyrics? {
        val url = okhttp3.HttpUrl.Builder().scheme("https").host("unison.betterlyrics.org").addPathSegment("lyrics")
            .addQueryParameter("v", videoId)
            .addQueryParameter("song", title)
            .addQueryParameter("artist", artist)
            .apply { if (durationMs > 0) addQueryParameter("duration", (durationMs / 1000).toString()) }
            .build()
        val text = http.client.newCall(Request.Builder().url(url).header("User-Agent", "sourcegato (+https://github.com/grayguava/sourcegato)").build()).execute().use {
            if (it.code == 404 || !it.isSuccessful) return null
            it.body?.string().orEmpty()
        }
        return parse(text, durationMs)
    }

    internal fun parse(json: String, durationMs: Long): Lyrics? {
        val data = (kotlinx.serialization.json.Json.parseToJsonElement(json) as? JsonObject)?.get("data") as? JsonObject ?: return null
        fun str(k: String) = (data[k] as? JsonPrimitive)?.contentOrNull
        fun num(k: String) = (data[k] as? JsonPrimitive)?.contentOrNull?.toDoubleOrNull() ?: 0.0
        if (str("hidden") == "true") return null
        if (str("confidence") == "low" && num("effectiveScore") <= 0 && num("voteCount") <= 0) return null
        val body = str("lyrics")?.takeIf { it.isNotBlank() } ?: return null
        return when (str("format")) {
            "lrc" -> LrcParser.parse(body, durationMs).takeIf { it.isNotEmpty() }?.let { Lyrics.Synced(it, "Unison") }
            "ttml" -> Ttml.parse(body).takeIf { it.isNotEmpty() }?.let { Lyrics.Synced(it, "Unison") }
            "plain" -> Lyrics.Plain(body.trim(), "Unison")
            else -> null
        }
    }
}
