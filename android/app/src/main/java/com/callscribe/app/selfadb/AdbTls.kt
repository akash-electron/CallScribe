package com.callscribe.app.selfadb

import org.conscrypt.Conscrypt
import java.net.InetSocketAddress
import java.net.Socket
import java.security.MessageDigest
import java.security.PrivateKey
import java.security.Principal
import java.security.cert.CertificateException
import java.security.cert.X509Certificate
import javax.net.ssl.*

/** Only loopback connections are possible. Pairing authenticates TLS via its SPAKE2 exporter binding. */
internal object AdbTls {
    private val provider by lazy { Conscrypt.newProvider() }
    fun tcp(port: Int): Socket {
        require(port in 1..65535)
        return Socket().apply { soTimeout = 10_000; tcpNoDelay = true; connect(InetSocketAddress("127.0.0.1", port), 3_000) }
    }
    fun wrap(socket: Socket, port: Int, identity: AdbIdentity, pin: ByteArray?): SSLSocket {
        val trust = object : X509TrustManager {
            override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
            override fun checkClientTrusted(chain: Array<out X509Certificate>?, authType: String?) = Unit
            override fun checkServerTrusted(chain: Array<out X509Certificate>?, authType: String?) {
                if (chain.isNullOrEmpty()) throw CertificateException("Missing local ADB certificate")
                if (pin != null && !MessageDigest.isEqual(pin, fingerprint(chain[0]))) throw CertificateException("Local ADB identity changed")
            }
        }
        val keys = object : X509ExtendedKeyManager() {
            override fun getClientAliases(type: String?, issuers: Array<out Principal>?): Array<String> = arrayOf("callscribe")
            override fun chooseClientAlias(types: Array<out String>?, issuers: Array<out Principal>?, socket: Socket?): String = "callscribe"
            override fun chooseEngineClientAlias(types: Array<out String>?, issuers: Array<out Principal>?, engine: SSLEngine?): String = "callscribe"
            override fun getServerAliases(type: String?, issuers: Array<out Principal>?): Array<String> = emptyArray()
            override fun chooseServerAlias(type: String?, issuers: Array<out Principal>?, socket: Socket?): String? = null
            override fun getCertificateChain(alias: String?): Array<X509Certificate> = arrayOf(identity.certificate)
            override fun getPrivateKey(alias: String?): PrivateKey = identity.privateKey
        }
        val context = SSLContext.getInstance("TLS", provider).apply { init(arrayOf(keys), arrayOf(trust), java.security.SecureRandom()) }
        return (context.socketFactory.createSocket(socket, "localhost", port, true) as SSLSocket).apply {
            useClientMode = true; enabledProtocols = arrayOf("TLSv1.3"); soTimeout = 10_000
            startHandshake()
        }
    }
    fun fingerprint(certificate: X509Certificate): ByteArray = MessageDigest.getInstance("SHA-256").digest(certificate.encoded)
}
