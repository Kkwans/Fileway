package io.github.kkwans.nasfilebrowser.data

import org.junit.Assert.assertEquals
import org.junit.Test

class ToastPreferencesTest {
    @Test
    fun normalizeClampsAndSnapsToHalfSecondSteps() {
        assertEquals(ToastPreferences.MIN_NORMAL_MS, ToastPreferences.normalizeMs(500L, ToastPreferences.MIN_NORMAL_MS, ToastPreferences.MAX_NORMAL_MS))
        assertEquals(ToastPreferences.MAX_NORMAL_MS, ToastPreferences.normalizeMs(99_000L, ToastPreferences.MIN_NORMAL_MS, ToastPreferences.MAX_NORMAL_MS))
        assertEquals(3_000L, ToastPreferences.normalizeMs(2_850L, ToastPreferences.MIN_NORMAL_MS, ToastPreferences.MAX_NORMAL_MS))
        assertEquals(2_500L, ToastPreferences.normalizeMs(2_700L, ToastPreferences.MIN_NORMAL_MS, ToastPreferences.MAX_NORMAL_MS))
    }

    @Test
    fun defaultsAreSensibleAndOrderedByImportance() {
        val defaults = ToastPreferencesConfig()
        assertEquals(ToastPosition.BOTTOM, defaults.position)
        assertEquals(2_500L, defaults.normalDurationMs)
        assertEquals(4_500L, defaults.alertDurationMs)
        assertEquals(6_000L, defaults.importantDurationMs)
    }
}
