package io.github.kkwans.fileway.tv

import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Test

class TvLayoutTest {
    @Test fun defaultWindowAlignsTopBarContentAndHud() {
        val frame = TvLayout(960.dp, 540.dp, 5)
        assertEquals(48.dp, frame.horizontal)
        assertEquals(27.dp, frame.vertical)
        assertEquals(94.dp, frame.contentTop)
        assertEquals(864.dp, frame.contentWidth)
        assertEquals(28.dp, frame.playerVertical)
        assertEquals(480.dp, frame.horizontal + frame.contentWidth / 2)
    }

    @Test fun zeroCalibrationRemovesOverscanWithoutPushingTextToTheScreenEdge() {
        val frame = TvLayout(960.dp, 540.dp, 0)
        assertEquals(0.dp, frame.overscanX)
        assertEquals(0.dp, frame.overscanY)
        assertEquals(25.dp, frame.horizontal)
        assertEquals(16.dp, frame.vertical)
        assertEquals(35.dp, frame.playerHorizontal)
    }

    @Test fun projectionCalibrationUsesActualWindowAndKeepsTheControlsCentred() {
        val frame = TvLayout(1280.dp, 720.dp, 8)
        assertEquals(102.4f, frame.horizontal.value, 0.01f)
        assertEquals(57.6f, frame.vertical.value, 0.01f)
        assertEquals(frame.playerHorizontal, frame.horizontal)
        assertEquals(frame.playerVertical, frame.vertical)
        assertEquals(640f, (frame.horizontal + frame.contentWidth / 2).value, .01f)
    }
}
