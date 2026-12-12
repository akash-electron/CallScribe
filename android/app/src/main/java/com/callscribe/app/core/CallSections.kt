package com.callscribe.app.core

import com.callscribe.app.data.Recording
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

enum class CallSection { PHONE, WHATSAPP }

object CallSections {
    fun section(recording: Recording): CallSection {
        val app = CallApp.entries.find { it.name == recording.callApp }
        return if (app != null) {
            if (app == CallApp.PHONE) CallSection.PHONE else CallSection.WHATSAPP
        } else if (recording.callType == CallType.WHATSAPP) CallSection.WHATSAPP else CallSection.PHONE
    }

    fun filter(recordings: List<Recording>, section: CallSection, query: String): List<Recording> {
        val search = query.trim()
        val digits = search.filter(Char::isDigit)
        return recordings.filter { recording ->
            section(recording) == section && (search.isEmpty() ||
                listOfNotNull(recording.displayCaller, recording.callerNumber, recording.callerName, recording.callApp)
                    .any { it.contains(search, ignoreCase = true) } ||
                digits.isNotEmpty() && search.all { it.isDigit() || it in "+ ()-." } &&
                recording.caller.normalizedNumber?.filter(Char::isDigit)?.contains(digits) == true)
        }.sortedByDescending { it.createdAt }
    }

    fun groups(recordings: List<Recording>, zone: ZoneId = ZoneId.systemDefault()): Map<LocalDate, List<Recording>> =
        recordings.sortedByDescending { it.createdAt }.groupBy { Instant.ofEpochMilli(it.createdAt).atZone(zone).toLocalDate() }
}
