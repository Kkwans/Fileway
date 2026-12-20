package io.github.kkwans.nasfilebrowser.core

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ActiveConnectionsTest {
    @Test fun omittedOrMalformedDataCannotEstablishInactivity() {
        for (status in listOf("{}", """{"connections":null}""", """{"connections":{}}""",
            """{"connections":[{"mode":"direct"},null]}""")) {
            assertNull(parseActiveConnections(JSONObject(status)))
        }
        assertEquals(ActiveConnections(0, 0, 0, 0), parseActiveConnections(JSONObject("""{"connections":[]}""")))
    }

    @Test fun countsAllModesWithoutTrackingPeerIdentityOrByteCounters() {
        val status = JSONObject(
            """{"connections":[
                {"mode":"direct","rxBytes":100},{"mode":"peer-relay"},{"mode":"direct"},
                {"mode":"derp"},{"mode":"unknown"},{"mode":"future"},{}
            ]}"""
        )
        val counts = parseActiveConnections(status)
        assertEquals(ActiveConnections(2, 1, 1, 3), counts)
        status.getJSONArray("connections").getJSONObject(0).put("rxBytes", 200)
        assertEquals(counts, parseActiveConnections(status))
    }
}
