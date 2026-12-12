package com.callscribe.app

import android.app.Application
import com.callscribe.app.data.PrivacyMaintenance

class CallScribeApplication : Application() {
    override fun onCreate() {
        super.onCreate()
        // The shell recorder is a separate process and must not open the app's Keystore preferences.
        if (android.os.Process.myUid() != applicationInfo.uid) return
        com.callscribe.app.data.AppSettings(this).apply {
            syncApplicationTheme()
            migrateUiLanguage()
        }
        com.callscribe.app.recording.VendorAudioHints.restoreAbandoned(this)
        com.callscribe.app.recording.WhatsAppAudioTest.initialize(this)
        PrivacyMaintenance.cleanTemporaryAudio(this, startup = true)
        PrivacyMaintenance.schedule(this)
        com.callscribe.app.data.CallerResolution.enqueue(this)
        com.callscribe.app.accessibility.DetectionDiagnostics.initialize(this)
        com.callscribe.app.payments.LabFeatures.sync(this)
        if (com.callscribe.app.data.AppSettings(this).labEnabled) com.callscribe.app.selfadb.SelfAdbController.initialize(this)
        com.callscribe.app.importing.BuiltInRecorderImport.initialize(this)
        com.callscribe.app.updates.UpdateScheduler.initialize(this)
        com.callscribe.app.updates.UpdateInstaller.watchPending(this)
    }
}
