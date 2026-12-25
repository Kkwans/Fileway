package io.github.kkwans.nasfilebrowser.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TailscaleTrafficStatsTest {

    private fun runningState(
        peers: List<ActivePeerSummary>,
        homeDerpCustom: Boolean = true,
    ) = NetworkState(
        state = "Running",
        homeDerpCustom = homeDerpCustom,
        activeConnections = ActiveConnections(
            direct = peers.count { it.mode == "direct" },
            derp = peers.count { it.mode == "derp" },
            peerRelay = peers.count { it.mode == "peer-relay" },
            unknown = peers.count { it.mode == "unknown" },
            totalTxBytes = peers.sumOf { it.txBytes },
            totalRxBytes = peers.sumOf { it.rxBytes },
            peers = peers,
        ),
    )

    @Test
    fun accumulatesEachChannelSeparatelyAndSplitsOnChannelSwitch() {
        var day = "2026-12-26"
        var month = "2026-12"
        var now = 1_000L
        val acc = TailscaleTrafficAccumulator(
            dayKeyProvider = { day },
            monthKeyProvider = { month },
            nowMsProvider = { now },
        )

        // Initially on custom DERP
        acc.onStatus(
            runningState(
                listOf(
                    ActivePeerSummary("100.64.0.1", mode = "derp", rxBytes = 1000, txBytes = 200, relayCustom = true),
                    ActivePeerSummary("100.64.0.2", mode = "derp", rxBytes = 500, txBytes = 100, relayCustom = false),
                ),
            ),
        )
        // Peer 1 switches to P2P direct; new delta belongs to DIRECT
        now = 2_000L
        val snap = acc.onStatus(
            runningState(
                listOf(
                    ActivePeerSummary("100.64.0.1", mode = "direct", rxBytes = 1800, txBytes = 350),
                    ActivePeerSummary("100.64.0.2", mode = "peer-relay", rxBytes = 700, txBytes = 150),
                ),
            ),
        )

        assertEquals(ChannelTrafficTotals(1000, 200), snap.session.customDerp)
        assertEquals(ChannelTrafficTotals(800, 150), snap.session.direct)
        assertEquals(ChannelTrafficTotals(500, 100), snap.session.officialDerp)
        assertEquals(ChannelTrafficTotals(200, 50), snap.session.peerRelay)
        assertEquals(2500L, snap.total.totalRxBytes)
        assertEquals(500L, snap.total.totalTxBytes)
        assertEquals(3000L, snap.total.totalBytes)
        assertTrue(snap.total.shareOf(TailscaleTrafficChannel.CUSTOM_DERP) > 0.39f)
    }

    @Test
    fun handlesCounterResetAndPeriodRollover() {
        var day = "2026-12-31"
        var month = "2026-12"
        val acc = TailscaleTrafficAccumulator(
            dayKeyProvider = { day },
            monthKeyProvider = { month },
            nowMsProvider = { 10_000L },
        )

        acc.onStatus(runningState(listOf(ActivePeerSummary("100.64.0.1", "direct", rxBytes = 1000, txBytes = 300))))
        // Simulate counter reset (newRx < prevRx)
        val afterReset = acc.onStatus(runningState(listOf(ActivePeerSummary("100.64.0.1", "direct", rxBytes = 250, txBytes = 50))))
        assertEquals(ChannelTrafficTotals(1250, 350), afterReset.today.direct)

        // Roll over to next day & month
        day = "2027-01-01"
        month = "2027-01"
        val rolled = acc.onStatus(runningState(listOf(ActivePeerSummary("100.64.0.1", "direct", rxBytes = 350, txBytes = 90))))
        assertEquals(ChannelTrafficTotals(100, 40), rolled.today.direct)
        assertEquals(ChannelTrafficTotals(100, 40), rolled.month.direct)
        assertEquals(ChannelTrafficTotals(1350, 390), rolled.total.direct)
    }

    @Test
    fun clearAllDoesNotRecountExistingPeerBytes() {
        val acc = TailscaleTrafficAccumulator(
            dayKeyProvider = { "2026-12-26" },
            monthKeyProvider = { "2026-12" },
            nowMsProvider = { 5_000L },
        )
        acc.onStatus(runningState(listOf(ActivePeerSummary("100.64.0.1", "direct", rxBytes = 4000, txBytes = 1000))))
        val cleared = acc.clearAll()
        assertEquals(0L, cleared.total.totalBytes)

        val nextUnchanged = acc.onStatus(runningState(listOf(ActivePeerSummary("100.64.0.1", "direct", rxBytes = 4000, txBytes = 1000))))
        assertEquals(0L, nextUnchanged.total.totalBytes)

        val nextDelta = acc.onStatus(runningState(listOf(ActivePeerSummary("100.64.0.1", "direct", rxBytes = 4300, txBytes = 1050))))
        assertEquals(ChannelTrafficTotals(300, 50), nextDelta.total.direct)
    }

    @Test
    fun jsonRoundTripAndCorruptRecovery() {
        val original = TailscaleTrafficSnapshot(
            today = PeriodTrafficBreakdown(direct = ChannelTrafficTotals(123, 45)),
            month = PeriodTrafficBreakdown(customDerp = ChannelTrafficTotals(678, 90)),
            total = PeriodTrafficBreakdown(
                direct = ChannelTrafficTotals(123, 45),
                customDerp = ChannelTrafficTotals(678, 90),
                officialDerp = ChannelTrafficTotals(12, 3),
                peerRelay = ChannelTrafficTotals(7, 2),
            ),
            dayKey = "2026-12-26",
            monthKey = "2026-12",
            updatedAtMs = 99999L,
        )
        val encoded = encodePersistedTrafficJson(original)
        val decoded = decodePersistedTrafficJson(encoded)
        assertEquals(original.today, decoded.today)
        assertEquals(original.month, decoded.month)
        assertEquals(original.total, decoded.total)
        assertEquals("2026-12-26", decoded.dayKey)
        assertEquals("2026-12", decoded.monthKey)
        assertEquals(99999L, decoded.updatedAtMs)

        // Corrupt JSON must not throw
        assertEquals(TailscaleTrafficSnapshot(), decodePersistedTrafficJson("{corrupt"))
        assertEquals(TailscaleTrafficSnapshot(), decodePersistedTrafficJson(""))
    }
}
