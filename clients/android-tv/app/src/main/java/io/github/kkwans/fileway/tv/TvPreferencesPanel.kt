package io.github.kkwans.fileway.tv

import android.view.KeyEvent
import androidx.activity.compose.BackHandler
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import kotlin.math.abs
import androidx.compose.ui.graphics.Color
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.draw.drawBehind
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.tv.material3.*
import io.github.kkwans.fileway.design.R as Art
import io.github.kkwans.nasfilebrowser.data.VideoDecodePolicy
import kotlin.math.roundToInt

@Composable
internal fun Modifier.preferencePanel(): Modifier {
    val dark = LocalTvRibbonDark.current
    val roles = LocalTvSurfaces.current
    val spec = LocalTvDisplay.current.resolvedOverlaySpec()
    val alpha = if (spec.alpha < 0.94f) spec.alpha else roles.chrome.alpha
    val borderColor = if (dark) Color.White.copy(alpha = maxOf(spec.borderAlpha, 0.115f)) else roles.outline
    val base = clip(panelShape).background(roles.chrome.copy(alpha = alpha), panelShape)
    val sheen = if (dark) {
        base.background(
            Brush.verticalGradient(
                0f to Color.White.copy(alpha = 0.048f),
                0.24f to Color.White.copy(alpha = 0.01f),
                1f to Color.Transparent,
            ),
            panelShape,
        )
    } else base
    return sheen.border(1.dp, borderColor, panelShape)
}

private val panelShape = RoundedCornerShape(18.dp)

@Composable
internal fun Modifier.preferencePill() = border(.75.dp, LocalTvSurfaces.current.outline, RoundedCornerShape(10.dp))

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

private enum class TvCastAvatarStyle(val circle: Boolean) {
    RECT(false),
    CIRCLE(true),
}

private enum class TvEndAction(val autoPlayNext: Boolean) {
    PAUSE(false),
    AUTO_NEXT(true),
}

private val endActionLabels = mapOf(
    TvEndAction.PAUSE to "播完暂停",
    TvEndAction.AUTO_NEXT to "自动连播",
)

private val castAvatarLabels = mapOf(
    TvCastAvatarStyle.RECT to "圆角矩形",
    TvCastAvatarStyle.CIRCLE to "圆形",
)

@Composable
internal fun TvPreferencesPanel(
    modifier: Modifier, model: TvModel, state: TvState, section: TvSettingsSection,
    first: FocusRequester, calibration: FocusRequester, calibrate: () -> Unit, done: () -> Unit,
    bytesPerSecond: Long, compact: Boolean,
) {
    val display = state.display
    val defaults = remember { TvState() }
    fun reset() {
        when (section) {
            TvSettingsSection.INTERFACE -> {
                model.setDark(defaults.dark)
                model.setSafePercent(defaults.safePercent)
                model.setColumns(defaults.gridColumns)
                model.setDisplayPreferences(display.copy(
                    fontPercent = defaults.display.fontPercent,
                    castAvatarCircle = defaults.display.castAvatarCircle,
                    libraryColumns = defaults.display.libraryColumns,
                    homeColumns = defaults.display.homeColumns,
                    themeMode = defaults.display.themeMode,
                    focusAccent = defaults.display.focusAccent,
                    backdropTheme = defaults.display.backdropTheme,
                    posterSubtitleMode = defaults.display.posterSubtitleMode,
                    photoColumns = defaults.display.photoColumns,
                    fileShowInspector = defaults.display.fileShowInspector,
                    fileGridTitleCenter = defaults.display.fileGridTitleCenter,
                    homeMediaSource = defaults.display.homeMediaSource,
                    libraryMediaSource = defaults.display.libraryMediaSource,
                ))
            }
            TvSettingsSection.MOTION -> model.setDisplayPreferences(display.resetMotion())
            TvSettingsSection.PLAYBACK -> {
                model.setDisplayPreferences(display.copy(autoPlayNext = defaults.display.autoPlayNext))
                model.setPauseInfoMode(defaults.pauseInfoMode)
                model.setSeekStep(defaults.seekStepSeconds)
                model.setControlsTimeout(defaults.controlsTimeoutSeconds)
                model.setDetailsHold(defaults.detailsHoldMillis)
                model.setClockDisplay(defaults.clockDisplay)
                model.setSpeedDisplay(defaults.speedDisplay)
                model.setTimeReadoutKind(defaults.timeReadoutKind)
                model.setBottomProgressBar(defaults.bottomProgressBar)
                model.setHudTextSize(defaults.hudTextSize)
                model.setReadoutCorners(defaults.readoutCorners)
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
    val previewHeight = (available - 310.dp).coerceIn(76.dp, 128.dp)
    val scrollPreview = available < 302.dp * LocalDensity.current.fontScale.coerceAtLeast(1f)
    val preview: @Composable () -> Unit = {
        if (section == TvSettingsSection.PLAYBACK) {
            PauseInfoPreview(model, state, previewMode ?: state.pauseInfoMode, previewHeight, bytesPerSecond)
        } else {
            PreferencePreview(model, state, section, previewHeight)
        }
    }
    Column(modifier) {
        Row(Modifier.fillMaxWidth().height(TvSettingsHeaderHeight), verticalAlignment = Alignment.CenterVertically) {
            if (compact) TvToolbarAction("返回分类", Art.drawable.fileway_ic_arrow_back, done)
            Text(section.title, Modifier.weight(1f).semantics { heading() },
                style = tvTextStyle(21, 29, FontWeight.Medium))
            TvRibbonAction(::reset, Modifier.focusProperties { down = first; up = top }, quiet = true) {
                Icon(painterResource(Art.drawable.fileway_ic_refresh), null, Modifier.size(20.dp))
                Spacer(Modifier.width(8.dp))
                Text("恢复默认", style = MaterialTheme.typography.labelMedium)
            }
        }
        Spacer(Modifier.height(TvSettingsHeaderGap))
        if (!scrollPreview) {
            preview()
            Spacer(Modifier.height(10.dp))
        }
        val scroll = rememberScrollState()
        val bodyHorizontal = if (layout.contentWidth >= 1000.dp) 16.dp else 10.dp
        Column(Modifier.weight(1f, fill = false).fillMaxWidth().preferencePanel()
            .padding(vertical = 4.dp).verticalScroll(scroll).padding(horizontal = bodyHorizontal)
            .focusRequester(first).focusRestorer(fallback).focusGroup()) {
            if (scrollPreview) {
                preview()
                Spacer(Modifier.height(8.dp))
            }
            when (section) {
                TvSettingsSection.INTERFACE -> {
                    val themeLabels = remember { TvThemeMode.entries.associateWith { it.label } }
                    PreferenceChoices(themeLabels, display.themeMode, remember { FocusRequester() }, title = "外观主题") {
                        model.setDisplayPreferences(display.copy(themeMode = it))
                        model.setDark(it != TvThemeMode.LIGHT)
                    }
                    val backdropLabels = remember { TvBackdropTheme.entries.associateWith { it.label } }
                    PreferenceChoices(backdropLabels, display.backdropTheme, remember { FocusRequester() }, title = "背景色调", divider = true) {
                        model.setDisplayPreferences(display.copy(backdropTheme = it))
                    }
                    val accentLabels = remember { TvFocusAccent.entries.associateWith { it.label } }
                    PreferenceChoices(accentLabels, display.focusAccent, remember { FocusRequester() }, title = "焦点高亮色", divider = true) {
                        model.setDisplayPreferences(display.copy(focusAccent = it))
                    }
                    val castAvatarStyle = if (display.castAvatarCircle) TvCastAvatarStyle.CIRCLE else TvCastAvatarStyle.RECT
                    PreferenceChoices(castAvatarLabels, castAvatarStyle, remember { FocusRequester() }, title = "演职人员头像", divider = true) {
                        model.setDisplayPreferences(display.copy(castAvatarCircle = it.circle))
                    }
                    PreferenceSlider("界面字号", display.fontPercent, 90..115 step 5, "%", done, save = {
                        model.setDisplayPreferences(display.copy(fontPercent = it))
                    })
                    PreferenceSlider("屏幕安全区", state.safePercent, 0..8, "%", done, model::setSafePercent)
                    val posterSubLabels = remember {
                        mapOf(
                            TvPosterSubtitleMode.YEAR_GENRE to "年份与类型",
                            TvPosterSubtitleMode.YEAR_COUNTRY to "年份与地区",
                            TvPosterSubtitleMode.YEAR_ONLY to "仅年份",
                        )
                    }
                    PreferenceChoices(posterSubLabels, display.posterSubtitleMode, remember { FocusRequester() }, title = "海报副信息", divider = true) {
                        model.setDisplayPreferences(display.copy(posterSubtitleMode = it))
                    }
                    PreferenceSlider("文件网格列数", state.gridColumns, 2..6, " 列", done, model::setColumns)
                    PreferenceSlider("图片网格列数", display.photoColumns, 2..6, " 列", done, save = {
                        model.setDisplayPreferences(display.copy(photoColumns = it))
                    })
                    PreferenceSwitch("文件右侧详情栏", display.fileShowInspector) {
                        model.setDisplayPreferences(display.copy(fileShowInspector = it))
                    }
                    val gridAlignLabels = remember { mapOf(TvGridAlignChoice.CENTER to "居中对齐", TvGridAlignChoice.START to "左对齐") }
                    val gridAlignValue = if (display.fileGridTitleCenter) TvGridAlignChoice.CENTER else TvGridAlignChoice.START
                    PreferenceChoices(gridAlignLabels, gridAlignValue, remember { FocusRequester() }, title = "网格名称对齐", divider = true) {
                        model.setDisplayPreferences(display.copy(fileGridTitleCenter = it == TvGridAlignChoice.CENTER))
                    }
                    PreferenceSlider("片库海报列数", if (display.libraryColumns == 0) 3 else display.libraryColumns, 3..8, " 列", done,
                        save = { model.setDisplayPreferences(display.copy(libraryColumns = if (it == 3) 0 else it)) },
                        format = { if (it == 3) "自动" else "$it 列" })
                    PreferenceSlider("首页海报列数", if (display.homeColumns == 0) 4 else display.homeColumns, 4..9, " 列", done,
                        save = { model.setDisplayPreferences(display.copy(homeColumns = if (it == 4) 0 else it)) },
                        format = { if (it == 4) "自动" else "$it 列" })
                    val mediaSourceLabels = remember { TvMediaSource.entries.associateWith { it.label } }
                    PreferenceChoices(mediaSourceLabels, display.homeMediaSource, remember { FocusRequester() }, title = "首页数据源", divider = true) {
                        model.setDisplayPreferences(display.copy(homeMediaSource = it))
                    }
                    PreferenceChoices(mediaSourceLabels, display.libraryMediaSource, remember { FocusRequester() }, title = "默认片库", divider = true) {
                        model.setDisplayPreferences(display.copy(libraryMediaSource = it))
                    }
                    TvOptionRow("校准屏幕边界", calibrate, Modifier.preferenceRule().focusRequester(calibration),
                        value = "查看安全区", destination = true, dense = true)
                }
                TvSettingsSection.MOTION -> {
                    PreferenceChoices(modeLabels, display.motionMode, selectedMode) {
                        model.setDisplayPreferences(display.copy(motionMode = it))
                    }
                    PreferenceSlider("动效速度", display.speedPercent, 60..160 step 10, "%", done, save = {
                        model.setDisplayPreferences(display.copy(speedPercent = it))
                    })
                    PreferenceSlider("焦点放大", display.focusPercent, 100..105, "%", done, save = {
                        model.setDisplayPreferences(display.copy(focusPercent = it))
                    })
                    PreferenceSwitch("背景淡入淡出", display.fadeBackground) {
                        model.setDisplayPreferences(display.copy(fadeBackground = it))
                    }
                    PreferenceSwitch("首页自动轮播", display.rotateHome) {
                        model.setDisplayPreferences(display.copy(rotateHome = it))
                    }
                    PreferenceSlider("自动轮播间隔", display.homeRotateSeconds, 5..30 step 5, " 秒", done, save = {
                        model.setDisplayPreferences(display.copy(homeRotateSeconds = it))
                    })
                    val overlayLabels = remember { TvOverlayStyle.entries.associateWith { it.label } }
                    PreferenceChoices(overlayLabels, display.overlayStyle, remember { FocusRequester() }, title = "弹窗浮层材质") {
                        model.setDisplayPreferences(display.copy(
                            overlayStyle = it,
                            transparency = it != TvOverlayStyle.SOLID,
                        ))
                    }
                    if (display.overlayStyle == TvOverlayStyle.CUSTOM) {
                        PreferenceSlider("表面不透明度", display.overlayOpacityPercent, 55..100 step 5, "%", done, save = {
                            model.setDisplayPreferences(display.copy(overlayOpacityPercent = it, transparency = it < 95))
                        })
                    }
                    val buttonStyleLabels = remember { TvButtonStyle.entries.associateWith { it.label } }
                    PreferenceChoices(buttonStyleLabels, display.buttonStyle, remember { FocusRequester() }, title = "按钮样式") {
                        model.setDisplayPreferences(display.copy(buttonStyle = it))
                    }
                    val scrimLabels = remember { TvBackdropScrimMode.entries.associateWith { it.label } }
                    PreferenceChoices(scrimLabels, display.backdropScrimMode, remember { FocusRequester() }, title = "弹窗背景遮罩") {
                        model.setDisplayPreferences(display.copy(backdropScrimMode = it))
                    }
                    val blurLabels = remember { TvBackdropBlurMode.entries.associateWith { it.label } }
                    PreferenceChoices(blurLabels, display.backdropBlurMode, remember { FocusRequester() }, title = "弹窗背景模糊") {
                        model.setDisplayPreferences(display.copy(backdropBlurMode = it, overlayBlurDp = it.blurDp))
                    }
                }
                TvSettingsSection.PLAYBACK -> {
                    PreferenceChoices(pauseLabels, state.pauseInfoMode, selectedMode, title = "暂停信息",
                        onPreview = { previewMode = it }, onSelect = model::setPauseInfoMode)
                    val endAction = if (display.autoPlayNext) TvEndAction.AUTO_NEXT else TvEndAction.PAUSE
                    PreferenceChoices(endActionLabels, endAction, remember { FocusRequester() }, title = "播完后") {
                        model.setDisplayPreferences(display.copy(autoPlayNext = it.autoPlayNext))
                    }
                    PlaybackIndicators(model, state, done)
                    TvOptionRow("常驻位置", calibrate, Modifier.preferenceRule().focusRequester(calibration),
                        value = "分别调整两角", destination = true, dense = true)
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

@Composable
private fun PreferencePreview(model: TvModel, state: TvState, section: TvSettingsSection, height: Dp) {
    val prefs = LocalTvDisplay.current
    val policy = LocalTvMotion.current
    val dark = LocalTvRibbonDark.current
    val colors = LocalTvPalette.current
    val motion = section == TvSettingsSection.MOTION
    val title = when {
        motion -> modeLabels.getValue(prefs.motionMode)
        dark -> "深色外观 · ${prefs.backdropTheme.label}"
        else -> "浅色外观"
    }
    val summary = if (motion) {
        val spec = prefs.resolvedOverlaySpec()
        val blurTag = if (spec.blurDp > 0) " · 模糊 ${spec.blurDp}dp" else ""
        "动效 ${prefs.speedPercent}% · ${prefs.overlayStyle.label}$blurTag"
    } else "界面字号 ${prefs.fontPercent}% · 安全区 ${state.safePercent}%"
    val cards = LocalTvPreviewCards.current
    val count = if (motion) 2 else state.gridColumns
    val art = remember(cards, count) {
        cards.asSequence().mapNotNull { it.backdrop ?: it.poster }.distinct().take(count).toList()
    }
    val backdrop = cards.firstNotNullOfOrNull { it.backdrop } ?: art.firstOrNull()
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
        .background(remember(colors) { Brush.horizontalGradient(listOf(colors.surface, colors.selected)) })) {
        if (backdrop != null) {
            MediaArtwork(backdrop, model.imageLoader, Modifier.matchParentSize(), decorative = true)
            Box(Modifier.matchParentSize().background(remember(colors) { Brush.horizontalGradient(
                0f to colors.canvas, .4f to colors.canvas.copy(alpha = .84f),
                .72f to colors.canvas.copy(alpha = .18f), 1f to colors.canvas.copy(alpha = .08f)
            ) }))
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
                Text(effective, style = tvTextStyle(16, 23), color = colors.secondary)
            }
            var selected by remember { mutableIntStateOf(0) }
            val tileShape = RoundedCornerShape(8.dp)
            val previewOverlay = if (motion) prefs.resolvedOverlaySpec() else null
            Row(Modifier.fillMaxWidth(.42f).height(minOf(88.dp, height - 16.dp))
                .then(
                    if (previewOverlay != null) Modifier.tvOverlayGlassSurface(colors.surface, TvShape, previewOverlay)
                    else Modifier.background(colors.canvas.copy(alpha = .32f), TvShape)
                        .border(1.dp, colors.secondary.copy(alpha = .5f), TvShape),
                )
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
                            Box(Modifier.matchParentSize().background(remember(index, tones) {
                                Brush.linearGradient(listOf(tones[index], TvRibbonColors.background))
                            }))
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
    val cards = LocalTvPreviewCards.current
    val backdrop = cards.firstNotNullOfOrNull { it.backdrop } ?: cards.firstNotNullOfOrNull { it.poster }
    val colors = LocalTvPalette.current
    val iconOnly = mode == TvPauseInfoMode.ICON_ONLY
    val title = pauseLabels.getValue(mode) + if (mode != state.pauseInfoMode) " · 预览" else ""
    val description = when (mode) {
        TvPauseInfoMode.FULL -> "显示评分、剧情简介与主创"
        TvPauseInfoMode.COMPACT -> "显示评分与简短剧情"
        TvPauseInfoMode.ICON_ONLY -> "隐藏资料与播放控件"
    }
    Box(Modifier.fillMaxWidth().heightIn(min = height).clip(panelShape).background(colors.selected)) {
        if (backdrop != null) MediaArtwork(backdrop, model.imageLoader, Modifier.matchParentSize(), decorative = true)
        Box(Modifier.matchParentSize().background(remember(colors) { Brush.horizontalGradient(
            0f to colors.scrim.copy(alpha = .88f), .38f to colors.scrim.copy(alpha = .74f),
            .72f to colors.scrim.copy(alpha = .06f), 1f to colors.scrim.copy(alpha = .32f),
        ) }))
        Row(Modifier.align(Alignment.TopCenter).fillMaxWidth().padding(horizontal = 20.dp, vertical = 8.dp)
            .clearAndSetSemantics { }, verticalAlignment = Alignment.CenterVertically) {
            TvPlayerReadout(true, state.clockDisplay, state.speedDisplay, state.hudTextSize, true, bytesPerSecond, null,
                overVideo = true, timeKind = state.timeReadoutKind, positionMs = 5_025_000L, durationMs = 7_940_000L)
            Spacer(Modifier.weight(1f))
            TvPlayerReadout(false, state.clockDisplay, state.speedDisplay, state.hudTextSize, true, bytesPerSecond, null,
                overVideo = true, timeKind = state.timeReadoutKind, positionMs = 5_025_000L, durationMs = 7_940_000L)
        }
        if (state.bottomProgressBar) {
            TvPersistentBottomProgressBar(5_025_000L, 7_940_000L, 5_600_000L,
                modifier = Modifier.align(Alignment.BottomCenter).fillMaxWidth())
        }
        Row(Modifier.fillMaxWidth().align(Alignment.BottomStart).padding(start = 20.dp, end = 20.dp,
            top = (state.hudTextSize + 6).dp * LocalDensity.current.fontScale + 12.dp, bottom = 10.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(44.dp).background(if (iconOnly) colors.accent else colors.surface, CircleShape),
                contentAlignment = Alignment.Center) {
                Icon(painterResource(Art.drawable.fileway_ic_play_filled), null,
                    Modifier.size(24.dp).offset(x = tvPlayOpticalOffset(24.dp)),
                    tint = if (iconOnly) colors.onAccent else colors.accent)
            }
            if (!iconOnly) {
                Box(Modifier.size(34.dp, 51.dp).clip(RoundedCornerShape(6.dp))
                    .background(colors.raised).border(.75.dp, Color.White.copy(alpha = .18f), RoundedCornerShape(6.dp)),
                    contentAlignment = Alignment.Center) {
                    Icon(painterResource(Art.drawable.fileway_ic_movie), null, Modifier.size(18.dp), tint = colors.accent)
                }
            }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(title, color = colors.text, style = tvTextStyle(19, 25, FontWeight.Medium))
                if (iconOnly) {
                    Text(description, color = colors.secondary, style = tvTextStyle(14, 20))
                } else {
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.clip(RoundedCornerShape(4.dp)).background(Color(0x66111F22))
                            .border(.5.dp, Color.White.copy(alpha = .14f), RoundedCornerShape(4.dp))
                            .padding(horizontal = 6.dp, vertical = 2.dp)) {
                            Text(if (mode == TvPauseInfoMode.COMPACT) "底部浮层 · 评分与简短剧情" else "左侧海报 · 评分与完整剧情",
                                color = colors.text, style = tvTextStyle(12, 16))
                        }
                        if (mode == TvPauseInfoMode.FULL) {
                            Box(Modifier.clip(RoundedCornerShape(4.dp)).background(Color(0x66111F22))
                                .border(.5.dp, Color.White.copy(alpha = .14f), RoundedCornerShape(4.dp))
                                .padding(horizontal = 6.dp, vertical = 2.dp)) {
                                Text("竖版演职员", color = colors.secondary, style = tvTextStyle(12, 16))
                            }
                        }
                    }
                    Text(description, color = colors.secondary, style = tvTextStyle(13.5f, 19f), maxLines = 1)
                }
            }
        }
    }
}

@Composable
internal fun <T : Enum<T>> PreferenceChoices(
    choices: Map<T, String>, selected: T, selectedFocus: FocusRequester,
    title: String? = null, divider: Boolean = false,
    onPreview: ((T?) -> Unit)? = null, onSelect: (T) -> Unit,
) {
    val dark = LocalTvRibbonDark.current
    val colors = LocalTvPalette.current
    val enabled = LocalTvInteractive.current
    val trackShape = RoundedCornerShape(10.dp)
    val thumbShape = RoundedCornerShape(7.dp)
    val labelWidth = 128.dp * LocalDensity.current.fontScale.coerceAtLeast(1f)
    Row(
        Modifier.fillMaxWidth().heightIn(min = 48.dp)
            .then(if (divider) Modifier.preferenceRule() else Modifier)
            .padding(horizontal = 12.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        if (title != null) {
            Text(title, Modifier.width(labelWidth), style = tvTextStyle(16, 24), maxLines = 1)
        }
        Row(
            Modifier.weight(1f).heightIn(min = 40.dp)
                .clip(trackShape)
                .background(if (dark) colors.canvas.copy(alpha = .72f) else colors.canvas.copy(alpha = .55f))
                .border(.75.dp, Color.White.copy(alpha = if (dark) .085f else .15f), trackShape)
                .padding(3.dp)
                .onFocusChanged { if (!it.hasFocus) onPreview?.invoke(null) }
                .selectableGroup().focusGroup(),
            horizontalArrangement = Arrangement.spacedBy(3.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            choices.forEach { (mode, label) ->
                val checked = mode == selected
                var focused by remember { mutableStateOf(false) }
                val interaction = remember { MutableInteractionSource() }
                val hovered by interaction.collectIsHoveredAsState()
                Surface(
                    onClick = { onSelect(mode) },
                    enabled = enabled,
                    interactionSource = interaction,
                    modifier = Modifier.weight(1f).fillMaxHeight()
                        .then(if (checked) Modifier.focusRequester(selectedFocus) else Modifier)
                        .onFocusChanged {
                            focused = it.isFocused
                            if (it.isFocused) onPreview?.invoke(mode)
                        }
                        .hoverable(interaction, enabled)
                        .tvTouch({ onSelect(mode) }, enabled, interaction)
                        .semantics {
                            role = Role.RadioButton
                            this.selected = checked
                            contentDescription = if (title != null) "$title，$label" else label
                        },
                    shape = ClickableSurfaceDefaults.shape(thumbShape),
                    scale = ClickableSurfaceDefaults.scale(focusedScale = 1f, pressedScale = 1f),
                    border = ClickableSurfaceDefaults.border(
                        border = if (checked && !focused) Border(androidx.compose.foundation.BorderStroke(.75.dp, colors.accent.copy(alpha = .55f)), shape = thumbShape) else Border.None,
                        focusedBorder = Border.None,
                    ),
                    colors = ClickableSurfaceDefaults.colors(
                        containerColor = when {
                            checked -> colors.selected
                            hovered -> colors.selected.copy(alpha = .45f)
                            else -> Color.Transparent
                        },
                        contentColor = when {
                            checked -> colors.accent
                            hovered -> colors.text
                            else -> colors.secondary
                        },
                        focusedContainerColor = colors.focus,
                        focusedContentColor = colors.onAccent,
                        pressedContainerColor = colors.accent,
                        pressedContentColor = colors.onAccent,
                        disabledContainerColor = Color.Transparent,
                        disabledContentColor = colors.secondary,
                    ),
                ) {
                    Row(
                        Modifier.fillMaxWidth().padding(horizontal = 6.dp, vertical = 4.dp),
                        horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        if (mode is TvFocusAccent) {
                            Box(
                                Modifier.size(8.dp)
                                    .clip(CircleShape)
                                    .background(Color(mode.focusColorHex))
                                    .border(.75.dp, if (focused) Color(0x550E1A1D) else Color.White.copy(alpha = .32f), CircleShape),
                            )
                        } else if (mode is TvBackdropTheme) {
                            Box(
                                Modifier.size(8.dp)
                                    .clip(CircleShape)
                                    .background(Color(mode.swatchHex))
                                    .border(.75.dp, if (focused) Color(0x550E1A1D) else Color.White.copy(alpha = .38f), CircleShape),
                            )
                        }
                        Text(
                            label,
                            style = tvTextStyle(13.5f, 18f, if (checked || focused) FontWeight.Medium else FontWeight.Normal),
                            maxLines = 1,
                        )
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

private val timeKindLabels = mapOf(
    TvTimeReadoutKind.CLOCK to "系统时间",
    TvTimeReadoutKind.PLAYBACK_PROGRESS to "播放进度",
)

@Composable
private fun PlaybackIndicators(model: TvModel, state: TvState, done: () -> Unit) {
    Column(Modifier.fillMaxWidth()) {
        PreferenceChoices(timeKindLabels, state.timeReadoutKind, remember { FocusRequester() },
            title = "时间内容", divider = true, onSelect = model::setTimeReadoutKind)
        PreferenceChoices(readoutLabels, state.clockDisplay, remember { FocusRequester() },
            title = "时间显示", divider = true, onSelect = model::setClockDisplay)
        PreferenceChoices(readoutLabels, state.speedDisplay, remember { FocusRequester() },
            title = "缓冲速度", divider = true, onSelect = model::setSpeedDisplay)
        PreferenceSwitch("底部常驻进度条", state.bottomProgressBar, change = model::setBottomProgressBar)
        PreferenceSlider("时间与速度字号", state.hudTextSize, tvHudSizes, " sp", done, model::setHudTextSize)
    }
}

private enum class TvGridAlignChoice { CENTER, START }

private enum class TvToggleChoice(val enabled: Boolean, val label: String) {
    ON(true, "开启"),
    OFF(false, "关闭"),
}

@Composable
private fun PreferenceSwitch(
    label: String, checked: Boolean, modifier: Modifier = Modifier,
    divider: Boolean = true, change: (Boolean) -> Unit,
) {
    val choices = remember { mapOf(TvToggleChoice.ON to TvToggleChoice.ON.label, TvToggleChoice.OFF to TvToggleChoice.OFF.label) }
    val current = if (checked) TvToggleChoice.ON else TvToggleChoice.OFF
    Box(modifier) {
        PreferenceChoices(
            choices = choices,
            selected = current,
            selectedFocus = remember { FocusRequester() },
            title = label,
            divider = divider,
            onSelect = { change(it.enabled) },
        )
    }
}

@Composable
internal fun PreferenceSlider(
    label: String, value: Int, range: IntProgression, unit: String, done: () -> Unit,
    save: (Int) -> Unit, format: ((Int) -> String)? = null,
) {
    val enabled = LocalTvInteractive.current
    val colors = LocalTvPalette.current
    var focused by remember { mutableStateOf(false) }
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    val requester = remember { FocusRequester() }
    val steps = (range.last - range.first) / range.step
    val latest by rememberUpdatedState(save)
    // Several D-pad events can be delivered before the next composition.
    // Accumulate each accepted step and resync on an external preference change.
    var current by remember(range, value) { mutableIntStateOf(value) }
    val labelStyle = tvTextStyle(17, 24, FontWeight.Medium)
    val valueWidth = 86.dp * LocalDensity.current.fontScale.coerceAtLeast(1f)
    fun update(index: Int) {
        val newValue = range.first + index.coerceIn(0, steps) * range.step
        if (enabled && newValue != current) {
            current = newValue
            latest(newValue)
        }
    }
    val adjust by rememberUpdatedState<(Int) -> Unit>(::update)
    val motion = LocalTvMotion.current
    val emphasis = animateFloatAsState(if (focused || hovered) 1f else 0f,
        tween(motion.duration(110), easing = TvRibbonEasing), label = "slider-focus")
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
            progressBarRangeInfo = ProgressBarRangeInfo(current.toFloat(), range.first.toFloat()..range.last.toFloat(), steps - 1)
            stateDescription = format?.invoke(current) ?: "$current$unit"
            if (enabled) setProgress {
                val before = current
                update(((it - range.first) / range.step).roundToInt())
                current != before
            } else disabled()
        }.focusable(enabled)
        .background(if (focused || hovered) colors.selected else Color.Transparent, TvShape)
        .border(2.dp, if (focused) colors.focus else Color.Transparent, TvShape)
        .padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(label, Modifier.width(128.dp * LocalDensity.current.fontScale.coerceAtLeast(1f)), style = tvTextStyle(16, 24), maxLines = 1)
        Spacer(Modifier.weight(1f).height(48.dp).pointerInput(enabled, range) {
            if (enabled) awaitEachGesture {
                val down = awaitFirstDown()
                val inset = 10.dp.toPx()
                var dragging = false
                while (true) {
                    val change = awaitPointerEvent().changes.firstOrNull { it.id == down.id } ?: break
                    if (change.isConsumed) break
                    if (!dragging) {
                        val delta = change.position - down.position
                        if (abs(delta.y) > viewConfiguration.touchSlop && abs(delta.y) >= abs(delta.x)) break
                        if (change.pressed && abs(delta.x) <= viewConfiguration.touchSlop) continue
                        dragging = true
                        requester.requestFocus()
                    }
                    change.consume()
                    adjust(((change.position.x - inset) * steps / (size.width - inset * 2).coerceAtLeast(1f)).roundToInt())
                    if (!change.pressed) break
                }
            }
        }.drawBehind {
            val inset = minOf(10.dp.toPx(), size.width / 2)
            val travel = size.width - inset * 2
            val active = (current - range.first).toFloat() / range.step
            val thumb = Offset(inset + travel * active / steps, center.y)
            val start = Offset(inset, center.y)
            val width = (4f + emphasis.value).dp.toPx()
            drawLine(colors.secondary.copy(alpha = .32f), start, Offset(size.width - inset, center.y), width, StrokeCap.Round)
            drawLine(colors.accent, start, thumb, width, StrokeCap.Round)
            if (travel / steps >= 8.dp.toPx()) {
                for (index in 0..steps) {
                    val tick = if (index <= active) colors.onAccent.copy(alpha = .54f) else colors.secondary
                    drawCircle(tick, 1.25.dp.toPx(), Offset(inset + travel * index / steps, center.y))
                }
            }
            drawCircle(colors.accent, (7.5f + 2f * emphasis.value).dp.toPx(), thumb)
            if (focused) drawCircle(colors.onAccent, 3.dp.toPx(), thumb)
        })
        Text(format?.invoke(current) ?: "$current$unit", Modifier.width(valueWidth), color = colors.accent, style = labelStyle,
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
        Column(Modifier.padding(16.dp).widthIn(max = 620.dp).fillMaxWidth()
            .preferencePanel().verticalScroll(rememberScrollState()).padding(20.dp),
            horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(14.dp)) {
            Text("校准屏幕边界", style = MaterialTheme.typography.titleLarge)
            Text("左右调整，直到屏幕四边的线条完整可见。", style = MaterialTheme.typography.bodyLarge)
            Box(Modifier.fillMaxWidth().focusRequester(focus)) {
                PreferenceSlider("屏幕安全区", value, 0..8, "%", close, save)
            }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                TvButton("恢复 5%", { save(5) })
                TvButton("完成", close)
            }
        }
    }
}
