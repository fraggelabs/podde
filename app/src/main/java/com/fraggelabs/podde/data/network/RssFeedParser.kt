package com.fraggelabs.podde.data.network

import android.util.Xml
import org.xmlpull.v1.XmlPullParser
import java.io.InputStream
import java.time.Instant
import java.time.OffsetDateTime
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.time.format.DateTimeFormatterBuilder
import java.time.format.TextStyle
import java.util.Locale
import javax.inject.Inject
import javax.inject.Singleton

data class ParsedPodcastFeed(
    val title: String,
    val author: String,
    val description: String,
    val artworkUrl: String,
    val websiteUrl: String,
    val episodes: List<ParsedEpisode>
)

data class ParsedEpisode(
    val guid: String,
    val title: String,
    val descriptionHtml: String,
    val audioUrl: String,
    val mimeType: String,
    val audioSizeBytes: Long,
    val artworkUrl: String?,
    val publishedAt: Long,
    val durationMs: Long
)

@Singleton
class RssFeedParser @Inject constructor() {

    fun parse(inputStream: InputStream, fallbackFeedUrl: String = ""): ParsedPodcastFeed {
        val parser = Xml.newPullParser().apply {
            setFeature(XmlPullParser.FEATURE_PROCESS_NAMESPACES, true)
            runCatching { setFeature(XmlPullParser.FEATURE_PROCESS_DOCDECL, false) }
            setInput(inputStream, null)
        }

        var eventType = parser.eventType
        while (eventType != XmlPullParser.END_DOCUMENT) {
            if (eventType == XmlPullParser.START_TAG) {
                return when (parser.name.lowercase(Locale.US)) {
                    "rss", "rdf" -> parseRss(parser, fallbackFeedUrl)
                    "feed" -> parseAtom(parser, fallbackFeedUrl)
                    else -> {
                        eventType = parser.next()
                        continue
                    }
                }
            }
            eventType = parser.next()
        }
        throw IllegalArgumentException("Empty or unsupported XML feed")
    }

    private fun parseRss(parser: XmlPullParser, fallbackFeedUrl: String): ParsedPodcastFeed {
        var channelTitle = ""
        var channelAuthor = ""
        var channelDescription = ""
        var channelArtwork = ""
        var channelWebsite = ""
        val episodes = mutableListOf<ParsedEpisode>()

        var inChannel = false
        var eventType = parser.next()
        while (eventType != XmlPullParser.END_DOCUMENT) {
            when (eventType) {
                XmlPullParser.START_TAG -> {
                    val localName = parser.name.lowercase(Locale.US)
                    val prefix = parser.prefix?.lowercase(Locale.US).orEmpty()

                    if (localName == "channel") {
                        inChannel = true
                    } else if (inChannel) {
                        when {
                            localName == "item" -> {
                                if (episodes.size < MAX_EPISODES_PER_FEED) {
                                    parseRssItem(parser)?.let { episodes += it }
                                } else {
                                    skipTag(parser)
                                }
                            }
                            localName == "title" && prefix.isEmpty() && channelTitle.isBlank() -> {
                                channelTitle = readTextSafe(parser)
                            }
                            localName == "author" && (prefix == "itunes" || prefix.isEmpty()) -> {
                                val text = readTextSafe(parser)
                                if (text.isNotBlank() && (prefix == "itunes" || channelAuthor.isBlank())) {
                                    channelAuthor = text
                                }
                            }
                            localName == "managingeditor" && channelAuthor.isBlank() -> {
                                channelAuthor = readTextSafe(parser)
                            }
                            localName == "description" && prefix.isEmpty() && channelDescription.isBlank() -> {
                                channelDescription = readTextSafe(parser)
                            }
                            localName == "summary" && prefix == "itunes" && channelDescription.isBlank() -> {
                                channelDescription = readTextSafe(parser)
                            }
                            localName == "link" && prefix.isEmpty() && channelWebsite.isBlank() -> {
                                channelWebsite = sanitizeHttpUrl(readTextSafe(parser))
                            }
                            localName == "image" && prefix == "itunes" -> {
                                val href = sanitizeHttpUrl(parser.getAttributeValue(null, "href").orEmpty())
                                if (href.isNotBlank()) channelArtwork = href
                                skipTag(parser)
                            }
                            localName == "image" && prefix.isEmpty() -> {
                                val url = sanitizeHttpUrl(readNestedImageUrl(parser))
                                if (channelArtwork.isBlank() && url.isNotBlank()) {
                                    channelArtwork = url
                                }
                            }
                            else -> skipTag(parser)
                        }
                    }
                }
                XmlPullParser.END_TAG -> {
                    if (parser.name.equals("channel", ignoreCase = true)) {
                        break
                    }
                }
            }
            eventType = parser.next()
        }

        return ParsedPodcastFeed(
            title = channelTitle.ifBlank { fallbackFeedUrl },
            author = channelAuthor,
            description = channelDescription,
            artworkUrl = channelArtwork,
            websiteUrl = channelWebsite,
            episodes = episodes
        )
    }

    private fun parseRssItem(parser: XmlPullParser): ParsedEpisode? {
        var guid = ""
        var title = ""
        var description = ""
        var contentEncoded = ""
        var itunesSummary = ""
        var audioUrl = ""
        var mimeType = "audio/mpeg"
        var audioSizeBytes = 0L
        var artworkUrl: String? = null
        var publishedAt = 0L
        var durationMs = 0L

        var eventType = parser.next()
        while (eventType != XmlPullParser.END_DOCUMENT) {
            when (eventType) {
                XmlPullParser.START_TAG -> {
                    val localName = parser.name.lowercase(Locale.US)
                    val prefix = parser.prefix?.lowercase(Locale.US).orEmpty()

                    when {
                        localName == "guid" -> guid = readTextSafe(parser)
                        localName == "title" && prefix.isEmpty() && title.isBlank() -> {
                            title = readTextSafe(parser)
                        }
                        localName == "title" && prefix == "itunes" && title.isBlank() -> {
                            title = readTextSafe(parser)
                        }
                        localName == "encoded" && prefix == "content" -> {
                            contentEncoded = readTextSafe(parser)
                        }
                        localName == "description" && prefix.isEmpty() -> {
                            description = readTextSafe(parser)
                        }
                        localName == "summary" && prefix == "itunes" -> {
                            itunesSummary = readTextSafe(parser)
                        }
                        localName == "enclosure" -> {
                            val url = sanitizeHttpUrl(parser.getAttributeValue(null, "url").orEmpty())
                            val type = parser.getAttributeValue(null, "type")?.trim().orEmpty()
                            val length = parser.getAttributeValue(null, "length")?.trim()?.toLongOrNull() ?: 0L
                            if (url.isNotBlank() && (audioUrl.isBlank() || type.startsWith("audio/", ignoreCase = true))) {
                                audioUrl = url
                                if (type.isNotBlank()) mimeType = type
                                audioSizeBytes = length
                            }
                            skipTag(parser)
                        }
                        localName == "content" && prefix == "media" -> {
                            val url = sanitizeHttpUrl(parser.getAttributeValue(null, "url").orEmpty())
                            val type = parser.getAttributeValue(null, "type")?.trim().orEmpty()
                            val medium = parser.getAttributeValue(null, "medium")?.trim().orEmpty()
                            val fileSize = parser.getAttributeValue(null, "fileSize")?.trim()?.toLongOrNull() ?: 0L
                            if (url.isNotBlank() && audioUrl.isBlank() &&
                                (medium.equals("audio", ignoreCase = true) ||
                                    type.startsWith("audio/", ignoreCase = true) ||
                                    url.looksLikeAudioUrl())
                            ) {
                                audioUrl = url
                                if (type.isNotBlank()) mimeType = type
                                if (fileSize > 0L) audioSizeBytes = fileSize
                            }
                            skipTag(parser)
                        }
                        localName == "image" && prefix == "itunes" -> {
                            val href = sanitizeHttpUrl(parser.getAttributeValue(null, "href").orEmpty())
                            if (href.isNotBlank()) artworkUrl = href
                            skipTag(parser)
                        }
                        localName == "pubdate" -> {
                            publishedAt = parseDateToEpochMs(readTextSafe(parser))
                        }
                        localName == "duration" && prefix == "itunes" -> {
                            durationMs = parseDurationToMs(readTextSafe(parser))
                        }
                        else -> skipTag(parser)
                    }
                }
                XmlPullParser.END_TAG -> {
                    if (parser.name.equals("item", ignoreCase = true)) {
                        break
                    }
                }
            }
            eventType = parser.next()
        }

        if (audioUrl.isBlank()) return null
        val resolvedGuid = guid.ifBlank { audioUrl }
        val resolvedDescription = contentEncoded.ifBlank { description.ifBlank { itunesSummary } }

        return ParsedEpisode(
            guid = resolvedGuid,
            title = title.ifBlank { "Untitled Episode" },
            descriptionHtml = resolvedDescription,
            audioUrl = audioUrl,
            mimeType = mimeType,
            audioSizeBytes = audioSizeBytes,
            artworkUrl = artworkUrl,
            publishedAt = publishedAt,
            durationMs = durationMs
        )
    }

    private fun parseAtom(parser: XmlPullParser, fallbackFeedUrl: String): ParsedPodcastFeed {
        var feedTitle = ""
        var feedAuthor = ""
        var feedDescription = ""
        var feedArtwork = ""
        var feedWebsite = ""
        val episodes = mutableListOf<ParsedEpisode>()

        var eventType = parser.next()
        while (eventType != XmlPullParser.END_DOCUMENT) {
            when (eventType) {
                XmlPullParser.START_TAG -> {
                    val localName = parser.name.lowercase(Locale.US)
                    val prefix = parser.prefix?.lowercase(Locale.US).orEmpty()

                    when {
                        localName == "entry" -> {
                            if (episodes.size < MAX_EPISODES_PER_FEED) {
                                parseAtomEntry(parser)?.let { episodes += it }
                            } else {
                                skipTag(parser)
                            }
                        }
                        localName == "title" && feedTitle.isBlank() -> feedTitle = readTextSafe(parser)
                        localName == "subtitle" && feedDescription.isBlank() -> feedDescription = readTextSafe(parser)
                        localName == "logo" || localName == "icon" -> {
                            val text = sanitizeHttpUrl(readTextSafe(parser))
                            if (text.isNotBlank() && (localName == "logo" || feedArtwork.isBlank())) {
                                feedArtwork = text
                            }
                        }
                        localName == "image" && prefix == "itunes" -> {
                            val href = sanitizeHttpUrl(parser.getAttributeValue(null, "href").orEmpty())
                            if (href.isNotBlank()) feedArtwork = href
                            skipTag(parser)
                        }
                        localName == "author" -> {
                            val authorName = readAtomAuthorName(parser)
                            if (authorName.isNotBlank()) feedAuthor = authorName
                        }
                        localName == "link" -> {
                            val rel = parser.getAttributeValue(null, "rel")?.lowercase(Locale.US) ?: "alternate"
                            val href = sanitizeHttpUrl(parser.getAttributeValue(null, "href").orEmpty())
                            if (rel == "alternate" && href.isNotBlank() && feedWebsite.isBlank()) {
                                feedWebsite = href
                            }
                            skipTag(parser)
                        }
                        else -> skipTag(parser)
                    }
                }
                XmlPullParser.END_TAG -> {
                    if (parser.name.equals("feed", ignoreCase = true)) break
                }
            }
            eventType = parser.next()
        }

        return ParsedPodcastFeed(
            title = feedTitle.ifBlank { fallbackFeedUrl },
            author = feedAuthor,
            description = feedDescription,
            artworkUrl = feedArtwork,
            websiteUrl = feedWebsite,
            episodes = episodes
        )
    }

    private fun parseAtomEntry(parser: XmlPullParser): ParsedEpisode? {
        var id = ""
        var title = ""
        var content = ""
        var summary = ""
        var audioUrl = ""
        var mimeType = "audio/mpeg"
        var audioSizeBytes = 0L
        var artworkUrl: String? = null
        var publishedAt = 0L
        var durationMs = 0L

        var eventType = parser.next()
        while (eventType != XmlPullParser.END_DOCUMENT) {
            when (eventType) {
                XmlPullParser.START_TAG -> {
                    val localName = parser.name.lowercase(Locale.US)
                    val prefix = parser.prefix?.lowercase(Locale.US).orEmpty()

                    when {
                        localName == "id" -> id = readTextSafe(parser)
                        localName == "title" && title.isBlank() -> title = readTextSafe(parser)
                        localName == "content" && prefix.isEmpty() -> content = readTextSafe(parser)
                        localName == "summary" -> summary = readTextSafe(parser)
                        localName == "published" -> publishedAt = parseDateToEpochMs(readTextSafe(parser))
                        localName == "updated" && publishedAt == 0L -> publishedAt = parseDateToEpochMs(readTextSafe(parser))
                        localName == "duration" && prefix == "itunes" -> durationMs = parseDurationToMs(readTextSafe(parser))
                        localName == "image" && prefix == "itunes" -> {
                            val href = sanitizeHttpUrl(parser.getAttributeValue(null, "href").orEmpty())
                            if (href.isNotBlank()) artworkUrl = href
                            skipTag(parser)
                        }
                        localName == "link" -> {
                            val rel = parser.getAttributeValue(null, "rel")?.lowercase(Locale.US).orEmpty()
                            val href = sanitizeHttpUrl(parser.getAttributeValue(null, "href").orEmpty())
                            val type = parser.getAttributeValue(null, "type")?.trim().orEmpty()
                            val length = parser.getAttributeValue(null, "length")?.trim()?.toLongOrNull() ?: 0L
                            if (rel == "enclosure" && href.isNotBlank()) {
                                audioUrl = href
                                if (type.isNotBlank()) mimeType = type
                                audioSizeBytes = length
                            }
                            skipTag(parser)
                        }
                        else -> skipTag(parser)
                    }
                }
                XmlPullParser.END_TAG -> {
                    if (parser.name.equals("entry", ignoreCase = true)) break
                }
            }
            eventType = parser.next()
        }

        if (audioUrl.isBlank()) return null
        val resolvedGuid = id.ifBlank { audioUrl }
        return ParsedEpisode(
            guid = resolvedGuid,
            title = title.ifBlank { "Untitled Episode" },
            descriptionHtml = content.ifBlank { summary },
            audioUrl = audioUrl,
            mimeType = mimeType,
            audioSizeBytes = audioSizeBytes,
            artworkUrl = artworkUrl,
            publishedAt = publishedAt,
            durationMs = durationMs
        )
    }

    private fun readNestedImageUrl(parser: XmlPullParser): String {
        var url = ""
        var depth = 1
        while (depth > 0) {
            when (parser.next()) {
                XmlPullParser.START_TAG -> {
                    if (depth == 1 && parser.name.equals("url", ignoreCase = true)) {
                        url = readTextSafe(parser)
                    } else {
                        depth++
                    }
                }
                XmlPullParser.END_TAG -> depth--
                XmlPullParser.END_DOCUMENT -> break
            }
        }
        return url
    }

    private fun readAtomAuthorName(parser: XmlPullParser): String {
        var name = ""
        var depth = 1
        while (depth > 0) {
            when (parser.next()) {
                XmlPullParser.START_TAG -> {
                    if (depth == 1 && parser.name.equals("name", ignoreCase = true)) {
                        name = readTextSafe(parser)
                    } else {
                        depth++
                    }
                }
                XmlPullParser.END_TAG -> depth--
                XmlPullParser.END_DOCUMENT -> break
            }
        }
        return name
    }

    private fun readTextSafe(parser: XmlPullParser): String {
        val sb = StringBuilder()
        var depth = 1
        while (depth > 0) {
            when (parser.next()) {
                XmlPullParser.TEXT, XmlPullParser.CDSECT -> sb.append(parser.text.orEmpty())
                XmlPullParser.START_TAG -> depth++
                XmlPullParser.END_TAG -> depth--
                XmlPullParser.END_DOCUMENT -> break
            }
        }
        return sb.toString().trim()
    }

    private fun skipTag(parser: XmlPullParser) {
        var depth = 1
        while (depth > 0) {
            when (parser.next()) {
                XmlPullParser.START_TAG -> depth++
                XmlPullParser.END_TAG -> depth--
                XmlPullParser.END_DOCUMENT -> break
            }
        }
    }

    private fun sanitizeHttpUrl(raw: String): String {
        val trimmed = raw.trim()
        return if (trimmed.startsWith("http://", ignoreCase = true) ||
            trimmed.startsWith("https://", ignoreCase = true)
        ) {
            trimmed
        } else {
            ""
        }
    }

    private fun String.looksLikeAudioUrl(): Boolean {
        val clean = substringBefore('?').lowercase(Locale.US)
        return clean.endsWith(".mp3") || clean.endsWith(".m4a") ||
            clean.endsWith(".aac") || clean.endsWith(".ogg") || clean.endsWith(".opus")
    }

    companion object {
        private const val MAX_EPISODES_PER_FEED = 2000
        private val RFC_2822_FLEXIBLE: DateTimeFormatter = DateTimeFormatterBuilder()
            .parseCaseInsensitive()
            .optionalStart()
            .appendPattern("EEE, ")
            .optionalEnd()
            .appendPattern("d MMM yyyy HH:mm")
            .optionalStart()
            .appendPattern(":ss")
            .optionalEnd()
            .appendLiteral(' ')
            .optionalStart()
            .appendOffset("+HHMM", "GMT")
            .optionalEnd()
            .optionalStart()
            .appendZoneText(TextStyle.SHORT)
            .optionalEnd()
            .toFormatter(Locale.US)

        fun parseDurationToMs(raw: String): Long {
            val cleaned = raw.trim()
            if (cleaned.isEmpty()) return 0L
            val parts = cleaned.split(':')
            return when (parts.size) {
                1 -> {
                    val secs = cleaned.toDoubleOrNull() ?: return 0L
                    (secs * 1000.0).toLong().coerceAtLeast(0L)
                }
                2 -> {
                    val minutes = parts[0].trim().toLongOrNull() ?: return 0L
                    val seconds = parts[1].trim().toDoubleOrNull() ?: return 0L
                    ((minutes * 60L) * 1000L + (seconds * 1000.0).toLong()).coerceAtLeast(0L)
                }
                3 -> {
                    val hours = parts[0].trim().toLongOrNull() ?: return 0L
                    val minutes = parts[1].trim().toLongOrNull() ?: return 0L
                    val seconds = parts[2].trim().toDoubleOrNull() ?: return 0L
                    (((hours * 3600L) + (minutes * 60L)) * 1000L + (seconds * 1000.0).toLong()).coerceAtLeast(0L)
                }
                else -> 0L
            }
        }

        fun parseDateToEpochMs(raw: String): Long {
            val cleaned = raw.trim()
            if (cleaned.isEmpty()) return 0L

            // 1. Standard RFC 1123 (e.g., "Tue, 15 Dec 2026 10:30:00 +0000" or GMT)
            try {
                return ZonedDateTime.parse(cleaned, DateTimeFormatter.RFC_1123_DATE_TIME)
                    .toInstant()
                    .toEpochMilli()
            } catch (_: Exception) {
            }

            // 2. ISO-8601 (Atom feeds, e.g., "2026-12-15T10:30:00Z" or "+01:00")
            try {
                return Instant.parse(cleaned).toEpochMilli()
            } catch (_: Exception) {
            }
            try {
                return OffsetDateTime.parse(cleaned).toInstant().toEpochMilli()
            } catch (_: Exception) {
            }

            // 3. Flexible RFC 2822 (missing weekday, missing seconds, named TZ like EST/PST/UTC)
            try {
                val normalized = cleaned.replace(Regex("\\s+"), " ")
                return ZonedDateTime.parse(normalized, RFC_2822_FLEXIBLE)
                    .toInstant()
                    .toEpochMilli()
            } catch (_: Exception) {
            }

            return 0L
        }
    }
}
