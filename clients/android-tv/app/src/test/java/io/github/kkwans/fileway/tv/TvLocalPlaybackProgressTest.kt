package io.github.kkwans.fileway.tv

import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TvLocalPlaybackProgressTest {
    @Test fun remoteFailureFallsBackToLocalProgress() = runBlocking {
        val result = tvLocalPlaybackProgressOrNull<String> { throw IOException("offline") }
        assertNull(result)
    }

    @Test fun remoteProgressIsPreservedWhenAvailable() = runBlocking {
        val result = tvLocalPlaybackProgressOrNull { "remote" }
        assertEquals("remote", result)
    }

    @Test fun contentUriIsNotConvertedToFileUri() {
        assertEquals("content://media/external/downloads/42", tvDownloadPlaybackUri("content://media/external/downloads/42"))
    }

    @Test fun cancellationIsNotTreatedAsRemoteFailure() = runBlocking {
        val actual = runCatching {
            tvLocalPlaybackProgressOrNull<String> { throw CancellationException("owned cancellation") }
        }.exceptionOrNull()
        assertTrue(actual is CancellationException)
        assertEquals("owned cancellation", actual?.message)
    }
}
