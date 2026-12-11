package com.callscribe.app.shizuku

import android.media.MediaMuxer
import android.os.Binder
import android.os.Bundle
import android.os.IBinder
import android.os.ParcelFileDescriptor
import android.os.Process
import androidx.annotation.Keep
import com.callscribe.app.core.ShizukuSources
import com.callscribe.app.recording.PcmAacRecorder
import kotlin.system.exitProcess

/** Instantiated by Shizuku via app_process, never as an Android application Service. */
@Keep
class ShellRecorderService : IShellRecorder.Stub() {
    private var capture: PcmAacRecorder? = null
    private var output: ParcelFileDescriptor? = null
    private var source = -1
    private var owner: IBinder? = null
    private val ownerDeath = IBinder.DeathRecipient { synchronized(this) { stopInternal() } }
    private var startedAt = 0L
    private var startError: String? = null

    @Synchronized
    override fun start(sources: IntArray, output: ParcelFileDescriptor, sampleRate: Int, owner: IBinder): Bundle {
        stopInternal()
        startError = null
        if (Process.myUid() != 2000 || sampleRate !in listOf(44_100, 48_000) || sources.isEmpty() || sources.any { !ShizukuSources.isShizuku(it) }) {
            output.close()
            startError = "Invalid shell recording configuration; connect built-in or advanced call audio"
            return status()
        }
        try {
            check(android.system.Os.fstat(output.fileDescriptor).let { android.system.OsConstants.S_ISREG(it.st_mode) }) {
                "Output descriptor must be a regular app-owned audio file"
            }
        } catch (failure: Exception) {
            output.close()
            startError = "Shell audio source is unavailable. Check call audio connection and try another source."
            return status()
        }
        this.owner = owner
        this.output = output
        try {
            owner.linkToDeath(ownerDeath, 0)
            // Clear the incoming app uid while framework services check the shell's attribution.
            val identity = Binder.clearCallingIdentity()
            try {
                val context = ShellAudioContext.create()
                for (candidate in sources.distinct()) {
                    val encoder = PcmAacRecorder(sampleRate, {
                        ShellAudioInput.open(context, candidate, sampleRate)
                    }, {
                        android.system.Os.ftruncate(output.fileDescriptor, 0)
                        android.system.Os.lseek(output.fileDescriptor, 0, android.system.OsConstants.SEEK_SET)
                        MediaMuxer(output.fileDescriptor, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
                    })
                    capture = encoder
                    if (encoder.start()) {
                        source = candidate
                        startedAt = android.os.SystemClock.elapsedRealtime()
                        return status()
                    }
                    startError = encoder.error ?: "Shell audio source failed"
                    encoder.stop()
                    check(encoder.isTerminated) { "Previous shell source is still stopping" }
                }
            } finally { Binder.restoreCallingIdentity(identity) }
        } catch (failure: Exception) {
            startError = "Shell audio source is unavailable. Check call audio connection and try another source."
        }
        capture?.stop()
        capture = null
        detachOwner()
        this.output?.close()
        this.output = null
        return status()
    }

    @Synchronized override fun getStatus(): Bundle = status()

    @Synchronized override fun stop(): Bundle {
        capture?.stop()
        val result = status()
        stopInternal()
        return result
    }

    @Synchronized override fun destroy() {
        stopInternal()
        exitProcess(0)
    }

    private fun status() = Bundle().apply {
        putBoolean("started", capture?.started == true)
        putBoolean("running", capture?.isRunning == true)
        putBoolean("hasAudio", capture?.hasAudio == true)
        putInt("source", source)
        putInt("peak", capture?.peak ?: 0)
        putInt("level", capture?.level ?: 0)
        putInt("themPeak", capture?.themPeak ?: 0)
        putBoolean("remoteMeterAvailable", capture?.remoteMeterAvailable == true)
        putLong("elapsedMs", if (startedAt == 0L) 0 else android.os.SystemClock.elapsedRealtime() - startedAt)
        putString("error", capture?.error ?: if (capture?.started == true) null else startError)
    }

    private fun stopInternal() {
        capture?.stop()
        capture = null
        runCatching { output?.close() }
        output = null
        detachOwner()
        source = -1
        startedAt = 0
    }

    private fun detachOwner() {
        runCatching { owner?.unlinkToDeath(ownerDeath, 0) }
        owner = null
    }
}
