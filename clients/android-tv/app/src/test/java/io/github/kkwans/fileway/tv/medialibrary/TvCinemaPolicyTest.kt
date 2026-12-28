package io.github.kkwans.fileway.tv.medialibrary

import io.github.kkwans.nasfilebrowser.data.MediaCatalogRowId
import io.github.kkwans.nasfilebrowser.data.MediaCatalogHomeState
import io.github.kkwans.nasfilebrowser.data.MediaCatalogPageState
import io.github.kkwans.nasfilebrowser.data.MediaFailure
import io.github.kkwans.nasfilebrowser.data.MediaFailureKind
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.assertNull
import org.junit.Test

class TvCinemaPolicyTest {
    private val film = TvMediaCard("library/work", "影片")

    @Test fun prefetchWaitsForADirectionalLandingAndConsumesOnlyOneAdjacentRow() {
        val window = LibraryRowWindow()
        val events = mutableListOf<String>()
        fun update(first: Int, last: Int) = window.visible(first, last) { row ->
            events.add("start-$row")
            return@visible { events.add("cancel-$row") }
        }
        window.reset(7)
        update(0, 1)
        window.move(0, 0, "a")
        window.move(0, 3, "d")
        update(0, 1)
        assertTrue(events.isEmpty())
        window.move(0, 1, "b")
        update(0, 0)
        assertTrue(events.isEmpty())
        update(1, 2)
        update(1, 2)
        assertNull(window.drawn(1))
        window.focus("b")
        assertNull(window.drawn(2))
        val draw = requireNotNull(window.drawn(1))
        draw.removePost = { error("dispatched post must not be cancelled") }
        assertNull(window.drawn(1))
        assertTrue(events.isEmpty())
        window.deliver(draw, "b", 1, 2)
        window.deliver(draw, "b", 1, 2)
        assertEquals(listOf("start-3"), events)
        window.move(1, 2, "c")
        update(2, 3)
        window.focus("c")
        window.deliver(requireNotNull(window.drawn(2)), "c", 2, 3)
        assertEquals(listOf("start-3", "start-4"), events)
        window.move(2, 1, "b")
        update(1, 2)
        window.focus("b")
        window.deliver(requireNotNull(window.drawn(1)), "b", 1, 2)
        assertEquals(listOf("start-3", "start-4", "cancel-4", "start-0"), events)
        window.reset()
        window.move(1, 2, "c")
        update(2, 3)
        assertEquals(listOf("start-3", "start-4", "cancel-4", "start-0", "cancel-0"), events)
    }

    @Test fun deferredPrefetchDropsSupersededPostsAndRechecksIdentityAndBounds() {
        val window = LibraryRowWindow()
        var removed = 0
        fun staged(): LibraryRowWindow.Ticket {
            window.move(1, 2, "card")
            window.visible(2, 3) { error("Stale or hidden row must not be submitted") }
            window.focus("card")
            return requireNotNull(window.drawn(2)).also { it.removePost = { removed++ } }
        }
        window.reset(6)
        val reversed = staged()
        window.move(2, 1, "back")
        window.deliver(reversed, "card", 2, 3)
        val replaced = staged()
        val newer = staged()
        window.deliver(replaced, "card", 2, 3)
        window.deliver(newer, "other", 2, 3)
        window.deliver(staged(), null, 2, 3)
        window.deliver(staged(), "card", 2, 4)
        val detached = staged()
        window.reset()
        window.deliver(detached, "card", 2, 3)
        assertEquals(3, removed)
    }

    @Test fun prefetchExcludesFootersAndStopsOnDragOrDataChange() {
        val window = LibraryRowWindow()
        val events = mutableListOf<Int>()
        fun update(first: Int, last: Int) = window.visible(first, last) { row ->
            events.add(row)
            return@visible { events.add(-row) }
        }
        window.reset(4)
        window.move(2, 3, "d")
        update(3, 3)
        window.focus("d")
        assertNull(window.drawn(3))
        window.move(1, 0, "a")
        update(0, 1)
        window.focus("a")
        assertNull(window.drawn(0))
        assertTrue(events.isEmpty())
        window.move(0, 1, "b")
        update(1, 2)
        window.focus("b")
        window.deliver(requireNotNull(window.drawn(1)), "b", 1, 2)
        window.stop()
        update(2, 3)
        update(1, 2)
        assertEquals(listOf(3, -3), events)
        window.move(1, 2, "c")
        update(2, 2)
        window.focus("c")
        window.deliver(requireNotNull(window.drawn(2)), "c", 2, 2)
        window.reset(2)
        update(0, 1)
        assertEquals(listOf(3, -3, 3, -3), events)
    }

    @Test fun scanPollSkipsSlowCatalogUntilTheNextIdleTick() {
        val scanning = MediaCatalogHomeState.SCANNING
        // Two ticks during a 12-second read, then the first tick after completion.
        assertEquals(listOf(false, false, true), listOf(5, 10, 15).map { second ->
            tvCanPollScan(scanning, homeRefreshing = false, catalogLoading = second < 12)
        })
        assertEquals(false, tvCanPollScan(scanning, homeRefreshing = true, catalogLoading = false))
        assertEquals(false, tvCanPollScan(MediaCatalogHomeState.READY, false, false))
        assertEquals(false, tvCanPollScan(null, false, false))
    }

    @Test fun ongoingScanPreservesProgressButManualRefreshAndScanCompletionReload() {
        fun keep(cursor: Boolean = false, paused: Boolean = false, error: Boolean = false, changed: Boolean = false) =
            tvKeepScanningCatalog(true, MediaCatalogHomeState.SCANNING, cursor, paused, error, changed)
        assertTrue(keep(cursor = true))
        assertTrue(keep(paused = true))
        assertTrue(keep(error = true))
        assertTrue(keep(changed = true))
        assertEquals(false, keep())
        assertEquals(false, tvKeepScanningCatalog(false, MediaCatalogHomeState.SCANNING, true, true, true, true))
        assertEquals(false, tvKeepScanningCatalog(true, MediaCatalogHomeState.READY, true, true, true, true))
        assertEquals(false, tvKeepScanningCatalog(true, MediaCatalogHomeState.RESTRICTED, true, true, true, true))
    }

    @Test fun readableLibraryShowsItsOwnLoadAndFailureInsteadOfHomeProgress() {
        val shelf = TvMediaShelf("catalog", "片库", emptyList())
        for (state in listOf(MediaCatalogHomeState.PARTIAL, MediaCatalogHomeState.SCANNING)) {
            val notice = tvMediaHomeNotice(state, null, null)
            assertTrue(!notice.isNullOrBlank())
            assertEquals(notice, tvMediaHomeNotice(state, null, shelf))
            assertNull(tvMediaHomeNotice(state, null, shelf.copy(loading = true)))
            assertNull(tvMediaHomeNotice(state, null, shelf.copy(error = "连接失败")))
            assertEquals("登录已失效", tvMediaHomeNotice(state, "登录已失效", shelf.copy(error = "连接失败")))
        }
        assertTrue(tvMediaHomeNotice(MediaCatalogHomeState.SCANNING, null, shelf)?.contains("扫描") == true)
    }

    @Test fun libraryRetryDoesNotOverrideOfflineOrAccessFailures() {
        val failed = TvMediaShelf("catalog", "片库", emptyList(), error = "连接失败")
        for (state in listOf(MediaCatalogHomeState.SOURCE_OFFLINE, MediaCatalogHomeState.SERVICE_UNAVAILABLE,
            MediaCatalogHomeState.RESTRICTED)) {
            val notice = tvMediaHomeNotice(state, null, null)
            assertTrue(!notice.isNullOrBlank())
            assertEquals(notice, tvMediaHomeNotice(state, null, failed))
        }
        assertEquals("服务器未启用", tvMediaHomeNotice(null, "服务器未启用", null))
        assertNull(tvMediaHomeNotice(MediaCatalogHomeState.READY, null, failed))
    }

    @Test fun bandsSeparateResumeIdentityAndSources() {
        val state = TvMediaHomeState("account", continuing = listOf(TvMediaContinueItem("watch", film)),
            rows = listOf(TvMediaHomeRowState(MediaCatalogRowId.FAVORITES, listOf(film)),
                TvMediaHomeRowState(MediaCatalogRowId.RECENTLY_ADDED, listOf(film))),
            shelves = listOf(TvMediaShelf("private", "私人片库", listOf(film)),
                TvMediaShelf("catalog", "片库", listOf(film))))
        val bands = cinemaBands(state)
        assertEquals(listOf("band:recent", "continue", "band:private", "band:favorites"), bands.map { it.origin })
        assertEquals(film.id, bands.first().keyAt(0))
        assertEquals("watch", bands[1].keyAt(0))
        assertEquals(-1, bands[1].find(film.id))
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

    @Test fun partialCatalogContinuesAcrossEmptyPagesAndNearTheEndOnly() {
        val error = tvLibraryPageError(MediaCatalogPageState.PARTIAL, hasCursor = true)
        assertNull(error)
        assertTrue(libraryCanAppend(true, true, false, error))
        assertTrue(libraryNearEnd(0, 6, -1))
        assertEquals(false, libraryNearEnd(24, 6, 1))
        assertTrue(libraryNearEnd(24, 6, 2))
        assertTrue(libraryNearEnd(26, 6, 3))
        assertEquals(false, libraryNearEnd(48, 6, 3))
        assertNull(tvLibraryPageError(MediaCatalogPageState.READY, hasCursor = true))
    }

    @Test fun visibleEmptyLibraryCanContinueBeforeRibbonHandsOffFocus() {
        fun canRead(foreground: Boolean = true, body: Boolean = false, empty: Boolean = true,
            paused: Boolean = false, cursor: Boolean = true, busy: Boolean = false, error: String? = null) =
            libraryCanAppend(foreground, cursor, busy, error, paused, body, empty)
        assertTrue(canRead())
        assertEquals(false, canRead(empty = false))
        assertTrue(canRead(empty = false, body = true))
        assertEquals(false, canRead(foreground = false))
        assertEquals(false, canRead(foreground = false, body = true))
        assertEquals(false, canRead(paused = true))
        assertEquals(false, canRead(paused = true, body = true))
        assertEquals(false, canRead(cursor = false))
        assertEquals(false, canRead(busy = true))
        assertEquals(false, canRead(error = "读取失败"))
    }

    @Test fun stoppedOrInvalidContinuationNeverAutomaticallyRetries() {
        assertEquals(false, libraryCanAppend(false, true, false, null))
        assertEquals(false, libraryCanAppend(true, true, true, null))
        assertEquals(false, libraryCanAppend(true, false, false, null))
        assertTrue(tvLibraryPageError(MediaCatalogPageState.PARTIAL, hasCursor = false) != null)
        // The shared cursor decoder rejects repeated tokens before the UI receives a page.
        assertEquals(false, libraryCanAppend(true, true, false, "影视分页没有前进"))
        assertTrue(tvLibraryPageError(MediaCatalogPageState.PREPARING, hasCursor = false) != null)
        for (state in listOf(MediaCatalogPageState.DEFERRED,
            MediaCatalogPageState.UNSUPPORTED, MediaCatalogPageState.ERROR)) {
            assertEquals(false, libraryCanAppend(true, true, false, tvLibraryPageError(state, true)))
        }
    }

    @Test fun preparingAndEmptyPartialPagesPauseWithoutReportingFailureOrLosingTheAnchor() {
        val budget = LibraryPageBudget()
        for ((index, state) in listOf(MediaCatalogPageState.PREPARING, MediaCatalogPageState.PARTIAL,
            MediaCatalogPageState.READY, MediaCatalogPageState.PREPARING).withIndex()) {
            val error = tvLibraryPageError(state, hasCursor = true)
            assertNull(error)
            budget.record(0, 0, canContinue = true)
            assertEquals(index < 3, libraryCanAppend(true, true, false, error, budget.paused))
            assertTrue(libraryAwaitingContent(loading = false, hasCursor = true, error = error))
        }
        assertTrue(budget.paused)
        budget.reset()
        assertTrue(libraryCanAppend(true, true, false, null, budget.paused))
        assertEquals(false, libraryCanAppend(true, true, true, null, budget.paused))
        assertEquals(false, libraryAwaitingContent(false, false, null))
        assertEquals(false, libraryAwaitingContent(false, true, "网络错误"))
        assertTrue(libraryAwaitingContent(true, false, null))
    }

    @Test fun budgetCountsDeduplicatedProgressAndResetsForNewResultsOrQuery() {
        val budget = LibraryPageBudget()
        repeat(3) { budget.record(24, 24, true) }
        repeat(20) { budget.record(24 + it, 25 + it, true) }
        repeat(3) { budget.record(44, 44, true) }
        assertEquals(false, budget.paused)
        budget.record(44, 44, true)
        assertTrue(budget.paused)
        budget.reset()
        repeat(3) { budget.record(0, 0, true) }
        assertEquals(false, budget.paused)
        budget.record(0, 0, false)
        budget.record(0, 0, true)
        assertEquals(false, budget.paused)
    }

    @Test fun appendRetryRetainsItsCursorUnlessThePageIsNoLongerAuthorizedOrValid() {
        val network = MediaFailure(MediaFailureKind.NETWORK)
        assertEquals(LibraryRecovery.RetryPage, tvLibraryRecovery(network, append = true))
        assertEquals(LibraryRecovery.RetryFirst, tvLibraryRecovery(network, append = false))
        for (kind in listOf(MediaFailureKind.FORBIDDEN, MediaFailureKind.AUTHENTICATION,
            MediaFailureKind.NOT_FOUND, MediaFailureKind.CURSOR_STALE, MediaFailureKind.CURSOR_EXPIRED)) {
            assertEquals(LibraryRecovery.Clear, tvLibraryRecovery(MediaFailure(kind), append = true))
        }
    }

    @Test fun clippedThirdColumnSurvivesBridgeAndBoundaryWithoutQueuedDown() {
        val works = (0..25).map { film.copy(id = "work-$it") }
        val cursor = LibraryCursor(null)
        val source = TvMediaFocusTarget(works[20].id, "poster")
        val end = source.copy(id = works[25].id)
        cursor.focused = source
        assertEquals(20, cursor.neighbor(works.take(24), 20, 6, 6))
        assertNull(cursor.input.pending)
        assertEquals(25, cursor.neighbor(works, 20, 6, 6))
        cursor.input.move(end)
        cursor.focused = null
        cursor.focused = end
        cursor.input.settle(end)
        assertEquals(25, cursor.neighbor(works, 25, 6, 6))
        assertEquals(20, cursor.neighbor(works, 25, 6, -6))
        assertEquals(25, cursor.neighbor(works, 20, 6, 6))
        assertEquals(20, cursor.neighbor(works, 25, 6, -6))
    }

    @Test fun horizontalMovesManualFocusAndRevocationDiscardTheClippedColumn() {
        val works = (0..25).map { film.copy(id = "work-$it") }
        val cursor = LibraryCursor(null)
        cursor.neighbor(works, 20, 6, 6)
        cursor.neighbor(works, 25, 6, -1)
        cursor.neighbor(works, 24, 6, 1)
        assertEquals(19, cursor.neighbor(works, 25, 6, -6))
        cursor.neighbor(works, 20, 6, 6)
        cursor.focused = TvMediaFocusTarget(works[24].id, "poster")
        assertEquals(19, cursor.neighbor(works, 25, 6, -6))
        cursor.neighbor(works, 20, 6, 6)
        val updated = works.toMutableList().apply { this[20] = film.copy(id = "other") }
        assertEquals(19, cursor.neighbor(updated, 25, 6, -6))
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
