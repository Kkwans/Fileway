package io.github.kkwans.fileway.tv

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TvPauseInfoModeTest {
    @Test fun cleanInstallAndLegacySettingsDefaultToFullDetails() {
        val defaults = TvState()
        assertEquals(TvPauseInfoMode.FULL, defaults.pauseInfoMode)
        assertTrue(defaults.clockAlways)
        assertTrue(defaults.speedAlways)
        for (value in listOf(null, "", "UNKNOWN", "2")) {
            assertEquals(defaults.pauseInfoMode, TvPauseInfoMode.fromStored(value))
        }
    }

    @Test fun stableNamesRestoreAllThreeModes() {
        val modes = mapOf(
            "FULL" to TvPauseInfoMode.FULL,
            "COMPACT" to TvPauseInfoMode.COMPACT,
            "ICON_ONLY" to TvPauseInfoMode.ICON_ONLY,
        )
        assertEquals(modes.keys, TvPauseInfoMode.entries.map { it.name }.toSet())
        modes.forEach { (stored, expected) -> assertEquals(expected, TvPauseInfoMode.fromStored(stored)) }
    }
}
