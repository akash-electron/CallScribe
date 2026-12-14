package com.callscribe.app.core

import com.google.i18n.phonenumbers.PhoneNumberUtil
import java.text.Normalizer
import java.util.Locale

enum class CallApp(val label: String, val packages: Set<String>) {
    WHATSAPP("WhatsApp", setOf("com.whatsapp")),
    WHATSAPP_BUSINESS("WhatsApp Business", setOf("com.whatsapp.w4b")),
    PHONE("Normal phone calls", setOf("com.android.dialer", "com.google.android.dialer", "com.samsung.android.dialer", "com.android.incallui", "com.samsung.android.incallui")),
    TELEGRAM("Telegram", setOf("org.telegram.messenger")),
    MEET("Google Meet", setOf("com.google.android.apps.tachyon", "com.google.android.apps.meetings")),
    SIGNAL("Signal", setOf("org.thoughtcrime.securesms"));

    val callType: CallType get() = if (this == PHONE) CallType.PHONE else CallType.WHATSAPP

    companion object {
        val defaults = setOf(WHATSAPP, WHATSAPP_BUSINESS, PHONE)
        fun fromPackage(value: String?): CallApp? = entries.firstOrNull { value in it.packages }
        fun selectedPackages(apps: Set<CallApp>, dialer: String? = null): Set<String> =
            (apps.flatMap { it.packages }.toSet() + if (PHONE in apps && !dialer.isNullOrBlank()) setOf(dialer) else emptySet())
                .ifEmpty { setOf("com.callscribe.app.no-selected-call-app") }
    }
}

object PhoneNumbers {
    private val util = PhoneNumberUtil.getInstance()

    /** Parse only actual dial strings, never a display name that happens to contain digits. */
    fun normalize(raw: String?, region: String = "IN"): String? {
        var value = raw?.trim()?.removePrefix("tel:") ?: return null
        if (!value.matches(Regex("[+\\d\\s()./\\-]+"))) return null
        if (value.startsWith("00")) value = "+${value.drop(2)}"
        return runCatching {
            val number = util.parse(value, region)
            if (util.isValidNumber(number)) util.format(number, PhoneNumberUtil.PhoneNumberFormat.E164) else null
        }.getOrNull()
    }
}

fun normalizedCallerName(value: String?): String? = value?.let {
    Normalizer.normalize(it, Normalizer.Form.NFKC).trim().lowercase(Locale.ROOT).replace(Regex("\\s+"), " ")
}?.takeIf { it.isNotEmpty() && it !in setOf("unknown", "unknown caller", "unknown number", "private", "private caller",
    "private number", "anonymous", "withheld", "hidden number", "restricted", "restricted number", "no caller id", "unavailable", "अज्ञात", "अनजान", "अनजान कॉलर", "अज्ञात कॉलर", "अज्ञात नंबर", "अनजान नंबर") && !CallerLabels.isStatus(it) }

data class CallerIdentity(val number: String? = null, val name: String? = null) {
    val normalizedNumber: String? get() = PhoneNumbers.normalize(number)
    val normalizedName: String? get() = normalizedCallerName(name)
    val isUnknown: Boolean get() = normalizedNumber == null && normalizedName == null
    val label: String get() = name?.takeIf { normalizedName != null } ?: normalizedNumber ?: "Unknown caller"

    /** A later timer, status or minimised window must not replace the first usable identity. */
    fun keepFirstGood(next: CallerIdentity) = CallerIdentity(
        normalizedNumber ?: next.normalizedNumber,
        name?.trim()?.takeIf { normalizedName != null } ?: next.name?.trim()?.takeIf { next.normalizedName != null })
}

enum class RuleMode(val label: String) {
    EVERYONE("Record everyone"), BLOCKLIST("Everyone except a blocklist"),
    ALLOWLIST("Only an allowlist"), ASK("Ask me each time")
}

enum class SummaryOverride { DEFAULT, ALWAYS, NEVER }
enum class AutoSummaryMode { OFF, ALL, ONLY, EXCEPT }

data class AutoSummaryRules(
    val mode: AutoSummaryMode = AutoSummaryMode.OFF,
    val selected: List<ContactRule> = emptyList(),
    val overrides: List<ContactRule> = emptyList()
) {
    fun decide(caller: CallerIdentity, app: CallApp): Boolean {
        val matches = overrides.filter { it.autoSummary != SummaryOverride.DEFAULT && it.matches(caller, app) }
        if (matches.isNotEmpty()) return matches.none { it.autoSummary == SummaryOverride.NEVER }
        return when (mode) {
            AutoSummaryMode.OFF -> false
            AutoSummaryMode.ALL -> true
            AutoSummaryMode.ONLY -> selected.any { it.matches(caller, app) }
            AutoSummaryMode.EXCEPT -> selected.none { it.matches(caller, app) }
        }
    }
}

data class ContactRule(val id: String, val name: String? = null, val number: String? = null,
                       val autoSummary: SummaryOverride = SummaryOverride.DEFAULT) {
    fun matches(caller: CallerIdentity, app: CallApp, matchPhoneNames: Boolean = false): Boolean {
        val numberMatch = PhoneNumbers.normalize(number)?.let { candidate -> caller.normalizedNumber?.let { it == candidate } } == true
        val nameMatch = (app != CallApp.PHONE || matchPhoneNames) && normalizedCallerName(name)?.let { candidate -> caller.normalizedName?.let { it == candidate } } == true
        return numberMatch || nameMatch
    }
}

enum class RuleDecision { RECORD, SKIP, ASK }

data class RecordingRules(
    val mode: RuleMode = RuleMode.EVERYONE,
    val recordUnknown: Boolean = true,
    val entries: List<ContactRule> = emptyList(),
    val askSeconds: Int = 10,
    val askDefault: RuleDecision = RuleDecision.SKIP,
    val neverRecord: List<ContactRule> = emptyList(),
    val alwaysRecord: List<ContactRule> = emptyList()
) {
    // Legacy fields remain readable so upgrading cannot silently grant recording consent.
    val excludedContacts: List<ContactRule> get() = neverRecord + if (mode == RuleMode.BLOCKLIST) entries else emptyList()
    val selectedContacts: List<ContactRule> get() = alwaysRecord + if (mode == RuleMode.ALLOWLIST) entries else emptyList()

    fun decide(caller: CallerIdentity, app: CallApp, matchPhoneNames: Boolean = false): RuleDecision {
        if (excludedContacts.any { it.matches(caller, app, matchPhoneNames) }) return RuleDecision.SKIP
        if (caller.isUnknown && !recordUnknown) return RuleDecision.SKIP
        return when (mode) {
            RuleMode.EVERYONE, RuleMode.BLOCKLIST -> RuleDecision.RECORD
            RuleMode.ALLOWLIST -> if (selectedContacts.any { it.matches(caller, app, matchPhoneNames) }) RuleDecision.RECORD else RuleDecision.SKIP
            RuleMode.ASK -> RuleDecision.ASK
        }
    }

    /** Imported SIM filenames can carry a name even without contacts/call-log access. */
    fun allowsImport(caller: CallerIdentity): Boolean = decide(caller, CallApp.PHONE, matchPhoneNames = true) == RuleDecision.RECORD

    fun afterAsk(elapsedMs: Long, choice: RuleDecision? = null): RuleDecision {
        if (choice == RuleDecision.RECORD || choice == RuleDecision.SKIP) return choice
        return if (elapsedMs >= askSeconds.coerceIn(1, 120) * 1_000L) {
            if (askDefault == RuleDecision.RECORD) RuleDecision.RECORD else RuleDecision.SKIP
        } else RuleDecision.ASK
    }
}

object PhoneStateBroadcast {
    const val ACTION = "android.intent.action.PHONE_STATE"
    // Sender identity is available on API 34+ only when Android shares it. Older releases
    // enforce PHONE_STATE as a protected broadcast; Binder.getCallingUid() here is our own UID.
    fun valid(action: String?, state: String?, senderUid: Int? = null): Boolean =
        action == ACTION && state in setOf("RINGING", "OFFHOOK", "IDLE") &&
            (senderUid == null || senderUid in setOf(0, 1000, 1001))
}

object AudioRetention {
    fun expired(createdAt: Long, days: Int, now: Long): Boolean =
        days > 0 && createdAt <= now - days.toLong() * 86_400_000L
}
