package com.callscribe.app.ui

import com.callscribe.app.ui.theme.AppMotion
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeoutOrNull

/** Timeout uses coroutine time independently of the frame clock, including a stopped clock. */
internal suspend fun playIntro(
    firstLaunch: Boolean,
    motion: Boolean,
    nextFrame: suspend () -> Long,
    render: (progress: Float, reveal: Float) -> Unit,
    finished: () -> Unit
) {
    try {
        val timeline = IntroTimeline(firstLaunch)
        // Every frame wait, including the first, is inside the hard deadline.
        withTimeoutOrNull(timeline.timeoutMillis) {
            // Frame callbacks run before draw. The second callback means the first frame was submitted.
            timeline.frame(nextFrame())
            val secondFrame = nextFrame()
            if (!motion) delay(AppMotion.introStatic.toLong())
            else {
                // Don't include startup/layout time between the first two frames in animation progress.
                val animation = IntroTimeline(firstLaunch)
                animation.frame(secondFrame)
                while (animation.progress < 1f) {
                    val frame = nextFrame()
                    if (timeline.timedOut(frame)) break
                    animation.frame(frame)
                    render(animation.progress, animation.reveal)
                }
            }
        }
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: Exception) {
        // A frame/draw failure is an optional intro failure, never an app startup failure.
    } finally {
        finished()
    }
}
