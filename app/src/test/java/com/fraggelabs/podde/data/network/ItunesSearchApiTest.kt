package com.fraggelabs.podde.data.network

import org.junit.Assert.assertEquals
import org.junit.Test

class ItunesSearchApiTest {

    @Test
    fun deduplicateResults_removesDuplicateFeedUrlsCaseInsensitively() {
        val raw = listOf(
            PodcastSearchResult(
                collectionId = 1812625063L,
                title = "Börsens Finest",
                author = "Host A",
                feedUrl = "https://rss.buzzsprout.com/2499868.rss",
                artworkUrl = "https://img/1.jpg",
                primaryGenre = "Business"
            ),
            PodcastSearchResult(
                collectionId = 6845093657L,
                title = "Börsens Finest",
                author = "Host A",
                feedUrl = "HTTPS://RSS.BUZZSPROUT.COM/2499868.rss",
                artworkUrl = "https://img/1.jpg",
                primaryGenre = "Business"
            ),
            PodcastSearchResult(
                collectionId = 999L,
                title = "Another Show",
                author = "Host B",
                feedUrl = "https://example.com/feed.xml",
                artworkUrl = "https://img/2.jpg",
                primaryGenre = "News"
            )
        )

        val deduped = ItunesSearchApi.deduplicateResults(raw)
        assertEquals(2, deduped.size)
        assertEquals(1812625063L, deduped[0].collectionId)
        assertEquals(999L, deduped[1].collectionId)
    }
}
