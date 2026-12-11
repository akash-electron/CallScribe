package com.callscribe.app.data

import android.app.LocaleManager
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
class AppLanguageTest {
    private val context: Context get() = RuntimeEnvironment.getApplication()

    @Before fun settingsBoundary() {
        val field = SecureStorage::class.java.getDeclaredField("preferences").apply { isAccessible = true }
        @Suppress("UNCHECKED_CAST")
        val preferences = field.get(null) as MutableMap<String, android.content.SharedPreferences>
        preferences["settings"] = context.getSharedPreferences("language-settings", Context.MODE_PRIVATE)
            .also { it.edit().clear().commit() }
    }

    @Test fun choosingHindiUpdatesTheSystemAppLocaleAndPersistsAcrossSettingsReloads() {
        AppSettings(context).uiLanguage = "hi"
        assertEquals("hi", context.getSystemService(LocaleManager::class.java).applicationLocales.toLanguageTags())
        assertEquals("hi", AppSettings(context).uiLanguage)
        AppSettings(context).uiLanguage = "en"
        assertEquals("en", context.getSystemService(LocaleManager::class.java).applicationLocales.toLanguageTags())
        assertEquals("en", AppSettings(context).uiLanguage)
    }

    @Test fun systemAppLanguagesWinsOverTheOldSavedPreference() {
        SecureStorage.preferences(context, "settings").edit().putString("uiLanguage", "en").commit()
        context.getSystemService(LocaleManager::class.java).applicationLocales = android.os.LocaleList.forLanguageTags("hi-IN")
        assertEquals("hi", AppSettings(context).uiLanguage)
    }

    @Test fun migrationKeepsAnOldChoiceButDoesNotReplayItAfterTheSystemResetsToDefault() {
        val prefs = SecureStorage.preferences(context, "settings")
        prefs.edit().putString("uiLanguage", "hi").commit()
        AppSettings(context).migrateUiLanguage()
        assertEquals("hi", AppSettings(context).uiLanguage)
        assertFalse(prefs.contains("uiLanguage"))
        context.getSystemService(LocaleManager::class.java).applicationLocales = android.os.LocaleList.getEmptyLocaleList()
        AppSettings(context).migrateUiLanguage()
        assertEquals("", AppSettings(context).uiLanguage)
    }

    @Test fun migrationPreservesASystemChoiceMadeBeforeTheUpgrade() {
        SecureStorage.preferences(context, "settings").edit().putString("uiLanguage", "en").commit()
        context.getSystemService(LocaleManager::class.java).applicationLocales = android.os.LocaleList.forLanguageTags("hi")
        AppSettings(context).migrateUiLanguage()
        assertEquals("hi", AppSettings(context).uiLanguage)
        assertFalse(SecureStorage.preferences(context, "settings").contains("uiLanguage"))
    }

    @Test fun followingTheDeviceLanguagePersistsWithoutReinstatingTheOldChoice() {
        AppSettings(context).uiLanguage = "hi"
        AppSettings(context).uiLanguage = ""
        assertTrue(context.getSystemService(LocaleManager::class.java).applicationLocales.isEmpty)
        AppSettings(context).migrateUiLanguage()
        assertEquals("", AppSettings(context).uiLanguage)
    }

    @Test @Config(sdk = [32]) fun olderAndroidPersistsLanguageWithoutFrameworkLocaleManager() {
        AppSettings(context).uiLanguage = "hi"
        assertEquals("hi", AppSettings(context).uiLanguage)
        AppSettings(context).uiLanguage = "en"
        assertEquals("en", AppSettings(context).uiLanguage)
    }
}
