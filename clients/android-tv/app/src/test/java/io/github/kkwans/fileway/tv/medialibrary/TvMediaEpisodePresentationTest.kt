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

    @Test
    fun imageAndTextCardsDoNotRepeatEpisodeNumbersOrExposeFilenames() {
        val episode = TvMediaEpisode("a", "第3集", "第 3 集", number = 3)
        for (value in listOf("第3集", "第 3 集", "3", "", "Show.S01E03.mkv")) {
            assertEquals("第 3 集", episode.copy(title = value).displayTitle())
        }
        assertEquals("第 3 集 · 回声", episode.copy(title = " 回声 ").displayTitle())
    }

    @Test
    fun episodeBadgesDistinguishPlaybackAccessAndProgress() {
        val card = TvMediaEpisode("a", "回声", "第 3 集", progress = .41f, canPlay = true)
        assertEquals("已看 41%", card.statusLabel())
        assertEquals("正在播放", card.statusLabel(current = true))
        assertEquals("不可播放", card.copy(canPlay = false).statusLabel())
        assertEquals("来源离线", card.copy(canPlay = false, availabilityLabel = "来源离线").statusLabel())
        assertEquals(null, card.copy(progress = null).statusLabel())
    }

    @Test
    fun durationDoesNotReplaceCombinedEpisodeCoverageOrInventUnknownTime() {
        assertEquals("第 1–2 集合并文件", tvEpisodeExtent("第 1–2 集合并文件", 5820.0))
        assertEquals("43 分钟", tvEpisodeExtent(null, 2610.0))
        assertEquals("45 秒", tvEpisodeExtent("", 45.0))
        for (seconds in listOf(null, Double.NaN, Double.POSITIVE_INFINITY, -5.0, 0.0)) {
            assertEquals(null, tvEpisodeExtent(null, seconds))
        }
    }
}
