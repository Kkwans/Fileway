package io.github.kkwans.nasfilebrowser.data

import org.json.JSONException
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RecentAccessTest {
    @Test fun missingIdReportsFriendlyChineseErrorWithoutNoValueForId() {
        val row = JSONObject()
            .put("path", "/movies")
            .put("name", "movies")
            .put("isDir", true)
            .put("accessedAt", 1700000000L)
        val failure = runCatching { parseRecentAccessEntry(row) }.exceptionOrNull()
        assertTrue(failure is IllegalStateException)
        assertEquals("最近访问缺少记录标识", failure?.message)
        assertFalse(failure?.message.orEmpty().contains("No value for"))
    }

    @Test fun recentAccessFailureHidesRawAsciiExceptions() {
        val msg = recentAccessFailure(JSONException("No value for id"), recording = false)
        assertEquals("最近访问读取失败，请重试", msg)
        val recMsg = recentAccessFailure(java.io.IOException("Connection reset"), recording = true)
        assertEquals("该次访问未同步。最近访问记录失败，请稍后重试", recMsg)
    }

    @Test fun validEntryParsesNormally() {
        val row = JSONObject()
            .put("id", "rec-1")
            .put("path", "/movies/sample.mp4")
            .put("name", "sample.mp4")
            .put("isDir", false)
            .put("accessedAt", 1700000000L)
        val entry = parseRecentAccessEntry(row)
        assertEquals("rec-1", entry.id)
        assertEquals("sample.mp4", entry.name)
        assertTrue(entry.openable)
    }
}
