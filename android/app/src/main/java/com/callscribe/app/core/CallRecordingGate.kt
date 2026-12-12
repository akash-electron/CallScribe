package com.callscribe.app.core

import java.util.UUID

/** Call lifetime and consent, shared by detection, notification actions and the microphone service. */
class CallRecordingGate {
    data class Session(
        val id: String,
        val app: CallApp,
        val caller: CallerIdentity,
        val connected: Boolean,
        val createdAt: Long,
        val rules: RecordingRules,
        val choice: RuleDecision? = null,
        val startRequested: Boolean = false,
        val prepareRequested: Boolean = false,
        val connectedAtMs: Long? = null
    ) {
        val decision: RuleDecision get() = rules.decide(caller, app).let {
            if (choice == RuleDecision.SKIP) RuleDecision.SKIP
            else if (it == RuleDecision.ASK) choice ?: RuleDecision.ASK else it
        }
    }

    private val calls = mutableMapOf<CallApp, Session>()

    @Synchronized
    fun observe(app: CallApp, caller: CallerIdentity, rules: RecordingRules, connected: Boolean, now: Long, connectedAtMs: Long? = null): Session {
        val previous = calls[app]
        val numberChanged = previous?.caller?.normalizedNumber?.let { old -> caller.normalizedNumber?.let { old != it } } == true
        val nameChanged = previous?.caller?.normalizedName?.let { old -> caller.normalizedName?.let { old != it } } == true &&
            (previous?.caller?.normalizedNumber == null || caller.normalizedNumber == null)
        val newRingingCall = app == CallApp.PHONE && previous?.connected == true && !connected
        val session = if (previous == null || (app == CallApp.PHONE && (numberChanged || nameChanged)) || newRingingCall) {
            Session(UUID.randomUUID().toString(), app, caller, connected, now, rules, connectedAtMs = if (connected) connectedAtMs ?: now else null)
        } else {
            previous.copy(
                caller = previous.caller.keepFirstGood(caller),
                connected = previous.connected || connected,
                rules = rules,
                createdAt = if (app != CallApp.PHONE && connected && !previous.connected) now else previous.createdAt,
                connectedAtMs = previous.connectedAtMs ?: if (connected) connectedAtMs ?: now else null
            )
        }
        calls[app] = session
        return session
    }

    @Synchronized fun current(app: CallApp): Session? = calls[app]

    @Synchronized
    fun requestPrepare(app: CallApp, id: String, rules: RecordingRules, selectedApps: Set<CallApp>): Session? {
        val call = calls[app]?.takeIf { it.id == id && !it.prepareRequested } ?: return null
        if (!canPrepare(app, id, rules, selectedApps)) return null
        return call.copy(prepareRequested = true).also { calls[app] = it }
    }

    @Synchronized
    fun canPrepare(app: CallApp, id: String?, rules: RecordingRules, selectedApps: Set<CallApp>): Boolean = calls[app]?.let {
        it.id == id && !it.connected && app != CallApp.PHONE && app in selectedApps && it.decision == RuleDecision.RECORD &&
            rules.decide(it.caller, app) == RuleDecision.RECORD
    } == true
    @Synchronized fun end(app: CallApp): Session? = calls.remove(app)
    @Synchronized fun skip(app: CallApp): Session? = calls[app]?.copy(choice = RuleDecision.SKIP)?.also { calls[app] = it }

    @Synchronized
    fun resolve(app: CallApp, id: String, decision: RuleDecision): Session? {
        val call = calls[app]?.takeIf { it.id == id && it.decision == RuleDecision.ASK } ?: return null
        if (decision == RuleDecision.ASK) return null
        return call.copy(choice = decision).also { calls[app] = it }
    }

    @Synchronized
    fun expire(app: CallApp, id: String, now: Long): Session? {
        val call = calls[app]?.takeIf { it.id == id } ?: return null
        if (call.decision != RuleDecision.ASK) return call
        val decision = call.rules.afterAsk((now - call.createdAt).coerceAtLeast(0))
        return if (decision == RuleDecision.ASK) call else resolve(app, id, decision)
    }

    private fun permitted(call: Session, rules: RecordingRules, selectedApps: Set<CallApp>): Boolean {
        if (!call.connected || call.app !in selectedApps || call.decision == RuleDecision.SKIP) return false
        return when (rules.decide(call.caller, call.app)) {
            RuleDecision.SKIP -> false
            RuleDecision.RECORD -> call.decision == RuleDecision.RECORD
            RuleDecision.ASK -> call.choice == RuleDecision.RECORD
        }
    }

    @Synchronized
    fun requestStart(app: CallApp, id: String, rules: RecordingRules, selectedApps: Set<CallApp>): Session? {
        val call = calls[app]?.takeIf { it.id == id && !it.startRequested } ?: return null
        if (!permitted(call, rules, selectedApps)) return null
        return call.copy(startRequested = true).also { calls[app] = it }
    }

    @Synchronized
    fun canStart(app: CallApp, id: String?, rules: RecordingRules, selectedApps: Set<CallApp>): Boolean =
        calls[app]?.let { it.id == id && it.startRequested && permitted(it, rules, selectedApps) } == true
}
