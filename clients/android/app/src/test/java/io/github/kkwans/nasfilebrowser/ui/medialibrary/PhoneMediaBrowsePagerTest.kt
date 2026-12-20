package io.github.kkwans.nasfilebrowser.ui.medialibrary

import io.github.kkwans.nasfilebrowser.data.MediaCatalogSort
import io.github.kkwans.nasfilebrowser.data.MediaLibraryKind
import io.github.kkwans.nasfilebrowser.data.MediaLibraryRole
import io.github.kkwans.nasfilebrowser.data.MediaLibrarySummary
import io.github.kkwans.nasfilebrowser.data.UGreenVideo
import org.junit.Assert.*
import org.junit.Test

class PhoneMediaBrowsePagerTest {
    private val libraries = PhoneMediaPage.LIBRARIES
    private val categories = PhoneMediaPage.CATEGORIES
    private fun library(id: String) = MediaLibrarySummary(id, "同名", 1, MediaLibraryRole.VIEWER, false, MediaLibraryKind.MIXED)
    private val preferences = PhoneMediaDisplayPreferences(libraryNavigationOrder = listOf("gone", "c", "b", "a"),
        hiddenLibraryNavigation = setOf("b"))

    @Test fun delayedLookupKeepsTheFivePageSnapshotAcrossASwitchToFourTabsAndRevocation() {
        val allowed = listOf(library("a"), library("c"))
        val kinds = listOf("all", "movie", "series", "video").map { MediaCategory(it, it) }
        val pages = mediaBrowseTabs(categories, allowed, null, kinds, true, preferences).map { it.page }.toMutableList()
        val old = MediaBrowseTopology("scope", pages)
        val oldLookup = old::keyAt
        val last = old.pageCount - 1
        assertEquals(4, last)
        pages.clear()
        pages.addAll(mediaBrowseTabs(libraries, allowed, null, emptyList(), true, preferences).map { it.page })
        val switched = MediaBrowseTopology("scope", pages)
        assertEquals(4, switched.pageCount)
        pages.clear()
        val revoked = MediaBrowseTopology("scope", pages)
        assertEquals(0, revoked.pageCount)
        assertEquals("scope/${MediaBrowsePage(categories, collections = true).key}", oldLookup(last))
        assertTrue(old.pages[last].collections)
        assertEquals(libraries, switched.pages[3].root)
        for (snapshot in listOf(old, switched, revoked)) {
            val keys = (0 until snapshot.pageCount).map(snapshot::keyAt)
            assertEquals(snapshot.pageCount, keys.distinct().size)
            assertEquals(snapshot.pages.map { "scope/${it.key}" }, keys)
        }
    }

    @Test fun dynamicCollectionRemovalAndLibraryReorderingRetainDistinctBusinessKeys() {
        val allowed = listOf(library("a"), library("c"))
        val before = mediaBrowseTabs(libraries, allowed, null, emptyList(), true, preferences).map { it.page }
        val after = mediaBrowseTabs(libraries, allowed, null, emptyList(), false, PhoneMediaDisplayPreferences()).map { it.page }
        val old = MediaBrowseTopology("scope", before)
        val fresh = MediaBrowseTopology("scope", after)
        assertEquals("c", old.pages[1].library)
        assertEquals("a", fresh.pages[1].library)
        assertEquals(old.keyAt(1), fresh.keyAt(2))
        assertFalse(fresh.pages.any { it.collections })
        assertNotEquals(old.keyAt(1), MediaBrowseTopology("other-source", before).keyAt(1))
    }

    @Test fun authorizedHiddenLibraryKeepsItsOwnPageWhileClearIsJustAReselectAction() {
        val allowed = listOf("a", "b", "c").map(::library)
        val tabs = mediaBrowseTabs(libraries, allowed, "b", emptyList(), true, preferences)
        assertEquals(listOf(null, "b", "c", "a", "b"), tabs.map { it.page.library })
        assertEquals(5, tabs.distinctBy { it.page.key }.size)
        assertEquals("b", tabs.single { it.clearOnReselect }.page.library)
        assertTrue(tabs.last().page.collections)
        val reduced = mediaBrowseTabs(libraries, allowed.dropLast(1), "gone", emptyList(), true, preferences)
        assertEquals(listOf(null, "a"), reduced.map { it.page.library })
        assertFalse(reduced.any { it.clearOnReselect })
        assertFalse(reduced.any { it.page.collections })
    }

    @Test fun categoryOrderComesFromSourceAndCollectionBelongsToItsRootAndLibrary() {
        val values = listOf("all", "series", "movie").map { MediaCategory(it, it) }
        val tabs = mediaBrowseTabs(categories, emptyList(), null, values, false, preferences)
        assertEquals(values.map { it.id }, tabs.map { it.page.category })
        assertTrue(mediaBrowseTabs(categories, emptyList(), null, emptyList(), false, preferences).isEmpty())
        assertNotEquals(MediaBrowsePage(libraries, collections = true).key, MediaBrowsePage(categories, collections = true).key)
        assertNotEquals(MediaBrowsePage(libraries, "a", collections = true).key, MediaBrowsePage(libraries, "b", collections = true).key)
        assertNotEquals(MediaBrowsePage(libraries).key, MediaBrowsePage(libraries, "all").key)
    }

    @Test fun emptyCategoriesNeverProduceAnOrphanCollectionTab() {
        val empty = mediaBrowseTabs(categories, emptyList(), null, emptyList(), true, preferences)
        assertTrue(empty.isEmpty())
        val allowed = listOf(library("a"))
        assertTrue(mediaBrowseTabs(categories, allowed, null, emptyList(), true, preferences).isEmpty())
        val available = mediaBrowseTabs(categories, allowed, null, listOf(MediaCategory("all", "全部")), true, preferences)
        assertEquals(listOf(false, true), available.map { it.page.collections })
        assertEquals(listOf(MediaBrowsePage(libraries)), mediaBrowseTabs(
            libraries, emptyList(), null, emptyList(), true, preferences).map { it.page })
    }

    @Test fun collectionAndEmptyScreensCannotChangeAnUnrelatedCatalogQuery() {
        val ordinary = PhoneMediaHomeState("fixture")
        assertTrue(ordinary.catalogControlsAvailable)
        assertFalse(ordinary.copy(collectionsSelected = true).catalogControlsAvailable)
        assertFalse(ordinary.copy(libraryExists = false).catalogControlsAvailable)
        assertFalse(ordinary.copy(canFilterAndSort = false).catalogControlsAvailable)
    }

    @Test fun ugreenCategoryAndHomeBackPreserveTheLibrarySelection() {
        assertFalse(ugreenBackCanClearLibrary(embedded = true, activeTab = "categories"))
        assertFalse(ugreenBackCanClearLibrary(embedded = true, activeTab = "home"))
        assertTrue(ugreenBackCanClearLibrary(embedded = true, activeTab = "libraries"))
        assertTrue(ugreenBackCanClearLibrary(embedded = false, activeTab = "home"))
    }

    @Test fun closingUnchangedFiltersRestoresTheBusinessKeyAndPixelOffsetExactlyOncePerOpening() {
        val page = MediaBrowsePage(libraries, "a")
        val selection = PhoneMediaBrowseSelection(libraryId = "a")
        val posters = (0..80).map { MediaPoster("a/$it", "", "") }.toMutableList()
        posters[60] = MediaPoster("collection/a/group", "", "", gridAnchor = "a/60")
        val bookmark = MediaFilterReturn()
        repeat(3) { step ->
            val offset = 47 + step
            bookmark.capture(page, selection, 3L, BrowseAnchor("poster/a/60", offset))
            val current = posters.drop(step)
            assertEquals((60 - step + 1) to offset, bookmark.consume(page, selection, 3L, current, 1))
            assertNull(bookmark.consume(page, selection, 3L, current, 1))
        }
    }

    @Test fun openMovieAndSeriesPanelsKeepTheirOwnReturnPositionAcrossTabChanges() {
        val movie = MediaBrowsePage(categories, category = "movie")
        val series = MediaBrowsePage(categories, category = "series")
        val movieQuery = PhoneMediaBrowseSelection(kind = "movie")
        val seriesQuery = PhoneMediaBrowseSelection(kind = "series")
        val panels = MediaFilterReturn()
        val items = (0..80).map { MediaPoster("a/$it", "", "") }
        panels.capture(movie, movieQuery, 3L, BrowseAnchor("poster/a/60", 47))
        assertFalse(panels.expanded(series, seriesQuery, 4L))
        panels.capture(series, seriesQuery, 4L, BrowseAnchor("poster/a/30", 29))
        assertTrue(panels.expanded(movie, movieQuery, 3L))
        assertEquals(60 to 47, panels.consume(movie, movieQuery, 3L, items, 0))
        assertFalse(panels.expanded(movie, movieQuery, 3L))
        assertTrue(panels.expanded(series, seriesQuery, 4L))
        assertEquals(30 to 29, panels.consume(series, seriesQuery, 4L, items, 0))
    }

    @Test fun stalePanelClosesWithItsAnchorAndAChangedFilterOnlyResetsItsOwnPage() {
        val movie = MediaBrowsePage(categories, category = "movie")
        val series = MediaBrowsePage(categories, category = "series")
        val query = PhoneMediaBrowseSelection(kind = "movie")
        val panels = MediaFilterReturn()
        panels.capture(movie, query, 2L, BrowseAnchor("poster/a/60", 20))
        panels.expandWithoutAnchor(series.key, query.copy(kind = "series"))
        panels.clear(series)
        assertTrue(panels.expanded(movie, query, 2L))
        assertFalse(panels.expanded(movie, query.copy(favorite = true), 2L))
        assertFalse(panels.expanded(movie, query, 3L))
        assertFalse(panels.expanded(movie, query, null))
        assertFalse(panels.canSaveExpanded(movie.key, query))
        panels.clear()
        assertFalse(panels.expanded(movie, query, 2L))
    }

    @Test fun obsoleteFilterPositionsDoNotCrossQueriesLibrariesRefreshOrAnOverlay() {
        val page = MediaBrowsePage(libraries, "a")
        val selection = PhoneMediaBrowseSelection(libraryId = "a")
        val posters = listOf(MediaPoster("a/7", "", ""))
        val bookmark = MediaFilterReturn()
        fun open() = bookmark.capture(page, selection, 1L, BrowseAnchor("poster/a/7", 38))
        open()
        assertNull(bookmark.consume(page, selection.copy(favorite = true), 1L, posters, 0))
        open()
        assertNull(bookmark.consume(page.copy(library = "b"), selection, 1L, posters, 0))
        open()
        assertNull(bookmark.consume(page, selection, 2L, posters, 0))
        open()
        assertNull(bookmark.consume(page, selection, null, posters, 0))
        open()
        assertNull(bookmark.consume(page, selection, 1L, emptyList(), 0))
        open()
        bookmark.clear()
        assertNull(bookmark.consume(page, selection, 1L, posters, 0))
    }

    @Test fun cancelledAndInterruptedDragsNeverCommitAndOnlyTheFinalClickSettles() {
        val pages = listOf(null, "a", "b", "c").map { MediaBrowsePage(libraries, it) }
        val active = pages.first()
        val far = pages.last()
        assertNull(browseDestination(pages, active, 1, scrolling = true, requested = null))
        assertNull(browseDestination(pages, active, 0, scrolling = false, requested = null))
        assertNull(browseDestination(pages, active, 2, scrolling = false, requested = far))
        assertEquals(far, browseDestination(pages, active, 3, scrolling = false, requested = far))
        assertNull(browseDestination(pages, far, 3, scrolling = false, requested = null))
        assertNull(browseDestination(pages.dropLast(1), far, 1, scrolling = false, requested = null))
        assertNull(browseDestination(pages.dropLast(1), active, 3, scrolling = false, requested = null))
    }

    @Test fun pageQueryKeepsFiltersWithoutCarryingSeriesOnlySortToMovies() {
        val series = PhoneMediaBrowseSelection(kind = "series", sort = MediaCatalogSort.UPDATED, favorite = true)
        val movie = MediaBrowsePage(categories, category = "movie").queryFrom(series)
        assertEquals(series.copy(kind = "movie", sort = MediaCatalogSort.NEWEST), movie)
        assertEquals(series.copy(libraryId = "a"), MediaBrowsePage(libraries, "a").queryFrom(series))
        assertEquals(PhoneMediaBrowseSelection(libraryId = "b"), MediaBrowsePage(libraries, "b", collections = true).queryFrom(series))
    }

    @Test fun ugreenAggregateAndSingleLibraryPreviewsDoNotAliasEqualVideoIds() {
        val movie = UGreenVideo(7, "", "", 0, 0.0, 1, 0, "", "", 21, 0, null, null)
        val series = movie.copy(libraryId = 22, type = 2)
        val items = listOf(movie, series)
        assertEquals(items, ugreenBrowseItems(items, MediaBrowsePage(categories, category = "all")))
        assertEquals(listOf(movie), ugreenBrowseItems(items, MediaBrowsePage(categories, category = "movie")))
        assertEquals(listOf(series), ugreenBrowseItems(items, MediaBrowsePage(categories, category = "series")))
        assertEquals(listOf(movie), ugreenBrowseItems(items, MediaBrowsePage(libraries, "21")))
        assertTrue(ugreenBrowseItems(items, MediaBrowsePage(libraries, "23")).isEmpty())
    }
}
