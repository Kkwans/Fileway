package io.github.kkwans.nasfilebrowser.app

import io.github.kkwans.fileway.remote.RemoteFailure
import kotlinx.coroutines.CancellationException
import org.junit.Assert.*
import org.junit.Test

class TvOperationFeedbackTest {
    @Test fun unresolvedCommandAndSessionChangesHaveDifferentActions() {
        val internal = "unexpected transport details"
        val fallback = "请重试"
        val unknown = tvOperationFeedback(TvCommandUnconfirmed(internal), fallback)
        val changed = tvOperationFeedback(RemoteFailure("SCOPE_CHANGED", internal), fallback)
        assertTrue(unknown.contains("尚未确认"))
        assertTrue(changed.contains("重新打开"))
        assertEquals(fallback, tvOperationFeedback(RemoteFailure("OTHER", internal), fallback))
        assertEquals(fallback, tvOperationFeedback(IllegalStateException(internal), fallback))
        val cancelled = CancellationException()
        assertSame(cancelled, runCatching { tvOperationFeedback(cancelled, fallback) }.exceptionOrNull())
    }
}
