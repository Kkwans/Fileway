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

    @Test fun parsesCustomAndOfficialRelayMetadataOnPeers() {
        val status = JSONObject(
            """{"connections":[
                {"ip":"100.64.0.10","mode":"derp","relayCode":"myderp","relayName":"北京自建","relayRegionId":901,"relayCustom":true,"rxBytes":512,"txBytes":128},
                {"ip":"100.64.0.20","mode":"derp","relayCode":"hkg","relayName":"Hong Kong","relayRegionId":20,"relayCustom":false}
            ]}"""
        )
        val counts = parseActiveConnections(status)
        val custom = counts?.peers?.firstOrNull { it.ip == "100.64.0.10" }
        assertEquals("myderp", custom?.relayCode)
        assertEquals("北京自建", custom?.relayName)
        assertEquals(901, custom?.relayRegionId)
        assertEquals(true, custom?.relayCustom)
        val official = counts?.peers?.firstOrNull { it.ip == "100.64.0.20" }
        assertEquals("hkg", official?.relayCode)
        assertEquals("Hong Kong", official?.relayName)
        assertEquals(20, official?.relayRegionId)
        assertEquals(false, official?.relayCustom)
    }
}
