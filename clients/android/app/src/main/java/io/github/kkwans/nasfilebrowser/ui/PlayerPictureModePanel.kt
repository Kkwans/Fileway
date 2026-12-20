package io.github.kkwans.nasfilebrowser.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import io.github.kkwans.nasfilebrowser.player.ActiveVideoOutput
import io.github.kkwans.nasfilebrowser.ui.designsystem.FilewayTheme

internal object PlayerGlassInk {
    val cardBg = Color.White.copy(alpha = 0.055f)
    val cardBgSubtle = Color.White.copy(alpha = 0.045f)
    val chipBg = Color.White.copy(alpha = 0.10f)
    val border = Color.White.copy(alpha = 0.10f)
    val divider = Color.White.copy(alpha = 0.10f)
    val textPrimary = Color.White
    val textSecondary = Color.White.copy(alpha = 0.72f)
    val accent = Color(0xFF66ACFF)
    val accentBg = Color(0xFF4C9AFF).copy(alpha = 0.16f)
    val accentBorder = Color(0xFF66ACFF).copy(alpha = 0.50f)
    val gold = Color(0xFFF0C58E)
    val goldBg = Color(0xFFF0C58E).copy(alpha = 0.16f)
    val error = Color(0xFFFF7B72)
}

@Composable internal fun PlayerPictureModePanel(
    output: ActiveVideoOutput,
    outputLabel: String,
    source: String,
    mode: PlayerPictureMode,
    choose: (Boolean) -> Unit,
) {
    Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text("片源", style = FilewayTheme.text.metadata, color = PlayerGlassInk.textSecondary)
                Text(source.ifBlank { "未知" }, style = MaterialTheme.typography.bodyMedium, color = PlayerGlassInk.textPrimary)
            }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text("播放器输出", style = FilewayTheme.text.metadata, color = PlayerGlassInk.textSecondary)
                if (output == ActiveVideoOutput.UNKNOWN || output == ActiveVideoOutput.SDR) {
                    Text(outputLabel, style = MaterialTheme.typography.bodyMedium, color = PlayerGlassInk.textPrimary)
                } else PlayerRangeBadge(output)
            }
        }
        val status = mode.status
        val blocked = mode.blocked?.takeUnless { it == status.label || it == mode.message }
        Column(Modifier.fillMaxWidth().selectableGroup(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            PictureModeCard(
                title = "自动原画",
                detail = when {
                    mode.requested && blocked != null -> blocked
                    mode.canRestore && !mode.sdrSelected -> "取消 SDR 请求，切回原画后可重试"
                    else -> "跟随片源和设备的播放能力"
                },
                selected = mode.autoSelected,
                enabled = mode.canRestore,
            ) { choose(false) }
            PictureModeCard(
                title = "SDR 兼容模式",
                detail = when {
                    mode.requested && !status.pending -> status.label
                    status.pending -> "将 HDR 或杜比视界转换为 SDR"
                    else -> mode.sdrUnavailable ?: blocked ?: "将 HDR 或杜比视界转换为 SDR"
                },
                selected = mode.sdrSelected,
                enabled = mode.canRequest,
            ) { choose(true) }
        }
        val feedback = when {
            status.pending -> mode.message?.let { "$it · ${status.label}" } ?: status.label
            mode.message != null -> mode.message
            status == PictureModeStatus.FAILED || status == PictureModeStatus.RESTORED -> status.label
            else -> null
        }
        if (feedback != null) {
            val warning = mode.warning && !status.pending
            Row(
                Modifier.fillMaxWidth().semantics { liveRegion = LiveRegionMode.Polite }
                    .then(if (warning) Modifier.background(Color(0xCC201C21), RoundedCornerShape(12.dp))
                        .padding(horizontal = 12.dp, vertical = 8.dp) else Modifier.padding(horizontal = 4.dp)),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (status.pending) {
                    CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp, color = PlayerGlassInk.accent)
                }
                Text(
                    feedback, style = FilewayTheme.text.metadata,
                    color = if (warning) PlayerGlassInk.error else PlayerGlassInk.textSecondary,
                )
            }
        }
    }
}

@Composable private fun PictureModeCard(
    title: String,
    detail: String,
    selected: Boolean,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = if (selected) PlayerGlassInk.accentBg else PlayerGlassInk.cardBgSubtle,
        border = BorderStroke(0.5.dp, if (selected) PlayerGlassInk.accentBorder else PlayerGlassInk.border),
    ) {
        Row(
            Modifier.fillMaxWidth().heightIn(min = 48.dp)
                .selectable(selected, enabled = enabled, role = Role.RadioButton, onClick = onClick)
                .padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    title, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold,
                    color = if (enabled || selected) PlayerGlassInk.textPrimary else PlayerGlassInk.textSecondary,
                )
                Text(detail, style = FilewayTheme.text.metadata, color = PlayerGlassInk.textSecondary)
            }
            RadioButton(
                selected = selected,
                onClick = null,
                enabled = enabled,
                colors = RadioButtonDefaults.colors(
                    selectedColor = PlayerGlassInk.accent,
                    unselectedColor = PlayerGlassInk.textSecondary,
                    disabledSelectedColor = PlayerGlassInk.accent,
                    disabledUnselectedColor = PlayerGlassInk.textSecondary.copy(alpha = 0.35f),
                ),
            )
        }
    }
}
