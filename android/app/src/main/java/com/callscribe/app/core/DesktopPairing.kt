package com.callscribe.app.core

import org.json.JSONObject
import java.net.URI
import java.security.MessageDigest
import java.security.cert.X509Certificate

object CertificateFingerprint {
    fun normalize(raw: String): String {
        require(raw.trim().matches(Regex("(?:[0-9a-fA-F]{64}|[0-9a-fA-F]{2}(?::[0-9a-fA-F]{2}){31})"))) { "Enter the 64-digit SHA-256 certificate fingerprint" }
        return raw.trim().replace(":", "").uppercase().chunked(2).joinToString(":")
    }

    fun matches(expected: String, der: ByteArray): Boolean {
        val pin = normalize(expected).replace(":", "").chunked(2).map { it.toInt(16).toByte() }.toByteArray()
        return MessageDigest.isEqual(pin, MessageDigest.getInstance("SHA-256").digest(der))
    }
}

data class DesktopPairing private constructor(val address: String, val token: String, val sha256: String) {
    val host: String get() = URI(address).host

    companion object {
        fun manual(address: String, token: String, fingerprint: String): DesktopPairing {
            require(token.isNotBlank() && token.length <= 4096 && token.none { it.code < 32 || it.code == 127 }) { "A valid desktop token is required" }
            return DesktopPairing(ApiUrlBuilder.normalizeBase(address), token, CertificateFingerprint.normalize(fingerprint))
        }

        fun fromQr(payload: String): DesktopPairing {
            require(payload.length <= 8192) { "Invalid pairing QR" }
            val json = JSONObject(payload)
            require(json.getInt("v") == 1) { "Unsupported pairing QR version" }
            val host = json.getString("host")
            require(host.isNotBlank() && host.none { it.isWhitespace() || it in "/@?#\\" } && !host.contains("://")) { "Invalid pairing host" }
            val port = json.getInt("port")
            require(port in 1..65535) { "Invalid pairing port" }
            val hostPart = if (':' in host && !host.startsWith('[')) "[$host]" else host
            return manual("https://$hostPart:$port", json.getString("token"), json.getString("sha256"))
        }
    }
}
