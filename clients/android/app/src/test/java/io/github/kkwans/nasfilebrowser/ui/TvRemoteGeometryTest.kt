package io.github.kkwans.nasfilebrowser.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TvRemoteGeometryTest {
    @Test fun keepsButtonsAtTheSafeEdgeAndCentersTheDialOnTallPhones() {
        val layout = tvRemoteGeometry(674, 360, 138, 124, 12, 168, split = false)
        assertEquals(360, layout.diameter)
        assertEquals(650, layout.height)
        assertEquals(526, layout.buttonsTop)
        assertEquals(layout.dialTop - 138, layout.buttonsTop - layout.dialTop - layout.diameter)
    }

    @Test fun shortScreensScrollBeforeShrinkingBelowUsableSize() {
        // Exactly 168px fits at 450px. One pixel less must scroll, with no overlapping keys.
        for (height in 449..451) {
            val layout = tvRemoteGeometry(height, 288, 134, 116, 8, 168, split = false)
            assertEquals(maxOf(450, height) - 16, layout.height)
            assertEquals(maxOf(168, height - 282), layout.diameter)
            assertEquals(142, layout.dialTop)
            assertEquals(layout.dialTop + layout.diameter + 8, layout.buttonsTop)
        }
    }

    @Test fun narrowWindowsAndLargerTextNeverExceedAvailableWidthOrCollide() {
        for (width in listOf(156, 168, 220, 288)) {
            val layout = tvRemoteGeometry(388, width, 202, 140, 8, 168, split = false)
            assertEquals(minOf(width, 168), layout.diameter)
            assertTrue(layout.dialTop >= 210)
            assertTrue(layout.buttonsTop >= layout.dialTop + layout.diameter + 8)
            assertEquals(layout.height, layout.buttonsTop + 140)
        }
    }

    @Test fun landscapeAllowsTheTallerColumnToSetTheScrollExtent() {
        val layout = tvRemoteGeometry(172, 220, 102, 140, 8, 168, split = true)
        assertEquals(250, layout.height)
        assertEquals(110, layout.buttonsTop)
        assertEquals(168, layout.diameter)
        assertEquals(41, layout.dialTop)
    }

    @Test fun volumeReferenceMarkAppearsOnlyWhenGainExceedsNormalMaximum() {
        assertNull(remoteVolumeReferenceFraction(100))
        assertNull(remoteVolumeReferenceFraction(80))
        assertEquals(100f / 150f, remoteVolumeReferenceFraction(150)!!, 0.0001f)
        assertEquals(0.5f, remoteVolumeReferenceFraction(200)!!, 0.0001f)
    }
}
