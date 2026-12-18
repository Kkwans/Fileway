package io.github.kkwans.fileway.tv

import io.github.kkwans.fileway.tv.medialibrary.tvEraseCharacter
import io.github.kkwans.fileway.tv.medialibrary.tvSearchTokens
import io.github.kkwans.nasfilebrowser.app.ResourceRef
import org.junit.Assert.assertEquals
import org.junit.Test

class TvDirectoryPolicyTest {
    private val movie = ResourceRef("/B.mkv", "/B.mkv", "B.mkv", false, "", 300, "2026-05-10T10:00:00+08:00")
    private val folder = ResourceRef("/目录", "/%E7%9B%AE%E5%BD%95", "目录", true, "", 0)
    private val second = ResourceRef("/a.mp4", "/a.mp4", "a.mp4", false, "", 80, "2026-05-10T07:00:00Z")

    @Test fun defaultKeepsExistingFolderFirstNameOrder() {
        val source = listOf(movie, folder, second)
        assertEquals(listOf(folder, second, movie), orderedTvDirectory(source, TvDirectoryOrder.DEFAULT))
    }

    @Test fun actualSizeTimeAndCaseInsensitiveNamesKeepDirectoryFirst() {
        val visible = listOf(movie, folder, second)
        fun ordered(order: TvDirectoryOrder) = orderedTvDirectory(visible, order)
        assertEquals(listOf(folder, second, movie), ordered(TvDirectoryOrder.ASC))
        assertEquals(listOf(folder, movie, second), ordered(TvDirectoryOrder.DESC))
        assertEquals(listOf(folder, movie, second), ordered(TvDirectoryOrder.SIZE))
        assertEquals(listOf(folder, second, movie), ordered(TvDirectoryOrder.MODIFIED))
    }

    @Test fun searchableRomanizationRetainsInitialsAndMixedDigits() {
        assertEquals(listOf("dianying4k", "dy4"), tvSearchTokens("Dian Ying-4K"))
        assertEquals("片名", tvEraseCharacter("片名🎬"))
        assertEquals("", tvEraseCharacter(""))
    }
}
