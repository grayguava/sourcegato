package com.grayguava.sourcegato.youtube

import com.grayguava.sourcegato.api.metadata.compactCount
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class WatchPageTest {

    private fun page(data: String = "{}", id: String = "abcdefghijk", views: String = "12345") = """
        <script>var ytInitialPlayerResponse = {"videoDetails":{"videoId":"$id","viewCount":"$views","lengthSeconds":"253","title":"A } title"},
        "microformat":{"playerMicroformatRenderer":{"uploadDate":"2024-02-03"}}}; window.after = true;</script>
        <script>var ytInitialData = $data;</script>
    """.trimIndent()

    @Test fun extractsCountsWithoutTreatingUploadDateAsReleaseYear() {
        val watch = WatchPage.parse(page(), "abcdefghijk")
        assertEquals("12345", watch.plays)
        assertNull(watch.releaseDate)
        assertEquals(253_000, watch.lengthMs)
    }

    @Test fun readsTheReleaseDateTheDescriptionStates() {
        val html = """<script>var ytInitialPlayerResponse = {"videoDetails":{"videoId":"abcdefghijk",
            "shortDescription":"Provided to YouTube by X\n\nReleased on: 2025-01-04\n"}};</script>"""
        assertEquals("2025-01-04", WatchPage.parse(html, "abcdefghijk").releaseDate)
    }

    @Test(expected = IllegalStateException::class)
    fun rejectsAnotherTracksMetadata() {
        WatchPage.parse(page(), "zzzzzzzzzzz")
    }

    @Test fun parsesCreditsFromTheCreditsPage() {
        val root = Json.parseToJsonElement(
            """
            {"contents":[{"dismissableDialogContentSectionRenderer":{
              "title":{"runs":[{"text":"Performed by"}]},
              "subtitle":{"runs":[{"text":"Eminem"}]}}},
             {"dismissableDialogContentSectionRenderer":{
              "title":{"runs":[{"text":"Written by"}]},
              "subtitle":{"runs":[{"text":"Jeff Bass, Luis Resto"}]}}}]}
            """.trimIndent(),
        )
        val credits = WatchPage.parseCredits(root)
        assertEquals(listOf("Performed by", "Written by"), credits.map { it.role })
        assertEquals(listOf("Eminem"), credits[0].names)
        assertEquals(listOf("Jeff Bass", "Luis Resto"), credits[1].names)
    }

    @Test fun findsTheCreditsEndpointInANextResponse() {
        val root = Json.parseToJsonElement(
            """
            {"playlistPanelVideoRenderer":{"videoId":"abcdefghijk","menu":{"menuRenderer":{"items":[
              {"menuNavigationItemRenderer":{"text":{"runs":[{"text":"View song credits"}]},
               "navigationEndpoint":{"browseEndpoint":{"browseId":"MPTCabcdefghijk"}}}}]}}}}
            """.trimIndent(),
        )
        assertEquals("MPTCabcdefghijk", WatchPage.findCreditsEndpoint(root, "abcdefghijk")?.get("browseId")?.toString()?.trim('"'))
    }

    @Test fun compactsCountsTheWayYouTubeDoes() {
        assertEquals("950", compactCount("950"))
        assertEquals("1.2K", compactCount("1234"))
        assertEquals("100K", compactCount("100000"))
        assertEquals("2.3M", compactCount("2345678"))
    }

    @Test fun captionsParseXmlAndJson3Bodies() {
        val xml = """<timedtext><body><p t="1000" d="2000">Hello world</p><p t="4000" d="2000">[Music]</p><p t="7000" d="2000">Subtitles by Someone</p></body></timedtext>"""
        val lines = Captions.parse(xml)
        assertEquals(listOf("Hello world"), lines.map { it.text })

        val json3 = """{"events":[{"tStartMs":1000,"dDurationMs":2000,"segs":[{"utf8":"Line one"}]},{"tStartMs":4000,"dDurationMs":2000,"segs":[{"utf8":"Line two"}]}]}"""
        assertEquals(listOf("Line one", "Line two"), Captions.parse(json3).map { it.text })
    }
}
