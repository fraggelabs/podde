package com.fraggelabs.podde.data.network

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.FilterInputStream
import java.io.IOException
import java.io.InputStream
import javax.inject.Inject
import javax.inject.Singleton

sealed interface FeedFetchResult {
    data object NotModified : FeedFetchResult
    data class Success(
        val finalUrl: String,
        val feed: ParsedPodcastFeed,
        val etag: String?,
        val lastModified: String?
    ) : FeedFetchResult
}

@Singleton
class RssFeedFetcher @Inject constructor(
    private val okHttpClient: OkHttpClient,
    private val rssFeedParser: RssFeedParser
) {
    suspend fun fetch(
        feedUrl: String,
        etag: String? = null,
        lastModified: String? = null
    ): FeedFetchResult = withContext(Dispatchers.IO) {
        require(feedUrl.startsWith("http://", ignoreCase = true) || feedUrl.startsWith("https://", ignoreCase = true)) {
            "Feed URL must use http:// or https://"
        }

        val requestBuilder = Request.Builder()
            .url(feedUrl)
            .header("Accept", "application/rss+xml, application/atom+xml, application/xml, text/xml, */*")

        if (!etag.isNullOrBlank()) {
            requestBuilder.header("If-None-Match", etag)
        }
        if (!lastModified.isNullOrBlank()) {
            requestBuilder.header("If-Modified-Since", lastModified)
        }

        okHttpClient.newCall(requestBuilder.build()).execute().use { response ->
            if (response.code == 304) {
                return@withContext FeedFetchResult.NotModified
            }
            if (!response.isSuccessful) {
                throw IOException("HTTP ${response.code} fetching feed: $feedUrl")
            }

            val body = response.body
            val resolvedUrl = response.request.url.toString()
            val parsedFeed = BoundedInputStream(body.byteStream(), MAX_FEED_BYTES).use { stream ->
                rssFeedParser.parse(stream, fallbackFeedUrl = resolvedUrl)
            }

            FeedFetchResult.Success(
                finalUrl = resolvedUrl,
                feed = parsedFeed,
                etag = response.header("ETag"),
                lastModified = response.header("Last-Modified")
            )
        }
    }

    companion object {
        private const val MAX_FEED_BYTES = 15L * 1024L * 1024L // 15 MB
    }
}

internal class BoundedInputStream(
    input: InputStream,
    private val maxBytes: Long
) : FilterInputStream(input) {
    private var bytesRead: Long = 0L

    override fun read(): Int {
        if (bytesRead >= maxBytes) throw IOException("Stream exceeded maximum allowed size ($maxBytes bytes)")
        val b = super.read()
        if (b != -1) bytesRead++
        return b
    }

    override fun read(b: ByteArray, off: Int, len: Int): Int {
        val remaining = maxBytes - bytesRead
        if (remaining <= 0L) throw IOException("Stream exceeded maximum allowed size ($maxBytes bytes)")
        val cappedLen = minOf(len.toLong(), remaining).toInt()
        val count = super.read(b, off, cappedLen)
        if (count > 0) bytesRead += count
        return count
    }
}
