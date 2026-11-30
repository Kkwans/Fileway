package io.github.kkwans.nasfilebrowser.ui

import io.github.kkwans.nasfilebrowser.download.DownloadRecord
import org.junit.Assert.assertEquals
import org.junit.Test

class MediaDownloadOrderTest {
    private fun record(episode: Long) = DownloadRecord(
        id = "episode-$episode", jobId = 7300000 + episode.toInt(), accountKey = "account", profileId = "profile",
        sourceRevision = 1, path = "", wirePath = "", name = "episode-$episode.mp4", type = "video",
        expectedSize = 100, modified = "", identity = "", sourceLabel = "NAS", treeUri = "",
        createdAt = 1, updatedAt = 1, mediaLibraryId = "library", mediaItemId = "episode-$episode",
        mediaEditionId = "edition", mediaVariantId = "variant-$episode", mediaBindingId = "binding-$episode",
        mediaWorkId = "series", mediaWorkTitle = "测试剧集", mediaSeasonId = "season-1", mediaEpisodeNumber = episode,
    )

    @Test fun aggregatedEpisodesUseNaturalAscendingOrder() {
        val sorted = sortMediaDownloadEntries(listOf(record(12), record(1), record(2), record(10)))
        assertEquals(listOf(1L, 2L, 10L, 12L), sorted.map { it.mediaEpisodeNumber })
    }
}
