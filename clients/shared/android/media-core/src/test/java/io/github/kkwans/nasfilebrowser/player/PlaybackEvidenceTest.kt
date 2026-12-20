package io.github.kkwans.nasfilebrowser.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PlaybackEvidenceTest {
    @Test fun nonUniformIndexPreservesSkippedGapAndFullFiveMinuteProtection() {
        val index = sortedMapOf(0L to 0L, 1000L to 3L, 2000L to 50L, 5000L to 80L, 7000L to 351L, 8000L to 500L)
        val watched = listOf(CachedPlaybackRange(60100, 62300), CachedPlaybackRange(65000, 400000))
        fun mapped(current: Long) = playedByteRanges(watched, 60000, current - 300000, 500) { us, up ->
            val ms = us / 1000
            if (up) index.entries.firstOrNull { it.key >= ms }?.value
            else index.entries.lastOrNull { it.key <= ms }?.value
        }
        assertTrue(mapped(300000).isEmpty())
        assertEquals(listOf(3L until 50L), mapped(306999))
        assertEquals(listOf(3L until 50L, 80L until 351L), mapped(307000))
        assertEquals(listOf(3L until 50L, 80L until 351L), mapped(307999))
    }

    @Test fun missingAndInvalidBoundariesNeverAuthorizeRemoval() {
        val ranges = listOf(CachedPlaybackRange(0, 1000))
        assertTrue(playedByteRanges(ranges, 0, 1000, 25) { _, _ -> null }.isEmpty())
        assertTrue(playedByteRanges(ranges, 0, 1000, 25) { _, up -> if (up) 20L else 10L }.isEmpty())
        assertTrue(playedByteRanges(ranges, 0, 1000, 25) { _, up -> if (up) 1L else 26L }.isEmpty())
        assertTrue(playedByteRanges(ranges, 0, -1, 25) { _, _ -> error("protected") }.isEmpty())
    }

    @Test fun idleAndReceivingNeverImplyCompleteOrWaiting() {
        assertEquals(PlaybackAhead.UNKNOWN, playbackAhead(false, false, false))
        assertEquals(PlaybackAhead.FOREGROUND, playbackAhead(false, false, true))
        assertEquals(PlaybackAhead.WAITING_FOR_SPACE, playbackAhead(false, true, false))
        assertEquals(PlaybackAhead.BUFFERED_TO_END, playbackAhead(true, true, false))
    }
}
