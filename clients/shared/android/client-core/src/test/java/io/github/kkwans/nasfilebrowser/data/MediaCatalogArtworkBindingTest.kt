package io.github.kkwans.nasfilebrowser.data

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class MediaCatalogArtworkBindingTest {
    private val scope = MediaSessionScope(MediaAccountScope("profile", 1, "account", 1), "owner", 1)

    @Test
    fun episodeCardBindsInheritedArtworkToItsActualSeriesRoute() {
        val card = parseCatalogCard(card(seriesArtwork = true), scope, "device")

        assertEquals("item_series", card.backdrop?.ref?.itemId)
        assertEquals("item_episode", card.ref.itemId)
        assertEquals("backdrop", card.backdrop?.role)
    }

    @Test
    fun artworkFromAnotherLibraryIsRejected() {
        val row = card(seriesArtwork = true)
        row.getJSONObject("backdrop").put(
            "endpoint",
            "/api/media-library/v1/libraries/lib_other/items/item_series/artwork/tmdb_backdrop_4",
        )

        assertThrows(IllegalArgumentException::class.java) {
            parseCatalogCard(row, scope, "device")
        }
    }

    private fun card(seriesArtwork: Boolean): JSONObject = JSONObject()
        .put("ref", JSONObject().put("libraryId", "lib_test").put("itemId", "item_episode"))
        .put("revision", 3)
        .put("structureKind", "episode")
        .put("contentCategories", JSONArray())
        .put("matchState", "provider_confirmed")
        .put("title", "第一集")
        .put("displayMode", "landscape")
        .put("availability", "available")
        .put("metadataState", "available")
        .put("firstAddedAt", 1)
        .put("canActions", JSONObject().put("resume", true))
        .put("actionReasons", JSONObject())
        .apply {
            if (seriesArtwork) put(
                "backdrop",
                JSONObject()
                    .put("assetId", "tmdb_backdrop_4")
                    .put(
                        "endpoint",
                        "/api/media-library/v1/libraries/lib_test/items/item_series/artwork/tmdb_backdrop_4",
                    )
                    .put("revision", 4)
                    .put("role", "backdrop"),
            )
        }
}
