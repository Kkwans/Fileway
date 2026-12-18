package io.github.kkwans.fileway.tv

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TvLoadingTest {
    @Test fun lowMemoryAndSmoothModesKeepVisibleFeedbackAtALowerRate() {
        val normal = tvLoadingFrameMillis(TvMotionPolicy(), visible = true)
        assertTrue(normal > 0)
        val smooth = TvMotionPolicy(TvDisplayPreferences(motionMode = TvMotionMode.SMOOTH))
        for (policy in listOf(TvMotionPolicy(autoLite = true), smooth)) {
            assertTrue(tvLoadingFrameMillis(policy, visible = true) > normal)
            assertEquals(0L, tvLoadingFrameMillis(policy, visible = false))
        }
    }

    @Test fun hiddenOrReducedLoadingDoesNotScheduleFrames() {
        for (mode in TvMotionMode.entries) {
            val display = TvDisplayPreferences(motionMode = mode)
            assertEquals(0L, tvLoadingFrameMillis(TvMotionPolicy(display, systemEnabled = false), visible = true))
            assertEquals(0L, tvLoadingFrameMillis(TvMotionPolicy(display), visible = false))
        }
        val reduced = TvMotionPolicy(TvDisplayPreferences(motionMode = TvMotionMode.REDUCED))
        assertEquals(0L, tvLoadingFrameMillis(reduced, visible = true))
        assertEquals(0f, tvLoadingPhase(1_000, reduced.duration(1500)), 0f)
    }

    @Test fun pulseKeepsMovingAfterTwoPassesAndAcrossAColdRetry() {
        for (lite in listOf(false, true)) {
            val policy = TvMotionPolicy(autoLite = lite)
            val cycle = policy.duration(1500)
            for (elapsed in listOf(4_600L, 10_000L, 30_000L, 60_000L)) {
                val t = tvLoadingPhase(elapsed, cycle)
                val next = tvLoadingPhase(elapsed + cycle / 3, cycle)
                assertEquals(t, tvLoadingPhase(elapsed + cycle, cycle), 0f)
                assertTrue((0..2).any { tvLoadingHighlight(next, it) > tvLoadingHighlight(t, it) + .2f })
            }
        }
    }

    @Test fun handoffsStayInsideTheSameLayerIncludingTheLoopBoundary() {
        for (step in 0..1_000) {
            val t = step / 1000f
            val lights = (0..2).map { tvLoadingHighlight(t, it) }
            assertTrue(lights.all { it in 0f..1f })
            assertEquals(1f, lights.sum(), .00001f)
        }
        for (i in 0..2) {
            assertEquals(1f, tvLoadingHighlight(i / 3f, i), .00001f)
            assertEquals(tvLoadingHighlight(0f, i), tvLoadingHighlight(Math.nextDown(1f), i), .00001f)
        }
    }
}
