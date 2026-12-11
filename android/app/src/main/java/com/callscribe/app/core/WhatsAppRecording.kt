package com.callscribe.app.core

/** The owner's approved clip 02, used without saving an explicit tester choice. */
object WhatsAppRecording {
    val defaultSetup = WhatsAppAudioSetup(AudioSources.VOICE_RECOGNITION, hints = true, gain = 1)
    const val SILENCE_WINDOW_MS = 3_000L
    private val sources = listOf(AudioSources.VOICE_RECOGNITION, AudioSources.MIC, AudioSources.VOICE_COMMUNICATION)

    /** A saved source goes first. Advance through the remaining sources without wrapping. */
    fun sourceOrder(preferred: Int, available: List<Int>): List<Int> {
        val index = sources.indexOf(preferred)
        return (if (index >= 0) sources.drop(index) else listOf(preferred) + sources)
            .filter { it in available }.distinct()
    }
}
