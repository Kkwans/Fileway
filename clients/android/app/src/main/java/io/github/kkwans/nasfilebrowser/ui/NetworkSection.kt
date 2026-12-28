package io.github.kkwans.nasfilebrowser.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.kkwans.nasfilebrowser.R
import io.github.kkwans.nasfilebrowser.app.ClientModel
import io.github.kkwans.nasfilebrowser.app.TailscaleRetryDirectUiState
import io.github.kkwans.nasfilebrowser.app.TailscaleSpeedTestUiState
import io.github.kkwans.nasfilebrowser.app.TailscaleTrafficSample
import io.github.kkwans.nasfilebrowser.core.LinkQualityTier
import io.github.kkwans.nasfilebrowser.core.NetworkState
import io.github.kkwans.nasfilebrowser.core.TailscaleRoutingMode
import io.github.kkwans.nasfilebrowser.core.TailscaleTrafficChannel
import io.github.kkwans.nasfilebrowser.core.TailscaleTrafficPeriod
import io.github.kkwans.nasfilebrowser.core.TailscaleTrafficSnapshot
import io.github.kkwans.nasfilebrowser.ui.designsystem.FilewayTheme
import java.util.Locale
import kotlin.math.max

/** Unified Tailscale panel: status + 3-mode routing + live traffic sparkline + speed test + collapsible details. */
@Composable internal fun NetworkSection(model: ClientModel) {
    val network by model.networkState.collectAsStateWithLifecycle()
    NetworkSection(model, network)
}

@Composable internal fun NetworkSection(
    model: ClientModel,
    network: NetworkState,
    onOpenDiagnostics: (() -> Unit)? = null,
) {
    val context = LocalContext.current
    val traffic by model.tailscaleTraffic.collectAsStateWithLifecycle()
    val trafficStats by model.tailscaleTrafficStats.collectAsStateWithLifecycle()
    val p2pOnly by model.p2pOnlyForHeavyTraffic.collectAsStateWithLifecycle()
    val retryDirect by model.tailscaleRetryDirect.collectAsStateWithLifecycle()
    val speedTest by model.tailscaleSpeedTest.collectAsStateWithLifecycle()
    val fullSpeedTest by model.networkSpeedTest.collectAsStateWithLifecycle()
    var message by remember(network.authUrl) { mutableStateOf<String?>(null) }
    var confirmLogout by remember { mutableStateOf(false) }
    NetworkConnectionContent(
        network = network,
        message = message,
        start = model::connectNetwork,
        stop = { model.stopNetwork() },
        openLogin = {
            val uri = Uri.parse(network.authUrl)
            val host = uri.host.orEmpty()
            if (uri.scheme != "https" || (host != "tailscale.com" && !host.endsWith(".tailscale.com"))) {
                message = "登录地址无法验证，请重新连接。"
            } else try {
                context.startActivity(Intent(Intent.ACTION_VIEW, uri))
                message = null
            } catch (_: Exception) {
                message = "无法打开浏览器，可复制登录链接后手动打开。"
            }
        },
        copyLogin = {
            try {
                val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                val clip = ClipData.newPlainText("Tailscale 登录", network.authUrl)
                clip.description.extras = android.os.PersistableBundle().apply { putBoolean("android.content.extra.IS_SENSITIVE", true) }
                clipboard.setPrimaryClip(clip)
                message = null
                context.showFilewayFeedback("登录链接已复制，请勿分享。")
            } catch (_: Exception) {
                message = "无法复制链接，请检查系统权限后重试。"
            }
        },
        logout = { confirmLogout = true },
        onRoutingModeChange = { mode ->
            when (mode) {
                TailscaleRoutingMode.SMART_CUSTOM -> model.setDerpPolicy(preferCustom = true, forceCustom = false)
                TailscaleRoutingMode.FORCE_CUSTOM_DERP -> model.setDerpPolicy(preferCustom = true, forceCustom = true)
                TailscaleRoutingMode.OFFICIAL_AUTO -> model.setDerpPolicy(preferCustom = false, forceCustom = false)
            }
        },
        trafficSamples = traffic,
        trafficStats = trafficStats,
        onClearTrafficStats = model::clearTailscaleTrafficStats,
        p2pOnlyForHeavyTraffic = p2pOnly,
        onP2pOnlyChange = model::setP2pOnlyForHeavyTraffic,
        retryDirectState = retryDirect,
        onRetryDirect = model::retryTailscaleDirect,
        speedTestState = speedTest,
        onRunSpeedTest = model::runTailscaleSpeedTest,
        onOpenDiagnostics = onOpenDiagnostics,
        lastDownloadBps = fullSpeedTest.avgDownloadBps,
        lastUploadBps = fullSpeedTest.avgUploadBps,
        onCopyIp = { ip ->
            try {
                val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                clipboard.setPrimaryClip(ClipData.newPlainText("Tailscale IP", ip))
                context.showFilewayFeedback("已复制：$ip")
            } catch (_: Exception) {
                context.showFilewayFeedback("复制失败")
            }
        },
    )
    if (confirmLogout) FileOperationSheet("退出 Tailscale？", { confirmLogout = false }, footer = {
        FilewayTextButton({ confirmLogout = false }) { Text("取消") }
        FilewayTextButton({ confirmLogout = false; model.stopNetwork(logout = true) }) {
            Text("退出账号", color = MaterialTheme.colorScheme.error)
        }
    }) { Text("将停止当前播放并退出内嵌节点，下次连接需要重新登录。", style = MaterialTheme.typography.bodyMedium) }
}

@Composable internal fun NetworkConnectionContent(
    network: NetworkState,
    message: String?,
    start: () -> Unit,
    stop: () -> Unit,
    openLogin: () -> Unit,
    copyLogin: () -> Unit,
    logout: () -> Unit,
    onPreferCustomDerpChange: ((Boolean) -> Unit)? = null,
    onRoutingModeChange: ((TailscaleRoutingMode) -> Unit)? = null,
    trafficSamples: List<TailscaleTrafficSample> = emptyList(),
    trafficStats: TailscaleTrafficSnapshot = TailscaleTrafficSnapshot(),
    onClearTrafficStats: (() -> Unit)? = null,
    p2pOnlyForHeavyTraffic: Boolean = false,
    onP2pOnlyChange: ((Boolean) -> Unit)? = null,
    retryDirectState: TailscaleRetryDirectUiState = TailscaleRetryDirectUiState(),
    onRetryDirect: (() -> Unit)? = null,
    speedTestState: TailscaleSpeedTestUiState = TailscaleSpeedTestUiState(),
    onRunSpeedTest: (() -> Unit)? = null,
    onOpenDiagnostics: (() -> Unit)? = null,
    lastDownloadBps: Double = 0.0,
    lastUploadBps: Double = 0.0,
    onCopyIp: ((String) -> Unit)? = null,
) {
    var details by remember { mutableStateOf(false) }
    var confirmClearTraffic by remember { mutableStateOf(false) }
    val active = network.state in listOf("Starting", "NeedsLogin", "NeedsMachineAuth", "Running")
    val canStart = !network.connected && network.authUrl.isEmpty() && network.state !in listOf("Starting", "NeedsMachineAuth")
    val hasDetails = network.connected || network.ips.isNotEmpty() || network.health.isNotEmpty() || network.acceptSubnets
    val colors = MaterialTheme.colorScheme
    val dotColor = when {
        network.connected -> FilewayTheme.status.success
        network.state == "Error" -> colors.error
        network.state == "Starting" || network.state.startsWith("Needs") -> FilewayTheme.status.warning
        else -> colors.outlineVariant
    }

    val routingCallback = onRoutingModeChange ?: onPreferCustomDerpChange?.let { legacy ->
        { mode: TailscaleRoutingMode -> legacy(mode != TailscaleRoutingMode.OFFICIAL_AUTO) }
    }

    Column(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        // 1. Clean header row with single live channel badge
        Row(
            Modifier.fillMaxWidth().heightIn(min = 44.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Box(Modifier.size(9.dp).clip(CircleShape).background(dotColor))
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = if (network.connected) "已连接" else network.label,
                        style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                        color = colors.onSurface,
                    )
                    if (network.state == "Starting") {
                        CircularProgressIndicator(Modifier.size(13.dp), strokeWidth = 2.dp)
                    }
                    network.shortChannelTag?.let { tag ->
                        val tierColor = io.github.kkwans.nasfilebrowser.core
                            .resolveLinkQualityTier(true, io.github.kkwans.nasfilebrowser.data.ConnectionMode.TAILNET, network)
                            ?.accentColor() ?: colors.primary
                        Surface(
                            shape = RoundedCornerShape(999.dp),
                            color = tierColor.copy(alpha = 0.13f),
                        ) {
                            Text(
                                text = tag,
                                style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Medium),
                                color = tierColor,
                                maxLines = 1,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
                            )
                        }
                    }
                }
                val subtitle = when {
                    network.connected && (network.homeDerpName.isNotBlank() || network.homeDerpCode.isNotBlank()) -> {
                        val kind = if (network.homeDerpCustom) "自建" else "官方"
                        "默认中继：$kind · ${network.homeDerpName.ifBlank { network.homeDerpCode }}"
                    }
                    network.connected -> "内嵌加密隧道已就绪"
                    network.state == "NeedsMachineAuth" -> "请在 Tailscale 管理后台批准此设备"
                    network.authUrl.isNotEmpty() -> "完成登录后自动建立加密连接"
                    else -> "无需系统 VPN，自动穿透访问内网"
                }
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (active) {
                FilewayTextButton(stop) { Text(if (network.connected) "断开" else "取消") }
            }
            if (network.canLogout) {
                FilewayIconButton(logout) {
                    FilewayIcon(R.drawable.ic_logout, "退出 Tailscale 账号", Modifier.size(20.dp))
                }
            }
        }

        // Primary action button when disconnected or waiting for auth
        if (canStart || network.authUrl.isNotEmpty()) {
            FilewayTonalButton(
                onClick = if (network.authUrl.isNotEmpty()) openLogin else start,
                enabled = network.state != "Starting",
                modifier = Modifier.fillMaxWidth().heightIn(min = 46.dp).testTag("network-primary-action"),
                colors = ButtonDefaults.filledTonalButtonColors(
                    containerColor = colors.primaryContainer,
                    contentColor = colors.onPrimaryContainer,
                ),
            ) { Text(if (network.authUrl.isNotEmpty()) "打开登录页" else "连接 Tailscale") }
        }
        if (network.authUrl.isNotEmpty()) {
            FilewayOutlinedButton(copyLogin, Modifier.fillMaxWidth().heightIn(min = 44.dp)) {
                Text("复制登录链接")
            }
        }

        network.error?.let { Text(it, color = colors.error, style = MaterialTheme.typography.bodySmall) }
        message?.let { Text(it, color = colors.error, style = MaterialTheme.typography.bodySmall) }

        // 2. Routing strategy 3-way segmented control
        if (routingCallback != null) {
            HorizontalDivider(color = colors.outlineVariant.copy(alpha = 0.45f))
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = "连接路由",
                        style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Medium),
                        color = colors.onSurface,
                        modifier = Modifier.weight(1f),
                    )
                    if (network.connected && !network.forceCustomDerp && onRetryDirect != null) {
                        FilewayTextButton(
                            onClick = onRetryDirect,
                            enabled = !retryDirectState.running,
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                        ) {
                            if (retryDirectState.running) {
                                CircularProgressIndicator(Modifier.size(12.dp), strokeWidth = 1.8.dp)
                                Spacer(Modifier.width(5.dp))
                                Text("打洞中…", style = MaterialTheme.typography.labelMedium)
                            } else {
                                Text("重试 P2P", style = MaterialTheme.typography.labelMedium)
                            }
                        }
                    }
                }
                val modes = remember {
                    listOf(
                        TailscaleRoutingMode.SMART_CUSTOM to "智能优选",
                        TailscaleRoutingMode.FORCE_CUSTOM_DERP to "强制自建",
                        TailscaleRoutingMode.OFFICIAL_AUTO to "官方自动",
                    )
                }
                val current = network.routingMode
                Row(
                    modifier = Modifier.fillMaxWidth()
                        .clip(RoundedCornerShape(10.dp))
                        .background(colors.surfaceContainerHighest.copy(alpha = 0.65f))
                        .padding(3.dp),
                    horizontalArrangement = Arrangement.spacedBy(3.dp),
                ) {
                    modes.forEach { (mode, label) ->
                        val selected = current == mode
                        Box(
                            modifier = Modifier.weight(1f)
                                .clip(RoundedCornerShape(8.dp))
                                .background(if (selected) colors.surface else Color.Transparent)
                                .then(
                                    if (selected) Modifier.border(0.5.dp, colors.outlineVariant.copy(alpha = 0.45f), RoundedCornerShape(8.dp))
                                    else Modifier,
                                )
                                .clickable(role = Role.RadioButton) { if (!selected) routingCallback(mode) }
                                .padding(vertical = 8.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                text = label,
                                style = MaterialTheme.typography.labelMedium.copy(
                                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                                ),
                                color = if (selected) colors.primary else colors.onSurfaceVariant,
                                maxLines = 1,
                            )
                        }
                    }
                }
                val derpNames = network.customDerps.joinToString("、") { it.name.ifBlank { it.code } }
                val hint = when {
                    network.forceCustomDerp && network.customDerps.isNotEmpty() ->
                        "已禁用 P2P 打洞，强制经「$derpNames」中转"
                    network.forceCustomDerp ->
                        "尚未检测到自建节点，检测到后自动强制中转"
                    network.preferCustomDerp && network.customDerps.isNotEmpty() ->
                        "优先 P2P 直连，打洞受阻时切换「$derpNames」"
                    network.preferCustomDerp ->
                        "优先 P2P 直连，检测到自建节点后优先中转"
                    else ->
                        "使用 Tailscale 官方默认路由策略"
                }
                Text(
                    text = hint,
                    style = MaterialTheme.typography.labelSmall,
                    color = colors.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                retryDirectState.feedback?.let { feedback ->
                    Text(
                        text = feedback,
                        style = MaterialTheme.typography.labelSmall,
                        color = if (retryDirectState.isError) colors.error else colors.primary,
                    )
                }
                if (onP2pOnlyChange != null) {
                    Row(
                        modifier = Modifier.fillMaxWidth()
                            .clip(RoundedCornerShape(8.dp))
                            .clickable(role = Role.Switch) { onP2pOnlyChange(!p2pOnlyForHeavyTraffic) }
                            .padding(vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.dp)) {
                            Text(
                                text = "仅 P2P 允许播片/下载",
                                style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.Medium),
                                color = colors.onSurface,
                            )
                            Text(
                                text = "中继时拦截视频播放与下载，避免消耗中转流量",
                                style = MaterialTheme.typography.labelSmall,
                                color = colors.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        Switch(
                            checked = p2pOnlyForHeavyTraffic,
                            onCheckedChange = onP2pOnlyChange,
                        )
                    }
                }
            }
        }

        // 3. Live Traffic Monitor & Dedicated Diagnostics/Stats Entry
        if (network.connected) {
            HorizontalDivider(color = colors.outlineVariant.copy(alpha = 0.45f))
            TailscaleTrafficCard(network, trafficSamples)
        }
        if (onOpenDiagnostics != null) {
            HorizontalDivider(color = colors.outlineVariant.copy(alpha = 0.45f))
            val summary = buildString {
                if (lastDownloadBps > 0.0 || lastUploadBps > 0.0) {
                    append("↓ ${readableSize(lastDownloadBps.toLong())}/s · ↑ ${readableSize(lastUploadBps.toLong())}/s")
                } else {
                    append("吞吐量测速 · 实时监控 · 历史统计")
                }
                if (trafficStats.today.totalBytes > 0L) {
                    append(" · 今日 ${readableSize(trafficStats.today.totalBytes)}")
                }
            }
            Row(
                modifier = Modifier.fillMaxWidth()
                    .clip(RoundedCornerShape(10.dp))
                    .background(colors.surfaceContainerHighest.copy(alpha = 0.42f))
                    .clickable(role = Role.Button, onClick = onOpenDiagnostics)
                    .padding(horizontal = 12.dp, vertical = 11.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        text = "测速与流量统计",
                        style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Medium),
                        color = colors.onSurface,
                    )
                    Text(
                        text = summary,
                        style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                        color = colors.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                FilewayIcon(
                    R.drawable.ic_chevron_right,
                    "打开测速与流量统计",
                    Modifier.size(18.dp),
                    tint = colors.onSurfaceVariant.copy(alpha = 0.6f),
                )
            }
        } else {
            if (network.connected || trafficStats.total.totalBytes > 0L) {
                if (!network.connected) {
                    HorizontalDivider(color = colors.outlineVariant.copy(alpha = 0.45f))
                }
                TailscaleTrafficBreakdownSection(
                    stats = trafficStats,
                    onRequestClear = if (onClearTrafficStats != null) ({ confirmClearTraffic = true }) else null,
                )
            }
            if (network.connected && onRunSpeedTest != null) {
                HorizontalDivider(color = colors.outlineVariant.copy(alpha = 0.45f))
                TailscaleSpeedTestCard(speedTestState, onRunSpeedTest)
            }
        }

        // 5. Collapsible technical details
        if (hasDetails) {
            HorizontalDivider(color = colors.outlineVariant.copy(alpha = 0.45f))
            Row(
                modifier = Modifier.fillMaxWidth()
                    .clip(RoundedCornerShape(8.dp))
                    .clickable(role = Role.Button) { details = !details }
                    .padding(vertical = 6.dp, horizontal = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "节点详情",
                    style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.Medium),
                    color = colors.onSurfaceVariant,
                    modifier = Modifier.weight(1f),
                )
                FilewayIcon(
                    if (details) R.drawable.ic_expand_less else R.drawable.ic_expand_more,
                    if (details) "收起节点详情" else "展开节点详情",
                    Modifier.size(18.dp),
                    tint = colors.onSurfaceVariant,
                )
            }
            if (details) {
                Column(
                    modifier = Modifier.fillMaxWidth().padding(bottom = 4.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    if (network.ips.isNotEmpty()) {
                        network.ips.forEach { ip ->
                            Row(
                                modifier = Modifier.fillMaxWidth()
                                    .clip(RoundedCornerShape(6.dp))
                                    .clickable(enabled = onCopyIp != null) { onCopyIp?.invoke(ip) }
                                    .padding(vertical = 3.dp, horizontal = 2.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    text = if (ip.contains(':')) "IPv6" else "IPv4",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = colors.onSurfaceVariant,
                                    modifier = Modifier.width(38.dp),
                                )
                                Text(
                                    text = ip,
                                    style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                                    color = colors.onSurface,
                                    modifier = Modifier.weight(1f),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                if (onCopyIp != null) {
                                    Text("复制", style = MaterialTheme.typography.labelSmall, color = colors.primary)
                                }
                            }
                        }
                    }
                    if (network.connected && network.acceptSubnets) {
                        Text("子网路由：已启用", style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
                    }
                    network.health.forEach {
                        Text(it, style = MaterialTheme.typography.bodySmall, color = FilewayTheme.status.warning)
                    }
                }
            }
        }
    }
    if (confirmClearTraffic && onClearTrafficStats != null) {
        FilewayAlertDialog(
            onDismissRequest = { confirmClearTraffic = false },
            title = { Text("清零全部流量统计？") },
            text = { Text("将清零本次、今日、本月与累计的分渠道上传下载统计。") },
            confirmButton = {
                FilewayTextButton({
                    confirmClearTraffic = false
                    onClearTrafficStats()
                }) { Text("清零", color = colors.error) }
            },
            dismissButton = {
                FilewayOutlinedButton({ confirmClearTraffic = false }) { Text("取消") }
            },
        )
    }
}

@Composable
private fun TailscaleTrafficBreakdownSection(
    stats: TailscaleTrafficSnapshot,
    onRequestClear: (() -> Unit)?,
) {
    val colors = MaterialTheme.colorScheme
    var period by remember { mutableStateOf(TailscaleTrafficPeriod.TODAY) }
    val periods = remember {
        listOf(
            TailscaleTrafficPeriod.SESSION to "本次",
            TailscaleTrafficPeriod.TODAY to "今日",
            TailscaleTrafficPeriod.MONTH to "本月",
            TailscaleTrafficPeriod.TOTAL to "累计",
        )
    }
    val breakdown = stats.forPeriod(period)
    val lanColor = LinkQualityTier.LOCAL_LAN.accentColor()
    val directColor = FilewayTheme.status.success
    val customColor = colors.primary
    val officialColor = FilewayTheme.status.warning
    val relayColor = Color(0xFF0EA5E9)

    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = "分渠道统计",
                style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Medium),
                color = colors.onSurface,
                modifier = Modifier.weight(1f),
            )
            if (onRequestClear != null && stats.total.totalBytes > 0L) {
                FilewayTextButton(
                    onClick = onRequestClear,
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                ) {
                    Text("清零", style = MaterialTheme.typography.labelSmall, color = colors.onSurfaceVariant)
                }
            }
        }
        Row(
            modifier = Modifier.fillMaxWidth()
                .clip(RoundedCornerShape(9.dp))
                .background(colors.surfaceContainerHighest.copy(alpha = 0.55f))
                .padding(2.dp),
            horizontalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            periods.forEach { (item, label) ->
                val selected = period == item
                Box(
                    modifier = Modifier.weight(1f)
                        .clip(RoundedCornerShape(7.dp))
                        .background(if (selected) colors.surface else Color.Transparent)
                        .clickable(role = Role.Tab) { period = item }
                        .padding(vertical = 5.dp),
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
        val rows = buildList {
            add(Triple(TailscaleTrafficChannel.LOCAL_LAN, "内网直连", lanColor))
            add(Triple(TailscaleTrafficChannel.DIRECT, "P2P 直连", directColor))
            add(Triple(TailscaleTrafficChannel.CUSTOM_DERP, "自建 DERP", customColor))
            add(Triple(TailscaleTrafficChannel.OFFICIAL_DERP, "官方 DERP", officialColor))
            if (breakdown.peerRelay.totalBytes > 0L) {
                add(Triple(TailscaleTrafficChannel.PEER_RELAY, "节点中继", relayColor))
            }
        }
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            rows.forEach { (channel, label, tint) ->
                val totals = breakdown.forChannel(channel)
                val share = breakdown.shareOf(channel)
                val pct = (share * 100f).toInt()
                Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Box(Modifier.size(7.dp).clip(CircleShape).background(tint))
                        Text(
                            text = label,
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.onSurface,
                            modifier = Modifier.weight(1f),
                            maxLines = 1,
                        )
                        Text(
                            text = "↓ ${readableSize(totals.rxBytes)}  ↑ ${readableSize(totals.txBytes)}",
                            style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                            color = colors.onSurfaceVariant,
                            maxLines = 1,
                        )
                        Text(
                            text = if (breakdown.totalBytes > 0L) "$pct%" else "—",
                            style = MaterialTheme.typography.labelSmall.copy(
                                fontWeight = FontWeight.Medium,
                                fontFeatureSettings = "tnum",
                            ),
                            color = colors.onSurfaceVariant,
                            modifier = Modifier.widthIn(min = 28.dp),
                        )
                    }
                    Box(
                        modifier = Modifier.fillMaxWidth()
                            .height(3.dp)
                            .clip(RoundedCornerShape(999.dp))
                            .background(colors.surfaceContainerHighest.copy(alpha = 0.65f)),
                    ) {
                        if (share > 0f) {
                            Box(
                                modifier = Modifier.fillMaxWidth(share)
                                    .fillMaxHeight()
                                    .clip(RoundedCornerShape(999.dp))
                                    .background(tint),
                            )
                        }
                    }
                }
            }
        }
        Row(
            modifier = Modifier.fillMaxWidth().padding(top = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = "本周期合计",
                style = MaterialTheme.typography.labelSmall,
                color = colors.onSurfaceVariant,
                modifier = Modifier.weight(1f),
            )
            Text(
                text = "↓ ${readableSize(breakdown.totalRxBytes)} · ↑ ${readableSize(breakdown.totalTxBytes)}",
                style = MaterialTheme.typography.labelSmall.copy(
                    fontWeight = FontWeight.SemiBold,
                    fontFeatureSettings = "tnum",
                ),
                color = colors.onSurface,
            )
        }
    }
}

@Composable
private fun TailscaleTrafficCard(
    network: NetworkState,
    samples: List<TailscaleTrafficSample>,
) {
    val colors = MaterialTheme.colorScheme
    val rxColor = colors.primary
    val txColor = Color(0xFF0EA5E9)
    val latest = samples.lastOrNull()
    val rxRate = latest?.rxBytesPerSec ?: 0L
    val txRate = latest?.txBytesPerSec ?: 0L
    val totalRx = network.activeConnections?.totalRxBytes ?: latest?.totalRxBytes ?: 0L
    val totalTx = network.activeConnections?.totalTxBytes ?: latest?.totalTxBytes ?: 0L

    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = "流量监控",
                style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Medium),
                color = colors.onSurface,
                modifier = Modifier.weight(1f),
            )
            Text(
                text = "累计 收 ${readableSize(totalRx)} · 发 ${readableSize(totalTx)}",
                style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                color = colors.onSurfaceVariant,
            )
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Box(Modifier.size(7.dp).clip(CircleShape).background(rxColor))
                Text("下行", style = MaterialTheme.typography.labelSmall, color = colors.onSurfaceVariant)
                Text(
                    text = "${readableSize(rxRate)}/s",
                    style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.SemiBold, fontFeatureSettings = "tnum"),
                    color = colors.onSurface,
                )
            }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Box(Modifier.size(7.dp).clip(CircleShape).background(txColor))
                Text("上行", style = MaterialTheme.typography.labelSmall, color = colors.onSurfaceVariant)
                Text(
                    text = "${readableSize(txRate)}/s",
                    style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.SemiBold, fontFeatureSettings = "tnum"),
                    color = colors.onSurface,
                )
            }
        }
        val gridColor = colors.outlineVariant.copy(alpha = 0.35f)
        Canvas(
            modifier = Modifier
                .fillMaxWidth()
                .height(64.dp)
                .clip(RoundedCornerShape(8.dp))
                .background(colors.surfaceContainerHighest.copy(alpha = 0.35f)),
        ) {
            val w = size.width
            val h = size.height
            val padY = 6.dp.toPx()
            val usableH = (h - padY * 2).coerceAtLeast(1f)
            // Subtle horizontal guide lines
            for (i in 1..2) {
                val y = padY + usableH * i / 3f
                drawLine(gridColor, Offset(0f, y), Offset(w, y), strokeWidth = 1f)
            }
            val pts = if (samples.size >= 2) samples else listOf(
                TailscaleTrafficSample(0, 0, 0, 0, 0),
                TailscaleTrafficSample(1, 0, 0, 0, 0),
            )
            val peak = max(1024L, pts.maxOf { max(it.rxBytesPerSec, it.txBytesPerSec) })
            fun drawSeries(values: List<Long>, lineColor: Color, fillTop: Color) {
                val line = Path()
                val area = Path()
                val stepX = if (values.size > 1) w / (values.size - 1) else w
                values.forEachIndexed { idx, v ->
                    val x = idx * stepX
                    val y = h - padY - (v.toFloat() / peak.toFloat()).coerceIn(0f, 1f) * usableH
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
                drawPath(area, Brush.verticalGradient(listOf(fillTop, Color.Transparent)))
                drawPath(
                    line,
                    color = lineColor,
                    style = Stroke(width = 2.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round),
                )
            }
            drawSeries(pts.map { it.txBytesPerSec }, txColor, txColor.copy(alpha = 0.16f))
            drawSeries(pts.map { it.rxBytesPerSec }, rxColor, rxColor.copy(alpha = 0.22f))
        }
    }
}

@Composable
private fun TailscaleSpeedTestCard(
    state: TailscaleSpeedTestUiState,
    onRun: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = "链路测速",
                style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Medium),
                color = colors.onSurface,
                modifier = Modifier.weight(1f),
            )
            FilewayTextButton(onClick = onRun, enabled = !state.running) {
                if (state.running) {
                    CircularProgressIndicator(Modifier.size(13.dp), strokeWidth = 2.dp)
                    Spacer(Modifier.width(6.dp))
                    Text("测速中…")
                } else {
                    Text(if (state.result != null) "重新测速" else "一键测速")
                }
            }
        }
        state.error?.let {
            Text(it, style = MaterialTheme.typography.bodySmall, color = colors.error)
        }
        val result = state.result
        if (result == null && !state.running && state.error == null) {
            Text(
                text = "点击一键测速，实时测量对端与自建 DERP 延迟",
                style = MaterialTheme.typography.bodySmall,
                color = colors.onSurfaceVariant,
            )
        }
        if (result != null) {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                result.peers.forEach { peer ->
                    val title = peer.nodeName.ifBlank { peer.ip }
                    val modeTag = when (peer.mode) {
                        "direct" -> "P2P 直连"
                        "peer-relay" -> "Peer Relay"
                        "derp" -> {
                            val kind = if (peer.relayCustom) "自建 DERP" else "官方 DERP"
                            val region = peer.relayName.ifBlank { peer.relayCode }
                            if (region.isNotBlank()) "$kind · $region" else kind
                        }
                        else -> "对端"
                    }
                    SpeedMetricRow(
                        label = title,
                        tag = modeTag,
                        latencyMs = peer.latencyMs,
                        error = peer.error,
                    )
                }
                result.derps.forEach { derp ->
                    val name = derp.name.ifBlank { derp.code }
                    val kind = if (derp.custom) "自建中转" else "官方中转"
                    SpeedMetricRow(
                        label = name,
                        tag = kind,
                        latencyMs = derp.latencyMs,
                        error = derp.error,
                    )
                }
            }
        }
    }
}

@Composable
private fun SpeedMetricRow(
    label: String,
    tag: String,
    latencyMs: Double,
    error: String,
) {
    val colors = MaterialTheme.colorScheme
    val latencyColor = when {
        error.isNotBlank() -> colors.error
        latencyMs < 60.0 -> FilewayTheme.status.success
        latencyMs < 150.0 -> FilewayTheme.status.warning
        else -> colors.error
    }
    Row(
        modifier = Modifier.fillMaxWidth()
            .clip(RoundedCornerShape(8.dp))
            .background(colors.surfaceContainerHighest.copy(alpha = 0.4f))
            .padding(horizontal = 10.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Box(Modifier.size(6.dp).clip(CircleShape).background(latencyColor))
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.dp)) {
            Text(label, style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.Medium), color = colors.onSurface, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(tag, style = MaterialTheme.typography.labelSmall, color = colors.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Text(
            text = if (error.isNotBlank()) "不可达" else String.format(Locale.ROOT, "%.0f ms", latencyMs),
            style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold, fontFeatureSettings = "tnum"),
            color = latencyColor,
        )
    }
}
