package com.callscribe.app.recording

import android.content.Context
import android.content.Intent
import com.callscribe.app.accessibility.CallAccessibilityService
import com.callscribe.app.core.CallApp
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

data class MatrixTestState(
    val armed: Boolean = false, val callApp: CallApp? = null, val running: Boolean = false,
    val gain: Int = 1, val manualSpeaker: Boolean = false, val run: MatrixRun? = null, val error: String? = null
) {
    val busy: Boolean get() = armed || callApp != null || running
}

/** One explicit arming authorizes one detected WhatsApp call; navigation never starts/stops capture. */
object WhatsAppAudioTest {
    private val mutableState = MutableStateFlow(MatrixTestState())
    val state = mutableState.asStateFlow()
    val blocksRecording: Boolean get() = state.value.busy

    fun initialize(context: Context) {
        // Only this feature's abandoned private staging files; exported tests are retained.
        context.noBackupFilesDir.listFiles()?.filter {
            it.name.matches(Regex("matrix-[0-9]{8}-[0-9]{6}-[0-9]{3}-[0-9]+\\.m4a"))
        }?.forEach { it.delete() }
        mutableState.value = MatrixTestState(run = WhatsAppAudioTestStore(context).load())
    }

    fun options(gain: Int, speaker: Boolean) {
        require(gain in listOf(1, 2, 4))
        if (!blocksRecording) mutableState.value = state.value.copy(gain = gain, manualSpeaker = speaker)
    }

    fun arm() {
        check(!blocksRecording && !AudioTestSession.isActive && !RecordingService.serviceActive)
        mutableState.value = state.value.copy(armed = true, error = null)
    }

    fun cancel(context: Context) {
        mutableState.value = state.value.copy(armed = false)
        if (state.value.running) context.startService(Intent(context, WhatsAppAudioTestService::class.java).setAction(WhatsAppAudioTestService.ACTION_STOP))
    }

    fun onDetected(context: Context, app: CallApp, connected: Boolean): Boolean {
        if (app !in setOf(CallApp.WHATSAPP, CallApp.WHATSAPP_BUSINESS) || !blocksRecording) return false
        if (state.value.armed && connected) {
            mutableState.value = state.value.copy(armed = false, callApp = app, running = true, run = null, error = null)
            try {
                check(CallAccessibilityService.startAutomatic(Intent(context, WhatsAppAudioTestService::class.java)))
            } catch (_: RuntimeException) { finished("START_FAILED") }
        }
        return true // Includes matrix completion: never begin ordinary recording mid-call.
    }

    fun onCallEnded(context: Context, app: CallApp) {
        if (state.value.callApp != app) return
        mutableState.value = state.value.copy(callApp = null)
        cancel(context)
    }

    internal fun updateRun(run: MatrixRun) { mutableState.value = state.value.copy(run = run) }
    internal fun finished(error: String? = null) {
        mutableState.value = state.value.copy(running = false, manualSpeaker = false, error = error)
    }
}
