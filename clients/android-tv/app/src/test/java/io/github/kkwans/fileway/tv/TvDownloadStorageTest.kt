package io.github.kkwans.fileway.tv

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class TvDownloadStorageTest {
    @Test fun downloadSegmentsCannotEscapeTheirDirectory() {
        val value = TvDownloadStorage.segment("../剧集\\第一季")
        assertFalse(value.contains('/'))
        assertFalse(value.contains('\\'))
        assertEquals(".._剧集_第一季", value)
    }

    @Test fun blankAndControlNamesReceiveSafeFallback() {
        assertEquals("影视下载", TvDownloadStorage.segment(" \n\t "))
        assertEquals("a_b", TvDownloadStorage.segment("a\u0000b"))
        assertEquals("影视下载", TvDownloadStorage.segment(".."))
        assertEquals("影视下载", TvDownloadStorage.segment("."))
    }
}
