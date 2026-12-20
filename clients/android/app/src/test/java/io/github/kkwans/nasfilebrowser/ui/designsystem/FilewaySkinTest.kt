package io.github.kkwans.nasfilebrowser.ui.designsystem

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import io.github.kkwans.nasfilebrowser.data.AppSkin
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class FilewaySkinTest {
    @Test fun missingAndUnknownKeysKeepBlueAndKnownKeysRoundTrip() {
        assertEquals(AppSkin.BLUE, AppSkin.fromKey(null))
        assertEquals(AppSkin.BLUE, AppSkin.fromKey("retired"))
        AppSkin.entries.forEach { assertEquals(it, AppSkin.fromKey(it.key)) }
    }

    @Test fun eachModeHasDistinctSkinsWithCommonErrorRoles() {
        for (dark in listOf(false, true)) {
            val palettes = AppSkin.entries.map { it.colors(dark) }
            assertEquals(AppSkin.entries.size, palettes.map { it.background }.distinct().size)
            assertEquals(AppSkin.entries.size, palettes.map { it.primary }.distinct().size)
            val reference = if (dark) BlueDarkColors else BlueLightColors
            for (palette in palettes) {
                assertEquals(dark, palette.background.luminance() <= .5f)
                assertEquals(reference.error, palette.error)
                assertEquals(reference.onError, palette.onError)
                assertEquals(reference.errorContainer, palette.errorContainer)
                assertEquals(reference.onErrorContainer, palette.onErrorContainer)
            }
        }
    }

    @Test fun labelsControlsAndSelectedRowsHaveReadableContrast() {
        for (skin in AppSkin.entries) for (dark in listOf(false, true)) {
            val palette = skin.colors(dark)
            fun checkRole(foreground: Color, surface: Color, minimum: Float = 4.5f) {
                val a = foreground.luminance() + .05f
                val b = surface.luminance() + .05f
                val ratio = maxOf(a, b) / minOf(a, b)
                assertTrue("$skin dark=$dark $foreground on $surface = $ratio", ratio >= minimum)
            }
            with(palette) {
                for (base in listOf(background, surface, surfaceContainer)) {
                    checkRole(onSurface, base, 7f)
                    checkRole(onSurfaceVariant, base)
                    checkRole(primary, base)
                    checkRole(outline, base, 3f)
                    checkRole(error, base)
                }
                checkRole(onPrimary, primary)
                checkRole(onPrimaryContainer, primaryContainer)
                checkRole(onSurfaceVariant, primaryContainer)
                checkRole(primary, primaryContainer, 3f)
                checkRole(onSecondaryContainer, secondaryContainer)
                checkRole(onTertiaryContainer, tertiaryContainer)
                checkRole(onSurfaceVariant, outlineVariant, 3f)
            }
        }
    }
}
