package io.github.kkwans.nasfilebrowser.ui.medialibrary

import io.github.kkwans.nasfilebrowser.data.*
import org.junit.Assert.*
import org.junit.Test

class PhoneMediaBrowseSelectionTest {
    @Test fun clearingFiltersPreservesLibraryAndSort() {
        val selection = PhoneMediaBrowseSelection("library", "series", MediaCatalogSort.RATING, MediaCatalogDirection.DESC,
            MediaCatalogFacetFilter("drama", "cn", 2021, 2023), MediaCatalogWatchState.IN_PROGRESS, MediaCatalogIdentificationSource.TMDB, true)
        assertEquals(PhoneMediaBrowseSelection("library", sort = MediaCatalogSort.RATING, direction = MediaCatalogDirection.DESC), selection.clearFilters())
    }

    @Test fun everyServerQueryDimensionChangesTheRestorationScope() {
        val base = PhoneMediaBrowseSelection()
        val alternatives = listOf(base.copy(libraryId = "other"), base.copy(kind = "series"), base.copy(sort = MediaCatalogSort.TITLE),
            base.copy(facets = MediaCatalogFacetFilter(yearFrom = 2021)), base.copy(watchState = MediaCatalogWatchState.UNWATCHED),
            base.copy(identificationSource = MediaCatalogIdentificationSource.NFO), base.copy(favorite = true))
        assertEquals(alternatives.size + 1, (alternatives + base).map { it.scrollKey }.distinct().size)
        val query = alternatives.last().query("真实搜索")
        assertTrue(query.favorite)
        assertEquals("真实搜索", query.query)
    }
}
