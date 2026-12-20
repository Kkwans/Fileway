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

internal fun tvDiskCoverage(duration: Long, mapped: List<TvCachedRange>): List<Pair<Float, Float>> {
    if (duration <= 0) return emptyList()
    return mapped.mapNotNull { range ->
        val start = range.startMs.coerceIn(0, duration)
        val end = range.endMs.coerceIn(0, duration)
        if (end > start) start.toFloat() / duration to end.toFloat() / duration else null
    }
}
