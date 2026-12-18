package io.github.kkwans.nasfilebrowser.player

import org.junit.Assert.assertEquals
import org.junit.Test

class SubtitleHudTranslationTest {
    @Test fun defaultIsAuthoredAndBothWindowEdgesAreReachable() {
        // In a 540px window with 60px letterbox bars the original ink spans 370..410.
        assertEquals(0f, subtitleWindowOffset(0f, -370f, 130f, 0), 0f)
        assertEquals(-370f, subtitleWindowOffset(-1f, -370f, 130f, 0), 0f)
        assertEquals(130f, subtitleWindowOffset(1f, -370f, 130f, 0), 0f)
        assertEquals(65f, subtitleWindowOffset(.5f, -370f, 130f, 0), 0f)
        assertEquals(-10f, subtitleWindowOffset(1f, -370f, 130f, 140), 0f)
        assertEquals(-185f, subtitleWindowOffset(-.5f, -370f, 130f, 140), 0f)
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
