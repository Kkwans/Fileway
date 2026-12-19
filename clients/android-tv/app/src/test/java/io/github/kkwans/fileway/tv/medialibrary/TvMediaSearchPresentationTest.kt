package io.github.kkwans.fileway.tv.medialibrary

import io.github.kkwans.nasfilebrowser.data.MediaCatalogPageState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TvMediaSearchPresentationTest {
    @Test
    fun revokedSearchTargetsFallBackOnlyForTheirOwnResultKindAndIdentity() {
        val person = TvMediaFocusTarget("person:A/42", "person-result")
        val collection = TvMediaFocusTarget("collection:A/42", "collection-result")
        assertTrue(person.isRemovedSearchTarget("person:A/42"))
        assertTrue(collection.isRemovedSearchTarget("collection:A/42"))
        assertFalse(collection.isRemovedSearchTarget("collection:B/42"))
        assertFalse(collection.isRemovedSearchTarget(null))
        assertFalse(TvMediaFocusTarget("collection:A/42", "poster").isRemovedSearchTarget(collection.id))
    }

    @Test
    fun leavingTheRestoreTargetDoesNotResumeAutomaticPaging() {
        val budget = LibraryPageBudget()
        repeat(4) { budget.record(it, it + 1, canContinue = true) }
        assertFalse(budget.paused)
        if (tvStopResultRestore(true, budget.pageVersion)) budget.pauseRestore()
        assertTrue(budget.paused)
        assertFalse(tvStopResultRestore(false, budget.pageVersion))
        assertTrue(budget.paused)
        budget.reset()
        assertFalse(budget.paused)
        assertEquals(4, budget.pageVersion)
    }

    @Test
    fun searchTextRequiresTheFocusedWindowAndCurrentReceiver() {
        assertTrue(tvAcceptSearchInput(true, true, true, true))
        assertFalse(tvAcceptSearchInput(false, true, true, true))
        assertFalse(tvAcceptSearchInput(true, false, true, true))
        assertFalse(tvAcceptSearchInput(true, true, false, true))
        assertFalse(tvAcceptSearchInput(true, true, true, false))
    }

    @Test
    fun partialAndPreparingPagesAdvanceEvenWithoutARowButStopAfterFourStalls() {
        val budget = LibraryPageBudget()
        val rows = listOf("one")
        repeat(4) { index ->
            val state = if (index % 2 == 0) MediaCatalogPageState.PREPARING else MediaCatalogPageState.PARTIAL
            val incoming = if (index % 2 == 0) emptyList() else rows
            assertNull(tvLibraryPageError(state, true))
            assertEquals(rows, budget.mergeSearchResults(rows, incoming, false, state, true) { it })
            assertEquals(index == 3, budget.paused)
        }
        assertEquals(4, budget.pageVersion)
        budget.reset()
        assertEquals(listOf("one", "two"),
            budget.mergeSearchResults(rows, listOf("one", "two"), false, MediaCatalogPageState.READY, true) { it })
        assertFalse(budget.paused)
    }

    @Test
    fun deferredPageKeepsTheVerifiedPrefixAndRequiresExplicitRetry() {
        val budget = LibraryPageBudget()
        val state = MediaCatalogPageState.DEFERRED
        assertTrue(tvLibraryPageError(state, true) != null)
        val rows = budget.mergeSearchResults(listOf("one"), listOf("two"), false, state, true) { it }
        assertEquals(listOf("one", "two"), rows)
        assertEquals(rows, budget.mergeSearchResults(rows, emptyList(), true, state, false) { it })
        assertEquals(listOf("new"), budget.mergeSearchResults(rows, listOf("new"), true,
            MediaCatalogPageState.READY, false) { it })
    }

    @Test
    fun distinctLibrariesRemainIndependentAndErrorsCannotPublishCards() {
        val budget = LibraryPageBudget()
        val first = listOf("A/42")
        val rows = budget.mergeSearchResults(first, listOf("A/42", "B/42"), false,
            MediaCatalogPageState.PARTIAL, true) { it }
        assertEquals(listOf("A/42", "B/42"), rows)
        assertEquals(rows, budget.mergeSearchResults(rows, listOf("invalid"), false,
            MediaCatalogPageState.ERROR, false) { it })
    }

    @Test
    fun demandRequiresTheLastRowUnlessEmptyAndRemoteRestoreHasABound() {
        assertTrue(tvResultNearEnd(0, 3, -1))
        assertFalse(tvResultNearEnd(2, 3, -1))
        assertFalse(tvResultNearEnd(12, 3, 8))
        assertTrue(tvResultNearEnd(12, 3, 9))
        assertFalse(tvStopResultRestore(true, 3))
        assertTrue(tvStopResultRestore(true, 4))
        assertFalse(tvStopResultRestore(false, 12))
    }

    @Test
    fun emptyFirstPageWithMoreResultsIsNotANoResultsState() {
        assertFalse(tvMediaSearchShowsEmpty(searched = true, empty = true, busy = false, problem = null, hasMore = true))
        assertTrue(tvMediaSearchShowsEmpty(searched = true, empty = true, busy = false, problem = null, hasMore = false))
    }

    @Test
    fun emptySearchStateWaitsForCompletionAndStopsOnFailure() {
        assertFalse(tvMediaSearchShowsEmpty(searched = false, empty = true, busy = false, problem = null, hasMore = false))
        assertFalse(tvMediaSearchShowsEmpty(searched = true, empty = true, busy = true, problem = null, hasMore = false))
        assertFalse(tvMediaSearchShowsEmpty(searched = true, empty = true, busy = false, problem = "offline", hasMore = false))
    }

    @Test
    fun emptyPageLoadsMoreOnlyWhenAnotherPageCanBeRequested() {
        assertTrue(tvMediaShouldLoadEmptyPage(hasMore = true, loading = false, error = null))
        assertFalse(tvMediaShouldLoadEmptyPage(hasMore = false, loading = false, error = null))
        assertFalse(tvMediaShouldLoadEmptyPage(hasMore = true, loading = true, error = null))
        assertFalse(tvMediaShouldLoadEmptyPage(hasMore = true, loading = false, error = "offline"))
    }
}
