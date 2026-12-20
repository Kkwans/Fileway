package io.github.kkwans.nasfilebrowser.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.kkwans.nasfilebrowser.R
import io.github.kkwans.nasfilebrowser.app.ClientModel
import io.github.kkwans.nasfilebrowser.data.SubtitleFontCatalog
import io.github.kkwans.nasfilebrowser.data.TextSubtitleAppearance
import io.github.kkwans.nasfilebrowser.ui.designsystem.FilewayRadius
import io.github.kkwans.nasfilebrowser.ui.designsystem.FilewaySelectionRow
import io.github.kkwans.nasfilebrowser.ui.designsystem.FilewayTheme
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

/** Edit the local text style, leaving per-video timing and authored subtitle tracks to the player. */
@Composable
internal fun SettingsSubtitleAppearance(model: ClientModel) {
    val context = LocalContext.current
    val preferences = model.playbackPreferences
    val saved by preferences.textSubtitleAppearance.collectAsStateWithLifecycle()
    val fonts by SubtitleFontCatalog.state.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    var draft by remember { mutableStateOf<TextSubtitleAppearance?>(null) }
    var saving by remember { mutableStateOf(false) }
    var chooseFont by remember { mutableStateOf(false) }
    val shown = draft ?: saved
    val font = fonts.resolve(shown.fontKey)
    LaunchedEffect(Unit) { SubtitleFontCatalog.request() }

    fun commit(next: TextSubtitleAppearance, fontOnly: Boolean = false) {
        if (saving) return
        if (next == saved) { draft = null; return }
        draft = next
        saving = true
        scope.launch {
            try {
                if (fontOnly) preferences.saveDefaultSubtitleFont(next.fontKey)
                else preferences.saveTextSubtitleAppearance(next)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                context.showFilewayFeedback("字幕外观未能保存，请重试")
            } finally {
                saving = false
                draft = null
            }
        }
    }

    SettingsGroup("默认文本字幕") {
        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Box(
                Modifier.fillMaxWidth().heightIn(min = 104.dp).clip(RoundedCornerShape(FilewayRadius.medium))
                    .background(FilewayTheme.status.mediaCanvas).padding(12.dp),
                contentAlignment = Alignment.BottomCenter,
            ) {
                Text(
                    "栖卷 · 字幕预览 Aa", color = Color.White,
                    fontSize = (18 * shown.scale).sp, lineHeight = (26 * shown.scale).sp,
                    fontFamily = FontFamily(font.typeface ?: android.graphics.Typeface.DEFAULT),
                    modifier = Modifier.padding(bottom = 80.dp * shown.bottomPadding)
                        .background(Color.Black.copy(alpha = shown.backgroundOpacity)),
                )
            }
            Text(
                "仅用于普通文本字幕。ASS、SSA 和位图字幕保留原有样式。",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            @Composable fun control(
                label: String, value: Float, range: ClosedFloatingPointRange<Float>,
                change: (Float) -> TextSubtitleAppearance,
            ) {
                val percent = "${(value * 100).roundToInt()}%"
                Column {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(label, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                        Text(percent, style = MaterialTheme.typography.labelLarge.copy(fontFeatureSettings = "tnum"))
                    }
                    PlayerSlider(
                        value, range.endInclusive, "字幕$label", enabled = !saving, minimum = range.start,
                        mediaSurface = false, description = percent,
                        change = { draft = change(it) }, finish = { draft?.let { commit(it) } },
                    )
                }
            }
            control("字号", shown.scale, .5f..2f) { shown.copy(scale = it) }
            control("底边距", shown.bottomPadding, 0f.. .4f) { shown.copy(bottomPadding = it) }
            control("黑色背景不透明度", shown.backgroundOpacity, 0f..1f) { shown.copy(backgroundOpacity = it) }
        }
        SettingsAction("字幕字体", font.label, R.drawable.ic_subtitles, enabled = !saving) { chooseFont = true }
        FilewayTextButton(
            onClick = { commit(TextSubtitleAppearance()) },
            enabled = !saving && shown != TextSubtitleAppearance(),
            modifier = Modifier.align(Alignment.End).padding(horizontal = 8.dp).heightIn(min = 48.dp),
        ) { Text("恢复默认字幕外观") }
    }
    if (chooseFont) FileOperationSheet("字幕字体", { chooseFont = false }) {
        LazyColumn(Modifier.weight(1f, fill = false).fillMaxWidth().selectableGroup(),
            verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (fonts.loading || fonts.failed || fonts.missing(shown.fontKey)) item {
                Text(if (fonts.loading) "正在读取可用字体…" else "部分字体不可用，可以选择默认字体或跟随系统。")
            }
            items(fonts.options, key = { it.key }) { option ->
                FilewaySelectionRow(
                    option.label, selected = font.key == option.key,
                    titleStyle = MaterialTheme.typography.bodyMedium.copy(
                        fontFamily = FontFamily(option.typeface ?: android.graphics.Typeface.DEFAULT),
                    ),
                ) {
                    chooseFont = false
                    commit(saved.copy(fontKey = option.key), fontOnly = true)
                }
            }
        }
    }
}
