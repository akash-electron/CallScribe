package com.callscribe.app.data

import android.content.Context
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.ConscryptMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
@ConscryptMode(ConscryptMode.Mode.OFF)
class ThemeSettingsTest {
    private val context: Context get() = RuntimeEnvironment.getApplication()

    @Before fun settingsBoundary() {
        val field = SecureStorage::class.java.getDeclaredField("preferences").apply { isAccessible = true }
        @Suppress("UNCHECKED_CAST")
        val cache = field.get(null) as MutableMap<String, android.content.SharedPreferences>
        cache["settings"] = context.getSharedPreferences("theme-settings", Context.MODE_PRIVATE)
            .also { it.edit().clear().commit() }
    }

    @Test fun aFreshInstallFollowsBothSystemAppearances() {
        val mode = AppSettings(context).themeMode
        assertEquals(ThemeMode.SYSTEM, mode)
        assertFalse(mode.isDark(false))
        assertTrue(mode.isDark(true))
    }

    @Test fun explicitChoicesSurviveReloadAndIgnoreTheSystemUntilSystemIsChosen() {
        val settings = AppSettings(context)
        settings.themeMode = ThemeMode.LIGHT
        assertFalse(AppSettings(context).themeMode.isDark(true))
        settings.themeMode = ThemeMode.DARK
        assertTrue(AppSettings(context).themeMode.isDark(false))
        settings.themeMode = ThemeMode.SYSTEM
        assertEquals(ThemeMode.SYSTEM, AppSettings(context).themeMode)
    }

    @Test fun startupResourcesUseTheSavedAppearanceBeforeComposeAndSystemClearsTheOverride() {
        val manager = context.getSystemService(android.app.UiModeManager::class.java)
        val shadow = org.robolectric.Shadows.shadowOf(manager)
        val settings = AppSettings(context)
        settings.themeMode = ThemeMode.DARK
        assertEquals(android.app.UiModeManager.MODE_NIGHT_YES, shadow.applicationNightMode)
        settings.themeMode = ThemeMode.LIGHT
        assertEquals(android.app.UiModeManager.MODE_NIGHT_NO, shadow.applicationNightMode)
        settings.themeMode = ThemeMode.SYSTEM
        assertEquals(android.app.UiModeManager.MODE_NIGHT_AUTO, shadow.applicationNightMode)
    }

    @Test fun completingOrSkippingTheFirstIntroPersistsWithoutDependingOnSetupOrTheme() {
        val settings = AppSettings(context)
        assertFalse(settings.introSeen)
        settings.introSeen = true
        settings.themeMode = ThemeMode.DARK
        settings.onboardingComplete = false
        assertTrue(AppSettings(context).introSeen)
        assertFalse(AppSettings(context).onboardingComplete)
    }

    @Test fun legacyChoicesArePreservedButCannotOverrideTheNewSystemChoice() {
        val prefs = SecureStorage.preferences(context, "settings")
        prefs.edit().putBoolean("darkTheme", true).commit()
        assertEquals(ThemeMode.DARK, AppSettings(context).themeMode)
        prefs.edit().putBoolean("darkTheme", false).commit()
        assertEquals(ThemeMode.LIGHT, AppSettings(context).themeMode)
        AppSettings(context).themeMode = ThemeMode.SYSTEM
        assertFalse(prefs.contains("darkTheme"))
        assertEquals(ThemeMode.SYSTEM, AppSettings(context).themeMode)
    }

    @Test fun changingThePreferenceNotifiesAnAlreadyOpenUi() {
        val settings = AppSettings(context)
        var observed: ThemeMode? = null
        val observer = settings.observeTheme { observed = settings.themeMode }
        settings.themeMode = ThemeMode.LIGHT
        assertEquals(ThemeMode.LIGHT, observed)
        observer.close()
        settings.themeMode = ThemeMode.DARK
        assertEquals(ThemeMode.LIGHT, observed)
    }
}
