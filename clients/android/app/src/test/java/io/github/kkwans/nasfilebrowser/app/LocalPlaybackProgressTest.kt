package io.github.kkwans.nasfilebrowser.app

import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LocalPlaybackProgressTest {
    @Test fun remoteFailureFallsBackToLocalProgress() = runBlocking {
        val result = localPlaybackProgressOrNull<String> { throw IOException("offline") }
        assertNull(result)
    }

    @Test fun remoteProgressIsPreservedWhenAvailable() = runBlocking {
        val result = localPlaybackProgressOrNull { "remote" }
        assertEquals("remote", result)
    }

    @Test fun cancellationIsNotTreatedAsRemoteFailure() = runBlocking {
        val expected = CancellationException("owned cancellation")
        val actual = runCatching { localPlaybackProgressOrNull<String> { throw expected } }.exceptionOrNull()
        assertTrue(actual is CancellationException)
        assertEquals("owned cancellation", actual?.message)
    }
}
