package com.callscribe.app.upload

import com.callscribe.app.core.DesktopPairing
import org.junit.Assert.*
import org.junit.Test
import java.lang.reflect.Proxy
import java.security.MessageDigest
import java.security.cert.CertificateException
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate
import javax.net.ssl.SSLSession

class PinnedDesktopClientTest {
    private val certificate = javaClass.getResourceAsStream("/desktop-test-cert.pem")!!.use {
        CertificateFactory.getInstance("X.509").generateCertificate(it) as X509Certificate
    }
    private val fingerprint = MessageDigest.getInstance("SHA-256").digest(certificate.encoded).joinToString(":") { "%02X".format(it) }

    @Test fun selfSignedCertificateIsAcceptedOnlyWithItsPairedLeafPin() {
        PinnedTrustManager(fingerprint).checkServerTrusted(arrayOf(certificate), "RSA")
        assertThrows(CertificateException::class.java) {
            PinnedTrustManager("00".repeat(32)).checkServerTrusted(arrayOf(certificate), "RSA")
        }
        assertThrows(CertificateException::class.java) { PinnedTrustManager(fingerprint).checkServerTrusted(emptyArray(), "RSA") }
    }

    @Test fun connectionRequiresThePairedHttpsOriginAndRejectsRedirects() {
        val pairing = DesktopPairing.manual("https://localhost:8765", "test-token", fingerprint)
        for (url in listOf("http://localhost:8765/upload", "https://elsewhere:8765/upload", "https://localhost:8766/upload")) {
            assertThrows(IllegalArgumentException::class.java) { PinnedDesktopClient.open(url, pairing) }
        }
        val connection = PinnedDesktopClient.open("https://localhost:8765/upload", pairing)
        assertFalse(connection.instanceFollowRedirects)
        assertEquals("test-token", connection.getRequestProperty("X-CallScribe-Token"))
        connection.disconnect()
    }

    @Test fun hostnameExceptionStillRequiresTheExactHostAndAuthenticatedCertificate() {
        val session = Proxy.newProxyInstance(javaClass.classLoader, arrayOf(SSLSession::class.java)) { _, method, _ ->
            if (method.name == "getPeerCertificates") arrayOf(certificate) else null
        } as SSLSession
        val paired = PinnedDesktopClient.open("https://localhost:8765/upload",
            DesktopPairing.manual("localhost:8765", "test-token", fingerprint))
        assertTrue(paired.hostnameVerifier.verify("localhost", session))
        assertFalse(paired.hostnameVerifier.verify("elsewhere", session))
        val wrongPin = PinnedDesktopClient.open("https://localhost:8765/upload",
            DesktopPairing.manual("localhost:8765", "test-token", "00".repeat(32)))
        assertFalse(wrongPin.hostnameVerifier.verify("localhost", session))
        paired.disconnect()
        wrongPin.disconnect()
    }
}
