package com.fraggelabs.podde.data.opml

import android.util.Xml
import com.fraggelabs.podde.core.database.entity.PodcastEntity
import com.fraggelabs.podde.data.network.BoundedInputStream
import org.xmlpull.v1.XmlPullParser
import java.io.InputStream
import java.io.OutputStream
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale
import javax.inject.Inject
import javax.inject.Singleton

data class OpmlSubscription(
    val title: String,
    val feedUrl: String,
    val websiteUrl: String = ""
)

@Singleton
class OpmlHandler @Inject constructor() {

    /**
     * Parses OPML 1.0/2.0 streams, flattening nested folder <outline> groups,
     * deduplicating by feed URL, and skipping malformed/folder-only outlines.
     */
    fun parse(inputStream: InputStream): List<OpmlSubscription> {
        val bounded = BoundedInputStream(inputStream, MAX_OPML_BYTES)
        val parser = Xml.newPullParser().apply {
            setFeature(XmlPullParser.FEATURE_PROCESS_NAMESPACES, false)
            runCatching { setFeature(XmlPullParser.FEATURE_PROCESS_DOCDECL, false) }
            setInput(bounded, null)
        }

        val seenUrls = LinkedHashSet<String>()
        val results = mutableListOf<OpmlSubscription>()

        var eventType = parser.eventType
        while (eventType != XmlPullParser.END_DOCUMENT) {
            if (eventType == XmlPullParser.START_TAG && parser.name.equals("outline", ignoreCase = true)) {
                val xmlUrl = parser.findAttributeIgnoreCase("xmlUrl")?.trim().orEmpty()
                if (xmlUrl.startsWith("http://", ignoreCase = true) ||
                    xmlUrl.startsWith("https://", ignoreCase = true)
                ) {
                    if (seenUrls.add(xmlUrl)) {
                        val title = parser.findAttributeIgnoreCase("title")?.trim()
                            ?.takeIf { it.isNotEmpty() }
                            ?: parser.findAttributeIgnoreCase("text")?.trim().orEmpty()
                        val htmlUrl = parser.findAttributeIgnoreCase("htmlUrl")?.trim().orEmpty()

                        results += OpmlSubscription(
                            title = title.ifBlank { xmlUrl },
                            feedUrl = xmlUrl,
                            websiteUrl = htmlUrl
                        )
                    }
                }
            }
            eventType = parser.next()
        }

        return results
    }

    /**
     * Writes a standards-compliant OPML 2.0 XML document containing all subscribed podcasts.
     */
    fun export(podcasts: List<PodcastEntity>, outputStream: OutputStream) {
        val serializer = Xml.newSerializer()
        serializer.setOutput(outputStream, "UTF-8")
        serializer.startDocument("UTF-8", true)
        serializer.setFeature("http://xmlpull.org/v1/doc/features.html#indent-output", true)

        serializer.startTag(null, "opml")
        serializer.attribute(null, "version", "2.0")

        serializer.startTag(null, "head")
        serializer.startTag(null, "title")
        serializer.text("Podde Subscriptions")
        serializer.endTag(null, "title")

        serializer.startTag(null, "dateCreated")
        serializer.text(ZonedDateTime.now().format(DateTimeFormatter.RFC_1123_DATE_TIME))
        serializer.endTag(null, "dateCreated")
        serializer.endTag(null, "head")

        serializer.startTag(null, "body")
        serializer.startTag(null, "outline")
        serializer.attribute(null, "text", "feeds")

        for (podcast in podcasts.sortedBy { it.title.lowercase(Locale.ROOT) }) {
            serializer.startTag(null, "outline")
            serializer.attribute(null, "type", "rss")
            serializer.attribute(null, "text", podcast.title)
            serializer.attribute(null, "title", podcast.title)
            serializer.attribute(null, "xmlUrl", podcast.feedUrl)
            if (podcast.websiteUrl.isNotBlank()) {
                serializer.attribute(null, "htmlUrl", podcast.websiteUrl)
            }
            serializer.endTag(null, "outline")
        }

        serializer.endTag(null, "outline")
        serializer.endTag(null, "body")
        serializer.endTag(null, "opml")
        serializer.endDocument()
        serializer.flush()
    }

    private fun XmlPullParser.findAttributeIgnoreCase(targetName: String): String? {
        for (i in 0 until attributeCount) {
            if (getAttributeName(i).equals(targetName, ignoreCase = true)) {
                return getAttributeValue(i)
            }
        }
        return null
    }

    companion object {
        private const val MAX_OPML_BYTES = 5L * 1024L * 1024L // 5 MB
    }
}
