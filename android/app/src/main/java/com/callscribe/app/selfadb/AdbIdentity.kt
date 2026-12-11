package com.callscribe.app.selfadb

import android.content.Context
import android.util.Base64
import com.callscribe.app.data.SecureStorage
import java.math.BigInteger
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.*
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate
import java.security.interfaces.RSAPublicKey
import java.security.spec.PKCS8EncodedKeySpec
import java.text.SimpleDateFormat
import java.util.*

/** PKCS8 identity is encrypted with the app's Android Keystore master key, excluded from backup. */
internal class AdbIdentity private constructor(val privateKey: PrivateKey, val certificate: X509Certificate) {
    val publicKey: RSAPublicKey get() = certificate.publicKey as RSAPublicKey
    fun adbPublicKey(): ByteArray {
        val n = publicKey.modulus
        fun little(value: BigInteger, size: Int): ByteArray = value.toByteArray().reversedArray().copyOf(size)
        val word = BigInteger.ONE.shiftLeft(32)
        val output = ByteBuffer.allocate(524).order(ByteOrder.LITTLE_ENDIAN)
            .putInt(64).putInt(word.subtract(n.modInverse(word)).toInt())
            .put(little(n, 256)).put(little(BigInteger.ONE.shiftLeft(4096).mod(n), 256)).putInt(publicKey.publicExponent.toInt()).array()
        return (Base64.encodeToString(output, Base64.NO_WRAP) + " callscribe@localhost\u0000").toByteArray(Charsets.UTF_8)
    }

    companion object {
        @Synchronized fun load(context: Context): AdbIdentity {
            val prefs = SecureStorage.preferences(context, "self-adb")
            val storedKey = prefs.getString("private-key", null)
            val storedCertificate = prefs.getString("certificate", null)
            if (storedKey != null || storedCertificate != null) {
                check(storedKey != null && storedCertificate != null)
                val encoded = Base64.decode(storedKey, Base64.NO_WRAP)
                try {
                    return AdbIdentity(KeyFactory.getInstance("RSA").generatePrivate(PKCS8EncodedKeySpec(encoded)),
                        CertificateFactory.getInstance("X.509").generateCertificate(Base64.decode(storedCertificate, Base64.NO_WRAP).inputStream()) as X509Certificate)
                } finally { encoded.fill(0) }
            }
            val pair = KeyPairGenerator.getInstance("RSA").apply { initialize(2048, SecureRandom()) }.generateKeyPair()
            val certificate = selfSigned(pair)
            val encoded = pair.private.encoded
            try {
                check(prefs.edit().putString("private-key", Base64.encodeToString(encoded, Base64.NO_WRAP))
                    .putString("certificate", Base64.encodeToString(certificate.encoded, Base64.NO_WRAP)).commit())
            } finally { encoded.fill(0) }
            return AdbIdentity(pair.private, certificate)
        }

        /** Minimal DER X.509 certificate; avoids a large certificate-generation dependency. */
        internal fun selfSigned(pair: KeyPair): X509Certificate {
            fun der(tag: Int, bytes: ByteArray): ByteArray {
                val length = if (bytes.size < 128) byteArrayOf(bytes.size.toByte()) else {
                    val size = BigInteger.valueOf(bytes.size.toLong()).toByteArray().dropWhile { it == 0.toByte() }.toByteArray()
                    byteArrayOf((128 + size.size).toByte()) + size
                }
                return byteArrayOf(tag.toByte()) + length + bytes
            }
            fun seq(vararg values: ByteArray) = der(0x30, values.fold(byteArrayOf()) { acc, bytes -> acc + bytes })
            val algorithm = seq(der(6, byteArrayOf(0x2a, 0x86.toByte(), 0x48, 0x86.toByte(), 0xf7.toByte(), 0x0d, 1, 1, 11)), der(5, byteArrayOf()))
            val name = seq(der(0x31, seq(der(6, byteArrayOf(0x55, 4, 3)), der(0x0c, "CallScribe local ADB".toByteArray()))))
            val formatter = SimpleDateFormat("yyMMddHHmmss'Z'", Locale.ROOT).apply { timeZone = TimeZone.getTimeZone("UTC") }
            val now = System.currentTimeMillis()
            val validity = seq(der(0x17, formatter.format(Date(now - 86_400_000)).toByteArray()),
                der(0x17, formatter.format(Date(now + 10L * 365 * 86_400_000)).toByteArray()))
            val tbs = seq(der(0xa0, der(2, byteArrayOf(2))), der(2, BigInteger(128, SecureRandom()).abs().add(BigInteger.ONE).toByteArray()),
                algorithm, name, validity, name, pair.public.encoded)
            val signature = Signature.getInstance("SHA256withRSA").apply { initSign(pair.private); update(tbs) }.sign()
            return CertificateFactory.getInstance("X.509").generateCertificate(seq(tbs, algorithm, der(3, byteArrayOf(0) + signature)).inputStream()) as X509Certificate
        }
    }
}
