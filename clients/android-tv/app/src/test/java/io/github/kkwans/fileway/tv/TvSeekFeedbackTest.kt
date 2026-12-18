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
}
