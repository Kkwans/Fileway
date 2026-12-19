package io.github.kkwans.nasfilebrowser.player

import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.Timeline
import androidx.media3.exoplayer.LoadControl
import androidx.media3.exoplayer.analytics.PlayerId
import androidx.media3.exoplayer.source.MediaSource.MediaPeriodId
import androidx.media3.exoplayer.source.SinglePeriodTimeline
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
class PlaybackLoadControlTest {
    private val timeline: Timeline = SinglePeriodTimeline(
        600_000_000L,
        true,
        false,
        false,
        null,
        MediaItem.EMPTY,
    )

    private fun params(bufferedMs: Long, rebuffering: Boolean) = LoadControl.Parameters(
        PlayerId.UNSET,
        timeline,
        MediaPeriodId(timeline.getUidOfPeriod(0)),
        0L,
        bufferedMs * 1_000L,
        1f,
        true,
        rebuffering,
        C.TIME_UNSET,
        0L,
    )

    @Test fun initialPlaybackStartsAtConfiguredOneSecondBuffer() {
        val control = PlaybackLoadControl()
        control.onPrepared(PlayerId.UNSET)
        assertFalse(control.shouldStartPlayback(params(900L, rebuffering = false)))
        assertEquals(90, control.percent)
        assertTrue(control.shouldStartPlayback(params(1_000L, rebuffering = false)))
        assertEquals(100, control.percent)
    }

    @Test fun rebufferResumesAtConfiguredOneAndHalfSecondBuffer() {
        val control = PlaybackLoadControl()
        control.onPrepared(PlayerId.UNSET)
        assertFalse(control.shouldStartPlayback(params(1_200L, rebuffering = true)))
        assertEquals(80, control.percent)
        assertTrue(control.shouldStartPlayback(params(1_500L, rebuffering = true)))
        assertEquals(100, control.percent)
    }
}
