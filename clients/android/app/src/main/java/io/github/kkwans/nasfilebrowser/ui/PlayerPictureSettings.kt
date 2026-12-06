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
    SdrPicturePreset("暗场提亮", VideoPictureAdjustments(brightness = 0.14f, contrast = 0.08f, saturation = 0.06f, exposure = 0.42f, warmth = 0f)),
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
    onEnabledChange: (Boolean) -> Unit,
    onAdjust: (VideoPictureAdjustments) -> Unit,
    onReset: () -> Unit,
) {
    val applying = state.phase in setOf(VideoPicturePhase.REOPENING, VideoPicturePhase.AWAITING_FIRST_FRAME, VideoPicturePhase.RESTORING)
    val active = state.phase == VideoPicturePhase.ACTIVE
    val colors = MaterialTheme.colorScheme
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
        shape = RoundedCornerShape(16.dp),
        color = colors.surfaceContainerLow.copy(alpha = 0.72f),
        border = BorderStroke(1.dp, colors.outlineVariant.copy(alpha = 0.45f)),
    ) {
        Column(
            Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("SDR 高级画面调节", style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold))
                        Surface(
                            shape = RoundedCornerShape(999.dp),
                            color = if (active) colors.primary.copy(alpha = 0.16f) else colors.surfaceContainerHighest,
                        ) {
                            Text(
                                if (active) "已启用" else "原画",
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
                                style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Medium),
                                color = if (active) colors.primary else colors.onSurfaceVariant,
                            )
                        }
                    }
                    Text(
                        when {
                            applying && state.phase == VideoPicturePhase.RESTORING -> "正在恢复原画…"
                            applying -> "正在启用画面处理管线，等待首帧…"
                            !state.supported -> state.reason ?: "当前视频暂不支持画面调节"
                            else -> "像素级实时增强，超亮增益可突破系统屏幕亮度限制"
                        },
                        style = FilewayTheme.text.metadata,
                        color = colors.onSurfaceVariant,
                    )
                }
                Switch(
                    checked = active || state.phase == VideoPicturePhase.REOPENING || state.phase == VideoPicturePhase.AWAITING_FIRST_FRAME,
                    onCheckedChange = onEnabledChange,
                    enabled = !applying && (active || state.supported),
                )
            }
            state.error?.let {
                Text(it, style = FilewayTheme.text.metadata, color = colors.error)
            }
            if (active || applying) {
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
                            color = if (selected) colors.primary.copy(alpha = 0.18f) else colors.surfaceContainerHigh.copy(alpha = 0.7f),
                            border = BorderStroke(
                                1.dp,
                                if (selected) colors.primary.copy(alpha = 0.7f) else colors.outlineVariant.copy(alpha = 0.45f),
                            ),
                        ) {
                            Text(
                                preset.name,
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
                                style = MaterialTheme.typography.labelMedium.copy(
                                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                                ),
                                color = if (selected) colors.primary else colors.onSurface,
                            )
                        }
                    }
                }
                HorizontalDivider(color = colors.outlineVariant.copy(alpha = 0.35f))
                PictureAdjustmentSliderRow(
                    title = "超亮曝光增益",
                    subtitle = "突破手机最大亮度限制，提亮偏暗影片",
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
                        Text("恢复中性")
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
    onPolicyChange: (HdrDisplayPolicy) -> Unit,
    onHeadroomChange: (Float) -> Unit,
    onBrightnessLockChange: (Boolean) -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val supportsHeadroom = Build.VERSION.SDK_INT >= 34
    val customHeadroom = settings.policy == HdrDisplayPolicy.STABLE_HDR
    var headroomDraft by remember(settings.headroom) { mutableFloatStateOf(settings.headroom.coerceIn(1.2f, 6.0f)) }

    Surface(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp),
        shape = RoundedCornerShape(16.dp),
        color = colors.surfaceContainerLow.copy(alpha = 0.72f),
        border = BorderStroke(1.dp, colors.outlineVariant.copy(alpha = 0.45f)),
    ) {
        Column(
            Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 14.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("HDR / 杜比视界专属调节", style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold), modifier = Modifier.weight(1f))
                Surface(
                    shape = RoundedCornerShape(999.dp),
                    color = colors.tertiaryContainer.copy(alpha = 0.75f),
                ) {
                    Text(
                        if (customHeadroom) "自定义峰值" else "系统自动",
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
                        style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Medium),
                        color = colors.onTertiaryContainer,
                    )
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                @Composable fun hdrPresetChip(label: String, selected: Boolean, onClick: () -> Unit) {
                    Surface(
                        onClick = onClick,
                        enabled = !busy,
                        shape = RoundedCornerShape(999.dp),
                        color = if (selected) colors.primary.copy(alpha = 0.18f) else colors.surfaceContainerHigh.copy(alpha = 0.7f),
                        border = BorderStroke(
                            1.dp,
                            if (selected) colors.primary.copy(alpha = 0.7f) else colors.outlineVariant.copy(alpha = 0.45f),
                        ),
                    ) {
                        Text(
                            label,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
                            style = MaterialTheme.typography.labelMedium.copy(
                                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                            ),
                            color = if (selected) colors.primary else colors.onSurface,
                        )
                    }
                }
                hdrPresetChip("原画自动", settings.policy == HdrDisplayPolicy.SYSTEM) {
                    onPolicyChange(HdrDisplayPolicy.SYSTEM)
                }
                hdrPresetChip("暗场高亮", customHeadroom && settings.headroom >= 3.2f) {
                    headroomDraft = 4.0f
                    onPolicyChange(HdrDisplayPolicy.STABLE_HDR)
                    onHeadroomChange(4.0f)
                    if (!settings.brightnessLock) onBrightnessLockChange(true)
                }
                hdrPresetChip("柔和护眼", customHeadroom && settings.headroom < 2.2f) {
                    headroomDraft = 1.6f
                    onPolicyChange(HdrDisplayPolicy.STABLE_HDR)
                    onHeadroomChange(1.6f)
                }
            }

            if (supportsHeadroom) {
                HorizontalDivider(color = colors.outlineVariant.copy(alpha = 0.35f))
                PictureAdjustmentSliderRow(
                    title = "HDR 峰值亮度余量",
                    subtitle = display.ratio?.let {
                        "突破 SDR 亮度上限 · 当前屏幕动态余量 ${String.format(Locale.US, "%.2f×", it)}"
                    } ?: "控制 HDR 硬件高光动态余量，改善暗场 HDR 亮度",
                    badge = if (!customHeadroom) "自动" else String.format(Locale.US, "%.1f×", headroomDraft),
                    highlighted = customHeadroom,
                    value = headroomDraft,
                    minimum = 1.2f,
                    maximum = 6.0f,
                    enabled = !busy,
                    onChange = { next ->
                        headroomDraft = next
                        if (!customHeadroom) onPolicyChange(HdrDisplayPolicy.STABLE_HDR)
                        onHeadroomChange(next)
                    },
                )
            }

            HorizontalDivider(color = colors.outlineVariant.copy(alpha = 0.35f))
            Row(Modifier.fillMaxWidth().heightIn(min = 52.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f).padding(end = 12.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text("固定播放亮度", style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Medium))
                    Text("减少环境光传感器压暗 HDR 暗场画面，仍可手动滑动调节。",
                        style = FilewayTheme.text.metadata, color = colors.onSurfaceVariant)
                }
                Switch(settings.brightnessLock, enabled = !busy, onCheckedChange = onBrightnessLockChange)
            }
            Text(
                "HDR 与 SDR 配置彼此独立互不干扰；如需对极暗 HDR 影片使用像素级曝光增益，可在上方切换「SDR 兼容模式」。",
                style = FilewayTheme.text.metadata,
                color = colors.onSurfaceVariant,
            )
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
    val colors = MaterialTheme.colorScheme
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.dp)) {
                Text(title, style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Medium))
                if (!subtitle.isNullOrBlank()) {
                    Text(subtitle, style = FilewayTheme.text.metadata, color = colors.onSurfaceVariant)
                }
            }
            Surface(
                shape = RoundedCornerShape(8.dp),
                color = if (highlighted) colors.primary.copy(alpha = 0.16f) else colors.surfaceContainerHighest.copy(alpha = 0.8f),
            ) {
                Text(
                    badge,
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                    style = MaterialTheme.typography.labelSmall.copy(
                        fontWeight = FontWeight.SemiBold,
                        fontFeatureSettings = "tnum",
                    ),
                    color = if (highlighted) colors.primary else colors.onSurfaceVariant,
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
