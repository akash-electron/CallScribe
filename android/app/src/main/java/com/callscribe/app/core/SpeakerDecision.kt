package com.callscribe.app.core

/** The saved opt-in is required even when a caller supplies an old or incorrect intent flag. */
object SpeakerDecision {
    fun shouldEnable(savedOptIn: Boolean, requested: Boolean, testInProgress: Boolean = false): Boolean =
        savedOptIn && requested && !testInProgress

    fun shouldSwitchRoute(route: AudioRoute?, savedOptIn: Boolean, userTapped: Boolean,
                          testInProgress: Boolean = false): Boolean =
        route?.earbuds == true && (userTapped || savedOptIn) && !testInProgress
}
