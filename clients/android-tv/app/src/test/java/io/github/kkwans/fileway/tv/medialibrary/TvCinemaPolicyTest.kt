package io.github.kkwans.fileway.tv.medialibrary

import io.github.kkwans.nasfilebrowser.data.MediaCatalogRowId
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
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

    @Test fun onlyFullyVisibleMountedSourceCanJumpBeforeFirstDraw() = runBlocking {
        var jumps = 0
        fun jump(offset: Int, size: Int = 80, active: Boolean = true, busy: Boolean = false, mounted: Boolean = true) =
            tryLibraryRowScroll(active, busy, mounted, offset, size, -10, 110) { jumps++ }
        assertTrue(jump(-10))
        assertTrue(jump(30))
        assertEquals(false, jump(0, mounted = false))
        assertEquals(false, jump(0, busy = true))
        assertEquals(false, jump(0, active = false))
        assertEquals(false, jump(0, size = 130))
        assertEquals(false, jump(-11))
        assertEquals(false, jump(31))
        assertEquals(2, jumps)
    }

    @Test fun adjacentJumpUsesConfirmedSourceEvenWhenReturningToAnUnmountedRow() {
        val works = (0..14).map { film.copy(id = "id-$it") }
        val cursor = LibraryCursor(null)
        val middle = TvMediaFocusTarget("id-8", "poster")
        val top = middle.copy(id = "id-2")
        cursor.focused = middle
        assertTrue(cursor.canJumpFrom(works, 8, 2, 6, "id-6"))
        assertTrue(cursor.canJumpFrom(works, 8, 14, 6, "id-6"))
        assertEquals(false, cursor.canJumpFrom(works, 8, 2, 6, "old-key"))
        assertEquals(false, cursor.canJumpFrom(works.dropLast(1), 8, 14, 6, "id-6"))
        assertEquals(false, cursor.canJumpFrom(works.filterNot { it.id == middle.id }, 8, 2, 6, "id-6"))
        cursor.input.move(top)
        assertEquals(false, cursor.canJumpFrom(works, 8, 14, 6, "id-6"))
        cursor.focused = null
        assertEquals(false, cursor.canJumpFrom(works, 2, 8, 6, "id-0"))
        cursor.focused = top
        assertTrue(cursor.canJumpFrom(works, 2, 8, 6, "id-0"))
        assertEquals(false, cursor.canJumpFrom(works, 2, 14, 6, "id-0"))
    }

    @Test fun suspendedLastRowJumpCannotRunAfterReverseKey() = runBlocking {
        val gate = CompletableDeferred<Unit>()
        val rows = mutableListOf<Int>()
        val last = cinemaGridNeighbor(5, 9, 6, 6)
        val up = cinemaGridNeighbor(last, 9, 6, -6)
        assertEquals(false, tryLibraryRowScroll(true, false, true, 0, 80, 0, 100) {
            gate.await()
            rows.add(last / 6)
        })
        assertTrue(tryLibraryRowScroll(true, false, true, 20, 80, 0, 100) { rows.add(up / 6) })
        gate.complete(Unit)
        yield()
        assertEquals(listOf(0), rows)
    }

    @Test fun summaryWaitsForPosterFocusAndNeverWaitsForTheBackdrop() {
        val next = film.copy(id = "next", title = "新片", overview = "新简介")
        val works = listOf(film, next)
        val byId = works.indices.associateBy { works[it].id }
        val cursor = LibraryCursor(film.id)
        val first = TvMediaFocusTarget(film.id, "poster")
        val second = first.copy(id = next.id)
        cursor.previewId = film.id
        cursor.focused = first
        cursor.selected = second.id
        cursor.input.move(second)
        cursor.focused = null
        assertNull(cursor.focused)
        assertEquals(film, cursor.summary(works, byId, null, 1))
        cursor.focused = second
        assertEquals(next, cursor.summary(works, byId, null, 1))
        assertEquals(film, cursor.preview(works, byId) { 1 })
        cursor.input.move(first)
        cursor.focused = null
        assertEquals(next, cursor.summary(works, byId, null, 0))
        cursor.focused = first
        assertEquals(film, cursor.summary(works, byId, null, 0))
    }

    @Test fun summaryResolvesLiveDetailsAndDropsRevokedPosterDuringBridge() {
        val cursor = LibraryCursor(null)
        val next = film.copy(id = "next", title = "新片")
        val byId = mapOf(film.id to 0, next.id to 1)
        val works = listOf(film, next)
        assertEquals(next, cursor.summary(works, byId, next.id, 0))
        cursor.focused = TvMediaFocusTarget(next.id, "poster")
        val refreshed = next.copy(overview = "已更新")
        assertEquals(refreshed, cursor.summary(listOf(film, refreshed), byId, null, 0))
        cursor.focused = null
        assertNull(cursor.summary(listOf(film), mapOf(film.id to 0), null, 0))
        assertNull(cursor.summary(emptyList(), emptyMap(), null, 0))
    }

    @Test fun pendingMovementKeepsPreviewIndependentOfFocusAndReadsOneAuthorizedCard() {
        val cursor = LibraryCursor("999")
        cursor.previewId = "999"
        val previous = film.copy(id = "999", title = "已刷新")
        var reads = 0
        val works = object : AbstractList<TvMediaCard>() {
            override val size = 1000
            override fun get(index: Int): TvMediaCard {
                reads++
                return if (index == 999) previous else film.copy(id = index.toString())
            }
        }
        cursor.input.move(TvMediaFocusTarget("993", "poster"))
        val byId = (0 until works.size).associateBy { it.toString() }
        assertEquals(993, cursor.index(byId, "999", 0, works.size))
        assertEquals(previous, cursor.preview(works, byId) { error("Preview subscribed to focus") })
        assertEquals(1, reads)
    }

    @Test fun revokedCardFallsBackToLiveCatalogWithoutTransferringConfirm() {
        val cursor = LibraryCursor("removed")
        cursor.previewId = "removed"
        val pending = TvMediaFocusTarget("removed", "poster")
        cursor.input.move(pending)
        cursor.input.press(pending)
        val works = listOf(film, film.copy(id = "last"))
        val byId = works.indices.associateBy { works[it].id }
        val replacement = cursor.preview(works, byId) { cursor.index(byId, null, 7, works.size) }
        assertEquals(works.last(), replacement)
        assertEquals(false, cursor.reconcile(pending, replacement?.id))
        val last = pending.copy(id = "last")
        assertEquals(last, cursor.input.pending)
        assertNull(cursor.input.release(last))
        assertEquals(false, cursor.reconcile(last, null))
        assertNull(cursor.input.pending)
        assertNull(cursor.preview(emptyList(), emptyMap()) { 0 })
    }

    @Test fun staleDownEffectCannotRetargetReversedFocusOrOverrideDetailReturn() {
        val cursor = LibraryCursor("middle")
        val byId = mapOf("top" to 0, "middle" to 6, "bottom" to 12)
        val down = TvMediaFocusTarget("bottom", "poster")
        val up = down.copy(id = "middle")
        cursor.input.move(down)
        cursor.input.move(up)
        assertEquals(false, cursor.reconcile(down, "top"))
        assertEquals(6, cursor.index(byId, null, 0, 13))
        cursor.input.settle(up)
        assertEquals(0, cursor.index(byId, "top", 6, 13))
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
