package com.fraggelabs.podde.ui.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ShowNotesFormatterTest {

    @Test
    fun parse_extractsHtmlLinksBulletsAndClickableTimestamps() {
        val html = """
            <p>Welcome to the episode! Visit <a href="https://podde.app/notes">our site</a>.</p>
            <ul>
              <li>00:45 Intro &amp; News</li>
              <li>12:34 Deep Dive</li>
              <li>1:05:30 Final Thoughts</li>
            </ul>
            <p>Also check https://example.com/12:34/ref for more.</p>
        """.trimIndent()

        val parsed = ShowNotesFormatter.parse(html)

        assertTrue(parsed.plainText.contains("our site"))
        assertTrue(parsed.plainText.contains("Intro & News"))
        assertTrue(parsed.plainText.contains("• 12:34 Deep Dive"))

        // Anchor link + bare URL preserved
        assertEquals(2, parsed.links.size)
        assertEquals("https://podde.app/notes", parsed.links[0].second)
        assertEquals("https://example.com/12:34/ref", parsed.links[1].second)

        // Timestamps extracted accurately (and 12:34 inside the URL is NOT falsely matched!)
        assertEquals(3, parsed.timestamps.size)
        assertEquals(45_000L, parsed.timestamps[0].positionMs)
        assertEquals(((12 * 60) + 34) * 1_000L, parsed.timestamps[1].positionMs)
        assertEquals(((1 * 3600) + (5 * 60) + 30) * 1_000L, parsed.timestamps[2].positionMs)
    }

    @Test
    fun parse_ignoresLiteralSentinelTokensAndUnsafeAnchorSchemesWithoutCrashing() {
        val hostile = """
            <p>Watch out for @@LINK_999@@ and @@LINK_999999999999@@!</p>
            <a href="javascript:alert(1)">Evil Link</a>
            <a href="intent://scan/#Intent;end">Intent Link</a>
            <a href="https://safe.example.com">Safe Link</a>
        """.trimIndent()

        val parsed = ShowNotesFormatter.parse(hostile)
        assertTrue(parsed.plainText.contains("@@LINK_999@@"))
        assertEquals(1, parsed.links.size)
        assertEquals("https://safe.example.com", parsed.links.single().second)
    }
}
