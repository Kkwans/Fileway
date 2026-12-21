package io.github.kkwans.fileway.tv

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TvDeviceInfoTest {
    @Test fun parsesFullDeviceInfoIntoStructuredSections() {
        val raw = """
            Haqu Q1 Max
            Android 14 · API 34
            ABI：arm64-v8a
            RAM：2048 MB
            可用内存：1024 MB
            低内存设备：是
            逻辑画布：960 × 540 dp
            显示 HDR 能力：HDR10, HLG
            音频扩展：已加载 FFmpeg 7.1

            视频解码器
            c2.android.avc.decoder
            c2.android.hevc.decoder
        """.trimIndent()
        val parsed = parseTvDeviceInfo(raw)
        assertEquals("设备型号" to "Haqu Q1 Max", parsed.hardware[0])
        assertEquals("系统版本" to "Android 14 · API 34", parsed.hardware[1])
        assertEquals("ABI" to "arm64-v8a", parsed.hardware[2])
        assertEquals(3, parsed.capabilities.size)
        assertEquals("显示 HDR 能力" to "HDR10, HLG", parsed.capabilities[1])
        assertEquals(listOf("c2.android.avc.decoder", "c2.android.hevc.decoder"), parsed.decoders)
    }

    @Test fun handlesEmptyAndPartialInfoGracefully() {
        val empty = parseTvDeviceInfo("")
        assertTrue(empty.hardware.isEmpty())
        assertTrue(empty.capabilities.isEmpty())
        assertTrue(empty.decoders.isEmpty())

        val partial = parseTvDeviceInfo("Generic TV\n显示 HDR 能力：未报告 HDR 类型")
        assertEquals(listOf("设备型号" to "Generic TV"), partial.hardware)
        assertEquals(listOf("显示 HDR 能力" to "未报告 HDR 类型"), partial.capabilities)
        assertTrue(partial.decoders.isEmpty())
    }
}
