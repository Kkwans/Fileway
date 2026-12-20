package io.github.kkwans.fileway.tv

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class TvTimelineBufferTest {
    @Test fun shortBufferOnLongMovieKeepsItsRealDuration() {
        val ahead = tvBufferAheadMs(3_600_000, 3_630_750, 7_200_000)
        assertEquals(30_750L, ahead)
        assertEquals("连续缓冲 30 秒", tvBufferLabel(ahead))
        assertEquals("连续缓冲不足 1 秒", tvBufferLabel(999))
        assertEquals("连续缓冲 01:01", tvBufferLabel(61_000))
    }

    @Test fun staleOrUnknownBufferIsNeverReportedAsPlayable() {
        assertNull(tvBufferLabel(tvBufferAheadMs(90_000, 80_000, 120_000)))
        assertNull(tvBufferLabel(tvBufferAheadMs(0, 80_000, 0)))
        assertEquals(500L, tvBufferAheadMs(119_500, Long.MAX_VALUE, 120_000))
    }

    @Test fun diskSpansKeepHolesAndNeverExtrapolateMissingTime() {
        val spans = listOf(TvCachedRange(-500, 250), TvCachedRange(500, 400), TvCachedRange(750, 1500))
        assertEquals(listOf(TvCachedRange(0, 250), TvCachedRange(750, 1000)), tvDiskCoverage(1000, spans))
        assertEquals(emptyList<TvCachedRange>(), tvDiskCoverage(0, spans))
        assertEquals(emptyList<TvCachedRange>(), tvDiskCoverage(1000, emptyList()))
    }

    @Test fun combinedTrackPaintsEachUnplayedIntervalOnceAndPreservesHoles() {
        val disk = tvDiskCoverage(1000, listOf(TvCachedRange(750, 950), TvCachedRange(400, 500),
            TvCachedRange(500, 600), TvCachedRange(350, 480), TvCachedRange(0, 150)))
        assertEquals(listOf(.2f to .6f, .75f to .95f), tvTimelineCoverage(1000, 200, 420, disk))
        assertEquals(listOf(.45f to .6f, .75f to .95f), tvTimelineCoverage(1000, 450, 0, disk))
        assertEquals(listOf(.2f to 1f), tvTimelineCoverage(1000, 200, Long.MAX_VALUE, disk))
        assertEquals(emptyList<Pair<Float, Float>>(), tvTimelineCoverage(0, 0, 10, disk))
        assertEquals(emptyList<Pair<Float, Float>>(), tvTimelineCoverage(1000, 960, 0, disk))
    }
}
