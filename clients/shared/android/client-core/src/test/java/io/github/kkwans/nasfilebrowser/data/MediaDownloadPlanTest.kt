package io.github.kkwans.nasfilebrowser.data

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Test

class MediaDownloadPlanTest {
    @Test fun parsesServerPlanWithoutLosingSourceIdentity() {
        val row = JSONObject().put("workId", "series")
            .put("items", org.json.JSONArray().put(JSONObject()
                .put("itemId", "episode")
                .put("editionId", "edition")
                .put("variantId", "variant")
                .put("bindingId", "binding")
                .put("sourceFileId", "source")
                .put("editionName", "Original")
                .put("isDefault", true)
                .put("displayName", "Episode.mkv")
                .put("contentType", "video/x-matroska")
                .put("size", 100)
                .put("modified", "2026-01-01T00:00:00Z")
                .put("identity", "v1:100:1767225600000000000")
                .put("fileRevision", 2)
                .put("identityEpoch", 3)
                .put("mappingRevision", 4)
                .put("weakIdentity", false)
                .put("seasonId", "season")
                .put("seasonNumber", 1)
                .put("episodeNumber", 2)))
        val plan = parseMediaDownloadPlan(row, "series")
        assertEquals("series", plan.workId)
        assertEquals(1, plan.items.size)
        assertEquals("v1:100:1767225600000000000", plan.items.single().identity)
        assertEquals(2L, plan.items.single().episodeNumber)
    }
}
