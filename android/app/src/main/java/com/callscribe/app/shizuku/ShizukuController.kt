package com.callscribe.app.shizuku

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import com.callscribe.app.core.ShizukuStatus
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.StateFlow
import rikka.shizuku.Shizuku

/** Binder/permission listeners provide live updates; refresh also checks installation on resume. */
class ShizukuController(private val context: Context) : AutoCloseable {
    private val mutableStatus = MutableStateFlow<ShizukuStatus>(ShizukuController.status(context))
    val status: StateFlow<ShizukuStatus> = mutableStatus.asStateFlow()
    private val received = Shizuku.OnBinderReceivedListener { refresh() }
    private val dead = Shizuku.OnBinderDeadListener { refresh() }
    private val permission = Shizuku.OnRequestPermissionResultListener { _, _ -> refresh() }

    init {
        Shizuku.addBinderReceivedListenerSticky(received)
        Shizuku.addBinderDeadListener(dead)
        Shizuku.addRequestPermissionResultListener(permission)
    }

    fun refresh() { mutableStatus.value = ShizukuController.status(context) }

    fun requestPermission(): String? = try {
        refresh()
        when (status.value) {
            ShizukuStatus.READY -> null
            ShizukuStatus.NOT_INSTALLED -> "Install Shizuku first."
            ShizukuStatus.NOT_RUNNING -> "Start Shizuku using Wireless debugging, then come back."
            ShizukuStatus.PERMISSION_NEEDED -> {
                if (Shizuku.isPreV11()) "Update Shizuku to version 11 or later."
                else if (Shizuku.shouldShowRequestPermissionRationale()) "Allow CallScribe in Shizuku → Authorized applications."
                else { Shizuku.requestPermission(731); null }
            }
        }
    } catch (_: RuntimeException) {
        refresh()
        "Shizuku disconnected. Open Shizuku and start it again."
    }

    fun openApp(): String? = try {
        val intent = context.packageManager.getLaunchIntentForPackage(PACKAGE)
        if (intent == null) install() else {
            context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            null
        }
    } catch (_: RuntimeException) { "Could not open Shizuku. Open it from your launcher." }

    fun install(): String? = try {
        context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://shizuku.rikka.app/download/"))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        null
    } catch (_: RuntimeException) { "Open https://shizuku.rikka.app/download/ in your browser to install Shizuku." }

    override fun close() {
        Shizuku.removeBinderReceivedListener(received)
        Shizuku.removeBinderDeadListener(dead)
        Shizuku.removeRequestPermissionResultListener(permission)
    }

    companion object {
        const val PACKAGE = "moe.shizuku.privileged.api"

        fun status(context: Context): ShizukuStatus {
            if (!com.callscribe.app.data.AppSettings(context).labEnabled) return ShizukuStatus.NOT_INSTALLED
            val running = runCatching { Shizuku.pingBinder() }.getOrDefault(false)
            val installed = runCatching { context.packageManager.getApplicationInfo(PACKAGE, 0); true }.getOrDefault(false)
            val granted = running && runCatching {
                !Shizuku.isPreV11() && Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED
            }.getOrDefault(false)
            return ShizukuStatus.from(installed, running, granted)
        }
    }
}
