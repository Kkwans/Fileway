package io.github.kkwans.nasfilebrowser.ui

import android.os.Build
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import io.github.kkwans.nasfilebrowser.data.*
import io.github.kkwans.nasfilebrowser.player.HdrDisplayInfo
import io.github.kkwans.nasfilebrowser.ui.designsystem.FilewayTheme
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

private data class SdrPicturePreset(val name: String, val value: VideoPictureAdjustments)

private val SDR_PRESETS = listOf(
    SdrPicturePreset("标准原画", VideoPictureAdjustments()),
    SdrPicturePreset("暗场提亮", VideoPictureAdjustments(brightness = 0.14f, contrast = 0.08f, saturation = 0.06f, exposure = 0.48f, warmth = 0f)),
    SdrPicturePreset("鲜艳通透", VideoPictureAdjustments(brightness = 0.06f, contrast = 0.22f, saturation = 0.30f, exposure = 0.12f, warmth = 0f)),
    SdrPicturePreset("影院暖调", VideoPictureAdjustments(brightness = 0.02f, contrast = 0.14f, saturation = -0.05f, exposure = 0.05f, warmth = 0.28f)),
)

private fun isClosePreset(a: VideoPictureAdjustments, b: VideoPictureAdjustments): Boolean =
    abs(a.brightness - b.brightness) < 0.03f &&
        abs(a.contrast - b.contrast) < 0.03f &&
        abs(a.saturation - b.saturation) < 0.03f &&
        abs(a.exposure - b.exposure) < 0.03f &&
        abs(a.warmth - b.warmth) < 0.03f

@Composable
internal fun PlayerPictureSettings(
    state: VideoPictureState,
    mode: PlayerPictureMode,
    onEnabledChange: (Boolean) -> Unit,
    onAdjust: (VideoPictureAdjustments) -> Unit,
    onReset: () -> Unit,
) {
    val applying = state.phase in setOf(VideoPicturePhase.REOPENING, VideoPicturePhase.AWAITING_FIRST_FRAME, VideoPicturePhase.RESTORING)
    val active = state.phase == VideoPicturePhase.ACTIVE
    val canEnable = state.supported && (!mode.requested || mode.sdrSelected)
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

    Surface(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp),
        shape = RoundedCornerShape(14.dp),
        color = PlayerGlassInk.cardBg,
        border = BorderStroke(0.8.dp, PlayerGlassInk.border),
    ) {
        Column(
            Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("SDR 画面增强", modifier = Modifier.weight(1f, fill = false),
                            style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold), color = PlayerGlassInk.textPrimary)
                        Surface(
                            shape = RoundedCornerShape(999.dp),
                            color = if (active) PlayerGlassInk.accentBg else PlayerGlassInk.chipBg,
                        ) {
                            Text(
                                if (active) "已启用" else "未增强",
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
                                style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Medium),
                                color = if (active) PlayerGlassInk.accent else PlayerGlassInk.textSecondary,
                            )
                        }
                    }
                    Text(
                        when {
                            mode.status.pending -> "画面切换期间暂不可调节"
                            applying -> "正在启用增强，等待首帧"
                            !state.supported -> state.reason ?: "当前视频暂不支持画面调节"
                            !canEnable -> "SDR 输出尚未确认，暂不可增强"
                            else -> "可调节曝光、亮度、对比度和色彩"
                        },
                        style = FilewayTheme.text.metadata,
                        color = PlayerGlassInk.textSecondary,
                    )
                }
                Switch(
                    checked = active || state.phase == VideoPicturePhase.REOPENING || state.phase == VideoPicturePhase.AWAITING_FIRST_FRAME,
                    onCheckedChange = onEnabledChange,
                    enabled = !applying && !mode.status.pending && (active || canEnable),
                )
            }
            if (active || state.phase == VideoPicturePhase.REOPENING || state.phase == VideoPicturePhase.AWAITING_FIRST_FRAME) {
                Row(
                    modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    SDR_PRESETS.forEach { preset ->
                        val selected = isClosePreset(draft, preset.value)
                        Surface(
                            onClick = { if (active && state.supported) update(preset.value) },
                            enabled = active && state.supported,
                            shape = RoundedCornerShape(999.dp),
                            color = if (selected) PlayerGlassInk.accentBg else PlayerGlassInk.chipBg,
                            border = BorderStroke(
                                1.dp,
                                if (selected) PlayerGlassInk.accentBorder else PlayerGlassInk.border,
                            ),
                        ) {
                            Text(
                                preset.name,
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                                style = MaterialTheme.typography.labelMedium.copy(
                                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                                ),
                                color = if (selected) PlayerGlassInk.accent else PlayerGlassInk.textPrimary,
                            )
                        }
                    }
                }
                HorizontalDivider(color = PlayerGlassInk.divider)
                PictureAdjustmentSliderRow(
                    title = "曝光增益",
                    subtitle = "提亮画面，增益过高可能丢失亮部细节",
                    badge = if (draft.exposure <= 0.005f) "1.00×" else String.format(Locale.US, "%.2f×", 1f + draft.exposure * 0.95f),
                    highlighted = draft.exposure > 0.005f,
                    value = draft.exposure * 100f,
                    minimum = 0f,
                    maximum = 100f,
                    enabled = active && state.supported,
                    onChange = { update(draft.copy(exposure = it / 100f)) },
                )
                PictureAdjustmentSliderRow(
                    title = "画面亮度",
                    badge = formatSignedPercent(draft.brightness),
                    highlighted = abs(draft.brightness) > 0.005f,
                    value = draft.brightness * 100f,
                    minimum = -100f,
                    maximum = 100f,
                    enabled = active && state.supported,
                    onChange = { update(draft.copy(brightness = it / 100f)) },
                )
                PictureAdjustmentSliderRow(
                    title = "对比度",
                    badge = formatSignedPercent(draft.contrast),
                    highlighted = abs(draft.contrast) > 0.005f,
                    value = draft.contrast * 100f,
                    minimum = -100f,
                    maximum = 100f,
                    enabled = active && state.supported,
                    onChange = { update(draft.copy(contrast = it / 100f)) },
                )
                PictureAdjustmentSliderRow(
                    title = "色彩饱和度",
                    badge = formatSignedPercent(draft.saturation),
                    highlighted = abs(draft.saturation) > 0.005f,
                    value = draft.saturation * 100f,
                    minimum = -100f,
                    maximum = 100f,
                    enabled = active && state.supported,
                    onChange = { update(draft.copy(saturation = it / 100f)) },
                )
                PictureAdjustmentSliderRow(
                    title = "色温微调",
                    badge = when {
                        draft.warmth > 0.01f -> "暖 +${(draft.warmth * 100).roundToInt()}"
                        draft.warmth < -0.01f -> "冷 ${(draft.warmth * 100).roundToInt()}"
                        else -> "标准"
                    },
                    highlighted = abs(draft.warmth) > 0.01f,
                    value = draft.warmth * 100f,
                    minimum = -100f,
                    maximum = 100f,
                    enabled = active && state.supported,
                    onChange = { update(draft.copy(warmth = it / 100f)) },
                )
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                    TextButton(
                        onClick = { draft = VideoPictureAdjustments(); issued++; onReset() },
                        enabled = active && state.supported && draft != VideoPictureAdjustments(),
                    ) {
                        Text("恢复中性", color = PlayerGlassInk.accent)
                    }
                }
            }
        }
    }
}

@Composable
internal fun PlayerHdrAdvancedSettings(
    settings: HdrDisplaySettings,
    display: HdrDisplayInfo,
    busy: Boolean,
    canDarkBoost: Boolean,
    darkBoostBlockedReason: String?,
    onEnableDarkBoost: () -> Unit,
    onPolicyAndHeadroomChange: (HdrDisplayPolicy, Float) -> Unit,
    onBrightnessLockChange: (Boolean) -> Unit,
) {
    val supportsHeadroom = Build.VERSION.SDK_INT >= 35
    val customHeadroom = settings.policy == HdrDisplayPolicy.STABLE_HDR
    var headroomDraft by remember(settings.headroom) { mutableFloatStateOf(settings.headroom.coerceIn(1.2f, 6.0f)) }

    Surface(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp),
        shape = RoundedCornerShape(14.dp),
        color = PlayerGlassInk.cardBg,
        border = BorderStroke(0.8.dp, PlayerGlassInk.border),
    ) {
        Column(
            Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("HDR / 杜比视界调节", style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold), color = PlayerGlassInk.textPrimary, modifier = Modifier.weight(1f))
                Surface(
                    shape = RoundedCornerShape(999.dp),
                    color = PlayerGlassInk.goldBg,
                ) {
                    Text(
                        "独立配置",
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
                        style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Medium),
                        color = PlayerGlassInk.gold,
                    )
                }
            }

            Row(Modifier.fillMaxWidth().heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f).padding(end = 12.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text("暗场提亮", style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Medium),
                        color = if (canDarkBoost && !busy) PlayerGlassInk.textPrimary else PlayerGlassInk.textSecondary)
                    Text(
                        if (canDarkBoost) "一键切换至 SDR 兼容管线并提亮暗部细节"
                        else darkBoostBlockedReason ?: "当前片源暂不支持暗场提亮",
                        style = FilewayTheme.text.metadata, color = PlayerGlassInk.textSecondary,
                    )
                }
                Switch(
                    checked = false,
                    enabled = canDarkBoost && !busy,
                    onCheckedChange = { if (it) onEnableDarkBoost() },
                )
            }

            Row(Modifier.fillMaxWidth().heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f).padding(end = 12.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text("固定播放亮度", style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Medium), color = PlayerGlassInk.textPrimary)
                    Text("播放 HDR 时固定当前窗口亮度",
                        style = FilewayTheme.text.metadata, color = PlayerGlassInk.textSecondary)
                }
                Switch(settings.brightnessLock, enabled = !busy, onCheckedChange = onBrightnessLockChange)
            }

            if (supportsHeadroom) {
                HorizontalDivider(color = PlayerGlassInk.divider)
                PictureAdjustmentSliderRow(
                    title = "HDR 高光倍率请求",
                    subtitle = display.ratio?.let {
                        "仅作用于视频画面，系统报告 HDR / SDR 比值 ${String.format(Locale.US, "%.2f×", it)}"
                    } ?: "仅作用于视频画面，实际效果取决于屏幕和系统策略",
                    badge = if (!customHeadroom) "自动" else String.format(Locale.US, "%.1f×", headroomDraft),
                    highlighted = customHeadroom,
                    value = headroomDraft,
                    minimum = 1.2f,
                    maximum = 6.0f,
                    enabled = !busy,
                    onChange = { next ->
                        headroomDraft = next.coerceIn(1.2f, 6.0f)
                        onPolicyAndHeadroomChange(HdrDisplayPolicy.STABLE_HDR, headroomDraft)
                    },
                )
                if (customHeadroom) {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                        TextButton(
                            onClick = { onPolicyAndHeadroomChange(HdrDisplayPolicy.SYSTEM, headroomDraft) },
                            enabled = !busy,
                        ) {
                            Text("恢复系统自动", color = PlayerGlassInk.accent)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun PictureAdjustmentSliderRow(
    title: String,
    badge: String,
    highlighted: Boolean,
    value: Float,
    minimum: Float,
    maximum: Float,
    enabled: Boolean,
    onChange: (Float) -> Unit,
    subtitle: String? = null,
) {
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.dp)) {
                Text(title, style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Medium), color = PlayerGlassInk.textPrimary)
                if (!subtitle.isNullOrBlank()) {
                    Text(subtitle, style = FilewayTheme.text.metadata, color = PlayerGlassInk.textSecondary)
                }
            }
            Surface(
                shape = RoundedCornerShape(8.dp),
                color = if (highlighted) PlayerGlassInk.accentBg else PlayerGlassInk.chipBg,
            ) {
                Text(
                    badge,
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                    style = MaterialTheme.typography.labelSmall.copy(
                        fontWeight = FontWeight.SemiBold,
                        fontFeatureSettings = "tnum",
                    ),
                    color = if (highlighted) PlayerGlassInk.accent else PlayerGlassInk.textSecondary,
                )
            }
        }
        PlayerSlider(
            value = value,
            maximum = maximum,
            minimum = minimum,
            label = title,
            enabled = enabled,
            change = onChange,
            description = badge,
        )
    }
}

private fun formatSignedPercent(value: Float): String {
    val pct = (value * 100f).roundToInt()
    return when {
        pct > 0 -> "+$pct"
        pct < 0 -> "$pct"
        else -> "0"
    }
}
