package io.github.kkwans.nasfilebrowser.ui

import org.junit.Assert.*
import org.junit.Test

class FilewayPhoneTabsTest {
    @Test fun standardPhoneShowsAllFiveCategoriesBesideFilters() {
        val widths = listOf(48, 48, 48, 50, 64)
        assertEquals(widths.indices.toList(), phoneTabIndices(widths, 260, 48, 1, 4))
        assertEquals(widths.indices.toList(), phoneTabIndices(List(5) { 48 }, 280, 48, 0))
    }

    @Test fun largeTextPreservesActiveCategoryAndCollectionWithoutClippedNeighbours() {
        val widths = listOf(48, 48, 48, 65, 84)
        for (i in widths.indices) {
            val visible = phoneTabIndices(widths, 260, 48, i, 4)
            assertTrue(i in visible && 4 in visible)
            assertEquals(visible.distinct().sorted(), visible)
            assertTrue(visible.sumOf { widths[it] } + 48 <= 260)
        }
    }

    @Test fun narrowPaneStillHasAnOverflowEntryPointForLongLibraryNames() {
        assertEquals(listOf(1), phoneTabIndices(listOf(48, 500, 78), 144, 48, 1, 2))
        assertEquals(emptyList<Int>(), phoneTabIndices(listOf(80, 96), 80, 48, 0))
        assertEquals(emptyList<Int>(), phoneTabIndices(emptyList(), 100, 48, -1))
    }
}
