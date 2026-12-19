package io.github.kkwans.fileway.tv

import org.junit.Assert.assertEquals
import org.junit.Test

class TvSeekFeedbackTest {
    @Test fun bubbleIsCenteredAndClampedEvenAtTheEndpoints() {
        assertEquals(0, tvSeekHintLeft(800, 180, 0f))
        assertEquals(310, tvSeekHintLeft(800, 180, .5f))
        assertEquals(620, tvSeekHintLeft(800, 180, 1f))
        assertEquals(0, tvSeekHintLeft(100, 180, .5f))
    }

    @Test fun positionPercentageIsUnrelatedToTheWaitIndicator() {
        val jump = TvSeekCue(10_000, 25_000)
        assertEquals("快进", jump.direction)
        assertEquals("15 秒", jump.jump)
        assertEquals("16.7%", jump.percent(150_000))
        assertEquals(jump.percent(150_000), jump.copy(waiting = true).percent(150_000))
        assertEquals("", jump.percent(0))
        assertEquals("99.9%", TvSeekCue(0, 149_999).percent(150_000))
        assertEquals("100%", TvSeekCue(0, 150_000).percent(150_000))
    }

    @Test fun backwardsAndLongDurationUseTheSourceTimeline() {
        val jump = TvSeekCue(3_667_000, 0)
        assertEquals("快退", jump.direction)
        assertEquals("1:01:07", jump.jump)
        assertEquals("0%", jump.percent(9_000_000))
    }

    @Test fun accumulatorStacksRepeatedPressesBeforeCommitAndAcrossRapidTaps() {
        var acc = TvSeekAccumulator()
        acc = acc.step(8_000L, livePositionMs = 100_000L, durationMs = 600_000L)
        assertEquals(108_000L, acc.pendingTargetMs)
        assertEquals("快进", acc.cue?.direction)
        assertEquals("8 秒", acc.cue?.jump)

        acc = acc.step(8_000L, livePositionMs = 100_000L, durationMs = 600_000L)
        assertEquals(116_000L, acc.pendingTargetMs)
        assertEquals("16 秒", acc.cue?.jump)

        acc = acc.step(8_000L, livePositionMs = 100_000L, durationMs = 600_000L)
        assertEquals(124_000L, acc.pendingTargetMs)
        assertEquals("24 秒", acc.cue?.jump)

        // Commit resets pendingTargetMs while preserving cue for continuous stacking if pressed right after commit.
        acc = acc.committed()
        assertEquals(null, acc.pendingTargetMs)
        assertEquals(124_000L, acc.cue?.target)

        acc = acc.step(-8_000L, livePositionMs = 120_000L, durationMs = 600_000L)
        assertEquals(100_000L, acc.originMs)
        assertEquals(116_000L, acc.pendingTargetMs)
        assertEquals("16 秒", acc.cue?.jump)

        acc = acc.step(500_000L, livePositionMs = 120_000L, durationMs = 600_000L)
        assertEquals(600_000L, acc.pendingTargetMs)

        val cleared = acc.cleared()
        assertEquals(null, cleared.cue)
        assertEquals(null, cleared.originMs)
    }

    @Test fun accumulatorJumpToReplacesPendingTarget() {
        val acc = TvSeekAccumulator()
            .step(8_000L, livePositionMs = 50_000L, durationMs = 300_000L)
            .jumpTo(12_000L, livePositionMs = 50_000L, durationMs = 300_000L)
        assertEquals(null, acc.pendingTargetMs)
        assertEquals(12_000L, acc.cue?.target)
        assertEquals("快退", acc.cue?.direction)
    }
}
