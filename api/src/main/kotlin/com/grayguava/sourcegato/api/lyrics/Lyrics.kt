package com.grayguava.sourcegato.api.lyrics

import kotlinx.serialization.Serializable
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/** One timed word (or syllable) inside a synced line. */
@Serializable
public data class LyricWord(val text: String, val startMs: Long, val endMs: Long)

@Serializable
public data class LyricLine(
    val startMs: Long,
    val endMs: Long,
    val text: String,
    /**
     * Per-word timing. Exact when the source has word sync (enhanced LRC);
     * otherwise spread across the line by character count, which is close
     * enough to make the highlight sweep instead of jump.
     */
    val words: List<LyricWord>,
    val wordSynced: Boolean,
    /** Who sings it, where the source says: 0 the lead, 1 a second voice in a duet, 2 everyone together. */
    val voice: Int = VOICE_LEAD,
    /** Backing vocals sung under this line, shown smaller beneath it. */
    val background: String? = null,
    /**
     * Right to left (Arabic, Hebrew, Persian, Urdu), as the source marks it;
     * null when it doesn't say, and the text's own script decides. Kept with
     * downloaded lyrics like the rest of the line.
     */
    val rtl: Boolean? = null,
)

/** Whether [line] reads right to left: as its source says, else by its first letter with a direction. */
public fun readsRightToLeft(line: LyricLine): Boolean = line.rtl ?: run {
    for (c in line.text) {
        when (Character.getDirectionality(c)) {
            Character.DIRECTIONALITY_RIGHT_TO_LEFT, Character.DIRECTIONALITY_RIGHT_TO_LEFT_ARABIC -> return@run true
            Character.DIRECTIONALITY_LEFT_TO_RIGHT -> return@run false
        }
    }
    false
}

public const val VOICE_LEAD: Int = 0
public const val VOICE_SECOND: Int = 1
public const val VOICE_TOGETHER: Int = 2

/** A named stretch of a song (verse, chorus, bridge) as the lyrics source marks it. */
@Serializable
public data class SongPart(val name: String, val startMs: Long, val endMs: Long)

@Serializable
public sealed interface Lyrics {
    /** Display name of the provider that supplied these lyrics, for showing to the user. */
    public val source: String

    /**
     * Stable id of the provider that supplied these lyrics (see [LyricsSources]
     * for bundled providers). Never changes when display wording does, so code
     * can match on it. The lyrics service stamps the id of the source it asked.
     */
    public val sourceId: String

    @Serializable
    public data class Synced(
        val lines: List<LyricLine>,
        override val source: String,
        /** The song's verse, chorus and so on, when the source marks them. */
        val parts: List<SongPart> = emptyList(),
        /** How long the recording the source timed these to is, in ms; 0 when it doesn't say. */
        val recordingMs: Long = 0,
        /**
         * A shift found by comparing the sources' timing, added to the
         * position as the per-song offset is; that offset, once set, is used
         * instead. See [lyricsOffset].
         */
        val autoOffsetMs: Long = 0,
        override val sourceId: String = stableIdFor(source),
    ) : Lyrics

    @Serializable
    public data class Plain(
        val text: String,
        override val source: String,
        override val sourceId: String = stableIdFor(source),
    ) : Lyrics
}

/** The stable id for a bundled provider's display [source], or the display itself when unknown. */
internal fun stableIdFor(source: String): String = when (source) {
    "lrc.red" -> LyricsSources.LRC_RED
    "Paxsenix" -> LyricsSources.PAXSENIX
    "LRCLIB" -> LyricsSources.LRCLIB
    "LyricsPlus" -> LyricsSources.LYRICSPLUS
    "Better Lyrics" -> LyricsSources.BETTERLYRICS
    "SimpMusic" -> LyricsSources.SIMPMUSIC
    "KuGou" -> LyricsSources.KUGOU
    "NetEase" -> LyricsSources.NETEASE
    "Unison" -> LyricsSources.UNISON
    "YouTube captions" -> LyricsSources.YOUTUBE_CAPTIONS
    else -> source
}

/**
 * Lyrics as one string, for keeping with a song's cached audio. Unknown
 * fields are ignored, so lyrics an older build wrote still load.
 */
public object LyricsJson {
    private val json = Json { ignoreUnknownKeys = true }

    public fun encode(lyrics: Lyrics): String = json.encodeToString(lyrics)

    /** The lyrics [text] holds, or null when it isn't the lyrics this wrote. */
    public fun decode(text: String): Lyrics? = runCatching { json.decodeFromString<Lyrics>(text) }.getOrNull()
}

/** What to add to the playback position for [lyrics]: the listener's own offset for the song ([manual]), else the one found automatically. */
public fun lyricsOffset(manual: Long?, lyrics: Lyrics?): Long = manual ?: (lyrics as? Lyrics.Synced)?.autoOffsetMs ?: 0L

/** A stretch with no singing between two lines, long enough to show as an instrumental break. */
public data class LyricGap(val afterIndex: Int, val startMs: Long, val endMs: Long)

/**
 * When the singing in this line actually stops: the end of its last word, or
 * the end of the line when it carries no word timing. For a line-synced lyric the
 * spread words finish a little before the next line, so a long tail of dead
 * air after a short line shows up here as time with nothing being sung.
 */
public fun LyricLine.sungUntilMs(): Long = words.maxOfOrNull { it.endMs } ?: endMs

/**
 * Instrumental breaks between lines: a line stops being sung and the next
 * doesn't start for at least [minMs]. Used to show breathing dots in the gap
 * instead of leaving the last line lit through a passage with no vocals.
 */
public fun List<LyricLine>.instrumentalGaps(minMs: Long = 5_000L): List<LyricGap> {
    val out = mutableListOf<LyricGap>()
    for (i in indices) {
        val next = getOrNull(i + 1) ?: break
        val from = this[i].sungUntilMs()
        val to = next.startMs
        if (to - from >= minMs) out += LyricGap(i, from, to)
    }
    return out
}

/** Index of the line playing at [positionMs], or -1 before the first one. */
public fun List<LyricLine>.activeIndex(positionMs: Long): Int {
    var lo = 0
    var hi = size - 1
    var found = -1
    while (lo <= hi) {
        val mid = (lo + hi) ushr 1
        if (this[mid].startMs <= positionMs) {
            found = mid
            lo = mid + 1
        } else {
            hi = mid - 1
        }
    }
    return found
}
