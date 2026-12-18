package io.github.kkwans.nasfilebrowser.player

import org.junit.Assert.assertEquals
import org.junit.Test

class SubtitleHudTranslationTest {
    @Test fun onlyOverlappingShortDialogueMovesBesideThePopup() {
        val small = SubtitleObstruction(670, 80, 910, 410)
        assertEquals(0, small.textShift(380, 580, 420, 480, -90f, 960))
        val large = SubtitleObstruction(420, 80, 910, 410)
        val shift = large.textShift(380, 580, 420, 480, -90f, 960)
        assertEquals(-246, shift)
        assertEquals(-90f, large.avoid(380 + shift, 580 + shift, 420, 480, -90f, -420f), 0f)
        assertEquals(0, large.textShift(380, 580, 420, 480, 0f, 960))
        assertEquals(0, large.textShift(0, 960, 420, 480, -90f, 960))
        assertEquals(246, SubtitleObstruction(50, 80, 540, 410).textShift(380, 580, 420, 480, -90f, 960))
    }

    @Test fun popupAffectsOnlyClippedInkAndPreservesTheTopEdge() {
        val popup = SubtitleObstruction(550, 160, 800, 450)
        assertEquals(-40f, popup.avoid(20, 540, 380, 430, -40f, -380f), 0f)
        assertEquals(-270f, popup.avoid(20, 560, 380, 430, -40f, -380f), 0f)
        assertEquals(-10f, popup.avoid(20, 560, 10, 430, 0f, -10f), 0f)
        assertEquals(0f, popup.avoid(555, 560, 460, 480, 0f, -460f), 0f)
    }

    @Test fun onlyRemainingCollisionIsRemoved() {
        assertEquals(-90f, subtitleHudTranslation(0f, -400f, 40f, 130), 0f)
        assertEquals(-90f, subtitleHudTranslation(-20f, -400f, 40f, 130), 0f)
        assertEquals(-120f, subtitleHudTranslation(-120f, -400f, 40f, 130), 0f)
        assertEquals(0f, subtitleHudTranslation(0f, -210f, 150f, 130), 0f)
    }

    @Test fun tallArtworkAndManualPositionRemainBounded() {
        assertEquals(-3f, subtitleHudTranslation(0f, -3f, 20f, 130), 0f)
        assertEquals(16f, subtitleHudTranslation(16f, -400f, 40f, 0), 0f)
        assertEquals(10f, subtitleHudTranslation(16f, -400f, 40f, 30), 0f)
    }
}
