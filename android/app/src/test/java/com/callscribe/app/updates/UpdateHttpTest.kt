package com.callscribe.app.updates

import org.junit.Assert.*
import org.junit.Test
import java.io.ByteArrayInputStream
import java.net.URI
import java.security.cert.Certificate
import javax.net.ssl.HttpsURLConnection

class UpdateHttpTest {
    private val github = "https://github.com/akash-electron/CallScribe-releases/releases/download/v0.1.4/${UpdatePolicy.APK}"
    private class Response(url: URI, private val body: ByteArray = byteArrayOf(1, 2, 3),
                           private val status: Int = 200, private val location: String? = null,
                           private val size: Long = -1) : HttpsURLConnection(url.toURL()) {
        var closed = false
        override fun getResponseCode() = status
        override fun getContentLengthLong() = size
        override fun getHeaderField(name: String?) = if (name == "Location") location else null
        override fun getInputStream() = ByteArrayInputStream(body)
        override fun disconnect() { closed = true }
        override fun usingProxy() = false
        override fun connect() = Unit
        override fun getCipherSuite() = "test"
        override fun getLocalCertificates(): Array<Certificate>? = null
        override fun getServerCertificates(): Array<Certificate> = emptyArray()
    }

    @Test fun acceptsOnlyAllowedRedirectsAndClosesEveryHop() {
        val opened = mutableListOf<Response>()
        val http = UpdateHttp(connect = { url ->
            Response(url, status = if (opened.isEmpty()) 302 else 200,
                location = "https://release-assets.githubusercontent.com/update").also(opened::add)
        })
        assertArrayEquals(byteArrayOf(1, 2, 3), http.read(github, 3, 3) { it.readBytes() })
        assertEquals(2, opened.size)
        assertTrue(opened.all { it.closed })
        assertTrue(opened.none { it.instanceFollowRedirects })
    }

    @Test fun rejectsUntrustedOrCleartextRedirectBeforeConnectingToIt() {
        for (destination in listOf("http://github.com/update", "https://attacker.test/update", "http://release-assets.githubusercontent.com/update",
            "https://release-assets.githubusercontent.com.evil.test/update")) {
            var requests = 0
            val http = UpdateHttp(connect = { url -> requests++; Response(url, status = 302, location = destination) })
            assertThrows(IllegalArgumentException::class.java) { http.read(github, 10) { it.readBytes() } }
            assertEquals(1, requests)
        }
    }

    @Test fun apiRedirectCannotChangeTheApiOriginOrEndpoint() {
        var requests = 0
        val http = UpdateHttp(connect = { url -> requests++; Response(url, status = 302, location = github) })
        assertThrows(IllegalArgumentException::class.java) { http.text(UpdatePolicy.LATEST_URL, 100) }
        assertEquals(1, requests)
    }

    @Test fun enforcesDeclaredAndStreamedSizeLimitsAndRejectsTruncation() {
        for ((cap, expected, declared) in listOf(Triple(2L, null, -1L), Triple(3L, 4L, -1L),
            Triple(3L, 2L, -1L), Triple(3L, null, 4L), Triple(3L, 3L, 2L))) {
            lateinit var response: Response
            val http = UpdateHttp(connect = { url -> Response(url, size = declared).also { response = it } })
            assertThrows(IllegalArgumentException::class.java) { http.read(github, cap, expected) { it.readBytes() } }
            assertTrue(response.closed)
        }
    }

    @Test fun activityGuardIsRecheckedDuringStreamingAndConnectionIsClosedOnDeferral() {
        var guards = 0
        lateinit var response: Response
        val http = UpdateHttp(guard = { if (++guards == 3) throw UpdateDeferred() },
            connect = { url -> Response(url).also { response = it } })
        assertThrows(UpdateDeferred::class.java) { http.read(github, 3) { input -> input.read(); input.read() } }
        assertTrue(response.closed)
    }
}
