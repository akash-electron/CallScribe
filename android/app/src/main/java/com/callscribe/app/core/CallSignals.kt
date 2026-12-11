package com.callscribe.app.core

/** Fuse independent evidence; hiding a call window is never an end signal during communication. */
class CallSignals {
    private var active: DetectedCall? = null
    private var wasCommunicating = false
    private var waitForNewCall = false
    private val pending = mutableMapOf<CallApp, CallerIdentity>()

    fun update(communicating: Boolean, windowApp: CallApp?, screen: DetectedCall? = null,
               notifications: Set<CallApp> = emptySet(), audioApps: Set<CallApp> = emptySet(),
               notificationCallers: Map<CallApp, CallerIdentity> = emptyMap(), incoming: DetectedCall? = null): DetectedCall? {
        val ended = wasCommunicating && !communicating
        if (ended) {
            active = null
            pending.clear()
            waitForNewCall = true
        }
        if (!communicating && !ended) pending.keys.retainAll(notifications + listOfNotNull(incoming?.app))
        if (!ended) {
            notificationCallers.forEach { (app, caller) -> pending[app] = (pending[app] ?: CallerIdentity()).keepFirstGood(caller) }
            incoming?.let { pending[it.app] = (pending[it.app] ?: CallerIdentity()).keepFirstGood(it.caller) }
        }
        wasCommunicating = communicating
        if (screen == null || communicating) waitForNewCall = false
        if (communicating) {
            val known = notifications + listOfNotNull(windowApp, screen?.app)
            val owner = (audioApps intersect known).singleOrNull() ?: screen?.app ?: windowApp ?: notifications.singleOrNull()
            if (active == null && owner != null && owner != CallApp.PHONE) active =
                DetectedCall(owner, (pending[owner] ?: CallerIdentity()).keepFirstGood(screen?.takeIf { it.app == owner }?.caller ?: CallerIdentity()))
            active = active?.let { call -> call.copy(caller = call.caller
                .keepFirstGood(screen?.takeIf { it.app == call.app }?.caller ?: CallerIdentity())
                .keepFirstGood(incoming?.takeIf { it.app == call.app }?.caller ?: CallerIdentity())
                .keepFirstGood(notificationCallers[call.app] ?: CallerIdentity())) }
        } else active = if (waitForNewCall) null else screen?.let { call -> call.copy(caller =
            (active?.takeIf { it.app == call.app }?.caller ?: pending[call.app] ?: CallerIdentity()).keepFirstGood(call.caller)) }
        return active
    }
}
