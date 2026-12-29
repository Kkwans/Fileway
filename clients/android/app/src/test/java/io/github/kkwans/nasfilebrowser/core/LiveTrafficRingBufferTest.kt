package io.github.kkwans.nasfilebrowser.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Calendar
import java.util.TimeZone

class LiveTrafficRingBufferTest {
    @Test
    fun bufferPrunesPointsOlderThanTwoHours() {
        val buffer = LiveTrafficRingBuffer(maxRetentionMs = 7_200_000L)
        buffer.append(LiveTrafficPoint(timestampMs = 0L, downloadBps = 100.0, uploadBps = 50.0, rxBytes = 100, txBytes = 50))
        buffer.append(LiveTrafficPoint(timestampMs = 3_600_000L, downloadBps = 200.0, uploadBps = 80.0, rxBytes = 200, txBytes = 80))
        buffer.append(LiveTrafficPoint(timestampMs = 7_200_001L, downloadBps = 300.0, uploadBps = 90.0, rxBytes = 300, txBytes = 90))
        val snap = buffer.snapshot()
        assertEquals(2, snap.size)
        assertEquals(3_600_000L, snap.first().timestampMs)
        assertEquals(7_200_001L, snap.last().timestampMs)
    }

    @Test
    fun windowViewSlicesAndAggregatesAccurately() {
        val base = 10_000_000L
        val points = listOf(
            LiveTrafficPoint(base - 3600_000L, 10.0, 5.0, rxBytes = 1000, txBytes = 500),
            LiveTrafficPoint(base - 240_000L, 20.0, 10.0, rxBytes = 2000, txBytes = 1000),
            LiveTrafficPoint(base - 30_000L, 40.0, 20.0, rxBytes = 4000, txBytes = 2000),
            LiveTrafficPoint(base, 60.0, 30.0, rxBytes = 6000, txBytes = 3000),
        )
        val m1 = buildLiveTrafficWindowView(points, LiveTrafficWindow.M1, nowMs = base)
        assertEquals(2, m1.points.size)
        assertEquals(10_000L, m1.windowRxBytes)
        assertEquals(5_000L, m1.windowTxBytes)
        assertEquals(60.0, m1.peakBps, 0.001)

        val m5 = buildLiveTrafficWindowView(points, LiveTrafficWindow.M5, nowMs = base)
        assertEquals(3, m5.points.size)
        assertEquals(12_000L, m5.windowRxBytes)

        val h2 = buildLiveTrafficWindowView(points, LiveTrafficWindow.H2, nowMs = base)
        assertEquals(4, h2.points.size)
        assertEquals(13_000L, h2.windowRxBytes)
    }

    @Test
    fun windowViewDownsamplesOverMaxBucketsWhilePreservingBytes() {
        val base = 20_000_000L
        val points = (0 until 300).map { i ->
            LiveTrafficPoint(
                timestampMs = base + i * 1000L,
                downloadBps = 100.0,
                uploadBps = 50.0,
                rxBytes = 100L,
                txBytes = 50L,
            )
        }
        val view = buildLiveTrafficWindowView(
            allPoints = points,
            window = LiveTrafficWindow.M5,
            nowMs = base + 299_000L,
            maxBuckets = 120,
        )
        assertTrue(view.points.size <= 120)
        assertEquals(30_000L, view.windowRxBytes)
        assertEquals(15_000L, view.windowTxBytes)
        assertEquals(30_000L, view.points.sumOf { it.rxBytes })
        assertEquals(15_000L, view.points.sumOf { it.txBytes })
    }

    @Test
    fun formatClockTimeOutputsExactHoursMinutesSeconds() {
        val tz = TimeZone.getTimeZone("GMT+8")
        val cal = Calendar.getInstance(tz).apply {
            set(2026, Calendar.DECEMBER, 29, 10, 22, 38)
            set(Calendar.MILLISECOND, 0)
        }
        assertEquals("10:22:38", formatClockTime(cal.timeInMillis, tz))
    }
}
