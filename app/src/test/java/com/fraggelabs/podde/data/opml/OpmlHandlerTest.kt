package com.fraggelabs.podde.data.opml

import com.fraggelabs.podde.core.database.entity.PodcastEntity
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.ByteArrayOutputStream

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class OpmlHandlerTest {

    private val handler = OpmlHandler()

    @Test
    fun exportAndReimport_roundTripsSubscriptionsWithSpecialCharacters() {
        val podcasts = listOf(
            PodcastEntity(
                id = 1L,
                feedUrl = "https://feeds.example.com/tech.xml",
                title = "Design & Architecture \"Weekly\"",
                websiteUrl = "https://example.com/tech",
                subscribedAt = 1_000L
            ),
            PodcastEntity(
                id = 2L,
                feedUrl = "https://feeds.example.com/audio.rss",
                title = "99% Invisible",
                websiteUrl = "https://99percentinvisible.org",
                subscribedAt = 2_000L
            )
        )

        val out = ByteArrayOutputStream()
        handler.export(podcasts, out)
        val xmlBytes = out.toByteArray()

        val reimported = handler.parse(xmlBytes.inputStream())

        assertEquals(2, reimported.size)
        // Export sorts alphabetically by title
        assertEquals("99% Invisible", reimported[0].title)
        assertEquals("https://feeds.example.com/audio.rss", reimported[0].feedUrl)
        assertEquals("https://99percentinvisible.org", reimported[0].websiteUrl)

        assertEquals("Design & Architecture \"Weekly\"", reimported[1].title)
        assertEquals("https://feeds.example.com/tech.xml", reimported[1].feedUrl)
        assertEquals("https://example.com/tech", reimported[1].websiteUrl)
    }

    @Test
    fun parse_flattensNestedFoldersDeduplicatesAndSkipsInvalidOutlines() {
        val opml = """
            <?xml version="1.0" encoding="UTF-8"?>
            <opml version="2.0">
              <head><title>My Subscriptions</title></head>
              <body>
                <outline text="Tech Folder">
                  <outline type="rss" text="Waveform" xmlUrl="https://feeds.megaphone.fm/waveform" />
                  <outline type="rss" title="Waveform Duplicate" XMLURL="https://feeds.megaphone.fm/waveform" />
                </outline>
                <outline text="Stories">
                  <outline text="Darknet Diaries" xmlUrl="https://feeds.megaphone.fm/darknetdiaries" htmlUrl="https://darknetdiaries.com" />
                  <outline text="Invalid Entry" xmlUrl="ftp://unsupported.example.com/feed" />
                  <outline text="Folder Without Feed" />
                </outline>
              </body>
            </opml>
        """.trimIndent()

        val parsed = handler.parse(opml.byteInputStream())

        assertEquals(2, parsed.size)
        assertEquals("Waveform", parsed[0].title)
        assertEquals("https://feeds.megaphone.fm/waveform", parsed[0].feedUrl)
        assertEquals("Darknet Diaries", parsed[1].title)
        assertEquals("https://feeds.megaphone.fm/darknetdiaries", parsed[1].feedUrl)
        assertEquals("https://darknetdiaries.com", parsed[1].websiteUrl)
    }
}
