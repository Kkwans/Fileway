package io.github.kkwans.nasfilebrowser.ui

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class TvRemoteRewindTest {
    @Test fun legacyCacheNeverWritesThePermanentKey() {
        val cache = JSONObject().put("rewindMinutes", 2)
        for (flag in listOf(null, JSONObject.NULL, "true", 1)) {
            val retention = requireNotNull(TvRemoteRewind.from(cache.put("rewindForever", flag)))
            assertNull(retention.forever)
            assertEquals(2, retention.selectedMinutes)
            assertTrue(runCatching { retention.payload(null) }.isFailure)
            assertEquals("cacheRewindMinutes", retention.payload(5).getString("key"))
        }
    }

    @Test fun permanentAndFiniteAreMutuallyExclusiveEvenWhenMinutesStayTheSame() {
        val cache = JSONObject().put("rewindMinutes", 2).put("rewindForever", false).put("exitMinutes", 60)
        val finite = requireNotNull(TvRemoteRewind.from(cache))
        val enable = finite.payload(null)
        assertEquals("cacheRewindForever", enable.getString("key"))
        assertEquals(true, enable.get("value"))
        val permanent = requireNotNull(TvRemoteRewind.from(cache.put("rewindForever", true)))
        assertNull(permanent.selectedMinutes)
        assertEquals(2, permanent.minutes)
        for (minutes in listOf(0, 1, 2, 5, 10, 17, 30)) {
            val request = permanent.payload(minutes)
            assertEquals("cacheRewindMinutes", request.getString("key"))
            assertEquals(minutes, request.get("value"))
            assertEquals(2, request.length())
        }
        assertTrue(runCatching { permanent.payload(-1) }.isFailure)
        assertTrue(runCatching { permanent.payload(31) }.isFailure)
    }

    @Test fun missingOrInvalidMinutesDoNotInventASelection() {
        val cache = JSONObject().put("rewindForever", true)
        assertNull(TvRemoteRewind.from(cache))
        for (value in listOf(-1, 31, 1.25, "2", JSONObject.NULL, 4_294_967_298L)) {
            assertNull(TvRemoteRewind.from(cache.put("rewindMinutes", value)))
        }
    }
}
