package io.github.kkwans.nasfilebrowser.core

import io.github.kkwans.nasfilebrowser.data.ConnectionMode
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class LinkQualityTierTest {
    @Test
    fun tiersAreStrictlyOrderedBestToWorst() {
        val ordered = LinkQualityTier.entries.map { it.rank }
        assertEquals(listOf(1, 2, 3, 4, 5, 6), ordered)
        assertTrue(LinkQualityTier.LOCAL_LAN.rank < LinkQualityTier.LAN_P2P.rank)
        assertTrue(LinkQualityTier.LAN_P2P.rank < LinkQualityTier.IPV6_P2P.rank)
        assertTrue(LinkQualityTier.IPV6_P2P.rank < LinkQualityTier.IPV4_P2P.rank)
        assertTrue(LinkQualityTier.IPV4_P2P.rank < LinkQualityTier.CUSTOM_DERP.rank)
        assertTrue(LinkQualityTier.CUSTOM_DERP.rank < LinkQualityTier.OFFICIAL_DERP.rank)
    }

    @Test
    fun parseActiveConnectionsCapturesDirectKind() {
        val status = JSONObject().put(
            "connections",
            JSONArray().put(
                JSONObject()
                    .put("ip", "100.64.0.10")
                    .put("mode", "direct")
                    .put("directKind", "ipv6")
                    .put("rxBytes", 1024L)
                    .put("txBytes", 512L),
            ),
        )
        val parsed = parseActiveConnections(status)
        assertEquals("ipv6", parsed?.peers?.firstOrNull()?.directKind)

        val net = NetworkState(state = "Running", activeConnections = parsed)
        assertEquals("IPv6 直连", net.shortChannelTag)
        assertEquals(LinkQualityTier.IPV6_P2P, resolveLinkQualityTier(true, ConnectionMode.TAILNET, net))
    }

    @Test
    fun peerQualityTierMapsAllModes() {
        assertEquals(LinkQualityTier.LAN_P2P, peerQualityTier("direct", "lan", false))
        assertEquals(LinkQualityTier.IPV6_P2P, peerQualityTier("direct", "ipv6", false))
        assertEquals(LinkQualityTier.IPV4_P2P, peerQualityTier("direct", "ipv4", false))
        assertEquals(LinkQualityTier.CUSTOM_DERP, peerQualityTier("derp", "", true))
        assertEquals(LinkQualityTier.OFFICIAL_DERP, peerQualityTier("derp", "", false))
    }
}
