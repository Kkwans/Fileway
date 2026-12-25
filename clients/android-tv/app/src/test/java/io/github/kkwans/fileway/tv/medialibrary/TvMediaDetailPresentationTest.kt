package io.github.kkwans.fileway.tv.medialibrary

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TvMediaDetailPresentationTest {
    private val state = TvMediaDetailState("scope", TvMediaCard("work", "剧集"))

    @Test fun retainedJumpActionReadsAllDigitsAndDeduplicatesImeAndRemote() {
        var input = "9"
        val sent = mutableListOf<Int>()
        var edits = 0
        val submit = EpisodeJumpSubmit({ input }, { edits++ }, { sent.add(it) })
        submit.update(null, true)
        val confirm: () -> Unit = submit
        input = "999"
        confirm()
        confirm()
        assertEquals(listOf(999), sent)
        submit.update(TvEpisodeJumpState(999, loading = true), true)
        confirm()
        submit.update(TvEpisodeJumpState(999, error = "没有此集", canEdit = true), true)
        confirm()
        assertEquals(1, edits)
        input = "8"
        confirm()
        submit.update(TvEpisodeJumpState(8, error = "连接失败", canRetry = true), true)
        confirm()
        assertEquals(listOf(999, 8, 8), sent)
        submit.update(TvEpisodeJumpState(8, error = "无权访问"), true)
        input = "7"
        confirm()
        submit.update(null, false)
        confirm()
        submit.update(null, true)
        for (invalid in listOf("", "0", "-2", "10000", "1a")) {
            input = invalid
            confirm()
        }
        assertEquals(listOf(999, 8, 8), sent)
    }

    @Test fun jumpFailuresBelongOnlyToTheSubmittedNumber() {
        val missing = TvEpisodeJumpState(42, error = "这一季没有第 42 集", canEdit = true)
        val network = TvEpisodeJumpState(42, error = "连接失败", canRetry = true)
        val denied = TvEpisodeJumpState(42, error = "无权访问")
        assertTrue(missing.failureFor(42)!!.canEdit)
        assertFalse(denied.failureFor(42)!!.canEdit)
        assertFalse(denied.failureFor(42)!!.canRetry)
        assertFalse(missing.failureFor(42)!!.canRetry)
        assertTrue(network.failureFor(42)!!.canRetry)
        assertEquals(null, network.failureFor(43))
        assertEquals(null, network.failureFor(null))
        assertEquals(null, network.copy(loading = true).failureFor(42))
        assertEquals(null, TvEpisodeJumpState(42, resultId = "e42").failureFor(42))
    }

    @Test fun seasonStripExposesWholeButtonsAtDefaultAndLargeText() {
        // 374dp panel at 2x, minus side padding, mode button and its gutter.
        for ((available, preferred) in listOf(511 to 145, 501 to 160)) {
            val six = seasonSlots(available, preferred, 6)
            assertEquals(3, six.count)
            assertTrue(six.width >= preferred)
            assertTrue(six.viewport <= available)
            assertTrue(available - six.viewport < six.count)
            assertEquals(SeasonSlots(preferred, 1), seasonSlots(available, preferred, 1))
            assertEquals(SeasonSlots(preferred, 2), seasonSlots(available, preferred, 2))
        }
        assertEquals(SeasonSlots(180, 1), seasonSlots(180, 260, 7))
        assertEquals(SeasonSlots(161, 5), seasonSlots(807, 160, 15))
    }

    @Test
    fun emptyPagesKeepGeometryUntilContentOrAManualExit() {
        val seasons = state.copy(seasonsHasMore = true)
        assertTrue(seasons.needsEpisodeSkeleton())
        assertFalse(seasons.copy(seasonsPaused = true).needsEpisodeSkeleton())
        assertFalse(seasons.copy(selectedSeasonId = "s1").needsEpisodeSkeleton())
        assertTrue(state.needsEpisodeSkeleton(moreEpisodes = true))
        assertFalse(state.copy(episodesPaused = true).needsEpisodeSkeleton(moreEpisodes = true))
        assertFalse(state.copy(episodesError = "读取失败").needsEpisodeSkeleton(moreEpisodes = true))
        assertFalse(state.copy(episodes = listOf(TvMediaEpisode("a", "", "第 1 集")))
            .needsEpisodeSkeleton(moreEpisodes = true))
    }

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

    @Test
    fun techTagsMapCommonResolutionsFilterRawPixelFormatsAndCapAtThree() {
        assertEquals(listOf("1080P", "HEVC", "5.1"),
            tvDetailTechTags(listOf("1920×1080", "HEVC", "YUV420P", "5.1", "HDR10")))
        assertEquals(listOf("4K", "AV1"),
            tvDetailTechTags(listOf("3840x2160", "AV1", "nv12", "4K")))
        assertEquals(listOf("2K", "720P"),
            tvDetailTechTags(listOf("2560×1440", "1280×720", "RGB24")))
        assertEquals(listOf("YUV420P"), tvDetailTechTags(listOf("YUV420P")))
    }
}
