package io.github.kkwans.nasfilebrowser.core

import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import kotlin.math.ceil
import kotlin.math.max

enum class LiveTrafficWindow(val seconds: Int, val label: String) {
    M1(60, "1分"),
    M5(300, "5分"),
    M15(900, "15分"),
    M30(1800, "30分"),
    H1(3600, "1时"),
    H2(7200, "2时"),
}

data class LiveTrafficPoint(
    val timestampMs: Long,
    val downloadBps: Double,
    val uploadBps: Double,
    val rxBytes: Long = 0L,
    val txBytes: Long = 0L,
)

data class LiveTrafficWindowView(
    val points: List<LiveTrafficPoint>,
    val windowRxBytes: Long,
    val windowTxBytes: Long,
    val peakBps: Double,
)

/**
 * Lightweight in-memory ring buffer keeping up to 2 hours of 1-second live traffic samples
 * across screen navigations while the app process is alive.
 */
class LiveTrafficRingBuffer(
    private val maxRetentionMs: Long = 7_200_000L,
    private val maxPoints: Int = 7_205,
) {
    private val points = ArrayDeque<LiveTrafficPoint>()

    @Synchronized
    fun append(point: LiveTrafficPoint) {
        points.addLast(point)
        val cutoff = point.timestampMs - maxRetentionMs
        while (points.size > maxPoints || (points.isNotEmpty() && points.first().timestampMs < cutoff)) {
            points.removeFirst()
        }
    }

    @Synchronized
    fun snapshot(): List<LiveTrafficPoint> = points.toList()

    @Synchronized
    fun clear() {
        points.clear()
    }
}

fun buildLiveTrafficWindowView(
    allPoints: List<LiveTrafficPoint>,
    window: LiveTrafficWindow,
    nowMs: Long = allPoints.lastOrNull()?.timestampMs ?: System.currentTimeMillis(),
    maxBuckets: Int = 120,
): LiveTrafficWindowView {
    if (allPoints.isEmpty()) {
        return LiveTrafficWindowView(emptyList(), 0L, 0L, 0.0)
    }
    val cutoff = nowMs - window.seconds * 1000L
    val inWindow = allPoints.filter { it.timestampMs in cutoff..nowMs }
    if (inWindow.isEmpty()) {
        return LiveTrafficWindowView(emptyList(), 0L, 0L, 0.0)
    }
    val windowRx = inWindow.sumOf { it.rxBytes.coerceAtLeast(0L) }
    val windowTx = inWindow.sumOf { it.txBytes.coerceAtLeast(0L) }

    val safeBuckets = maxBuckets.coerceAtLeast(2)
    val displayPoints = if (inWindow.size <= safeBuckets) {
        inWindow
    } else {
        val bucketSize = ceil(inWindow.size.toDouble() / safeBuckets.toDouble()).toInt().coerceAtLeast(1)
        inWindow.chunked(bucketSize).map { chunk ->
            val count = chunk.size.toDouble()
            LiveTrafficPoint(
                timestampMs = chunk.last().timestampMs,
                downloadBps = chunk.sumOf { it.downloadBps } / count,
                uploadBps = chunk.sumOf { it.uploadBps } / count,
                rxBytes = chunk.sumOf { it.rxBytes.coerceAtLeast(0L) },
                txBytes = chunk.sumOf { it.txBytes.coerceAtLeast(0L) },
            )
        }
    }
    val peak = displayPoints.maxOfOrNull { max(it.downloadBps, it.uploadBps) } ?: 0.0
    return LiveTrafficWindowView(
        points = displayPoints,
        windowRxBytes = windowRx,
        windowTxBytes = windowTx,
        peakBps = peak,
    )
}

fun formatClockTime(
    timestampMs: Long,
    timeZone: TimeZone = TimeZone.getDefault(),
): String {
    val fmt = SimpleDateFormat("HH:mm:ss", Locale.ROOT).apply {
        this.timeZone = timeZone
    }
    return fmt.format(Date(timestampMs))
}
