package io.github.kkwans.nasfilebrowser.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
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
    Column(Modifier.fillMaxWidth().padding(horizontal = 24.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text("当前画面", style = MaterialTheme.typography.titleSmall)
                Text(if (output == ActiveVideoOutput.UNKNOWN) "正在确认输出 · 片源 $source" else output.label,
                    style = FilewayTheme.text.metadata, color = FilewayTheme.colors.onSurfaceVariant)
            }
            PlayerRangeBadge(output, source)
        }
        Column(Modifier.fillMaxWidth().selectableGroup()) {
            @Composable fun mode(title: String, detail: String, selected: Boolean, available: Boolean, action: () -> Unit) {
                Row(Modifier.fillMaxWidth().selectable(selected, enabled = enabled && !switching && available,
                    role = Role.RadioButton, onClick = action).heightIn(min = 72.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f).padding(end = 16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(title, style = MaterialTheme.typography.bodyLarge)
                        Text(detail, style = FilewayTheme.text.metadata, color = FilewayTheme.colors.onSurfaceVariant)
                    }
                    RadioButton(selected, onClick = null, enabled = enabled && !switching && available)
                }
            }
            mode("自动（推荐）", "保留视频原画；HDR、杜比视界由设备自动播放。", !requested, true) { choose(false) }
            mode("SDR 兼容模式", if (hdrSource) "将 HDR 转为普通画面，适合偏暗或显示异常时尝试。" else "当前片源无需从 HDR 转换。",
                sdrActive, hdrSource || requested) { choose(true) }
        }
        if (switching) Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
            Text("正在切换画面…", style = FilewayTheme.text.metadata)
        }
        if (mapping.phase in setOf(SdrToneMappingPhase.FAILED, SdrToneMappingPhase.UNCONFIRMED)) {
            Text(mapping.reason ?: "此设备暂时无法完成转换，请使用自动模式。", style = FilewayTheme.text.metadata,
                color = FilewayTheme.colors.error)
            TextButton({ choose(false) }, enabled = enabled) { Text("恢复自动模式") }
        }
        if (mapping.phase == SdrToneMappingPhase.ACTIVE) mapping.reason?.let {
            Text(it, style = FilewayTheme.text.metadata, color = FilewayTheme.colors.onSurfaceVariant)
        }
    }
}
