package io.github.kkwans.fileway.tv.medialibrary

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TvMediaFocusPolicyTest {
    @Test
    fun pendingUserStateKeepsDetailControlsBusy() {
        assertTrue(tvMediaDetailUserStateBusy(busy = false, pending = true))
        assertFalse(tvMediaDetailUserStateBusy(busy = false, pending = false))
        assertTrue(tvMediaDetailUserStateBusy(busy = true, pending = false))
    }

    @Test
    fun detailReturnUsesQualifiedLibraryAndItemKey() {
        assertEquals("lib_1/item_1", tvMediaDetailFocusId("lib_1", "item_1"))
        assertNull(tvMediaDetailFocusId(null, "item_1"))
        assertNull(tvMediaDetailFocusId("lib_1", null))
    }

    @Test
    fun existingStableTargetIsPreserved() {
        assertEquals(TvMediaFocusTarget("item_2", "poster"), resolveTvMediaFocusTarget(
            "item_2", "poster", listOf("item_1", "item_2", "item_3"), 1))
    }

    @Test
    fun revokedTargetFallsBackToAdjacentVisibleItem() {
        assertEquals(TvMediaFocusTarget("item_3", "poster"), resolveTvMediaFocusTarget(
            "item_2", "poster", listOf("item_1", "item_3", "item_4"), 1))
        assertEquals(TvMediaFocusTarget("item_3", "poster"), resolveTvMediaFocusTarget(
            "item_4", "poster", listOf("item_1", "item_3"), 2))
    }

    @Test
    fun personSearchReturnsToVisibleResultOrSearchField() {
        val id = "person:lib_1/person_1"
        assertEquals(TvMediaFocusTarget(id, "person-result"), resolveTvCatalogSearchFocusTarget(
            id, "person-result", listOf(id)))
        assertEquals(TvMediaFocusTarget("search-field", "search"), resolveTvCatalogSearchFocusTarget(
            id, "person-result", emptyList()))
    }

    @Test
    fun fileSearchReturnsToVisibleResultOrSearchField() {
        val id = "file:file_1"
        assertEquals(TvMediaFocusTarget(id, "file-result"), resolveTvCatalogSearchFocusTarget(
            id, "file-result", listOf(id)))
        assertEquals(TvMediaFocusTarget("search-field", "search"), resolveTvCatalogSearchFocusTarget(
            id, "file-result", emptyList()))
    }

    @Test
    fun collectionSearchReturnsToVisibleResultOrSearchField() {
        val id = "collection:collection_1"
        assertEquals(TvMediaFocusTarget(id, "collection-result"), resolveTvCatalogSearchFocusTarget(
            id, "collection-result", listOf(id)))
        assertEquals(TvMediaFocusTarget("search-field", "search"), resolveTvCatalogSearchFocusTarget(
            id, "collection-result", emptyList()))
    }

    @Test
    fun workSearchReturnsToVisiblePosterResult() {
        val id = "lib_1/item_1"
        assertEquals(TvMediaFocusTarget(id, "poster"), resolveTvCatalogSearchFocusTarget(
            id, "poster", listOf(id)))
    }

    @Test
    fun removedWorkSearchResultFallsBackToSearchField() {
        assertEquals(TvMediaFocusTarget("search-field", "search"), resolveTvCatalogSearchFocusTarget(
            "lib_1/item_1", "poster", emptyList()))
    }

    @Test
    fun emptyHomeReturnsToNavigationWithoutTimedOverride() {
        assertEquals(TvMediaFocusTarget("files", "navigation"), resolveTvMediaFocusTarget(
            "item_1", "poster", emptyList(), 0))
        assertEquals(TvMediaFocusTarget("files", "navigation"), resolveTvMediaFocusTarget(
            "files", "navigation", listOf("item_1"), -1))
    }

    @Test
    fun explicitSearchReturnTargetWinsOverDefaultEntryFocus() {
        val target = TvMediaFocusTarget("person:lib_1/person_1", "person-result")
        assertEquals(target, resolveTvSearchEntryFocusTarget(target))
    }

    @Test
    fun newSearchWithoutReturnTargetFocusesField() {
        assertEquals(TvMediaFocusTarget("search-field", "search"), resolveTvSearchEntryFocusTarget(null))
    }

    @Test
    fun entryFocusWaitsForHomeBeforeNavigationFallback() {
        assertNull(resolveTvMediaEntryFocusTarget(
            searching = false, homeLoaded = false, heroIds = emptyList(), continueIds = emptyList(),
            posterIds = emptyList(), canSearch = false))
        assertEquals(TvMediaFocusTarget("files", "navigation"), resolveTvMediaEntryFocusTarget(
            searching = false, homeLoaded = true, heroIds = emptyList(), continueIds = emptyList(),
            posterIds = emptyList(), canSearch = false))
    }

    @Test
    fun entryFocusPrefersContentThenSearchOverExitNavigation() {
        assertEquals(TvMediaFocusTarget("hero_1", "hero"), resolveTvMediaEntryFocusTarget(
            searching = false, homeLoaded = true, heroIds = listOf("hero_1"), continueIds = listOf("continue_1"),
            posterIds = listOf("poster_1"), canSearch = true))
        assertEquals(TvMediaFocusTarget("continue_1", "continue"), resolveTvMediaEntryFocusTarget(
            searching = false, homeLoaded = true, heroIds = emptyList(), continueIds = listOf("continue_1"),
            posterIds = listOf("poster_1"), canSearch = true))
        assertEquals(TvMediaFocusTarget("poster_1", "poster"), resolveTvMediaEntryFocusTarget(
            searching = false, homeLoaded = true, heroIds = emptyList(), continueIds = emptyList(),
            posterIds = listOf("poster_1"), canSearch = true))
        assertEquals(TvMediaFocusTarget("search", "navigation"), resolveTvMediaEntryFocusTarget(
            searching = false, homeLoaded = true, heroIds = emptyList(), continueIds = emptyList(),
            posterIds = emptyList(), canSearch = true))
        assertEquals(TvMediaFocusTarget("search-field", "search"), resolveTvMediaEntryFocusTarget(
            searching = true, homeLoaded = true, heroIds = listOf("hero_1"), continueIds = emptyList(),
            posterIds = emptyList(), canSearch = true))
    }

    @Test
    fun categoryRefreshKeepsFocusOnSelectedCategory() {
        assertEquals(TvMediaFocusTarget("movie", "category"), resolveTvCatalogCategoryFocusTarget(
            "movie", listOf("all", "movie", "series", "video")))
    }

    @Test
    fun removedCategoryFallsBackToAll() {
        assertEquals(TvMediaFocusTarget("all", "category"), resolveTvCatalogCategoryFocusTarget(
            "removed", listOf("all", "movie", "series", "video")))
    }

    @Test
    fun shelfLoadsMoreWhenFocusApproachesTheEnd() {
        assertTrue(tvMediaShouldLoadMore(lastVisibleIndex = 5, itemCount = 8, hasMore = true, loading = false, error = null))
        assertFalse(tvMediaShouldLoadMore(lastVisibleIndex = 4, itemCount = 8, hasMore = true, loading = false, error = null))
    }

    @Test
    fun shelfPaginationStopsWhileBusyFailedOrComplete() {
        assertFalse(tvMediaShouldLoadMore(lastVisibleIndex = 7, itemCount = 0, hasMore = true, loading = false, error = null))
        assertFalse(tvMediaShouldLoadMore(lastVisibleIndex = 7, itemCount = 8, hasMore = true, loading = true, error = null))
        assertFalse(tvMediaShouldLoadMore(lastVisibleIndex = 7, itemCount = 8, hasMore = true, loading = false, error = "offline"))
        assertFalse(tvMediaShouldLoadMore(lastVisibleIndex = 7, itemCount = 8, hasMore = false, loading = false, error = null))
    }

    @Test
    fun emptyCategoryListFallsBackToNavigation() {
        assertEquals(TvMediaFocusTarget("files", "navigation"), resolveTvCatalogCategoryFocusTarget(
            "movie", emptyList()))
    }
}
