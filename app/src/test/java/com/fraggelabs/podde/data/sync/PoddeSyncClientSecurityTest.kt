package com.fraggelabs.podde.data.sync

import com.fraggelabs.podde.data.datastore.SyncSecretCipher
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class PoddeSyncClientSecurityTest {

    @Test
    fun normalizeBaseUrl_allowsHttpsEverywhereAndHttpOnlyOnPrivateLan() {
        assertEquals(
            "https://podde.example.com",
            PoddeSyncClient.normalizeBaseUrl("https://podde.example.com/")
        )
        assertEquals(
            "http://192.168.1.50:7633",
            PoddeSyncClient.normalizeBaseUrl("http://192.168.1.50:7633/")
        )
        assertEquals(
            "http://10.0.0.12:7633",
            PoddeSyncClient.normalizeBaseUrl("http://10.0.0.12:7633")
        )
        assertEquals(
            "http://172.16.4.2:7633",
            PoddeSyncClient.normalizeBaseUrl("http://172.16.4.2:7633")
        )
        assertEquals(
            "http://100.80.10.5:7633",
            PoddeSyncClient.normalizeBaseUrl("http://100.80.10.5:7633")
        )
        assertEquals(
            "http://podde.local:7633",
            PoddeSyncClient.normalizeBaseUrl("http://podde.local:7633")
        )
        assertEquals(
            "http://podde.tailnet.ts.net:7633",
            PoddeSyncClient.normalizeBaseUrl("http://podde.tailnet.ts.net:7633")
        )
        assertEquals(
            "http://localhost:7633",
            PoddeSyncClient.normalizeBaseUrl("http://localhost:7633")
        )
    }

    @Test
    fun normalizeBaseUrl_rejectsCleartextHttpOnPublicDomainsAndNonHttpSchemes() {
        val rejected = listOf(
            "http://podde.example.com:7633",
            "http://1.1.1.1:7633",
            "http://8.8.8.8:7633",
            "ftp://192.168.1.10/podde",
            "file:///etc/passwd",
            "javascript:alert(1)"
        )
        for (url in rejected) {
            assertThrows("Expected rejection for $url", IllegalArgumentException::class.java) {
                PoddeSyncClient.normalizeBaseUrl(url)
            }
        }
    }

    @Test
    fun syncSecretCipher_degradesGracefullyOnCorruptOrInvalidatedCiphertext() {
        val cipher = SyncSecretCipher()
        // Legacy plaintext passes through cleanly for transparent migration
        assertEquals("legacy-key", cipher.decrypt("legacy-key"))
        // Blank returns empty
        assertEquals("", cipher.decrypt(""))
        // Corrupt / invalidated Keystore payload must NEVER crash startup — returns empty
        assertEquals("", cipher.decrypt("enc:v1:not-valid-base64!!!"))
        assertEquals("", cipher.decrypt("enc:v1:AAAA"))
    }
}
