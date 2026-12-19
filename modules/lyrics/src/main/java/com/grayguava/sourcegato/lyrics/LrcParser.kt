package com.grayguava.sourcegato.lyrics

import com.grayguava.sourcegato.api.lyrics.*

/** Parses LRC, including the enhanced `<mm:ss.xx>` word tags some sources carry. */
public object LrcParser {
    private val LINE_TAG = Regex("""\[(\d{1,3}):(\d{1,2})(?:[.:](\d{1,3}))?]""")
    private val WORD_TAG = Regex("""<(\d{1,3}):(\d{1,2})(?:[.:](\d{1,3}))?>""")
    private val OFFSET_TAG = Regex("""\[offset:\s*([+-]?\d+)]""", RegexOption.IGNORE_CASE)

    /** A line with no following line is given this long before it ends. */
    private const val LAST_LINE_MS = 5_000L

    public fun parse(lrc: String, durationMs: Long = 0L): List<LyricLine> {
        val offset = OFFSET_TAG.find(lrc)?.groupValues?.get(1)?.toLongOrNull() ?: 0L

        // A line can carry several timestamps when a chorus repeats.
        val raw = mutableListOf<Pair<Long, String>>()
        lrc.lineSequence().forEach { line ->
            val tags = LINE_TAG.findAll(line).toList()
            if (tags.isEmpty() || tags.first().range.first != 0) return@forEach
            val text = line.substring(tags.last().range.last + 1)
            tags.forEach { raw += (toMs(it) - offset).coerceAtLeast(0) to text }
        }
        raw.sortBy { it.first }

        val lines = mutableListOf<LyricLine>()
        raw.forEachIndexed { i, (start, body) ->
            val nextStart = raw.getOrNull(i + 1)?.first
            val end = nextStart
                ?: if (durationMs > start) minOf(durationMs, start + LAST_LINE_MS * 2) else start + LAST_LINE_MS
            val timedWords = parseWords(body, end, offset)
            val text = WORD_TAG.replace(body, "").replace(Regex("\\s+"), " ").trim()
            if (text.isEmpty()) return@forEachIndexed // instrumental gap marker
            lines += LyricLine(
                startMs = start,
                endMs = end,
                text = text,
                words = timedWords ?: spreadWords(text, start, end),
                wordSynced = timedWords != null,
            )
        }
        return lines
    }

    private fun parseWords(body: String, lineEnd: Long, offset: Long): List<LyricWord>? {
        val tags = WORD_TAG.findAll(body).toList()
        if (tags.size < 2) return null
        val words = mutableListOf<LyricWord>()
        tags.forEachIndexed { i, tag ->
            val textEnd = tags.getOrNull(i + 1)?.range?.first ?: body.length
            val text = body.substring(tag.range.last + 1, textEnd)
            if (text.isBlank()) return@forEachIndexed
            val start = (toMs(tag) - offset).coerceAtLeast(0)
            val end = tags.getOrNull(i + 1)?.let { (toMs(it) - offset).coerceAtLeast(start) } ?: lineEnd
            words += LyricWord(text, start, end)
        }
        return words.takeIf { it.isNotEmpty() }
    }

    /**
     * Estimate word timing for a line-synced lyric. See
     * [com.grayguava.sourcegato.api.lyrics.spreadWords] — kept here as the
     * lyrics-module entry point.
     */
    public fun spreadWords(text: String, start: Long, end: Long): List<LyricWord> =
        com.grayguava.sourcegato.api.lyrics.spreadWords(text, start, end)

    private fun toMs(match: MatchResult): Long {
        val (min, sec, frac) = match.destructured
        val fracMs = when (frac.length) {
            0 -> 0L
            1 -> frac.toLong() * 100
            2 -> frac.toLong() * 10
            else -> frac.take(3).toLong()
        }
        return min.toLong() * 60_000 + sec.toLong() * 1_000 + fracMs
    }
}
