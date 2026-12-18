package io.github.kkwans.nasfilebrowser.player

import androidx.media3.common.C
import androidx.media3.common.text.Cue
import androidx.media3.common.util.UnstableApi
import androidx.media3.extractor.text.CuesWithTiming
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Test

@androidx.annotation.OptIn(UnstableApi::class)
class SubtitleCueLookupTest {
    private fun event(start: Long, duration: Long, vararg lines: String) =
        CuesWithTiming(lines.map { Cue.Builder().setText(it).build() }, start, duration)

    private fun SubtitleCueLookup.lines(timeUs: Long) = at(timeUs).map { it.text.toString() }

    @Test fun disjointCuesIncludeStartAndExcludeEndAcrossSeeks() {
        val first = event(123, 100, "first")
        val track = SubtitleCueLookup(listOf(first, event(223, 0, "zero"), event(223, 10, "next")))
        assertEquals(emptyList<String>(), track.lines(233))
        assertEquals(listOf("next"), track.lines(223))
        assertSame(first.cues.single(), track.at(222).single())
        assertEquals(listOf("first"), track.lines(123))
        assertEquals(emptyList<String>(), track.lines(122))
        track.add(event(250, 10, "last"))
        assertEquals(emptyList<String>(), track.lines(249))
        assertEquals(listOf("last"), track.lines(250))
    }

    @Test fun overlapPreservesPacketOrderIndefiniteTieAndEmptyClear() {
        val track = SubtitleCueLookup(listOf(
            event(80, 50, "upper", "lower"), event(0, C.TIME_UNSET, "old"),
            event(90, C.TIME_UNSET, "first"), event(90, C.TIME_UNSET, "tie"),
            event(10, 90, "long"), event(110, C.TIME_UNSET),
        ))
        assertEquals(listOf("upper", "lower", "first", "long"), track.lines(90))
        assertEquals(listOf("upper", "lower", "first"), track.lines(100))
        assertEquals(listOf("upper", "lower"), track.lines(110))
        assertEquals(emptyList<String>(), track.lines(130))
        assertEquals(listOf("upper", "lower", "first"), track.lines(109))
        assertEquals(listOf("upper", "lower", "old", "long"), track.lines(89))
        assertEquals(emptyList<String>(), track.lines(-1))
        assertEquals(listOf("old"), track.lines(0))
    }

    @Test fun outOfOrderAppendAndEvictionInvalidateOnlyThisTrackAndKeepPostedFramesIntact() {
        val track = SubtitleCueLookup(listOf(event(5, 50, "caption")))
        val other = SubtitleCueLookup(listOf(event(0, C.TIME_UNSET, "other")))
        val late = event(1, C.TIME_UNSET, "late")
        assertEquals(listOf("caption"), track.lines(10))
        track.add(late)
        val posted = track.at(10)
        assertSame(posted, track.at(9))
        val clear = event(8, C.TIME_UNSET)
        track.add(clear)
        assertEquals(listOf("caption"), track.lines(10))
        track.remove(clear)
        assertEquals(listOf("caption", "late"), track.lines(10))
        track.remove(late)
        assertEquals(listOf("caption"), track.lines(10))
        assertEquals(listOf("caption", "late"), posted.map { it.text.toString() })
        assertEquals(listOf("other"), other.lines(10))
    }
}
