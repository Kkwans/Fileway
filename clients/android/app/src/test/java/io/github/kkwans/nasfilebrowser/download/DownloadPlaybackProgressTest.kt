package io.github.kkwans.nasfilebrowser.download

import io.github.kkwans.nasfilebrowser.data.PlaybackHistory
import io.github.kkwans.nasfilebrowser.data.PlaybackSnapshot
import io.github.kkwans.nasfilebrowser.data.ProgressSync
import io.github.kkwans.nasfilebrowser.data.RemotePlayback
import org.junit.Assert.assertEquals
import org.junit.Test

class DownloadPlaybackProgressTest {
    private fun record(
        position: Long = 5000,
        updatedAt: Long = 20,
        identity: String = "version-a"
    ) = DownloadRecord(
        id = "download", jobId = 1, accountKey = "account", profileId = "profile",
        sourceRevision = 1, path = "/video.mkv", wirePath = "/video.mkv", name = "Video",
        type = "video", expectedSize = 100, modified = "", identity = "100/old",
        sourceLabel = "NAS", treeUri = "tree", createdAt = 1, updatedAt = 1,
        positionMs = position, progressIdentity = identity, progressUpdatedAt = updatedAt
    )

    @Test fun offlineProgressBecomesPendingSnapshotWithServerIdentity() {
        val snapshot = DownloadPlaybackProgress.snapshot(record(), "version-a")!!
        assertEquals("account", snapshot.accountKey)
        assertEquals("version-a", snapshot.identity)
        assertEquals(5000L, snapshot.positionMs)
        assertEquals(ProgressSync.PENDING, snapshot.sync)
    }

    @Test fun sourceIdentityMatchesTheServerFileVersion() {
        val item = record().copy(
            expectedSize = 100,
            modified = "2026-01-01T00:00:00.123456789Z"
        )
        assertEquals(
            "v1:100:1767225600123456789",
            DownloadPlaybackProgress.sourceIdentity(item)
        )
    }

    @Test fun replacedFileNeverReusesDownloadedProgress() {
        val local = DownloadPlaybackProgress.snapshot(record(), "version-a")!!
        assertEquals(null, DownloadPlaybackProgress.snapshot(record(), "version-b"))
        val remote = RemotePlayback("version-b", 3000, 10000, 10, true)
        assertEquals(5000L, DownloadPlaybackProgress.resume(local, remote, 5000, 20))
        assertEquals(5000L, DownloadPlaybackProgress.resume(null, remote, 5000, 20, "version-a"))
    }

    @Test fun newerOfflineProgressWinsWhenRemoteHasNotAdvanced() {
        val local = DownloadPlaybackProgress.snapshot(record(), "version-a")!!
        val remote = RemotePlayback("version-a", 3000, 10000, 10, true)
        assertEquals(5000L, DownloadPlaybackProgress.resume(local, remote, 5000, 20))
        assertEquals(3000L, DownloadPlaybackProgress.resume(local, remote.copy(updatedAt = 30), 5000, 20))
    }

    @Test fun legacyDownloadProgressIsMergedByTimestamp() {
        val remote = RemotePlayback("version-a", 3000, 10000, 10, true)
        assertEquals(5000L, DownloadPlaybackProgress.resume(null, remote, 5000, 20))
        assertEquals(3000L, DownloadPlaybackProgress.resume(null, remote, 5000, 5))
        assertEquals(5000L, DownloadPlaybackProgress.resume(null, null, 5000, 20))
    }
}
