package io.github.kkwans.nasfilebrowser.core

import android.content.Context
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

enum class TailscaleTrafficChannel {
    LOCAL_LAN,
    DIRECT,
    CUSTOM_DERP,
    OFFICIAL_DERP,
    PEER_RELAY,
}

enum class TailscaleTrafficPeriod {
    SESSION,
    TODAY,
    LAST_7_DAYS,
    MONTH,
    CUSTOM,
    TOTAL,
}

data class ChannelTrafficTotals(
    val rxBytes: Long = 0L,
    val txBytes: Long = 0L,
) {
    val totalBytes: Long get() = rxBytes + txBytes

    operator fun plus(other: ChannelTrafficTotals): ChannelTrafficTotals = ChannelTrafficTotals(
        rxBytes = rxBytes + other.rxBytes,
        txBytes = txBytes + other.txBytes,
    )
}

data class PeriodTrafficBreakdown(
    val direct: ChannelTrafficTotals = ChannelTrafficTotals(),
    val customDerp: ChannelTrafficTotals = ChannelTrafficTotals(),
    val officialDerp: ChannelTrafficTotals = ChannelTrafficTotals(),
    val peerRelay: ChannelTrafficTotals = ChannelTrafficTotals(),
    val localLan: ChannelTrafficTotals = ChannelTrafficTotals(),
) {
    val totalRxBytes: Long get() = localLan.rxBytes + direct.rxBytes + customDerp.rxBytes + officialDerp.rxBytes + peerRelay.rxBytes
    val totalTxBytes: Long get() = localLan.txBytes + direct.txBytes + customDerp.txBytes + officialDerp.txBytes + peerRelay.txBytes
    val totalBytes: Long get() = totalRxBytes + totalTxBytes

    operator fun plus(other: PeriodTrafficBreakdown): PeriodTrafficBreakdown = PeriodTrafficBreakdown(
        direct = direct + other.direct,
        customDerp = customDerp + other.customDerp,
        officialDerp = officialDerp + other.officialDerp,
        peerRelay = peerRelay + other.peerRelay,
        localLan = localLan + other.localLan,
    )

    fun forChannel(channel: TailscaleTrafficChannel): ChannelTrafficTotals = when (channel) {
        TailscaleTrafficChannel.LOCAL_LAN -> localLan
        TailscaleTrafficChannel.DIRECT -> direct
        TailscaleTrafficChannel.CUSTOM_DERP -> customDerp
        TailscaleTrafficChannel.OFFICIAL_DERP -> officialDerp
        TailscaleTrafficChannel.PEER_RELAY -> peerRelay
    }

    fun shareOf(channel: TailscaleTrafficChannel): Float {
        val total = totalBytes
        if (total <= 0L) return 0f
        return (forChannel(channel).totalBytes.toFloat() / total.toFloat()).coerceIn(0f, 1f)
    }

    fun add(channel: TailscaleTrafficChannel, rxDelta: Long, txDelta: Long): PeriodTrafficBreakdown {
        val safeRx = rxDelta.coerceAtLeast(0L)
        val safeTx = txDelta.coerceAtLeast(0L)
        if (safeRx == 0L && safeTx == 0L) return this
        val delta = ChannelTrafficTotals(safeRx, safeTx)
        return when (channel) {
            TailscaleTrafficChannel.LOCAL_LAN -> copy(localLan = localLan + delta)
            TailscaleTrafficChannel.DIRECT -> copy(direct = direct + delta)
            TailscaleTrafficChannel.CUSTOM_DERP -> copy(customDerp = customDerp + delta)
            TailscaleTrafficChannel.OFFICIAL_DERP -> copy(officialDerp = officialDerp + delta)
            TailscaleTrafficChannel.PEER_RELAY -> copy(peerRelay = peerRelay + delta)
        }
    }
}

private fun parseDayKeyMs(dayKey: String): Long? = try {
    SimpleDateFormat("yyyy-MM-dd", Locale.ROOT).parse(dayKey)?.time
} catch (_: Exception) {
    null
}

private fun shiftDayKey(dayKey: String, deltaDays: Int): String {
    val cal = Calendar.getInstance()
    val parsed = parseDayKeyMs(dayKey)
    if (parsed != null) cal.timeInMillis = parsed
    cal.add(Calendar.DAY_OF_YEAR, deltaDays)
    return SimpleDateFormat("yyyy-MM-dd", Locale.ROOT).format(cal.time)
}

fun defaultDayKey(nowMs: Long = System.currentTimeMillis()): String =
    SimpleDateFormat("yyyy-MM-dd", Locale.ROOT).format(Date(nowMs))

private fun defaultMonthKey(nowMs: Long = System.currentTimeMillis()): String =
    SimpleDateFormat("yyyy-MM", Locale.ROOT).format(Date(nowMs))

data class TailscaleTrafficSnapshot(
    val session: PeriodTrafficBreakdown = PeriodTrafficBreakdown(),
    val today: PeriodTrafficBreakdown = PeriodTrafficBreakdown(),
    val month: PeriodTrafficBreakdown = PeriodTrafficBreakdown(),
    val total: PeriodTrafficBreakdown = PeriodTrafficBreakdown(),
    val daily: Map<String, PeriodTrafficBreakdown> = emptyMap(),
    val dayKey: String = "",
    val monthKey: String = "",
    val updatedAtMs: Long = 0L,
) {
    fun forPeriod(period: TailscaleTrafficPeriod): PeriodTrafficBreakdown = when (period) {
        TailscaleTrafficPeriod.SESSION -> session
        TailscaleTrafficPeriod.TODAY -> today
        TailscaleTrafficPeriod.LAST_7_DAYS -> last7Days(dayKey.ifBlank { defaultDayKey() })
        TailscaleTrafficPeriod.MONTH -> month
        TailscaleTrafficPeriod.CUSTOM -> last7Days(dayKey.ifBlank { defaultDayKey() })
        TailscaleTrafficPeriod.TOTAL -> total
    }

    fun forDateRange(startDay: String, endDay: String): PeriodTrafficBreakdown {
        val lo = minOf(startDay, endDay)
        val hi = maxOf(startDay, endDay)
        var sum = PeriodTrafficBreakdown()
        for ((key, value) in daily) {
            if (key in lo..hi) {
                sum += value
            }
        }
        return sum
    }

    fun last7Days(anchorDay: String = dayKey.ifBlank { defaultDayKey() }): PeriodTrafficBreakdown {
        val start = shiftDayKey(anchorDay, -6)
        return forDateRange(start, anchorDay)
    }

    fun dailyPoints(startDay: String, endDay: String): List<Pair<String, PeriodTrafficBreakdown>> {
        val lo = minOf(startDay, endDay)
        val hi = maxOf(startDay, endDay)
        val startMs = parseDayKeyMs(lo) ?: return emptyList()
        val endMs = parseDayKeyMs(hi) ?: return emptyList()
        val out = ArrayList<Pair<String, PeriodTrafficBreakdown>>()
        val fmt = SimpleDateFormat("yyyy-MM-dd", Locale.ROOT)
        val cal = Calendar.getInstance().apply { timeInMillis = startMs }
        var guard = 0
        while (cal.timeInMillis <= endMs && guard < 366) {
            val k = fmt.format(cal.time)
            out += k to (daily[k] ?: PeriodTrafficBreakdown())
            cal.add(Calendar.DAY_OF_YEAR, 1)
            guard++
        }
        return out
    }
}

internal fun classifyTrafficChannel(peer: ActivePeerSummary, homeDerpCustom: Boolean): TailscaleTrafficChannel =
    when (peer.mode) {
        "direct" -> TailscaleTrafficChannel.DIRECT
        "peer-relay" -> TailscaleTrafficChannel.PEER_RELAY
        "derp" -> if (peer.relayCustom) TailscaleTrafficChannel.CUSTOM_DERP else TailscaleTrafficChannel.OFFICIAL_DERP
        else -> if (homeDerpCustom) TailscaleTrafficChannel.CUSTOM_DERP else TailscaleTrafficChannel.OFFICIAL_DERP
    }

/**
 * Pure per-channel Rx/Tx traffic accumulator keyed by peer IP.
 * Tracks delta bytes across polls, persists up to 365 daily buckets for 7-day & custom date ranges,
 * resets daily/monthly buckets on rollover, and handles counter resets gracefully.
 */
class TailscaleTrafficAccumulator(
    initial: TailscaleTrafficSnapshot = TailscaleTrafficSnapshot(),
    private val dayKeyProvider: () -> String = { defaultDayKey() },
    private val monthKeyProvider: () -> String = { defaultMonthKey() },
    private val nowMsProvider: () -> Long = { System.currentTimeMillis() },
) {
    private val lastPeerCounters = HashMap<String, Pair<Long, Long>>()
    private var wasConnected = false
    private var current: TailscaleTrafficSnapshot = rollBuckets(initial, dayKeyProvider(), monthKeyProvider())

    val snapshot: TailscaleTrafficSnapshot get() = current

    fun onStatus(status: NetworkState): TailscaleTrafficSnapshot {
        val now = nowMsProvider()
        val day = dayKeyProvider()
        val month = monthKeyProvider()
        var next = rollBuckets(current, day, month)

        if (!status.connected) {
            lastPeerCounters.clear()
            wasConnected = false
            current = next
            return current
        }

        if (!wasConnected) {
            wasConnected = true
        }

        var session = next.session
        var today = next.today
        var monthBucket = next.month
        var total = next.total
        var dayBucket = next.daily[day] ?: PeriodTrafficBreakdown()
        var changed = false

        val peers = status.activeConnections?.peers.orEmpty()
        for (peer in peers) {
            val rx = peer.rxBytes.coerceAtLeast(0L)
            val tx = peer.txBytes.coerceAtLeast(0L)
            val prev = lastPeerCounters[peer.ip]
            val deltaRx = if (prev == null || rx < prev.first) rx else rx - prev.first
            val deltaTx = if (prev == null || tx < prev.second) tx else tx - prev.second
            lastPeerCounters[peer.ip] = rx to tx
            if (deltaRx > 0L || deltaTx > 0L) {
                val channel = classifyTrafficChannel(peer, status.homeDerpCustom)
                session = session.add(channel, deltaRx, deltaTx)
                today = today.add(channel, deltaRx, deltaTx)
                monthBucket = monthBucket.add(channel, deltaRx, deltaTx)
                total = total.add(channel, deltaRx, deltaTx)
                dayBucket = dayBucket.add(channel, deltaRx, deltaTx)
                changed = true
            }
        }

        current = if (changed) {
            val updatedDaily = pruneDaily(next.daily + (day to dayBucket), day)
            next.copy(
                session = session,
                today = today,
                month = monthBucket,
                total = total,
                daily = updatedDaily,
                updatedAtMs = now,
            )
        } else {
            next
        }
        return current
    }

    /** Records LAN direct Rx/Tx delta bytes across all periods and today's daily bucket. */
    fun recordLocalLanDelta(rxDelta: Long, txDelta: Long): TailscaleTrafficSnapshot {
        val safeRx = rxDelta.coerceAtLeast(0L)
        val safeTx = txDelta.coerceAtLeast(0L)
        val now = nowMsProvider()
        val day = dayKeyProvider()
        val month = monthKeyProvider()
        val next = rollBuckets(current, day, month)
        if (safeRx == 0L && safeTx == 0L) {
            current = next
            return current
        }
        val dayBucket = (next.daily[day] ?: PeriodTrafficBreakdown()).add(TailscaleTrafficChannel.LOCAL_LAN, safeRx, safeTx)
        val updatedDaily = pruneDaily(next.daily + (day to dayBucket), day)
        current = next.copy(
            session = next.session.add(TailscaleTrafficChannel.LOCAL_LAN, safeRx, safeTx),
            today = next.today.add(TailscaleTrafficChannel.LOCAL_LAN, safeRx, safeTx),
            month = next.month.add(TailscaleTrafficChannel.LOCAL_LAN, safeRx, safeTx),
            total = next.total.add(TailscaleTrafficChannel.LOCAL_LAN, safeRx, safeTx),
            daily = updatedDaily,
            updatedAtMs = now,
        )
        return current
    }

    /** Clears all displayed periods while keeping lastPeerCounters intact to avoid recounting active bytes. */
    fun clearAll(): TailscaleTrafficSnapshot {
        current = TailscaleTrafficSnapshot(
            dayKey = dayKeyProvider(),
            monthKey = monthKeyProvider(),
            updatedAtMs = nowMsProvider(),
        )
        return current
    }

    private fun rollBuckets(
        base: TailscaleTrafficSnapshot,
        day: String,
        month: String,
    ): TailscaleTrafficSnapshot {
        val resetMonth = base.monthKey.isNotEmpty() && base.monthKey != month
        val resetDay = resetMonth || (base.dayKey.isNotEmpty() && base.dayKey != day)
        val pruned = if (base.daily.size > MAX_DAILY_BUCKETS) pruneDaily(base.daily, day) else base.daily
        return if (!resetDay && !resetMonth && base.dayKey == day && base.monthKey == month && pruned === base.daily) {
            base
        } else {
            base.copy(
                today = if (resetDay) PeriodTrafficBreakdown() else base.today,
                month = if (resetMonth) PeriodTrafficBreakdown() else base.month,
                daily = pruned,
                dayKey = day,
                monthKey = month,
            )
        }
    }

    private fun pruneDaily(map: Map<String, PeriodTrafficBreakdown>, anchorDay: String): Map<String, PeriodTrafficBreakdown> {
        if (map.size <= MAX_DAILY_BUCKETS) return map
        val cutoff = shiftDayKey(anchorDay, -(MAX_DAILY_BUCKETS - 1))
        return map.filterKeys { it >= cutoff }
    }

    companion object {
        private const val MAX_DAILY_BUCKETS = 365
    }
}

internal fun encodePersistedTrafficJson(snapshot: TailscaleTrafficSnapshot): String {
    fun encodeChannel(c: ChannelTrafficTotals) = JSONObject()
        .put("rx", c.rxBytes)
        .put("tx", c.txBytes)

    fun encodePeriod(p: PeriodTrafficBreakdown) = JSONObject()
        .put("localLan", encodeChannel(p.localLan))
        .put("direct", encodeChannel(p.direct))
        .put("customDerp", encodeChannel(p.customDerp))
        .put("officialDerp", encodeChannel(p.officialDerp))
        .put("peerRelay", encodeChannel(p.peerRelay))

    val dailyJson = JSONObject()
    snapshot.daily.entries.sortedBy { it.key }.forEach { (k, v) ->
        if (v.totalBytes > 0L) dailyJson.put(k, encodePeriod(v))
    }

    return JSONObject()
        .put("v", 2)
        .put("dayKey", snapshot.dayKey)
        .put("monthKey", snapshot.monthKey)
        .put("updatedAtMs", snapshot.updatedAtMs)
        .put("today", encodePeriod(snapshot.today))
        .put("month", encodePeriod(snapshot.month))
        .put("total", encodePeriod(snapshot.total))
        .put("daily", dailyJson)
        .toString()
}

internal fun decodePersistedTrafficJson(raw: String?): TailscaleTrafficSnapshot {
    if (raw.isNullOrBlank()) return TailscaleTrafficSnapshot()
    return try {
        val root = JSONObject(raw)
        fun decodeChannel(obj: JSONObject?): ChannelTrafficTotals =
            if (obj == null) ChannelTrafficTotals()
            else ChannelTrafficTotals(
                rxBytes = obj.optLong("rx", 0L).coerceAtLeast(0L),
                txBytes = obj.optLong("tx", 0L).coerceAtLeast(0L),
            )

        fun decodePeriod(obj: JSONObject?): PeriodTrafficBreakdown =
            if (obj == null) PeriodTrafficBreakdown()
            else PeriodTrafficBreakdown(
                direct = decodeChannel(obj.optJSONObject("direct")),
                customDerp = decodeChannel(obj.optJSONObject("customDerp")),
                officialDerp = decodeChannel(obj.optJSONObject("officialDerp")),
                peerRelay = decodeChannel(obj.optJSONObject("peerRelay")),
                localLan = decodeChannel(obj.optJSONObject("localLan")),
            )

        val dayKey = root.optString("dayKey", "")
        val today = decodePeriod(root.optJSONObject("today"))
        val dailyObj = root.optJSONObject("daily")
        val daily = LinkedHashMap<String, PeriodTrafficBreakdown>()
        if (dailyObj != null) {
            val keys = dailyObj.keys()
            while (keys.hasNext()) {
                val k = keys.next()
                val p = decodePeriod(dailyObj.optJSONObject(k))
                if (k.matches(Regex("\\d{4}-\\d{2}-\\d{2}")) && p.totalBytes > 0L) {
                    daily[k] = p
                }
            }
        } else if (dayKey.matches(Regex("\\d{4}-\\d{2}-\\d{2}")) && today.totalBytes > 0L) {
            // Migrate v1 persisted snapshots cleanly into daily buckets.
            daily[dayKey] = today
        }

        TailscaleTrafficSnapshot(
            today = today,
            month = decodePeriod(root.optJSONObject("month")),
            total = decodePeriod(root.optJSONObject("total")),
            daily = daily,
            dayKey = dayKey,
            monthKey = root.optString("monthKey", ""),
            updatedAtMs = root.optLong("updatedAtMs", 0L).coerceAtLeast(0L),
        )
    } catch (_: Exception) {
        TailscaleTrafficSnapshot()
    }
}

class TailscaleTrafficStore(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    private val accumulator = TailscaleTrafficAccumulator(
        initial = decodePersistedTrafficJson(prefs.getString(KEY_SNAPSHOT, null)),
    )
    private var lastPersistedAtMs = 0L
    private var dirty = false

    val snapshot: TailscaleTrafficSnapshot get() = accumulator.snapshot

    fun onStatus(status: NetworkState): TailscaleTrafficSnapshot {
        val prevUpdated = accumulator.snapshot.updatedAtMs
        val prevDay = accumulator.snapshot.dayKey
        val next = accumulator.onStatus(status)
        if (next.updatedAtMs != prevUpdated || next.dayKey != prevDay) {
            dirty = true
            val now = System.currentTimeMillis()
            if (now - lastPersistedAtMs >= PERSIST_INTERVAL_MS || next.dayKey != prevDay) {
                persist(next, now)
            }
        }
        return currentSnapshot()
    }

    fun recordLocalLanDelta(rxDelta: Long, txDelta: Long): TailscaleTrafficSnapshot {
        val prevUpdated = accumulator.snapshot.updatedAtMs
        val prevDay = accumulator.snapshot.dayKey
        val next = accumulator.recordLocalLanDelta(rxDelta, txDelta)
        if (next.updatedAtMs != prevUpdated || next.dayKey != prevDay) {
            dirty = true
            val now = System.currentTimeMillis()
            if (now - lastPersistedAtMs >= PERSIST_INTERVAL_MS || next.dayKey != prevDay) {
                persist(next, now)
            }
        }
        return currentSnapshot()
    }

    private fun currentSnapshot(): TailscaleTrafficSnapshot = accumulator.snapshot

    fun flush() {
        if (!dirty) return
        persist(accumulator.snapshot, System.currentTimeMillis())
    }

    fun clearAll(): TailscaleTrafficSnapshot {
        val cleared = accumulator.clearAll()
        persist(cleared, System.currentTimeMillis())
        return cleared
    }

    private fun persist(snapshot: TailscaleTrafficSnapshot, nowMs: Long) {
        prefs.edit().putString(KEY_SNAPSHOT, encodePersistedTrafficJson(snapshot)).apply()
        lastPersistedAtMs = nowMs
        dirty = false
    }

    companion object {
        private const val PREFS_NAME = "embedded-network-traffic-v1"
        private const val KEY_SNAPSHOT = "snapshot"
        private const val PERSIST_INTERVAL_MS = 5_000L
    }
}
