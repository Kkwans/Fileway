package io.github.kkwans.nasfilebrowser.player

import org.junit.Assert.assertEquals
import org.junit.Test

class SubtitleHudTranslationTest {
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
