package io.github.kkwans.nasfilebrowser.ui

import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class TvRemoteHudSettingsTest {
    @Test fun newModesReplaceOnlyTheirOwnLegacySwitches() {
        val source = JSONObject().put("clockAlways", false).put("speedAlways", true)
        val legacy = TvRemoteHudPreferences.from(source)
        assertFalse(legacy.modern)
        assertEquals(false, legacy.clockAlways)
        assertEquals(true, legacy.speedAlways)
        val partial = TvRemoteHudPreferences.from(source.put("clockDisplay", "OFF"))
        assertEquals(TvReadoutMode.OFF, partial.clock)
        assertNull(partial.clockAlways)
        assertEquals(true, partial.speedAlways)
        for (mode in TvReadoutMode.entries) {
            val current = TvRemoteHudPreferences.from(source.put("speedDisplay", mode.name))
            assertEquals(mode, current.speed)
            assertNull(current.speedAlways)
            assertEquals(TvReadoutMode.OFF, current.clock)
        }
    }

    @Test fun acceptOnlyTheSixAdvertisedSizes() {
        fun size(value: Any) = TvRemoteHudPreferences.from(JSONObject().put("hudTextSize", value)).size
        for (value in 14..24 step 2) assertEquals(value, size(value))
        for (invalid in listOf(12, 15, 16.1, "18", 26, 4_294_967_312L, JSONObject.NULL)) assertNull(size(invalid))
    }

    @Test fun reversalsCoalesceAndOlderSnapshotsCannotRevertTheFinalStep() = runBlocking {
        val edit = TvHudEdit<Int>()
        val sent = mutableListOf<Int>()
        assertTrue(edit.offer(18))
        edit.flush { size ->
            sent += size
            if (size == 18) {
                assertFalse(edit.offer(24))
                assertFalse(edit.offer(16))
                assertEquals(16, edit.shown(18, 2))
            }
            sent.size + 1L
        }
        assertEquals(listOf(18, 16), sent)
        assertEquals(16, edit.shown(18, 2))
        assertEquals(22, edit.shown(22, 4))
        assertTrue(edit.offer(14))
        assertTrue(runCatching { edit.flush { error("rejected") } }.isFailure)
        assertEquals(22, edit.shown(22, 4))
    }

    @Test fun parsesTimeReadoutKindAndBottomProgressBar() {
        val prefs = TvRemoteHudPreferences.from(
            JSONObject()
                .put("timeReadoutKind", "PLAYBACK_PROGRESS")
                .put("bottomProgressBar", true)
        )
        assertTrue(prefs.modern)
        assertEquals("PLAYBACK_PROGRESS", prefs.timeKind)
        assertEquals(true, prefs.bottomProgressBar)

        val clockPrefs = TvRemoteHudPreferences.from(
            JSONObject()
                .put("timeReadoutKind", "CLOCK")
                .put("bottomProgressBar", false)
        )
        assertEquals("CLOCK", clockPrefs.timeKind)
        assertEquals(false, clockPrefs.bottomProgressBar)

        val invalidPrefs = TvRemoteHudPreferences.from(
            JSONObject().put("timeReadoutKind", "UNKNOWN")
        )
        assertNull(invalidPrefs.timeKind)
        assertNull(invalidPrefs.bottomProgressBar)
    }
}
