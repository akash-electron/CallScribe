package com.callscribe.app.ui

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import kotlin.math.PI
import kotlin.math.atan2
import org.junit.Assert.*
import org.junit.Test

class IntroGeometryTest {
    @Test fun sevenDistinctParticlesStayVisibleBeforeSpirallingIntoOneCentre() {
        val initial = List(INTRO_PARTICLE_COUNT) { introParticlePosition(0.05f, it) }
        assertEquals(7, initial.toSet().size)
        initial.forEachIndexed { i, point ->
            initial.drop(i + 1).forEach { other -> assertTrue((point - other).getDistance() > 50f) }
            val halfway = introParticlePosition(0.35f, i)
            assertTrue((halfway - IntroOrigin).getDistance() < (point - IntroOrigin).getDistance())
            assertEquals(IntroOrigin, introParticlePosition(0.54f, i))
            assertEquals(IntroOrigin, introParticlePosition(1f, i))
        }
    }

    @Test fun particlesActuallyTravelAroundTheCentreTwiceBeforeConverging() {
        var previous = introParticlePosition(0f, 0) - IntroOrigin
        var travelled = 0f
        // Unwrap actual positions rather than asserting the angle implementation.
        for (sample in 1..500) {
            val next = introParticlePosition(sample / 1000f, 0) - IntroOrigin
            var delta = atan2(next.y, next.x) - atan2(previous.y, previous.x)
            if (delta < -PI) delta += (2 * PI).toFloat()
            if (delta > PI) delta -= (2 * PI).toFloat()
            assertTrue("No jump or reverse at sample $sample", delta in 0f..0.1f)
            travelled += delta
            previous = next
        }
        assertTrue("At least two visible turns before the central merge", travelled > 4 * PI)
    }

    @Test fun circleMorphFillsPortraitLandscapeAndTabletWithoutOvershooting() {
        for (screen in listOf(Size(375f, 812f), Size(812f, 375f), Size(1280f, 800f))) {
            val start = introContainer(screen, 100f, 0f)
            assertEquals(Size(200f, 200f), start.bounds.size)
            assertEquals(100f, start.cornerRadius)
            var previous = start
            for (sample in 1..100) {
                val next = introContainer(screen, 100f, sample / 100f)
                assertEquals(screen.width / 2, next.bounds.center.x, 0.001f)
                assertEquals(screen.height / 2, next.bounds.center.y, 0.001f)
                assertTrue(next.bounds.width >= previous.bounds.width && next.bounds.height >= previous.bounds.height)
                assertTrue(next.bounds.width <= screen.width && next.bounds.height <= screen.height)
                assertTrue(next.cornerRadius <= previous.cornerRadius)
                previous = next
            }
            assertEquals(Rect(Offset.Zero, screen), previous.bounds)
            assertEquals(0f, previous.cornerRadius)
        }
    }
}
