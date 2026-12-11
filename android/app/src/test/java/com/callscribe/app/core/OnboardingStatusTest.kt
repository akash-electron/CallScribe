package com.callscribe.app.core

import org.junit.Assert.*
import org.junit.Test

class OnboardingStatusTest {
    private val requiredReady = OnboardingStatus(33, microphone = true, phoneState = true, notifications = true,
        callDetection = true, batteryUnrestricted = true)

    @Test fun android13HasExactlyTheRequiredPermissionsFromTheChecklist() {
        val status = OnboardingStatus(33)
        assertEquals(setOf(SetupItemId.MICROPHONE, SetupItemId.PHONE_STATE, SetupItemId.NOTIFICATIONS,
            SetupItemId.CALL_DETECTION, SetupItemId.BATTERY), status.items.filter { it.required }.map { it.id }.toSet())
        assertEquals(5, status.requiredCount)
        assertEquals(0, status.grantedRequiredCount)
        assertEquals(0f, status.progress)
        assertFalse(status.canContinue)
        assertTrue(status.items.filter { it.required }.all { it.chip == SetupChip.NEEDED })
    }

    @Test fun olderAndroidOmitsNotificationsRatherThanCountingAnAutomaticGrant() {
        listOf(26, 30, 32).forEach { sdk ->
            val status = requiredReady.copy(sdk = sdk, notifications = false)
            assertFalse(status.items.any { it.id == SetupItemId.NOTIFICATIONS })
            assertEquals(4, status.requiredCount)
            assertEquals(4, status.grantedRequiredCount)
            assertTrue(status.canContinue)
            assertEquals(1f, status.progress)
        }
        listOf(33, 34, 36, 37).forEach { sdk -> assertEquals(5, requiredReady.copy(sdk = sdk).requiredCount) }
    }

    @Test fun optionalItemsRemainOptionalAndNeverBlockContinue() {
        assertEquals(setOf(SetupItemId.CALLER_ID, SetupItemId.CONTACTS, SetupItemId.AUTOSTART, SetupItemId.SELF_ADB, SetupItemId.SHIZUKU, SetupItemId.DESKTOP),
            requiredReady.items.filter { !it.required }.map { it.id }.toSet())
        assertTrue(requiredReady.items.filter { !it.required }.all { !it.granted && it.chip == SetupChip.OPTIONAL })
        assertTrue(requiredReady.canContinue)
        assertEquals(5, requiredReady.grantedRequiredCount)
        assertEquals(1f, requiredReady.progress)
    }

    @Test fun eachRequiredItemIndependentlyBlocksContinueAndReducesProgress() {
        listOf(
            requiredReady.copy(microphone = false), requiredReady.copy(phoneState = false),
            requiredReady.copy(notifications = false), requiredReady.copy(callDetection = false),
            requiredReady.copy(batteryUnrestricted = false)
        ).forEach { status ->
            assertEquals(4, status.grantedRequiredCount)
            assertEquals(0.8f, status.progress)
            assertFalse(status.canContinue)
        }
    }

    @Test fun optionalGrantsCannotHideMissingRequiredAccess() {
        val status = OnboardingStatus(37, callerId = true, contacts = true, autostartConfirmed = true,
            shizuku = ShizukuStatus.READY, paired = true)
        assertEquals(0, status.grantedRequiredCount)
        assertFalse(status.canContinue)
        assertEquals(0f, status.progress)
    }

    @Test fun allPermissionCombinationsHaveCorrectCountsAndContinueState() {
        for (mask in 0 until 32) {
            val status = OnboardingStatus(37, microphone = mask and 1 != 0, phoneState = mask and 2 != 0,
                notifications = mask and 4 != 0, callDetection = mask and 8 != 0, batteryUnrestricted = mask and 16 != 0)
            assertEquals(Integer.bitCount(mask), status.grantedRequiredCount)
            assertEquals(mask == 31, status.canContinue)
        }
    }

    @Test fun shizukuOnlyCountsAsGrantedWhenItIsRunningAndAuthorized() {
        ShizukuStatus.entries.forEach { value ->
            val item = requiredReady.copy(shizuku = value).items.single { it.id == SetupItemId.SHIZUKU }
            assertFalse(item.required)
            assertEquals(value == ShizukuStatus.READY, item.granted)
        }
    }

    @Test fun autostartNeedsExplicitConfirmationAndUsesDoneChip() {
        assertEquals(SetupChip.OPTIONAL, requiredReady.items.single { it.id == SetupItemId.AUTOSTART }.chip)
        val confirmed = requiredReady.copy(autostartConfirmed = true).items.single { it.id == SetupItemId.AUTOSTART }
        assertEquals(SetupChip.DONE, confirmed.chip)
        assertFalse(confirmed.required)
    }

    @Test fun onlyActualTransitionsProduceGrantFeedback() {
        val before = OnboardingStatus(37)
        val after = before.copy(microphone = true, callDetection = true, paired = true)
        assertEquals(listOf(SetupItemId.MICROPHONE, SetupItemId.CALL_DETECTION, SetupItemId.DESKTOP), after.newlyGrantedSince(before))
        assertTrue(after.newlyGrantedSince(after).isEmpty())
        assertTrue(before.newlyGrantedSince(after).isEmpty())
    }

    @Test fun revokedAccessImmediatelyBlocksContinueAgain() {
        val revoked = requiredReady.copy(callDetection = false)
        assertFalse(revoked.canContinue)
        assertEquals(SetupChip.NEEDED, revoked.items.single { it.id == SetupItemId.CALL_DETECTION }.chip)
        assertEquals(listOf(SetupItemId.CALL_DETECTION), requiredReady.newlyGrantedSince(revoked))
    }

    @Test fun permissionDialogIsUsedForFirstRequestAndRecoverableDenial() {
        assertEquals(PermissionDestination.DIALOG, permissionDestination(false, false, false))
        assertEquals(PermissionDestination.DIALOG, permissionDestination(false, true, true))
    }

    @Test fun permanentlyDeniedAndAlreadyGrantedPermissionsOpenAppInfo() {
        assertEquals(PermissionDestination.APP_INFO, permissionDestination(false, true, false))
        assertEquals(PermissionDestination.APP_INFO, permissionDestination(true, false, false))
        assertEquals(PermissionDestination.APP_INFO, permissionDestination(true, true, true))
    }
}
