package com.fraggelabs.podde.data.sync

import io.ktor.client.HttpClient
import io.ktor.client.call.body
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.contentType
import javax.inject.Inject
import javax.inject.Singleton

class SyncAuthException(message: String) : Exception(message)
class SyncHttpException(val statusCode: Int, message: String) : Exception(message)

@Singleton
class PoddeSyncClient @Inject constructor(
    private val httpClient: HttpClient
) {
    /**
     * Verifies both server reachability (`/api/v1/health`) and API key validity
     * against an authenticated endpoint (`/api/v1/podcasts`).
     */
    suspend fun testConnection(serverUrl: String, apiKey: String): Result<SyncHealthResponse> = runCatching {
        val baseUrl = normalizeBaseUrl(serverUrl)
        val cleanKey = apiKey.trim()
        require(cleanKey.isNotEmpty()) { "API key cannot be empty" }

        val healthResp = httpClient.get("$baseUrl/api/v1/health")
        if (healthResp.status != HttpStatusCode.OK) {
            throw SyncHttpException(healthResp.status.value, "Server returned HTTP ${healthResp.status.value}")
        }
        val health = healthResp.body<SyncHealthResponse>()

        val authCheck = httpClient.get("$baseUrl/api/v1/podcasts") {
            header(HttpHeaders.Authorization, "Bearer $cleanKey")
        }
        if (authCheck.status == HttpStatusCode.Unauthorized) {
            throw SyncAuthException("Invalid API key")
        }
        if (authCheck.status.value !in 200..299) {
            throw SyncHttpException(authCheck.status.value, "Server returned HTTP ${authCheck.status.value}")
        }
        health
    }

    suspend fun sync(serverUrl: String, apiKey: String, request: SyncRequest): SyncResponse {
        val baseUrl = normalizeBaseUrl(serverUrl)
        val cleanKey = apiKey.trim()
        require(cleanKey.isNotEmpty()) { "API key cannot be empty" }

        val response = httpClient.post("$baseUrl/api/v1/sync") {
            header(HttpHeaders.Authorization, "Bearer $cleanKey")
            contentType(ContentType.Application.Json)
            setBody(request)
        }
        if (response.status == HttpStatusCode.Unauthorized) {
            throw SyncAuthException("Invalid API key")
        }
        if (response.status.value !in 200..299) {
            throw SyncHttpException(response.status.value, "Sync failed with HTTP ${response.status.value}")
        }
        return response.body()
    }

    companion object {
        fun normalizeBaseUrl(raw: String): String {
            val trimmed = raw.trim().trimEnd('/')
            require(trimmed.startsWith("http://", ignoreCase = true) || trimmed.startsWith("https://", ignoreCase = true)) {
                "Server URL must start with http:// or https://"
            }
            return trimmed
        }
    }
}
