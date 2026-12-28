package io.github.kkwans.nasfilebrowser.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.kkwans.nasfilebrowser.R
import io.github.kkwans.nasfilebrowser.app.ClientModel
import io.github.kkwans.nasfilebrowser.core.NetworkSpeedTestState
import io.github.kkwans.nasfilebrowser.core.NetworkState
import io.github.kkwans.nasfilebrowser.core.PeriodTrafficBreakdown
import io.github.kkwans.nasfilebrowser.core.SpeedTestPhase
import io.github.kkwans.nasfilebrowser.core.SpeedTestPreset
import io.github.kkwans.nasfilebrowser.core.TailscaleTrafficChannel
import io.github.kkwans.nasfilebrowser.core.TailscaleTrafficPeriod
import io.github.kkwans.nasfilebrowser.core.TailscaleTrafficSnapshot
import io.github.kkwans.nasfilebrowser.core.ThroughputSample
import io.github.kkwans.nasfilebrowser.core.defaultDayKey
import io.github.kkwans.nasfilebrowser.core.p2pConnectionInsight
import io.github.kkwans.nasfilebrowser.data.ConnectionMode
import io.github.kkwans.nasfilebrowser.ui.designsystem.FilewaySettingsCard
import io.github.kkwans.nasfilebrowser.ui.designsystem.FilewayTheme
import io.github.kkwans.nasfilebrowser.ui.designsystem.FilewayTopAppBar
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import kotlin.math.max

/** Dedicated secondary page: TAK-style upload/download throughput speedtest + latency + 7-day/custom traffic stats. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun NetworkDiagnosticsScreen(
    model: ClientModel,
    onBack: () -> Unit,
) {
    val state by model.state.collectAsStateWithLifecycle()
    val network by model.networkState.collectAsStateWithLifecycle()
    val speedTest by model.networkSpeedTest.collectAsStateWithLifecycle()
    val trafficStats by model.tailscaleTrafficStats.collectAsStateWithLifecycle()
    val retryDirect by model.tailscaleRetryDirect.collectAsStateWithLifecycle()
    val colors = MaterialTheme.colorScheme
    val navBottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    val activeTransport = state.activeTransport ?: state.profile?.network
    var confirmClearTraffic by remember { mutableStateOf(false) }

    Scaffold(
        containerColor = colors.background,
        contentWindowInsets = WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal),
        topBar = {
            Box(Modifier.statusBarsPadding()) {
                FilewayTopAppBar("测速与流量统计", null, R.drawable.ic_arrow_back, "返回", onBack)
            }
        },
    ) { insets ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(insets)
                .consumeWindowInsets(insets)
                .verticalScroll(rememberScrollState())
                .padding(start = 16.dp, top = 12.dp, end = 16.dp, bottom = 24.dp + navBottom),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            // 1. Active link overview + P2P path insight
            DiagnosticsRouteCard(
                connected = state.connected,
                activeTransport = activeTransport,
                network = network,
                speedTest = speedTest,
                retryingP2p = retryDirect.running,
                onRetryP2p = model::retryTailscaleDirect,
            )

            // 2. TAK-style Download / Upload throughput speedtest (keeps latency & DERP RTT)
            ThroughputSpeedTestCard(
                state = speedTest,
                connected = state.connected,
                onStart = model::startNetworkSpeedTest,
                onStop = model::stopNetworkSpeedTest,
            )

            // 3. Per-channel traffic statistics with Today / 7 Days / Month / Custom Range / Total
            DiagnosticsTrafficStatsCard(
                stats = trafficStats,
                onRequestClear = { confirmClearTraffic = true },
            )
        }
    }

    if (confirmClearTraffic) {
        FilewayAlertDialog(
            onDismissRequest = { confirmClearTraffic = false },
            title = { Text("清零全部流量统计？") },
            text = { Text("将清空本次、今日、每日历史与累计的分渠道流量记录。") },
            confirmButton = {
                FilewayTextButton({
                    confirmClearTraffic = false
                    model.clearTailscaleTrafficStats()
                }) { Text("清零", color = colors.error) }
            },
            dismissButton = {
                FilewayOutlinedButton({ confirmClearTraffic = false }) { Text("取消") }
            },
        )
    }
}

@Composable
private fun DiagnosticsRouteCard(
    connected: Boolean,
    activeTransport: ConnectionMode?,
    network: NetworkState,
    speedTest: NetworkSpeedTestState,
    retryingP2p: Boolean,
    onRetryP2p: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val isTailnet = activeTransport == ConnectionMode.TAILNET
    val routeTitle = when {
        !connected -> "未连接服务器"
        isTailnet -> network.shortChannelTag?.takeIf { it.isNotBlank() }?.let { "Tailscale · $it" } ?: "Tailscale"
        else -> "内网直连"
    }
    val dotColor = when {
        !connected -> colors.outlineVariant
        isTailnet && network.connected -> FilewayTheme.status.success
        !isTailnet -> FilewayTheme.status.success
        else -> FilewayTheme.status.warning
    }
    val insight = speedTest.p2pInsight.ifBlank {
        p2pConnectionInsight(activeTransport, network, speedTest.serverPingMs, speedTest.serverJitterMs)
    }
    FilewaySettingsCard(Modifier.fillMaxWidth(), shape = RoundedCornerShape(14.dp)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Box(Modifier.size(8.dp).clip(CircleShape).background(dotColor))
                Text(
                    text = routeTitle,
                    style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                    color = colors.onSurface,
                    modifier = Modifier.weight(1f),
                )
                if (isTailnet && network.connected && !network.forceCustomDerp) {
                    FilewayTextButton(
                        onClick = onRetryP2p,
                        enabled = !retryingP2p,
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                    ) {
                        if (retryingP2p) {
                            CircularProgressIndicator(Modifier.size(12.dp), strokeWidth = 1.8.dp)
                            Spacer(Modifier.width(4.dp))
                            Text("打洞中…", style = MaterialTheme.typography.labelMedium)
                        } else {
                            Text("重试 P2P", style = MaterialTheme.typography.labelMedium)
                        }
                    }
                }
            }
            Text(
                text = insight,
                style = MaterialTheme.typography.bodySmall,
                color = colors.onSurfaceVariant,
            )
            if (speedTest.serverPingMs != null) {
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    LatencyPill("延迟", String.format(Locale.ROOT, "%.1f ms", speedTest.serverPingMs))
                    speedTest.serverJitterMs?.let {
                        LatencyPill("抖动", String.format(Locale.ROOT, "%.1f ms", it))
                    }
                }
            }
        }
    }
}

@Composable
private fun LatencyPill(label: String, value: String) {
    val colors = MaterialTheme.colorScheme
    Surface(
        shape = RoundedCornerShape(8.dp),
        color = colors.surfaceContainerHighest.copy(alpha = 0.6f),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(5.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(label, style = MaterialTheme.typography.labelSmall, color = colors.onSurfaceVariant)
            Text(
                value,
                style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold, fontFeatureSettings = "tnum"),
                color = colors.onSurface,
            )
        }
    }
}

private fun formatMbps(bps: Double): String {
    val mbps = (bps * 8.0) / 1_000_000.0
    return if (mbps >= 100.0) String.format(Locale.ROOT, "%.0f Mbps", mbps)
    else String.format(Locale.ROOT, "%.1f Mbps", mbps)
}

@Composable
private fun ThroughputSpeedTestCard(
    state: NetworkSpeedTestState,
    connected: Boolean,
    onStart: (SpeedTestPreset) -> Unit,
    onStop: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    var preset by rememberSaveable { mutableStateOf(SpeedTestPreset.QUICK) }
    val dlColor = colors.primary
    val ulColor = Color(0xFF0EA5E9)
    val animatedProgress by animateFloatAsState(
        targetValue = state.progress.coerceIn(0f, 1f),
        animationSpec = tween(220),
        label = "speedtestProgress",
    )

    FilewaySettingsCard(Modifier.fillMaxWidth(), shape = RoundedCornerShape(14.dp)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = "链路测速",
                    style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                    color = colors.onSurface,
                    modifier = Modifier.weight(1f),
                )
                Text(
                    text = if (state.running) state.phase.label else if (state.measuredAtMs > 0L) "已完成" else "未测试",
                    style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Medium),
                    color = if (state.running) colors.primary else colors.onSurfaceVariant,
                )
            }

            // Preset selector
            Row(
                modifier = Modifier.fillMaxWidth()
                    .clip(RoundedCornerShape(10.dp))
                    .background(colors.surfaceContainerHighest.copy(alpha = 0.6f))
                    .padding(3.dp),
                horizontalArrangement = Arrangement.spacedBy(3.dp),
            ) {
                SpeedTestPreset.entries.forEach { item ->
                    val selected = preset == item
                    Box(
                        modifier = Modifier.weight(1f)
                            .clip(RoundedCornerShape(8.dp))
                            .background(if (selected) colors.surface else Color.Transparent)
                            .clickable(enabled = !state.running, role = Role.RadioButton) { preset = item }
                            .padding(vertical = 7.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = item.label,
                            style = MaterialTheme.typography.labelMedium.copy(
                                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                            ),
                            color = if (selected) colors.primary else colors.onSurfaceVariant,
                        )
                    }
                }
            }

            // Dual Download / Upload cards
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                ThroughputMetricTile(
                    title = "下载速度",
                    tint = dlColor,
                    bps = if (state.phase == SpeedTestPhase.DOWNLOAD) state.currentDownloadBps else state.avgDownloadBps,
                    avgBps = state.avgDownloadBps,
                    peakBps = state.peakDownloadBps,
                    active = state.phase == SpeedTestPhase.DOWNLOAD,
                    modifier = Modifier.weight(1f),
                )
                ThroughputMetricTile(
                    title = "上传速度",
                    tint = ulColor,
                    bps = if (state.phase == SpeedTestPhase.UPLOAD) state.currentUploadBps else state.avgUploadBps,
                    avgBps = state.avgUploadBps,
                    peakBps = state.peakUploadBps,
                    active = state.phase == SpeedTestPhase.UPLOAD,
                    modifier = Modifier.weight(1f),
                )
            }

            // Live waveform
            ThroughputWaveform(
                samples = state.samples,
                dlColor = dlColor,
                ulColor = ulColor,
                modifier = Modifier.fillMaxWidth().height(84.dp),
            )

            AnimatedVisibility(visible = state.running) {
                LinearProgressIndicator(
                    progress = { animatedProgress },
                    modifier = Modifier.fillMaxWidth().height(4.dp).clip(CircleShape),
                    color = colors.primary,
                    trackColor = colors.outlineVariant.copy(alpha = 0.4f),
                    gapSize = 0.dp,
                    drawStopIndicator = {},
                )
            }

            state.error?.let {
                Text(it, style = MaterialTheme.typography.bodySmall, color = colors.error)
            }

            FilewayButton(
                onClick = { if (state.running) onStop() else onStart(preset) },
                enabled = connected || state.running,
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier.fillMaxWidth().height(44.dp),
            ) {
                Text(if (state.running) "停止测速" else if (state.measuredAtMs > 0L) "重新测速" else "开始测速")
            }

            // Preserved Tailscale peer & DERP latency details
            val ts = state.tailscaleLatency
            if (ts != null && (ts.peers.isNotEmpty() || ts.derps.isNotEmpty())) {
                HorizontalDivider(color = colors.outlineVariant.copy(alpha = 0.4f))
                Text(
                    text = "节点延迟详情",
                    style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Medium),
                    color = colors.onSurface,
                )
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    ts.peers.forEach { peer ->
                        val title = peer.nodeName.ifBlank { peer.ip }
                        val tag = when (peer.mode) {
                            "direct" -> "P2P 直连"
                            "peer-relay" -> "Peer Relay"
                            "derp" -> {
                                val kind = if (peer.relayCustom) "自建 DERP" else "官方 DERP"
                                val region = peer.relayName.ifBlank { peer.relayCode }
                                if (region.isNotBlank()) "$kind · $region" else kind
                            }
                            else -> "对端"
                        }
                        DiagnosticLatencyRow(title, tag, peer.latencyMs, peer.error)
                    }
                    ts.derps.forEach { derp ->
                        DiagnosticLatencyRow(
                            label = derp.name.ifBlank { derp.code },
                            tag = if (derp.custom) "自建中转" else "官方中转",
                            latencyMs = derp.latencyMs,
                            error = derp.error,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun ThroughputMetricTile(
    title: String,
    tint: Color,
    bps: Double,
    avgBps: Double,
    peakBps: Double,
    active: Boolean,
    modifier: Modifier = Modifier,
) {
    val colors = MaterialTheme.colorScheme
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(12.dp))
            .background(colors.surfaceContainerHighest.copy(alpha = if (active) 0.72f else 0.45f))
            .then(
                if (active) Modifier.border(1.dp, tint.copy(alpha = 0.45f), RoundedCornerShape(12.dp))
                else Modifier,
            )
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Box(Modifier.size(7.dp).clip(CircleShape).background(tint))
            Text(title, style = MaterialTheme.typography.labelSmall, color = colors.onSurfaceVariant)
        }
        Text(
            text = if (bps > 0.0) "${readableSize(bps.toLong())}/s" else "—",
            style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold, fontFeatureSettings = "tnum"),
            color = colors.onSurface,
            maxLines = 1,
        )
        Text(
            text = if (bps > 0.0) formatMbps(bps) else "—",
            style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
            color = tint,
        )
        Spacer(Modifier.height(2.dp))
        Column(verticalArrangement = Arrangement.spacedBy(1.dp)) {
            Text(
                text = "均值 ${if (avgBps > 0.0) "${readableSize(avgBps.toLong())}/s" else "—"}",
                style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                color = colors.onSurfaceVariant,
                maxLines = 1,
            )
            Text(
                text = "峰值 ${if (peakBps > 0.0) "${readableSize(peakBps.toLong())}/s" else "—"}",
                style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                color = colors.onSurfaceVariant,
                maxLines = 1,
            )
        }
    }
}

@Composable
private fun ThroughputWaveform(
    samples: List<ThroughputSample>,
    dlColor: Color,
    ulColor: Color,
    modifier: Modifier = Modifier,
) {
    val colors = MaterialTheme.colorScheme
    val gridColor = colors.outlineVariant.copy(alpha = 0.35f)
    Canvas(
        modifier = modifier
            .clip(RoundedCornerShape(10.dp))
            .background(colors.surfaceContainerHighest.copy(alpha = 0.32f)),
    ) {
        val w = size.width
        val h = size.height
        val padY = 8.dp.toPx()
        val usableH = (h - padY * 2).coerceAtLeast(1f)
        for (i in 1..2) {
            val y = padY + usableH * i / 3f
            drawLine(gridColor, Offset(0f, y), Offset(w, y), strokeWidth = 1f)
        }
        if (samples.size < 2) return@Canvas
        val peak = max(1024.0, samples.maxOf { max(it.downloadBps, it.uploadBps) })
        fun drawSeries(values: List<Double>, lineColor: Color) {
            val line = Path()
            val area = Path()
            val stepX = w / (values.size - 1).coerceAtLeast(1)
            values.forEachIndexed { idx, v ->
                val x = idx * stepX
                val y = h - padY - (v / peak).toFloat().coerceIn(0f, 1f) * usableH
                if (idx == 0) {
                    line.moveTo(x, y)
                    area.moveTo(x, h)
                    area.lineTo(x, y)
                } else {
                    line.lineTo(x, y)
                    area.lineTo(x, y)
                }
            }
            area.lineTo(w, h)
            area.close()
            drawPath(area, Brush.verticalGradient(listOf(lineColor.copy(alpha = 0.22f), Color.Transparent)))
            drawPath(line, color = lineColor, style = Stroke(width = 2.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
        }
        drawSeries(samples.map { it.uploadBps }, ulColor)
        drawSeries(samples.map { it.downloadBps }, dlColor)
    }
}

@Composable
private fun DiagnosticLatencyRow(label: String, tag: String, latencyMs: Double, error: String) {
    val colors = MaterialTheme.colorScheme
    Row(
        modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.dp)) {
            Text(label, style = MaterialTheme.typography.bodySmall, color = colors.onSurface, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(tag, style = MaterialTheme.typography.labelSmall, color = colors.onSurfaceVariant, maxLines = 1)
        }
        Text(
            text = if (error.isNotBlank()) "超时" else String.format(Locale.ROOT, "%.1f ms", latencyMs),
            style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold, fontFeatureSettings = "tnum"),
            color = if (error.isNotBlank()) colors.error else if (latencyMs < 60.0) FilewayTheme.status.success else colors.onSurface,
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun DiagnosticsTrafficStatsCard(
    stats: TailscaleTrafficSnapshot,
    onRequestClear: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val todayKey = remember(stats.dayKey) { stats.dayKey.ifBlank { defaultDayKey() } }
    var period by rememberSaveable { mutableStateOf(TailscaleTrafficPeriod.LAST_7_DAYS) }
    var customStart by rememberSaveable { mutableStateOf(shiftDate(todayKey, -6)) }
    var customEnd by rememberSaveable { mutableStateOf(todayKey) }
    var showRangePicker by remember { mutableStateOf(false) }

    val periods = remember {
        listOf(
            TailscaleTrafficPeriod.SESSION to "本次",
            TailscaleTrafficPeriod.TODAY to "今日",
            TailscaleTrafficPeriod.LAST_7_DAYS to "近7天",
            TailscaleTrafficPeriod.MONTH to "本月",
            TailscaleTrafficPeriod.CUSTOM to "自定义",
            TailscaleTrafficPeriod.TOTAL to "累计",
        )
    }
    val breakdown = remember(stats, period, customStart, customEnd, todayKey) {
        when (period) {
            TailscaleTrafficPeriod.CUSTOM -> stats.forDateRange(customStart, customEnd)
            TailscaleTrafficPeriod.LAST_7_DAYS -> stats.last7Days(todayKey)
            else -> stats.forPeriod(period)
        }
    }
    val dailySeries = remember(stats, period, customStart, customEnd, todayKey) {
        when (period) {
            TailscaleTrafficPeriod.LAST_7_DAYS -> stats.dailyPoints(shiftDate(todayKey, -6), todayKey)
            TailscaleTrafficPeriod.CUSTOM -> stats.dailyPoints(customStart, customEnd)
            TailscaleTrafficPeriod.MONTH -> {
                val monthStart = todayKey.take(7) + "-01"
                stats.dailyPoints(monthStart, todayKey)
            }
            else -> emptyList()
        }
    }

    val directColor = FilewayTheme.status.success
    val customColor = colors.primary
    val officialColor = FilewayTheme.status.warning
    val relayColor = Color(0xFF0EA5E9)

    FilewaySettingsCard(Modifier.fillMaxWidth(), shape = RoundedCornerShape(14.dp)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = "分渠道流量统计",
                    style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                    color = colors.onSurface,
                    modifier = Modifier.weight(1f),
                )
                if (stats.total.totalBytes > 0L) {
                    FilewayTextButton(
                        onClick = onRequestClear,
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                    ) {
                        Text("清零", style = MaterialTheme.typography.labelSmall, color = colors.onSurfaceVariant)
                    }
                }
            }

            // Period selector
            Row(
                modifier = Modifier.fillMaxWidth()
                    .clip(RoundedCornerShape(10.dp))
                    .background(colors.surfaceContainerHighest.copy(alpha = 0.55f))
                    .padding(3.dp),
                horizontalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                periods.forEach { (item, label) ->
                    val selected = period == item
                    Box(
                        modifier = Modifier.weight(1f)
                            .clip(RoundedCornerShape(7.dp))
                            .background(if (selected) colors.surface else Color.Transparent)
                            .clickable(role = Role.Tab) {
                                period = item
                                if (item == TailscaleTrafficPeriod.CUSTOM) showRangePicker = true
                            }
                            .padding(vertical = 6.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = label,
                            style = MaterialTheme.typography.labelSmall.copy(
                                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                            ),
                            color = if (selected) colors.primary else colors.onSurfaceVariant,
                            maxLines = 1,
                        )
                    }
                }
            }

            if (period == TailscaleTrafficPeriod.CUSTOM) {
                Surface(
                    onClick = { showRangePicker = true },
                    shape = RoundedCornerShape(9.dp),
                    color = colors.primaryContainer.copy(alpha = 0.45f),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text(
                            text = "$customStart  ~  $customEnd",
                            style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Medium, fontFeatureSettings = "tnum"),
                            color = colors.primary,
                        )
                        Text("选择日期", style = MaterialTheme.typography.labelSmall, color = colors.primary)
                    }
                }
            }

            if (dailySeries.size >= 2) {
                DailyStackedBarChart(
                    points = dailySeries,
                    directColor = directColor,
                    customColor = customColor,
                    officialColor = officialColor,
                    relayColor = relayColor,
                    modifier = Modifier.fillMaxWidth().height(76.dp),
                )
            }

            val rows = buildList {
                add(Triple(TailscaleTrafficChannel.DIRECT, "P2P 直连", directColor))
                add(Triple(TailscaleTrafficChannel.CUSTOM_DERP, "自建 DERP", customColor))
                add(Triple(TailscaleTrafficChannel.OFFICIAL_DERP, "官方 DERP", officialColor))
                if (breakdown.peerRelay.totalBytes > 0L) {
                    add(Triple(TailscaleTrafficChannel.PEER_RELAY, "节点中继", relayColor))
                }
            }
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                rows.forEach { (channel, label, tint) ->
                    val totals = breakdown.forChannel(channel)
                    val share = breakdown.shareOf(channel)
                    val pct = (share * 100f).toInt()
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Box(Modifier.size(7.dp).clip(CircleShape).background(tint))
                            Text(label, style = MaterialTheme.typography.bodySmall, color = colors.onSurface, modifier = Modifier.weight(1f))
                            Text(
                                text = "↓ ${readableSize(totals.rxBytes)}  ↑ ${readableSize(totals.txBytes)}",
                                style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                                color = colors.onSurfaceVariant,
                            )
                            Text(
                                text = if (breakdown.totalBytes > 0L) "$pct%" else "—",
                                style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Medium, fontFeatureSettings = "tnum"),
                                color = colors.onSurfaceVariant,
                                modifier = Modifier.widthIn(min = 28.dp),
                            )
                        }
                        Box(
                            modifier = Modifier.fillMaxWidth().height(4.dp)
                                .clip(CircleShape)
                                .background(colors.surfaceContainerHighest.copy(alpha = 0.65f)),
                        ) {
                            if (share > 0f) {
                                Box(Modifier.fillMaxWidth(share).fillMaxHeight().clip(CircleShape).background(tint))
                            }
                        }
                    }
                }
            }

            HorizontalDivider(color = colors.outlineVariant.copy(alpha = 0.35f))
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text("本周期合计", style = MaterialTheme.typography.labelSmall, color = colors.onSurfaceVariant, modifier = Modifier.weight(1f))
                Text(
                    text = "↓ ${readableSize(breakdown.totalRxBytes)} · ↑ ${readableSize(breakdown.totalTxBytes)}",
                    style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold, fontFeatureSettings = "tnum"),
                    color = colors.onSurface,
                )
            }
        }
    }

    if (showRangePicker) {
        val pickerState = rememberDateRangePickerState(
            initialSelectedStartDateMillis = dayKeyToUtcMillis(customStart),
            initialSelectedEndDateMillis = dayKeyToUtcMillis(customEnd),
        )
        DatePickerDialog(
            onDismissRequest = { showRangePicker = false },
            confirmButton = {
                FilewayTextButton({
                    val s = pickerState.selectedStartDateMillis
                    val e = pickerState.selectedEndDateMillis ?: s
                    if (s != null && e != null) {
                        customStart = utcMillisToDayKey(minOf(s, e))
                        customEnd = utcMillisToDayKey(maxOf(s, e))
                    }
                    showRangePicker = false
                }) { Text("确定") }
            },
            dismissButton = {
                FilewayTextButton({ showRangePicker = false }) { Text("取消") }
            },
        ) {
            DateRangePicker(state = pickerState, modifier = Modifier.weight(1f, fill = false))
        }
    }
}

@Composable
private fun DailyStackedBarChart(
    points: List<Pair<String, PeriodTrafficBreakdown>>,
    directColor: Color,
    customColor: Color,
    officialColor: Color,
    relayColor: Color,
    modifier: Modifier = Modifier,
) {
    val colors = MaterialTheme.colorScheme
    val maxBytes = remember(points) { max(1L, points.maxOf { it.second.totalBytes }) }
    val track = colors.surfaceContainerHighest.copy(alpha = 0.45f)
    Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Canvas(Modifier.fillMaxWidth().weight(1f)) {
            val count = points.size.coerceAtLeast(1)
            val gap = (if (count > 14) 2.dp else 6.dp).toPx()
            val barW = ((size.width - gap * (count - 1)) / count).coerceAtLeast(2f)
            points.forEachIndexed { idx, (_, item) ->
                val x = idx * (barW + gap)
                drawRoundRect(
                    color = track,
                    topLeft = Offset(x, 0f),
                    size = Size(barW, size.height),
                    cornerRadius = CornerRadius(4.dp.toPx(), 4.dp.toPx()),
                )
                if (item.totalBytes > 0L) {
                    val totalH = (item.totalBytes.toFloat() / maxBytes.toFloat()).coerceIn(0.06f, 1f) * size.height
                    var yCursor = size.height
                    val segments = listOf(
                        directColor to item.direct.totalBytes,
                        customColor to item.customDerp.totalBytes,
                        officialColor to item.officialDerp.totalBytes,
                        relayColor to item.peerRelay.totalBytes,
                    )
                    segments.forEach { (c, bytes) ->
                        if (bytes > 0L) {
                            val h = (bytes.toFloat() / item.totalBytes.toFloat()) * totalH
                            yCursor -= h
                            drawRect(color = c, topLeft = Offset(x, yCursor), size = Size(barW, h))
                        }
                    }
                }
            }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(points.first().first.drop(5), style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"), color = colors.onSurfaceVariant)
            Text(points.last().first.drop(5), style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"), color = colors.onSurfaceVariant)
        }
    }
}

private fun shiftDate(dayKey: String, deltaDays: Int): String {
    val fmt = SimpleDateFormat("yyyy-MM-dd", Locale.ROOT)
    val cal = Calendar.getInstance()
    runCatching { fmt.parse(dayKey) }.getOrNull()?.let { cal.time = it }
    cal.add(Calendar.DAY_OF_YEAR, deltaDays)
    return fmt.format(cal.time)
}

private fun dayKeyToUtcMillis(dayKey: String): Long? = try {
    SimpleDateFormat("yyyy-MM-dd", Locale.ROOT).apply { timeZone = TimeZone.getTimeZone("UTC") }.parse(dayKey)?.time
} catch (_: Exception) {
    null
}

private fun utcMillisToDayKey(millis: Long): String =
    SimpleDateFormat("yyyy-MM-dd", Locale.ROOT).apply { timeZone = TimeZone.getTimeZone("UTC") }.format(Date(millis))
