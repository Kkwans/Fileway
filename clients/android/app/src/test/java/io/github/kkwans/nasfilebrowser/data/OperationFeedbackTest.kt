package io.github.kkwans.nasfilebrowser.data

import kotlinx.coroutines.CancellationException
import org.junit.Assert.*
import org.junit.Test
import java.io.IOException
import java.net.SocketTimeoutException

class OperationFeedbackTest {
    @Test fun serviceAndPlatformErrorsNeverExposeTheirPayload() {
        val privateText = "unexpected detail at /private/example"
        val fallback = "请刷新后重试"
        val messages = listOf(401, 403, 404, 409, 429, 503).map {
            operationFeedback(ServiceException(it, privateText), fallback)
        }
        assertEquals(messages.size, messages.distinct().size)
        assertTrue(messages.none { privateText in it || it == fallback })
        assertTrue(operationFeedback(SocketTimeoutException(privateText), fallback).contains("超时"))
        assertEquals(fallback, operationFeedback(IOException(privateText), fallback))
        assertEquals(fallback, operationFeedback(IllegalStateException(privateText), fallback))
        assertEquals(fallback, operationFeedback(ServiceException(418, privateText), fallback))
    }

    @Test fun preservesOnlyClientValidationAndPropagatesCancellation() {
        val feedback = "请先选择要下载的季"
        val failure = runCatching { checkOperation(false) { feedback } }.exceptionOrNull()
        assertEquals(feedback, operationFeedback(failure as Exception, "重试"))
        val cancelled = CancellationException()
        assertSame(cancelled, runCatching { operationFeedback(cancelled, "重试") }.exceptionOrNull())
    }
}
