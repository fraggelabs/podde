package com.fraggelabs.podde.data.network

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException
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
            val parsedFeed = body.byteStream().use { stream ->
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
}
