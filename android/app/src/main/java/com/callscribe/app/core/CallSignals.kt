package com.callscribe.app.core

/** Fuse independent evidence; hiding a call window is never an end signal during communication. */
class CallSignals {
    private var active: DetectedCall? = null
    private var wasCommunicating = false
    private var waitForNewCall = false
    private val pending = mutableMapOf<CallApp, CallerIdentity>()
    private val ringingApps = mutableSetOf<CallApp>()
    private val lastRingingAt = mutableMapOf<CallApp, Long>()
    var preparing: DetectedCall? = null
        private set

    fun update(communicating: Boolean, windowApp: CallApp?, screen: DetectedCall? = null,
               notifications: Set<CallApp> = emptySet(), audioApps: Set<CallApp> = emptySet(),
               notificationCallers: Map<CallApp, CallerIdentity> = emptyMap(), incoming: DetectedCall? = null,
               connection: CallConnectionEvidence = CallConnectionEvidence(false, false, false), nowMs: Long = 0,
               ringingNotifications: Set<CallApp> = emptySet()): DetectedCall? {
        val ended = (active != null && wasCommunicating && !communicating) || connection.ended
        val modeStarted = !wasCommunicating && communicating
        if (ended) {
            active = null
            pending.clear()
            ringingApps.clear()
            lastRingingAt.clear()
            waitForNewCall = true
        }
        val candidate = screen ?: incoming
        if (!communicating && !ended) pending.keys.retainAll(notifications + listOfNotNull(candidate?.app))
        if (!ended) {
            notificationCallers.forEach { (app, caller) -> pending[app] = (pending[app] ?: CallerIdentity()).keepFirstGood(caller) }
            candidate?.let { pending[it.app] = (pending[it.app] ?: CallerIdentity()).keepFirstGood(it.caller) }
        }
        wasCommunicating = communicating
        if (!ended && (modeStarted || connection.ringing ||
                (screen == null && incoming == null && notifications.isEmpty() && !communicating))) waitForNewCall = false
        val wasRinging = candidate?.app in ringingApps
        if (connection.ringing) candidate?.app?.let { ringingApps.add(it); lastRingingAt[it] = nowMs }
        else if (screen != null) ringingApps.remove(screen.app)
        // Answering from a notification can replace the incoming UI without another
        // full-screen window event. An updated ongoing notification releases that veto.
        ringingApps.removeAll((notifications - ringingNotifications) - listOfNotNull(candidate?.app?.takeIf { connection.ringing }).toSet())
        val uiConnected = screen != null && !connection.ringing && (connection.connected || wasRinging)
        // MODE_IN_COMMUNICATION can change while an outgoing call is still ringing. The
        // explicit UI state wins until the timer/connected label is visible.
        if (!ended && !connection.ringing && (communicating || uiConnected)) {
            val known = notifications + listOfNotNull(screen?.app?.takeIf { windowApp == null || windowApp == it })
            val owner = (audioApps intersect known).singleOrNull() ?: screen?.app ?: notifications.singleOrNull()
            if (active == null && !waitForNewCall && owner != null && owner != CallApp.PHONE && owner !in ringingApps &&
                (owner !in ringingNotifications || uiConnected)) active =
                DetectedCall(owner, (pending[owner] ?: CallerIdentity()).keepFirstGood(screen?.takeIf { it.app == owner }?.caller ?: CallerIdentity()),
                    (nowMs - (connection.durationMs ?: 0)).coerceAtLeast(lastRingingAt[owner] ?: 0))
            active = active?.let { call -> call.copy(caller = call.caller
                .keepFirstGood(screen?.takeIf { it.app == call.app }?.caller ?: CallerIdentity())
                .keepFirstGood(incoming?.takeIf { it.app == call.app }?.caller ?: CallerIdentity())
                .keepFirstGood(notificationCallers[call.app] ?: CallerIdentity())) }
        } else if (ended || screen == null || connection.ringing) active = null
        preparing = if (active == null && !ended && !waitForNewCall) candidate?.let {
            it.copy(caller = pending[it.app] ?: it.caller)
        } else null
        if (candidate == null && !communicating && notifications.isEmpty()) { ringingApps.clear(); lastRingingAt.clear() }
        return active
    }
}
