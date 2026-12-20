package io.github.kkwans.nasfilebrowser.player

import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference

enum class PlaybackAhead { UNKNOWN, FOREGROUND, WAITING_FOR_SPACE, BUFFERED_TO_END }

internal fun playbackAhead(covered: Boolean, waiting: Boolean, receiving: Boolean) = when {
    covered -> PlaybackAhead.BUFFERED_TO_END
    waiting -> PlaybackAhead.WAITING_FOR_SPACE
    receiving -> PlaybackAhead.FOREGROUND
    else -> PlaybackAhead.UNKNOWN
}

/** Round inward at both ends. An unknown index boundary provides no evidence. */
internal fun playedByteRanges(
    watched: List<CachedPlaybackRange>, offsetMs: Long, cutoffMs: Long, size: Long,
    boundary: (timeUs: Long, roundUp: Boolean) -> Long?,
): List<LongRange> = watched.mapNotNull { range ->
    val start = (range.startMs - offsetMs).coerceAtLeast(0)
    val end = minOf(range.endMs - offsetMs, cutoffMs)
    if (end <= start || end > Long.MAX_VALUE / 1000) return@mapNotNull null
    val from = boundary(start * 1000, true) ?: return@mapNotNull null
    val exclusive = boundary(end * 1000, false) ?: return@mapNotNull null
    if (from < 0 || exclusive > size || from >= exclusive) null else from until exclusive
}

data class PlaybackCacheRetention(
    val rewindMinutes: Int,
    val exitMinutes: Int,
    val rewindForever: Boolean = false,
    val exitForever: Boolean = false,
) {
    init { require(rewindMinutes in 0..30 && exitMinutes in 0..43200) }

    internal val rewindMs: Long get() = if (rewindForever) Long.MAX_VALUE else rewindMinutes * 60_000L

    internal fun updated(minutes: Int?, exit: Int?, forever: Boolean?, keepAfterExit: Boolean? = null) = PlaybackCacheRetention(
        minutes ?: rewindMinutes, exit ?: exitMinutes, forever ?: (minutes == null && rewindForever),
        keepAfterExit ?: (exit == null && exitForever),
    )
}

internal data class PlaybackRetentionPlan(
    val expired: Set<String>,
    val retained: Map<String, Long>,
    val nextDeadlineMs: Long?,
)

/** The persisted timestamp is never advanced by an inspection or by a timer. */
internal fun PlaybackCacheRetention.plan(
    now: Long, present: Set<String>, live: Set<String>, records: Map<String, *>,
): PlaybackRetentionPlan {
    val expired = mutableSetOf<String>()
    val retained = mutableMapOf<String, Long>()
    var next: Long? = null
    val grace = exitMinutes * 60_000L
    for (prefix in present) {
        if (prefix in live) continue
        val at = records[prefix] as? Long
        if (prefix.startsWith("temporary-") || at == null || at <= 0L ||
            (!exitForever && (grace == 0L || now - at >= grace))) {
            expired += prefix
        } else {
            retained[prefix] = at
            if (!exitForever) next = minOf(next ?: Long.MAX_VALUE, at.coerceAtMost(Long.MAX_VALUE - grace) + grace)
        }
    }
    return PlaybackRetentionPlan(expired, retained, next)
}

/** Only network transfers own bytes. A cached file read or a pre-seek
 * transfer ending late must never release the replacement request. */
internal class ForegroundRequest {
    private class Range(val source: Any, val from: Long, val until: Long)
    private val active = AtomicReference<Range?>()

    fun started(source: Any, from: Long, length: Long) {
        val until = if (length <= 0 || length > Long.MAX_VALUE - from) Long.MAX_VALUE else from + length
        active.set(Range(source, from, until))
    }

    fun ended(source: Any) {
        val current = active.get() ?: return
        if (current.source === source) active.compareAndSet(current, null)
    }

    fun reset() = active.set(null)

    fun hasSequentialBytes(cursor: Long, guard: Long): Boolean {
        val current = active.get() ?: return false
        return cursor > current.from && cursor <= current.until && cursor - current.from >= guard
    }

    fun nextMissing(start: Long, end: Long): Long {
        val current = active.get() ?: return start
        return if (start >= current.from && start < current.until) minOf(current.until, end) else start
    }

    fun beforeRequest(start: Long, length: Long): Long {
        val current = active.get() ?: return length
        return when {
            start < current.from -> minOf(length, current.from - start)
            start < current.until -> 0L
            else -> length
        }
    }
}

/** Transport ownership follows actual HTTP open/read calls, not an open
 * connection. A paused extractor can keep its last Range open indefinitely.
 * Never delay the playback thread; only the prefetch worker yields. */
internal class ForegroundTurn {
    private val inFlight = AtomicInteger()
    @Volatile private var lastTransfer = Long.MIN_VALUE

    fun begin() { inFlight.incrementAndGet() }

    fun end(nowNs: Long) {
        lastTransfer = nowNs
        inFlight.decrementAndGet()
    }

    // Only the worker consumes the first handoff. Do not multiply the grace
    // interval by the number of subsequent background requests.
    private var firstHandoff = true

    fun busy(nowNs: Long, openSequential: Boolean = false): Boolean {
        if (inFlight.get() > 0) return true
        val last = lastTransfer
        if (last == Long.MIN_VALUE) return false
        if (nowNs - last < 250_000_000L) return true
        if (openSequential && firstHandoff) {
            if (nowNs - last < 750_000_000L) return true
            firstHandoff = false
        }
        return false
    }

    companion object {
        const val CHUNK_BYTES = 2L * 1024 * 1024
        const val FRAGMENT_BYTES = 512L * 1024
    }
}

internal fun hasPlaybackReserve(snapshot: PlayerState?): Boolean =
    snapshot != null && snapshot.firstFrameRendered && snapshot.canSavePosition && !snapshot.seeking &&
        !snapshot.waitingForBuffer && !snapshot.ended && snapshot.positionMs >= 0 &&
        snapshot.seekError == null && snapshot.error == null && snapshot.rate.isFinite() &&
        snapshot.bufferedPositionMs - snapshot.positionMs >= 2_000L * maxOf(1f, snapshot.rate)

/** A hit wins immediately. A hole can wait only for its existing writer,
 * rechecking playback, cancellation and the original deadline on every wake. */
internal inline fun committedLength(
    cached: () -> Long, canWait: () -> Boolean, now: () -> Long, park: (Long) -> Unit,
): Long {
    var run = cached()
    if (run >= 0 || !canWait()) return run
    val start = now()
    do {
        val remaining = 60_000_000L - (now() - start)
        if (remaining <= 0) break
        park(minOf(remaining, 4_000_000L))
        run = cached()
    } while (run < 0 && canWait())
    return run
}

/** An in-queue forward seek can leave the extractor idle until playback catches up.
 * Keep its verified sequential cursor and current HTTP request in that case.
 * Never infer a byte offset from duration, a tail probe or a prior seek. */
internal fun canContinuePrefetch(
    targetMs: Long, bufferedBeforeSeek: LongRange?, cursor: Long, sequentialEnd: Long,
    pendingSeek: Boolean, hls: Boolean,
): Boolean = !hls && !pendingSeek && cursor > 0L && cursor == sequentialEnd &&
    bufferedBeforeSeek != null && targetMs in bufferedBeforeSeek
