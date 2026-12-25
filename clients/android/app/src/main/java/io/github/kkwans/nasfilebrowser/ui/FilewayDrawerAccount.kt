package io.github.kkwans.nasfilebrowser.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.kkwans.nasfilebrowser.R
import io.github.kkwans.nasfilebrowser.app.ClientState
import io.github.kkwans.nasfilebrowser.app.destination
import io.github.kkwans.nasfilebrowser.core.NetworkState
import io.github.kkwans.nasfilebrowser.data.ConnectionMode
import io.github.kkwans.nasfilebrowser.data.SessionHealthCode
import io.github.kkwans.nasfilebrowser.ui.designsystem.FilewayTheme

/** Redesigned profile header with live transport badge (内网直连 / Tailscale · P2P / DERP). */
@Composable
internal fun FilewayDrawerAccount(
    state: ClientState,
    network: NetworkState = NetworkState(),
    enabled: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val connected = state.connected
    val account = if (connected) state.accountName.ifBlank { "当前账号" } else "未登录"
    val server = if (connected) state.profile?.name?.takeIf { it.isNotBlank() } ?: "已连接服务器" else "外观与缓存设置"
    val initial = account.trim().firstOrNull()?.uppercaseChar()?.toString().orEmpty()
    val effectiveTransport = state.activeTransport ?: state.profile?.network
    val isTailnet = connected && effectiveTransport == ConnectionMode.TAILNET
    val hasIssue = connected && (state.health != null || state.recoveryInProgress)
    val badgeColor = when {
        !connected -> colors.onSurfaceVariant
        hasIssue -> FilewayTheme.status.warning
        isTailnet -> colors.primary
        else -> FilewayTheme.status.success
    }
    val badgeText = when {
        !connected -> null
        state.recoveryInProgress -> "正在恢复登录"
        state.health?.code == SessionHealthCode.EXPIRED -> "登录已过期"
        state.health?.code == SessionHealthCode.ACCOUNT_CHANGED -> "账号待确认"
        state.health?.code == SessionHealthCode.TOKEN_STORAGE_FAILED -> "状态未保存"
        state.health?.code == SessionHealthCode.RENEWAL_FAILED -> "续期不可用"
        isTailnet -> {
            val tag = network.shortChannelTag
            if (!tag.isNullOrBlank()) "Tailscale · $tag" else "Tailscale"
        }
        else -> "内网直连"
    }
    val dotColor = when {
        !connected -> colors.outline
        hasIssue -> FilewayTheme.status.warning
        else -> FilewayTheme.status.success
    }
    FilewayGlassSection(modifier.fillMaxWidth()) {
        Column(
            Modifier.fillMaxWidth().clip(MaterialTheme.shapes.medium)
                .clickable(enabled = enabled, role = Role.Button, onClickLabel = "打开账户与设置", onClick = onClick)
                .semantics { selected = state.destination.highlightsSettings }
                .heightIn(min = 56.dp).padding(horizontal = 14.dp, vertical = 14.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Box(Modifier.size(46.dp)) {
                    Box(
                        modifier = Modifier.size(44.dp).align(Alignment.Center)
                            .clip(CircleShape)
                            .background(
                                if (connected) {
                                    Brush.linearGradient(listOf(colors.primary, colors.tertiary.copy(alpha = 0.85f)))
                                } else {
                                    Brush.linearGradient(listOf(colors.surfaceContainerHighest, colors.surfaceContainerHigh))
                                },
                            ),
                        contentAlignment = Alignment.Center,
                    ) {
                        if (connected && initial.isNotEmpty()) {
                            Text(
                                text = initial,
                                style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
                                color = colors.onPrimary,
                            )
                        } else {
                            FilewayIcon(
                                R.drawable.ic_server,
                                null,
                                Modifier.size(20.dp),
                                tint = colors.onSurfaceVariant,
                            )
                        }
                    }
                    if (connected) {
                        Box(
                            Modifier.size(12.dp)
                                .align(Alignment.BottomEnd)
                                .clip(CircleShape)
                                .background(dotColor)
                                .border(2.dp, colors.surfaceContainerLow, CircleShape),
                        )
                    }
                }
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        text = account,
                        style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
                        color = colors.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = server,
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                FilewayIcon(
                    R.drawable.ic_arrow_forward,
                    null,
                    Modifier.size(18.dp),
                    tint = if (state.destination.highlightsSettings) colors.primary else colors.onSurfaceVariant,
                )
            }
            if (badgeText != null) {
                Surface(
                    shape = RoundedCornerShape(999.dp),
                    color = badgeColor.copy(alpha = 0.12f),
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Box(
                            Modifier.size(6.dp).clip(CircleShape).background(badgeColor),
                        )
                        Text(
                            text = badgeText,
                            style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Medium),
                            color = badgeColor,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
        }
    }
}
