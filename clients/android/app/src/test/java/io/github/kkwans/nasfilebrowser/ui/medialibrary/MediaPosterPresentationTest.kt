package io.github.kkwans.nasfilebrowser.ui.medialibrary

import androidx.lifecycle.Lifecycle
import io.github.kkwans.nasfilebrowser.data.MediaItemKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MediaPosterPresentationTest {
    @Test
    fun duplicateTitleIsNotRepeatedAsSubtitle() {
        assertNull(mediaPosterSubtitle(MediaPoster("1", "电影.mkv", "电影.mkv")))
    }

    @Test
    fun blankSubtitleIsOmitted() {
        assertNull(mediaPosterSubtitle(MediaPoster("1", "电影", " ")))
    }

    @Test
    fun distinctMetadataRemainsVisible() {
        assertEquals("2026 · 电影", mediaPosterSubtitle(MediaPoster("1", "电影", "2026 · 电影")))
    }

    @Test
    fun filenameEpisodeUsesReadableSeriesAndEpisodeFallback() {
        assertEquals("Loki · 第 2 集", phoneMediaPosterTitle(
            "Loki.2021.EP02.4K.X264.AAC.English.CHS-ENG.Mp4er.mp4",
            MediaItemKind.EPISODE,
        ))
        assertEquals("Show Name · 第 3 集", phoneMediaPosterTitle(
            "Show.Name.S01E03.1080p.WEB-DL.mkv",
            MediaItemKind.EPISODE,
        ))
        assertEquals("Loki · 第 2 集", phoneMediaPosterTitle(
            "Loki.2021.EP02.mkv",
            MediaItemKind.VIDEO,
        ))
    }

    @Test
    fun readableEpisodeFallbackNeverReplacesNormalTitles() {
        assertEquals("官方剧集名", phoneMediaPosterTitle("官方剧集名", MediaItemKind.EPISODE))
        assertEquals("Movie.2026.mkv", phoneMediaPosterTitle("Movie.2026.mkv", MediaItemKind.MOVIE))
        assertEquals("未命名影视", phoneMediaPosterTitle(" ", MediaItemKind.EPISODE))
    }

    @Test
    fun unmatchedMovieOmitsReleaseTechnicalSuffix() {
        assertEquals("Chang", phoneMediaPosterTitle(
            "Chang 1997 Dvdrip Xvid Ac3.5.1Ch Cd1-Waf",
            MediaItemKind.VIDEO,
            unmatched = true,
        ))
        assertEquals("Movie", phoneMediaPosterTitle(
            "Movie.2026.1080p.WEB-DL.mkv",
            MediaItemKind.VIDEO,
            unmatched = true,
        ))
        assertEquals("Movie.2026.mkv", phoneMediaPosterTitle(
            "Movie.2026.mkv",
            MediaItemKind.VIDEO,
            unmatched = false,
        ))
    }

    @Test
    fun mediaHomeRefreshesOnlyWhenReturningToResumedState() {
        assertFalse(phoneMediaRefreshOnResume(null, Lifecycle.State.RESUMED))
        assertFalse(phoneMediaRefreshOnResume(Lifecycle.State.RESUMED, Lifecycle.State.RESUMED))
        assertTrue(phoneMediaRefreshOnResume(Lifecycle.State.STARTED, Lifecycle.State.RESUMED))
        assertTrue(phoneMediaRefreshOnResume(Lifecycle.State.CREATED, Lifecycle.State.RESUMED))
        assertFalse(phoneMediaRefreshOnResume(Lifecycle.State.RESUMED, Lifecycle.State.STARTED))
    }

    @Test
    fun episodePlaybackTitleIncludesSeriesNumberAndName() {
        assertEquals("不良执念清除师 · 第 1 集 · 一永一家三口惨遭车祸",
            phoneMediaEpisodePlaybackTitle("不良执念清除师", 1, "一永一家三口惨遭车祸"))
        assertEquals("第 2 集", phoneMediaEpisodePlaybackTitle("", 2, " "))
    }

    @Test
    fun posterRatingShowsOnlyTheScore() {
        assertEquals("8.1", mediaPosterRatingLabel(MediaRating("r", "豆瓣", "8.1")))
        assertEquals("8.1", mediaPosterRatingLabel(MediaRating("r", "豆瓣", "8.1 / 10")))
    }

    @Test
    fun detailRatingsUseTheRequestedSourceOrderWithoutDuplicates() {
        val ratings = listOf(
            MediaRating("imdb", "IMDb", "7.2"),
            MediaRating("rt", "烂番茄", "85%", "影评人"),
            MediaRating("douban", "豆瓣", "8.1"),
            MediaRating("douban-2", "豆瓣", "8.2"),
            MediaRating("tmdb", "TMDB", "6.9"),
        )
        assertEquals(listOf("douban", "imdb", "rt"), phoneMediaDetailRatings(ratings).map { it.id })
    }
}
