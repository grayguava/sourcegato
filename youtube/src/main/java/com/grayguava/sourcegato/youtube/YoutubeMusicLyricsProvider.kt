package com.grayguava.sourcegato.youtube

import com.grayguava.sourcegato.api.lyrics.Lyrics
import com.grayguava.sourcegato.api.lyrics.LyricsProvider
import com.grayguava.sourcegato.api.lyrics.LyricsQuery
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/**
 * The lyrics-module slot for YouTube Music's own plain-text lyrics: the
 * lyrics page linked from the video's `next` response, read off its
 * description shelf. Wire it as a custom provider (`customProviders`) on
 * `LyricsService`; the song-info/captions slots live alongside it.
 */
public class YoutubeMusicLyricsProvider(
    private val innertube: Innertube,
) : LyricsProvider {

    public override val id: String = "youtube_music"

    public override suspend fun lyrics(query: LyricsQuery): Lyrics? {
        val browseId = findString(innertube.next(query.videoId)) { key, value ->
            key == "browseId" && value.startsWith("MPLYt")
        } ?: return null
        val page = innertube.browse(browseId)
        val shelf = findObject(page, "musicDescriptionShelfRenderer") ?: return null
        val text = (shelf["description"] as? JsonObject)?.runsText()?.takeIf { it.isNotBlank() } ?: return null
        return Lyrics.Plain(text.trim(), "YouTube Music")
    }

    private fun JsonObject.runsText(): String =
        (this["runs"] as? JsonArray).orEmpty().joinToString("") {
            ((it as? JsonObject)?.get("text") as? JsonPrimitive)?.contentOrNull.orEmpty()
        }

    private fun findString(node: JsonElement, match: (String, String) -> Boolean): String? = when (node) {
        is JsonObject -> node.entries.firstNotNullOfOrNull { (k, v) ->
            val str = (v as? JsonPrimitive)?.takeIf { it.isString }?.content
            if (str != null && match(k, str)) str else findString(v, match)
        }
        is JsonArray -> node.firstNotNullOfOrNull { findString(it, match) }
        else -> null
    }

    private fun findObject(node: JsonElement, key: String): JsonObject? = when (node) {
        is JsonObject -> (node[key] as? JsonObject) ?: node.values.firstNotNullOfOrNull { findObject(it, key) }
        is JsonArray -> node.firstNotNullOfOrNull { findObject(it, key) }
        else -> null
    }
}
