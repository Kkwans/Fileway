package io.github.kkwans.nasfilebrowser

import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.github.kkwans.nasfilebrowser.ui.FilewayNotices
import kotlinx.coroutines.*
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class FilewayNoticesTest {
    @Test fun latestNoticeReplacesOnlyTransientMessages() = runBlocking<Unit> {
        val host = SnackbarHostState()
        val notices = FilewayNotices(host)
        val display = launch { notices.display() }
        suspend fun awaitMessage(text: String) = withTimeout(5000) {
            while (host.currentSnackbarData?.visuals?.message != text) yield()
            checkNotNull(host.currentSnackbarData)
        }
        try {
            notices.show("first")
            val first = awaitMessage("first")
            assertTrue(first.visuals.withDismissAction)
            notices.show(" first ")
            notices.show(" ")
            yield()
            assertSame(first, host.currentSnackbarData)
            notices.show("intermediate")
            notices.show("first")
            // Let both the channel and any cancelled snackbar resume.
            repeat(8) { yield() }
            assertEquals("first", host.currentSnackbarData?.visuals?.message)
            notices.show("second")
            awaitMessage("second").dismiss()
            val result = async { host.showSnackbar("failed", actionLabel = "retry") }
            val action = awaitMessage("failed")
            notices.show("old")
            yield()
            notices.show("latest")
            yield()
            assertSame(action, host.currentSnackbarData)
            action.performAction()
            assertEquals(SnackbarResult.ActionPerformed, result.await())
            awaitMessage("latest").dismiss()
        } finally {
            display.cancelAndJoin()
        }
        assertNull(host.currentSnackbarData)
    }
}
