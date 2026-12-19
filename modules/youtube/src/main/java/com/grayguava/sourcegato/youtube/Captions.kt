package com.grayguava.sourcegato.youtube

import com.grayguava.sourcegato.api.lyrics.LyricLine
import com.grayguava.sourcegato.api.lyrics.Lyrics
import com.grayguava.sourcegato.api.lyrics.spreadWords
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/**
 * YouTube caption tracks read as lyrics: the pure parsing halves of the
 * captions provider. Fetching stays with the platform client (Slice C);
 * everything here is a function of a fetched payload.
 */
public object Captions {

    private val NOTES = setOf('♪', '♫', '♬', '♩')
    private val CREDIT = Regex(
        """\b(?:subtitle[sd]?|captions?|captioned|transcri\w*|translat\w*|lyrics)\s*(?:by|:)|amara\.org|https?://|www\.|©""",
        RegexOption.IGNORE_CASE,
    )

    /**
     * The track to prefer among a player response's caption tracks: a manual
     * track in the spoken language (exact, then prefix), else the only
     * manual track. Auto-generated tracks alone are never lyrics.
     */
    public fun pick(tracks: List<JsonObject>): JsonObject? {
        fun kind(t: JsonObject) = (t["kind"] as? JsonPrimitive)?.contentOrNull
        fun lang(t: JsonObject) = (t["languageCode"] as? JsonPrimitive)?.contentOrNull.orEmpty()
        val manual = tracks.filter { kind(it) != "asr" }
        if (manual.isEmpty()) return null
        val spoken = tracks.firstOrNull { kind(it) == "asr" }?.let(::lang)
        if (spoken != null) {
            return manual.firstOrNull { lang(it) == spoken }
                ?: manual.firstOrNull { lang(it).substringBefore('-') == spoken.substringBefore('-') }
        }
        return manual.singleOrNull()
    }

    /** Whether parsed [lines] look like lyrics for a recording [durationMs] long. */
    public fun looksLikeLyrics(lines: List<LyricLine>, durationMs: Long): Boolean {
        if (lines.size < 6) return false
        if (lines.sumOf { it.text.length } / lines.size > 80) return false
        if (durationMs > 0 && lines.last().startMs - lines.first().startMs < durationMs * 0.3) return false
        return true
    }

    /** A caption body (JSON3 or srv3 XML) read as timed lines. */
    public fun parse(body: String): List<LyricLine> {
        val raw = mutableListOf<Triple<Long, Long, String>>()
        if (body.trimStart().startsWith("{")) {
            Regex(""""tStartMs"\s*:\s*(\d+)\s*,\s*"dDurationMs"\s*:\s*(\d+)[^}]*?"segs"\s*:\s*\[(.*?)]""", RegexOption.DOT_MATCHES_ALL).findAll(body).forEach { m ->
                val text = Regex(""""utf8"\s*:\s*"((?:[^"\\]|\\.)*)"""").findAll(m.groupValues[3]).joinToString("") { unescapeJson(it.groupValues[1]) }
                raw += Triple(m.groupValues[1].toLong(), m.groupValues[2].toLong(), text)
            }
        } else {
            Regex("""<p\s+t="(\d+)"\s+d="(\d+)"[^>]*>(.*?)</p>""", RegexOption.DOT_MATCHES_ALL).findAll(body).forEach { m ->
                raw += Triple(m.groupValues[1].toLong(), m.groupValues[2].toLong(), unescapeXml(m.groupValues[3].replace(Regex("<[^>]+>"), "")))
            }
        }
        val cleaned = raw.mapNotNull { (start, dur, text) ->
            var t = text.replace('\n', ' ').trim()
            t = t.trim { it.isWhitespace() || it in NOTES }
            if (t.startsWith("[") && t.endsWith("]") || t.startsWith("(") && t.endsWith(")")) return@mapNotNull null
            if (CREDIT.containsMatchIn(t)) return@mapNotNull null
            t = t.replace(Regex("\\s+"), " ")
            if (t.isEmpty()) null else Triple(start, dur, t)
        }
        val shouting = cleaned.isNotEmpty() && cleaned.all { it.third == it.third.uppercase() }
        return cleaned.map { (start, dur, t) ->
            val text = if (shouting) t.lowercase().replaceFirstChar { it.uppercase() } else t
            val end = start + dur
            LyricLine(start, end, text, spreadWords(text, start, end), wordSynced = false)
        }
    }

    /** The caption track list out of a player response, or empty when it has none. */
    public fun tracks(player: JsonObject): List<JsonObject> =
        ((((player["captions"] as? JsonObject)?.get("playerCaptionsTracklistRenderer") as? JsonObject)
            ?.get("captionTracks")) as? JsonArray).orEmpty().mapNotNull { it as? JsonObject }

    /** [parse] wrapped: synced lyrics only when the body plausibly is lyrics. */
    public fun toLyrics(body: String, durationMs: Long): Lyrics? {
        val lines = parse(body)
        return if (looksLikeLyrics(lines, durationMs)) {
            Lyrics.Synced(lines, "YouTube captions", recordingMs = durationMs.coerceAtLeast(0))
        } else {
            null
        }
    }

    private fun unescapeXml(s: String) = s.replace("&#39;", "'").replace("&quot;", "\"").replace("&lt;", "<").replace("&gt;", ">").replace("&amp;", "&")
    private fun unescapeJson(s: String) = s.replace("\\n", "\n").replace("\\\"", "\"").replace("\\u0026", "&").replace("\\\\", "\\")
}
