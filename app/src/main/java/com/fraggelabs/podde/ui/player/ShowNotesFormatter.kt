package com.fraggelabs.podde.ui.player

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration

data class TimestampMatch(
    val range: IntRange,
    val label: String,
    val positionMs: Long
)

data class ParsedShowNotes(
    val plainText: String,
    val links: List<Pair<IntRange, String>>,
    val timestamps: List<TimestampMatch>
)

/**
 * Pure-Kotlin show notes parser that sanitizes RSS HTML into readable paragraphs,
 * preserves clickable URLs, and extracts clickable timestamps (MM:SS / HH:MM:SS).
 */
object ShowNotesFormatter {

    private val anchorRegex = Regex(
        pattern = "<a\\s+[^>]*href\\s*=\\s*[\"']([^\"']+)[\"'][^>]*>(.*?)</a>",
        options = setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)
    )
    private val bareUrlRegex = Regex("https?://[\\w\\-._~:/?#\\[\\]@!$&'()*+,;=%]+")
    private val timestampRegex = Regex("(?<!\\d)(\\d{1,2}):(\\d{2})(?::(\\d{2}))?(?!\\d)")

    fun parse(rawHtml: String): ParsedShowNotes {
        if (rawHtml.isBlank()) {
            return ParsedShowNotes("", emptyList(), emptyList())
        }

        // Convert structural HTML tags into clean newlines / bullets first
        var working = rawHtml
            .replace("\r\n", "\n")
            .replace(Regex("<br\\s*/?>", RegexOption.IGNORE_CASE), "\n")
            .replace(Regex("</p>", RegexOption.IGNORE_CASE), "\n\n")
            .replace(Regex("<p[^>]*>", RegexOption.IGNORE_CASE), "")
            .replace(Regex("<li[^>]*>", RegexOption.IGNORE_CASE), "\n• ")
            .replace(Regex("</li>", RegexOption.IGNORE_CASE), "")
            .replace(Regex("</(div|h[1-6]|ul|ol|blockquote)>", RegexOption.IGNORE_CASE), "\n\n")

        // Replace HTML anchors with a per-parse sentinel token so literal text like @@LINK_999@@ never collides or crashes
        val sentinelPrefix = "@@PODDE_ANCHOR_${System.nanoTime().toString(36)}_"
        val anchorEntries = mutableListOf<Pair<String, String>>() // label to url
        working = anchorRegex.replace(working) { match ->
            val url = decodeEntities(match.groupValues[1].trim())
            val label = decodeEntities(match.groupValues[2].replace(Regex("<[^>]+>"), "").trim())
                .ifBlank { url }
            val index = anchorEntries.size
            anchorEntries += label to url
            "${sentinelPrefix}${index}@@"
        }

        // Strip remaining tags & decode HTML entities
        working = decodeEntities(working.replace(Regex("<[^>]+>"), ""))
            .replace(Regex("[ \\t]+"), " ")
            .replace(Regex("\\n[ \\t]+"), "\n")
            .replace(Regex("\\n{3,}"), "\n\n")
            .trim()

        // Re-expand anchor tokens while recording their character ranges safely
        val links = mutableListOf<Pair<IntRange, String>>()
        val out = StringBuilder()
        val tokenRegex = Regex("${Regex.escape(sentinelPrefix)}(\\d+)@@")
        var cursor = 0
        for (match in tokenRegex.findAll(working)) {
            out.append(working, cursor, match.range.first)
            val idx = match.groupValues[1].toIntOrNull()
            val entry = if (idx != null) anchorEntries.getOrNull(idx) else null
            if (entry != null) {
                val (label, url) = entry
                val start = out.length
                out.append(label)
                val end = out.length
                if (url.startsWith("http://", true) || url.startsWith("https://", true)) {
                    links += (start until end) to url
                }
            } else {
                out.append(match.value)
            }
            cursor = match.range.last + 1
        }
        out.append(working, cursor, working.length)

        val finalText = out.toString()

        // Also detect bare URLs not already covered by an anchor tag
        for (match in bareUrlRegex.findAll(finalText)) {
            val range = match.range
            val overlapsExisting = links.any { (existing, _) ->
                range.first <= existing.last && range.last >= existing.first
            }
            if (!overlapsExisting) {
                links += range to match.value
            }
        }

        // Detect clickable timestamps (skipping any that fall inside a URL)
        val timestamps = mutableListOf<TimestampMatch>()
        for (match in timestampRegex.findAll(finalText)) {
            val range = match.range
            val insideUrl = links.any { (urlRange, _) ->
                range.first <= urlRange.last && range.last >= urlRange.first
            }
            if (insideUrl) continue

            val positionMs = parseTimestampMs(
                first = match.groupValues[1].toLongOrNull() ?: continue,
                second = match.groupValues[2].toLongOrNull() ?: continue,
                third = match.groupValues[3].takeIf { it.isNotEmpty() }?.toLongOrNull()
            ) ?: continue

            timestamps += TimestampMatch(
                range = range,
                label = match.value,
                positionMs = positionMs
            )
        }

        return ParsedShowNotes(
            plainText = finalText,
            links = links,
            timestamps = timestamps
        )
    }

    fun toAnnotatedString(
        parsed: ParsedShowNotes,
        linkColor: Color,
        timestampColor: Color,
        onTimestampClick: (Long) -> Unit
    ): AnnotatedString = buildAnnotatedString {
        append(parsed.plainText)

        parsed.links.forEach { (range, url) ->
            addLink(
                url = LinkAnnotation.Url(
                    url = url,
                    styles = TextLinkStyles(
                        style = SpanStyle(
                            color = linkColor,
                            textDecoration = TextDecoration.Underline
                        )
                    )
                ),
                start = range.first,
                end = range.last + 1
            )
        }

        parsed.timestamps.forEach { ts ->
            addLink(
                clickable = LinkAnnotation.Clickable(
                    tag = "ts_${ts.positionMs}",
                    styles = TextLinkStyles(
                        style = SpanStyle(
                            color = timestampColor,
                            fontWeight = FontWeight.SemiBold,
                            fontFeatureSettings = "tnum"
                        )
                    ),
                    linkInteractionListener = { onTimestampClick(ts.positionMs) }
                ),
                start = ts.range.first,
                end = ts.range.last + 1
            )
        }
    }

    internal fun parseTimestampMs(first: Long, second: Long, third: Long?): Long? {
        return if (third != null) {
            if (second >= 60L || third >= 60L) return null
            ((first * 3600L) + (second * 60L) + third) * 1_000L
        } else {
            if (second >= 60L) return null
            ((first * 60L) + second) * 1_000L
        }
    }

    private fun decodeEntities(text: String): String = text
        .replace("&amp;", "&")
        .replace("&lt;", "<")
        .replace("&gt;", ">")
        .replace("&quot;", "\"")
        .replace("&#39;", "'")
        .replace("&apos;", "'")
        .replace("&nbsp;", " ")
        .replace("&#8217;", "’")
        .replace("&#8211;", "–")
        .replace("&#8212;", "—")
}
