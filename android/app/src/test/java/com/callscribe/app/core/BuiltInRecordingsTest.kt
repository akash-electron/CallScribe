package com.callscribe.app.core

import org.junit.Assert.*
import org.junit.Test
import java.time.ZoneId
import java.time.ZonedDateTime

class BuiltInRecordingsTest {
    @Test fun knownOemFoldersAreAnExplicitAllowlist() {
        val expected = listOf("Recordings/Record/Call/", "MIUI/sound_recorder/call_rec/", "Recordings/Call/",
            "Call/", "Music/Recordings/Call Recordings/", "Record/PhoneRecord/")
        assertEquals(expected, BuiltInRecordings.folders)
        expected.forEach { path ->
            assertTrue(BuiltInRecordings.matchesFolder(path))
            assertTrue(BuiltInRecordings.matchesFolder(path.lowercase()))
        }
        listOf(null, "", "Music/", "Recordings/", "Download/Call/", "Recordings/Record/Call/Other/",
            "Android/data/com.google.android.dialer/files/", "Recordings/Record/Callback/").forEach {
            assertFalse("Must skip $it", BuiltInRecordings.matchesFolder(it))
        }
    }

    @Test fun vivoFilenamePreservesContactNameAndParsesLocalDate() {
        val parsed = BuiltInRecordings.parseFilename("Test Contact 2026-12-11 15-00-00.m4a", ZoneId.of("Asia/Kolkata"))!!
        assertEquals("Test Contact", parsed.caller)
        assertEquals(ZonedDateTime.of(2026, 12, 11, 15, 0, 0, 0, ZoneId.of("Asia/Kolkata")).toInstant().toEpochMilli(), parsed.time)
        assertEquals("+91 9876543210", BuiltInRecordings.parseFilename("+91 9876543210 2026-12-11 15-00-00.m4a")!!.caller)
        assertEquals("आकाश", BuiltInRecordings.parseFilename("आकाश 2026-12-11 15-00-00.m4a")!!.caller)
    }

    @Test fun invalidOrOtherOemFilenamesUseMetadataFallback() {
        listOf("recording.m4a", "Test 2026-02-30 15-00-00.m4a", "Test 2026-12-11 25-00-00.m4a",
            " 2026-12-11 15-00-00.m4a").forEach { assertNull(BuiltInRecordings.parseFilename(it)) }
    }

    @Test fun enableCutoffIncludesTheLast24HoursAtSecondPrecisionAndStaysFixed() {
        val enabled = 200_000_999L
        val cutoff = 200_000_000L - 24 * 60 * 60 * 1_000L
        assertTrue(BuiltInRecordings.isOlder(cutoff - 1_000, enabled, false))
        assertTrue(BuiltInRecordings.isOlder(cutoff - 1_000, enabled, true))
        assertTrue(BuiltInRecordings.isOlder(0, enabled, false))
        assertFalse(BuiltInRecordings.isOlder(cutoff, enabled, false))
        assertFalse(BuiltInRecordings.isOlder(enabled - 1_000, enabled, false))
        assertFalse(BuiltInRecordings.isOlder(enabled + 1_000, enabled, false))
    }

    @Test fun sourceIdentitySurvivesMediaStoreReindexWithoutMergingDifferentFilesOrVolumes() {
        val key = BuiltInRecordings.sourceKey("external_primary", "Recordings/Record/Call/", "Test.m4a")
        assertEquals(key, BuiltInRecordings.sourceKey("external_primary", "/recordings/record/call", "Test.m4a"))
        assertNotEquals(key, BuiltInRecordings.sourceKey("external_sd", "Recordings/Record/Call/", "Test.m4a"))
        assertNotEquals(key, BuiltInRecordings.sourceKey("external_primary", "Recordings/Record/Call/", "Another.m4a"))
    }
}
