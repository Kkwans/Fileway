package io.github.kkwans.nasfilebrowser.ui

import io.github.kkwans.nasfilebrowser.data.*
import org.junit.Assert.*
import org.junit.Test

class TvRemoteWorkDetailsTest {
    @Test fun requiresBothServerAndAccount() {
        fun matches(origin: String?, username: String?) =
            tvWorkSessionMatches(origin, username, "https://example.test/nas", "alice")
        assertTrue(matches("https://example.test/nas/", "alice"))
        assertFalse(matches("https://example.test/nas", "bob"))
        assertFalse(matches("https://example.test/NAS", "alice"))
        assertFalse(matches(null, "alice"))
        assertFalse(matches("https://example.test/nas", null))
    }

    @Test fun plotRespectsExplicitClear() {
        val plot = MediaMetadataField(listOf(" 情节 "), MediaMetadataSource.MANUAL, false, false, 1)
        val fields = mapOf("plot" to plot, "overview" to plot.copy(values = listOf("旧简介")))
        assertEquals("情节", fields.tvWorkPlot())
        assertEquals("旧简介", (fields - "plot").tvWorkPlot())
        assertNull((fields + ("plot" to plot.copy(explicitClear = true))).tvWorkPlot())
    }

    @Test fun ratingsKeepSourceAndMetric() {
        val score = MediaCatalogRating("douban", MediaRatingMetric.USER_AVERAGE, 8.5, 10.0, null, null, null, null)
        assertEquals(listOf("豆瓣 8.5"), tvWorkRatings(emptyList(), score))
        assertEquals(emptyList<String>(), tvWorkRatings(emptyList(), score.copy(value = 0.0)))
        assertEquals(listOf("烂番茄观众好评率 85.0%"), tvWorkRatings(emptyList(),
            score.copy(provider = "rottentomatoes", metric = MediaRatingMetric.AUDIENCE_APPROVAL)))
    }
}
