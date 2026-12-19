package com.grayguava.sourcegato.lyrics
import com.grayguava.sourcegato.api.lyrics.*

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class LyricsJsonTest {
    @Test
    fun syncedLyricsSurviveTheRoundTrip() {
        val original = Lyrics.Synced(
            lines = listOf(
                LyricLine(
                    startMs = 1_000,
                    endMs = 4_000,
                    text = "Tum hi ho",
                    words = listOf(LyricWord("Tum ", 1_000, 1_400), LyricWord("hi ho", 1_400, 3_900)),
                    wordSynced = true,
                    voice = VOICE_SECOND,
                    background = "ho ho",
                    rtl = true,
                ),
                LyricLine(4_000, 8_000, "Ab tum hi ho", emptyList(), false),
            ),
            source = "LRCLIB",
            parts = listOf(SongPart("Verse 1", 1_000, 8_000)),
            recordingMs = 242_000,
            autoOffsetMs = -120,
        )
        assertEquals(original, LyricsJson.decode(LyricsJson.encode(original)))
    }

    @Test
    fun plainLyricsSurviveTheRoundTrip() {
        val original = Lyrics.Plain("line one\nline two", "YouTube Music")
        assertEquals(original, LyricsJson.decode(LyricsJson.encode(original)))
    }

    @Test
    fun somethingElseOnDiskIsNotLyrics() {
        assertNull(LyricsJson.decode("not json at all"))
        assertNull(LyricsJson.decode("""{"type":"somethingElse","text":"hi"}"""))
    }
}
