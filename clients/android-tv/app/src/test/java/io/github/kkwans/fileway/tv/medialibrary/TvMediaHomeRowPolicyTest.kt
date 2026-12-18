package io.github.kkwans.fileway.tv.medialibrary

import io.github.kkwans.nasfilebrowser.data.MediaCatalogHomeRow
import io.github.kkwans.nasfilebrowser.data.MediaCatalogHomeState
import io.github.kkwans.nasfilebrowser.data.MediaFailure
import io.github.kkwans.nasfilebrowser.data.MediaFailureKind
import io.github.kkwans.nasfilebrowser.data.MediaCatalogPageState
import io.github.kkwans.nasfilebrowser.data.MediaCatalogRowId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TvMediaHomeRowPolicyTest {
    @Test
    fun jumpFocusUsesTheEnabledActionForEachEpisodeLayout() {
        val blocked = TvMediaEpisode("blocked", "离线", "第 1 集", canPlay = false)
        val playable = blocked.copy(id = "playable", canPlay = true)
        val state = TvMediaDetailState("scope", TvMediaCard("series", "剧集"), episodes = listOf(blocked, playable))
        val options: (String) -> Unit = { error("Resolving focus must not open a source") }

        assertEquals(TvMediaFocusTarget("blocked", "episode-options"), state.episodeJumpTarget("blocked", false, options))
        assertEquals(TvMediaFocusTarget("blocked", "episode"), state.episodeJumpTarget("blocked", true, options))
        assertEquals(TvMediaFocusTarget("playable", "episode"), state.episodeJumpTarget("playable", false, options))
        assertEquals(TvMediaFocusTarget("series", "detail-back"), state.episodeJumpTarget("blocked", false, null))
        assertEquals(TvMediaFocusTarget("series", "detail-back"), state.episodeJumpTarget("removed", false, options))
    }

    @Test
    fun jumpDistinguishesContinuationFromAConfirmedMissingEpisode() {
        for (state in listOf(MediaCatalogPageState.PARTIAL, MediaCatalogPageState.PREPARING)) {
            assertEquals(TvEpisodeJumpState(73, loading = true), tvEpisodeJumpPage(73, state, true, null))
        }
        assertEquals(TvEpisodeJumpState(73, resultId = "episode-73"),
            tvEpisodeJumpPage(73, MediaCatalogPageState.PARTIAL, true, "episode-73"))
        val missing = tvEpisodeJumpPage(73, MediaCatalogPageState.READY, false, null)
        assertEquals(73, missing.number)
        assertTrue(missing.error.orEmpty().contains("73"))
        assertFalse(missing.canRetry)
        assertTrue(missing.canEdit)
        assertFalse(missing.loading)
        assertNull(missing.resultId)
    }

    @Test
    fun jumpFailureRetainsTheOriginalNumberWithoutPublishingAnUntrustedMatch() {
        val network = tvEpisodeJumpFailure(82, MediaFailure(MediaFailureKind.NETWORK))
        assertTrue(network.canRetry)
        assertEquals(82, network.number)
        assertNull(network.resultId)
        val deferred = tvEpisodeJumpPage(82, MediaCatalogPageState.DEFERRED, false, "untrusted")
        assertTrue(deferred.canRetry)
        assertNull(deferred.resultId)
        for (kind in listOf(MediaFailureKind.AUTHENTICATION, MediaFailureKind.FORBIDDEN, MediaFailureKind.NOT_FOUND)) {
            val failure = tvEpisodeJumpFailure(82, MediaFailure(kind))
            assertFalse(failure.canRetry)
            assertFalse(failure.canEdit)
            assertTrue(failure.error != null)
            assertNull(failure.resultId)
        }
    }

    @Test
    fun slowColdHomeOnlySkipsItsRetryForVisibleFavorites() {
        assertTrue(tvRetryColdHome(MediaFailureKind.NETWORK, 30_000, visibleFavorites = false))
        assertFalse(tvRetryColdHome(MediaFailureKind.NETWORK, 30_000, visibleFavorites = true))
        assertFalse(tvRetryColdHome(MediaFailureKind.NETWORK, 9_999, visibleFavorites = false))
        assertFalse(tvRetryColdHome(MediaFailureKind.FORBIDDEN, 30_000, visibleFavorites = false))
    }

    @Test
    fun onlyFinalNetworkFailureCanOpenFavoritesWithoutHome() {
        assertFalse(tvCanReadFavorites(true, null, null, null))
        assertFalse(tvCanReadFavorites(false, null, MediaFailureKind.NETWORK, null))
        for (failure in MediaFailureKind.entries) {
            val allowed = tvCanReadFavorites(true, null, failure, null)
            assertEquals(failure == MediaFailureKind.NETWORK, allowed)
            assertEquals(if (allowed) null else "home", tvFavoritesHomeError(allowed, failure, "home", null))
        }
    }

    @Test
    fun explicitAbsenceAndUnsupportedFavoritesOverrideNetworkFallback() {
        for (state in listOf(MediaCatalogHomeState.RESTRICTED, MediaCatalogHomeState.NO_LIBRARIES,
            MediaCatalogHomeState.EMPTY_LIBRARY)) {
            assertFalse(tvCanReadFavorites(true, state, MediaFailureKind.NETWORK, true))
        }
        assertFalse(tvCanReadFavorites(true, MediaCatalogHomeState.READY, null, false))
        assertFalse(tvCanReadFavorites(true, null, MediaFailureKind.NETWORK, false))
        assertTrue(tvCanReadFavorites(true, MediaCatalogHomeState.READY, null, true))
        assertTrue(tvFavoritesHomeError(false, null, null, false) != null)
    }

    @Test
    fun directRowOwnsErrorsAndWaitsForFirstCardOnlyWhileProgressIsPossible() {
        val homeError = tvFavoritesHomeError(true, MediaFailureKind.NETWORK, "home", null)
        fun status(row: TvMediaHomeRowState<String>?, paused: Boolean = false) =
            tvFavoriteStatus(row, true, false, false, paused, homeError)
        val empty = TvMediaHomeRowState<String>(MediaCatalogRowId.FAVORITES)
        assertTrue(status(null).loading)
        assertTrue(status(null).waitForFirstCard)
        assertTrue(status(empty.copy(loading = true)).waitForFirstCard)
        assertTrue(status(empty.copy(hasMore = true)).waitForFirstCard)
        assertFalse(status(empty.copy(hasMore = true), paused = true).waitForFirstCard)
        assertEquals(TvFavoriteStatus(false, null, false), status(empty))
        assertEquals(TvFavoriteStatus(false, null, false), status(empty.copy(items = listOf("a"))))
        assertEquals(TvFavoriteStatus(false, "row", false), status(empty.copy(error = "row", hasMore = true)))
        assertEquals(TvFavoriteStatus(false, "denied", false),
            tvFavoriteStatus(null, false, false, false, false, "denied"))
    }

    @Test
    fun dispatchRetiresIdleAndInflightSnapshotsWithoutWaitingForAcknowledgement() {
        assertTrue(tvRetireFavorites(loading = false, hasCursor = true))
        assertTrue(tvRetireFavorites(loading = true, hasCursor = false))
        assertTrue(tvRetireFavorites(loading = true, hasCursor = true))
        assertFalse(tvRetireFavorites(loading = false, hasCursor = false))
    }

    @Test
    fun interruptedReadKeepsTheAuthorizedWindowButCannotRetryTheOldPage() {
        val old = TvMediaHomeRowState(MediaCatalogRowId.FAVORITES, listOf("a", "b"),
            hasMore = true, loading = true, error = "network", retryAppend = true)
        val retired = old.retireFavoriteSnapshot()
        assertEquals(old.items, retired.items)
        assertNull(retired.cursor)
        assertFalse(retired.hasMore)
        assertFalse(retired.loading)
        assertFalse(retired.retryAppend)
        assertNull(retired.error)
    }

    @Test
    fun deferredSnapshotRestartsWithoutLosingTheAuthorizedWindow() {
        val current = TvMediaHomeRowState(MediaCatalogRowId.FAVORITES, listOf("a", "b"),
            hasMore = true, loading = true, retryAppend = true)
        val deferred = current.copy(items = emptyList(), hasMore = false, error = "deferred")
        val result = tvFavoritesPage(current, deferred, append = true, replacing = true,
            state = MediaCatalogPageState.DEFERRED) { it }
        assertEquals(current.items, result.items)
        assertFalse(result.loading)
        assertFalse(result.hasMore)
        assertNull(result.cursor)
        assertFalse(result.retryAppend)
        assertEquals("deferred", result.error)
    }

    @Test
    fun restoreStopsAtAnchorRatherThanReloadingTheWholeWindow() {
        val visible = (1..120).map(Int::toString)
        val first = FavoriteRestore(visible, "1", 0) { it }
        assertTrue(first.accept(visible.take(12), true))
        val deep = FavoriteRestore(visible, "24", 23) { it }
        assertFalse(deep.accept(emptyList(), true))
        assertFalse(deep.accept(visible.take(12), true))
        assertFalse(deep.accept(visible.take(12), true))
        assertEquals(12, deep.size)
        assertTrue(deep.accept(visible.subList(12, 24), true))
        assertEquals(visible.take(24), deep.items)
    }

    @Test
    fun removedAnchorUsesItsNeighborAndRestartDiscardsTheOldPrefix() {
        val restore = FavoriteRestore(listOf("a", "c", "d"), "b", 1) { it }
        assertFalse(restore.accept(listOf("old"), true))
        restore.restart()
        assertFalse(restore.accept(listOf("a"), true))
        assertTrue(restore.accept(listOf("c"), true))
        assertEquals(listOf("a", "c"), restore.items)
        restore.restart()
        restore.follow("d")
        assertFalse(restore.accept(listOf("a", "c"), true))
        assertTrue(restore.accept(emptyList(), false))
        assertEquals(listOf("a", "c"), restore.items)
    }

    @Test
    fun missingAnchorCannotReadBeyondThePreviouslyLoadedWindow() {
        val restore = FavoriteRestore(listOf("a", "b", "c"), "c", 2) { it }
        assertFalse(restore.accept(listOf("x", "y"), true))
        assertTrue(restore.accept(listOf("z"), true))
        assertEquals(listOf("x", "y", "z"), restore.items)
    }

    @Test
    fun preparingRefreshKeepsVisibleFavoritesUntilTheNewSnapshotReplacesThem() {
        val current = TvMediaHomeRowState(MediaCatalogRowId.FAVORITES, listOf("old"))
        val preparing = current.copy(items = emptyList(), hasMore = true)
        val pending = tvFavoritesPage(current, preparing, append = false, replacing = true) { it }
        assertEquals(current.items, pending.items)
        assertTrue(pending.hasMore)
        val first = tvFavoritesPage(pending, current.copy(items = listOf("new")), append = true, replacing = true) { it }
        assertEquals(listOf("new"), first.items)
        val empty = tvFavoritesPage(pending, current.copy(items = emptyList()), append = true, replacing = true) { it }
        assertTrue(empty.items.isEmpty())
        assertFalse(empty.hasMore)
    }

    @Test
    fun failedContinuationPreservesCardsAndRetryModeWhileDuplicatesSpendThePageBudget() {
        val current = TvMediaHomeRowState(MediaCatalogRowId.FAVORITES, listOf("a"), hasMore = true)
        val failure = current.copy(items = emptyList(), error = "unavailable", hasMore = false)
        val failed = tvFavoritesPage(current, failure, append = true, replacing = false) { it }
        assertEquals(current.items, failed.items)
        assertTrue(failed.hasMore)
        assertTrue(failed.retryAppend)
        assertFalse(tvFavoritesPage(current, failure, append = false, replacing = true) { it }.retryAppend)
        val budget = LibraryPageBudget()
        repeat(4) {
            val merged = tvFavoritesPage(failed, current, append = true, replacing = false) { it }
            assertNull(merged.error)
            budget.record(current.items.size, merged.items.size, merged.hasMore)
        }
        assertTrue(budget.paused)
        assertEquals(4, budget.pageVersion)
        budget.reset()
        assertFalse(budget.paused)
        assertEquals(4, budget.pageVersion)
    }

    @Test
    fun jumpAndPlaybackLookupKeepCursorQueryLimitUntilASeasonReset() {
        val window = EpisodePageWindow()
        assertEquals(20, window.limit(reset = true))
        window.adoptLookup()
        repeat(2) { assertEquals(100, window.limit(reset = false)) }
        assertEquals(20, window.limit(reset = true))
        assertEquals(20, window.limit(reset = false))
    }

    @Test
    fun catalogRowsPreserveOrderAndBoundEachLazyItem() {
        val cards = (1..13).map { TvMediaCard("item_$it", "影片 $it") }

        val rows = tvMediaCatalogRows(cards, columns = 6)

        assertEquals(listOf(6, 6, 1), rows.map { it.size })
        assertEquals(cards.map { it.id }, rows.flatten().map { it.id })
    }

    @Test
    fun catalogRowsNeverUseAnInvalidColumnCount() {
        val cards = listOf(TvMediaCard("item_1", "影片 1"), TvMediaCard("item_2", "影片 2"))

        assertEquals(listOf(1, 1), tvMediaCatalogRows(cards, columns = 0).map { it.size })
    }

    @Test
    fun emptyCatalogKeepsCategoryNavigationVisible() {
        val shelf = TvMediaShelf("catalog", "我的片库")

        assertTrue(tvMediaCatalogShelfVisible(shelf, listOf(TvMediaCategory("movie", "电影"))))
        assertFalse(tvMediaCatalogShelfVisible(shelf, emptyList()))
    }

    @Test
    fun serverRowsKeepTheirOrderAndUseReadableTitles() {
        val rows = listOf(
            homeRow(MediaCatalogRowId.RECENTLY_ADDED),
            homeRow(MediaCatalogRowId.RECENTLY_UPDATED_SERIES),
        )

        val shelves = rows.map { tvMediaHomeShelf(it, emptyList()) }

        assertEquals(listOf("recently-added", "recently-updated-series"), shelves.map { it?.id })
        assertEquals(listOf("最近入库", "最近更新剧集"), shelves.map { it?.title })
    }

    @Test
    fun unsupportedAndContinueRowsDoNotBecomeDuplicateShelves() {
        assertNull(tvMediaHomeShelf(homeRow(MediaCatalogRowId.CONTINUE), emptyList()))
        assertNull(tvMediaHomeShelf(homeRow(MediaCatalogRowId.FAVORITES), emptyList()))
        assertNull(tvMediaHomeShelf(homeRow(MediaCatalogRowId.UNKNOWN), emptyList()))
    }

    @Test
    fun rowPaginationAppendsWithoutDroppingAuthorizedItems() {
        val first = TvMediaHomeRowState(
            rowId = MediaCatalogRowId.RECENTLY_ADDED,
            items = listOf(TvMediaCard("item_1", "一")),
            hasMore = true,
        )
        val next = TvMediaHomeRowState(
            rowId = MediaCatalogRowId.RECENTLY_ADDED,
            items = listOf(TvMediaCard("item_2", "二")),
        )

        val merged = mergeTvMediaHomeRow(first, next, append = true, key = TvMediaCard::id)

        assertEquals(listOf("item_1", "item_2"), merged.items.map { it.id })
        assertFalse(merged.hasMore)
        assertNull(merged.cursor)
        assertFalse(merged.loading)
    }

    @Test
    fun rowRefreshReplacesStaleItemsAndDeduplicatesTheNewPage() {
        val current = TvMediaHomeRowState(
            rowId = MediaCatalogRowId.RECENTLY_ADDED,
            items = listOf(TvMediaCard("old", "旧内容")),
            hasMore = true,
        )
        val next = TvMediaHomeRowState(
            rowId = MediaCatalogRowId.RECENTLY_ADDED,
            items = listOf(TvMediaCard("new", "新内容"), TvMediaCard("new", "新内容")),
        )

        val merged = mergeTvMediaHomeRow(current, next, append = false, key = TvMediaCard::id)

        assertEquals(listOf("new"), merged.items.map { it.id })
    }

    @Test
    fun failedRefreshKeepsLastAuthorizedRowAndExposesRetry() {
        val current = TvMediaHomeRowState(
            rowId = MediaCatalogRowId.RECENTLY_ADDED,
            items = listOf(TvMediaCard("item_1", "一")),
        )

        val failed = current.copy(error = "连接失败", loading = false, retryAppend = false)

        assertEquals(listOf("item_1"), failed.items.map { it.id })
        assertEquals("连接失败", failed.error)
        assertFalse(failed.retryAppend)
    }

    @Test
    fun failedRowSyncKeepsLastAuthorizedItemsAndResetsRetryMode() {
        val current = TvMediaHomeRowState(
            rowId = MediaCatalogRowId.RECENTLY_ADDED,
            items = listOf(TvMediaCard("item_1", "一")),
            hasMore = true,
            retryAppend = true,
        )
        val incoming = TvMediaHomeRowState<TvMediaCard>(
            rowId = MediaCatalogRowId.RECENTLY_ADDED,
            error = "列表尚在准备，请稍后重试。",
        )

        val synced = syncTvMediaHomeRows(listOf(current), listOf(incoming)).single()

        assertEquals(listOf("item_1"), synced.items.map { it.id })
        assertEquals(incoming.error, synced.error)
        assertFalse(synced.hasMore)
        assertFalse(synced.retryAppend)
    }

    @Test
    fun partialEmptyRowSyncKeepsAuthorizedItemsUntilContinuationCompletes() {
        val current = TvMediaHomeRowState(
            rowId = MediaCatalogRowId.RECENTLY_ADDED,
            items = listOf(TvMediaCard("item_1", "一")),
        )
        val incoming = TvMediaHomeRowState<TvMediaCard>(
            rowId = MediaCatalogRowId.RECENTLY_ADDED,
            hasMore = true,
        )

        val synced = syncTvMediaHomeRows(listOf(current), listOf(incoming)).single()

        assertEquals(listOf("item_1"), synced.items.map { it.id })
        assertTrue(synced.hasMore)
        assertNull(synced.error)
    }

    @Test
    fun readyEmptyRowSyncRemovesStaleAuthorizedItems() {
        val current = TvMediaHomeRowState(
            rowId = MediaCatalogRowId.RECENTLY_ADDED,
            items = listOf(TvMediaCard("old", "旧内容")),
        )
        val incoming = TvMediaHomeRowState<TvMediaCard>(rowId = MediaCatalogRowId.RECENTLY_ADDED)

        val synced = syncTvMediaHomeRows(listOf(current), listOf(incoming)).single()

        assertTrue(synced.items.isEmpty())
        assertNull(synced.error)
    }

    @Test
    fun rowSyncUsesServerOrderAndRemovesOmittedRows() {
        val added = TvMediaHomeRowState<TvMediaCard>(rowId = MediaCatalogRowId.RECENTLY_ADDED)
        val updated = TvMediaHomeRowState<TvMediaCard>(rowId = MediaCatalogRowId.RECENTLY_UPDATED_SERIES)

        val synced = syncTvMediaHomeRows(listOf(added, updated), listOf(updated))

        assertEquals(listOf(MediaCatalogRowId.RECENTLY_UPDATED_SERIES), synced.map { it.rowId })
    }

    @Test
    fun partialEmptyRowsRemainVisibleWhenAnotherPageExists() {
        val shelf = tvMediaHomeShelf(
            homeRow(MediaCatalogRowId.RECENTLY_ADDED, state = MediaCatalogPageState.PARTIAL, hasMore = true),
            emptyList(),
        )

        assertTrue(shelf!!.hasMore)
        assertNull(shelf.error)
        assertTrue(tvMediaShelfVisible(shelf))
    }

    @Test
    fun preparingRowsExposeRetryWithoutDiscardingExistingItems() {
        val shelf = tvMediaHomeShelf(
            homeRow(MediaCatalogRowId.RECENTLY_ADDED, state = MediaCatalogPageState.PREPARING),
            listOf(TvMediaCard("item_1", "一")),
        )

        assertFalse(shelf!!.loading)
        assertEquals("列表尚在准备，请稍后重试。", shelf.error)
        assertEquals(listOf("item_1"), shelf.items.map { it.id })
    }

    private fun homeRow(id: MediaCatalogRowId, state: MediaCatalogPageState = MediaCatalogPageState.READY, hasMore: Boolean = false) = MediaCatalogHomeRow(
        id = id,
        kind = when (id) {
            MediaCatalogRowId.HERO -> "hero"
            MediaCatalogRowId.RECENTLY_ADDED -> "recently-added"
            MediaCatalogRowId.RECENTLY_UPDATED_SERIES -> "recently-updated-series"
            MediaCatalogRowId.UNMATCHED -> "unmatched"
            MediaCatalogRowId.CONTINUE -> "continue"
            MediaCatalogRowId.FAVORITES -> "favorites"
            MediaCatalogRowId.UNKNOWN -> "unknown"
        },
        state = state,
        items = emptyList(),
        nextCursor = null,
        hasMore = hasMore,
        revision = "revision_1",
        continuing = emptyList(),
    )
}
