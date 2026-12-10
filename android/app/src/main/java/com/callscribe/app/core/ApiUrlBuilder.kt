package com.callscribe.app.core

object ApiUrlBuilder {
    fun normalizeBase(raw: String): String {
        val value = raw.trim().trimEnd('/')
        val uri = java.net.URI(if (value.contains("://")) value else "https://$value")
        require(uri.scheme == "https") { "Desktop connection requires HTTPS" }
        require(!uri.host.isNullOrBlank() && uri.rawUserInfo == null && uri.rawQuery == null && uri.rawFragment == null && uri.rawPath.isNullOrEmpty()) { "Enter a desktop host and port only" }
        require(uri.port == -1 || uri.port in 1..65535) { "Invalid desktop port" }
        return uri.toASCIIString()
    }

    fun upload(rawBase: String): String = "${normalizeBase(rawBase)}/upload"

    fun note(rawBase: String, id: String): String =
        "${normalizeBase(rawBase)}/notes/${java.net.URLEncoder.encode(id, "UTF-8")}"

    fun health(rawBase: String): String = "${normalizeBase(rawBase)}/health"
}
