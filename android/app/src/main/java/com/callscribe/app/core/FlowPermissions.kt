package com.callscribe.app.core

enum class FlowPermission {
    MICROPHONE, NOTIFICATIONS, PHONE, AUDIO, CONTACTS, CALL_LOG, BLUETOOTH;

    fun permission(sdk: Int): String? = when (this) {
        MICROPHONE -> "android.permission.RECORD_AUDIO"
        NOTIFICATIONS -> if (sdk >= 33) "android.permission.POST_NOTIFICATIONS" else null
        PHONE -> "android.permission.READ_PHONE_STATE"
        AUDIO -> if (sdk >= 33) "android.permission.READ_MEDIA_AUDIO" else "android.permission.READ_EXTERNAL_STORAGE"
        CONTACTS -> "android.permission.READ_CONTACTS"
        CALL_LOG -> "android.permission.READ_CALL_LOG"
        BLUETOOTH -> if (sdk >= 31) "android.permission.BLUETOOTH_CONNECT" else null
    }

    val optional: Boolean get() = this in setOf(CONTACTS, CALL_LOG, BLUETOOTH)
}

/** Permission facts never gate navigation; revocation immediately removes the checkmark. */
data class PermissionStepState(val sdk: Int, val granted: Set<FlowPermission> = emptySet()) {
    val cards: List<FlowPermission> get() = FlowPermission.entries.filter { it != FlowPermission.BLUETOOTH || sdk >= 31 }
    fun allowed(item: FlowPermission): Boolean = item in granted || item.permission(sdk) == null && item != FlowPermission.NOTIFICATIONS
    val grantedCount: Int get() = cards.count(::allowed)
    val canContinue: Boolean get() = true
}
