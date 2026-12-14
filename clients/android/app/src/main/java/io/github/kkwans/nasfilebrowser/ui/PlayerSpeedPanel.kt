package io.github.kkwans.nasfilebrowser.ui

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import io.github.kkwans.nasfilebrowser.R
import io.github.kkwans.nasfilebrowser.ui.designsystem.FilewayMotion
import io.github.kkwans.nasfilebrowser.ui.designsystem.FilewayTheme
import io.github.kkwans.nasfilebrowser.data.DefaultPlaybackRatePresets
import io.github.kkwans.nasfilebrowser.data.parsePlaybackRate

@Composable internal fun PlayerSpeedHome(
    rate: Float,
    holdRate: Float,
    presets: List<Float>,
    onPreset: (Float) -> Unit,
    onEdit: (Boolean) -> Unit,
    onEditPresets: () -> Unit,
) {
    Column(
        Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        if (rate !in presets) {
            Text(
                "当前 ${rate}×",
                style = FilewayTheme.text.metadata.copy(fontFeatureSettings = "tnum"),
                color = FilewayTheme.status.mediaSecondary,
            )
        }
        presets.chunked(3).forEach { row ->
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                row.forEach { value ->
                    val chosen = rate == value
                    val primary = FilewayTheme.colors.primary
                    val interactionSource = remember { MutableInteractionSource() }
                    val pressed by interactionSource.collectIsPressedAsState()
                    val scale by animateFloatAsState(
                        targetValue = if (pressed) 0.96f else 1f,
                        animationSpec = tween(FilewayMotion.press),
                        label = "speedChipScale",
                    )
                    val chipShape = RoundedCornerShape(14.dp)
                    val bgBrush = if (chosen) {
                        Brush.radialGradient(
                            colors = listOf(
                                lerp(primary, Color.White, 0.18f).copy(alpha = if (pressed) 0.44f else 0.34f),
                                primary.copy(alpha = if (pressed) 0.24f else 0.16f),
                            ),
                        )
                    } else {
                        Brush.verticalGradient(
                            listOf(
                                Color.White.copy(alpha = if (pressed) 0.16f else 0.09f),
                                Color.White.copy(alpha = if (pressed) 0.08f else 0.035f),
                            ),
                        )
                    }
                    val borderBrush = if (chosen) {
                        Brush.verticalGradient(
                            listOf(
                                lerp(primary, Color.White, 0.55f).copy(alpha = 0.95f),
                                primary.copy(alpha = 0.48f),
                            ),
                        )
                    } else {
                        Brush.verticalGradient(
                            listOf(
                                Color.White.copy(alpha = 0.19f),
                                Color.White.copy(alpha = 0.06f),
                            ),
                        )
                    }
                    Box(
                        contentAlignment = Alignment.Center,
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = 46.dp)
                            .graphicsLayer {
                                scaleX = scale
                                scaleY = scale
                            }
                            .clip(chipShape)
                            .background(bgBrush, chipShape)
                            .then(
                                if (chosen) Modifier.background(
                                    Brush.verticalGradient(
                                        0.0f to Color.White.copy(alpha = 0.22f),
                                        0.55f to Color.Transparent,
                                    ),
                                    chipShape,
                                ) else Modifier,
                            )
                            .border(BorderStroke(if (chosen) 1.1.dp else 0.75.dp, borderBrush), chipShape)
                            .clickable(
                                interactionSource = interactionSource,
                                indication = null,
                                role = Role.Button,
                                onClick = { onPreset(value) },
                            )
                            .semantics { selected = chosen }
                            .padding(horizontal = 4.dp, vertical = 8.dp),
                    ) {
                        Text(
                            "${value}×",
                            style = MaterialTheme.typography.labelLarge.copy(
                                fontWeight = if (chosen) FontWeight.SemiBold else FontWeight.Medium,
                                fontFeatureSettings = "tnum",
                            ),
                            color = if (chosen) Color.White else FilewayTheme.status.mediaContent,
                        )
                    }
                }
                repeat(3 - row.size) { Spacer(Modifier.weight(1f)) }
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            PlayerGlassCapsuleButton(
                onClick = { onEdit(false) },
                modifier = Modifier.weight(1f),
            ) { Text("自定义播放速度") }
            PlayerGlassIconButton(onClick = onEditPresets) {
                FilewayIcon(R.drawable.ic_edit, "编辑倍速预设", Modifier.size(20.dp))
            }
        }
        Box(
            Modifier
                .fillMaxWidth()
                .padding(vertical = 2.dp)
                .height(0.75.dp)
                .background(
                    Brush.horizontalGradient(
                        listOf(
                            Color.Transparent,
                            Color.White.copy(alpha = 0.14f),
                            Color.White.copy(alpha = 0.14f),
                            Color.Transparent,
                        ),
                    ),
                ),
        )
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text("长按倍速 · ${holdRate}×", style = MaterialTheme.typography.titleMedium.copy(fontFeatureSettings = "tnum"))
            Text("松手立即恢复长按前的速度", style = FilewayTheme.text.metadata, color = FilewayTheme.status.mediaSecondary)
        }
        PlayerGlassCapsuleButton(
            onClick = { onEdit(true) },
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text("调整长按倍速")
        }
    }
}

private data class SpeedPresetDraft(val id: Int, val text: String)

@Composable internal fun PlayerSpeedPresetsEditor(
    presets: List<Float>, saving: Boolean, saveError: String?, onSave: (List<Float>) -> Unit,
) {
    var nextId by remember { mutableIntStateOf(presets.size) }
    val rows = remember { mutableStateListOf<SpeedPresetDraft>().apply {
        addAll(presets.mapIndexed { index, value -> SpeedPresetDraft(index, value.toString()) })
    } }
    val parsed = rows.map { parsePlaybackRate(it.text) }
    val valid = rows.isNotEmpty() && parsed.all { it != null }
    LazyColumn(Modifier.fillMaxWidth(), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        items(rows, key = { it.id }) { row ->
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(row.text, { value ->
                    val index = rows.indexOfFirst { it.id == row.id }
                    if (index >= 0) rows[index] = row.copy(text = value)
                }, modifier = Modifier.weight(1f), shape = MaterialTheme.shapes.medium,
                    singleLine = true, enabled = !saving, isError = parsePlaybackRate(row.text) == null,
                    label = { Text("倍速") }, suffix = { Text("×") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal))
                FilewayIconButton(onClick = { rows.removeAll { it.id == row.id } }, enabled = !saving, modifier = Modifier.size(48.dp)) {
                    FilewayIcon(R.drawable.ic_trash, "移除此倍速预设", Modifier.size(22.dp))
                }
            }
        }
        item {
            PlayerGlassCapsuleButton(
                onClick = { rows.add(SpeedPresetDraft(nextId++, "")) },
                enabled = !saving,
                modifier = Modifier.fillMaxWidth(),
            ) {
                FilewayIcon(R.drawable.ic_add, null, Modifier.size(20.dp)); Spacer(Modifier.width(8.dp)); Text("添加倍速")
            }
        }
        item {
            Text(saveError ?: if (rows.isEmpty()) "至少保留一个预设" else if (!valid) "请输入 0.1–5 之间的倍速" else "保存到本机 · 按倍速排序，重复项合并",
                style = FilewayTheme.text.metadata,
                color = if (saveError != null || !valid) MaterialTheme.colorScheme.error else FilewayTheme.status.mediaSecondary)
        }
        item {
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                PlayerGlassCapsuleButton(
                    onClick = {
                        rows.clear()
                        rows.addAll(DefaultPlaybackRatePresets.map { SpeedPresetDraft(nextId++, it.toString()) })
                    },
                    enabled = !saving,
                    modifier = Modifier.weight(1f),
                ) { Text("恢复默认") }
                FilewayButton(onClick = { onSave(parsed.filterNotNull()) }, enabled = valid && !saving,
                    modifier = Modifier.weight(1f).heightIn(min = 48.dp)) { Text(if (saving) "正在保存…" else "保存") }
            }
        }
    }
}

@Composable internal fun PlayerSpeedEditor(
    value: String,
    hold: Boolean,
    error: String?,
    saving: Boolean,
    onValue: (String) -> Unit,
    onApply: () -> Unit,
) {
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { focus.requestFocus() }
    Column(
        Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        OutlinedTextField(
            value = value, onValueChange = onValue,
            shape = MaterialTheme.shapes.medium,
            modifier = Modifier.fillMaxWidth().focusRequester(focus),
            label = { Text(if (hold) "长按倍速" else "自定义倍速") },
            supportingText = { Text(error ?: "支持 0.1–5 倍速") },
            isError = error != null, enabled = !saving, singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
        )
        FilewayButton(onClick = onApply, enabled = !saving, shape = MaterialTheme.shapes.medium, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
            Text(if (saving) "正在保存…" else if (hold) "保存到此设备" else "应用")
        }
    }
}
