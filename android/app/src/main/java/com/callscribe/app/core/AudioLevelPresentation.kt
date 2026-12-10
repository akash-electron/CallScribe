package com.callscribe.app.core

import kotlin.math.sqrt

/** Height fraction for a live, normalized PCM peak; zero is the quiet baseline. */
fun recordingLevelHeight(level: Float): Float {
    if (!level.isFinite() || level <= 0f) return 0.08f
    // A perceptual curve keeps quiet speech visible without inventing activity during silence.
    return 0.12f + 0.88f * sqrt(level.coerceAtMost(1f))
}
