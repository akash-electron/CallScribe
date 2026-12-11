package com.callscribe.app.enhance

import com.callscribe.app.core.AudioRoute
import com.callscribe.app.core.AudioRouteChange

/** The worker reads this hint from the same encrypted timeline used by the warning and detail. */
class RouteGainHint(timeline: List<AudioRouteChange> = emptyList()) {
    private val changes = timeline.toList()

    fun maxGain(startMs: Long, endMs: Long): Double {
        val startingRoute = changes.lastOrNull { it.offsetMs <= startMs }?.route
        val speaker = startingRoute == AudioRoute.SPEAKER || changes.any {
            it.route == AudioRoute.SPEAKER && it.offsetMs > startMs && it.offsetMs < endMs
        }
        return if (speaker) SPEAKER_MAX_GAIN else SmartEnhance.MAX_GAIN
    }

    companion object { const val SPEAKER_MAX_GAIN = 8.0 }
}
