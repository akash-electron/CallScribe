package com.callscribe.app.updates

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class UpdatePolicyTest {
    @Test fun downloadsAndChecksUseThePublicReleasesRepository() {
        assertEquals("https://api.github.com/repos/akash-electron/CallScribe-releases/releases/latest", UpdatePolicy.LATEST_URL)
        assertEquals("https://github.com/akash-electron/CallScribe-releases", UpdatePolicy.REPOSITORY)
        assertTrue(AndroidRelease("v1.2.3", "", 3).apkUrl.startsWith(UpdatePolicy.REPOSITORY + "/releases/download/"))
    }
    @Test fun comparesNumericVersionsRatherThanStrings() {
        assertTrue(UpdatePolicy.newer("v0.1.10", "0.1.9", false))
        assertTrue(UpdatePolicy.newer("v1.0.0", "v0.99.99", false))
        assertFalse(UpdatePolicy.newer("v0.1.4", "0.1.4", true))
        assertFalse(UpdatePolicy.newer("v0.1.3", "0.1.4", true))
        assertFalse(UpdatePolicy.newer("v0.1.4+build.2", "0.1.4+build.1", false))
    }

    @Test fun handlesPrereleasePrecedenceAndRefusesNonStableOrMalformedTags() {
        assertTrue(UpdatePolicy.newer("v0.1.4", "0.1.4-rc.10", false))
        assertTrue(UpdatePolicy.newer("v0.1.4", "0.1.4-dev", true))
        for (tag in listOf("0.1.5", "v0.1.5-rc.1", "v01.1.5", "v0.1", "v0.1.5/other", "v0.1.5\n")) {
            assertFalse(tag, UpdatePolicy.newer(tag, "0.1.4", true))
        }
        assertFalse(UpdatePolicy.newer("v0.1.5", "0.1.4-rc.01", true))
        assertFalse(UpdatePolicy.newer("v0.1.5", "unknown", true))
    }

    @Test fun testBuildsOnlyOfferStableReleasesOnAnExplicitManualCheck() {
        for (current in listOf("test-1", "test-999999", "test-14-dev")) {
            assertFalse(UpdatePolicy.newer("v0.1.4", current, false))
            assertTrue(UpdatePolicy.newer("v0.1.4", current, true))
            assertFalse(UpdatePolicy.newer("v0.1.4-rc.1", current, true))
        }
    }

    @Test fun automaticChecksAreOptOutAndAtMostOncePer24Hours() {
        val day = UpdatePolicy.DAY_MS
        assertTrue(UpdatePolicy.automaticDue(true, "0.1.3", 0, day))
        assertFalse(UpdatePolicy.automaticDue(true, "0.1.3", day, day * 2 - 1))
        assertTrue(UpdatePolicy.automaticDue(true, "0.1.3", day, day * 2))
        assertFalse(UpdatePolicy.automaticDue(true, "0.1.3", day, day - 1))
        assertFalse(UpdatePolicy.automaticDue(false, "0.1.3", 0, day))
        assertFalse(UpdatePolicy.automaticDue(true, "test-14", 0, day))
    }

    @Test fun checksumAcceptsStandardTextBinaryAndRelativeFilename() {
        val digest = "ab".repeat(32)
        assertEquals(digest, UpdatePolicy.checksum("${"f".repeat(64)}  desktop.dmg\n${digest.uppercase()}  ${UpdatePolicy.APK}\r\n"))
        assertEquals(digest, UpdatePolicy.checksum("$digest *${UpdatePolicy.APK}"))
        assertEquals(digest, UpdatePolicy.checksum("$digest  ./${UpdatePolicy.APK}"))
    }

    @Test fun checksumRejectsMissingMalformedAmbiguousAndDifferentFilenames() {
        val line = "${"ab".repeat(32)}  ${UpdatePolicy.APK}"
        for (manifest in listOf("", line + "\n" + line, line.replace("ab", "zz"), line + ".old", line.replace("  ", " "))) {
            assertThrows(IllegalArgumentException::class.java) { UpdatePolicy.checksum(manifest) }
        }
        assertFalse(UpdatePolicy.matchesDigest(ByteArray(32), "ab".repeat(32)))
        assertTrue(UpdatePolicy.matchesDigest(ByteArray(32), "00".repeat(32)))
    }

    @Test fun everyDownloadHopMustUseHttpsAndAnExactAllowedHost() {
        for (url in listOf("https://github.com/asset", "https://objects.githubusercontent.com/asset?token=example")) {
            UpdatePolicy.requireDownloadUrl(url)
        }
        for (url in listOf("http://github.com/asset", "https://github.com.attacker.test/asset", "https://attacker.test/asset",
            "https://github.com@attacker.test/asset", "https://user@github.com/asset", "https://github.com:444/asset",
            "https://objects.githubusercontent.com.evil.test/asset", "file:///asset")) {
            assertThrows(url, IllegalArgumentException::class.java) { UpdatePolicy.requireDownloadUrl(url) }
        }
    }

    @Test fun acceptsGithubReleaseAssetRedirectsOverHttpsOnly() {
        UpdatePolicy.requireDownloadUrl("https://release-assets.githubusercontent.com/asset?token=example")
        for (url in listOf("http://release-assets.githubusercontent.com/asset",
            "https://release-assets.githubusercontent.com.evil.test/asset", "https://user@release-assets.githubusercontent.com/asset",
            "https://release-assets.githubusercontent.com:444/asset")) {
            assertThrows(url, IllegalArgumentException::class.java) { UpdatePolicy.requireDownloadUrl(url) }
        }
    }

    @Test fun rejectsAnotherPackageMissingSignaturesOrAnySignerMismatch() {
        UpdatePolicy.requireIdentity("app", "app", setOf("a", "b"), setOf("b", "a"))
        for ((pkg, installed, archive) in listOf(Triple("other", setOf("a"), setOf("a")),
            Triple("app", setOf("a"), setOf("b")), Triple("app", emptySet(), emptySet()),
            Triple("app", setOf("a"), emptySet()), Triple("app", setOf("a", "b"), setOf("a")))) {
            assertThrows(IllegalArgumentException::class.java) { UpdatePolicy.requireIdentity("app", pkg, installed, archive) }
        }
    }

    @Test fun defersThroughoutServiceStartupRecordingCallsAndAudioTests() {
        assertFalse(UpdatePolicy.deferred(false, false, false))
        assertTrue(UpdatePolicy.deferred(true, false, false))
        assertTrue(UpdatePolicy.deferred(false, true, false))
        assertTrue(UpdatePolicy.deferred(false, false, true))
        assertTrue(UpdatePolicy.deferred(false, false, false, true))
    }

    @Test fun onlyCompleteAssetsFromTheSameReleaseAreAccepted() {
        val release = releaseJson()
        assertEquals("v0.1.4", AndroidRelease.fromApi(release)?.tag)
        assertNull(AndroidRelease.fromApi(releaseJson().put("draft", true)))
        assertNull(AndroidRelease.fromApi(releaseJson().put("prerelease", true)))
        assertNull(AndroidRelease.fromApi(releaseJson().put("assets", JSONArray())))
        val differentRelease = releaseJson().apply {
            getJSONArray("assets").getJSONObject(1).put("browser_download_url", "${UpdatePolicy.REPOSITORY}/releases/download/v0.1.3/${UpdatePolicy.CHECKSUMS}")
        }
        assertThrows(IllegalArgumentException::class.java) { AndroidRelease.fromApi(differentRelease) }
        for (size in listOf(-1L, 0L, UpdatePolicy.MAX_APK_BYTES + 1)) {
            assertThrows(IllegalArgumentException::class.java) {
                AndroidRelease.fromApi(releaseJson().apply { getJSONArray("assets").getJSONObject(0).put("size", size) })
            }
        }
        assertNull(AndroidRelease.fromApi(releaseJson().apply { getJSONArray("assets").put(getJSONArray("assets").getJSONObject(0)) }))
    }

    companion object {
        fun releaseJson() = JSONObject().put("tag_name", "v0.1.4").put("body", "First line\nSecond line\nThird line\nFourth line")
            .put("assets", JSONArray().apply {
                for (name in listOf(UpdatePolicy.APK, UpdatePolicy.CHECKSUMS)) put(JSONObject().put("name", name).put("size", 3)
                    .put("browser_download_url", "${UpdatePolicy.REPOSITORY}/releases/download/v0.1.4/$name"))
            })
    }
}
