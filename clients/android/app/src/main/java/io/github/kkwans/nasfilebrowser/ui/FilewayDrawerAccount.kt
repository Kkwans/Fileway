package io.github.kkwans.nasfilebrowser.ui

import androidx.compose.foundation.background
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
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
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

/** Clean, harmonious drawer account header with inline transport status and subtle chevron. */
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
    val channelLabel = when {
        !connected -> null
        state.recoveryInProgress -> "正在恢复"
        state.health?.code == SessionHealthCode.EXPIRED -> "已过期"
        state.health?.code == SessionHealthCode.ACCOUNT_CHANGED -> "待确认"
        state.health?.code == SessionHealthCode.TOKEN_STORAGE_FAILED -> "未保存"
        state.health?.code == SessionHealthCode.RENEWAL_FAILED -> "续期异常"
        isTailnet -> network.shortChannelTag?.takeIf { it.isNotBlank() } ?: "Tailscale"
        else -> "直连"
    }
    val tier = io.github.kkwans.nasfilebrowser.core.resolveLinkQualityTier(connected, effectiveTransport, network)
    val statusColor = when {
        !connected -> colors.outline
        hasIssue -> FilewayTheme.status.warning
        tier != null -> tier.accentColor()
        else -> FilewayTheme.status.success
    }
    val subtitleText = when {
        channelLabel == null -> server
        server.equals(account, ignoreCase = true) -> channelLabel
        else -> "$server · $channelLabel"
    }

    FilewayGlassSection(modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(MaterialTheme.shapes.medium)
                .clickable(enabled = enabled, role = Role.Button, onClickLabel = "打开账户与设置", onClick = onClick)
                .semantics { selected = state.destination.highlightsSettings }
                .heightIn(min = 64.dp)
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Box(
                modifier = Modifier
                    .size(40.dp)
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
                        style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                        color = colors.onPrimary,
                    )
                } else {
                    FilewayIcon(
                        R.drawable.ic_server,
                        null,
                        Modifier.size(18.dp),
                        tint = colors.onSurfaceVariant,
                    )
                }
            }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = account,
                    style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                    color = colors.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    if (connected) {
                        Box(Modifier.size(6.dp).clip(CircleShape).background(statusColor))
                    }
                    Text(
                        text = subtitleText,
                        style = MaterialTheme.typography.bodySmall,
                        color = if (hasIssue) FilewayTheme.status.warning else colors.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            FilewayIcon(
                R.drawable.ic_chevron_right,
                null,
                Modifier.size(18.dp),
                tint = if (state.destination.highlightsSettings) colors.primary else colors.onSurfaceVariant.copy(alpha = 0.55f),
            )
        }
    }
}
