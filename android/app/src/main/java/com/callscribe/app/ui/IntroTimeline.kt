package com.callscribe.app.ui

import com.callscribe.app.ui.theme.AppMotion

/** Intro timing kept separate from rendering so a stalled frame can be replayed in a unit test. */
internal class IntroTimeline(firstLaunch: Boolean) {
    val timeoutMillis = if (firstLaunch) 4_000L else 2_500L
    private val durationMillis = if (firstLaunch) AppMotion.introFirst else AppMotion.introRepeat
    private var startedAt = Long.MIN_VALUE
    private var previousFrame = Long.MIN_VALUE
    private var elapsedNanos = 0L
    val progress: Float get() = (elapsedNanos / (durationMillis * 1_000_000f)).coerceIn(0f, 1f)
    val reveal: Float get() = introSmooth(introPhase(elapsedNanos / 1_000_000f,
        (durationMillis - AppMotion.standard).toFloat(), durationMillis.toFloat()))

    fun frame(frameNanos: Long) {
        if (startedAt == Long.MIN_VALUE) startedAt = frameNanos
        if (previousFrame != Long.MIN_VALUE) {
            elapsedNanos += (frameNanos - previousFrame).coerceIn(0L, 32_000_000L)
        }
        previousFrame = maxOf(previousFrame, frameNanos)
    }

    fun timedOut(nowNanos: Long): Boolean = startedAt != Long.MIN_VALUE &&
        nowNanos - startedAt >= timeoutMillis * 1_000_000L
}
