package io.github.kkwans.fileway.tv.medialibrary

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TvMediaDetailPresentationTest {
    private val state = TvMediaDetailState("scope", TvMediaCard("work", "剧集"))

    @Test
    fun episodeRailReservesSpaceUntilTheFirstPageWithoutHidingExistingEpisodes() {
        assertTrue(state.copy(loading = true).needsEpisodeSkeleton())
        assertTrue(state.copy(seasonsLoading = true).needsEpisodeSkeleton())
        assertTrue(state.copy(episodesLoading = true).needsEpisodeSkeleton())
        assertFalse(state.copy(episodesLoading = true, episodes = listOf(TvMediaEpisode("a", "", "第 1 集"))).needsEpisodeSkeleton())
        assertFalse(state.copy(episodesLoading = true, seasonsError = "季信息不可用").needsEpisodeSkeleton())
        assertFalse(state.copy(episodesLoading = true, episodesError = "需要重试").needsEpisodeSkeleton())
        assertFalse(state.needsEpisodeSkeleton())
    }

    @Test
    fun sourceLabelsPreferRealQualityAndDoNotRepeatNames() {
        val source = TvMediaSource("a", "客厅", "1080P", "2.1 GB", "夜航.mkv", TvMediaSourceKind.SERVER, true)
        assertEquals("1080P", source.sourceTitle())
        assertEquals("客厅 · 夜航.mkv", source.sourceSubtitle(source.sourceTitle()))
        val same = source.copy(qualityLabel = null, fileName = "客厅")
        assertEquals("客厅", same.sourceTitle())
        assertEquals("", same.sourceSubtitle(same.sourceTitle()))
        assertEquals("夜航.mkv", source.copy(qualityLabel = "", locationLabel = "").sourceTitle())
        assertEquals("网络片源", source.copy(kind = TvMediaSourceKind.NETWORK, qualityLabel = null,
            locationLabel = "", fileName = null).sourceTitle())
    }
}
