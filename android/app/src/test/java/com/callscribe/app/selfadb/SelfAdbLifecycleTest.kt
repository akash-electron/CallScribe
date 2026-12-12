package com.callscribe.app.selfadb

import android.content.Context
import android.net.ConnectivityManager
import com.callscribe.app.data.AppSettings
import com.callscribe.app.data.SecureStorage
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.ConscryptMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
@ConscryptMode(ConscryptMode.Mode.OFF)
class SelfAdbLifecycleTest {
    private val context: Context get() = RuntimeEnvironment.getApplication()
    @Before fun isolatedSettings() {
        val field = SecureStorage::class.java.getDeclaredField("preferences").apply { isAccessible = true }
        @Suppress("UNCHECKED_CAST")
        val map = field.get(null) as MutableMap<String, android.content.SharedPreferences>
        // Replace encrypted storage only in the test; Robolectric has no Android Keystore.
        for (name in listOf("settings", "self-adb")) {
            map[name] = context.getSharedPreferences("selfadb-lifecycle-$name", Context.MODE_PRIVATE)
        }
    }
    @Test fun builtInAndShizukuAreOptInSoDeveloperOptionsCanStayOff() {
        val settings = AppSettings(context)
        assertFalse(settings.selfAdbEnabled)
        assertFalse(settings.shizukuEnabled)
        assertFalse(settings.autoSpeaker)
        settings.selfAdbEnabled = true
        assertFalse(AppSettings(context).selfAdbEnabled)
        settings.labEnabled = true
        assertTrue(AppSettings(context).selfAdbEnabled)
        settings.selfAdbEnabled = false
        assertFalse(AppSettings(context).selfAdbEnabled)
        assertFalse(settings.shizukuEnabled)
    }
    @Test fun noWifiShowsFallbackStateWithoutLaunchingAHelper() {
        // Robolectric supplies a Wi-Fi network by default, so make the scenario explicit.
        shadowOf(context.getSystemService(ConnectivityManager::class.java)).clearAllNetworks()
        AppSettings(context).selfAdbEnabled = true
        AppSettings(context).labEnabled = true
        SelfAdbController.initialize(context)
        assertEquals(SelfAdbState.NEEDS_WIFI, SelfAdbController.status.value.state)
        assertNull(SelfAdbController.status.value.uid)
        assertNull(shadowOf(context as android.app.Application).nextStartedService)
    }
}
