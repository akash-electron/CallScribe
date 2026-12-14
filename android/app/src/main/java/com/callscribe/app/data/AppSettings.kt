package com.callscribe.app.data

import android.content.Context
import android.content.SharedPreferences
import com.callscribe.app.core.AudioSources
import com.callscribe.app.core.CallType
import com.callscribe.app.core.ShizukuSources
import com.callscribe.app.core.CallApp
import com.callscribe.app.core.ContactRule
import com.callscribe.app.core.AutoSummaryMode
import com.callscribe.app.core.AutoSummaryRules
import com.callscribe.app.core.SummaryOverride
import com.callscribe.app.summary.CloudConfig
import com.callscribe.app.summary.Preset
import com.callscribe.app.summary.SpeechModel
import com.callscribe.app.core.RecordingRules
import com.callscribe.app.core.RuleMode
import com.callscribe.app.core.RuleDecision
import com.callscribe.app.core.DesktopPairing
import com.callscribe.app.core.WhatsAppAudioSetup
import com.callscribe.app.core.WhatsAppRecording
import org.json.JSONArray
import org.json.JSONObject

class AppSettings(context: Context) {
    private val appContext = context.applicationContext
    private val prefs = SecureStorage.preferences(context.applicationContext, "settings")

    init {
        synchronized(prefs) {
            if (summaryUnset() && desktopAddress.isNotBlank() && runCatching { pairing() }.isSuccess) {
                prefs.edit().desktopSummaryDefaults().apply()
            }
        }
    }

    // Either saved key counts as a choice, including an explicit OFF or OFFLINE.
    private fun summaryUnset() = !prefs.contains("autoSummary") && !prefs.contains("summaryEngine")

    private fun SharedPreferences.Editor.desktopSummaryDefaults() =
        putString("autoSummary", summaryJson(AutoSummaryRules(AutoSummaryMode.ALL)))
            .putString("summaryEngine", SummaryEngine.DESKTOP.name)

    var fingerprint: String
        get() = prefs.getString("fingerprint", "").orEmpty()
        set(value) = prefs.edit().putString("fingerprint", value.trim()).apply()

    fun pairing(): DesktopPairing = DesktopPairing.manual(desktopAddress, token, fingerprint)

    fun savePairing(pairing: DesktopPairing) = synchronized(prefs) {
        val editor = prefs.edit().putString(KEY_ADDRESS, pairing.address).putString(KEY_TOKEN, pairing.token)
            .putString("fingerprint", pairing.sha256)
        if (summaryUnset()) editor.desktopSummaryDefaults()
        check(editor.commit()) { "Could not save pairing" }
    }

    var selectedApps: Set<CallApp>
        // EncryptedSharedPreferences reads an explicitly saved empty string-set as null.
        get() = if (!prefs.contains("selectedApps")) CallApp.defaults else
            prefs.getStringSet("selectedApps", emptySet()).orEmpty().mapNotNull { name -> CallApp.entries.find { it.name == name } }.toSet()
        set(value) = prefs.edit().putStringSet("selectedApps", value.map { it.name }.toSet()).apply()

    var summaryEngine: SummaryEngine
        get() = SummaryEngine.entries.find { it.name == prefs.getString("summaryEngine", null) } ?: SummaryEngine.OFFLINE
        set(value) = synchronized(prefs) { prefs.edit().putString("summaryEngine", value.name).apply() }
    var summaryCharging: Boolean
        get() = prefs.getBoolean("summaryCharging", true)
        set(value) = prefs.edit().putBoolean("summaryCharging", value).apply()
    var summaryWifi: Boolean
        get() = prefs.getBoolean("summaryWifi", true)
        set(value) = prefs.edit().putBoolean("summaryWifi", value).apply()
    var speechModel: SpeechModel
        get() = SpeechModel.entries.find { it.name == prefs.getString("speechModel", null) } ?: SpeechModel.BASE
        set(value) = prefs.edit().putString("speechModel", value.name).apply()
    var speechLanguage: String
        get() = prefs.getString("speechLanguage", null) ?: "auto"
        set(value) = prefs.edit().putString("speechLanguage", value).apply()
    var modelWifi: Boolean
        get() = prefs.getBoolean("modelWifi", true)
        set(value) = prefs.edit().putBoolean("modelWifi", value).apply()
    val cloudRevision: String get() = prefs.getString("cloudRevision", null).orEmpty()
    var cloud: CloudConfig
        get() {
            val preset = Preset.entries.find { it.name == prefs.getString("cloudPreset", null) } ?: Preset.GROQ
            return CloudConfig(preset, prefs.getString("cloudBase", preset.base).orEmpty(),
                prefs.getString("cloudModel", preset.model).orEmpty(), prefs.getString("cloudKey", null).orEmpty())
        }
        set(value) = prefs.edit().putString("cloudPreset", value.preset.name).putString("cloudBase", value.base)
            .putString("cloudModel", value.model).putString("cloudKey", value.key)
            .putString("cloudRevision", java.util.UUID.randomUUID().toString()).apply()

    var autoSummary: AutoSummaryRules
        get() {
            val json = JSONObject(prefs.getString("autoSummary", "{}").orEmpty())
            val recording = rules
            return AutoSummaryRules(AutoSummaryMode.entries.find { it.name == json.optString("mode") } ?: AutoSummaryMode.OFF,
                json.contacts("selected"), recording.excludedContacts + recording.selectedContacts)
        }
        set(value) = synchronized(prefs) { prefs.edit().putString("autoSummary", summaryJson(value)).apply() }

    private fun summaryJson(value: AutoSummaryRules) = JSONObject().put("mode", value.mode.name)
        .put("selected", contacts(value.selected)).toString()

    private fun JSONObject.contacts(key: String): List<ContactRule> {
        val array = optJSONArray(key) ?: return emptyList()
        return (0 until array.length()).mapNotNull { index -> array.optJSONObject(index)?.let { item ->
            val name = item.optString("name").takeIf(String::isNotBlank)
            val number = com.callscribe.app.core.PhoneNumbers.normalize(item.optString("number"))
            if (name == null && number == null) null else ContactRule(item.optString("id", "legacy-$index"), name, number,
                SummaryOverride.entries.find { it.name == item.optString("autoSummary") } ?: SummaryOverride.DEFAULT)
        } }
    }

    private fun contacts(entries: List<ContactRule>) = JSONArray().apply { entries.forEach {
        put(JSONObject().put("id", it.id).put("name", it.name.orEmpty()).put("number", it.number.orEmpty())
            .put("autoSummary", it.autoSummary.name))
    } }

    var rules: RecordingRules
        get() {
            val json = runCatching { JSONObject(prefs.getString("rules", "{}").orEmpty()) }.getOrDefault(JSONObject())
            val oldMode = RuleMode.entries.find { it.name == json.optString("mode") } ?: RuleMode.EVERYONE
            val legacy = if (json.optInt("schema") < 2) json.contacts("entries") else emptyList()
            return RecordingRules(
                mode = if (oldMode == RuleMode.BLOCKLIST) RuleMode.EVERYONE else oldMode,
                recordUnknown = json.optBoolean("unknown", true),
                askSeconds = json.optInt("seconds", 10).coerceIn(1, 120),
                askDefault = if (json.optString("default") == "RECORD") RuleDecision.RECORD else RuleDecision.SKIP,
                neverRecord = json.contacts("neverRecord") + if (oldMode == RuleMode.BLOCKLIST) legacy else emptyList(),
                alwaysRecord = json.contacts("alwaysRecord") + if (oldMode == RuleMode.ALLOWLIST) legacy else emptyList()
            )
        }
        set(value) {
            val json = JSONObject().put("schema", 2)
                .put("mode", if (value.mode == RuleMode.BLOCKLIST) RuleMode.EVERYONE.name else value.mode.name).put("unknown", value.recordUnknown)
                .put("seconds", value.askSeconds.coerceIn(1, 120)).put("default", value.askDefault.name)
                .put("neverRecord", contacts(value.excludedContacts)).put("alwaysRecord", contacts(value.selectedContacts))
            prefs.edit().putString("rules", json.toString()).apply()
        }

    var retentionDays: Int
        get() = prefs.getInt("retentionDays", 0)
        set(value) = prefs.edit().putInt("retentionDays", value.coerceIn(0, 3650)).apply()

    fun observeRules(onChanged: () -> Unit): AutoCloseable {
        val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
            if (key == "selectedApps" || key == "rules") onChanged()
        }
        prefs.registerOnSharedPreferenceChangeListener(listener)
        return AutoCloseable { prefs.unregisterOnSharedPreferenceChangeListener(listener) }
    }

    var desktopAddress: String
        get() = prefs.getString(KEY_ADDRESS, "") ?: ""
        set(value) = prefs.edit().putString(KEY_ADDRESS, value.trim()).apply()

    var token: String
        get() = prefs.getString(KEY_TOKEN, "") ?: ""
        set(value) = prefs.edit().putString(KEY_TOKEN, value).apply()

    var audioSource: Int
        get() = prefs.getInt(KEY_SOURCE, AudioSources.VOICE_RECOGNITION)
        set(value) = prefs.edit().putInt(KEY_SOURCE, value).apply()

    var autoSpeaker: Boolean
        get() = prefs.getBoolean(KEY_SPEAKER, false)
        set(value) = prefs.edit().putBoolean(KEY_SPEAKER, value).apply()

    var smartEnhance: Boolean
        get() = prefs.getBoolean("smartEnhance", true)
        set(value) = prefs.edit().putBoolean("smartEnhance", value).apply()

    var builtInImportEnabledAt: Long
        get() = prefs.getLong("builtInImportEnabledAt", 0L)
        set(value) { check(prefs.edit().putLong("builtInImportEnabledAt", value).commit()) }

    var shizukuEnabled: Boolean
        get() = labEnabled && prefs.getBoolean(KEY_SHIZUKU, false)
        set(value) = prefs.edit().putBoolean(KEY_SHIZUKU, value).apply()

    var selfAdbEnabled: Boolean
        get() = labEnabled && prefs.getBoolean("selfAdbEnabled", false)
        set(value) = prefs.edit().putBoolean("selfAdbEnabled", value).apply()

    /** Enabled only by seven taps on the version in About. Legacy transport flags cannot opt in. */
    var labEnabled: Boolean
        get() = prefs.getBoolean("labEnabled", false)
        set(value) {
            val editor = prefs.edit().putBoolean("labEnabled", value)
            if (!value) editor.putBoolean(KEY_SHIZUKU, false).putBoolean("selfAdbEnabled", false)
            editor.apply()
        }

    var whatsAppPaymentPaused: Boolean
        get() = prefs.getBoolean("whatsAppPaymentPaused", false)
        set(value) = prefs.edit().putBoolean("whatsAppPaymentPaused", value).apply()

    var lastPaymentPackage: String?
        get() = prefs.getString("lastPaymentPackage", null)
        set(value) = prefs.edit().putString("lastPaymentPackage", value).apply()

    var paymentAppPicks: Set<String>
        get() = prefs.getStringSet("paymentAppPicks", emptySet()).orEmpty().toSet()
        set(value) = prefs.edit().putStringSet("paymentAppPicks", value.toSet()).apply()

    var paymentReminderEnabled: Boolean
        get() = prefs.getBoolean("paymentReminderEnabled", false)
        set(value) = prefs.edit().putBoolean("paymentReminderEnabled", value).apply()

    var paymentReminderMinutes: Int
        get() = prefs.getInt("paymentReminderMinutes", 10).coerceIn(1, 120)
        set(value) = prefs.edit().putInt("paymentReminderMinutes", value.coerceIn(1, 120)).apply()

    var devOptionsWarningDismissedMask: Int
        get() = prefs.getInt("devOptionsWarningDismissedMask", 0)
        set(value) = prefs.edit().putInt("devOptionsWarningDismissedMask", value).apply()

    fun observePaymentSafety(onChanged: () -> Unit): AutoCloseable {
        val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
            if (key in setOf("whatsAppPaymentPaused", "devOptionsWarningDismissedMask", "lastPaymentPackage", "paymentAppPicks")) onChanged()
        }
        prefs.registerOnSharedPreferenceChangeListener(listener)
        return AutoCloseable { prefs.unregisterOnSharedPreferenceChangeListener(listener) }
    }

    var testCallType: CallType
        get() = CallType.fromName(prefs.getString(KEY_TEST_CALL_TYPE, null))
        set(value) = prefs.edit().putString(KEY_TEST_CALL_TYPE, value.name).apply()

    fun preferredSource(type: CallType): Int = prefs.getInt("preferredSource.${type.name}", audioSource)

    fun savedSource(type: CallType): Int? = if (prefs.contains("preferredSource.${type.name}")) preferredSource(type) else null

    fun normalSource(type: CallType): Int = if (type == CallType.WHATSAPP) whatsAppRecordingSetup.source
        else prefs.getInt("normalSource.${type.name}", audioSource)

    /** Absent until the owner explicitly chooses a matrix sample. Reading defaults never saves a choice. */
    var whatsAppAudioSetup: WhatsAppAudioSetup?
        get() = runCatching {
            val value = prefs.getString("whatsAppAudioSetup", null) ?: return null
            val json = JSONObject(value)
            WhatsAppAudioSetup(json.getInt("source"), json.getBoolean("hints"), json.getInt("gain"))
        }.getOrNull()
        set(value) {
            val editor = prefs.edit()
            if (value == null) editor.remove("whatsAppAudioSetup") else {
                editor.putString("whatsAppAudioSetup", JSONObject().put("source", value.source)
                    .put("hints", value.hints).put("gain", value.gain).toString())
                editor.putInt("normalSource.${CallType.WHATSAPP.name}", value.source)
                    .putInt("preferredSource.${CallType.WHATSAPP.name}", value.source)
            }
            check(editor.commit()) { "Could not save audio setup" }
        }

    /** Keep both explicit matrix choices and the older source tester ahead of the approved default. */
    val whatsAppRecordingSetup: WhatsAppAudioSetup
        get() = whatsAppAudioSetup
            ?: savedSource(CallType.WHATSAPP)?.takeIf { it in AudioSources.fallbackOrder(true) }
                ?.let { WhatsAppAudioSetup(it, hints = false) }
            ?: WhatsAppRecording.defaultSetup

    fun saveSpeakerFreeSource(source: Int) {
        saveSpeakerFreeSource(source, testCallType)
    }

    fun saveSpeakerFreeSource(source: Int, type: CallType) {
        require(labEnabled || !ShizukuSources.isShizuku(source)) { "Shell audio is available only in Lab" }
        val editor = prefs.edit().putInt("preferredSource.${type.name}", source).putBoolean(KEY_SPEAKER, false)
        if (type == CallType.WHATSAPP) editor.remove("whatsAppAudioSetup")
        if (ShizukuSources.isShizuku(source)) {
            // A source is shared by both shell transports. Selecting it while built-in
            // audio is active must not silently enable the optional third-party mode.
            if (com.callscribe.app.selfadb.SelfAdbController.status.value.state != com.callscribe.app.selfadb.SelfAdbState.CONNECTED)
                editor.putBoolean(KEY_SHIZUKU, true)
        }
        else editor.putInt("normalSource.${type.name}", source)
        editor.apply()
    }

    fun observeAutoSpeaker(onChanged: (Boolean) -> Unit): AutoCloseable {
        val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
            if (key == KEY_SPEAKER) onChanged(autoSpeaker)
        }
        prefs.registerOnSharedPreferenceChangeListener(listener)
        return AutoCloseable { prefs.unregisterOnSharedPreferenceChangeListener(listener) }
    }

    var onboardingComplete: Boolean
        get() = prefs.getBoolean(KEY_ONBOARDING, false)
        set(value) = prefs.edit().putBoolean(KEY_ONBOARDING, value).apply()

    var setupStep: Int
        get() = prefs.getInt("setupStep", 0).coerceIn(0, 5)
        set(value) = prefs.edit().putInt("setupStep", value.coerceIn(0, 5)).apply()

    var autostartConfirmed: Boolean
        get() = prefs.getBoolean("autostartConfirmed", false)
        set(value) = prefs.edit().putBoolean("autostartConfirmed", value).apply()

    fun permissionRequested(permission: String): Boolean = prefs.getBoolean("permissionRequested.$permission", false)

    fun markPermissionRequested(permission: String) {
        prefs.edit().putBoolean("permissionRequested.$permission", true).apply()
    }

    fun observeSetupStatus(onChanged: () -> Unit): AutoCloseable {
        val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
            if (key in setOf(KEY_ADDRESS, KEY_TOKEN, "fingerprint", "autostartConfirmed", "builtInImportEnabledAt")) onChanged()
        }
        prefs.registerOnSharedPreferenceChangeListener(listener)
        return AutoCloseable { prefs.unregisterOnSharedPreferenceChangeListener(listener) }
    }

    var uiLanguage: String
        get() = if (android.os.Build.VERSION.SDK_INT >= 33) {
            appContext.getSystemService(android.app.LocaleManager::class.java).applicationLocales
                .takeUnless { it.isEmpty }?.get(0)?.language.orEmpty().takeIf { it in setOf("en", "hi") }.orEmpty()
        } else prefs.getString("uiLanguage", "").orEmpty().takeIf { it in setOf("en", "hi") }.orEmpty()
        set(value) {
            require(value in setOf("", "en", "hi"))
            if (android.os.Build.VERSION.SDK_INT >= 33) {
                appContext.getSystemService(android.app.LocaleManager::class.java).applicationLocales = android.os.LocaleList.forLanguageTags(value)
                // Never replay a legacy preference over a later change in Android's App languages.
                check(prefs.edit().remove("uiLanguage").putBoolean("uiLanguageMigrated", true).commit())
            } else check(prefs.edit().putString("uiLanguage", value).commit())
        }

    /** Upgrade the old Compose-only choice once; the framework owns persistence on Android 13+. */
    fun migrateUiLanguage() {
        if (android.os.Build.VERSION.SDK_INT < 33 || prefs.getBoolean("uiLanguageMigrated", false)) return
        val manager = appContext.getSystemService(android.app.LocaleManager::class.java)
        val legacy = prefs.getString("uiLanguage", "").orEmpty().takeIf { it in setOf("en", "hi") }
        if (manager.applicationLocales.isEmpty && legacy != null) {
            manager.applicationLocales = android.os.LocaleList.forLanguageTags(legacy)
        }
        check(prefs.edit().remove("uiLanguage").putBoolean("uiLanguageMigrated", true).commit())
    }

    fun observeLanguage(onChanged: () -> Unit): AutoCloseable {
        val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
            if (key == "uiLanguage" || key == "uiLanguageMigrated") onChanged()
        }
        prefs.registerOnSharedPreferenceChangeListener(listener)
        return AutoCloseable { prefs.unregisterOnSharedPreferenceChangeListener(listener) }
    }

    var themeMode: ThemeMode
        get() = ThemeMode.entries.find { it.name == prefs.getString("themeMode", null) }
            // Preserve an explicit choice from the old two-state control on upgrade.
            ?: if (prefs.contains("darkTheme")) {
                if (prefs.getBoolean("darkTheme", false)) ThemeMode.DARK else ThemeMode.LIGHT
            } else ThemeMode.SYSTEM
        set(value) {
            prefs.edit().putString("themeMode", value.name).remove("darkTheme").apply()
            syncApplicationTheme()
        }

    /** Persist the resource qualifier in Android too: the system draws the splash before Compose. */
    fun syncApplicationTheme() {
        if (android.os.Build.VERSION.SDK_INT >= 31) {
            appContext.getSystemService(android.app.UiModeManager::class.java).setApplicationNightMode(when (themeMode) {
                ThemeMode.LIGHT -> android.app.UiModeManager.MODE_NIGHT_NO
                ThemeMode.DARK -> android.app.UiModeManager.MODE_NIGHT_YES
                // AUTO clears the app override, inheriting the device's actual night configuration.
                ThemeMode.SYSTEM -> android.app.UiModeManager.MODE_NIGHT_AUTO
            })
        }
    }

    var introSeen: Boolean
        get() = prefs.getBoolean("introSeen", false)
        set(value) = prefs.edit().putBoolean("introSeen", value).apply()

    /** Compatibility for existing device checks; the UI uses the three-way choice. */
    var darkTheme: Boolean
        get() = themeMode.isDark(appContext.resources.configuration.uiMode and
            android.content.res.Configuration.UI_MODE_NIGHT_MASK == android.content.res.Configuration.UI_MODE_NIGHT_YES)
        set(value) { themeMode = if (value) ThemeMode.DARK else ThemeMode.LIGHT }

    var autoUpdateCheck: Boolean
        get() = prefs.getBoolean("autoUpdateCheck", true)
        set(value) = prefs.edit().putBoolean("autoUpdateCheck", value).apply()

    var newsNotifications: Boolean
        get() = prefs.getBoolean("newsNotifications", true)
        set(value) = prefs.edit().putBoolean("newsNotifications", value).apply()

    var savedNotifications: Boolean
        get() = prefs.getBoolean("savedNotifications", true)
        set(value) = prefs.edit().putBoolean("savedNotifications", value).apply()

    var updateNotifications: Boolean
        get() = prefs.getBoolean("updateNotifications", true)
        set(value) = prefs.edit().putBoolean("updateNotifications", value).apply()

    fun observeSettings(onChanged: () -> Unit): AutoCloseable {
        val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, _ -> onChanged() }
        prefs.registerOnSharedPreferenceChangeListener(listener)
        return AutoCloseable { prefs.unregisterOnSharedPreferenceChangeListener(listener) }
    }

    fun observeTheme(onChanged: () -> Unit): AutoCloseable {
        val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, key -> if (key == "themeMode" || key == "darkTheme") onChanged() }
        prefs.registerOnSharedPreferenceChangeListener(listener)
        return AutoCloseable { prefs.unregisterOnSharedPreferenceChangeListener(listener) }
    }

    companion object {
        private const val KEY_ADDRESS = "desktopAddress"
        private const val KEY_TOKEN = "token"
        private const val KEY_SOURCE = "audioSource"
        private const val KEY_SPEAKER = "autoSpeaker"
        private const val KEY_ONBOARDING = "onboardingComplete"
        private const val KEY_SHIZUKU = "shizukuEnabled"
        private const val KEY_TEST_CALL_TYPE = "testCallType"
    }
}
