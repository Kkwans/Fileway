package io.github.kkwans.fileway.tv

import io.github.kkwans.nasfilebrowser.data.MediaCredit
import io.github.kkwans.nasfilebrowser.player.SubtitleReadProgress
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class TvPlayerAppearanceTest {
    @Test fun subtitleReadProgressOnlyDescribesAFileOfKnownLength() {
        assertEquals(0, SubtitleReadProgress(0, 100).readPercent())
        assertEquals(65, SubtitleReadProgress(131, 200).readPercent())
        assertNull(SubtitleReadProgress(500).readPercent())
        assertNull(SubtitleReadProgress(0, 0).readPercent())
        assertNull(SubtitleReadProgress(100, 100, "正在建立 SUP 字幕索引").readPercent())
    }

    @Test fun quickMenuMeasuresTheRenderedTrackAndKeepsItsFileAndOriginOnOneLine() {
        val row = TvPlayerRow.Choice("sup", "中英双语", supporting = "Film.2025.\r\nzh-en.sup",
            value = "同目录 · PGS", action = {})
        assertEquals(TvQuickLine("中英双语", "Film.2025. zh-en.sup · 同目录 · PGS"), row.quickLine())
        assertEquals(TvQuickLine("关闭字幕"), TvPlayerRow.Choice("off", "关闭字幕", action = {}).quickLine())
        val longName = "导演剪辑版".repeat(60)
        assertEquals(longName, row.copy(title = longName).quickLine().title)
    }

    @Test fun selectedTrackTakesPrecedenceOverCachedCatalogDimensions() {
        assertEquals("1080P", tvSourceQuality(1920, 1080, "4K", "SDR"))
        assertEquals("4K HDR", tvSourceQuality(3840, 1608, "1080P", "HDR（PQ）"))
        assertEquals("4K HDR", tvSourceQuality(4096, 2160, null, "HDR（HLG）"))
        assertEquals("4K DV", tvSourceQuality(3840, 2160, null, "杜比视界"))
        assertEquals("720P", tvSourceQuality(720, 1280, null, "未知"))
    }

    @Test fun absentTrackUsesOnlyRecognizedCatalogEvidence() {
        assertEquals("4K HDR", tvSourceQuality(0, 0, " 2160p ", "pq"))
        assertEquals("1080P", tvSourceQuality(0, 0, "1920 × 1080", "unknown"))
        assertEquals("720P", tvSourceQuality(0, 0, "1280x720", null))
        assertNull(tvSourceQuality(0, 0, "Movie.4K.HDR.mkv", null))
        assertNull(tvSourceQuality(0, 0, "0x0", "null"))
        assertNull(tvSourceQuality(0, 0, null, "SDR"))
    }

    @Test fun noTransferAndSmallTransfersHaveDistinctLabels() {
        assertEquals("0 KB/s", tvSpeed(0))
        assertEquals("512 B/s", tvSpeed(512))
        assertEquals("512 KB/s", tvSpeed(524_288))
        assertEquals("1.5 MB/s", tvSpeed(1_572_864))
        assertEquals("1.0 GB/s", tvSpeed(1_073_741_824))
    }

    @Test fun creditsUseSuppliedRolesWithoutDuplicatingCharacterPrefixes() {
        fun credit(kind: String, role: String = "") = MediaCredit("1", "1", "姓名", kind, role, emptyList(), 1)
        assertEquals("导演", tvCreditRole(credit("director")))
        assertEquals("编剧", tvCreditRole(credit("writer")))
        assertEquals("演员", tvCreditRole(credit("actor")))
        assertEquals("饰 林遥", tvCreditRole(credit("actor", "林遥")))
        assertEquals("饰 林遥", tvCreditRole(credit("actor", "饰 林遥")))
    }
}
