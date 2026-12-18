package io.github.kkwans.fileway.tv

import io.github.kkwans.nasfilebrowser.core.NativeTransport
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import org.json.JSONObject

/** Lease totals are monotonic. Never combine samples from different streams. */
internal class TvUpstreamRate {
    private var bytes = 0L
    private var elapsed = 0L
    private var started = false

    fun sample(total: Long, millis: Long): Long {
        val delta = total - bytes
        val period = millis - elapsed
        val initial = !started
        started = true
        bytes = total
        elapsed = millis
        if (initial && millis > 1_000) return 0 // HUD opened mid-stream; avoid reporting a lifetime average.
        if (total < 0 || millis < 0 || period <= 0 || delta <= 0) return 0
        return (delta.toDouble() * 1000 / period).toLong()
    }
}

/** The catalogue and UGreen streams bypass the file cache. Read only the
 * transport's local counter, never the bitrate, the on-disk bytes or UI time.
 * Created and collected on the media controller's main dispatcher. */
internal class TvStreamMeter {
    private val rate = MutableStateFlow(0L)
    val speed = rate.asStateFlow()
    private var revision = 0L

    fun reset() {
        revision++
        rate.value = 0L
    }

    suspend fun observe(session: String, url: String, current: () -> Boolean) {
        if (!current()) return
        reset()
        val ticket = revision
        val command = JSONObject().put("op", "lease_stats").put("session", session).put("url", url)
        var samples = TvUpstreamRate()
        try {
            while (ticket == revision && current()) {
                if (rate.subscriptionCount.value == 0) {
                    rate.value = 0L
                    rate.subscriptionCount.first { it > 0 }
                    if (ticket != revision || !current()) return
                    samples = TvUpstreamRate()
                }
                val value = try {
                    val stats = NativeTransport.call(command) as JSONObject
                    samples.sample(stats.getLong("upstreamBytes"), stats.getLong("elapsedMillis"))
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    samples = TvUpstreamRate()
                    0L
                }
                if (ticket != revision || !current()) return
                rate.value = value
                delay(500)
            }
        } finally {
            if (ticket == revision) rate.value = 0L
        }
    }
}
