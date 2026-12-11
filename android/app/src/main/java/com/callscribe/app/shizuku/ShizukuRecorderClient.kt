package com.callscribe.app.shizuku

import android.content.ComponentName
import android.content.Context
import android.content.ServiceConnection
import android.os.Binder
import android.os.Bundle
import android.os.IBinder
import android.os.ParcelFileDescriptor
import com.callscribe.app.BuildConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import rikka.shizuku.Shizuku
import java.io.File
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

data class ShellCaptureStatus(
    val started: Boolean, val running: Boolean, val hasAudio: Boolean, val source: Int,
    val peak: Int, val themPeak: Int, val elapsedMs: Long, val error: String?, val remoteMeterAvailable: Boolean,
    val level: Int = 0
) {
    companion object {
        fun from(bundle: Bundle) = ShellCaptureStatus(
            bundle.getBoolean("started"), bundle.getBoolean("running"), bundle.getBoolean("hasAudio"), bundle.getInt("source", -1),
            bundle.getInt("peak"), bundle.getInt("themPeak"), bundle.getLong("elapsedMs"), bundle.getString("error"), bundle.getBoolean("remoteMeterAvailable"), bundle.getInt("level")
        )
    }
}

/** One connection per recording. Unbinding removes the service so it never survives the foreground owner. */
class ShizukuRecorderClient(context: Context) : ShellRecorderClient {
    override val modeLabel = "Shizuku"
    private val args = Shizuku.UserServiceArgs(ComponentName(context.packageName, ShellRecorderService::class.java.name))
        .tag("callscribe-shell-recorder").version(1).daemon(false)
        .processNameSuffix("shell_recorder").debuggable(BuildConfig.DEBUG)
    private var connection: ServiceConnection? = null
    @Volatile private var service: IShellRecorder? = null
    private val owner = Binder()

    override suspend fun bind() = withContext(Dispatchers.Main.immediate) {
        val bound = withTimeoutOrNull(6_000) {
            suspendCancellableCoroutine<Unit> { continuation ->
                val next = object : ServiceConnection {
                    override fun onServiceConnected(name: ComponentName?, binder: IBinder?) {
                        if (!continuation.isActive) return
                        if (binder?.pingBinder() != true) {
                            continuation.resumeWithException(IllegalStateException("Shizuku recorder disconnected"))
                            return
                        }
                        service = IShellRecorder.Stub.asInterface(binder)
                        continuation.resume(Unit)
                    }
                    override fun onServiceDisconnected(name: ComponentName?) {
                        service = null
                        if (continuation.isActive) continuation.resumeWithException(IllegalStateException("Shizuku recorder disconnected"))
                    }
                }
                connection = next
                continuation.invokeOnCancellation { runCatching { Shizuku.unbindUserService(args, next, true) } }
                try { Shizuku.bindUserService(args, next) }
                catch (failure: RuntimeException) { if (continuation.isActive) continuation.resumeWithException(failure) }
            }
            true
        }
        check(bound == true) { "Shizuku recorder connection timed out" }
    }

    override suspend fun start(sources: List<Int>, output: File): ShellCaptureStatus = withContext(Dispatchers.IO) {
        output.parentFile?.mkdirs()
        ParcelFileDescriptor.open(output, ParcelFileDescriptor.MODE_CREATE or ParcelFileDescriptor.MODE_TRUNCATE or ParcelFileDescriptor.MODE_READ_WRITE).use { fd ->
            ShellCaptureStatus.from(checkNotNull(service) { "Shizuku recorder disconnected" }.start(sources.toIntArray(), fd, 48_000, owner))
        }
    }

    override suspend fun status(): ShellCaptureStatus = withContext(Dispatchers.IO) {
        ShellCaptureStatus.from(checkNotNull(service) { "Shizuku recorder disconnected" }.status)
    }

    override suspend fun stop(): ShellCaptureStatus? = withContext(Dispatchers.IO) {
        runCatching { service?.stop()?.let(ShellCaptureStatus::from) }.getOrNull()
    }

    override suspend fun close() {
        stop()
        withContext(Dispatchers.Main.immediate) {
            connection?.let { runCatching { Shizuku.unbindUserService(args, it, true) } }
            connection = null
            service = null
        }
    }
}
