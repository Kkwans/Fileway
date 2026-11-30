package io.github.kkwans.nasfilebrowser.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MediaCatalogFilterTest {
    @Test fun facetsAreAppliedWithoutLosingCatalogQuery() {
        val filter = MediaCatalogFacetFilter(genre = "剧情", country = "CN", yearFrom = 2020, yearTo = 2022)
        val query = filter.apply(MediaCatalogQuery(
            libraryId = "library",
            structureKind = MediaCatalogFilterKind.MOVIE,
            sort = MediaCatalogSort.NEWEST,
            limit = 24
        ))
        assertEquals("library", query.libraryId)
        assertEquals(MediaCatalogFilterKind.MOVIE, query.structureKind)
        assertEquals(MediaCatalogSort.NEWEST, query.sort)
        assertEquals("剧情", query.genre)
        assertEquals("CN", query.country)
        assertEquals(2020, query.yearFrom)
        assertEquals(2022, query.yearTo)
        assertTrue(filter.active)
    }

    @Test fun emptyFacetsLeaveTheQueryUnchanged() {
        val original = MediaCatalogQuery(query = "film", limit = 24)
        val filtered = MediaCatalogFacetFilter().apply(original)
        assertEquals(original, filtered)
        assertFalse(MediaCatalogFacetFilter().active)
    }

    @Test fun commonCountryPresetsUseServerCountryCodes() {
        assertEquals("CN", MediaCatalogFilterPresets.countries.first { it.label == "中国大陆" }.value)
        assertEquals("US", MediaCatalogFilterPresets.countries.first { it.label == "美国" }.value)
        assertTrue(MediaCatalogFilterPresets.genres.any { it.value == "剧情" })
    }
}
