package io.github.kkwans.fileway.tv

import android.view.KeyEvent
import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.LocalBringIntoViewSpec
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.horizontalDrag
import androidx.compose.ui.graphics.Color
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.StrokeCap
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
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.*
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Dp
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

private val pauseLabels = mapOf(
    TvPauseInfoMode.FULL to "完整资料",
    TvPauseInfoMode.COMPACT to "简要信息",
    TvPauseInfoMode.ICON_ONLY to "仅图标",
)

@Composable
internal fun TvPreferencesPanel(
    modifier: Modifier, model: TvModel, state: TvState, section: TvSettingsSection,
    first: FocusRequester, calibration: FocusRequester, calibrate: () -> Unit, done: () -> Unit,
    bytesPerSecond: Long,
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
                model.setPauseInfoMode(defaults.pauseInfoMode)
                model.setSeekStep(defaults.seekStepSeconds)
                model.setControlsTimeout(defaults.controlsTimeoutSeconds)
                model.setDetailsHold(defaults.detailsHoldMillis)
                model.setClockDisplay(defaults.clockDisplay)
                model.setSpeedDisplay(defaults.speedDisplay)
                model.setHudTextSize(defaults.hudTextSize)
                if (model.media.playbackPreferences.videoDecodePolicy.value != VideoDecodePolicy.AUTO) {
                    model.media.setVideoDecodePolicy(VideoDecodePolicy.AUTO)
                }
            }
            else -> Unit
        }
    }
    val top = LocalTvRibbon.current.up
    val selectedMode = remember { FocusRequester() }
    val fallback = if (section == TvSettingsSection.INTERFACE) FocusRequester.Default else selectedMode
    var previewMode by remember(state.pauseInfoMode) { mutableStateOf<TvPauseInfoMode?>(null) }
    val layout = LocalTvLayout.current
    val available = layout.height - layout.contentTop - layout.vertical
    // Reserve five complete 48dp rows on a standard TV. On short windows let the preview scroll too.
    val previewHeight = (available - 310.dp).coerceIn(76.dp, 110.dp)
    val scrollPreview = available < 324.dp * LocalDensity.current.fontScale.coerceAtLeast(1f)
    val preview: @Composable () -> Unit = {
        if (section == TvSettingsSection.PLAYBACK) {
            PauseInfoPreview(model, state, previewMode ?: state.pauseInfoMode, previewHeight, bytesPerSecond)
        } else {
            PreferencePreview(model, state, section, previewHeight)
        }
    }
    Column(modifier, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(Modifier.fillMaxWidth().heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(section.title, Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
            TvRibbonAction(::reset, Modifier.preferencePill().focusProperties { down = first; up = top }, quiet = true) {
                Icon(painterResource(Art.drawable.fileway_ic_refresh), null, Modifier.size(20.dp))
                Spacer(Modifier.width(8.dp))
                Text("恢复默认", style = MaterialTheme.typography.labelMedium)
            }
        }
        if (!scrollPreview) preview()
        val scroll = rememberScrollState()
        val mark = LocalTvSurfaces.current.secondaryText
        PreferenceList(Modifier.weight(1f, fill = false).fillMaxWidth().preferencePanel()
            .drawWithContent {
                drawContent()
                val range = scroll.maxValue
                if (range in 1 until Int.MAX_VALUE) {
                    // Stay in the inset, clear of focus surfaces and the rounded corners.
                    val edge = 18.dp.toPx()
                    val track = size.height - edge * 2
                    if (track <= 0f) return@drawWithContent
                    val x = size.width - 5.dp.toPx()
                    val viewport = scroll.viewportSize.toFloat()
                    val thumb = (track * viewport / (viewport + range))
                        .coerceIn(minOf(track, 24.dp.toPx()), track)
                    val y = edge + (track - thumb) * scroll.value / range
                    drawLine(mark.copy(alpha = .19f), Offset(x, edge), Offset(x, edge + track), 1.dp.toPx())
                    drawLine(mark.copy(alpha = .86f), Offset(x, y), Offset(x, y + thumb), 2.5.dp.toPx(), StrokeCap.Round)
                }
            }
            .padding(vertical = 3.dp).verticalScroll(scroll).padding(horizontal = 8.dp)
            .focusRequester(first).focusRestorer(fallback).focusGroup()) {
            if (scrollPreview) {
                preview()
                Spacer(Modifier.height(8.dp))
            }
            when (section) {
                TvSettingsSection.INTERFACE -> {
                    PreferenceSwitch("深色外观", state.dark, divider = false, change = model::setDark)
                    PreferenceSlider("界面字号", display.fontPercent, 90..115 step 5, "%", done) {
                        model.setDisplayPreferences(display.copy(fontPercent = it))
                    }
                    PreferenceSlider("屏幕安全区", state.safePercent, 0..8, "%", done, model::setSafePercent)
                    TvOptionRow("校准屏幕边界", calibrate, Modifier.preferenceRule().focusRequester(calibration),
                        value = "查看安全区", destination = true, dense = true)
                    PreferenceSlider("文件网格列数", state.gridColumns, 2..6, " 列", done, model::setColumns)
                }
                TvSettingsSection.MOTION -> {
                    PreferenceChoices(modeLabels, display.motionMode, selectedMode) {
                        model.setDisplayPreferences(display.copy(motionMode = it))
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
                    PreferenceChoices(pauseLabels, state.pauseInfoMode, selectedMode, title = "暂停信息",
                        onPreview = { previewMode = it }, onSelect = model::setPauseInfoMode)
                    PlaybackIndicators(model, state, done)
                    PreferenceSlider("跳转步长", state.seekStepSeconds, 3..30, " 秒", done, model::setSeekStep)
                    PreferenceSlider("控件显示时长", state.controlsTimeoutSeconds, 2..30, " 秒", done, model::setControlsTimeout)
                    PreferenceSlider("详情长按时长", state.detailsHoldMillis, 500..2000 step 250, " ms", done, model::setDetailsHold)
                }
                else -> Unit
            }
            if (section == TvSettingsSection.PLAYBACK) {
                val decoder by model.media.playbackPreferences.videoDecodePolicy.collectAsStateWithLifecycle()
                Text("解码方式", Modifier.fillMaxWidth().preferenceRule().padding(start = 12.dp, top = 12.dp, bottom = 4.dp)
                    .semantics { heading() }, style = MaterialTheme.typography.titleSmall)
                VideoDecodePolicy.entries.forEach { value ->
                    TvOptionRow(value.label, { model.media.setVideoDecodePolicy(value) }, selected = decoder == value)
                }
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun PreferenceList(modifier: Modifier, content: @Composable ColumnScope.() -> Unit) {
    // Keep visible rows stationary instead of moving every focused control to the TV pivot.
    CompositionLocalProvider(LocalBringIntoViewSpec provides FullRowVisibility) {
        Column(modifier, content = content)
    }
}

@Composable
private fun PreferencePreview(model: TvModel, state: TvState, section: TvSettingsSection, height: Dp) {
    val prefs = LocalTvDisplay.current
    val policy = LocalTvMotion.current
    val colors = if (state.dark) TvRibbonColors.dark else TvRibbonColors.light
    val motion = section == TvSettingsSection.MOTION
    val title = when {
        motion -> modeLabels.getValue(prefs.motionMode)
        state.dark -> "深色外观"
        else -> "浅色外观"
    }
    val summary = if (motion) "动效 ${prefs.speedPercent}% · 焦点 ${prefs.focusPercent}%"
        else "界面字号 ${prefs.fontPercent}% · 安全区 ${state.safePercent}%"
    val cards = LocalTvPreviewCards.current
    val count = if (motion) 2 else state.gridColumns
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
    Box(Modifier.fillMaxWidth().heightIn(min = height).clip(panelShape)
        .background(Brush.horizontalGradient(listOf(colors.surface, colors.selected)))) {
        if (backdrop != null) {
            MediaArtwork(backdrop, model.imageLoader, Modifier.matchParentSize(), decorative = true)
            Box(Modifier.matchParentSize().background(Brush.horizontalGradient(listOf(
                colors.canvas, colors.canvas.copy(alpha = .84f), colors.canvas.copy(alpha = .2f)))))
        }
        Row(Modifier.fillMaxWidth().align(Alignment.Center).padding(horizontal = 20.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(title, style = MaterialTheme.typography.titleMedium)
                val effective = when {
                    !motion || !policy.lite -> summary
                    policy.reduced -> "已减少动效 · 焦点不放大"
                    else -> "流畅优先 · 焦点不放大"
                }
                Text(effective, style = MaterialTheme.typography.bodySmall, color = colors.secondary)
            }
            var selected by remember { mutableIntStateOf(0) }
            val tileShape = RoundedCornerShape(8.dp)
            Row(Modifier.fillMaxWidth(.42f).height(minOf(80.dp, height - 16.dp))
                .background(colors.canvas.copy(alpha = .32f), TvShape)
                .border(1.dp, colors.secondary.copy(alpha = .5f), TvShape)
                .padding(if (motion) 6.dp else (5 + state.safePercent).dp),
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
private fun PauseInfoPreview(model: TvModel, state: TvState, mode: TvPauseInfoMode, height: Dp, bytesPerSecond: Long) {
    val backdrop = LocalTvPreviewCards.current.firstNotNullOfOrNull { it.backdrop }
    val colors = TvRibbonColors.dark
    val iconOnly = mode == TvPauseInfoMode.ICON_ONLY
    val title = pauseLabels.getValue(mode) + if (mode != state.pauseInfoMode) " · 预览" else ""
    val description = when (mode) {
        TvPauseInfoMode.FULL -> "显示评分、剧情简介与主创"
        TvPauseInfoMode.COMPACT -> "显示评分与简短剧情"
        TvPauseInfoMode.ICON_ONLY -> "隐藏资料与播放控件"
    }
    Box(Modifier.fillMaxWidth().heightIn(min = height).clip(panelShape).background(colors.selected)) {
        if (backdrop != null) MediaArtwork(backdrop, model.imageLoader, Modifier.matchParentSize(), decorative = true)
        Box(Modifier.matchParentSize().background(Brush.horizontalGradient(listOf(
            colors.scrim.copy(alpha = .92f), colors.scrim.copy(alpha = .78f),
            colors.scrim.copy(alpha = .26f), colors.scrim.copy(alpha = .78f),
        ))))
        Row(Modifier.align(Alignment.TopCenter).fillMaxWidth().padding(horizontal = 20.dp, vertical = 8.dp)
            .clearAndSetSemantics { }, verticalAlignment = Alignment.CenterVertically) {
            TvPlayerReadout(true, state.clockDisplay, state.speedDisplay, state.hudTextSize, true, bytesPerSecond, null)
            Spacer(Modifier.weight(1f))
            TvPlayerReadout(false, state.clockDisplay, state.speedDisplay, state.hudTextSize, true, bytesPerSecond, null)
        }
        Row(Modifier.fillMaxWidth().align(Alignment.BottomStart).padding(start = 20.dp, end = 20.dp,
            top = (state.hudTextSize + 6).dp * LocalDensity.current.fontScale + 12.dp, bottom = 10.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(title, color = colors.text, style = MaterialTheme.typography.titleMedium)
                Text(description, color = TvRibbonColors.paper, style = MaterialTheme.typography.bodyMedium)
            }
            if (iconOnly) {
                Box(Modifier.size(48.dp).background(TvPlayerDesign.feedback.copy(alpha = .65f), CircleShape)
                    .border(1.dp, Color.White.copy(alpha = .25f), CircleShape), contentAlignment = Alignment.Center) {
                    Icon(painterResource(Art.drawable.fileway_ic_pause_filled), null, Modifier.size(24.dp), tint = colors.text)
                }
            }
        }
    }
}

@Composable
private fun <T : Enum<T>> PreferenceChoices(
    choices: Map<T, String>, selected: T, selectedFocus: FocusRequester,
    title: String? = null, onPreview: ((T?) -> Unit)? = null, onSelect: (T) -> Unit,
) {
    val labelStyle = MaterialTheme.typography.labelMedium
    val titleStyle = MaterialTheme.typography.bodyLarge
    val measurer = rememberTextMeasurer()
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val choiceWidth = with(LocalDensity.current) {
            choices.values.maxOf { measurer.measure(it, labelStyle).size.width }.toDp() + 52.dp
        }
        val titleWidth = with(LocalDensity.current) {
            if (title == null) 0.dp else measurer.measure(title, titleStyle).size.width.toDp() + 32.dp
        }
        val allChoices = choiceWidth * choices.size
        val inline = maxWidth >= titleWidth + allChoices
        val columns = when {
            maxWidth >= allChoices -> choices.size
            choices.size == 4 && maxWidth >= choiceWidth * 2 -> 2
            else -> 1
        }
        Column {
            if (title != null && !inline) {
                Text(title, Modifier.padding(start = 12.dp, top = 8.dp), style = titleStyle)
            }
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                if (title != null && inline) {
                    Text(title, Modifier.width(titleWidth).padding(start = 12.dp), style = titleStyle)
                }
                FlowRow(Modifier.weight(1f).onFocusChanged { if (!it.hasFocus) onPreview?.invoke(null) }
                    .selectableGroup().focusGroup(), maxItemsInEachRow = columns,
                    horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    choices.forEach { (mode, label) ->
                        val checked = mode == selected
                        TvRibbonAction({ onSelect(mode) }, Modifier.weight(1f)
                            .then(if (checked) Modifier.focusRequester(selectedFocus) else Modifier)
                            .onFocusChanged { if (it.isFocused) onPreview?.invoke(mode) }
                            .semantics { role = Role.RadioButton }, selected = checked, quiet = true) {
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center,
                                verticalAlignment = Alignment.CenterVertically) {
                                if (checked) {
                                    Icon(painterResource(Art.drawable.fileway_ic_check), null, Modifier.size(20.dp))
                                    Spacer(Modifier.width(4.dp))
                                }
                                Text(label, style = labelStyle)
                            }
                        }
                    }
                }
            }
        }
    }
}

private val readoutLabels = mapOf(
    TvReadoutMode.OFF to "关闭", TvReadoutMode.CONTROLS to "跟随控件",
    TvReadoutMode.TOP_LEFT to "常驻左上", TvReadoutMode.TOP_RIGHT to "常驻右上",
)

@Composable
private fun PlaybackIndicators(model: TvModel, state: TvState, done: () -> Unit) {
    Column(Modifier.fillMaxWidth().preferenceRule()) {
        PreferenceChoices(readoutLabels, state.clockDisplay, remember { FocusRequester() },
            title = "北京时间", onSelect = model::setClockDisplay)
        PreferenceChoices(readoutLabels, state.speedDisplay, remember { FocusRequester() },
            title = "缓冲速度", onSelect = model::setSpeedDisplay)
        PreferenceSlider("时间与速度字号", state.hudTextSize, tvHudSizes, " sp", done, model::setHudTextSize)
    }
}

@Composable
private fun PreferenceSwitch(
    label: String, checked: Boolean, modifier: Modifier = Modifier,
    divider: Boolean = true, change: (Boolean) -> Unit,
) {
    val colors = if (LocalTvRibbonDark.current) TvRibbonColors.dark else TvRibbonColors.light
    TvRibbonAction({ change(!checked) }, modifier.fillMaxWidth().then(if (divider) Modifier.preferenceRule() else Modifier)
        .semantics {
            role = Role.Switch
            toggleableState = ToggleableState(checked)
            stateDescription = if (checked) "开启" else "关闭"
        }, quiet = true) {
        Text(label, Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
        Box(Modifier.size(38.dp, 21.dp).background(if (checked) colors.accent else colors.secondary, CircleShape)
            .border(1.dp, LocalContentColor.current.copy(alpha = .6f), CircleShape).padding(3.dp),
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
    // Several D-pad events can be delivered before the next composition.
    // Accumulate each accepted step and resync on an external preference change.
    var current by remember(range, value) { mutableIntStateOf(value) }
    val labelStyle = MaterialTheme.typography.labelMedium
    val measurer = rememberTextMeasurer()
    val valueWidth = with(LocalDensity.current) {
        maxOf(72.dp, measurer.measure("${range.last}$unit", labelStyle).size.width.toDp() + 12.dp)
    }
    fun update(index: Int) {
        val newValue = range.first + index.coerceIn(0, steps) * range.step
        if (enabled && newValue != current) {
            current = newValue
            latest(newValue)
        }
    }
    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).preferenceRule().focusRequester(requester)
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
        .border(2.dp, if (focused) colors.focus else Color.Transparent, TvShape)
        .padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.fillMaxWidth(.32f), style = MaterialTheme.typography.bodyLarge)
        BoxWithConstraints(Modifier.weight(1f).height(48.dp).pointerInput(enabled, range) {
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
        Text("$value$unit", Modifier.width(valueWidth), color = colors.accent, style = labelStyle,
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
