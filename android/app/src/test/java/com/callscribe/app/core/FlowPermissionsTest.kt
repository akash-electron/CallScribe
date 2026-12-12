package com.callscribe.app.core

import org.junit.Assert.*
import org.junit.Test

class FlowPermissionsTest {
    @Test fun deniedPermissionsNeverBlockAndEveryGrantAndRevocationUpdatesTheCount() {
        for (sdk in listOf(26, 28, 31, 32, 33, 34, 37)) {
            val denied = PermissionStepState(sdk)
            assertTrue(denied.canContinue)
            val granted = denied.copy(granted = denied.cards.toSet())
            assertEquals(granted.cards.size, granted.grantedCount)
            for (item in granted.cards) {
                val revoked = granted.copy(granted = granted.granted - item)
                assertTrue(revoked.canContinue)
                if (item.permission(sdk) != null || item == FlowPermission.NOTIFICATIONS) {
                    assertFalse(revoked.allowed(item))
                    assertEquals(granted.grantedCount - 1, revoked.grantedCount)
                }
            }
        }
    }

    @Test fun mapsStorageNotificationsAndBluetoothToTheirAndroidVersions() {
        assertEquals("android.permission.READ_EXTERNAL_STORAGE", FlowPermission.AUDIO.permission(32))
        assertEquals("android.permission.READ_MEDIA_AUDIO", FlowPermission.AUDIO.permission(33))
        assertNull(FlowPermission.NOTIFICATIONS.permission(32))
        assertEquals("android.permission.POST_NOTIFICATIONS", FlowPermission.NOTIFICATIONS.permission(33))
        assertFalse(FlowPermission.BLUETOOTH in PermissionStepState(30).cards)
        assertTrue(FlowPermission.BLUETOOTH in PermissionStepState(31).cards)
        assertEquals("android.permission.BLUETOOTH_CONNECT", FlowPermission.BLUETOOTH.permission(31))
        assertTrue(FlowPermission.CONTACTS.optional && FlowPermission.CALL_LOG.optional && FlowPermission.BLUETOOTH.optional)
    }
}
