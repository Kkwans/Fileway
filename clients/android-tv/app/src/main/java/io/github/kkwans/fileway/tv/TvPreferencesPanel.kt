package io.github.kkwans.fileway.tv

import android.view.KeyEvent
import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.horizontalDrag
import androidx.compose.ui.graphics.Color
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import io.github.kkwans.fileway.tv.medialibrary.MediaArtwork
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.*
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.tv.material3.*
import io.github.kkwans.fileway.design.R as Art
import io.github.kkwans.nasfilebrowser.data.VideoDecodePolicy
import kotlin.math.roundToInt

@Composable
internal fun Modifier.preferencePanel(): Modifier {
    val roles = LocalTvSurfaces.current
    val fill = if (LocalTvDisplay.current.transparency) roles.chrome else roles.chrome.copy(alpha = 1f)
    return clip(panelShape).background(fill).border(.75.dp, roles.outline, panelShape)
}

private val panelShape = RoundedCornerShape(18.dp)

@Composable
internal fun Modifier.preferencePill() = border(.75.dp, LocalTvSurfaces.current.outline, CircleShape)

@Composable
private fun Modifier.preferenceRule(): Modifier {
    val line = LocalTvSurfaces.current.outline
    return drawBehind {
        val inset = 10.dp.toPx()
        drawLine(line.copy(alpha = line.alpha * .55f), Offset(inset, 0f), Offset(size.width - inset, 0f), 1f)
    }
}

private val modeLabels = mapOf(
    TvMotionMode.AUTO to "跟随系统", TvMotionMode.FULL to "完整动效",
    TvMotionMode.SMOOTH to "流畅优先", TvMotionMode.REDUCED to "减少动效",
)

@Composable
internal fun TvPreferencesPanel(
    modifier: Modifier, model: TvModel, state: TvState, section: TvSettingsSection,
    first: FocusRequester, calibration: FocusRequester, calibrate: () -> Unit, done: () -> Unit,
) {
    val display = state.display
    val defaults = remember { TvState() }
    fun reset() {
        when (section) {
            TvSettingsSection.INTERFACE -> {
                model.setDark(defaults.dark)
                model.setSafePercent(defaults.safePercent)
                model.setColumns(defaults.gridColumns)
                model.setDisplayPreferences(display.copy(fontPercent = defaults.display.fontPercent))
            }
            TvSettingsSection.MOTION -> model.setDisplayPreferences(display.resetMotion())
            TvSettingsSection.PLAYBACK -> {
                model.setSeekStep(defaults.seekStepSeconds)
                model.setControlsTimeout(defaults.controlsTimeoutSeconds)
                model.setDetailsHold(defaults.detailsHoldMillis)
                model.setClockAlways(defaults.clockAlways)
                model.setSpeedAlways(defaults.speedAlways)
                if (model.media.playbackPreferences.videoDecodePolicy.value != VideoDecodePolicy.AUTO) {
                    model.media.setVideoDecodePolicy(VideoDecodePolicy.AUTO)
                }
            }
            else -> Unit
        }
    }
    val top = LocalTvRibbon.current.up
    val selectedMode = remember { FocusRequester() }
    val fallback = if (section == TvSettingsSection.MOTION) selectedMode else FocusRequester.Default
    Column(modifier, verticalArrangement = Arrangement.spacedBy(11.dp)) {
        Row(Modifier.fillMaxWidth().height(40.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(section.title, Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
            TvRibbonAction(::reset, Modifier.height(36.dp).preferencePill().focusProperties { down = first; up = top }, quiet = true) {
                Icon(painterResource(Art.drawable.fileway_ic_refresh), null, Modifier.size(16.dp))
                Spacer(Modifier.width(6.dp))
                Text("恢复默认", style = MaterialTheme.typography.labelMedium)
            }
        }
        PreferencePreview(model, state, section)
        Column(Modifier.weight(1f, fill = false).fillMaxWidth().preferencePanel()
            .verticalScroll(rememberScrollState()).padding(horizontal = 8.dp, vertical = 3.dp)
            .focusRequester(first).focusRestorer(fallback).focusGroup()) {
            when (section) {
                TvSettingsSection.INTERFACE -> {
                    PreferenceSwitch("深色外观", state.dark, model::setDark)
                    PreferenceSlider("界面字号", display.fontPercent, 90..115 step 5, "%", done) {
                        model.setDisplayPreferences(display.copy(fontPercent = it))
                    }
                    PreferenceSlider("屏幕安全区", state.safePercent, 0..8, "%", done, model::setSafePercent)
                    TvOptionRow("校准屏幕边界", calibrate, Modifier.preferenceRule().focusRequester(calibration),
                        value = "查看安全区", destination = true, dense = true)
                    PreferenceSlider("文件网格列数", state.gridColumns, 2..6, " 列", done, model::setColumns)
                }
                TvSettingsSection.MOTION -> {
                    Row(Modifier.fillMaxWidth().preferencePill().focusGroup(), horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                        modeLabels.forEach { (mode, label) ->
                            TvRibbonAction({ model.setDisplayPreferences(display.copy(motionMode = mode)) },
                                Modifier.weight(1f).height(43.dp)
                                    .then(if (mode == display.motionMode) Modifier.focusRequester(selectedMode) else Modifier),
                                selected = mode == display.motionMode, quiet = true) {
                                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center,
                                    verticalAlignment = Alignment.CenterVertically) {
                                    if (mode == display.motionMode) {
                                        Icon(painterResource(Art.drawable.fileway_ic_check), null, Modifier.size(16.dp))
                                        Spacer(Modifier.width(5.dp))
                                    }
                                    Text(label, style = MaterialTheme.typography.labelMedium, maxLines = 1)
                                }
                            }
                        }
                    }
                    PreferenceSlider("动效速度", display.speedPercent, 60..160 step 10, "%", done) {
                        model.setDisplayPreferences(display.copy(speedPercent = it))
                    }
                    PreferenceSlider("焦点放大", display.focusPercent, 100..105, "%", done) {
                        model.setDisplayPreferences(display.copy(focusPercent = it))
                    }
                    PreferenceSwitch("背景淡入淡出", display.fadeBackground) {
                        model.setDisplayPreferences(display.copy(fadeBackground = it))
                    }
                    PreferenceSwitch("首页自动轮播", display.rotateHome) {
                        model.setDisplayPreferences(display.copy(rotateHome = it))
                    }
                    PreferenceSwitch("面板透明效果", display.transparency) {
                        model.setDisplayPreferences(display.copy(transparency = it))
                    }
                }
                TvSettingsSection.PLAYBACK -> {
                    PreferenceSlider("跳转", state.seekStepSeconds, 3..30, " 秒", done, model::setSeekStep)
                    PreferenceSlider("控件显示", state.controlsTimeoutSeconds, 2..30, " 秒", done, model::setControlsTimeout)
                    PreferenceSlider("详情长按", state.detailsHoldMillis, 500..2000 step 250, " ms", done, model::setDetailsHold)
                    PreferenceSwitch("常驻北京时间", state.clockAlways, model::setClockAlways)
                    PreferenceSwitch("常驻缓冲速度", state.speedAlways, model::setSpeedAlways)
                    if (!state.clockAlways || !state.speedAlways) {
                        Text("关闭常驻后，相应信息随播放控件显示。", Modifier.padding(12.dp),
                            style = MaterialTheme.typography.bodySmall, color = LocalTvSurfaces.current.secondaryText)
                    }
                }
                else -> Unit
            }
            if (section == TvSettingsSection.PLAYBACK) {
                val decoder by model.media.playbackPreferences.videoDecodePolicy.collectAsStateWithLifecycle()
                TvSectionTitle("解码方式")
                VideoDecodePolicy.entries.forEach { value ->
                    TvOptionRow(value.label, { model.media.setVideoDecodePolicy(value) }, selected = decoder == value)
                }
            }
        }
    }
}

@Composable
private fun PreferencePreview(model: TvModel, state: TvState, section: TvSettingsSection) {
    val prefs = LocalTvDisplay.current
    val policy = LocalTvMotion.current
    val colors = if (state.dark) TvRibbonColors.dark else TvRibbonColors.light
    val motion = section == TvSettingsSection.MOTION
    val playback = section == TvSettingsSection.PLAYBACK
    val title = when {
        motion -> modeLabels.getValue(prefs.motionMode)
        playback -> "遥控操作"
        state.dark -> "深色外观"
        else -> "浅色外观"
    }
    val summary = when {
        motion -> "动效 ${prefs.speedPercent}%   ·   焦点 ${prefs.focusPercent}%"
        playback -> "跳转 ${state.seekStepSeconds} 秒   ·   控件显示 ${state.controlsTimeoutSeconds} 秒"
        else -> "界面字号 ${prefs.fontPercent}%   ·   安全区 ${state.safePercent}%"
    }
    val cards = LocalTvPreviewCards.current
    val count = if (motion || playback) 2 else state.gridColumns
    val art = remember(cards, count) {
        cards.asSequence().mapNotNull { it.backdrop ?: it.poster }.distinct().take(count).toList()
    }
    val backdrop = cards.firstNotNullOfOrNull { it.backdrop }
    val enabled = LocalTvInteractive.current
    val icons = remember {
        listOf(Art.drawable.fileway_ic_movie, Art.drawable.fileway_ic_image, Art.drawable.fileway_ic_music,
            Art.drawable.fileway_ic_folder, Art.drawable.fileway_ic_play_arrow, Art.drawable.fileway_ic_download)
    }
    val tones = remember {
        listOf(Color(0xff356662), Color(0xff45536b), Color(0xff77583d),
            Color(0xff405c49), Color(0xff534567), Color(0xff345968))
    }
    Box(Modifier.fillMaxWidth().height(if (motion) 80.dp else 109.dp).clip(panelShape)
        .background(Brush.horizontalGradient(listOf(colors.surface, colors.selected)))) {
        if (backdrop != null) {
            MediaArtwork(backdrop, model.imageLoader, Modifier.matchParentSize(), decorative = true)
            Box(Modifier.matchParentSize().background(Brush.horizontalGradient(listOf(
                colors.canvas, colors.canvas.copy(alpha = .84f), colors.canvas.copy(alpha = .2f)))))
        }
        Row(Modifier.fillMaxSize().padding(horizontal = 19.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(title, style = MaterialTheme.typography.titleMedium, maxLines = 1)
                val effective = when {
                    !motion || !policy.lite -> summary
                    policy.reduced -> "已减少动效   ·   焦点不放大"
                    else -> "流畅优先   ·   焦点不放大"
                }
                Text(effective, style = MaterialTheme.typography.bodySmall, color = colors.secondary, maxLines = 1)
            }
            var selected by remember { mutableIntStateOf(0) }
            val tileShape = RoundedCornerShape(8.dp)
            Row(Modifier.fillMaxWidth(.42f).height(if (motion) 64.dp else 80.dp)
                .background(colors.canvas.copy(alpha = .32f), TvShape)
                .border(1.dp, colors.secondary.copy(alpha = .5f), TvShape)
                .padding(if (motion || playback) 6.dp else (5 + state.safePercent).dp),
                horizontalArrangement = Arrangement.spacedBy(5.dp), verticalAlignment = Alignment.CenterVertically) {
                repeat(count) { index ->
                    var focused by remember { mutableStateOf(false) }
                    val interaction = remember { MutableInteractionSource() }
                    val hovered by interaction.collectIsHoveredAsState()
                    val active = motion && selected == index
                    val scale by animateFloatAsState(if (active) policy.focusScale else 1f,
                        tween(policy.duration(155), easing = TvRibbonEasing), label = "preview-scale")
                    val emphasis by animateFloatAsState(if (motion && !active) .75f else 1f,
                        tween(if (policy.fade) policy.duration(210) else 0, easing = TvRibbonEasing),
                        label = "preview-fade")
                    val image = art.getOrNull(index)
                    val icon = icons[index]
                    val action = if (motion) Modifier.onFocusChanged {
                        focused = it.isFocused
                        if (focused) selected = index
                    }.hoverable(interaction, enabled)
                        .clickable(enabled = enabled, onClickLabel = "预览焦点切换") { selected = 1 - selected }
                        .semantics { contentDescription = "动效预览 ${index + 1}" }
                    else Modifier
                    Box(Modifier.weight(1f).fillMaxHeight()
                        .graphicsLayer { scaleX = scale; scaleY = scale; alpha = emphasis }
                        .clip(tileShape).then(action)
                        .border(2.dp, when {
                            focused -> colors.focus
                            hovered -> colors.secondary
                            else -> Color.Transparent
                        }, tileShape), contentAlignment = Alignment.Center) {
                        if (image != null) {
                            MediaArtwork(image, model.imageLoader, Modifier.fillMaxSize(), fallbackIcon = icon)
                        } else {
                            Box(Modifier.matchParentSize().background(Brush.linearGradient(
                                listOf(tones[index], TvRibbonColors.background))))
                            Icon(painterResource(icon), null, Modifier.size(22.dp), tint = TvRibbonColors.paper)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun PreferenceSwitch(label: String, checked: Boolean, change: (Boolean) -> Unit) {
    val colors = if (LocalTvRibbonDark.current) TvRibbonColors.dark else TvRibbonColors.light
    TvRibbonAction({ change(!checked) }, Modifier.fillMaxWidth().height(45.dp).preferenceRule()
        .semantics { stateDescription = if (checked) "开启" else "关闭" }, quiet = true) {
        Text(label, Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
        Box(Modifier.size(38.dp, 21.dp).background(if (checked) colors.accent else colors.secondary, CircleShape)
            .border(1.dp, colors.secondary, CircleShape).padding(3.dp),
            contentAlignment = if (checked) Alignment.CenterEnd else Alignment.CenterStart) {
            Box(Modifier.size(15.dp).background(if (checked) colors.onAccent else colors.surface, CircleShape))
        }
    }
}

@Composable
private fun PreferenceSlider(
    label: String, value: Int, range: IntProgression, unit: String, done: () -> Unit, save: (Int) -> Unit,
) {
    val enabled = LocalTvInteractive.current
    val colors = if (LocalTvRibbonDark.current) TvRibbonColors.dark else TvRibbonColors.light
    var focused by remember { mutableStateOf(false) }
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    val requester = remember { FocusRequester() }
    val steps = (range.last - range.first) / range.step
    val latest by rememberUpdatedState(save)
    val current by rememberUpdatedState(value)
    fun update(index: Int) {
        val newValue = range.first + index.coerceIn(0, steps) * range.step
        if (enabled && newValue != current) latest(newValue)
    }
    Row(Modifier.fillMaxWidth().height(45.dp).preferenceRule().focusRequester(requester)
        .onFocusChanged { focused = it.isFocused }.hoverable(interaction, enabled)
        .tvRemoteKeys { event ->
            when (event.nativeKeyEvent.keyCode) {
                KeyEvent.KEYCODE_DPAD_LEFT -> { update((current - range.first) / range.step - 1); true }
                KeyEvent.KEYCODE_DPAD_RIGHT -> { update((current - range.first) / range.step + 1); true }
                KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER -> { done(); true }
                else -> false
            }
        }.semantics(mergeDescendants = true) {
            progressBarRangeInfo = ProgressBarRangeInfo(value.toFloat(), range.first.toFloat()..range.last.toFloat(), steps - 1)
            setProgress { update(((it - range.first) / range.step).roundToInt()); true }
        }.focusable(enabled)
        .background(if (focused || hovered) colors.selected else Color.Transparent, TvShape)
        .border(1.dp, if (focused) colors.focus else Color.Transparent, TvShape)
        .padding(horizontal = 13.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.fillMaxWidth(.32f), style = MaterialTheme.typography.bodyLarge)
        BoxWithConstraints(Modifier.weight(1f).height(44.dp).pointerInput(enabled, range) {
            if (enabled) awaitEachGesture {
                val down = awaitFirstDown()
                requester.requestFocus()
                val inset = 8.dp.toPx()
                fun drag(x: Float) = update(((x - inset) * steps / (size.width - inset * 2).coerceAtLeast(1f)).roundToInt())
                down.consume()
                drag(down.position.x)
                horizontalDrag(down.id) { it.consume(); drag(it.position.x) }
            }
        }, contentAlignment = Alignment.CenterStart) {
            val fraction = (value - range.first).toFloat() / (range.last - range.first)
            val distance = (maxWidth - 16.dp).coerceAtLeast(0.dp) * fraction
            Box(Modifier.fillMaxWidth().height(4.dp).background(colors.secondary.copy(alpha = .3f), CircleShape))
            Box(Modifier.width(distance + 8.dp).height(4.dp).background(colors.accent, CircleShape))
            Box(Modifier.offset(x = distance).size(16.dp).background(colors.accent, CircleShape))
        }
        Text("$value$unit", Modifier.width(72.dp), color = colors.accent, style = MaterialTheme.typography.labelMedium,
            textAlign = androidx.compose.ui.text.style.TextAlign.End)
    }
}

@Composable
internal fun TvCalibration(value: Int, save: (Int) -> Unit, close: () -> Unit) {
    val layout = LocalTvLayout.current
    val focus = remember { FocusRequester() }
    val enabled = LocalTvInteractive.current
    BackHandler(enabled, close)
    LaunchedEffect(enabled) { if (enabled) focus.requestFocus() }
    Box(Modifier.fillMaxSize().tvRibbonBackdrop(LocalTvRibbonDark.current), contentAlignment = Alignment.Center) {
        Box(Modifier.fillMaxSize().padding(layout.overscanX, layout.overscanY)
            .border(3.dp, MaterialTheme.colorScheme.primary))
        Column(Modifier.fillMaxWidth(.62f).preferencePanel().padding(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(14.dp)) {
            Text("校准屏幕边界", style = MaterialTheme.typography.titleLarge)
            Text("左右调整，直到屏幕四边的线条完整可见。", style = MaterialTheme.typography.bodyLarge)
            Box(Modifier.fillMaxWidth().focusRequester(focus)) {
                PreferenceSlider("屏幕安全区", value, 0..8, "%", close, save)
            }
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                TvButton("恢复 5%", { save(5) })
                TvButton("完成", close)
            }
        }
    }
}
