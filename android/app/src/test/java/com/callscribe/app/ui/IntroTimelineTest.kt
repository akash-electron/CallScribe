package com.callscribe.app.ui

import org.junit.Assert.*
import org.junit.Test
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.test.runTest

class IntroTimelineTest {
    @Test fun aDroppedFrameCannotJumpPastTheOrbit() {
        val timeline = IntroTimeline(firstLaunch = true)
        timeline.frame(1_000_000_000L)
        timeline.frame(1_016_000_000L)
        val beforeStall = timeline.progress
        timeline.frame(3_016_000_000L)
        assertEquals("A two-second stall advances by only 32 ms", 32f / 2600,
            timeline.progress - beforeStall, 0.00001f)
        assertTrue("Seven orbiting particles must still be visible", timeline.progress < 0.16f)
    }

    @Test fun regularFramesCompleteEveryPhaseInOrderForBothCuts() {
        for (first in listOf(true, false)) {
            val timeline = IntroTimeline(first)
            val duration = if (first) 2600 else 1200
            timeline.frame(0)
            var previous = 0f
            var orbitFrames = 0
            for (millis in 16..(duration + 16) step 16) {
                timeline.frame(millis * 1_000_000L)
                assertTrue(timeline.progress >= previous)
                assertTrue(timeline.progress - previous <= 16f / duration + 0.0001f)
                if (timeline.progress in 0.04f..0.50f) orbitFrames++
                previous = timeline.progress
            }
            assertTrue(orbitFrames > 20)
            assertEquals(1f, timeline.progress, 0f)
            assertEquals(1f, timeline.reveal, 0f)
        }
    }

    @Test fun timeoutStartsAtTheFirstFrameAndUsesWallTimeEvenIfProgressStalls() {
        for (first in listOf(true, false)) {
            val timeline = IntroTimeline(first)
            val deadline = if (first) 4_000_000_000L else 2_500_000_000L
            assertFalse(timeline.timedOut(Long.MAX_VALUE))
            timeline.frame(9_000_000_000L)
            assertFalse(timeline.timedOut(9_000_000_000L + deadline - 1))
            assertTrue(timeline.timedOut(9_000_000_000L + deadline))
            assertEquals(0f, timeline.progress, 0f)
        }
    }

    @Test fun aStoppedFrameClockStillReturnsAtTheHardDeadline() = runTest {
        for (first in listOf(true, false)) {
            val start = testScheduler.currentTime
            var frames = 0
            playIntro(first, motion = true, nextFrame = {
                if (frames++ == 0) 1_000_000_000L else awaitCancellation()
            }, render = { _, _ -> fail("No second frame was drawn") }, finished = {})
            assertEquals(if (first) 4000L else 2500L, testScheduler.currentTime - start)
        }
    }

    @Test fun frameAndRenderExceptionsAlwaysContinueToTheApp() = runTest {
        for (failInFrame in listOf(true, false)) {
            var finished = 0
            var frames = 0L
            playIntro(firstLaunch = true, motion = true, nextFrame = {
                if (failInFrame) error("Frame clock failed") else frames++ * 16_000_000L
            }, render = { _, _ -> error("Draw failed") }, finished = { finished++ })
            assertEquals(1, finished)
        }
    }

    @Test fun reducedMotionWaitsForTwoFramesThenShowsTheStaticMarkFor300Millis() = runTest {
        val start = testScheduler.currentTime
        var frames = 0
        var finished = false
        playIntro(firstLaunch = true, motion = false, nextFrame = { frames++ * 16_000_000L },
            render = { _, _ -> fail("Static intro must not animate") }, finished = { finished = true })
        assertEquals(2, frames)
        assertTrue(finished)
        assertEquals(300, testScheduler.currentTime - start)
    }
}
