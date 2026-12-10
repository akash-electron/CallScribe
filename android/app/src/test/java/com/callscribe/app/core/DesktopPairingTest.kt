package com.callscribe.app.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DesktopPairingTest {
    private val fingerprint = "AA:BB:CC:DD:EE:FF:00:11:22:33:44:55:66:77:88:99:AA:BB:CC:DD:EE:FF:00:11:22:33:44:55:66:77:88:99"

    @Test fun qrPairingRequiresHttpsAndNormalizesFingerprint() {
        val pairing = DesktopPairing.fromQr("{\"v\":1,\"host\":\"192.168.1.5\",\"port\":8765,\"token\":\"secret\",\"sha256\":\"${fingerprint.replace(":", "")}\"}")
        assertEquals("192.168.1.5", pairing.host)
        assertEquals(fingerprint, pairing.sha256)
        assertTrue(ApiUrlBuilder.upload(pairing.address).startsWith("https://"))
    }

    @Test(expected = IllegalArgumentException::class)
    fun cleartextAddressIsRejected() { ApiUrlBuilder.normalizeBase("http://192.168.1.5:8765") }

    @Test fun certificateDigestIsPinned() {
        val bytes = "certificate".toByteArray()
        val digest = java.security.MessageDigest.getInstance("SHA-256").digest(bytes).joinToString(":") { "%02X".format(it) }
        assertTrue(CertificateFingerprint.matches(digest, bytes))
        assertFalse(CertificateFingerprint.matches(fingerprint, bytes))
    }

    @Test fun invalidQrAndManualPairingsAreRejected() {
        val valid = org.json.JSONObject().put("v", 1).put("host", "192.168.1.5").put("port", 8765)
            .put("token", "test-token").put("sha256", fingerprint)
        for ((key, value) in listOf("v" to 2, "host" to "evil.test/path", "host" to "user@host",
            "host" to "https://host", "port" to 0, "port" to 65536, "token" to "", "sha256" to "AA:BB")) {
            val payload = org.json.JSONObject(valid.toString()).put(key, value).toString()
            assertTrue("Should reject $key", runCatching { DesktopPairing.fromQr(payload) }.isFailure)
        }
        for (address in listOf("http://host:8765", "https://user@host", "https://host/path", "https://host?query=1", "https://host#fragment")) {
            assertTrue(runCatching { DesktopPairing.manual(address, "test-token", fingerprint) }.isFailure)
        }
        assertTrue(runCatching { DesktopPairing.manual("https://host", "token\r\nheader", fingerprint) }.isFailure)
    }
}
