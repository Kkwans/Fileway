package io.github.kkwans.nasfilebrowser.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class TvRemoteNowPlayingTitleTest {
    @Test fun reservesSeasonAndEpisodeBeforeEllipsizingTheName() {
        val parts = requireNotNull(tvEpisodeTitle("UI 样本 - 午夜列车 - 第十二季 第十八集 - 沿海铁路与冬日群山 - The Long Journey Home 2160p HDR10+ [中文字幕].mp4"))
        assertEquals("UI 样本 - 午夜列车", parts.title)
        assertEquals("第十二季 第十八集", parts.markerFor(40, 1) { it.length })
        assertEquals("S12E18", parts.markerFor(6, 1) { it.length })
        assertEquals("E18", parts.markerFor(5, 1) { it.length })
    }

    @Test fun supportsExplicitMarkersWithoutGuessingAMissingSeason() {
        assertEquals("S00E09", tvEpisodeTitle("Series.s00e09.1080p.mkv")?.compact)
        assertEquals("S2E103", tvEpisodeTitle("Show - Season 2 Episode 103 - 2160p")?.compact)
        assertEquals("S10E20", tvEpisodeTitle("列车 第十季 第二十集")?.compact)
        assertEquals("E99", tvEpisodeTitle("第九十九話 列車")?.compact)
        assertEquals("E0", tvEpisodeTitle("列车 第〇集")?.compact)
        assertEquals("E07", tvEpisodeTitle("Show Episode 07")?.compact)
    }

    @Test fun rejectsAmbiguousFilesAndUnmarkedNumbers() {
        for (name in listOf("1917.2019.2160p.10bit.8000kbps.mkv", "列车 第三季 18.mp4",
            "Show S01E03-E04", "列车 第七集至第八集", "Show S01E01 S02E02",
            "Movie.S02E2024", "Show Episode 1080p", "列车 第一百零一集")) {
            assertNull(name, tvEpisodeTitle(name))
        }
    }
}
