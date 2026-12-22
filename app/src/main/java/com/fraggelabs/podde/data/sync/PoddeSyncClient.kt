package com.fraggelabs.podde.data.sync

import com.fraggelabs.podde.di.SyncHttpClient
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
import java.net.URI
import java.util.Locale
import javax.inject.Inject
import javax.inject.Singleton

class SyncAuthException(message: String) : Exception(message)
class SyncHttpException(val statusCode: Int, message: String) : Exception(message)

@Singleton
class PoddeSyncClient @Inject constructor(
    @SyncHttpClient private val httpClient: HttpClient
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
        /**
         * Normalizes and validates the self-hosted sync server URL.
         * Enforces HTTPS for all public domains; cleartext HTTP is allowed strictly
         * for private LAN / loopback / Tailscale / local homelab hosts.
         */
        fun normalizeBaseUrl(raw: String): String {
            val trimmed = raw.trim().trimEnd('/')
            val uri = try {
                URI(trimmed)
            } catch (_: Exception) {
                throw IllegalArgumentException("Invalid server URL")
            }
            val scheme = uri.scheme?.lowercase(Locale.US).orEmpty()
            val host = uri.host?.lowercase(Locale.US)?.trim('[', ']').orEmpty()
            require(host.isNotEmpty()) { "Server URL must include a valid host" }

            when (scheme) {
                "https" -> Unit
                "http" -> require(isPrivateOrLocalHost(host)) {
                    "HTTPS is required for public servers. Plain HTTP is only allowed on private LAN/local hosts."
                }
                else -> throw IllegalArgumentException("Server URL must start with https:// (or http:// on local LAN)")
            }
            return trimmed
        }

        internal fun isPrivateOrLocalHost(host: String): Boolean {
            val clean = host.lowercase(Locale.US).trimEnd('.')
            if (clean == "localhost" ||
                clean.endsWith(".localhost") ||
                clean.endsWith(".local") ||
                clean.endsWith(".lan") ||
                clean.endsWith(".home") ||
                clean.endsWith(".home.arpa") ||
                clean.endsWith(".internal") ||
                clean.endsWith(".ts.net")
            ) {
                return true
            }

            // IPv6 loopback / ULA (fc00::/7) / link-local (fe80::/10)
            if (clean.contains(':')) {
                return clean == "::1" ||
                    clean.startsWith("fc") ||
                    clean.startsWith("fd") ||
                    clean.startsWith("fe8") ||
                    clean.startsWith("fe9") ||
                    clean.startsWith("fea") ||
                    clean.startsWith("feb")
            }

            // IPv4 private / loopback / CGNAT (Tailscale 100.64.0.0/10)
            val octets = clean.split('.')
            if (octets.size == 4 && octets.all { it.toIntOrNull() in 0..255 }) {
                val a = octets[0].toInt()
                val b = octets[1].toInt()
                return when {
                    a == 127 -> true // 127.0.0.0/8 loopback
                    a == 10 -> true // 10.0.0.0/8 RFC1918
                    a == 172 && b in 16..31 -> true // 172.16.0.0/12 RFC1918
                    a == 192 && b == 168 -> true // 192.168.0.0/16 RFC1918
                    a == 100 && b in 64..127 -> true // 100.64.0.0/10 CGNAT / Tailscale
                    a == 169 && b == 254 -> true // 169.254.0.0/16 link-local
                    else -> false
                }
            }

            return false
        }
    }
}
