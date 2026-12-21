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

    @Test fun countsAllModesAndTotalsAndMatchesExactPeerIp() {
        val status = JSONObject(
            """{"connections":[
                {"ip":"100.64.0.10","mode":"direct","rxBytes":100,"txBytes":25},{"mode":"peer-relay","rxBytes":40},
                {"mode":"direct"},{"ip":"100.64.0.20","mode":"derp","txBytes":15},{"mode":"unknown"},{"mode":"future"},{}
            ]}"""
        )
        val counts = parseActiveConnections(status)
        assertEquals(2, counts?.direct)
        assertEquals(1, counts?.derp)
        assertEquals(1, counts?.peerRelay)
        assertEquals(3, counts?.unknown)
        assertEquals(140L, counts?.totalRxBytes)
        assertEquals(40L, counts?.totalTxBytes)
        assertEquals("direct", counts?.modeForHost("100.64.0.10"))
        assertEquals("derp", counts?.modeForHost("100.64.0.20"))
        assertNull(counts?.modeForHost("100.64.0.99"))
        assertNull(counts?.modeForHost(null))
    }
}
