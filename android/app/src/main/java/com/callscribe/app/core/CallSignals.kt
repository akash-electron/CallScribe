package com.callscribe.app.core

/** Fuse independent evidence; hiding a call window is never an end signal during communication. */
class CallSignals {
    private var active: DetectedCall? = null
    private var wasCommunicating = false
    private var waitForNewCall = false

    fun update(communicating: Boolean, windowApp: CallApp?, screen: DetectedCall? = null,
               notifications: Set<CallApp> = emptySet(), audioApps: Set<CallApp> = emptySet()): DetectedCall? {
        if (wasCommunicating && !communicating) {
            active = null
            waitForNewCall = true
        }
        wasCommunicating = communicating
        if (screen == null || communicating) waitForNewCall = false
        if (communicating) {
            val known = notifications + listOfNotNull(windowApp, screen?.app)
            val owner = (audioApps intersect known).singleOrNull() ?: screen?.app ?: windowApp ?: notifications.singleOrNull()
            if (active == null && owner != null && owner != CallApp.PHONE) active =
                screen?.takeIf { it.app == owner } ?: DetectedCall(owner, CallerIdentity())
            if (screen?.app == active?.app && screen != null) active = screen
        } else active = if (waitForNewCall) null else screen
        return active
    }
}
