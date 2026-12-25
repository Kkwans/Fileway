package io.github.kkwans.fileway.tv

import io.github.kkwans.nasfilebrowser.player.CachedPlaybackRange
import io.github.kkwans.nasfilebrowser.player.PlaybackAhead
import io.github.kkwans.nasfilebrowser.player.PlaybackCacheState
import io.github.kkwans.nasfilebrowser.player.PlaybackIo
import io.github.kkwans.nasfilebrowser.player.PrefetchActivity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class TvBufferReadoutTest {
    @Test fun hidesSpeedForOfflineDownloads() {
        assertNull(tvBufferSpeedText(0L, null, 0L, 100_000L, downloadSource = true))
        assertNull(tvBufferSpeedText(2_048_000L, null, 0L, 100_000L, downloadSource = true))
    }

    @Test fun showsActiveSpeedWhenTransferring() {
        val state = PlaybackCacheState(limitBytes = 500_000_000L)
        assertEquals(tvSpeed(4_194_304L), tvBufferSpeedText(4_194_304L, state, 0L, 100_000L, downloadSource = false))
    }

    @Test fun distinguishesCompleteCappedDisabledAndZeroSpeed() {
        val completeByActivity = PlaybackCacheState(
            limitBytes = 500_000_000L,
            io = PlaybackIo(activity = PrefetchActivity.COMPLETE),
        )
        assertEquals("已缓冲完", tvBufferSpeedText(0L, completeByActivity, 10_000L, 100_000L, false))

        val completeByRange = PlaybackCacheState(
            limitBytes = 500_000_000L,
            ranges = listOf(CachedPlaybackRange(0L, 99_500L)),
        )
        assertEquals("已缓冲完", tvBufferSpeedText(0L, completeByRange, 10_000L, 100_000L, false))

        val cappedByWindow = PlaybackCacheState(
            limitBytes = 500_000_000L,
            usedBytes = 200_000_000L,
            io = PlaybackIo(activity = PrefetchActivity.WINDOW_FULL),
        )
        assertEquals("缓冲已达上限", tvBufferSpeedText(0L, cappedByWindow, 10_000L, 100_000L, false))

        val cappedByPause = PlaybackCacheState(
            limitBytes = 500_000_000L,
            usedBytes = 500_000_000L,
            prefetchPaused = true,
        )
        assertEquals("缓冲已达上限", tvBufferSpeedText(0L, cappedByPause, 10_000L, 100_000L, false))

        val waitingSpace = PlaybackCacheState(
            limitBytes = 500_000_000L,
            io = PlaybackIo(ahead = PlaybackAhead.WAITING_FOR_SPACE),
        )
        assertEquals("缓冲已达上限", tvBufferSpeedText(0L, waitingSpace, 10_000L, 100_000L, false))

        val disabled = PlaybackCacheState(
            limitBytes = 500_000_000L,
            io = PlaybackIo(activity = PrefetchActivity.DISABLED),
        )
        assertEquals("预缓冲关闭", tvBufferSpeedText(0L, disabled, 10_000L, 100_000L, false))

        val zeroBuffering = PlaybackCacheState(
            limitBytes = 500_000_000L,
            usedBytes = 10_000_000L,
            io = PlaybackIo(activity = PrefetchActivity.READING),
        )
        assertEquals("0 KB/s", tvBufferSpeedText(0L, zeroBuffering, 10_000L, 100_000L, false))
    }
}
