package com.callscribe.app.updates

import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.net.URI
import javax.net.ssl.HttpsURLConnection

/** Redirects are inspected before connecting, including every intermediate hop. */
class UpdateHttp(
    private val guard: () -> Unit = {},
    private val connect: (URI) -> HttpsURLConnection = { it.toURL().openConnection() as HttpsURLConnection }
) {
    private fun open(value: String, api: Boolean): HttpsURLConnection {
        var url = URI(value)
        repeat(6) {
            guard()
            if (api) require(url.toString() == UpdatePolicy.LATEST_URL) else UpdatePolicy.requireDownloadUrl(url.toString())
            val connection = connect(url)
            connection.instanceFollowRedirects = false
            connection.connectTimeout = 15_000
            connection.readTimeout = 15_000
            connection.setRequestProperty("User-Agent", "CallScribe-Android-Updater")
            connection.setRequestProperty("Accept", if (api) "application/vnd.github+json" else "application/octet-stream")
            connection.setRequestProperty("Accept-Encoding", "identity")
            try {
                val status = connection.responseCode
                if (status in setOf(301, 302, 303, 307, 308)) {
                    val location = connection.getHeaderField("Location") ?: error("Missing redirect")
                    url = url.resolve(location)
                    connection.disconnect()
                } else {
                    require(status == 200) { "Update request failed" }
                    return connection
                }
            } catch (failure: Exception) {
                connection.disconnect()
                throw failure
            }
        }
        error("Too many redirects")
    }

    fun <T> read(url: String, cap: Long, expectedSize: Long? = null, consume: (InputStream) -> T): T {
        val connection = open(url, url == UpdatePolicy.LATEST_URL)
        try {
            val declared = connection.contentLengthLong
            require(declared <= cap && (expectedSize == null || declared < 0 || declared == expectedSize)) { "Unexpected update size" }
            return connection.inputStream.use { input -> consume(object : InputStream() {
                private var total = 0L
                override fun read(): Int {
                    val one = ByteArray(1)
                    return if (read(one, 0, 1) == -1) -1 else one[0].toInt() and 255
                }
                override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
                    guard()
                    val count = input.read(buffer, offset, length)
                    if (count > 0) {
                        total += count
                        require(total <= cap && (expectedSize == null || total <= expectedSize)) { "Update exceeds size limit" }
                    } else if (count == -1) require(expectedSize == null || total == expectedSize) { "Incomplete update" }
                    return count
                }
            }) }
        } finally { connection.disconnect() }
    }

    fun text(url: String, cap: Long): String = read(url, cap) { input ->
        val bytes = ByteArrayOutputStream()
        input.copyTo(bytes)
        bytes.toString(Charsets.UTF_8.name())
    }
}
