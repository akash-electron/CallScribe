package com.callscribe.app

import android.app.Application
import com.callscribe.app.data.AppSettings
import com.callscribe.app.data.PrivacyMaintenance
import com.callscribe.app.data.RecordingStore

class CallScribeApplication : Application() {
    override fun onCreate() {
        super.onCreate()
        // The shell recorder is a separate process and must not open the app's Keystore preferences.
        if (android.os.Process.myUid() != applicationInfo.uid) return
        PrivacyMaintenance.cleanTemporaryAudio(this, startup = true)
        RecordingStore(this).maintain(AppSettings(this).retentionDays)
        PrivacyMaintenance.schedule(this)
    }
}
