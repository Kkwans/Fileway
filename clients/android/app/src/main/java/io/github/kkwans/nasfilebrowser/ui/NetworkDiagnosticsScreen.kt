package io.github.kkwans.nasfilebrowser.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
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
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.kkwans.nasfilebrowser.R
import io.github.kkwans.nasfilebrowser.app.ClientModel
import io.github.kkwans.nasfilebrowser.core.LinkQualityTier
import io.github.kkwans.nasfilebrowser.core.LiveTrafficPoint
import io.github.kkwans.nasfilebrowser.core.LiveTrafficWindow
import io.github.kkwans.nasfilebrowser.core.NetworkSpeedTestState
import io.github.kkwans.nasfilebrowser.core.NetworkState
import io.github.kkwans.nasfilebrowser.core.PeriodTrafficBreakdown
import io.github.kkwans.nasfilebrowser.core.SpeedTestPhase
import io.github.kkwans.nasfilebrowser.core.SpeedTestPreset
import io.github.kkwans.nasfilebrowser.core.TailscaleTrafficChannel
import io.github.kkwans.nasfilebrowser.core.TailscaleTrafficPeriod
import io.github.kkwans.nasfilebrowser.core.TailscaleTrafficSnapshot
import io.github.kkwans.nasfilebrowser.core.ThroughputSample
import io.github.kkwans.nasfilebrowser.core.buildLiveTrafficWindowView
import io.github.kkwans.nasfilebrowser.core.defaultDayKey
import io.github.kkwans.nasfilebrowser.core.formatClockTime
import io.github.kkwans.nasfilebrowser.core.p2pConnectionInsight
import io.github.kkwans.nasfilebrowser.core.peerQualityTier
import io.github.kkwans.nasfilebrowser.core.resolveLinkQualityTier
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
import kotlin.math.roundToInt

/** Dedicated secondary page: ranked link tier + latency probe + TAK-style interactive speedtest + 7-day/custom traffic stats. */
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
    val liveTrafficPoints by model.liveTrafficPoints.collectAsStateWithLifecycle()
    val liveTrafficSupported by model.liveTrafficSupported.collectAsStateWithLifecycle()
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
            // 1. Rebuilt top card: tier badge + independent "测延迟" button + 6-tier quality ladder + 3-column metrics
            DiagnosticsRouteCard(
                connected = state.connected,
                activeTransport = activeTransport,
                network = network,
                speedTest = speedTest,
                retryingP2p = retryDirect.running,
                onTestLatency = model::startNetworkLatencyTest,
                onRetryP2p = model::retryTailscaleDirect,
            )

            // 2. TAK-style Download / Upload throughput speedtest + interactive hoverable waveform
            ThroughputSpeedTestCard(
                state = speedTest,
                connected = state.connected,
                onStart = model::startNetworkSpeedTest,
                onStop = model::stopNetworkSpeedTest,
            )

            // 3. Live real-time app traffic monitor (1s rolling RX/TX waveform with clock timestamps & adjustable window)
            LiveTrafficMonitorCard(
                activeTransport = activeTransport,
                connected = state.connected,
                network = network,
                livePoints = liveTrafficPoints,
                supported = liveTrafficSupported,
            )

            // 4. Per-channel traffic statistics with Today / 7 Days / Month / Custom Range / Total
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
    onTestLatency: () -> Unit,
    onRetryP2p: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val isTailnet = activeTransport == ConnectionMode.TAILNET
    val tier = resolveLinkQualityTier(connected, activeTransport, network)
    val accent = tier?.accentColor() ?: colors.outlineVariant
    val routeTitle = when {
        !connected -> "未连接服务器"
        isTailnet -> tier?.fullLabel ?: (network.shortChannelTag?.takeIf { it.isNotBlank() }?.let { "Tailscale · $it" } ?: "Tailscale")
        else -> LinkQualityTier.LOCAL_LAN.fullLabel
    }
    val insight = speedTest.p2pInsight.ifBlank {
        p2pConnectionInsight(activeTransport, network, speedTest.serverPingMs, speedTest.serverJitterMs)
    }
    val pingBusy = speedTest.latencyRunning || (speedTest.running && speedTest.phase == SpeedTestPhase.LATENCY)

    FilewaySettingsCard(Modifier.fillMaxWidth(), shape = RoundedCornerShape(14.dp)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            // Header row: Left title + badge, Right compact "测延迟" button (no wasted right whitespace)
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Box(Modifier.size(8.dp).clip(CircleShape).background(accent))
                Row(
                    modifier = Modifier.weight(1f),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        text = routeTitle,
                        style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                        color = colors.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (tier != null) {
                        Surface(
                            shape = RoundedCornerShape(6.dp),
                            color = accent.copy(alpha = 0.13f),
                        ) {
                            Text(
                                text = tier.qualityBadge,
                                style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                                color = accent,
                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                                maxLines = 1,
                            )
                        }
                    }
                }
                if (isTailnet && network.connected && !network.forceCustomDerp) {
                    Surface(
                        onClick = onRetryP2p,
                        enabled = !retryingP2p && !speedTest.running,
                        shape = RoundedCornerShape(9.dp),
                        color = colors.surfaceContainerHighest.copy(alpha = 0.65f),
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 9.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            if (retryingP2p) {
                                CircularProgressIndicator(Modifier.size(12.dp), strokeWidth = 1.6.dp)
                            }
                            Text(
                                text = if (retryingP2p) "打洞中" else "重试 P2P",
                                style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Medium),
                                color = colors.onSurface,
                                maxLines = 1,
                            )
                        }
                    }
                }
                Surface(
                    onClick = onTestLatency,
                    enabled = connected && !pingBusy && !speedTest.running,
                    shape = RoundedCornerShape(9.dp),
                    color = colors.primary.copy(alpha = if (connected && !speedTest.running) 0.12f else 0.06f),
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 11.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(5.dp),
                    ) {
                        if (pingBusy) {
                            CircularProgressIndicator(Modifier.size(12.dp), strokeWidth = 1.6.dp, color = colors.primary)
                        }
                        Text(
                            text = if (pingBusy) "探测中" else "测延迟",
                            style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                            color = if (connected && !speedTest.running) colors.primary else colors.onSurfaceVariant,
                            maxLines = 1,
                        )
                    }
                }
            }

            Text(
                text = insight,
                style = MaterialTheme.typography.bodySmall,
                color = colors.onSurfaceVariant,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )

            // 6-tier quality ladder (ranked best -> worst with color distinction)
            LinkQualityLadderStrip(activeTier = tier)

            // Full-width 3-column metrics strip
            Surface(
                shape = RoundedCornerShape(10.dp),
                color = colors.surfaceContainerHighest.copy(alpha = 0.44f),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    RouteMetricColumn(
                        label = "NAS 延迟",
                        value = speedTest.serverPingMs?.let { String.format(Locale.ROOT, "%.1f ms", it) } ?: "—",
                        valueColor = when {
                            speedTest.serverPingMs == null -> colors.onSurfaceVariant
                            speedTest.serverPingMs < 40.0 -> FilewayTheme.status.success
                            speedTest.serverPingMs < 120.0 -> colors.onSurface
                            else -> FilewayTheme.status.warning
                        },
                        modifier = Modifier.weight(1f),
                    )
                    VerticalDivider(Modifier.height(26.dp), color = colors.outlineVariant.copy(alpha = 0.45f))
                    RouteMetricColumn(
                        label = "网络抖动",
                        value = speedTest.serverJitterMs?.let { String.format(Locale.ROOT, "%.1f ms", it) } ?: "—",
                        valueColor = colors.onSurface,
                        modifier = Modifier.weight(1f),
                    )
                    VerticalDivider(Modifier.height(26.dp), color = colors.outlineVariant.copy(alpha = 0.45f))
                    RouteMetricColumn(
                        label = "通道等级",
                        value = tier?.let { "${it.rank}/6 ${it.qualityBadge}" } ?: "未连接",
                        valueColor = tier?.accentColor() ?: colors.onSurfaceVariant,
                        modifier = Modifier.weight(1f),
                    )
                }
            }
        }
    }
}

@Composable
private fun RouteMetricColumn(
    label: String,
    value: String,
    valueColor: Color,
    modifier: Modifier = Modifier,
) {
    val colors = MaterialTheme.colorScheme
    Column(
        modifier = modifier.padding(horizontal = 6.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        Text(label, style = MaterialTheme.typography.labelSmall, color = colors.onSurfaceVariant, maxLines = 1)
        Text(
            text = value,
            style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold, fontFeatureSettings = "tnum"),
            color = valueColor,
            maxLines = 1,
        )
    }
}

@Composable
private fun LinkQualityLadderStrip(activeTier: LinkQualityTier?) {
    val colors = MaterialTheme.colorScheme
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        LinkQualityTier.entries.forEach { item ->
            val selected = activeTier == item
            val tint = item.accentColor()
            Column(
                modifier = Modifier.weight(1f),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(if (selected) 5.dp else 3.dp)
                        .clip(CircleShape)
                        .background(
                            if (selected) tint else tint.copy(alpha = 0.22f),
                        ),
                )
                Text(
                    text = item.ladderLabel(),
                    style = MaterialTheme.typography.labelSmall.copy(
                        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                    ),
                    color = if (selected) tint else colors.onSurfaceVariant.copy(alpha = 0.65f),
                    maxLines = 1,
                )
            }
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

            // Dual Download / Upload metric tiles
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

            // Interactive TAK-style waveform with tap/drag scrubbing tooltip
            InteractiveThroughputWaveform(
                samples = state.samples,
                dlColor = dlColor,
                ulColor = ulColor,
                modifier = Modifier.fillMaxWidth(),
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

            // Preserved Tailscale peer & DERP latency details (sorted best -> worst tier)
            val ts = state.tailscaleLatency
            if (ts != null && (ts.peers.isNotEmpty() || ts.derps.isNotEmpty())) {
                HorizontalDivider(color = colors.outlineVariant.copy(alpha = 0.4f))
                Text(
                    text = "节点延迟详情",
                    style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Medium),
                    color = colors.onSurface,
                )
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    ts.peers
                        .sortedBy { peerQualityTier(it.mode, it.directKind, it.relayCustom).rank }
                        .forEach { peer ->
                            val title = peer.nodeName.ifBlank { peer.ip }
                            val tier = peerQualityTier(peer.mode, peer.directKind, peer.relayCustom)
                            val tag = when (peer.mode) {
                                "direct" -> tier.fullLabel
                                "peer-relay" -> "Peer Relay"
                                "derp" -> {
                                    val kind = if (peer.relayCustom) "自建 DERP" else "官方 DERP"
                                    val region = peer.relayName.ifBlank { peer.relayCode }
                                    if (region.isNotBlank()) "$kind · $region" else kind
                                }
                                else -> "对端"
                            }
                            DiagnosticLatencyRow(title, tag, peer.latencyMs, peer.error, tier.accentColor())
                        }
                    ts.derps.forEach { derp ->
                        val tint = if (derp.custom) LinkQualityTier.CUSTOM_DERP.accentColor() else LinkQualityTier.OFFICIAL_DERP.accentColor()
                        DiagnosticLatencyRow(
                            label = derp.name.ifBlank { derp.code },
                            tag = if (derp.custom) "自建中转" else "官方中转",
                            latencyMs = derp.latencyMs,
                            error = derp.error,
                            tagColor = tint,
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

private fun formatRateCompact(bps: Double): String {
    if (bps < 1.0) return "0 KB/s"
    val kbps = bps / 1024.0
    if (kbps < 100.0) return String.format(Locale.ROOT, "%.1f KB/s", kbps)
    if (kbps < 1024.0) return String.format(Locale.ROOT, "%.0f KB/s", kbps)
    val mbps = kbps / 1024.0
    return String.format(Locale.ROOT, "%.1f MB/s", mbps)
}

@Composable
private fun InteractiveThroughputWaveform(
    samples: List<ThroughputSample>,
    dlColor: Color,
    ulColor: Color,
    modifier: Modifier = Modifier,
    heightDp: androidx.compose.ui.unit.Dp = 112.dp,
    timeLabelFormatter: (ThroughputSample) -> String = { String.format(Locale.ROOT, "+%.1fs", it.elapsedMs / 1000.0) },
    xAxisLabels: List<String> = emptyList(),
    resetSelectionKey: Any? = samples.size,
    onSelectionChanged: ((Boolean) -> Unit)? = null,
) {
    val colors = MaterialTheme.colorScheme
    val gridColor = colors.outlineVariant.copy(alpha = 0.35f)
    val density = LocalDensity.current
    var selectedIdx by remember(resetSelectionKey) { mutableStateOf<Int?>(null) }
    var chartSize by remember { mutableStateOf(IntSize.Zero) }
    var tooltipSize by remember { mutableStateOf(IntSize.Zero) }
    val peak = remember(samples) { max(1024.0, samples.maxOfOrNull { max(it.downloadBps, it.uploadBps) } ?: 1024.0) }
    val safeSelectedIdx = selectedIdx?.takeIf { samples.size >= 2 }?.coerceIn(0, samples.lastIndex)

    LaunchedEffect(safeSelectedIdx != null) {
        onSelectionChanged?.invoke(safeSelectedIdx != null)
    }

    fun indexForX(x: Float): Int? {
        if (samples.size < 2 || chartSize.width <= 0) return null
        val frac = (x / chartSize.width.toFloat()).coerceIn(0f, 1f)
        return (frac * (samples.size - 1)).roundToInt().coerceIn(0, samples.lastIndex)
    }

    Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(heightDp)
                .clip(RoundedCornerShape(10.dp))
                .background(colors.surfaceContainerHighest.copy(alpha = 0.32f))
                .onSizeChanged { chartSize = it }
                .pointerInput(samples.size) {
                    detectTapGestures { offset ->
                        val next = indexForX(offset.x)
                        selectedIdx = if (next == selectedIdx) null else next
                    }
                }
                .pointerInput(samples.size) {
                    detectHorizontalDragGestures(
                        onDragStart = { offset -> selectedIdx = indexForX(offset.x) },
                        onHorizontalDrag = { change, _ ->
                            change.consume()
                            selectedIdx = indexForX(change.position.x)
                        },
                    )
                },
        ) {
            Canvas(Modifier.fillMaxSize()) {
                val w = size.width
                val h = size.height
                val padY = 12.dp.toPx()
                val usableH = (h - padY * 2).coerceAtLeast(1f)
                for (i in 1..2) {
                    val y = padY + usableH * i / 3f
                    drawLine(gridColor, Offset(0f, y), Offset(w, y), strokeWidth = 1f)
                }
                if (samples.size < 2) return@Canvas
                val stepX = w / (samples.size - 1).coerceAtLeast(1)

                fun drawSeries(values: List<Double>, lineColor: Color) {
                    val line = Path()
                    val area = Path()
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

                safeSelectedIdx?.let { idx ->
                    val sample = samples[idx]
                    val x = idx * stepX
                    drawLine(
                        color = colors.onSurfaceVariant.copy(alpha = 0.45f),
                        start = Offset(x, 0f),
                        end = Offset(x, h),
                        strokeWidth = 1.2.dp.toPx(),
                    )
                    if (sample.uploadBps > 0.0) {
                        val yUl = h - padY - (sample.uploadBps / peak).toFloat().coerceIn(0f, 1f) * usableH
                        drawCircle(color = Color.White, radius = 5.5.dp.toPx(), center = Offset(x, yUl))
                        drawCircle(color = ulColor, radius = 3.6.dp.toPx(), center = Offset(x, yUl))
                    }
                    if (sample.downloadBps > 0.0) {
                        val yDl = h - padY - (sample.downloadBps / peak).toFloat().coerceIn(0f, 1f) * usableH
                        drawCircle(color = Color.White, radius = 5.5.dp.toPx(), center = Offset(x, yDl))
                        drawCircle(color = dlColor, radius = 3.6.dp.toPx(), center = Offset(x, yDl))
                    }
                    if (sample.downloadBps <= 0.0 && sample.uploadBps <= 0.0) {
                        val yZero = h - padY
                        drawCircle(color = Color.White, radius = 4.5.dp.toPx(), center = Offset(x, yZero))
                        drawCircle(color = colors.onSurfaceVariant, radius = 2.8.dp.toPx(), center = Offset(x, yZero))
                    }
                }
            }

            // Peak scale label (hidden while scrubbing so tooltip never overlaps)
            if (samples.size >= 2 && safeSelectedIdx == null) {
                Text(
                    text = "峰值 ${formatRateCompact(peak)}",
                    style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                    color = colors.onSurfaceVariant.copy(alpha = 0.72f),
                    modifier = Modifier.align(Alignment.TopStart).padding(horizontal = 8.dp, vertical = 4.dp),
                )
            }

            // Interactive floating tooltip pill: KB/s or MB/s only, simultaneous DL + UL when both active
            safeSelectedIdx?.let { idx ->
                val sample = samples[idx]
                val hasDl = sample.downloadBps > 0.0
                val hasUl = sample.uploadBps > 0.0
                val borderColor = when {
                    hasDl && hasUl -> colors.primary.copy(alpha = 0.35f)
                    hasDl -> dlColor.copy(alpha = 0.35f)
                    hasUl -> ulColor.copy(alpha = 0.35f)
                    else -> colors.outlineVariant.copy(alpha = 0.45f)
                }
                val timeText = timeLabelFormatter(sample)
                val stepX = if (samples.size > 1) chartSize.width.toFloat() / (samples.size - 1) else 0f
                val targetX = (idx * stepX - tooltipSize.width / 2f).roundToInt()
                val marginPx = with(density) { 6.dp.roundToPx() }
                val clampedX = targetX.coerceIn(marginPx, max(marginPx, chartSize.width - tooltipSize.width - marginPx))
                val topPx = with(density) { 6.dp.roundToPx() }

                Surface(
                    modifier = Modifier
                        .onSizeChanged { tooltipSize = it }
                        .offset { IntOffset(clampedX, topPx) }
                        .shadow(4.dp, RoundedCornerShape(8.dp)),
                    shape = RoundedCornerShape(8.dp),
                    color = colors.surface.copy(alpha = 0.96f),
                    border = BorderStroke(0.6.dp, borderColor),
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(7.dp),
                    ) {
                        Text(
                            text = timeText,
                            style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                            color = colors.onSurfaceVariant,
                            maxLines = 1,
                        )
                        if (hasDl) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(3.dp),
                            ) {
                                Box(Modifier.size(6.dp).clip(CircleShape).background(dlColor))
                                Text(
                                    text = "↓ ${formatRateCompact(sample.downloadBps)}",
                                    style = MaterialTheme.typography.labelSmall.copy(
                                        fontWeight = FontWeight.SemiBold,
                                        fontFeatureSettings = "tnum",
                                    ),
                                    color = colors.onSurface,
                                    maxLines = 1,
                                )
                            }
                        }
                        if (hasUl) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(3.dp),
                            ) {
                                Box(Modifier.size(6.dp).clip(CircleShape).background(ulColor))
                                Text(
                                    text = "↑ ${formatRateCompact(sample.uploadBps)}",
                                    style = MaterialTheme.typography.labelSmall.copy(
                                        fontWeight = FontWeight.SemiBold,
                                        fontFeatureSettings = "tnum",
                                    ),
                                    color = colors.onSurface,
                                    maxLines = 1,
                                )
                            }
                        }
                        if (!hasDl && !hasUl) {
                            Text(
                                text = "0 KB/s",
                                style = MaterialTheme.typography.labelSmall.copy(
                                    fontWeight = FontWeight.Medium,
                                    fontFeatureSettings = "tnum",
                                ),
                                color = colors.onSurfaceVariant,
                                maxLines = 1,
                            )
                        }
                    }
                }
            }
        }

        if (xAxisLabels.isNotEmpty()) {
            Row(
                modifier = Modifier.fillMaxWidth().height(15.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                xAxisLabels.forEach { label ->
                    Text(
                        text = label,
                        style = MaterialTheme.typography.labelSmall.copy(
                            fontSize = 10.sp,
                            fontFeatureSettings = "tnum",
                        ),
                        color = colors.onSurfaceVariant.copy(alpha = 0.68f),
                        maxLines = 1,
                    )
                }
            }
        }

        // Constant-height footer row so spacing above the action button NEVER jumps on hover
        Row(
            modifier = Modifier.fillMaxWidth().height(18.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    Box(Modifier.size(6.dp).clip(CircleShape).background(dlColor))
                    Text("下载", style = MaterialTheme.typography.labelSmall, color = colors.onSurfaceVariant)
                }
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    Box(Modifier.size(6.dp).clip(CircleShape).background(ulColor))
                    Text("上传", style = MaterialTheme.typography.labelSmall, color = colors.onSurfaceVariant)
                }
            }
            Text(
                text = when {
                    samples.size < 2 -> ""
                    safeSelectedIdx != null -> "再次点击收起"
                    else -> "点击或拖动曲线查看速率"
                },
                style = MaterialTheme.typography.labelSmall,
                color = colors.onSurfaceVariant.copy(alpha = 0.7f),
                maxLines = 1,
            )
        }
    }
}

@Composable
private fun LiveTrafficMonitorCard(
    activeTransport: ConnectionMode?,
    connected: Boolean,
    network: NetworkState,
    livePoints: List<LiveTrafficPoint>,
    supported: Boolean,
) {
    val colors = MaterialTheme.colorScheme
    val dlColor = colors.primary
    val ulColor = Color(0xFF0EA5E9)
    val tier = resolveLinkQualityTier(connected, activeTransport, network)
    val accent = tier?.accentColor() ?: colors.outlineVariant
    var paused by rememberSaveable { mutableStateOf(false) }
    var inspecting by remember { mutableStateOf(false) }
    var window by rememberSaveable { mutableStateOf(LiveTrafficWindow.M1) }
    var frozenPoints by remember { mutableStateOf<List<LiveTrafficPoint>?>(null) }

    val freezeActive = paused || inspecting
    LaunchedEffect(freezeActive) {
        if (freezeActive) {
            if (frozenPoints == null) frozenPoints = livePoints
        } else {
            frozenPoints = null
        }
    }

    val activeSource = if (freezeActive && frozenPoints != null) frozenPoints!! else livePoints
    val view = remember(activeSource, window) {
        buildLiveTrafficWindowView(activeSource, window)
    }
    val waveformSamples = remember(view.points) {
        val baseTs = view.points.firstOrNull()?.timestampMs ?: 0L
        view.points.map { pt ->
            ThroughputSample(
                elapsedMs = (pt.timestampMs - baseTs).coerceAtLeast(0L),
                phase = SpeedTestPhase.IDLE,
                downloadBps = pt.downloadBps,
                uploadBps = pt.uploadBps,
                timestampMs = pt.timestampMs,
            )
        }
    }
    val xAxisLabels = remember(view.points) {
        if (view.points.size < 2) emptyList()
        else {
            val first = formatClockTime(view.points.first().timestampMs)
            val mid = formatClockTime(view.points[view.points.size / 2].timestampMs)
            val last = formatClockTime(view.points.last().timestampMs)
            listOf(first, mid, last)
        }
    }
    val latest = view.points.lastOrNull()

    FilewaySettingsCard(Modifier.fillMaxWidth(), shape = RoundedCornerShape(14.dp)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    text = "实时流量监控",
                    style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                    color = colors.onSurface,
                    modifier = Modifier.weight(1f),
                )
                if (tier != null) {
                    Surface(
                        shape = RoundedCornerShape(6.dp),
                        color = accent.copy(alpha = 0.12f),
                    ) {
                        Text(
                            text = tier.shortLabel,
                            style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Medium),
                            color = accent,
                            modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp),
                            maxLines = 1,
                        )
                    }
                }
                Surface(
                    onClick = { paused = !paused },
                    shape = RoundedCornerShape(8.dp),
                    color = colors.surfaceContainerHighest.copy(alpha = 0.65f),
                ) {
                    Text(
                        text = if (paused) "继续" else "暂停",
                        style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Medium),
                        color = colors.onSurface,
                        modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp),
                        maxLines = 1,
                    )
                }
            }

            if (!supported) {
                Text(
                    text = "当前设备不支持应用级实时流量采样",
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.onSurfaceVariant,
                )
            } else {
                // 6-step time window selector matching TAK and the history card below
                Row(
                    modifier = Modifier.fillMaxWidth()
                        .clip(RoundedCornerShape(10.dp))
                        .background(colors.surfaceContainerHighest.copy(alpha = 0.55f))
                        .padding(3.dp),
                    horizontalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    LiveTrafficWindow.entries.forEach { item ->
                        val selected = window == item
                        Box(
                            modifier = Modifier.weight(1f)
                                .clip(RoundedCornerShape(7.dp))
                                .background(if (selected) colors.surface else Color.Transparent)
                                .clickable(role = Role.Tab) { window = item }
                                .padding(vertical = 6.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                text = item.label,
                                style = MaterialTheme.typography.labelSmall.copy(
                                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                                ),
                                color = if (selected) colors.primary else colors.onSurfaceVariant,
                                maxLines = 1,
                            )
                        }
                    }
                }

                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Surface(
                        modifier = Modifier.weight(1f),
                        shape = RoundedCornerShape(10.dp),
                        color = colors.surfaceContainerHighest.copy(alpha = 0.42f),
                    ) {
                        Column(Modifier.padding(horizontal = 12.dp, vertical = 9.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                                Box(Modifier.size(6.dp).clip(CircleShape).background(dlColor))
                                Text("实时下载", style = MaterialTheme.typography.labelSmall, color = colors.onSurfaceVariant)
                            }
                            Text(
                                text = formatRateCompact(latest?.downloadBps ?: 0.0),
                                style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold, fontFeatureSettings = "tnum"),
                                color = colors.onSurface,
                                maxLines = 1,
                            )
                            Text(
                                text = "近${window.label} ${readableSize(view.windowRxBytes)}",
                                style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                                color = colors.onSurfaceVariant,
                                maxLines = 1,
                            )
                        }
                    }
                    Surface(
                        modifier = Modifier.weight(1f),
                        shape = RoundedCornerShape(10.dp),
                        color = colors.surfaceContainerHighest.copy(alpha = 0.42f),
                    ) {
                        Column(Modifier.padding(horizontal = 12.dp, vertical = 9.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                                Box(Modifier.size(6.dp).clip(CircleShape).background(ulColor))
                                Text("实时上传", style = MaterialTheme.typography.labelSmall, color = colors.onSurfaceVariant)
                            }
                            Text(
                                text = formatRateCompact(latest?.uploadBps ?: 0.0),
                                style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold, fontFeatureSettings = "tnum"),
                                color = colors.onSurface,
                                maxLines = 1,
                            )
                            Text(
                                text = "近${window.label} ${readableSize(view.windowTxBytes)}",
                                style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                                color = colors.onSurfaceVariant,
                                maxLines = 1,
                            )
                        }
                    }
                }
                InteractiveThroughputWaveform(
                    samples = waveformSamples,
                    dlColor = dlColor,
                    ulColor = ulColor,
                    heightDp = 96.dp,
                    modifier = Modifier.fillMaxWidth(),
                    timeLabelFormatter = { sample ->
                        if (sample.timestampMs > 0L) formatClockTime(sample.timestampMs)
                        else String.format(Locale.ROOT, "+%.1fs", sample.elapsedMs / 1000.0)
                    },
                    xAxisLabels = xAxisLabels,
                    resetSelectionKey = window,
                    onSelectionChanged = { inspecting = it },
                )
            }
        }
    }
}

@Composable
private fun DiagnosticLatencyRow(
    label: String,
    tag: String,
    latencyMs: Double,
    error: String,
    tagColor: Color = MaterialTheme.colorScheme.onSurfaceVariant,
) {
    val colors = MaterialTheme.colorScheme
    Row(
        modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Box(Modifier.size(6.dp).clip(CircleShape).background(tagColor))
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.dp)) {
            Text(label, style = MaterialTheme.typography.bodySmall, color = colors.onSurface, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(tag, style = MaterialTheme.typography.labelSmall, color = tagColor, maxLines = 1)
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

    val lanColor = LinkQualityTier.LOCAL_LAN.accentColor()
    val directColor = LinkQualityTier.IPV4_P2P.accentColor()
    val customColor = LinkQualityTier.CUSTOM_DERP.accentColor()
    val officialColor = LinkQualityTier.OFFICIAL_DERP.accentColor()
    val relayColor = LinkQualityTier.IPV6_P2P.accentColor()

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
                    lanColor = lanColor,
                    directColor = directColor,
                    customColor = customColor,
                    officialColor = officialColor,
                    relayColor = relayColor,
                    modifier = Modifier.fillMaxWidth(),
                )
            }

            val rows = buildList {
                add(Triple(TailscaleTrafficChannel.LOCAL_LAN, "内网直连", lanColor))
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
            DateRangePicker(
                state = pickerState,
                modifier = Modifier.weight(1f, fill = false),
                title = {
                    Text(
                        text = "选择统计时间范围",
                        style = MaterialTheme.typography.labelMedium,
                        color = colors.onSurfaceVariant,
                        modifier = Modifier.padding(start = 24.dp, end = 24.dp, top = 16.dp),
                    )
                },
                headline = {
                    val s = pickerState.selectedStartDateMillis?.let(::utcMillisToDayKey) ?: "开始日期"
                    val e = pickerState.selectedEndDateMillis?.let(::utcMillisToDayKey) ?: "结束日期"
                    Text(
                        text = "$s  ~  $e",
                        style = MaterialTheme.typography.titleSmall.copy(
                            fontWeight = FontWeight.SemiBold,
                            fontFeatureSettings = "tnum",
                        ),
                        color = colors.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(start = 24.dp, end = 24.dp, bottom = 8.dp),
                    )
                },
            )
        }
    }
}

@Composable
private fun DailyStackedBarChart(
    points: List<Pair<String, PeriodTrafficBreakdown>>,
    lanColor: Color,
    directColor: Color,
    customColor: Color,
    officialColor: Color,
    relayColor: Color,
    modifier: Modifier = Modifier,
) {
    val colors = MaterialTheme.colorScheme
    val maxBytes = remember(points) { points.maxOfOrNull { it.second.totalBytes } ?: 0L }
    val hasAnyData = maxBytes > 0L
    var selectedIdx by remember(points) { mutableStateOf<Int?>(null) }

    val baselineColor = colors.outlineVariant.copy(alpha = 0.45f)
    val guideColor = colors.outlineVariant.copy(alpha = 0.25f)
    val zeroTickColor = colors.outlineVariant.copy(alpha = 0.32f)
    val highlightBandColor = colors.primary.copy(alpha = 0.08f)

    if (!hasAnyData) {
        Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Box(
                modifier = Modifier.fillMaxWidth().height(56.dp),
                contentAlignment = Alignment.Center,
            ) {
                Canvas(Modifier.fillMaxSize()) {
                    val dash = PathEffect.dashPathEffect(floatArrayOf(6.dp.toPx(), 4.dp.toPx()), 0f)
                    val topY = 8.dp.toPx()
                    val baseY = size.height - 2.dp.toPx()
                    drawLine(
                        color = guideColor,
                        start = Offset(0f, topY),
                        end = Offset(size.width, topY),
                        strokeWidth = 0.8.dp.toPx(),
                        pathEffect = dash,
                    )
                    drawLine(
                        color = baselineColor,
                        start = Offset(0f, baseY),
                        end = Offset(size.width, baseY),
                        strokeWidth = 1.dp.toPx(),
                    )
                    val count = points.size.coerceAtLeast(1)
                    val slotW = size.width / count
                    points.indices.forEach { idx ->
                        val cx = idx * slotW + slotW / 2f
                        drawCircle(
                            color = baselineColor.copy(alpha = 0.65f),
                            radius = 1.8.dp.toPx(),
                            center = Offset(cx, baseY),
                        )
                    }
                }
                Text(
                    text = "本周期暂无流量记录",
                    style = MaterialTheme.typography.labelSmall,
                    color = colors.onSurfaceVariant.copy(alpha = 0.72f),
                )
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text(
                    text = points.first().first.drop(5).replace('-', '/'),
                    style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                    color = colors.onSurfaceVariant.copy(alpha = 0.75f),
                )
                Text(
                    text = points.last().first.drop(5).replace('-', '/'),
                    style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                    color = colors.onSurfaceVariant.copy(alpha = 0.75f),
                )
            }
        }
        return
    }

    val safeMax = max(1L, maxBytes)
    val selectedPoint = selectedIdx?.let { points.getOrNull(it) }

    Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(4.dp)) {
        // Constant-height header row so layout never jumps when selecting a day
        Row(
            modifier = Modifier.fillMaxWidth().height(20.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            if (selectedPoint != null) {
                val (dayKey, item) = selectedPoint
                val shortDay = dayKey.drop(5).replace('-', '/')
                val channels = listOf(
                    Triple("内网", lanColor, item.localLan),
                    Triple("P2P", directColor, item.direct),
                    Triple("自建", customColor, item.customDerp),
                    Triple("官方", officialColor, item.officialDerp),
                    Triple("中继", relayColor, item.peerRelay),
                ).filter { it.third.totalBytes > 0L }
                    .sortedByDescending { it.third.totalBytes }
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Text(
                        text = shortDay,
                        style = MaterialTheme.typography.labelSmall.copy(
                            fontWeight = FontWeight.SemiBold,
                            fontFeatureSettings = "tnum",
                        ),
                        color = colors.primary,
                        maxLines = 1,
                    )
                    Text(
                        text = readableSize(item.totalBytes),
                        style = MaterialTheme.typography.labelSmall.copy(
                            fontWeight = FontWeight.SemiBold,
                            fontFeatureSettings = "tnum",
                        ),
                        color = colors.onSurface,
                        maxLines = 1,
                    )
                }
                if (channels.isNotEmpty()) {
                    val primary = channels.first()
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(5.dp),
                    ) {
                        Box(Modifier.size(6.dp).clip(CircleShape).background(primary.second))
                        Text(
                            text = if (channels.size == 1) {
                                "${primary.first} ↓ ${readableSize(primary.third.rxBytes)} ↑ ${readableSize(primary.third.txBytes)}"
                            } else {
                                "↓ ${readableSize(item.totalRxBytes)} ↑ ${readableSize(item.totalTxBytes)}"
                            },
                            style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                            color = colors.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                } else {
                    Text(
                        text = "0 B",
                        style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                        color = colors.onSurfaceVariant,
                        maxLines = 1,
                    )
                }
            } else {
                Text(
                    text = "每日趋势",
                    style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Medium),
                    color = colors.onSurfaceVariant,
                    maxLines = 1,
                )
                Text(
                    text = "峰值 ${readableSize(maxBytes)}",
                    style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                    color = colors.onSurfaceVariant.copy(alpha = 0.85f),
                    maxLines = 1,
                )
            }
        }

        // Interactive slim stacked bars
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(88.dp)
                .pointerInput(points) {
                    detectTapGestures { offset ->
                        if (size.width <= 0 || points.isEmpty()) return@detectTapGestures
                        val idx = ((offset.x / size.width.toFloat()) * points.size)
                            .toInt()
                            .coerceIn(0, points.lastIndex)
                        selectedIdx = if (selectedIdx == idx) null else idx
                    }
                }
                .pointerInput(points) {
                    detectHorizontalDragGestures(
                        onDragStart = { offset ->
                            if (size.width <= 0 || points.isEmpty()) return@detectHorizontalDragGestures
                            selectedIdx = ((offset.x / size.width.toFloat()) * points.size)
                                .toInt()
                                .coerceIn(0, points.lastIndex)
                        },
                        onHorizontalDrag = { change, _ ->
                            change.consume()
                            if (size.width <= 0 || points.isEmpty()) return@detectHorizontalDragGestures
                            selectedIdx = ((change.position.x / size.width.toFloat()) * points.size)
                                .toInt()
                                .coerceIn(0, points.lastIndex)
                        },
                    )
                },
        ) {
            Canvas(Modifier.fillMaxSize()) {
                val count = points.size.coerceAtLeast(1)
                val topPad = 4.dp.toPx()
                val baseY = size.height - 2.dp.toPx()
                val plotH = (baseY - topPad).coerceAtLeast(1f)
                val dash = PathEffect.dashPathEffect(floatArrayOf(5.dp.toPx(), 4.dp.toPx()), 0f)

                // Subtle dashed top and 50% scale lines + solid baseline
                drawLine(
                    color = guideColor,
                    start = Offset(0f, topPad),
                    end = Offset(size.width, topPad),
                    strokeWidth = 0.7.dp.toPx(),
                    pathEffect = dash,
                )
                drawLine(
                    color = guideColor,
                    start = Offset(0f, topPad + plotH * 0.5f),
                    end = Offset(size.width, topPad + plotH * 0.5f),
                    strokeWidth = 0.7.dp.toPx(),
                    pathEffect = dash,
                )
                drawLine(
                    color = baselineColor,
                    start = Offset(0f, baseY),
                    end = Offset(size.width, baseY),
                    strokeWidth = 1.dp.toPx(),
                )

                val slotW = size.width / count
                val maxBarW = when {
                    count <= 7 -> 16.dp.toPx()
                    count <= 15 -> 10.dp.toPx()
                    else -> (slotW * 0.62f).coerceAtLeast(3.dp.toPx())
                }
                val barW = minOf(maxBarW, (slotW * 0.65f).coerceAtLeast(3.dp.toPx()))
                val cornerR = CornerRadius(5.dp.toPx(), 5.dp.toPx())

                points.forEachIndexed { idx, (_, item) ->
                    val slotLeft = idx * slotW
                    val barLeft = slotLeft + (slotW - barW) / 2f
                    val isSelected = selectedIdx == idx
                    val dimAlpha = if (selectedIdx != null && !isSelected) 0.45f else 1f

                    if (isSelected) {
                        val bandW = minOf(slotW - 2.dp.toPx(), barW + 14.dp.toPx()).coerceAtLeast(barW)
                        val bandLeft = slotLeft + (slotW - bandW) / 2f
                        drawRoundRect(
                            color = highlightBandColor,
                            topLeft = Offset(bandLeft, 0f),
                            size = Size(bandW, baseY),
                            cornerRadius = CornerRadius(8.dp.toPx(), 8.dp.toPx()),
                        )
                    }

                    if (item.totalBytes <= 0L) {
                        val tickH = 2.dp.toPx()
                        drawRoundRect(
                            color = zeroTickColor.copy(alpha = zeroTickColor.alpha * dimAlpha),
                            topLeft = Offset(barLeft, baseY - tickH),
                            size = Size(barW, tickH),
                            cornerRadius = CornerRadius(1.dp.toPx(), 1.dp.toPx()),
                        )
                    } else {
                        val minBarH = 6.dp.toPx()
                        val totalH = ((item.totalBytes.toFloat() / safeMax.toFloat()) * plotH)
                            .coerceIn(minBarH, plotH)
                        val barTop = baseY - totalH
                        val clipShape = Path().apply {
                            addRoundRect(
                                androidx.compose.ui.geometry.RoundRect(
                                    left = barLeft,
                                    top = barTop,
                                    right = barLeft + barW,
                                    bottom = baseY,
                                    topLeftCornerRadius = cornerR,
                                    topRightCornerRadius = cornerR,
                                ),
                            )
                        }
                        clipPath(clipShape) {
                            var yCursor = baseY
                            val segments = listOf(
                                lanColor to item.localLan.totalBytes,
                                directColor to item.direct.totalBytes,
                                customColor to item.customDerp.totalBytes,
                                officialColor to item.officialDerp.totalBytes,
                                relayColor to item.peerRelay.totalBytes,
                            )
                            segments.forEach { (c, bytes) ->
                                if (bytes > 0L) {
                                    val h = (bytes.toFloat() / item.totalBytes.toFloat()) * totalH
                                    yCursor -= h
                                    drawRect(
                                        color = c.copy(alpha = dimAlpha),
                                        topLeft = Offset(barLeft, yCursor),
                                        size = Size(barW, h + 0.5f),
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }

        // Bottom date tick labels
        if (points.size <= 7) {
            Row(Modifier.fillMaxWidth().height(18.dp), verticalAlignment = Alignment.CenterVertically) {
                points.forEachIndexed { idx, (dayKey, _) ->
                    val isSelected = selectedIdx == idx
                    Text(
                        text = dayKey.drop(5).replace('-', '/'),
                        style = MaterialTheme.typography.labelSmall.copy(
                            fontSize = 10.sp,
                            fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Normal,
                            fontFeatureSettings = "tnum",
                        ),
                        color = if (isSelected) colors.primary else colors.onSurfaceVariant.copy(alpha = 0.78f),
                        textAlign = TextAlign.Center,
                        maxLines = 1,
                        modifier = Modifier.weight(1f),
                    )
                }
            }
        } else {
            val midIdx = points.size / 2
            Row(
                modifier = Modifier.fillMaxWidth().height(18.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    text = points.first().first.drop(5).replace('-', '/'),
                    style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp, fontFeatureSettings = "tnum"),
                    color = colors.onSurfaceVariant.copy(alpha = 0.78f),
                )
                Text(
                    text = points[midIdx].first.drop(5).replace('-', '/'),
                    style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp, fontFeatureSettings = "tnum"),
                    color = colors.onSurfaceVariant.copy(alpha = 0.65f),
                )
                Text(
                    text = points.last().first.drop(5).replace('-', '/'),
                    style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp, fontFeatureSettings = "tnum"),
                    color = colors.onSurfaceVariant.copy(alpha = 0.78f),
                )
            }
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
    val fmt = SimpleDateFormat("yyyy-MM-dd", Locale.ROOT).apply { timeZone = TimeZone.getTimeZone("UTC") }
    fmt.parse(dayKey)?.time
} catch (_: Exception) {
    null
}

private fun utcMillisToDayKey(millis: Long): String {
    val fmt = SimpleDateFormat("yyyy-MM-dd", Locale.ROOT).apply { timeZone = TimeZone.getTimeZone("UTC") }
    return fmt.format(Date(millis))
}
