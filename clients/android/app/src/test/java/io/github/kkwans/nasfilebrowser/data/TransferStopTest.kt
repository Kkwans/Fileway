package io.github.kkwans.nasfilebrowser.data

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class TransferStopTest {
    @Test fun stoppedTransferAllowsNextAction() = runBlocking {
        val events = mutableListOf<String>()
        awaitTransferStop { events.add("stopped") }
        events.add("next")
        assertEquals(listOf("stopped", "next"), events)
    }

    @Test fun stopTimeoutReportsProblemBeforeNextAction() = runBlocking {
        var continued = false
        try {
            awaitTransferStop(timeoutMs = 25) { awaitCancellation() }
            continued = true
        } catch (problem: OperationProblem) {
            assertTrue(problem.feedback.isNotBlank())
        }
        assertFalse(continued)
    }

    @Test fun parentCancellationPropagatesWhileWaiting() = runBlocking {
        val cancellation = CancellationException("parent canceled")
        var received: CancellationException? = null
        val job = launch(start = CoroutineStart.UNDISPATCHED) {
            try {
                awaitTransferStop { awaitCancellation() }
                fail("Transfer continued after cancellation")
            } catch (failure: CancellationException) {
                received = failure
                throw failure
            }
        }
        job.cancel(cancellation)
        job.join()
        assertTrue(generateSequence<Throwable>(received) { it.cause }.any { it === cancellation })
    }
}
