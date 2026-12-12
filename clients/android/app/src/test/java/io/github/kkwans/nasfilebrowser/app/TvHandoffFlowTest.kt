package io.github.kkwans.nasfilebrowser.app

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TvHandoffFlowTest {
    @Test fun catalogHandoffWaitsForTvPlaybackRatherThanQueueReceipt() {
        assertFalse(tvHandoffTakeoverConfirmed("PREPARING", queueCommitted = true, scene = "VIDEO", requiresReady = true))
        assertTrue(tvHandoffTakeoverConfirmed("READY", queueCommitted = true, scene = "VIDEO", requiresReady = true))
        assertFalse(tvHandoffTakeoverConfirmed("FAILED", queueCommitted = true, scene = "VIDEO", requiresReady = true))
    }

    @Test
    fun activeTvPlaybackCompletesHandoffBeforeReadyReceipt() {
        assertTrue(tvHandoffTakeoverConfirmed("PREPARING", queueCommitted = true, scene = "VIDEO"))
        assertTrue(tvHandoffTakeoverConfirmed("PREPARING", queueCommitted = true, scene = "AUDIO"))
        assertFalse(tvHandoffTakeoverConfirmed("PREPARING", queueCommitted = false, scene = "VIDEO"))
        assertFalse(tvHandoffTakeoverConfirmed("PREPARING", queueCommitted = true, scene = "BROWSE"))
    }

    @Test
    fun readyReceiptAlwaysCompletesHandoff() {
        assertTrue(tvHandoffTakeoverConfirmed("READY", queueCommitted = false, scene = "BROWSE"))
        assertFalse(tvHandoffTakeoverConfirmed("FAILED", queueCommitted = true, scene = "VIDEO"))
    }

    @Test
    fun uncertainTakeoverMustBeReconciledBeforeRetry() {
        assertTrue(tvHandoffTerminalStatus("FAILED"))
        assertTrue(tvHandoffTerminalStatus("CANCELLED"))
        assertFalse(tvHandoffTerminalStatus("PREPARING"))
        assertTrue(tvHandoffNeedsReconciliation(uncertain = true, hasAttempt = true))
        assertFalse(tvHandoffNeedsReconciliation(uncertain = true, hasAttempt = false))
        assertFalse(tvHandoffNeedsReconciliation(uncertain = false, hasAttempt = true))
    }
}
