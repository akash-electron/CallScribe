package com.callscribe.app.upload

import com.callscribe.app.core.CertificateFingerprint
import com.callscribe.app.core.DesktopPairing
import java.net.URL
import java.security.SecureRandom
import java.security.cert.CertificateException
import java.security.cert.X509Certificate
import javax.net.ssl.HttpsURLConnection
import javax.net.ssl.SSLContext
import javax.net.ssl.X509TrustManager

/** Trust only the paired leaf certificate, including a self-signed desktop certificate. */
class PinnedTrustManager(private val fingerprint: String) : X509TrustManager {
    override fun checkClientTrusted(chain: Array<out X509Certificate>?, authType: String?) = throw CertificateException("Client certificates are unsupported")
    override fun checkServerTrusted(chain: Array<out X509Certificate>?, authType: String?) {
        val leaf = chain?.firstOrNull() ?: throw CertificateException("Missing server certificate")
        leaf.checkValidity()
        if (!CertificateFingerprint.matches(fingerprint, leaf.encoded)) throw CertificateException("Desktop certificate does not match pairing")
    }
    override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
}

object PinnedDesktopClient {
    fun open(url: String, pairing: DesktopPairing): HttpsURLConnection {
        val target = URL(url)
        val base = URL(pairing.address)
        require(target.protocol == "https" && target.host == base.host && target.port == base.port) { "Unpaired desktop address" }
        val ssl = SSLContext.getInstance("TLS").apply { init(null, arrayOf(PinnedTrustManager(pairing.sha256)), SecureRandom()) }
        return (target.openConnection() as HttpsURLConnection).apply {
            sslSocketFactory = ssl.socketFactory
            // A local self-signed certificate need not contain the changing LAN IP in its SAN.
            // Host acceptance is still tied to the exact paired address AND authenticated leaf pin.
            hostnameVerifier = javax.net.ssl.HostnameVerifier { hostname, session ->
                hostname == base.host && runCatching {
                    CertificateFingerprint.matches(pairing.sha256, session.peerCertificates.first().encoded)
                }.getOrDefault(false)
            }
            instanceFollowRedirects = false
            connectTimeout = 15_000
            readTimeout = 30_000
            setRequestProperty("X-CallScribe-Token", pairing.token)
        }
    }
}
