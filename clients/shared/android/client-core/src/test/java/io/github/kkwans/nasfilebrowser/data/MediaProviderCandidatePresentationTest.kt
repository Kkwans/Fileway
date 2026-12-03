package io.github.kkwans.nasfilebrowser.data

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test

class MediaProviderCandidatePresentationTest {
    private val scope = MediaSessionScope(MediaAccountScope("profile", 1, "account", 1), "owner", 1)
    private val ref = MediaCatalogRef(scope, "lib_test", "item_test", "device")
    private val item = MediaProviderIdentification(ref, "Work", MediaItemKind.SERIES, MediaCatalogMatchState.UNMATCHED,
        3, 4, emptyList(), null, null)

    private fun row() = JSONObject().put("provider", "tmdb").put("kind", "series").put("externalId", "42")
        .put("title", "Work").put("year", 2021).put("evidence", JSONArray())

    private fun page(candidate: JSONObject) = JSONObject()
        .put("ref", JSONObject().put("libraryId", "lib_test").put("itemId", "item_test"))
        .put("itemRevision", 3).put("structureRevision", 4).put("candidateSetId", "mcs_test")
        .put("page", 1).put("hasMore", false).put("items", JSONArray().put(candidate))

    @Test fun acceptsLegacyAndTicketBoundPresentation() {
        val legacy = parseProviderCandidates(page(row()), item, MediaProviderMatchKind.SERIES, 1, null).items.single()
        assertNull(legacy.posterEndpoint)
        assertEquals(emptyList<String>(), legacy.cast)
        val endpoint = "/api/media-library/v1/libraries/lib_test/items/item_test/match-candidates/mcs_test/series/42/poster"
        val candidate = row().put("posterEndpoint", endpoint).put("cast", JSONArray(listOf("演员甲", "演员乙")))
            .put("season", JSONObject().put("number", 2).put("title", "第二季").put("year", 2023))
        val result = parseProviderCandidates(page(candidate), item, MediaProviderMatchKind.SERIES, 1, null).items.single()
        assertEquals(endpoint, result.posterEndpoint)
        assertEquals(listOf("演员甲", "演员乙"), result.cast)
        assertEquals(2021, result.year)
        assertEquals(2, result.season?.number)
        assertEquals(2023, result.season?.year)
    }

    @Test fun rejectsUnboundPosterAndUnboundedProjection() {
        for (endpoint in listOf("https://example.org/poster.jpg",
            "/api/media-library/v1/libraries/lib_test/items/item_test/match-candidates/mcs_other/series/42/poster",
            "/api/media-library/v1/libraries/lib_test/items/item_other/match-candidates/mcs_test/series/42/poster")) {
            assertThrows(IllegalArgumentException::class.java) {
                parseProviderCandidates(page(row().put("posterEndpoint", endpoint)), item, MediaProviderMatchKind.SERIES, 1, null)
            }
        }
        assertThrows(IllegalArgumentException::class.java) {
            parseProviderCandidates(page(row().put("cast", JSONArray(listOf("a", "b", "c", "d")))), item, MediaProviderMatchKind.SERIES, 1, null)
        }
        assertThrows(IllegalArgumentException::class.java) {
            parseProviderCandidates(page(row().put("season", JSONObject().put("number", 1000))), item, MediaProviderMatchKind.SERIES, 1, null)
        }
    }
}
