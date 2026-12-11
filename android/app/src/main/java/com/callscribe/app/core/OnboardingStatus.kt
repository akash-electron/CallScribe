package com.callscribe.app.core

enum class SetupItemId {
    MICROPHONE, PHONE_STATE, NOTIFICATIONS, CALL_DETECTION, BATTERY,
    CALLER_ID, CONTACTS, AUTOSTART, SELF_ADB, SHIZUKU, DESKTOP
}

enum class SetupChip { GRANTED, NEEDED, OPTIONAL, DONE }

data class SetupItem(val id: SetupItemId, val required: Boolean, val granted: Boolean) {
    val chip: SetupChip get() = when {
        granted && id == SetupItemId.AUTOSTART -> SetupChip.DONE
        granted -> SetupChip.GRANTED
        required -> SetupChip.NEEDED
        else -> SetupChip.OPTIONAL
    }
}

/** Android APIs supply the facts; this model owns requirement and progress decisions. */
data class OnboardingStatus(
    val sdk: Int,
    val microphone: Boolean = false,
    val phoneState: Boolean = false,
    val notifications: Boolean = false,
    val callDetection: Boolean = false,
    val batteryUnrestricted: Boolean = false,
    val callerId: Boolean = false,
    val contacts: Boolean = false,
    val autostartConfirmed: Boolean = false,
    val shizuku: ShizukuStatus = ShizukuStatus.NOT_INSTALLED,
    val paired: Boolean = false,
    val selfAdbReady: Boolean = false
) {
    val items: List<SetupItem> get() = buildList {
        add(SetupItem(SetupItemId.MICROPHONE, true, microphone))
        add(SetupItem(SetupItemId.PHONE_STATE, true, phoneState))
        if (sdk >= 33) add(SetupItem(SetupItemId.NOTIFICATIONS, true, notifications))
        add(SetupItem(SetupItemId.CALL_DETECTION, true, callDetection))
        add(SetupItem(SetupItemId.BATTERY, true, batteryUnrestricted))
        add(SetupItem(SetupItemId.CALLER_ID, false, callerId))
        add(SetupItem(SetupItemId.CONTACTS, false, contacts))
        add(SetupItem(SetupItemId.AUTOSTART, false, autostartConfirmed))
        if (sdk >= 30) add(SetupItem(SetupItemId.SELF_ADB, false, selfAdbReady))
        add(SetupItem(SetupItemId.SHIZUKU, false, shizuku == ShizukuStatus.READY))
        add(SetupItem(SetupItemId.DESKTOP, false, paired))
    }
    val requiredCount: Int get() = items.count { it.required }
    val grantedRequiredCount: Int get() = items.count { it.required && it.granted }
    val canContinue: Boolean get() = items.filter { it.required }.all { it.granted }
    val progress: Float get() = grantedRequiredCount.toFloat() / requiredCount

    fun newlyGrantedSince(previous: OnboardingStatus): List<SetupItemId> = items.filter { item ->
        item.granted && previous.items.any { it.id == item.id && !it.granted }
    }.map { it.id }
}

enum class PermissionDestination { DIALOG, APP_INFO }

/** An initial denial can be requested again; a permanent denial needs App info. */
fun permissionDestination(granted: Boolean, requestedBefore: Boolean, showRationale: Boolean): PermissionDestination =
    if (granted || requestedBefore && !showRationale) PermissionDestination.APP_INFO else PermissionDestination.DIALOG
