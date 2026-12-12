package com.callscribe.app.core

import com.callscribe.app.data.Recording
import org.junit.Assert.*
import org.junit.Test
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

class CallSectionsTest {
    @Test fun separatesSimImportsAndLegacyCallsFromEveryVoipAppEvenWithOldCallTypeMetadata() {
        val recordings = CallApp.entries.map { Recording(it.name, "", 1, callApp = it.name) } +
            listOf(Recording("legacy-phone", "", 1), Recording("legacy-voip", "", 1, callType = CallType.WHATSAPP),
                Recording("import", "", 1, callApp = "PHONE", importedFileName = "call.m4a"))
        assertEquals(setOf("PHONE", "legacy-phone", "import"), CallSections.filter(recordings, CallSection.PHONE, "").map { it.id }.toSet())
        assertEquals(setOf("WHATSAPP", "WHATSAPP_BUSINESS", "TELEGRAM", "MEET", "SIGNAL", "legacy-voip"),
            CallSections.filter(recordings, CallSection.WHATSAPP, "").map { it.id }.toSet())
    }

    @Test fun searchesNamesAndFormattedNumbersWithinTheChosenSectionAndOrdersNewestFirst() {
        val calls = listOf(Recording("old", "", 1, callApp = "PHONE", callerName = "Priya", callerNumber = "+919876543210"),
            Recording("new", "", 2, callApp = "PHONE", callerName = "PRIYA", callerNumber = "+919876543210"),
            Recording("voip", "", 3, callApp = "WHATSAPP", callerName = "Priya"))
        assertEquals(listOf("new", "old"), CallSections.filter(calls, CallSection.PHONE, " priya ").map { it.id })
        assertEquals(2, CallSections.filter(calls, CallSection.PHONE, "+91 98765").size)
        assertTrue(CallSections.filter(calls, CallSection.PHONE, "missing").isEmpty())
    }

    @Test fun groupsByLocalCalendarDateAcrossMidnight() {
        val calls = listOf(Recording("after", "", Instant.parse("2026-12-11T19:00:00Z").toEpochMilli()),
            Recording("before", "", Instant.parse("2026-12-11T18:00:00Z").toEpochMilli()))
        assertEquals(listOf(LocalDate.parse("2026-12-12"), LocalDate.parse("2026-12-11")),
            CallSections.groups(calls, ZoneId.of("Asia/Kolkata")).keys.toList())
    }
}
