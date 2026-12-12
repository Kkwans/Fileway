package io.github.kkwans.nasfilebrowser.data

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class MediaScanModeTest {
    @Test
    fun scanModeParsesAndDefaultsToFullCover() {
        val row = scanResponse()
        assertEquals(MediaScanMode.INCREMENTAL, parseMediaScan(row.put("mode", "incremental")).mode)
        assertEquals(MediaScanMode.FULL_FILL, parseMediaScan(row.put("mode", "full_fill")).mode)
        assertEquals(MediaScanMode.FULL_COVER, parseMediaScan(row.put("mode", "full_cover")).mode)
        assertEquals(MediaScanMode.FULL_COVER, parseMediaScan(row.apply { remove("mode") }).mode)
    }

    @Test
    fun scanResponseCanReportRunningMetadataAfterFilesComplete() {
        val row = scanResponse().put("status", "completed").put("phase", "ready")
        assertNull(parseMediaScan(row).pipeline)
        val pipeline = JSONObject().put("resultRevision", "1:3:completed:ready")
        row.put("pipeline", pipeline)
        assertEquals(MediaScanPipeline("1:3:completed:ready", null), parseMediaScan(row).pipeline)
        pipeline.put("metadata", JSONObject().put("status", "running").put("generation", 2)
            .put("matched", 4).put("review", 1).put("skipped", 3).put("failed", 0).put("pending", 2))
        assertEquals(MediaScanStatus.COMPLETED, parseMediaScan(row).status)
        assertEquals(MediaMetadataJob(MediaScanStatus.RUNNING, 2, null, 4, 1, 3, 0, 2), parseMediaScan(row).pipeline?.metadata)
    }

    private fun scanResponse() = JSONObject()
        .put("id", "scan_1").put("libraryId", "lib_1").put("status", "queued")
        .put("generation", 1).put("attempt", 0).put("rulesRevision", 19)
        .put("phase", "enumerate").put("processed", 0).put("createdAt", 1).put("updatedAt", 1)
}
