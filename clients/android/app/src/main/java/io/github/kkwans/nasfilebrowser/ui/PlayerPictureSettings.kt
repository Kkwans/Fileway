package io.github.kkwans.nasfilebrowser.ui

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import io.github.kkwans.nasfilebrowser.data.VideoPictureAdjustments
import io.github.kkwans.nasfilebrowser.data.VideoPicturePhase
import io.github.kkwans.nasfilebrowser.data.VideoPictureState
import io.github.kkwans.nasfilebrowser.ui.designsystem.FilewayTheme
import kotlin.math.roundToInt

@Composable
internal fun PlayerPictureSettings(state: VideoPictureState, onEnabledChange: (Boolean) -> Unit,
    onAdjust: (VideoPictureAdjustments) -> Unit, onReset: () -> Unit) {
    val applying = state.phase in setOf(VideoPicturePhase.REOPENING, VideoPicturePhase.AWAITING_FIRST_FRAME, VideoPicturePhase.RESTORING)
    val active = state.phase == VideoPicturePhase.ACTIVE
    var draft by remember(state.mediaGeneration) { mutableStateOf(state.adjustments) }
    var issued by remember(state.mediaGeneration) { mutableLongStateOf(state.requestSequence) }
    LaunchedEffect(state.mediaGeneration, state.phase, state.requestSequence, state.error) {
        if (!active || state.error != null || state.requestSequence >= issued) {
            draft = state.adjustments
            issued = state.requestSequence
        }
    }
    fun update(next: VideoPictureAdjustments) {
        draft = next
        issued++
        onAdjust(next)
    }
    Column(Modifier.fillMaxWidth().padding(horizontal = 24.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        HorizontalDivider(Modifier.padding(vertical = 8.dp))
        Row(Modifier.fillMaxWidth().heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("SDR 画面调节", Modifier.weight(1f), style = MaterialTheme.typography.titleSmall)
            Switch(checked = active || state.phase == VideoPicturePhase.REOPENING || state.phase == VideoPicturePhase.AWAITING_FIRST_FRAME,
                onCheckedChange = onEnabledChange, enabled = !applying && (active || state.supported))
        }
        Text(when {
            applying && state.phase == VideoPicturePhase.RESTORING -> "正在恢复原画…"
            applying -> "正在启用画面处理，等待首帧…"
            !state.supported -> state.reason ?: "当前视频暂不支持画面调节"
            else -> "仅影响当前 SDR 视频的像素，不改变源文件。"
        }, style = FilewayTheme.text.metadata, color = FilewayTheme.status.mediaSecondary)
        state.error?.let { Text(it, style = FilewayTheme.text.metadata, color = MaterialTheme.colorScheme.error) }
        if (active || applying) {
            @Composable fun adjustment(label: String, value: Float, update: (Float) -> Unit) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text(label, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                    Text("${(value * 100).roundToInt()}", style = FilewayTheme.text.metadata)
                }
                PlayerSlider(value * 100f, maximum = 100f, minimum = -100f, label = label,
                    enabled = active && state.supported, change = { update(it / 100f) }, description = "${(value * 100).roundToInt()}")
            }
            adjustment("亮度", draft.brightness) { update(draft.copy(brightness = it)) }
            adjustment("对比度", draft.contrast) { update(draft.copy(contrast = it)) }
            adjustment("饱和度", draft.saturation) { update(draft.copy(saturation = it)) }
            TextButton(onClick = { draft = VideoPictureAdjustments(); issued++; onReset() }, enabled = active && state.supported && draft != VideoPictureAdjustments(),
                modifier = Modifier.heightIn(min = 48.dp)) { Text("恢复中性") }
        }
    }
}
