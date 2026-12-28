package io.github.kkwans.fileway.tv

import io.github.kkwans.fileway.tv.medialibrary.TvMediaFocusTarget
import io.github.kkwans.fileway.tv.medialibrary.TvMediaNavigation
import io.github.kkwans.fileway.tv.medialibrary.TvMediaPage
import io.github.kkwans.fileway.tv.medialibrary.resolveTvRibbonHomeFocus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class TvShellStateTest {
    @Test fun coldHomeOffersContentOnceAndRespectsUserMovement() {
        val shell = TvShellState()
        assertEquals(TvDestination.HOME, shell.mediaDestination)
        shell.onRibbonFocus(TvDestination.HOME)
        shell.firstContentReady()
        assertFalse(shell.ribbonFocused)
        shell.focusRibbon()
        shell.firstContentReady()
        assertTrue(shell.ribbonFocused)

        shell.reset()
        shell.onRibbonFocus(TvDestination.LIBRARY)
        shell.onRibbonFocus(TvDestination.HOME)
        shell.firstContentReady()
        assertTrue(shell.ribbonFocused)
        assertEquals(TvDestination.HOME, shell.selected)
    }

    @Test fun remoteSameRouteAndFileSearchReenterTheirOwnBody() {
        val shell = TvShellState()
        shell.showFiles(TvRoute.FILES)
        val firstEntry = shell.enterRevision
        shell.focusRibbon()
        shell.showFiles(TvRoute.FILES)
        assertTrue(shell.enterRevision > firstEntry)
        assertFalse(shell.ribbonFocused)
        shell.showMedia(TvDestination.SEARCH)
        assertEquals(TvDestination.SEARCH, shell.mediaDestination)
        shell.showSearch()
        assertEquals(TvDestination.SEARCH, shell.selected)
        assertNull(shell.mediaDestination)
        shell.showFiles(TvRoute.SETTINGS)
        shell.reset()
        assertEquals(1L, shell.sessionRevision)
        assertEquals(0L, shell.enterRevision)
        assertEquals(TvDestination.HOME, shell.mediaDestination)
        assertTrue(shell.ribbonFocused)
    }

    @Test fun transientAndroidFocusCannotCancelADirectBodyRequest() {
        val shell = TvShellState()
        shell.showFiles(TvRoute.FILES)
        shell.onRibbonFocus(TvDestination.HOME)
        assertFalse(shell.ribbonFocused)
        shell.onBodyFocus()
        shell.onRibbonFocus(TvDestination.FILES)
        assertTrue(shell.ribbonFocused)
        shell.showFiles(TvRoute.IMAGES)
        shell.onRibbonFocus(TvDestination.LIBRARY, manual = true)
        assertTrue(shell.ribbonFocused)
    }

    @Test fun nestedDirectoryReplacesTheOldAnchorButNeverStealsTheTab() {
        val shell = TvShellState()
        shell.showFiles(TvRoute.FILES)
        shell.onBodyFocus()
        val root = shell.enterRevision
        shell.onDirectoryChanged()
        shell.onRibbonFocus(TvDestination.FILES)
        assertFalse(shell.ribbonFocused)
        assertEquals(root + 1, shell.enterRevision)
        shell.focusRibbon()
        shell.onDirectoryChanged()
        assertTrue(shell.ribbonFocused)
        assertEquals(root + 1, shell.enterRevision)
    }

    @Test fun legacyRoutesRemainDistinctWithoutAddingRibbonItems() {
        assertEquals(listOf("影视", "片库", "文件", "图片", "收藏", "搜索", "历史记录", "设置"),
            TvDestination.entries.map { it.title })
        assertEquals(TvDestination.FILES, TvRoute.HOME.ribbonDestination())
        assertEquals(TvDestination.FILES, TvRoute.VIDEO.ribbonDestination())
        assertEquals(TvDestination.HISTORY, TvRoute.RECENT_ACCESS.ribbonDestination())
        assertNull(TvRoute.DOWNLOADS.ribbonDestination())
        assertNull(TvRoute.MUSIC.ribbonDestination())
    }

    @Test fun repeatedEntriesPreserveTheirOwnOriginAndInvalidateOlderFocusTickets() {
        val navigation = TvMediaNavigation()
        val home = navigation.current
        navigation.push(TvMediaPage.Collections)
        val first = navigation.current
        first.focus = TvMediaFocusTarget("library/item", "poster")
        val ticket = navigation.inputRevision
        navigation.push(TvMediaPage.Collections)
        assertNotEquals(first.id, navigation.current.id)
        assertNull(navigation.current.focus)
        assertTrue(navigation.pop())
        assertSame(first, navigation.current)
        assertEquals("library/item", navigation.current.focus?.id)
        assertTrue(navigation.inputRevision > ticket)
        assertTrue(navigation.pop())
        assertSame(home, navigation.current)
        assertFalse(navigation.pop())
    }

    @Test fun ribbonPrefersActualContinueItemsAndHasNoFictitiousEmptyTarget() {
        assertEquals(TvMediaFocusTarget("poster", "band:recent"),
            resolveTvRibbonHomeFocus(listOf("resume"), listOf("hero"), listOf("poster")))
        assertEquals(TvMediaFocusTarget("resume", "continue"),
            resolveTvRibbonHomeFocus(listOf("resume"), listOf("hero"), emptyList()))
        assertEquals(TvMediaFocusTarget("hero", "hero"),
            resolveTvRibbonHomeFocus(emptyList(), listOf("hero"), emptyList()))
        assertNull(resolveTvRibbonHomeFocus(emptyList(), emptyList(), emptyList()))
    }
}
