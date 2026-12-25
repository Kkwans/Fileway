package io.github.kkwans.fileway.tv.medialibrary

import androidx.compose.ui.unit.dp
import io.github.kkwans.fileway.tv.TvLayout
import io.github.kkwans.nasfilebrowser.data.MediaCatalogRowId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TvCinemaHomePolicyTest {
    @Test fun favoriteRetryRemainsDiscoverableUntilTheWholeTailIsVisible() {
        fun show(top: Int?, focused: Boolean = false) = TvFavoriteGrid.headerRetry(focused, top, 90, -8, 400)
        assertTrue(show(null))
        assertTrue(show(-9))
        assertTrue(show(311))
        assertFalse(show(310))
        assertFalse(show(-8))
        assertTrue(show(200, focused = true))
    }

    @Test fun favoriteAnchorWaitsForItsPageBeforeUsingAnAdjacentCard() {
        val all = (1..25).map { "film/$it" }
        val wanted = all.last()
        val first = all.take(12)
        assertEquals(-1, TvFavoriteGrid.resolve(first, wanted, 24, null, incomplete = true))
        assertEquals(-1, TvFavoriteGrid.resolve(first, wanted, 24, "film/8", incomplete = true))
        assertEquals(24, TvFavoriteGrid.resolve(all, wanted, 24, null, incomplete = true))
        assertEquals(0, TvFavoriteGrid.resolve(all.reversed(), wanted, 24, null, incomplete = true))
        assertEquals(11, TvFavoriteGrid.resolve(first, wanted, 24, null, incomplete = false))
        assertEquals(23, TvFavoriteGrid.resolve(all.dropLast(1), wanted, 24, wanted, incomplete = true))
        assertEquals(-1, TvFavoriteGrid.resolve(emptyList(), wanted, 24, wanted, incomplete = false))
    }

    @Test fun productivePagesAlsoStopWhenSearchingForAStaleFavorite() {
        assertFalse(TvFavoriteGrid.stopSeeking(true, false, true, 3))
        assertTrue(TvFavoriteGrid.stopSeeking(true, false, true, 4))
        assertFalse(TvFavoriteGrid.stopSeeking(false, false, true, 4))
        assertFalse(TvFavoriteGrid.stopSeeking(true, false, false, 4))
        assertFalse(TvFavoriteGrid.stopSeeking(true, true, true, 4))
    }

    @Test fun favoritesCarryTheManualContinuationWithoutAddingAnEmptyBand() {
        val row = TvMediaHomeRowState(MediaCatalogRowId.FAVORITES, listOf(TvMediaCard("lib/1", "电影")),
            hasMore = true, paused = true, pageVersion = 4)
        val band = cinemaBands(TvMediaHomeState("scope", rows = listOf(row))).single()
        assertTrue(band.paused && band.shelf.hasMore)
        assertEquals(4, band.pageVersion)
        assertEquals("lib/1", band.keyAt(0))
        assertTrue(cinemaBands(TvMediaHomeState("scope", rows = listOf(row.copy(items = emptyList())))).isEmpty())
    }

    @Test fun verticalNavigationFollowsThreeZonesWithoutSwitchingBands() {
        // Multi-band (tabs visible): CARD <-> TABS <-> ACTIONS <-> RIBBON
        assertEquals(CinemaHomeMove.TABS, cinemaHomeVertical(up = true, zone = CinemaHomeZone.CARD, hasTabs = true))
        assertEquals(CinemaHomeMove.ACTIONS, cinemaHomeVertical(up = true, zone = CinemaHomeZone.TABS, hasTabs = true))
        assertEquals(CinemaHomeMove.RIBBON, cinemaHomeVertical(up = true, zone = CinemaHomeZone.ACTIONS, hasTabs = true))
        assertEquals(CinemaHomeMove.TABS, cinemaHomeVertical(up = false, zone = CinemaHomeZone.ACTIONS, hasTabs = true))
        assertEquals(CinemaHomeMove.CARD, cinemaHomeVertical(up = false, zone = CinemaHomeZone.TABS, hasTabs = true))
        assertEquals(CinemaHomeMove.STAY, cinemaHomeVertical(up = false, zone = CinemaHomeZone.CARD, hasTabs = true))
        // Single-band (no tabs): CARD <-> ACTIONS <-> RIBBON
        assertEquals(CinemaHomeMove.ACTIONS, cinemaHomeVertical(up = true, zone = CinemaHomeZone.CARD, hasTabs = false))
        assertEquals(CinemaHomeMove.CARD, cinemaHomeVertical(up = false, zone = CinemaHomeZone.ACTIONS, hasTabs = false))
        assertEquals(CinemaHomeMove.STAY, cinemaHomeVertical(up = false, zone = CinemaHomeZone.CARD, hasTabs = false))
    }

    @Test fun continueWatchingUsesWatchKeysEvenWhenMultipleEpisodesShareOneWork() {
        val show = TvMediaCard("lib/series", "剧集")
        val resume = listOf("e2", "e3", "e1").map { TvMediaContinueItem(it, show) }
        val band = cinemaBands(TvMediaHomeState("scope", continuing = resume)).single()
        assertEquals(2, band.restoreIndex("e1", 0, 1))
        assertEquals(1, band.restoreIndex("removed", 1, 0))
        assertEquals(2, band.restoreIndex(null, null, 5))
    }

    @Test fun recentFallbackAndLoadedRowsShareTheAnchorWhileOtherBandsRemainIndependent() {
        val films = (0..4).map { TvMediaCard("library/$it", "电影 $it") }
        val initial = TvMediaHomeState("scope", featured = films,
            shelves = listOf(TvMediaShelf("private", "私人片库", films)))
        val before = cinemaBands(initial)
        val after = cinemaBands(initial.copy(rows = listOf(
            TvMediaHomeRowState(MediaCatalogRowId.RECENTLY_ADDED, films.reversed()))))
        assertEquals(before.map { it.origin }, after.map { it.origin })
        assertEquals(3, after.first().restoreIndex(before.first().keyAt(1), 1, 0))
        assertEquals(1, after.last().restoreIndex(before.last().keyAt(1), 1, 0))
        assertEquals(4, after.first().restoreIndex(null, null, 6))
    }

    @Test fun geometryKeepsPosterTitleAndActionsWithinTheSafeArea() {
        for (width in listOf(640, 854, 960, 1280)) for (safe in listOf(0, 5, 8)) {
            for (scale in listOf(.9f, 1f, 1.15f)) {
                val layout = TvLayout(width.dp, width.dp * (9f / 16f), safe)
                val slots = cinemaHomeLayout(layout, scale)
                val row = slots.posterWidth * slots.columns + CinemaHomeLayout.posterGap * (slots.columns - 1)
                assertTrue(row <= layout.contentWidth + .01.dp)
                val used = CinemaHomeLayout.navigation + slots.titleHeight +
                    (if (slots.showMetadata) 21.dp * scale else 0.dp) +
                    (if (slots.showPlot) 24.dp * scale + 4.dp else 0.dp) +
                    slots.actionGap + 48.dp + slots.shelfGap + 27.dp * scale + CinemaHomeLayout.headingGap +
                    slots.posterWidth * 1.5f + 8.dp + 22.dp * scale
                assertTrue("width=$width safe=$safe scale=$scale", used <= layout.height - layout.vertical * 2 + .01.dp)
                assertTrue(slots.titleHeight >= 40.dp * scale - .01.dp)
            }
        }
        val normal = cinemaHomeLayout(TvLayout(960.dp, 540.dp, 5), 1f)
        assertEquals(7, normal.columns)
        assertEquals(110.57f, normal.posterWidth.value, .01f)
        assertTrue(normal.showPlot)
    }
}
