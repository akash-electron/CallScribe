package com.callscribe.app.core

enum class AutoRecordPath { PHONE_BUILT_IN, WHATSAPP_ACCESSIBILITY }
enum class AutoRecordOffReason { NO_APPS, IMPORT_DISABLED, AUDIO_PERMISSION, IMPORT_FAILED, PHONE_RECORDER, MICROPHONE, ACCESSIBILITY, CALL_RULES }

data class AutoRecordStatus(val paths: List<AutoRecordPath> = emptyList(), val reason: AutoRecordOffReason = AutoRecordOffReason.IMPORT_DISABLED) {
    val on: Boolean get() = paths.isNotEmpty()

    companion object {
        fun evaluate(
            phoneSelected: Boolean, importEnabled: Boolean, audioPermission: Boolean, phoneRecorderDetected: Boolean,
            whatsAppSelected: Boolean, accessibilityEnabled: Boolean, accessibilityHealthy: Boolean,
            microphone: Boolean, automaticRules: Boolean, importHealthy: Boolean = true
        ): AutoRecordStatus {
            val paths = buildList {
                if (phoneSelected && importEnabled && audioPermission && phoneRecorderDetected && importHealthy) add(AutoRecordPath.PHONE_BUILT_IN)
                if (whatsAppSelected && accessibilityEnabled && accessibilityHealthy && microphone && automaticRules)
                    add(AutoRecordPath.WHATSAPP_ACCESSIBILITY)
            }
            val reason = when {
                !phoneSelected && !whatsAppSelected -> AutoRecordOffReason.NO_APPS
                phoneSelected && !audioPermission && (phoneRecorderDetected || importEnabled) -> AutoRecordOffReason.AUDIO_PERMISSION
                whatsAppSelected && accessibilityEnabled && !microphone -> AutoRecordOffReason.MICROPHONE
                whatsAppSelected && accessibilityEnabled && !automaticRules -> AutoRecordOffReason.CALL_RULES
                whatsAppSelected && accessibilityEnabled && !accessibilityHealthy -> AutoRecordOffReason.ACCESSIBILITY
                phoneSelected && importEnabled && !importHealthy -> AutoRecordOffReason.IMPORT_FAILED
                phoneSelected && importEnabled && !phoneRecorderDetected -> AutoRecordOffReason.PHONE_RECORDER
                phoneSelected -> AutoRecordOffReason.IMPORT_DISABLED
                else -> AutoRecordOffReason.ACCESSIBILITY
            }
            return AutoRecordStatus(paths, reason)
        }
    }
}
