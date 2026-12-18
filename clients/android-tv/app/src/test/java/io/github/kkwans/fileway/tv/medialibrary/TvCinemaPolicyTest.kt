package io.github.kkwans.fileway.tv.medialibrary

import io.github.kkwans.nasfilebrowser.data.MediaCatalogRowId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.assertNull
import org.junit.Test

class TvCinemaPolicyTest {
    private val film = TvMediaCard("library/work", "影片")

    @Test fun bandsSeparateResumeIdentityAndSources() {
        val state = TvMediaHomeState("account", continuing = listOf(TvMediaContinueItem("watch", film)),
            rows = listOf(TvMediaHomeRowState(MediaCatalogRowId.FAVORITES, listOf(film)),
                TvMediaHomeRowState(MediaCatalogRowId.RECENTLY_ADDED, listOf(film))),
            shelves = listOf(TvMediaShelf("private", "私人片库", listOf(film)),
                TvMediaShelf("catalog", "片库", listOf(film))))
        val bands = cinemaBands(state)
        assertEquals(listOf("continue", "band:recent", "band:private", "band:favorites"), bands.map { it.origin })
        assertEquals("watch", bands.first().keyAt(0))
        assertEquals(-1, bands.first().find(film.id))
        assertEquals(film.id, bands.last().keyAt(0))
    }

    @Test fun filteredCatalogNeverBecomesPrivateOrFavoriteBand() {
        assertTrue(cinemaBands(TvMediaHomeState("account",
            shelves = listOf(TvMediaShelf("catalog", "电影", listOf(film))))).isEmpty())
    }

    @Test fun windowMovesOnlyWhenSelectionWouldBeOutsideIt() {
        assertEquals(0, cinemaWindow(0, 3, 9, 4))
        assertEquals(1, cinemaWindow(0, 4, 9, 4))
        assertEquals(1, cinemaWindow(1, 2, 9, 4))
        assertEquals(0, cinemaWindow(5, 1, 2, 4))
        assertEquals(3, cinemaWindow(0, 9, 10, 7))
    }

    @Test fun downMovesToNearestCardInPartialRowAndStopsOnLastRow() {
        assertEquals(8, cinemaGridNeighbor(5, 9, 6, 6))
        assertEquals(7, cinemaGridNeighbor(7, 9, 6, 6))
        assertEquals(2, cinemaGridNeighbor(8, 9, 6, -6))
        assertEquals(6, cinemaGridNeighbor(5, 9, 6, 1))
        assertEquals(-1, cinemaGridNeighbor(0, 0, 6, 6))
    }

    @Test fun repeatedRightAndConfirmUseIntentBeforeGridRecomposes() {
        val input = CinemaInput()
        val ids = (0..15).map { "work-$it" }
        val old = TvMediaFocusTarget(ids.first(), "poster")
        repeat(8) {
            val from = input.index(old, ids::indexOf)
            val next = cinemaGridNeighbor(from, ids.size, 6, 1)
            input.move(old.copy(id = ids[next]))
            if (it == 1) {
                input.press(old)
                assertEquals("work-2", input.release(old)?.id)
            }
        }
        input.press(old)
        input.settle(old.copy(id = "work-6"))
        assertEquals("work-8", input.release(old)?.id)
        assertNull(input.release(old))
    }

    @Test fun resumeWindowCrossingAndFocusSettlementKeepTheWatchIdentity() {
        val input = CinemaInput()
        val ids = (0..10).map { "watch-$it" }
        val old = TvMediaFocusTarget(ids.first(), "continue")
        repeat(7) {
            input.move(old.copy(id = ids[input.index(old, ids::indexOf) + 1]))
        }
        assertEquals(4, cinemaWindow(0, input.index(old, ids::indexOf), ids.size, 4))
        input.press(old)
        val actual = old.copy(id = "watch-7")
        input.settle(actual)
        assertEquals(actual, input.release(actual))
    }

    @Test fun pointerAndChangedIdentityCannotInheritRemoteConfirmation() {
        val input = CinemaInput()
        val first = TvMediaFocusTarget("a", "band:recent")
        val next = first.copy(id = "b")
        input.move(next)
        input.press(first)
        input.cancel()
        assertNull(input.release(next))
        input.press(first)
        assertNull(input.release(first.copy(origin = "band:favorites")))
        input.press(first)
        input.move(next)
        assertNull(input.release(next))
    }
}
