package io.github.kkwans.fileway.tv

import io.github.kkwans.nasfilebrowser.data.PlayerTimeReadoutKind
import io.github.kkwans.nasfilebrowser.data.formatPlaybackProgressReadout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class TvTimeReadoutTest {
    @Test
    fun formatPlaybackProgressReadoutMatchesExpectedFormatsAndClamping() {
        assertNull(formatPlaybackProgressReadout(1_000L, 0L))
        assertNull(formatPlaybackProgressReadout(0L, -5_000L))
        assertEquals("1:23:45 / 2:12:20", formatPlaybackProgressReadout(5_025_000L, 7_940_000L))
        assertEquals("0:00:00 / 2:12:20", formatPlaybackProgressReadout(-1_000L, 7_940_000L))
        assertEquals("2:12:20 / 2:12:20", formatPlaybackProgressReadout(9_000_000L, 7_940_000L))
        assertEquals("12:34 / 45:10", formatPlaybackProgressReadout(754_000L, 2_710_000L))
        assertEquals("00:05 / 00:59", formatPlaybackProgressReadout(5_000L, 59_000L))
    }

    @Test
    fun restoreTimeReadoutKindDefaultsSafelyToClock() {
        assertEquals(TvTimeReadoutKind.CLOCK, TvTimeReadoutKind.restore(null))
        assertEquals(TvTimeReadoutKind.CLOCK, TvTimeReadoutKind.restore("UNKNOWN"))
        assertEquals(TvTimeReadoutKind.PLAYBACK_PROGRESS, TvTimeReadoutKind.restore("PLAYBACK_PROGRESS"))
        assertEquals(PlayerTimeReadoutKind.SYSTEM_TIME, PlayerTimeReadoutKind.entries.first())
    }
}
