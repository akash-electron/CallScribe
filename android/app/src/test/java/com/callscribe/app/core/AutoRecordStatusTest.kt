package com.callscribe.app.core

import org.junit.Assert.*
import org.junit.Test

class AutoRecordStatusTest {
    private fun status(phone: Boolean = true, imported: Boolean = true, permission: Boolean = true,
                       detected: Boolean = true, whatsapp: Boolean = true, accessibility: Boolean = true,
                       healthy: Boolean = true, mic: Boolean = true, rules: Boolean = true) =
        AutoRecordStatus.evaluate(phone, imported, permission, detected, whatsapp, accessibility, healthy, mic, rules)

    @Test fun eachActivePathIsReportedIndependently() {
        assertEquals(listOf(AutoRecordPath.PHONE_BUILT_IN, AutoRecordPath.WHATSAPP_ACCESSIBILITY), status().paths)
        assertEquals(listOf(AutoRecordPath.PHONE_BUILT_IN), status(accessibility = false).paths)
        assertEquals(listOf(AutoRecordPath.WHATSAPP_ACCESSIBILITY), status(imported = false).paths)
        assertTrue(status(accessibility = false, mic = false).on)
    }

    @Test fun normalSetupNeverClaimsAutoRecordWithoutAnActivePath() {
        assertFalse(status(imported = false, accessibility = false).on)
        assertEquals(AutoRecordOffReason.IMPORT_DISABLED, status(imported = false, accessibility = false).reason)
        assertEquals(AutoRecordOffReason.AUDIO_PERMISSION, status(permission = false, accessibility = false).reason)
        assertEquals(AutoRecordOffReason.PHONE_RECORDER, status(detected = false, accessibility = false).reason)
        assertEquals(AutoRecordOffReason.NO_APPS, status(phone = false, whatsapp = false).reason)
    }

    @Test fun disconnectedServiceOrMissingMicDoesNotProduceAWhatsAppChip() {
        assertFalse(status(phone = false, healthy = false).on)
        assertEquals(AutoRecordOffReason.ACCESSIBILITY, status(phone = false, healthy = false).reason)
        assertFalse(status(phone = false, mic = false).on)
        assertEquals(AutoRecordOffReason.MICROPHONE, status(phone = false, mic = false).reason)
        assertFalse(status(phone = false, rules = false).on)
        assertEquals(AutoRecordOffReason.CALL_RULES, status(phone = false, rules = false).reason)
    }

    @Test fun importFailureIsShownAsAnImportProblemEvenWhenThePhoneRecorderExists() {
        val status = AutoRecordStatus.evaluate(true, true, true, true, false, false, false, false, true, importHealthy = false)
        assertFalse(status.on)
        assertEquals(AutoRecordOffReason.IMPORT_FAILED, status.reason)
    }

    @Test fun detectedRecorderNeedsAudioAccessEvenWhenAutomaticImportWasSkipped() {
        val skipped = status(imported = false, permission = false, accessibility = false)
        assertFalse(skipped.on)
        assertEquals(AutoRecordOffReason.AUDIO_PERMISSION, skipped.reason)
        // A working WhatsApp path must not hide the missing Phone permission.
        val whatsappOnly = status(imported = false, permission = false)
        assertEquals(listOf(AutoRecordPath.WHATSAPP_ACCESSIBILITY), whatsappOnly.paths)
        assertEquals(AutoRecordOffReason.AUDIO_PERMISSION, whatsappOnly.reason)
        assertEquals(AutoRecordOffReason.IMPORT_DISABLED,
            status(imported = false, permission = false, detected = false, accessibility = false).reason)
    }
}
