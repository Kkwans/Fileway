package io.github.kkwans.nasfilebrowser.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class FilewayPhoneTabIndicatorTest {
    @Test fun unequalWidthsStayContinuousAcrossMidpointReversalAndCancellation() {
        val centers = mapOf(0 to 24f, 1 to 104f, 2 to 184.5f)
        fun x(current: Int, offset: Float) =
            phoneTabIndicatorCenter(current + offset, 3, listOf(0, 1, 2), centers)

        assertEquals(44f, x(0, .25f), .001f)
        assertEquals(x(0, .5f), x(1, -.5f), .001f)
        assertEquals(84f, x(1, -.25f), .001f)
        assertEquals(44f, x(0, .25f), .001f)
        assertEquals(24f, x(0, 0f), .001f)
        assertEquals(144.25f, x(1, .5f), .001f)
    }

    @Test fun rtlUsesPhysicalPositionsEvenWhenPagesSkipThroughOverflow() {
        val centers = mapOf(0 to 200f, 1 to 150f, 3 to 84f, PhoneTabOverflowIndex to 24f)
        val widths = List(4) { 60 }
        val visible = phoneTabIndices(widths, 168, 48, selected = 0, pinned = 3)
        assertEquals(listOf(0, 3), visible)
        fun x(position: Float) = phoneTabIndicatorCenter(position, widths.size, visible, centers)

        // Page 1's old center is stale. Both hidden pages share the More button until settling.
        assertEquals(112f, x(.5f), .001f)
        assertEquals(24f, x(1.5f), .001f)
        assertEquals(54f, x(2.5f), .001f)
        assertEquals(84f, x(3f), .001f)
        val settled = phoneTabIndices(widths, 168, 48, selected = 1, pinned = 3)
        assertEquals(listOf(1, 3), settled)
        assertEquals(150f, phoneTabIndicatorCenter(1f, 4, settled, centers), .001f)
    }

    @Test fun overflowOnlyAndChangingPageCountsNeverInventAnAnchor() {
        val centers = mapOf(PhoneTabOverflowIndex to 24f)
        assertEquals(24f, phoneTabIndicatorCenter(.8f, 2, emptyList(), centers), .001f)
        assertTrue(phoneTabIndicatorCenter(0f, 0, emptyList(), centers).isNaN())
        assertTrue(phoneTabIndicatorCenter(.5f, 2, listOf(0), centers).isNaN())
        assertEquals(37f, phoneTabIndicatorCenter(3f, 1, listOf(0), mapOf(0 to 37f)), .001f)
    }
}
