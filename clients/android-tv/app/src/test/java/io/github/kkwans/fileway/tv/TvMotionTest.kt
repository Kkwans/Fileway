package io.github.kkwans.fileway.tv

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TvMotionTest {
    @Test fun sweepIsBoundedAndMonotonicAtIterationBoundaries() {
        val samples = (0..10_000).map { it / 10_000f } + listOf(.9999999f, Math.nextDown(1f), 1f)
        val values = samples.sorted().map(::tvSweepPosition)
        org.junit.Assert.assertEquals(0f, values.first(), 0f)
        org.junit.Assert.assertEquals(1f, values.last(), 0f)
        org.junit.Assert.assertTrue(values.zipWithNext().all { (a, b) -> a <= b && b <= 1f })
    }

    @Test fun systemDisablesEvenExplicitFullMotion() {
        for (mode in TvMotionMode.entries) {
            val policy = TvMotionPolicy(TvDisplayPreferences(motionMode = mode), systemEnabled = false)
            assertTrue(policy.reduced)
            assertTrue(policy.lite)
            assertFalse(policy.fade)
            assertEquals(1f, policy.focusScale, 0f)
            assertEquals(0, policy.duration(210))
        }
    }

    @Test fun preferencesOverrideAutomaticTierAndScaleDurations() {
        val full = TvMotionPolicy(TvDisplayPreferences(
            motionMode = TvMotionMode.FULL, speedPercent = 160, focusPercent = 105,
            fadeBackground = false,
        ), autoLite = true)
        assertFalse(full.lite)
        assertFalse(full.fade)
        assertEquals(1.05f, full.focusScale, 0f)
        assertEquals(100, full.duration(160))
        val smooth = TvMotionPolicy(TvDisplayPreferences(motionMode = TvMotionMode.SMOOTH))
        assertFalse(smooth.reduced)
        assertFalse(smooth.fade)
        assertEquals(1f, smooth.focusScale, 0f)
        assertEquals(140, smooth.duration(200))
        assertTrue(TvMotionPolicy(autoLite = true).lite)
        assertEquals(0, TvMotionPolicy(TvDisplayPreferences(motionMode = TvMotionMode.REDUCED)).duration(155))
    }

    @Test fun sustainedLoadAndLongerRecoveryRequireConsecutiveWindows() {
        val history = TvFrameHistory(false)
        fun window(slow: Int) = repeat(30) { history.record(if (it < slow) 21L else 15L, 16L) }
        window(9)
        window(8)
        window(9)
        repeat(29) { history.record(22, 16) }
        repeat(90) { history.record(-1, 16) }
        assertFalse(history.lite)
        history.record(22, 16)
        assertTrue(history.lite)
        repeat(3) { window(2) }
        window(3)
        repeat(3) { window(0) }
        assertTrue(history.lite)
        window(2)
        assertFalse(history.lite)
    }

    @Test fun lowMemoryStartCanRecoverAndBudgetTracksDisplay() {
        val history = TvFrameHistory(true)
        repeat(120) { history.record(30, 33) }
        assertFalse(history.lite)
        repeat(60) { history.record(30, 16) }
        assertTrue(history.lite)
    }
}
