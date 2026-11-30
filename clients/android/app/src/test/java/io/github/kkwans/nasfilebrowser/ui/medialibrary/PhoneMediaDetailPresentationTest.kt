package io.github.kkwans.nasfilebrowser.ui.medialibrary

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PhoneMediaDetailPresentationTest {
    @Test
    fun playbackBarStaysAvailableWithoutDuplicatingInlineActions() {
        assertTrue(phoneMediaDetailShowsPlaybackBar(canSelectSources = true, canHandoff = false))
        assertTrue(phoneMediaDetailShowsPlaybackBar(canSelectSources = false, canHandoff = true))
        assertFalse(phoneMediaDetailShowsPlaybackBar(canSelectSources = false, canHandoff = false))
    }

    @Test
    fun genreLabelsUseConsistentChineseNames() {
        assertEquals(listOf("剧情", "科幻", "喜剧"), phoneMediaGenreLabels(listOf("Drama", "Sci-Fi & Fantasy", "Comedy")))
        assertEquals(listOf("动作", "冒险"), phoneMediaGenreLabels(listOf("Action", "Adventure")))
        assertEquals(listOf("纪录片"), phoneMediaGenreLabels(listOf("Documentary")))
    }

    @Test
    fun ratingCountsUseReadableThousandsSeparators() {
        assertEquals("2,642 票", phoneMediaRatingCountLabel("imdb", 2642))
        assertEquals("1,250,000 人评价", phoneMediaRatingCountLabel("douban", 1_250_000))
        assertEquals("1,000,000+ 人评价", phoneMediaRatingCountLabel("douban", 1_000_000, "lower_bound"))
        assertEquals("2,642 票", phoneMediaRatingCountLabel("imdb", 2642, "exact"))
        assertNull(phoneMediaRatingCountLabel("tmdb", 2642))
        assertNull(phoneMediaRatingCountLabel("imdb", null))
    }

    @Test
    fun continueTitleSeparatesSeriesAndEpisode() {
        assertEquals("洛基" to "第 1 集 · 光荣的使命", phoneMediaContinueTitle("洛基 · 第 1 集 · 光荣的使命"))
        assertEquals("X战警2" to null, phoneMediaContinueTitle("X战警2"))
    }

    @Test
    fun episodeTitleUsesRealNameOrNumberOnly() {
        assertEquals("第一集 · 叉叉叉叉", phoneMediaEpisodeTitle("第一集", "叉叉叉叉"))
        assertEquals("第一集", phoneMediaEpisodeTitle("第一集", " "))
        assertEquals("第二集", phoneMediaEpisodeTitle("第二集", ""))
        assertEquals("第一集", phoneMediaEpisodeTitle("第一集", "Loki.2021.EP01.4K.X264.AAC.mkv"))
        assertEquals("第二集", phoneMediaEpisodeTitle("第二集", "Show.Name.S02E03.1080p.mkv"))
    }

    @Test
    fun episodePrefersItsOwnArtworkAndFallsBackToBackdrop() {
        val artwork = MediaArtwork(endpoint = "/episode")
        val backdrop = MediaArtwork(endpoint = "/backdrop")
        assertEquals(artwork, phoneMediaEpisodeImage(artwork, backdrop))
        assertEquals(backdrop, phoneMediaEpisodeImage(null, backdrop))
        assertNull(phoneMediaEpisodeImage(null, null))
    }

    @Test
    fun jumpEpisodeAcceptsOnlyValidNumbers() {
        assertEquals(1, phoneEpisodeJumpNumber("1"))
        assertEquals(42, phoneEpisodeJumpNumber("42"))
        assertEquals(9999, phoneEpisodeJumpNumber("9999"))
        assertNull(phoneEpisodeJumpNumber("0"))
        assertNull(phoneEpisodeJumpNumber("10000"))
        assertNull(phoneEpisodeJumpNumber("1.5"))
        assertNull(phoneEpisodeJumpNumber("abc"))
    }
}
