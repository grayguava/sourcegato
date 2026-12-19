package com.grayguava.sourcegato.api.browse

import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Test

class HomeShelfSerializationTest {

    @Test fun homeShelfRoundTrips() {
        val shelf = HomeShelf(
            sourceId = "youtube",
            title = "Home",
            subtitle = "Mixed for you",
            items = listOf(
                ShelfItem(
                    sourceId = "youtube",
                    title = "A song",
                    subtitle = "An artist",
                    thumbnailUrl = "https://img/song.jpg",
                    videoId = "abc123",
                    browseId = null,
                ),
                ShelfItem(
                    sourceId = "youtube",
                    title = "An album",
                    subtitle = "2024",
                    thumbnailUrl = null,
                    videoId = null,
                    browseId = "MPREb_album",
                    explicit = true,
                ),
            ),
            moreBrowseId = "FEmusic_home",
            moreParams = "params==",
        )

        val decoded = Json.decodeFromString<HomeShelf>(Json.encodeToString(shelf))

        assertEquals(shelf, decoded)
    }
}
