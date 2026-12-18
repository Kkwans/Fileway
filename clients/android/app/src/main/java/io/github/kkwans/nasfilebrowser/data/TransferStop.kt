package io.github.kkwans.nasfilebrowser.data

import kotlinx.coroutines.withTimeoutOrNull

internal suspend fun awaitTransferStop(timeoutMs: Long = 30_000, awaitStopped: suspend () -> Unit) {
    val stopped = withTimeoutOrNull(timeoutMs) {
        awaitStopped()
        true
    }
    if (stopped == null) throw OperationProblem("上一项传输仍在停止，请稍后重试")
}
