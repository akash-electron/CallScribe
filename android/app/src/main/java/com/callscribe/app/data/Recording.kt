package com.callscribe.app.data

import com.callscribe.app.core.CallType
import com.callscribe.app.core.AudioRouteChange

enum class RecordingStatus { RECORDED, UPLOADING, SUMMARIZED, FAILED }
enum class EnhancementStatus { NONE, PENDING, READY, FAILED }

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
    val routeTimeline: List<AudioRouteChange> = emptyList()
)
