package com.fraggelabs.podde.data.network

import io.ktor.client.HttpClient
import io.ktor.client.call.body
import io.ktor.client.request.get
import io.ktor.client.request.parameter
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import javax.inject.Inject
import javax.inject.Singleton

data class PodcastSearchResult(
    val collectionId: Long,
    val title: String,
    val author: String,
    val feedUrl: String,
    val artworkUrl: String,
    val primaryGenre: String
)

@Serializable
private data class ItunesSearchResponse(
    @SerialName("resultCount") val resultCount: Int = 0,
    @SerialName("results") val results: List<ItunesPodcastDto> = emptyList()
)

@Serializable
private data class ItunesPodcastDto(
    @SerialName("collectionId") val collectionId: Long = 0L,
    @SerialName("collectionName") val collectionName: String = "",
    @SerialName("artistName") val artistName: String = "",
    @SerialName("feedUrl") val feedUrl: String? = null,
    @SerialName("artworkUrl600") val artworkUrl600: String? = null,
    @SerialName("artworkUrl100") val artworkUrl100: String? = null,
    @SerialName("primaryGenreName") val primaryGenreName: String = ""
)

@Singleton
class ItunesSearchApi @Inject constructor(
    private val httpClient: HttpClient
) {
    suspend fun searchPodcasts(query: String, limit: Int = 25): List<PodcastSearchResult> {
        val trimmed = query.trim()
        if (trimmed.isEmpty()) return emptyList()

        val response: ItunesSearchResponse = httpClient.get("https://itunes.apple.com/search") {
            parameter("media", "podcast")
            parameter("entity", "podcast")
            parameter("limit", limit)
            parameter("term", trimmed)
        }.body()

        return response.results
            .filter { !it.feedUrl.isNullOrBlank() && it.collectionName.isNotBlank() }
            .map { dto ->
                PodcastSearchResult(
                    collectionId = dto.collectionId,
                    title = dto.collectionName,
                    author = dto.artistName,
                    feedUrl = dto.feedUrl!!.trim(),
                    artworkUrl = dto.artworkUrl600 ?: dto.artworkUrl100.orEmpty(),
                    primaryGenre = dto.primaryGenreName
                )
            }
    }
}
