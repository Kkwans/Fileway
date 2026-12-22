package io.github.kkwans.nasfilebrowser.data

import androidx.compose.ui.graphics.Color
import io.github.kkwans.nasfilebrowser.ui.MediaAccent
import io.github.kkwans.nasfilebrowser.ui.blendMediaAccent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Test

class AppPresentationPreferencesTest {
    @Test fun fontScaleNormalizesAndSnapsToFivePercentSteps() {
        assertEquals(0.90f, AppFontScalePreference.normalize(0.50f), 0.0001f)
        assertEquals(1.30f, AppFontScalePreference.normalize(2.00f), 0.0001f)
        assertEquals(1.00f, AppFontScalePreference.normalize(Float.NaN), 0.0001f)
        assertEquals(1.00f, AppFontScalePreference.normalize(1.004f), 0.0001f)
        assertEquals(1.15f, AppFontScalePreference.normalize(1.14f), 0.0001f)
        assertEquals("90%", AppFontScalePreference.label(0.85f))
        assertEquals("100%", AppFontScalePreference.label(1.00f))
        assertEquals("130%", AppFontScalePreference.label(1.40f))
    }

    @Test fun blendMediaAccentReturnsNextWhenPreviousMissing() {
        val next = MediaAccent(
            tertiary = Color.Red,
            tertiaryContainer = Color.Blue,
            atmosphere = listOf(Color.Black, Color.White),
        )
        assertSame(next, blendMediaAccent(null, next))
    }

    @Test fun blendMediaAccentInterpolatesColorsSmoothly() {
        val prev = MediaAccent(
            tertiary = Color(0xFF000000),
            tertiaryContainer = Color(0xFF000000),
            atmosphere = listOf(Color(0xFF000000), Color(0xFF000000)),
        )
        val next = MediaAccent(
            tertiary = Color(0xFFFFFFFF),
            tertiaryContainer = Color(0xFFFFFFFF),
            atmosphere = listOf(Color(0xFFFFFFFF), Color(0xFFFFFFFF)),
        )
        val blended = blendMediaAccent(prev, next, factor = 0.5f)
        // Compose lerp interpolates in Oklab perceptual space, so verify midpoint stays strictly between endpoints.
        assert(blended.tertiary.red in 0.1f..0.9f) { "Unexpected red: ${blended.tertiary.red}" }
        assert(blended.atmosphere[0].green in 0.1f..0.9f) { "Unexpected green: ${blended.atmosphere[0].green}" }
        assert(blended.atmosphere[1].blue in 0.1f..0.9f) { "Unexpected blue: ${blended.atmosphere[1].blue}" }
        assertEquals(next.tertiary, blendMediaAccent(prev, next, factor = 1f).tertiary)
        assertEquals(prev.tertiary, blendMediaAccent(prev, next, factor = 0f).tertiary)
    }
}
