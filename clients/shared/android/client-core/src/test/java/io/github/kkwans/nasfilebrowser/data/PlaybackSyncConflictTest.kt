package io.github.kkwans.nasfilebrowser.data

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PlaybackSyncConflictTest {
    @Test fun newerRemoteProgressIsNotOverwrittenByLateOfflineSnapshot() {
        val remote = RemotePlayback("version-a", 4000, 10_000, 30, true)
        assertFalse(PlaybackHistory.shouldUpload(20, remote))
        assertTrue(PlaybackHistory.shouldUpload(40, remote))
        assertTrue(PlaybackHistory.shouldUpload(20, remote.copy(exists = false, updatedAt = 0)))
    }
}
