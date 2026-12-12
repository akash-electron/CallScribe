package com.callscribe.app

import android.app.Application
import android.app.ActivityManager
import android.os.Handler
import android.os.Looper
import android.os.Process
import androidx.work.Configuration
import com.callscribe.app.data.AppSettings
import com.callscribe.app.data.PrivacyMaintenance
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class CallScribeApplication : Application(), Configuration.Provider {
    private val startupDispatcher by lazy {
        Executors.newSingleThreadExecutor { task -> Thread({
            Process.setThreadPriority(Process.THREAD_PRIORITY_BACKGROUND)
            task.run()
        }, "CallScribe-startup") }.asCoroutineDispatcher()
    }
    private val startupScope by lazy { CoroutineScope(SupervisorJob() + startupDispatcher) }
    private val started = AtomicBoolean(false)
    private var uiStarting = false

    // No eager AndroidX Startup initializer: workers/database open on demand after the intro.
    override val workManagerConfiguration: Configuration
        get() = Configuration.Builder().build()

    override fun onCreate() {
        super.onCreate()
        // The shell recorder is a separate process and must not open the app's Keystore preferences.
        if (Process.myUid() != applicationInfo.uid) return
        // A TOP process can bind its Application before the Activity launch message arrives.
        // Only background service/worker launches may initialize without the UI completion gate.
        Handler(Looper.getMainLooper()).post {
            val state = ActivityManager.RunningAppProcessInfo()
            ActivityManager.getMyMemoryState(state)
            if (!uiStarting && state.importance >= ActivityManager.RunningAppProcessInfo.IMPORTANCE_FOREGROUND_SERVICE)
                startDeferredWork()
        }
    }

    fun onUiStarting() { uiStarting = true }

    suspend fun loadUiSettings(): AppSettings = withContext(startupDispatcher) {
        AppSettings(this@CallScribeApplication).apply {
            syncApplicationTheme()
            migrateUiLanguage()
        }
    }

    fun onUiReady(introShown: Boolean) {
        startDeferredWork()
        startupScope.launch {
            if (introShown) runCatching { AppSettings(this@CallScribeApplication).introSeen = true }
            runCatching { com.callscribe.app.news.NewsScheduler.onOpen(this@CallScribeApplication) }
        }
    }

    private fun startDeferredWork() {
        if (!started.compareAndSet(false, true)) return
        startupScope.launch {
            // Independent failures cannot suppress the remaining maintenance or block navigation.
            runCatching { com.callscribe.app.recording.VendorAudioHints.restoreAbandoned(this@CallScribeApplication) }
            runCatching { com.callscribe.app.recording.WhatsAppAudioTest.initialize(this@CallScribeApplication) }
            runCatching { PrivacyMaintenance.cleanTemporaryAudio(this@CallScribeApplication, startup = true) }
            runCatching { PrivacyMaintenance.schedule(this@CallScribeApplication) }
            runCatching { com.callscribe.app.data.CallerResolution.enqueue(this@CallScribeApplication) }
            runCatching { com.callscribe.app.accessibility.DetectionDiagnostics.initialize(this@CallScribeApplication) }
            runCatching { com.callscribe.app.payments.LabFeatures.sync(this@CallScribeApplication) }
            runCatching {
                if (AppSettings(this@CallScribeApplication).labEnabled) withContext(Dispatchers.Main.immediate) {
                    com.callscribe.app.selfadb.SelfAdbController.initialize(this@CallScribeApplication)
                }
            }
            runCatching { com.callscribe.app.importing.BuiltInRecorderImport.initialize(this@CallScribeApplication) }
            runCatching { com.callscribe.app.updates.UpdateScheduler.initialize(this@CallScribeApplication) }
            runCatching { com.callscribe.app.updates.UpdateInstaller.watchPending(this@CallScribeApplication) }
        }
    }
}
