package io.github.kkwans.fileway.tv.medialibrary

import org.junit.Assert.assertEquals
import org.junit.Test

class TvMediaEpisodePresentationTest {
    @Test
    fun previewTracksStableSeasonIdsAcrossReorderAndRemoval() {
        val first = TvMediaEpisode("a", "", "第 1 集", canPlay = false)
        val second = TvMediaEpisode("b", "", "第 2 集", canPlay = true)
        val third = TvMediaEpisode("c", "", "第 3 集", canPlay = true)
        val episodes = listOf(first, second, third)
        assertEquals(1, episodePreviewIndex(episodes, null, null))
        assertEquals(2, episodePreviewIndex(episodes, "c", "b"))
        assertEquals(0, episodePreviewIndex(episodes.reversed(), "removed", "c"))
        assertEquals(1, episodePreviewIndex(episodes, "removed", "missing"))
    }

    @Test
    fun progressNeverImpliesManualWatchedOrUnknownDuration() {
        val episode = TvMediaEpisode("a", "", "第 1 集")
        for (value in listOf(null, Float.NaN, Float.POSITIVE_INFINITY, -1f, 0f, 1.1f)) {
            assertEquals(null, episode.copy(progress = value).progressLabel())
        }
        assertEquals("41%", episode.copy(progress = .41f).progressLabel())
        assertEquals("100%", episode.copy(progress = 1f).progressLabel())
    }

    @Test
    fun episodeTitleUsesRealNameOrNumberOnly() {
        assertEquals("第 1 集 · 叉叉叉叉", tvMediaEpisodeTitle("第 1 集", "叉叉叉叉"))
        assertEquals("第 1 集", tvMediaEpisodeTitle("第 1 集", "Loki.2021.EP01.4K.X264.mkv"))
        assertEquals("第 2 集", tvMediaEpisodeTitle("第 2 集", "Show.S02E03.1080p.mkv"))
    }
}
