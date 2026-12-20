package io.github.kkwans.nasfilebrowser.player

import java.util.TreeMap

/** Source-time evidence for one playback session. Only adjacent playing
 * samples in the same uninterrupted run can establish a watched interval. */
internal class PlayedHistory {
    private data class Sample(val position: Long, val elapsed: Long, val rate: Float, val generation: Long)
    private var previous: Sample? = null
    private val watched = TreeMap<Long, Long>()

    @Synchronized
    fun discontinuity() { previous = null }

    @Synchronized
    fun sample(positionMs: Long, elapsedMs: Long, rate: Float, playing: Boolean, generation: Long) {
        val prior = previous
        previous = null
        if (!playing || positionMs < 0 || elapsedMs < 0 || !rate.isFinite() || rate <= 0) return
        previous = Sample(positionMs, elapsedMs, rate, generation)
        if (prior == null || prior.generation != generation || prior.position >= positionMs) return
        val elapsed = elapsedMs - prior.elapsed
        // Seek notifications are authoritative. Also reject stale samples and
        // implausible jumps if the player clock changes before its callback.
        if (elapsed !in 1L..5000L || positionMs - prior.position > elapsed * maxOf(rate, prior.rate) + 100) return
        val left = watched.floorEntry(prior.position)
        val start = if (left != null && left.value >= prior.position) left.key else prior.position
        var end = maxOf(positionMs, watched[start] ?: positionMs)
        while (true) {
            val next = watched.higherEntry(start) ?: break
            if (next.key > end) break
            end = maxOf(end, next.value)
            watched.remove(next.key)
        }
        watched[start] = end
        // Forget evidence rather than coalescing unseen gaps after heavy scrubbing.
        if (watched.size > 512) watched.pollFirstEntry()
    }

    @Synchronized
    fun ranges(): List<CachedPlaybackRange> = watched.map { CachedPlaybackRange(it.key, it.value) }
}
