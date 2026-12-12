package com.callscribe.app.accessibility

enum class DetectionStatus {
    DISABLED, MICROPHONE_MISSING, DISCONNECTED, ACTIVE, MAY_BE_PAUSED;

    val enabled: Boolean get() = this != DISABLED
    val active: Boolean get() = this == ACTIVE || this == MAY_BE_PAUSED

    companion object {
        const val DEBOUNCE_MS = 3_000L
    }
}
