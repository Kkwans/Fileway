package io.github.kkwans.fileway.tv

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TvDisplayPreferencesTest {
    @Test fun legacyAndMalformedPreferencesKeepUnrelatedPlaybackValuesOutOfDisplaySettings() {
        val restored = TvDisplayPreferences.restore(mapOf(
            "safe_percent" to 8, "seek_step_seconds" to 20, "dark" to false,
            "ui_font_percent" to "110", "ui_motion_mode" to "future",
            "ui_motion_speed" to -15L, "ui_focus_scale" to true,
        ))
        assertEquals(TvDisplayPreferences(), restored)
    }

    @Test fun restoredStepsAreValidEvenAtIntegerLimits() {
        val restored = TvDisplayPreferences.restore(mapOf(
            "ui_font_percent" to Int.MIN_VALUE, "ui_motion_speed" to Int.MAX_VALUE,
            "ui_focus_scale" to 92, "ui_background_fade" to false,
            "ui_home_rotate" to true, "ui_motion_mode" to "smooth", "ui_transparency" to false,
        ))
        assertEquals(TvDisplayPreferences(90, TvMotionMode.SMOOTH, 160, 100, false, true, transparency = false), restored)
        val lower = restored.copy(fontPercent = 116, speedPercent = 49, focusPercent = 110).normalized()
        assertEquals(115, lower.fontPercent)
        assertEquals(60, lower.speedPercent)
        assertEquals(105, lower.focusPercent)
    }

    @Test fun motionDefaultsPreserveTextSizeAndStoredValuesAreNotDeviceDependent() {
        val saved = TvDisplayPreferences(108, TvMotionMode.REDUCED, 124, 105, false, true,
            playerQueueListMode = true, playerEpisodeNumberMode = true, castAvatarCircle = true).normalized()
        assertEquals(110, saved.fontPercent)
        assertEquals(120, saved.speedPercent)
        assertEquals(105, saved.focusPercent)
        assertFalse(saved.fadeBackground)
        assertTrue(saved.rotateHome)
        assertTrue(saved.playerQueueListMode)
        assertTrue(saved.playerEpisodeNumberMode)
        assertTrue(saved.castAvatarCircle)
        assertEquals(
            TvDisplayPreferences(fontPercent = 110, playerQueueListMode = true,
                playerEpisodeNumberMode = true, castAvatarCircle = true),
            saved.resetMotion(),
        )
        val restored = TvDisplayPreferences.restore(mapOf(
            "ui_player_queue_list_mode" to true,
            "ui_player_episode_number_mode" to true,
            "ui_cast_avatar_circle" to true,
        ))
        assertTrue(restored.playerQueueListMode)
        assertTrue(restored.playerEpisodeNumberMode)
        assertTrue(restored.castAvatarCircle)
    }

    @Test fun legacyDisabledHomeRotateResetsToEnabledUntilExplicitlySavedInV2() {
        val migrated = TvDisplayPreferences.restore(mapOf("ui_home_rotate" to false))
        assertTrue(migrated.rotateHome)

        val explicitOff = TvDisplayPreferences.restore(mapOf(
            "ui_home_rotate" to false,
            "ui_home_rotate_v2" to true,
        ))
        assertFalse(explicitOff.rotateHome)
    }

    @Test fun overlayMaterialDefaultsToSolidAndNormalizesCustomRange() {
        val defaults = TvDisplayPreferences()
        assertEquals(TvOverlayStyle.SOLID, defaults.overlayStyle)
        assertEquals(0.97f, defaults.resolvedOverlaySpec().alpha, 0.001f)
        assertEquals(0, defaults.resolvedOverlaySpec().blurDp)
        assertEquals(TvBackdropScrimMode.SOFT, defaults.backdropScrimMode)
        assertEquals(TvBackdropBlurMode.OFF, defaults.backdropBlurMode)
        assertEquals(TvThemeMode.DARK, defaults.themeMode)
        assertEquals(TvFocusAccent.MINT, defaults.focusAccent)
        assertEquals(TvButtonStyle.SOFT, defaults.buttonStyle)
        assertEquals(TvBackdropTheme.OBSIDIAN, defaults.backdropTheme)

        val custom = TvDisplayPreferences.restore(mapOf(
            "ui_overlay_style" to "custom",
            "ui_overlay_opacity" to 20,
            "ui_overlay_blur_dp" to 31,
            "ui_backdrop_scrim_mode" to "off",
            "ui_backdrop_blur_mode" to "strong",
            "ui_theme_mode" to "system",
            "ui_focus_accent" to "amber",
            "ui_photo_columns" to 9,
            "ui_button_style" to "minimal",
            "ui_home_media_source" to "ugreen",
            "ui_library_media_source" to "ugreen",
            "ui_backdrop_theme" to "amethyst",
        ))
        assertEquals(TvOverlayStyle.CUSTOM, custom.overlayStyle)
        assertEquals(55, custom.overlayOpacityPercent)
        assertEquals(24, custom.overlayBlurDp)
        assertEquals(0.55f, custom.resolvedOverlaySpec().alpha, 0.001f)
        assertEquals(0f, custom.resolvedOverlaySpec().scrimAlpha, 0.001f)
        assertEquals(24, custom.resolvedOverlaySpec().blurDp)
        assertEquals(TvThemeMode.SYSTEM, custom.themeMode)
        assertEquals(TvFocusAccent.WISTERIA, custom.focusAccent)
        assertEquals(6, custom.photoColumns)
        assertEquals(TvButtonStyle.MINIMAL, custom.buttonStyle)
        assertEquals(TvMediaSource.UGREEN, custom.homeMediaSource)
        assertEquals(TvMediaSource.UGREEN, custom.libraryMediaSource)
        assertEquals(TvBackdropTheme.AMETHYST, custom.backdropTheme)

        val reset = custom.resetMotion()
        assertEquals(TvOverlayStyle.SOLID, reset.overlayStyle)
        assertEquals(85, reset.overlayOpacityPercent)
        assertEquals(TvBackdropScrimMode.SOFT, reset.backdropScrimMode)
        assertEquals(TvBackdropBlurMode.OFF, reset.backdropBlurMode)
        assertEquals(TvThemeMode.SYSTEM, reset.themeMode)
        assertEquals(TvFocusAccent.WISTERIA, reset.focusAccent)
        assertEquals(TvButtonStyle.MINIMAL, reset.buttonStyle)
        assertEquals(TvMediaSource.UGREEN, reset.homeMediaSource)
        assertEquals(TvMediaSource.UGREEN, reset.libraryMediaSource)
        assertEquals(TvBackdropTheme.AMETHYST, reset.backdropTheme)
    }
}
