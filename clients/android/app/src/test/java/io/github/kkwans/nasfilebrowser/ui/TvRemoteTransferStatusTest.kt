package io.github.kkwans.nasfilebrowser.ui

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Test

class TvRemoteTransferStatusTest {
    @Test fun zeroSpeedAndUnknownStatesNeverImplyCompletion() {
        val cache = JSONObject()
        assertEquals("", tvRemoteTransferStatus(cache))
        cache.put("bytesPerSecond", 0)
        for (state in listOf(null, "UNKNOWN", "FUTURE_STATE")) {
            assertEquals("0 KB/s", tvRemoteTransferStatus(cache.put("ahead", state)))
        }
        for ((state, label) in mapOf(
            "FOREGROUND" to "前台读取中",
            "WAITING_FOR_SPACE" to "等待可回收空间",
            "BUFFERED_TO_END" to "后续已缓冲",
        )) {
            assertEquals("0 KB/s  ·  $label", tvRemoteTransferStatus(cache.put("ahead", state)))
            assertEquals("0 KB/s", tvRemoteTransferStatus(cache, atPlaybackPosition = false))
        }
    }

    @Test fun maintenanceAndErrorsOverrideAStaleBufferState() {
        val cache = JSONObject().put("ahead", "BUFFERED_TO_END").put("prefetchPaused", true)
        assertEquals("预缓冲已暂停", tvRemoteTransferStatus(cache))
        assertEquals("正在清理 TV 缓存", tvRemoteTransferStatus(cache.put("clearing", true)))
        assertEquals("", tvRemoteTransferStatus(cache.put("error", "清理失败")))
    }
}
