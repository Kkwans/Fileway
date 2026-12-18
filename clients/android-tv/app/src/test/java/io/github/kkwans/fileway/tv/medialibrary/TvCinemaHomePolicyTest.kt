package io.github.kkwans.fileway.tv.medialibrary

import androidx.compose.ui.unit.dp
import io.github.kkwans.fileway.tv.TvLayout
import io.github.kkwans.nasfilebrowser.data.MediaCatalogRowId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TvCinemaHomePolicyTest {
    @Test fun everyBandHasAnActionStopBeforeLeavingIt() {
        for (last in 0..4) for (row in 0..last) {
            assertEquals(CinemaHomeMove.ACTIONS, cinemaHomeVertical(true, false, row, last))
            assertEquals(CinemaHomeMove.CARD, cinemaHomeVertical(false, true, row, last))
            assertEquals(if (row == 0) CinemaHomeMove.RIBBON else CinemaHomeMove.PREVIOUS,
                cinemaHomeVertical(true, true, row, last))
            assertEquals(if (row == last) CinemaHomeMove.LIBRARY else CinemaHomeMove.NEXT,
                cinemaHomeVertical(false, false, row, last))
        }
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
