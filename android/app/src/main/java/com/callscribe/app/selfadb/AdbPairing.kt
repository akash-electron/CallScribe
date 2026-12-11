// SPDX-License-Identifier: Apache-2.0
// Wire protocol: Android Open Source Project, adb/pairing_{auth,connection} (Apache-2.0).
package com.callscribe.app.selfadb

import org.conscrypt.Conscrypt
import java.io.DataInputStream
import java.io.DataOutputStream
import java.security.cert.X509Certificate
import javax.crypto.Cipher
import javax.crypto.Mac
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

internal data class AdbPairingResult(val certificatePin: ByteArray, val guid: String)

internal object AdbPairing {
    fun pair(port: Int, code: CharArray, identity: AdbIdentity, phase: (SelfAdbFailure) -> Unit = {}): AdbPairingResult {
        require(code.size == 6 && code.all { it in '0'..'9' })
        phase(SelfAdbFailure.PAIRING_TLS)
        AdbTls.tcp(port).use { raw -> AdbTls.wrap(raw, port, identity, null).use { tls ->
            val exporter = Conscrypt.exportKeyingMaterial(tls, "adb-label\u0000", null, 64)
            val password = ByteArray(6 + exporter.size)
            repeat(6) { password[it] = code[it].code.toByte() }
            exporter.copyInto(password, 6); exporter.fill(0)
            try {
                phase(SelfAdbFailure.PAIRING_SPAKE2)
                Spake2(password).use { spake ->
                    val input = DataInputStream(tls.inputStream)
                    val output = DataOutputStream(tls.outputStream)
                    write(output, 0, spake.message)
                    val material = spake.finish(read(input, 0))
                    val key = hkdf(material); material.fill(0)
                    try {
                        phase(SelfAdbFailure.PAIRING_PEER_INFO)
                        val info = ByteArray(8192)
                        identity.adbPublicKey().copyInto(info, 1)
                        write(output, 1, crypt(Cipher.ENCRYPT_MODE, key, info))
                        val peer = crypt(Cipher.DECRYPT_MODE, key, read(input, 1))
                        require(peer.size == 8192 && peer[0].toInt() in 0..1)
                        val guid = peer.copyOfRange(1, 129).takeWhile { it != 0.toByte() }.toByteArray().toString(Charsets.UTF_8)
                        peer.fill(0)
                        return AdbPairingResult(AdbTls.fingerprint(tls.session.peerCertificates[0] as X509Certificate), guid)
                    } finally { key.fill(0) }
                }
            } finally { password.fill(0); code.fill('\u0000') }
        } }
    }
    private fun write(output: DataOutputStream, type: Int, payload: ByteArray) {
        output.writeByte(1); output.writeByte(type); output.writeInt(payload.size); output.write(payload); output.flush()
    }
    internal fun read(input: DataInputStream, expectedType: Int): ByteArray {
        require(input.readUnsignedByte() == 1 && input.readUnsignedByte() == expectedType)
        val size = input.readInt(); require(size in 1..16384)
        return ByteArray(size).also(input::readFully)
    }
    private fun hkdf(material: ByteArray): ByteArray {
        val mac = Mac.getInstance("HmacSHA256")
        mac.init(SecretKeySpec(ByteArray(32), "HmacSHA256"))
        val prk = mac.doFinal(material)
        return try {
            mac.init(SecretKeySpec(prk, "HmacSHA256"))
            mac.doFinal("adb pairing_auth aes-128-gcm key".toByteArray() + byteArrayOf(1)).copyOf(16)
        } finally { prk.fill(0) }
    }
    private fun crypt(mode: Int, key: ByteArray, bytes: ByteArray): ByteArray = Cipher.getInstance("AES/GCM/NoPadding").run {
        init(mode, SecretKeySpec(key, "AES"), GCMParameterSpec(128, ByteArray(12)))
        doFinal(bytes)
    }
}
