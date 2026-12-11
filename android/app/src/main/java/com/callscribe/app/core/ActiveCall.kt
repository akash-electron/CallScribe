package com.callscribe.app.core

/** Monotonic start time keeps the home timer accurate across navigation and clock changes. */
data class ActiveCall(val id: String, val callApp: String?, val callerLabel: String, val startedElapsedMs: Long,
                      val route: AudioRoute? = null, val callerNumber: String? = null) {
    fun elapsedAt(nowElapsedMs: Long): Long = (nowElapsedMs - startedElapsedMs).coerceAtLeast(0)
}
