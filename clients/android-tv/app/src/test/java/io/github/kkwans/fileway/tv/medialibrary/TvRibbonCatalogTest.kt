package io.github.kkwans.fileway.tv.medialibrary

import io.github.kkwans.nasfilebrowser.data.*
import org.junit.Assert.*
import org.junit.Test

class TvRibbonCatalogTest {
    @Test fun serverVisibilityRevokesPreviousCardsButTransportFailureDoesNot() {
        val before = setOf("one", "two")
        assertTrue(tvLibraryAccessChanged(before, before, MediaCatalogHomeState.RESTRICTED))
        assertTrue(tvLibraryAccessChanged(before, emptySet(), MediaCatalogHomeState.NO_LIBRARIES))
        assertTrue(tvLibraryAccessChanged(before, setOf("two"), MediaCatalogHomeState.READY))
        assertFalse(tvLibraryAccessChanged(before, before, MediaCatalogHomeState.PARTIAL))
        assertFalse(tvLibraryAccessChanged(before, emptySet(), MediaCatalogHomeState.SERVICE_UNAVAILABLE))
        assertFalse(tvHasCatalogContent(MediaCatalogHomeState.RESTRICTED))
    }

    @Test fun resumeLabelsKeepTheWorkNameEvenWithPunctuation() {
        assertEquals("城市 · 秋" to "第 7 集", tvContinueLabels("城市 · 秋 · 第 7 集 · 旧站", "旧站", MediaItemKind.EPISODE))
        assertEquals("城市 · 秋" to null, tvContinueLabels("城市 · 秋", "城市 · 秋", MediaItemKind.MOVIE))
        assertEquals("旧站" to null, tvContinueLabels("旧站", "旧站", MediaItemKind.EPISODE))
    }

    @Test fun documentaryDoesNotChangeStoredCountryOrYearFilter() {
        val original = MediaCatalogFacetFilter("爱情", "CN", 2022, 2026)
        val query = tvLibraryQuery("documentary", original, MediaCatalogSort.NEWEST)
        assertEquals("纪录片", query.genre)
        assertEquals("CN", query.country)
        assertEquals(2026, query.yearTo)
        assertEquals("爱情", original.genre)
        assertNull(query.structureKind)
        assertEquals(MediaCatalogMatchFilter.UNMATCHED,
            tvLibraryQuery("unmatched", MediaCatalogFacetFilter(), MediaCatalogSort.NEWEST).matchState)
    }

    @Test fun unavailableSortsAndCountriesAreNeverInvented() {
        assertEquals(listOf("NEWEST"), tvSortOptions(null).map { it.id })
        val caps = MediaCatalogQueryCapabilities(setOf(MediaCatalogSort.TITLE), emptySet(), emptySet(), false, false)
        assertEquals(listOf("NEWEST", "TITLE"), tvSortOptions(caps).map { it.id })
        assertNull(tvCountryLabel(emptyList()))
        assertEquals("中国大陆 · 日本", tvCountryLabel(listOf("CN", "JP", "CN")))
    }
}
