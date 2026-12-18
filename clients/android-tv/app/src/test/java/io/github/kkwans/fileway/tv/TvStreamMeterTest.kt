package io.github.kkwans.fileway.tv

import org.junit.Assert.assertEquals
import org.junit.Test

class TvStreamMeterTest {
    @Test fun upstreamTrafficUsesElapsedTimeAndReturnsToIdle() {
        val meter = TvUpstreamRate()
        assertEquals(0L, meter.sample(0, 0))
        assertEquals(2_000L, meter.sample(1_000, 500))
        assertEquals(1_000L, meter.sample(1_750, 1_250))
        assertEquals(0L, meter.sample(1_750, 1_750))
        assertEquals(0L, meter.sample(1_750, 1_750))
    }

    @Test fun aLateHudOrACounterResetDoesNotDisplayStaleThroughput() {
        val meter = TvUpstreamRate()
        assertEquals(0L, meter.sample(2_000_000, 60_000))
        assertEquals(200L, meter.sample(2_000_100, 60_500))
        assertEquals(0L, meter.sample(50, 100))
        assertEquals(500L, meter.sample(300, 600))
    }
}
