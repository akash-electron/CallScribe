package com.callscribe.app.core

import org.junit.Assert.*
import org.junit.Test

class OnboardingStatusTest {
    private val requiredReady = OnboardingStatus(33, microphone = true, notifications = true)

    @Test fun android13HasExactlyTheRequiredPermissionsFromTheChecklist() {
        val status = OnboardingStatus(33)
        assertEquals(setOf(SetupItemId.MICROPHONE, SetupItemId.NOTIFICATIONS), status.items.filter { it.required }.map { it.id }.toSet())
        assertEquals(2, status.requiredCount)
        assertEquals(0, status.grantedRequiredCount)
        assertEquals(0f, status.progress)
        assertFalse(status.canContinue)
        assertTrue(status.items.filter { it.required }.all { it.chip == SetupChip.NEEDED })
    }

    @Test fun olderAndroidOmitsNotificationsRatherThanCountingAnAutomaticGrant() {
        listOf(26, 30, 32).forEach { sdk ->
            val status = requiredReady.copy(sdk = sdk, notifications = false)
            assertFalse(status.items.any { it.id == SetupItemId.NOTIFICATIONS })
            assertEquals(1, status.requiredCount)
            assertEquals(1, status.grantedRequiredCount)
            assertTrue(status.canContinue)
            assertEquals(1f, status.progress)
        }
        listOf(33, 34, 36, 37).forEach { sdk -> assertEquals(2, requiredReady.copy(sdk = sdk).requiredCount) }
    }

    @Test fun optionalItemsRemainOptionalAndNeverBlockContinue() {
        assertEquals(setOf(SetupItemId.PHONE_STATE, SetupItemId.BATTERY, SetupItemId.CALLER_ID, SetupItemId.CONTACTS, SetupItemId.AUTOSTART, SetupItemId.DESKTOP),
            requiredReady.items.filter { !it.required }.map { it.id }.toSet())
        assertTrue(requiredReady.items.filter { !it.required }.all { !it.granted && it.chip == SetupChip.OPTIONAL })
        assertTrue(requiredReady.canContinue)
        assertEquals(2, requiredReady.grantedRequiredCount)
        assertEquals(1f, requiredReady.progress)
    }

    @Test fun eachRequiredItemIndependentlyBlocksContinueAndReducesProgress() {
        listOf(
            requiredReady.copy(microphone = false), requiredReady.copy(notifications = false)
        ).forEach { status ->
            assertEquals(1, status.grantedRequiredCount)
            assertEquals(0.5f, status.progress)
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
            assertEquals(Integer.bitCount(mask and 5), status.grantedRequiredCount)
            assertEquals(mask and 5 == 5, status.canContinue)
        }
    }

    @Test fun advancedRecordingNeverAppearsInNormalSetupOrAffectsProgress() {
        ShizukuStatus.entries.forEach { value ->
            for (enabled in listOf(false, true)) {
                val status = requiredReady.copy(shizuku = value, callDetection = enabled, selfAdbReady = enabled)
                assertEquals(requiredReady.items, status.items)
                assertTrue(status.canContinue)
                assertEquals(1f, status.progress)
            }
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
        assertEquals(listOf(SetupItemId.MICROPHONE, SetupItemId.DESKTOP), after.newlyGrantedSince(before))
        assertTrue(after.newlyGrantedSince(after).isEmpty())
        assertTrue(before.newlyGrantedSince(after).isEmpty())
    }

    @Test fun revokedAccessImmediatelyBlocksContinueAgain() {
        val revoked = requiredReady.copy(microphone = false)
        assertFalse(revoked.canContinue)
        assertEquals(SetupChip.NEEDED, revoked.items.single { it.id == SetupItemId.MICROPHONE }.chip)
        assertEquals(listOf(SetupItemId.MICROPHONE), requiredReady.newlyGrantedSince(revoked))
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
