package io.github.kkwans.fileway.tv

import org.junit.Assert.*
import org.junit.Test

class TvReadoutTest {
    @Test fun naturalSidesAndAllFourModesAreIndependent() {
        val defaults = TvState()
        assertEquals(TvReadoutMode.TOP_LEFT, defaults.clockDisplay)
        assertEquals(TvReadoutMode.TOP_RIGHT, defaults.speedDisplay)
        for (controls in listOf(true, false)) for (time in listOf(true, false)) {
            for (mode in TvReadoutMode.entries) {
                val left = mode.placed(true, controls, time)
                val right = mode.placed(false, controls, time)
                assertFalse(left && right)
                assertEquals(mode == TvReadoutMode.TOP_LEFT || mode == TvReadoutMode.CONTROLS && controls && time, left)
                assertEquals(mode == TvReadoutMode.TOP_RIGHT || mode == TvReadoutMode.CONTROLS && controls && !time, right)
            }
        }
    }

    @Test fun legacyFalseIsNotAnExplicitOffAndStoredChoicesWin() {
        assertEquals(TvReadoutMode.CONTROLS, TvReadoutMode.restore(null, false, true))
        assertEquals(TvReadoutMode.TOP_LEFT, TvReadoutMode.restore("unknown", true, true))
        assertEquals(TvReadoutMode.OFF, TvReadoutMode.restore("OFF", true, false))
        assertEquals(TvReadoutMode.TOP_RIGHT, TvReadoutMode.restore(null, null, false))
        for (size in 14..24 step 2) assertEquals(size, tvHudSize(size))
        for (bad in listOf(13, 15, 26, -2, null, "24")) assertEquals(16, tvHudSize(bad))
    }
}
