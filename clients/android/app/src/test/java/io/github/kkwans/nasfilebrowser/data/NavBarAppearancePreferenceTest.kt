package io.github.kkwans.nasfilebrowser.data

import androidx.compose.ui.graphics.Color
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class NavBarAppearancePreferenceTest {
    @Test
    fun defaultsAndClampingWork() {
        assertEquals(FilewayNavBarStyle.FLOATING_PILL, FilewayNavBarStyle.fromId(null))
        assertEquals(FilewayGlassStyle.LIQUID, FilewayGlassStyle.fromId("unknown"))
        assertEquals(56, FilewayGlassConfig.effectiveOpacityPercent(FilewayGlassStyle.LIQUID, isDark = false, customOpacity = -1))
        assertEquals(48, FilewayGlassConfig.effectiveOpacityPercent(FilewayGlassStyle.LIQUID, isDark = true, customOpacity = -1))
        assertEquals(100, FilewayGlassConfig.effectiveOpacityPercent(FilewayGlassStyle.SOLID, isDark = false, customOpacity = 40))
        assertEquals(28, FilewayGlassConfig.effectiveBlurDp(FilewayGlassStyle.LIQUID, customBlur = -1))
        assertEquals(0, FilewayGlassConfig.effectiveBlurDp(FilewayGlassStyle.SOLID, customBlur = 24))
    }

    @Test
    fun glassSpecDisablesBlurForSolidAndUsesCustomForLiquid() {
        val solid = FilewayGlassConfig.specFor(
            style = FilewayGlassStyle.SOLID,
            surfaceColor = Color.White,
            outlineColor = Color.Gray,
            isDark = false,
            customOpacity = 40,
            customBlur = 24,
        )
        assertFalse(solid.blurEnabled)
        assertEquals(0f, solid.noiseFactor, 0.0001f)

        val liquid = FilewayGlassConfig.specFor(
            style = FilewayGlassStyle.LIQUID,
            surfaceColor = Color.Black,
            outlineColor = Color.Gray,
            isDark = true,
            customOpacity = 62,
            customBlur = 20,
        )
        assertTrue(liquid.blurEnabled)
        assertEquals(0.62f, liquid.tintColor.alpha, 0.001f)
        assertEquals(20f, liquid.blurRadius.value, 0.001f)
    }
}
