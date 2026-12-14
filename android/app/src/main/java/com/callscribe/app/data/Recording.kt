package com.callscribe.app.data

import com.callscribe.app.core.CallType
import com.callscribe.app.core.AudioRouteChange
import com.callscribe.app.core.CallerIdentity
import com.callscribe.app.core.CallerLabels

enum class RecordingStatus { RECORDED, UPLOADING, SUMMARIZED, FAILED }
enum class EnhancementStatus { NONE, PENDING, READY, FAILED }
enum class SummaryEngine { OFFLINE, CLOUD, DESKTOP }
enum class SummaryState { NONE, QUEUED, TRANSCRIBING, SUMMARIZING, DONE, FAILED }

data class Recording(
    val id: String,
    val filePath: String,
    val createdAt: Long,
    val durationMs: Long = 0L,
    val source: Int = 6,
    val status: RecordingStatus = RecordingStatus.RECORDED,
    val noteId: String? = null,
    val summary: String? = null,
    val transcript: String? = null,
    val error: String? = null,
    val callType: CallType = CallType.PHONE,
    val captureNote: String? = null,
    val fallbackReason: String? = null,
    val peakLevel: Int = 0,
    val themPeakLevel: Int = 0,
    val callerLabel: String = "Unknown caller",
    val callApp: String? = null,
    val audioDeleted: Boolean = false,
    val actionChecks: Map<String, Boolean> = emptyMap(),
    val enhancedFilePath: String? = null,
    val enhancementStatus: EnhancementStatus = EnhancementStatus.NONE,
    val earbudsNote: String? = null,
    val routeTimeline: List<AudioRouteChange> = emptyList(),
    val callerName: String? = null,
    val callerNumber: String? = null,
    val importedFileName: String? = null,
    val summaryState: SummaryState = SummaryState.NONE,
    val summaryProgress: Int = 0,
    val summaryEngine: SummaryEngine? = null,
    val title: String? = null
) {
    val caller: CallerIdentity get() = CallerIdentity(callerNumber, callerName).keepFirstGood(
        if (callerLabel == "Manual recording") CallerIdentity() else CallerLabels.identity(callerLabel))
    val displayCaller: String get() = if (callerLabel == "Manual recording") callerLabel else caller.label
    val secondaryCallerNumber: String? get() = caller.normalizedNumber?.takeIf { caller.normalizedName != null }

    fun withCaller(identity: CallerIdentity): Recording = copy(callerLabel = identity.label,
        callerName = identity.name?.takeIf { identity.normalizedName != null }, callerNumber = identity.normalizedNumber)
}
