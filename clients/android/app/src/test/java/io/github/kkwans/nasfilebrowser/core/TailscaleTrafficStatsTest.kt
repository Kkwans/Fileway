package io.github.kkwans.nasfilebrowser.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TailscaleTrafficStatsTest {
    @Test
    fun v1SnapshotMigratesTodayIntoDailyBuckets() {
        val raw = """
            {"v":1,"dayKey":"2026-12-27","monthKey":"2026-12","updatedAtMs":1000,
             "today":{"direct":{"rx":100,"tx":50},"customDerp":{"rx":0,"tx":0},"officialDerp":{"rx":0,"tx":0},"peerRelay":{"rx":0,"tx":0}},
             "month":{"direct":{"rx":100,"tx":50},"customDerp":{"rx":0,"tx":0},"officialDerp":{"rx":0,"tx":0},"peerRelay":{"rx":0,"tx":0}},
             "total":{"direct":{"rx":100,"tx":50},"customDerp":{"rx":0,"tx":0},"officialDerp":{"rx":0,"tx":0},"peerRelay":{"rx":0,"tx":0}}}
        """.trimIndent()
        val decoded = decodePersistedTrafficJson(raw)
        assertEquals(150L, decoded.daily["2026-12-27"]?.totalBytes)
        assertEquals(150L, decoded.last7Days("2026-12-28").totalBytes)
    }

    @Test
    fun last7DaysAndCustomDateRangeAggregateAccurately() {
        val snapshot = TailscaleTrafficSnapshot(
            dayKey = "2026-12-28",
            monthKey = "2026-12",
            daily = mapOf(
                "2026-12-19" to PeriodTrafficBreakdown(direct = ChannelTrafficTotals(rxBytes = 999L, txBytes = 1L)),
                "2026-12-22" to PeriodTrafficBreakdown(direct = ChannelTrafficTotals(rxBytes = 100L, txBytes = 50L)),
                "2026-12-25" to PeriodTrafficBreakdown(customDerp = ChannelTrafficTotals(rxBytes = 200L, txBytes = 100L)),
                "2026-12-28" to PeriodTrafficBreakdown(direct = ChannelTrafficTotals(rxBytes = 300L, txBytes = 0L)),
            ),
        )
        val week = snapshot.last7Days("2026-12-28")
        assertEquals(750L, week.totalBytes)
        assertEquals(450L, week.direct.totalBytes)
        assertEquals(300L, week.customDerp.totalBytes)

        val custom = snapshot.forDateRange("2026-12-22", "2026-12-25")
        assertEquals(450L, custom.totalBytes)

        val points = snapshot.dailyPoints("2026-12-22", "2026-12-28")
        assertEquals(7, points.size)
        assertEquals("2026-12-22", points.first().first)
        assertEquals("2026-12-28", points.last().first)

        val roundTripped = decodePersistedTrafficJson(encodePersistedTrafficJson(snapshot))
        assertEquals(snapshot.daily.size, roundTripped.daily.size)
        assertTrue(roundTripped.last7Days("2026-12-28").totalBytes == 750L)
    }

    @Test
    fun clearAllRemovesDailyHistory() {
        var day = "2026-12-28"
        val acc = TailscaleTrafficAccumulator(dayKeyProvider = { day }, monthKeyProvider = { "2026-12" })
        acc.onStatus(
            NetworkState(
                state = "Running",
                activeConnections = ActiveConnections(
                    direct = 1, derp = 0, peerRelay = 0, unknown = 0,
                    peers = listOf(ActivePeerSummary(ip = "100.64.0.1", mode = "direct", rxBytes = 500, txBytes = 200)),
                ),
            ),
        )
        assertEquals(700L, acc.snapshot.daily["2026-12-28"]?.totalBytes)
        val cleared = acc.clearAll()
        assertEquals(0L, cleared.total.totalBytes)
        assertTrue(cleared.daily.isEmpty())
    }

    @Test
    fun localLanDeltaAccumulatesAcrossAllPeriodsAndRoundTripsJson() {
        val acc = TailscaleTrafficAccumulator(
            dayKeyProvider = { "2026-12-29" },
            monthKeyProvider = { "2026-12" },
            nowMsProvider = { 123456L },
        )
        val snap = acc.recordLocalLanDelta(rxDelta = 600L, txDelta = 400L)
        assertEquals(1000L, snap.session.localLan.totalBytes)
        assertEquals(1000L, snap.today.localLan.totalBytes)
        assertEquals(1000L, snap.month.localLan.totalBytes)
        assertEquals(1000L, snap.total.localLan.totalBytes)
        assertEquals(1000L, snap.daily["2026-12-29"]?.localLan?.totalBytes)
        assertEquals(1000L, snap.last7Days("2026-12-29").localLan.totalBytes)
        assertEquals(1000L, snap.forDateRange("2026-12-29", "2026-12-29").localLan.totalBytes)
        assertEquals(1.0f, snap.today.shareOf(TailscaleTrafficChannel.LOCAL_LAN), 0.001f)

        val roundTripped = decodePersistedTrafficJson(encodePersistedTrafficJson(snap))
        assertEquals(600L, roundTripped.daily["2026-12-29"]?.localLan?.rxBytes)
        assertEquals(400L, roundTripped.daily["2026-12-29"]?.localLan?.txBytes)
        assertEquals(1000L, roundTripped.total.localLan.totalBytes)
    }

    @Test
    fun legacyV2SnapshotWithoutLocalLanDecodesWithZeroLan() {
        val raw = """
            {"v":2,"dayKey":"2026-12-28","monthKey":"2026-12","updatedAtMs":2000,
             "today":{"direct":{"rx":120,"tx":80},"customDerp":{"rx":0,"tx":0},"officialDerp":{"rx":0,"tx":0},"peerRelay":{"rx":0,"tx":0}},
             "month":{"direct":{"rx":120,"tx":80},"customDerp":{"rx":0,"tx":0},"officialDerp":{"rx":0,"tx":0},"peerRelay":{"rx":0,"tx":0}},
             "total":{"direct":{"rx":120,"tx":80},"customDerp":{"rx":0,"tx":0},"officialDerp":{"rx":0,"tx":0},"peerRelay":{"rx":0,"tx":0}},
             "daily":{"2026-12-28":{"direct":{"rx":120,"tx":80},"customDerp":{"rx":0,"tx":0},"officialDerp":{"rx":0,"tx":0},"peerRelay":{"rx":0,"tx":0}}}}
        """.trimIndent()
        val decoded = decodePersistedTrafficJson(raw)
        assertEquals(0L, decoded.total.localLan.totalBytes)
        assertEquals(200L, decoded.total.direct.totalBytes)
        assertEquals(200L, decoded.daily["2026-12-28"]?.totalBytes)
    }

    @Test
    fun tailscaleConnectPreservesLocalLanSessionTotals() {
        val acc = TailscaleTrafficAccumulator(
            dayKeyProvider = { "2026-12-29" },
            monthKeyProvider = { "2026-12" },
        )
        acc.recordLocalLanDelta(rxDelta = 500L, txDelta = 300L)
        val afterTs = acc.onStatus(
            NetworkState(
                state = "Running",
                activeConnections = ActiveConnections(
                    direct = 1, derp = 0, peerRelay = 0, unknown = 0,
                    peers = listOf(ActivePeerSummary(ip = "100.64.0.1", mode = "direct", rxBytes = 200, txBytes = 100)),
                ),
            ),
        )
        assertEquals(800L, afterTs.session.localLan.totalBytes)
        assertEquals(300L, afterTs.session.direct.totalBytes)
        assertEquals(1100L, afterTs.session.totalBytes)
    }
}
