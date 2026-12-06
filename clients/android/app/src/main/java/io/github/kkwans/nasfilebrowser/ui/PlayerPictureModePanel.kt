package io.github.kkwans.nasfilebrowser.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import io.github.kkwans.nasfilebrowser.player.ActiveVideoOutput
import io.github.kkwans.nasfilebrowser.player.SdrToneMappingPhase
import io.github.kkwans.nasfilebrowser.player.SdrToneMappingState
import io.github.kkwans.nasfilebrowser.ui.designsystem.FilewayTheme

/** One choice owns the picture mode. A pending request is never a confirmed check mark. */
@Composable internal fun PlayerPictureModePanel(output: ActiveVideoOutput, source: String, requested: Boolean,
    mapping: SdrToneMappingState, enabled: Boolean, choose: (Boolean) -> Unit) {
    val switching = mapping.phase == SdrToneMappingPhase.SWITCHING
    val sdrActive = requested && mapping.phase == SdrToneMappingPhase.ACTIVE
    val hdrSource = source.startsWith("HDR") || source == "杜比视界"
    val colors = MaterialTheme.colorScheme
    Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(16.dp),
            color = colors.surfaceContainerHigh.copy(alpha = 0.72f),
            border = BorderStroke(1.dp, colors.outlineVariant.copy(alpha = 0.45f)),
        ) {
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 14.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("画面输出", style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold))
                        Surface(
                            shape = RoundedCornerShape(999.dp),
                            color = if (hdrSource) colors.tertiaryContainer.copy(alpha = 0.75f) else colors.primaryContainer.copy(alpha = 0.7f),
                        ) {
                            Text(
                                text = source,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
                                style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Medium),
                                color = if (hdrSource) colors.onTertiaryContainer else colors.onPrimaryContainer,
                            )
                        }
                    }
                    Text(
                        if (output == ActiveVideoOutput.UNKNOWN) "正在确认输出 · 片源 $source" else output.label,
                        style = FilewayTheme.text.metadata,
                        color = colors.onSurfaceVariant,
                    )
                }
                PlayerRangeBadge(output)
            }
        }
        Column(Modifier.fillMaxWidth().selectableGroup(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            @Composable fun modeCard(title: String, detail: String, selected: Boolean, available: Boolean, action: () -> Unit) {
                Surface(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(14.dp))
                        .selectable(selected, enabled = enabled && !switching && available, role = Role.RadioButton, onClick = action),
                    shape = RoundedCornerShape(14.dp),
                    color = if (selected) colors.primary.copy(alpha = 0.13f) else colors.surfaceContainerLow.copy(alpha = 0.65f),
                    border = BorderStroke(
                        if (selected) 1.25.dp else 1.dp,
                        if (selected) colors.primary.copy(alpha = 0.65f) else colors.outlineVariant.copy(alpha = 0.4f),
                    ),
                ) {
                    Row(
                        Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                            Text(
                                title,
                                style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold),
                                color = if (available) colors.onSurface else colors.onSurfaceVariant.copy(alpha = 0.6f),
                            )
                            Text(detail, style = FilewayTheme.text.metadata, color = colors.onSurfaceVariant)
                        }
                        RadioButton(selected, onClick = null, enabled = enabled && !switching && available)
                    }
                }
            }
            modeCard("自动原画（推荐）", "保留视频原始动态范围；HDR / 杜比视界由屏幕硬件直接渲染。", !requested, true) { choose(false) }
            modeCard(
                "SDR 兼容模式",
                if (hdrSource) "将 HDR 映射为标准画面，适合偏暗或色调异常时切换。" else "当前片源为标准 SDR，无需从 HDR 转换。",
                sdrActive,
                hdrSource || requested,
            ) { choose(true) }
        }
        if (switching) Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
            Text("正在切换画面管线…", style = FilewayTheme.text.metadata, color = colors.onSurfaceVariant)
        }
        if (mapping.phase in setOf(SdrToneMappingPhase.FAILED, SdrToneMappingPhase.UNCONFIRMED)) {
            Text(mapping.reason ?: "此设备暂时无法完成转换，请使用自动模式。", style = FilewayTheme.text.metadata,
                color = colors.error)
            TextButton({ choose(false) }, enabled = enabled) { Text("恢复自动模式") }
        }
        if (mapping.phase == SdrToneMappingPhase.ACTIVE) mapping.reason?.let {
            Text(it, style = FilewayTheme.text.metadata, color = colors.onSurfaceVariant)
        }
    }
}
