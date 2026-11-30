package io.github.kkwans.nasfilebrowser.download

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MediaDownloadRecordTest {
    private fun record(
        account: String = "account",
        work: String = "series",
        item: String = "episode-1",
        episode: Long = 1,
    ) = DownloadRecord(
        id = "$account/$work/$item", jobId = 7300001, accountKey = account, profileId = "profile",
        sourceRevision = 1, path = "/$item.mkv", wirePath = "/$item.mkv", name = "$item.mkv",
        type = "video", expectedSize = 100, modified = "2026-01-01T00:00:00Z", identity = "100/source",
        sourceLabel = "NAS", treeUri = "tree", createdAt = 1, updatedAt = 1,
        mediaLibraryId = "library", mediaItemId = item, mediaEditionId = "edition",
        mediaVariantId = "variant-$item", mediaBindingId = "binding-$item",
        mediaFileRevision = 1, mediaIdentityEpoch = 1, mediaWorkId = work,
        mediaWorkTitle = "测试剧集", mediaSeasonId = "season-1", mediaEpisodeNumber = episode,
    )

    @Test fun episodesOfOneWorkShareAggregationKey() {
        val first = record(item = "episode-1", episode = 1)
        val second = record(item = "episode-2", episode = 2)
        assertEquals(first.mediaWorkKey, second.mediaWorkKey)
        assertTrue(first.mediaDownload)
        assertFalse(first.copy(mediaLibraryId = "").mediaDownload)
        assertTrue(first.mediaProgressKey.startsWith("media:library/episode-1/"))
        assertFalse(first.mediaProgressKey == first.copy(mediaVariantId = "other").mediaProgressKey)
    }

    @Test fun accountLibraryAndWorkAreAllPartOfAggregationKey() {
        val first = record()
        assertEquals(first.mediaWorkKey, record(episode = 2).mediaWorkKey)
        assertFalse(first.mediaWorkKey == record(account = "other").mediaWorkKey)
        assertFalse(first.mediaWorkKey == record(work = "movie").mediaWorkKey)
    }
}
