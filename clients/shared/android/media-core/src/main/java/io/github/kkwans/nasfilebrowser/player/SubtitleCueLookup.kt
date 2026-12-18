package io.github.kkwans.nasfilebrowser.player

import androidx.media3.common.C
import androidx.media3.common.text.Cue
import androidx.media3.common.util.UnstableApi
import androidx.media3.extractor.text.CuesWithTiming

/** Owned by one track on the subtitle worker. Published cue lists are never mutated. */
@androidx.annotation.OptIn(UnstableApi::class)
internal class SubtitleCueLookup(initial: List<CuesWithTiming> = emptyList()) {
    private val entries = initial.toMutableList()
    val events: List<CuesWithTiming> get() = entries
    private var disjoint = entries.indices.all(::isDisjointAt)
    private var fromUs = 0L
    private var untilUs = 0L
    private var cached: List<Cue> = emptyList()

    private fun isDisjointAt(index: Int): Boolean {
        val event = entries[index]
        return event.durationUs != C.TIME_UNSET && event.endTimeUs >= event.startTimeUs &&
            (index == 0 || entries[index - 1].endTimeUs <= event.startTimeUs)
    }

    fun add(event: CuesWithTiming) {
        entries.add(event)
        disjoint = disjoint && isDisjointAt(entries.lastIndex)
        invalidate()
    }

    fun remove(event: CuesWithTiming) {
        entries.remove(event)
        invalidate()
    }

    private fun invalidate() {
        untilUs = 0L
        cached = emptyList()
    }

    fun at(timeUs: Long): List<Cue> {
        if (timeUs < 0 || entries.isEmpty()) return emptyList()
        if (disjoint) {
            var low = 0
            var high = entries.size
            while (low < high) {
                val mid = (low + high) ushr 1
                if (entries[mid].startTimeUs <= timeUs) low = mid + 1 else high = mid
            }
            val event = entries.getOrNull(low - 1)
            return if (event != null && timeUs < event.endTimeUs) event.cues else emptyList()
        }
        if (timeUs >= fromUs && timeUs < untilUs) return cached

        // A seek can append older packets. Keep source order and bracket the
        // clock with the closest changes on either side, including empty clears.
        var start = 0L
        var end = Long.MAX_VALUE
        var indefinite: CuesWithTiming? = null
        val candidates = ArrayList<CuesWithTiming>()
        for (index in entries.indices) {
            val event = entries[index]
            if (event.durationUs != C.TIME_UNSET && event.endTimeUs <= timeUs) {
                start = maxOf(start, event.endTimeUs)
            } else if (event.startTimeUs > timeUs) {
                end = minOf(end, event.startTimeUs)
            } else if (event.durationUs == C.TIME_UNSET) {
                // As with maxByOrNull, the first packet wins a timestamp tie.
                if (indefinite == null || event.startTimeUs > indefinite.startTimeUs) indefinite = event
                if (event === indefinite) candidates.add(event)
            } else {
                start = maxOf(start, event.startTimeUs)
                end = minOf(end, event.endTimeUs)
                candidates.add(event)
            }
        }
        cached = buildList {
            for (event in candidates) {
                if (event.durationUs != C.TIME_UNSET || event === indefinite) addAll(event.cues)
            }
        }
        fromUs = maxOf(start, indefinite?.startTimeUs ?: 0L)
        untilUs = end
        return cached
    }
}
