package com.callscribe.app.core

import org.junit.Assert.*
import org.junit.Test

class EarbudsWarningTest {
    @Test fun bluetoothWiredUsbAndBleHeadsetsAddTheExactNoteToVoipOnly() {
        for (output in listOf(3, 4, 7, 8, 22, 26)) {
            assertEquals(EarbudsWarning.NOTE, EarbudsWarning.note(CallType.WHATSAPP, output))
            assertNull(EarbudsWarning.note(CallType.PHONE, output))
        }
    }

    @Test fun activeSpeakerOrEarpieceTakesPriorityOverLegacyConnectedHeadsetFlags() {
        for (output in listOf(1, 2, 27)) assertNull(EarbudsWarning.note(CallType.WHATSAPP, output, true))
        assertEquals(EarbudsWarning.NOTE, EarbudsWarning.note(CallType.WHATSAPP, null, true))
        assertNull(EarbudsWarning.note(CallType.WHATSAPP, null, false))
    }
}
