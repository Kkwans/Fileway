package io.github.kkwans.nasfilebrowser.player

import io.github.kkwans.nasfilebrowser.data.VideoPictureAdjustments
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PictureAdjustmentsTest {
    @Test fun defaultsAreNeutralAndToneEffectIsNoOp() {
        val neutral = VideoPictureAdjustments()
        assertEquals(0f, neutral.exposure, 0f)
        assertEquals(0f, neutral.gamma, 0f)
        assertEquals(0f, neutral.grayscale, 0f)
        assertEquals(0f, neutral.vignette, 0f)
        assertTrue(PictureToneGlEffect(neutral.gamma, neutral.grayscale, neutral.vignette).isNoOp(1920, 1080))
    }

    @Test fun nonZeroGammaGrayscaleOrVignetteActivatesToneEffect() {
        assertFalse(PictureToneGlEffect(0.25f, 0f, 0f).isNoOp(1920, 1080))
        assertFalse(PictureToneGlEffect(0f, 1f, 0f).isNoOp(1920, 1080))
        assertFalse(PictureToneGlEffect(0f, 0f, 0.3f).isNoOp(1920, 1080))
    }

    @Test fun exposureSupportsSignedEvRange() {
        val dark = VideoPictureAdjustments(exposure = -1.5f)
        val bright = VideoPictureAdjustments(exposure = 1.5f)
        assertEquals(-1.5f, dark.exposure, 0f)
        assertEquals(1.5f, bright.exposure, 0f)
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsOutOfRangeExposure() {
        VideoPictureAdjustments(exposure = 2.0f)
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsOutOfRangeGrayscale() {
        VideoPictureAdjustments(grayscale = -0.1f)
    }
}
