package io.github.kkwans.nasfilebrowser.ui

import org.junit.Assert.assertEquals
import org.junit.Test

class SeekFeedbackFormatTest {
    @Test fun formatsExplicitChineseSeekDeltas() {
        assertEquals("原位", formatSeekDeltaChinese(0L))
        assertEquals("原位", formatSeekDeltaChinese(999L))
        assertEquals("原位", formatSeekDeltaChinese(-999L))
        assertEquals("快进 30秒", formatSeekDeltaChinese(30_000L))
        assertEquals("倒退 30秒", formatSeekDeltaChinese(-30_000L))
        assertEquals("快进 1分25秒", formatSeekDeltaChinese(85_000L))
        assertEquals("快进 2分钟", formatSeekDeltaChinese(120_000L))
        assertEquals("倒退 1小时02分05秒", formatSeekDeltaChinese(-3_725_000L))
    }
}
