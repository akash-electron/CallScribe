package com.callscribe.app.core

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CallDetectionTest {
    @Test fun recognizesWhatsAppPackagesOnly() {
        assertTrue(CallDetection.isWhatsAppPackage("com.whatsapp"))
        assertTrue(CallDetection.isWhatsAppPackage("com.whatsapp.w4b"))
        assertFalse(CallDetection.isWhatsAppPackage("com.whatsapp.beta"))
        assertFalse(CallDetection.isWhatsAppPackage("com.android.dialer"))
    }

    @Test fun detectsActiveCallTextButNotCallHistory() {
        assertTrue(CallDetection.isOngoingWhatsAppCall("com.whatsapp", "WhatsApp Video call Mute End call"))
        assertTrue(CallDetection.isOngoingWhatsAppCall("com.whatsapp.w4b", "Voice call Speakerphone"))
        assertTrue(CallDetection.isOngoingWhatsAppCall("com.whatsapp", "वॉइस कॉल म्यूट कॉल समाप्त करें स्पीकर"))
        assertTrue(CallDetection.isOngoingWhatsAppCall("com.whatsapp.w4b", "वीडियो कॉल अनम्यूट कॉल काटें स्पीकर"))
        assertFalse(CallDetection.isOngoingWhatsAppCall("com.whatsapp", "Please call me when you are free"))
        assertFalse(CallDetection.isOngoingWhatsAppCall("com.whatsapp", "Missed call from Akash"))
        assertFalse(CallDetection.isOngoingWhatsAppCall("com.whatsapp", "Call info"))
        assertFalse(CallDetection.isOngoingWhatsAppCall("com.android.dialer", "End call"))
    }

    @Test fun phoneCallStateIsLimitedToActiveStates() {
        assertTrue(CallDetection.isPhoneCallActive("OFFHOOK"))
        assertTrue(CallDetection.isPhoneCallActive("RINGING"))
        assertFalse(CallDetection.isPhoneCallActive("IDLE"))
        assertFalse(CallDetection.isPhoneCallActive(null))
    }

    @Test fun phoneStateBroadcastRequiresActionStateAndSystemSender() {
        assertTrue(PhoneStateBroadcast.valid(PhoneStateBroadcast.ACTION, "RINGING", 1000))
        assertTrue(PhoneStateBroadcast.valid(PhoneStateBroadcast.ACTION, "IDLE", 0))
        assertTrue(PhoneStateBroadcast.valid(PhoneStateBroadcast.ACTION, "OFFHOOK", 1001))
        assertTrue(PhoneStateBroadcast.valid(PhoneStateBroadcast.ACTION, "OFFHOOK"))
        assertFalse(PhoneStateBroadcast.valid("spoofed", "RINGING", 1000))
        assertFalse(PhoneStateBroadcast.valid(PhoneStateBroadcast.ACTION, "RINGING", 20000))
        assertFalse(PhoneStateBroadcast.valid(PhoneStateBroadcast.ACTION, null))
        assertFalse(PhoneStateBroadcast.valid(null, "OFFHOOK"))
        assertFalse(PhoneStateBroadcast.valid(PhoneStateBroadcast.ACTION, "made-up-state", 1000))
    }
}
