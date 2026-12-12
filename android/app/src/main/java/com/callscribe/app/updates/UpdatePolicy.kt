package com.callscribe.app.updates

import org.json.JSONObject
import java.math.BigInteger
import java.net.URI
import java.security.MessageDigest

/** Pure update decisions; no network, Android services or installer side effects. */
object UpdatePolicy {
    const val LATEST_URL = "https://api.github.com/repos/akash-electron/CallScribe-releases/releases/latest"
    const val REPOSITORY = "https://github.com/akash-electron/CallScribe-releases"
    const val APK = "CallScribe-Android.apk"
    const val CHECKSUMS = "SHA256SUMS.txt"
    const val MAX_APK_BYTES = 200L * 1024 * 1024
    const val DAY_MS = 24L * 60 * 60 * 1000
    private val semver = Regex("v?(0|[1-9][0-9]*)\\.(0|[1-9][0-9]*)\\.(0|[1-9][0-9]*)(?:-([0-9A-Za-z-]+(?:\\.[0-9A-Za-z-]+)*))?(?:\\+[0-9A-Za-z-]+(?:\\.[0-9A-Za-z-]+)*)?")
    private val testBuild = Regex("test-[0-9]+(?:-dev)?")

    private data class Version(val numbers: List<BigInteger>, val pre: List<String>) : Comparable<Version> {
        override fun compareTo(other: Version): Int {
            numbers.zip(other.numbers).forEach { (a, b) -> if (a != b) return a.compareTo(b) }
            if (pre.isEmpty() || other.pre.isEmpty()) return when {
                pre.isEmpty() && other.pre.isEmpty() -> 0
                pre.isEmpty() -> 1
                else -> -1
            }
            pre.zip(other.pre).forEach { (a, b) ->
                val an = a.takeIf { it.all(Char::isDigit) }?.toBigInteger()
                val bn = b.takeIf { it.all(Char::isDigit) }?.toBigInteger()
                val order = when {
                    an != null && bn != null -> an.compareTo(bn)
                    an != null -> -1
                    bn != null -> 1
                    else -> a.compareTo(b)
                }
                if (order != 0) return order
            }
            return pre.size.compareTo(other.pre.size)
        }
    }

    private fun version(value: String): Version? {
        val match = semver.matchEntire(value) ?: return null
        val pre = match.groupValues[4].takeIf(String::isNotEmpty)?.split('.').orEmpty()
        if (pre.any { it.all(Char::isDigit) && it.length > 1 && it.startsWith('0') }) return null
        return Version((1..3).map { match.groupValues[it].toBigInteger() }, pre)
    }

    fun isTestBuild(current: String) = testBuild.matches(current)

    fun newer(tag: String, current: String, manual: Boolean): Boolean {
        val candidate = version(tag) ?: return false
        if (!tag.startsWith('v') || candidate.pre.isNotEmpty()) return false
        if (isTestBuild(current)) return manual
        val installed = version(current) ?: return false
        return candidate > installed
    }

    fun automaticDue(enabled: Boolean, current: String, lastAttempt: Long, now: Long): Boolean =
        enabled && !isTestBuild(current) && (lastAttempt == 0L || now - lastAttempt >= DAY_MS)

    fun deferred(serviceActive: Boolean, recording: Boolean, callOngoing: Boolean, audioTest: Boolean = false) =
        serviceActive || recording || callOngoing || audioTest

    fun requireDownloadUrl(value: String): URI {
        val uri = URI(value)
        require(uri.scheme == "https" && uri.host in setOf("github.com", "objects.githubusercontent.com", "release-assets.githubusercontent.com") &&
            uri.rawUserInfo == null && uri.rawFragment == null && uri.port in setOf(-1, 443)) { "Untrusted update URL" }
        return uri
    }

    fun checksum(manifest: String): String {
        val matches = manifest.lineSequence().mapNotNull { line ->
            Regex("([0-9a-fA-F]{64}) [ *](.+)").matchEntire(line.removeSuffix("\r"))
                ?.takeIf { it.groupValues[2] in setOf(APK, "./$APK") }?.groupValues?.get(1)?.lowercase()
        }.toList()
        require(matches.size == 1) { "No unique APK checksum" }
        return matches.single()
    }

    fun requireIdentity(installedPackage: String, archivePackage: String?, installedSigners: Set<String>, archiveSigners: Set<String>) {
        require(archivePackage == installedPackage && installedSigners.isNotEmpty() && installedSigners == archiveSigners) {
            "APK package or signing certificate mismatch"
        }
    }

    fun matchesDigest(actual: ByteArray, expected: String): Boolean = expected.matches(Regex("[0-9a-f]{64}")) &&
        MessageDigest.isEqual(actual, expected.chunked(2).map { it.toInt(16).toByte() }.toByteArray())
}

data class AndroidRelease(val tag: String, val notes: String, val size: Long) {
    val apkUrl: String get() = "$prefix${UpdatePolicy.APK}"
    val checksumUrl: String get() = "$prefix${UpdatePolicy.CHECKSUMS}"
    private val prefix: String get() = "${UpdatePolicy.REPOSITORY}/releases/download/${java.net.URLEncoder.encode(tag, "UTF-8")}/"

    fun json(): String = JSONObject().put("tag", tag).put("notes", notes).put("size", size).toString()

    companion object {
        fun fromStored(value: String): AndroidRelease {
            val json = JSONObject(value)
            val release = AndroidRelease(json.getString("tag"), json.getString("notes").take(65536), json.getLong("size"))
            require(UpdatePolicy.newer(release.tag, "0.0.0-0", false) && release.size in 1..UpdatePolicy.MAX_APK_BYTES)
            return release
        }

        fun fromApi(json: JSONObject): AndroidRelease? {
            if (json.optBoolean("draft") || json.optBoolean("prerelease")) return null
            val tag = json.optString("tag_name")
            if (!UpdatePolicy.newer(tag, "0.0.0-0", false)) return null
            val assets = json.optJSONArray("assets") ?: return null
            val selected = (0 until assets.length()).mapNotNull { assets.optJSONObject(it) }
            fun asset(name: String): JSONObject? = selected.filter { it.optString("name") == name }.singleOrNull()
            val apk = asset(UpdatePolicy.APK) ?: return null
            val checksums = asset(UpdatePolicy.CHECKSUMS) ?: return null
            val size = apk.get("size")
            require(size is Number && size !is Double && size !is Float && size.toLong() in 1..UpdatePolicy.MAX_APK_BYTES)
            val release = AndroidRelease(tag, json.optString("body").take(65536), size.toLong())
            require(apk.getString("browser_download_url") == release.apkUrl &&
                checksums.getString("browser_download_url") == release.checksumUrl) { "Assets must belong to the same release" }
            return release
        }
    }
}
