package com.grayguava.sourcegato.lyrics
import com.grayguava.sourcegato.api.lyrics.*

import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BetterLyricsSourcesTest {
    @Test fun ttmlTextDirectionIsKeptPerLine() {
        val xml = """<tt xml:lang="ar"><body><div>
            <p begin="1.0" end="2.0">مرحبا</p>
            <p begin="2.0" end="3.0" tts:direction="ltr">hello</p>
            </div><div xml:lang="en"><p begin="3.0" end="4.0">again</p></div></body></tt>"""
        val lines = Ttml.parse(xml)
        assertEquals(listOf(true, false, false), lines.map { it.rtl })
        // Saved with a download and read back, the direction stays.
        val json = Json.encodeToString(Lyrics.serializer(), Lyrics.Synced(lines, "Test"))
        assertEquals(lines, (Json.decodeFromString(Lyrics.serializer(), json) as Lyrics.Synced).lines)
    }

    @Test fun directionFallsBackToTheScript() {
        assertTrue(readsRightToLeft(LyricLine(0, 1, "שלום world", emptyList(), false)))
        assertTrue(!readsRightToLeft(LyricLine(0, 1, "hello שלום", emptyList(), false)))
    }

    @Test fun ttmlDuetsAndBackingVocals() {
        val xml = """<tt xmlns:ttm="http://www.w3.org/ns/ttml#metadata"><head><metadata>
            <ttm:agent type="person" xml:id="v1"/><ttm:agent type="person" xml:id="v2"/><ttm:agent type="group" xml:id="v1000"/>
            </metadata></head><body><div>
            <p begin="1.0" end="3.0" ttm:agent="v1"><span begin="1.0" end="1.5">Hello </span><span begin="1.5" end="2.0">there</span><span ttm:role="x-bg"><span begin="2.0" end="2.5">(hey)</span></span></p>
            <p begin="3.0" end="5.0" ttm:agent="v2"><span begin="3.0" end="4.0">Hi </span><span begin="4.0" end="5.0">back</span></p>
            <p begin="5.0" end="7.0" ttm:agent="v1000"><span begin="5.0" end="6.0">All </span><span begin="6.0" end="7.0">together</span></p>
            </div></body></tt>"""
        val lines = Ttml.parse(xml)
        assertEquals(listOf("Hello there", "Hi back", "All together"), lines.map { it.text })
        assertEquals("(hey)", lines[0].background)
        assertEquals(listOf(VOICE_LEAD, VOICE_SECOND, VOICE_TOGETHER), lines.map { it.voice })
    }

    @Test fun unisonSkipsUntrustedEntries() {
        fun answer(extra: String, lyrics: String = "[00:01.00] One\\n[00:05.00] Two", format: String = "lrc") =
            """{"success":true,"data":{"lyrics":"$lyrics","format":"$format","confidence":"low","effectiveScore":0,"voteCount":0$extra}}"""
        assertNull(Unison.parse(answer(""), 200_000))
        val voted = Unison.parse(answer(""","voteCount":3,"effectiveScore":2.5"""), 200_000) as Lyrics.Synced
        assertEquals(listOf("One", "Two"), voted.lines.map { it.text })
        assertEquals("Unison", voted.source)
        assertNull(Unison.parse(answer(""","voteCount":3,"effectiveScore":2.5,"hidden":true"""), 200_000))
    }

    @Test fun readsWordTimedTtml() {
        val ttml = """<tt><body><div>
            <p begin="00:01.000" end="00:03.500"><span begin="00:01.000" end="00:01.600">Hold</span> <span begin="00:01.600" end="00:02.400">on</span> <span begin="00:02.400" end="00:03.500">tight</span></p>
            <p begin="4.0s" end="6.0s">plain line</p>
            </div></body></tt>"""
        val lines = Ttml.parse(ttml)
        assertEquals("Hold on tight", lines[0].text)
        assertTrue(lines[0].wordSynced)
        assertEquals(1_600L, lines[0].words[1].startMs)
        assertEquals(4_000L, lines[1].startMs)
        assertEquals(false, lines[1].wordSynced)
        assertEquals(62_345L, Ttml.time("1:02.345"))
        assertEquals(3_662_000L, Ttml.time("01:01:02"))
    }
}
