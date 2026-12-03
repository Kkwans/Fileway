package io.github.kkwans.nasfilebrowser.data

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class MediaCatalogFacetsTest {
    private val scope = MediaSessionScope(MediaAccountScope("profile", 1, "account", 7), "owner", 1)

    @Test
    fun parsesOptionalDeferredReason() {
        val row = JSONObject().put("genres", JSONArray()).put("countries", JSONArray()).put("structureKinds", JSONArray())
            .put("pageState", "deferred").put("hasMore", false).put("revision", "revision_1")
        val withoutReason = parseCatalogFacets(row, scope, "device", "/facets", null)
        assertNull(withoutReason.stateReason)
        val withReason = parseCatalogFacets(row.put("stateReason", "snapshot_capacity_exceeded"), scope, "device", "/facets", null)
        assertEquals(MediaCatalogPageState.DEFERRED, withReason.state)
        assertEquals("snapshot_capacity_exceeded", withReason.stateReason)
    }
}
