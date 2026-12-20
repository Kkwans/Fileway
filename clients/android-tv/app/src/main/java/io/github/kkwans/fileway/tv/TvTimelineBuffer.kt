package io.github.kkwans.fileway.tv

/** Source times only. Neither the byte budget nor the transfer rate describes playable time. */
internal fun tvBufferAheadMs(position: Long, buffered: Long, duration: Long): Long {
    if (duration <= 0) return 0
    return (buffered.coerceIn(0, duration) - position.coerceIn(0, duration)).coerceAtLeast(0)
}

internal fun tvBufferLabel(aheadMs: Long): String? = when {
    aheadMs <= 0 -> null
    aheadMs < 1_000 -> "连续缓冲不足 1 秒"
    aheadMs < 60_000 -> "连续缓冲 ${aheadMs / 1_000} 秒"
    else -> "连续缓冲 ${tvHudTime(aheadMs)}"
}

/** Union in source milliseconds before normalising. Never bridge an unmapped gap. */
internal fun tvDiskCoverage(duration: Long, mapped: List<TvCachedRange>): List<TvCachedRange> {
    if (duration <= 0) return emptyList()
    val sorted = mapped.mapNotNull { range ->
        val start = range.startMs.coerceIn(0, duration)
        val end = range.endMs.coerceIn(0, duration)
        if (end > start) TvCachedRange(start, end) else null
    }.sortedBy { it.startMs }
    return buildList<TvCachedRange> {
        for (span in sorted) {
            val previous = lastOrNull()
            if (previous == null || previous.endMs < span.startMs) add(span)
            else if (span.endMs > previous.endMs) set(lastIndex, TvCachedRange(previous.startMs, span.endMs))
        }
    }
}

/** Only the playhead and engine end change on each tick. Disk spans are already sorted and disjoint. */
internal fun tvTimelineCoverage(
    duration: Long, position: Long, buffered: Long, disk: List<TvCachedRange>,
): List<Pair<Float, Float>> {
    if (duration <= 0) return emptyList()
    val played = position.coerceIn(0, duration)
    var through = buffered.coerceIn(played, duration)
    return buildList {
        for (span in disk) {
            if (span.startMs <= through) through = maxOf(through, span.endMs)
            else add(span.startMs.toFloat() / duration to span.endMs.toFloat() / duration)
        }
        if (through > played) add(0, played.toFloat() / duration to through.toFloat() / duration)
    }
}
