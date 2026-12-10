package com.callscribe.app.core

object AudioSources {
    const val VOICE_RECOGNITION = 6
    const val VOICE_COMMUNICATION = 7
    const val MIC = 1
    const val CAMCORDER = 5
    const val UNPROCESSED = 9

    /** Only sources available to an ordinary app; UNPROCESSED requires device support. */
    fun fallbackOrder(supportsUnprocessed: Boolean = false): List<Int> = buildList {
        add(VOICE_RECOGNITION)
        add(VOICE_COMMUNICATION)
        add(MIC)
        add(CAMCORDER)
        if (supportsUnprocessed) add(UNPROCESSED)
    }

    fun name(source: Int): String = when (source) {
        VOICE_RECOGNITION -> "Voice recognition"
        VOICE_COMMUNICATION -> "Voice communication"
        MIC -> "Microphone"
        CAMCORDER -> "Camcorder"
        UNPROCESSED -> "Unprocessed"
        else -> ShizukuSources.name(source)
    }
}
