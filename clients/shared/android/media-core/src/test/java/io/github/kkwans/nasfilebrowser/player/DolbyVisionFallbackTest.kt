package io.github.kkwans.nasfilebrowser.player

import androidx.media3.common.MimeTypes
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DolbyVisionFallbackTest {
    @Test fun allowsHevcCompatibleProfilesAndRejectsProfile5AndNonDv() {
        assertTrue(isHevcCompatibleDolbyVision(MimeTypes.VIDEO_DOLBY_VISION, "dvhe.08.06"))
        assertTrue(isHevcCompatibleDolbyVision(MimeTypes.VIDEO_DOLBY_VISION, "dvh1.08.07"))
        assertTrue(isHevcCompatibleDolbyVision(MimeTypes.VIDEO_DOLBY_VISION, "dvhe.07.06"))
        assertTrue(isHevcCompatibleDolbyVision(MimeTypes.VIDEO_DOLBY_VISION, "dvh1.07.06"))
        assertTrue(isHevcCompatibleDolbyVision(MimeTypes.VIDEO_DOLBY_VISION, "dvhe.04.06"))
        assertTrue(isHevcCompatibleDolbyVision(MimeTypes.VIDEO_DOLBY_VISION, null))
        assertTrue(isHevcCompatibleDolbyVision(MimeTypes.VIDEO_DOLBY_VISION, ""))

        assertFalse(isHevcCompatibleDolbyVision(MimeTypes.VIDEO_DOLBY_VISION, "dvhe.05.06"))
        assertFalse(isHevcCompatibleDolbyVision(MimeTypes.VIDEO_DOLBY_VISION, "dvh1.05.07"))
        assertFalse(isHevcCompatibleDolbyVision(MimeTypes.VIDEO_H265, "hev1.2.4.L150.B0"))
        assertFalse(isHevcCompatibleDolbyVision(null, "dvhe.08.06"))
    }
}
