package io.github.kkwans.fileway.tv.medialibrary

import android.view.KeyEvent
import androidx.compose.runtime.mutableStateOf
import androidx.lifecycle.Lifecycle
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TvEpisodeJumpDialogTest {
    @Test fun remoteInputRequiresLiveFocusedDialogAndCurrentOwner() {
        fun accepts(editable: Boolean = true, closed: Boolean = false, focused: Boolean = true,
            state: Lifecycle.State = Lifecycle.State.RESUMED, owner: Boolean = true) =
            acceptsEpisodeRemoteInput(editable, closed, focused, state, owner)

        assertTrue(accepts())
        assertFalse(accepts(editable = false))
        assertFalse(accepts(closed = true))
        assertFalse(accepts(focused = false))
        assertFalse(accepts(state = Lifecycle.State.STARTED))
        assertFalse(accepts(state = Lifecycle.State.DESTROYED))
        assertFalse(accepts(owner = false))
    }

    @Test fun onlyUsableKeysTakeFocus() {
        fun enabled(text: String, busy: Boolean = false, blocked: Boolean = false) =
            (0..11).filter { episodeKeyEnabled(it, text, busy, blocked) }
        assertEquals((0..8).toList() + 10, enabled(""))
        assertEquals((0..10).toList(), enabled("0"))
        assertEquals((0..11).toList(), enabled("42"))
        assertTrue(enabled("42", busy = true).isEmpty())
        assertEquals(listOf(11), enabled("42", blocked = true))
    }

    @Test fun hardwareRowsAndNumpadMapOnlyDigitKeys() {
        for (digit in 0..9) {
            assertEquals(digit, episodeDigit(KeyEvent.KEYCODE_0 + digit))
            assertEquals(digit, episodeDigit(KeyEvent.KEYCODE_NUMPAD_0 + digit))
        }
        for (other in listOf(KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_NUMPAD_ENTER,
            KeyEvent.KEYCODE_DEL, KeyEvent.KEYCODE_MEDIA_PLAY)) assertNull(episodeDigit(other))
    }

    @Test fun fourDigitLimitAndInvalidReplacementKeepTheTypedValue() {
        val input = EpisodeDigits(mutableStateOf(""))
        for (digit in listOf(9, 9, 9, 9)) assertTrue(input.append(digit, null))
        assertFalse(input.append(5, null))
        for (bad in listOf("12345", "4a", "3 2", "-2", "1\n2")) {
            assertFalse(input.replace(bad, null))
            assertEquals("9999", input.text)
        }
        assertTrue(input.erase(null))
        assertNull(input.warning)
        assertEquals("999", input.text)
        assertTrue(input.replace("42", null))
        assertEquals("42", input.text)
        assertTrue(input.replace("", null))
        assertTrue(input.erase(null))
        assertEquals("", input.text)
    }

    @Test fun firstDigitAfterFailureStartsOverEvenWithTheSamePrefix() {
        val input = EpisodeDigits(mutableStateOf("9"))
        val missing = TvEpisodeJumpState(9, error = "无此集", canEdit = true)
        assertEquals(missing, input.failure(missing))
        input.append(9, missing)
        assertNull(input.failure(missing))
        input.append(2, missing)
        assertEquals("92", input.text)
        val retry = TvEpisodeJumpState(92, error = "连接失败", canRetry = true)
        assertEquals(retry, input.failure(retry))
        input.erase(retry)
        assertEquals("9", input.text)
        input.append(3, retry)
        assertEquals("93", input.text)
    }
}
