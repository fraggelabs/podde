package com.fraggelabs.podde.data.network

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class RssFeedParserTest {

    private val parser = RssFeedParser()

    @Test
    fun parseRss20Feed_extractsShowMetadataEpisodesAndGuidFallback() {
        val xml = """
            <?xml version="1.0" encoding="UTF-8"?>
            <rss version="2.0"
                 xmlns:itunes="http://www.itunes.com/dtds/podcast-1.0.dtd"
                 xmlns:content="http://purl.org/rss/1.0/modules/content/">
              <channel>
                <title>Minimalist Audio</title>
                <link>https://example.com</link>
                <description>Clean audio stories.</description>
                <itunes:author>Jane Doe</itunes:author>
                <itunes:image href="https://example.com/show.jpg" />

                <item>
                  <guid>ep-001</guid>
                  <title>Episode 1: Architecture</title>
                  <pubDate>Tue, 15 Dec 2026 10:30:00 +0000</pubDate>
                  <description>Short summary</description>
                  <content:encoded><![CDATA[<p>Rich <b>show notes</b></p>]]></content:encoded>
                  <enclosure url="https://cdn.example.com/ep1.mp3" length="12345678" type="audio/mpeg" />
                  <itunes:duration>01:05:30</itunes:duration>
                  <itunes:image href="https://example.com/ep1.jpg" />
                </item>

                <item>
                  <title>Episode 2: Missing GUID</title>
                  <pubDate>Wed, 16 Dec 2026 08:00:00 GMT</pubDate>
                  <enclosure url="https://cdn.example.com/ep2.m4a" length="987654" type="audio/mp4" />
                  <itunes:duration>42:10</itunes:duration>
                </item>

                <item>
                  <guid>text-only-announcement</guid>
                  <title>No Audio Here</title>
                  <description>Should be ignored safely</description>
                </item>
              </channel>
            </rss>
        """.trimIndent()

        val feed = parser.parse(xml.byteInputStream())

        assertEquals("Minimalist Audio", feed.title)
        assertEquals("Jane Doe", feed.author)
        assertEquals("https://example.com/show.jpg", feed.artworkUrl)
        assertEquals("https://example.com", feed.websiteUrl)
        assertEquals(2, feed.episodes.size)

        val ep1 = feed.episodes[0]
        assertEquals("ep-001", ep1.guid)
        assertEquals("Episode 1: Architecture", ep1.title)
        assertEquals("<p>Rich <b>show notes</b></p>", ep1.descriptionHtml)
        assertEquals("https://cdn.example.com/ep1.mp3", ep1.audioUrl)
        assertEquals(12_345_678L, ep1.audioSizeBytes)
        assertEquals("https://example.com/ep1.jpg", ep1.artworkUrl)
        assertEquals(((1 * 3600) + (5 * 60) + 30) * 1000L, ep1.durationMs)
        assertTrue(ep1.publishedAt > 0L)

        // Verify guid falls back to audioUrl when <guid> is omitted
        val ep2 = feed.episodes[1]
        assertEquals("https://cdn.example.com/ep2.m4a", ep2.guid)
        assertEquals("audio/mp4", ep2.mimeType)
        assertEquals(((42 * 60) + 10) * 1000L, ep2.durationMs)
    }

    @Test
    fun parseAtomFeed_extractsEntriesWithEnclosureAndIsoDates() {
        val atomXml = """
            <?xml version="1.0" encoding="utf-8"?>
            <feed xmlns="http://www.w3.org/2005/Atom"
                  xmlns:itunes="http://www.itunes.com/dtds/podcast-1.0.dtd">
              <title>Atom Cast</title>
              <subtitle>Atom podcast feed</subtitle>
              <author><name>Alex Smith</name></author>
              <logo>https://atom.example.com/logo.png</logo>
              <entry>
                <id>tag:atom.example.com,2026:100</id>
                <title>Atom Episode 100</title>
                <published>2026-12-20T14:30:00Z</published>
                <summary>Atom summary</summary>
                <link rel="enclosure" href="https://atom.example.com/ep100.mp3" type="audio/mpeg" length="4096" />
                <itunes:duration>1800</itunes:duration>
              </entry>
            </feed>
        """.trimIndent()

        val feed = parser.parse(atomXml.byteInputStream())

        assertEquals("Atom Cast", feed.title)
        assertEquals("Alex Smith", feed.author)
        assertEquals("https://atom.example.com/logo.png", feed.artworkUrl)
        assertEquals(1, feed.episodes.size)

        val ep = feed.episodes.first()
        assertEquals("tag:atom.example.com,2026:100", ep.guid)
        assertEquals("https://atom.example.com/ep100.mp3", ep.audioUrl)
        assertEquals(1_800_000L, ep.durationMs)
        assertTrue(ep.publishedAt > 0L)
    }

    @Test
    fun parseDurationToMs_handlesCommonFormatsAndMalformedInput() {
        assertEquals(3_723_000L, RssFeedParser.parseDurationToMs("01:02:03"))
        assertEquals(2_730_000L, RssFeedParser.parseDurationToMs("45:30"))
        assertEquals(3_600_000L, RssFeedParser.parseDurationToMs("3600"))
        assertEquals(90_500L, RssFeedParser.parseDurationToMs("90.5"))
        assertEquals(0L, RssFeedParser.parseDurationToMs("invalid"))
        assertEquals(0L, RssFeedParser.parseDurationToMs(""))
    }

    @Test
    fun parseRssFeed_rejectsNonHttpEnclosuresAndUnsafeArtworkSchemes() {
        val maliciousXml = """
            <?xml version="1.0" encoding="UTF-8"?>
            <rss version="2.0" xmlns:itunes="http://www.itunes.com/dtds/podcast-1.0.dtd">
              <channel>
                <title>Security Feed</title>
                <link>javascript:alert(1)</link>
                <itunes:image href="file:///data/data/com.fraggelabs.podde/databases/podde.db" />
                <item>
                  <guid>file-uri-ep</guid>
                  <title>Local File Injection</title>
                  <enclosure url="file:///etc/passwd" type="audio/mpeg" />
                </item>
                <item>
                  <guid>content-uri-ep</guid>
                  <title>Content Provider Injection</title>
                  <enclosure url="content://contacts/people" type="audio/mpeg" />
                </item>
                <item>
                  <guid>valid-ep</guid>
                  <title>Safe Episode</title>
                  <itunes:image href="javascript:alert(1)" />
                  <enclosure url="https://cdn.example.com/safe.mp3" type="audio/mpeg" />
                </item>
              </channel>
            </rss>
        """.trimIndent()

        val feed = parser.parse(maliciousXml.byteInputStream())
        assertEquals("", feed.websiteUrl)
        assertEquals("", feed.artworkUrl)
        assertEquals(1, feed.episodes.size)
        assertEquals("valid-ep", feed.episodes.single().guid)
        assertEquals(null, feed.episodes.single().artworkUrl)
    }
}
