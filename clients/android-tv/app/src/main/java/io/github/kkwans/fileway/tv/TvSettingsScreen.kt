package io.github.kkwans.fileway.tv

import android.app.ActivityManager
import android.content.Context
import android.hardware.display.DisplayManager
import android.media.MediaCodecList
import android.os.Build
import android.view.Display
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.gestures.LocalBringIntoViewSpec
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.tv.material3.*
import io.github.kkwans.fileway.design.R as Art
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first

internal val TvSettingsHeaderHeight = 48.dp
internal val TvSettingsHeaderGap = 14.dp

internal enum class TvSettingsSection(val title: String, val icon: Int, val subtitle: String) {
    INTERFACE("显示与布局", Art.drawable.fileway_ic_monitor, ""),
    MOTION("动效与焦点", Art.drawable.fileway_ic_sliders, ""),
    PLAYBACK("播放偏好", Art.drawable.fileway_ic_play_arrow, ""),
    CACHE("视频缓存", Art.drawable.fileway_ic_storage, ""),
    REMOTE("手机遥控", Art.drawable.fileway_ic_cast, ""),
    UGREEN("绿联影视", Art.drawable.fileway_ic_library, ""),
    UPDATES("应用更新", Art.drawable.fileway_ic_update, "检查新版本、查看更新日志与下载目录"),
    DEVICE("设备信息", Art.drawable.fileway_ic_info, "硬件、显示 HDR 与视频解码能力"),
    ACCOUNT("账号与关于", Art.drawable.fileway_ic_person, "当前服务器、账号与版本"),
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun TvSettingsScreen(
    model: TvModel,
    onBack: () -> Unit,
    initialSection: TvSettingsSection = TvSettingsSection.INTERFACE,
) {
    CompositionLocalProvider(LocalBringIntoViewSpec provides FullRowVisibility) {
        SettingsContent(model, onBack, initialSection)
    }
}

@Composable
private fun SettingsContent(model: TvModel, onBack: () -> Unit, initialSection: TvSettingsSection) {
    val state by model.state.collectAsStateWithLifecycle()
    val controllers by remember(model) { model.remote.store.dao.controllers() }.collectAsStateWithLifecycle(initialValue = emptyList())
    val cache by model.media.cache.state.collectAsStateWithLifecycle()
    val host by model.remote.state.collectAsStateWithLifecycle()
    val interactive = LocalTvInteractive.current
    var section by rememberSaveable { mutableStateOf(initialSection) }
    val body = remember { FocusRequester() }
    val navigation = remember { TvSettingsSection.entries.associateWith { FocusRequester() } }
    val scope = rememberCoroutineScope()
    var clearConfirm by remember { mutableStateOf(false) }
    var logoutConfirm by remember { mutableStateOf(false) }
    var cacheError by remember { mutableStateOf<String?>(null) }
    var savingExit by remember { mutableStateOf(false) }
    var exitError by remember { mutableStateOf<String?>(null) }

    fun saveExit(minutes: Int?) {
        if (savingExit) return
        savingExit = true
        exitError = null
        scope.launch {
            try {
                if (minutes == null) model.media.cache.setRetentionConfirmed(exitForever = true)
                else model.media.cache.setRetentionConfirmed(exitMinutes = minutes)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                exitError = failure.message ?: "未能保存退出保留时间，请重试"
            } finally {
                savingExit = false
            }
        }
    }

    fun cacheOperation(action: suspend () -> Unit) {
        scope.launch {
            cacheError = null
            try {
                action()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                cacheError = failure.message ?: "TV 缓存操作未完成"
            }
        }
    }

    if (logoutConfirm) {
        val overlaySpec = LocalTvDisplay.current.resolvedOverlaySpec()
        val cancelFocus = remember { FocusRequester() }
        Dialog(onDismissRequest = { logoutConfirm = false }, properties = DialogProperties(usePlatformDefaultWidth = false)) {
            TvApplyDialogBlur(overlaySpec.blurDp)
            TvRemoteDialogKeys { logoutConfirm = false }
            LaunchedEffect(Unit) {
                withFrameNanos {}
                runCatching { cancelFocus.requestFocus() }
            }
            Box(Modifier.fillMaxSize().background(Color(0xFF03090C).copy(alpha = overlaySpec.scrimAlpha)), contentAlignment = Alignment.Center) {
                Column(
                    Modifier.widthIn(max = 440.dp).fillMaxWidth(0.88f)
                        .tvOverlayGlassSurface(MaterialTheme.colorScheme.surface, RoundedCornerShape(18.dp), overlaySpec)
                        .padding(24.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    Text("确认退出登录？", style = MaterialTheme.typography.titleLarge)
                    Text("退出后需要重新连接服务器并登录。已下载的本地文件不会丢失。",
                        style = MaterialTheme.typography.bodyMedium, color = LocalTvSurfaces.current.secondaryText)
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.End)) {
                        TvButton("取消", { logoutConfirm = false }, Modifier.focusRequester(cancelFocus))
                        TvButton("退出登录", {
                            logoutConfirm = false
                            model.disconnect()
                        })
                    }
                }
            }
        }
    }
    if (clearConfirm) {
        val overlaySpec = LocalTvDisplay.current.resolvedOverlaySpec()
        val cancelFocus = remember { FocusRequester() }
        Dialog(onDismissRequest = { clearConfirm = false }, properties = DialogProperties(usePlatformDefaultWidth = false)) {
            TvApplyDialogBlur(overlaySpec.blurDp)
            TvRemoteDialogKeys { clearConfirm = false }
            LaunchedEffect(Unit) {
                withFrameNanos {}
                runCatching { cancelFocus.requestFocus() }
            }
            Box(Modifier.fillMaxSize().background(Color(0xFF03090C).copy(alpha = overlaySpec.scrimAlpha)), contentAlignment = Alignment.Center) {
                Column(
                    Modifier.widthIn(max = 440.dp).fillMaxWidth(0.88f)
                        .tvOverlayGlassSurface(MaterialTheme.colorScheme.surface, RoundedCornerShape(18.dp), overlaySpec)
                        .padding(24.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    Text("清理视频缓存？", style = MaterialTheme.typography.titleLarge)
                    Text("已使用 " + tvSize(cache.usedBytes) + "。当前播放继续，后台预缓冲暂停。",
                        style = MaterialTheme.typography.bodyMedium, color = LocalTvSurfaces.current.secondaryText)
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.End)) {
                        TvButton("取消", { clearConfirm = false }, Modifier.focusRequester(cancelFocus))
                        TvButton("清理", {
                            clearConfirm = false
                            cacheOperation { model.media.cache.clear() }
                        })
                    }
                }
            }
        }
    }
    val ribbon = LocalTvRibbon.current
    val layout = LocalTvLayout.current
    // Use the window rather than the live safe area so adjustment never removes the slider.
    val compact = layout.width < 760.dp
    var opened by rememberSaveable { mutableStateOf(false) }
    var calibrating by rememberSaveable { mutableStateOf(false) }
    var positioning by rememberSaveable { mutableStateOf(false) }
    var detail by rememberSaveable { mutableStateOf<TvSettingsSection?>(null) }
    var inBody by remember { mutableStateOf(false) }
    var restore by remember { mutableStateOf<FocusRequester?>(null) }
    val calibration = remember { FocusRequester() }
    val backButton = remember { FocusRequester() }
    val links = remember { TvSettingsSection.entries.associateWith { FocusRequester() } }
    val preferenceState = rememberSaveableStateHolder()
    val current = detail ?: section
    // key(current) removes the focused node before the next list can receive focus.
    // Guard that gap with the shell's normal body transition, including the return trip.
    fun replacePane(target: FocusRequester) {
        model.shell.enterBody()
        restore = target
    }
    LaunchedEffect(Unit) { model.media.cache.inspect() }
    if (positioning) {
        ribbon.Hide()
        TvCornerCalibration(model, state, cache.bytesPerSecond) {
            replacePane(calibration)
            positioning = false
        }
        return
    }
    if (calibrating) {
        ribbon.Hide()
        TvCalibration(state.safePercent, model::setSafePercent) {
            replacePane(calibration)
            calibrating = false
        }
        return
    }
    fun closeDetail() {
        if (compact) opened = true
        replacePane(links.getValue(current))
        detail = null
    }
    fun returnToMenu() {
        when {
            detail != null -> closeDetail()
            compact -> {
                inBody = false
                replacePane(navigation.getValue(section))
                opened = false
            }
            else -> navigation.getValue(section).requestFocus()
        }
    }
    BackHandler(interactive && ribbon.bodyActive) {
        if (detail != null || inBody || (compact && opened)) returnToMenu() else onBack()
    }
    val showBody = !compact || opened || detail != null
    val preferences = current == TvSettingsSection.INTERFACE || current == TvSettingsSection.MOTION ||
        current == TvSettingsSection.PLAYBACK
    val list = if (showBody && !preferences) key(current) { rememberLazyListState() } else null
    LaunchedEffect(ribbon.enterRevision, ribbon.bodyActive, detail, interactive, compact, opened) {
        if (!interactive || !ribbon.bodyActive) return@LaunchedEffect
        if (showBody && inBody && restore == null && detail == null) {
            if (!model.shell.ribbonFocused) model.shell.onBodyFocus()
            return@LaunchedEffect
        }
        val target = if (!showBody) navigation.getValue(section)
            else restore ?: if (detail != null || compact) body else navigation.getValue(section)
        if (list != null && (target === body || target in links.values)) {
            snapshotFlow { list.layoutInfo.visibleItemsInfo.isNotEmpty() }.first { it }
        }
        withFrameNanos {}
        val shell = model.shell
        if (shell.ribbonFocused || shell.enterRevision != ribbon.enterRevision ||
            shell.selected != TvDestination.SETTINGS || current != (detail ?: section)) return@LaunchedEffect
        val focused = target.requestFocus() || when {
            detail != null || (compact && showBody && !preferences) -> backButton.requestFocus()
            !compact -> navigation.getValue(section).requestFocus()
            else -> false
        }
        if (focused) {
            restore = null
            shell.onBodyFocus()
        }
    }
    val density = LocalDensity.current
    val categoryWidth = if (compact) minOf(layout.contentWidth, 440.dp)
        else (96.dp + 86.dp * density.fontScale.coerceAtLeast(1f)).coerceIn(176.dp, 204.dp)
    val gap = when {
        layout.contentWidth >= 1000.dp -> 22.dp
        layout.contentWidth < 720.dp -> 14.dp
        else -> 18.dp
    }
    Row(
        Modifier.fillMaxSize().padding(
            start = layout.horizontal,
            top = (layout.contentTop - 4.dp).coerceAtLeast(layout.vertical + 60.dp),
            end = layout.horizontal,
            bottom = layout.vertical,
        ).then(
            if (compact && !showBody) Modifier.wrapContentWidth().widthIn(max = categoryWidth)
            else Modifier,
        ),
        horizontalArrangement = Arrangement.spacedBy(gap),
    ) {
        if (!compact || !showBody) Column(Modifier.width(categoryWidth)) {
            Box(Modifier.height(TvSettingsHeaderHeight).padding(start = 6.dp), contentAlignment = Alignment.CenterStart) {
                Text("设置", style = tvTextStyle(22, 30, FontWeight.Medium))
            }
            Spacer(Modifier.height(TvSettingsHeaderGap))
            val groups = listOf(
                "观影与显示" to listOf(
                    TvSettingsSection.INTERFACE, TvSettingsSection.MOTION,
                    TvSettingsSection.PLAYBACK, TvSettingsSection.CACHE,
                ),
                "连接与系统" to listOf(
                    TvSettingsSection.REMOTE, TvSettingsSection.UGREEN, TvSettingsSection.UPDATES,
                    TvSettingsSection.DEVICE, TvSettingsSection.ACCOUNT,
                ),
            )
            Column(
                Modifier.fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .preferencePanel()
                    .padding(horizontal = 10.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                groups.forEachIndexed { groupIndex, (groupTitle, sections) ->
                    if (groupIndex > 0) {
                        Box(
                            Modifier.fillMaxWidth()
                                .padding(horizontal = 6.dp, vertical = 6.dp)
                                .height(0.5.dp)
                                .background(Color.White.copy(alpha = 0.08f)),
                        )
                    }
                    Text(
                        groupTitle,
                        Modifier.padding(start = 10.dp, top = 2.dp, bottom = 4.dp),
                        style = tvTextStyle(11f, 14f, FontWeight.Medium),
                        color = LocalTvSurfaces.current.secondaryText.copy(alpha = 0.58f),
                    )
                    sections.forEach { category ->
                        TvSettingsSidebarItem(
                            label = category.title,
                            icon = category.icon,
                            selected = section == category,
                            onClick = {
                                section = category
                                detail = null
                                replacePane(body)
                                if (compact) opened = true
                            },
                            modifier = Modifier.fillMaxWidth()
                                .focusRequester(navigation.getValue(category))
                                .tvRemoteKeys { event ->
                                    if (compact && event.nativeKeyEvent.keyCode == android.view.KeyEvent.KEYCODE_DPAD_RIGHT) {
                                        replacePane(body)
                                        opened = true
                                        true
                                    } else false
                                }
                                .onFocusChanged {
                                    if (it.isFocused) {
                                        if (section != category || detail != null) restore = null
                                        section = category
                                        detail = null
                                    }
                                }.focusProperties {
                                    if (category == TvSettingsSection.INTERFACE) up = ribbon.up
                                    if (!compact) right = body
                                },
                        )
                    }
                }
                Box(
                    Modifier.fillMaxWidth()
                        .padding(horizontal = 6.dp, vertical = 6.dp)
                        .height(0.5.dp)
                        .background(Color.White.copy(alpha = 0.09f)),
                )
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    listOf(TvRoute.MUSIC to "音乐", TvRoute.DOWNLOADS to "下载").forEach { (route, label) ->
                        TvSettingsSidebarItem(
                            label = label,
                            icon = if (route == TvRoute.MUSIC) Art.drawable.fileway_ic_music else Art.drawable.fileway_ic_download,
                            selected = false,
                            onClick = { model.openTab(route) },
                            modifier = Modifier.weight(1f),
                            compact = true,
                        )
                    }
                }
            }
        }
        if (showBody) key(current) {
            val panel = Modifier.weight(1f).fillMaxHeight()
                .onFocusChanged { inBody = it.hasFocus }
                .focusProperties {
                    // Only redirect when leaving the whole pane. Choices and sliders own
                    // their horizontal input while the focus stays inside.
                    if (!compact) onExit = {
                        if (requestedFocusDirection == FocusDirection.Left) {
                            navigation.getValue(section).requestFocus()
                        }
                    }
                }.focusGroup()
            if (preferences) {
                preferenceState.SaveableStateProvider(current.name) {
                    TvPreferencesPanel(panel, model, state, current, body, calibration, {
                        model.shell.enterBody()
                        if (current == TvSettingsSection.PLAYBACK) positioning = true else calibrating = true
                    },
                        ::returnToMenu, bytesPerSecond = cache.bytesPerSecond, compact = compact)
                }
            } else if (current == TvSettingsSection.UPDATES) {
                TvUpdatePane(model, body, panel, onBack = ::returnToMenu, compact = compact)
            } else {
                checkNotNull(list)
                val reading = if (current == TvSettingsSection.DEVICE) Modifier.tvRemoteKeys { event ->
                    val direction = when (event.nativeKeyEvent.keyCode) {
                        android.view.KeyEvent.KEYCODE_DPAD_DOWN -> 1
                        android.view.KeyEvent.KEYCODE_DPAD_UP -> -1
                        else -> 0
                    }
                    if (direction == 0) false else {
                        scope.launch { list.scrollBy(direction * 72 * density.density) }
                        true
                    }
                }.focusProperties { canFocus = interactive }.focusable() else Modifier
                Column(panel) {
                    Row(Modifier.fillMaxWidth().height(TvSettingsHeaderHeight), verticalAlignment = Alignment.CenterVertically) {
                        if (detail != null || compact) {
                            TvButton("返回", ::returnToMenu, Modifier.focusRequester(backButton))
                            Spacer(Modifier.width(12.dp))
                        }
                        TvSettingsHeader(current)
                    }
                    Spacer(Modifier.height(TvSettingsHeaderGap))
                    LazyColumn(
                        Modifier.fillMaxWidth().weight(1f).focusRequester(body).then(reading),
                        state = list,
                        verticalArrangement = Arrangement.spacedBy(if (current == TvSettingsSection.REMOTE) 10.dp else 16.dp),
                        contentPadding = PaddingValues(bottom = 32.dp),
                    ) {
                        when (current) {
                            TvSettingsSection.CACHE -> {
                                item(key = "capacity", contentType = "capacity") {
                                    val limitMib = (cache.limitBytes / TvVideoCache.MIB).coerceAtLeast(TvVideoCache.MIN_MIB)
                                    val ratio = if (cache.limitBytes > 0L) {
                                        (cache.usedBytes.toDouble() / cache.limitBytes).toFloat().coerceIn(0f, 1f)
                                    } else 0f
                                    Column(Modifier.fillMaxWidth().preferencePanel().padding(vertical = 8.dp)) {
                                        Column(
                                            Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp),
                                            verticalArrangement = Arrangement.spacedBy(8.dp),
                                        ) {
                                            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                                Text(
                                                    "缓存容量",
                                                    Modifier.weight(1f),
                                                    style = tvTextStyle(16, 22, FontWeight.Medium),
                                                )
                                                Text(
                                                    "${tvSize(cache.usedBytes)} / ${tvSize(cache.limitBytes)}",
                                                    style = tvTextStyle(14, 20),
                                                    color = LocalTvSurfaces.current.secondaryText,
                                                )
                                                Spacer(Modifier.width(10.dp))
                                                Text(
                                                    "${(ratio * 100).toInt()}%",
                                                    style = tvTextStyle(14, 20, FontWeight.SemiBold),
                                                    color = MaterialTheme.colorScheme.primary,
                                                )
                                            }
                                            Box(
                                                Modifier.fillMaxWidth().height(6.dp).clip(CircleShape)
                                                    .background(LocalTvSurfaces.current.outline.copy(alpha = .45f)),
                                            ) {
                                                Box(
                                                    Modifier.fillMaxWidth(ratio).height(6.dp)
                                                        .background(MaterialTheme.colorScheme.primary, CircleShape),
                                                )
                                            }
                                        }
                                        val selectedPreset = TvCacheCapacityPreset.entries.firstOrNull { it.mib == limitMib }
                                            ?: TvCacheCapacityPreset.CUSTOM_NONE
                                        PreferenceChoices(
                                            choices = TvCacheCapacityPreset.labels,
                                            selected = selectedPreset,
                                            selectedFocus = remember { FocusRequester() },
                                            title = "预设上限",
                                            divider = true,
                                            onSelect = { preset ->
                                                cacheOperation { model.media.cache.setLimitConfirmed(preset.mib) }
                                            },
                                        )
                                        PreferenceSlider(
                                            label = "自定义上限",
                                            value = limitMib.toInt().coerceIn(500, 8000),
                                            range = 500..8000 step 250,
                                            unit = " MB",
                                            done = {},
                                            save = { mib ->
                                                cacheOperation { model.media.cache.setLimitConfirmed(mib.toLong()) }
                                            },
                                            format = { mib ->
                                                when {
                                                    mib >= 1024 && mib % 1024 == 0 -> "${mib / 1024} GB"
                                                    mib >= 1000 && mib % 1000 == 0 -> "${mib / 1000} GB"
                                                    else -> "$mib MB"
                                                }
                                            },
                                        )
                                    }
                                }
                                cache.retention?.let { retention ->
                                    item(key = "retention", contentType = "retention") {
                                        Column(Modifier.fillMaxWidth().preferencePanel().padding(vertical = 4.dp)) {
                                            val rewindChoice = when {
                                                retention.rewindForever -> TvRewindPreset.FOREVER
                                                else -> TvRewindPreset.entries.firstOrNull { it.minutes == retention.rewindMinutes }
                                                    ?: TvRewindPreset.MIN_2
                                            }
                                            PreferenceChoices(
                                                choices = TvRewindPreset.labels,
                                                selected = rewindChoice,
                                                selectedFocus = remember { FocusRequester() },
                                                title = "回退保护",
                                                onSelect = { choice ->
                                                    cacheOperation {
                                                        if (choice.minutes == null) model.media.cache.setRetentionConfirmed(rewindForever = true)
                                                        else model.media.cache.setRetentionConfirmed(rewindMinutes = choice.minutes)
                                                    }
                                                },
                                            )
                                            val exitChoice = when {
                                                retention.exitForever -> TvExitPreset.FOREVER
                                                else -> TvExitPreset.entries.firstOrNull { it.minutes == retention.exitMinutes }
                                                    ?: TvExitPreset.MIN_30
                                            }
                                            PreferenceChoices(
                                                choices = TvExitPreset.labels,
                                                selected = exitChoice,
                                                selectedFocus = remember { FocusRequester() },
                                                title = "退出后保留",
                                                divider = true,
                                                onSelect = { choice -> saveExit(choice.minutes) },
                                            )
                                            if (delayedBusy(savingExit)) {
                                                Box(Modifier.padding(horizontal = 16.dp, vertical = 6.dp)) {
                                                    TvLoadingLabel("正在保存", Modifier.fillMaxWidth(), inline = true)
                                                }
                                            } else exitError?.let {
                                                Text(
                                                    it,
                                                    Modifier.padding(horizontal = 16.dp, vertical = 6.dp),
                                                    style = MaterialTheme.typography.bodyMedium,
                                                    color = MaterialTheme.colorScheme.error,
                                                )
                                            }
                                        }
                                    }
                                }
                                item(key = "maintenance", contentType = "maintenance") {
                                    Row(
                                        Modifier.fillMaxWidth().preferencePanel().padding(horizontal = 16.dp, vertical = 12.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                                    ) {
                                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                            Text("缓存维护", style = tvTextStyle(16, 22, FontWeight.Medium))
                                            val statusText = when {
                                                delayedBusy(cache.clearing) -> "正在清理视频缓存…"
                                                cacheError != null || cache.error != null -> cacheError ?: cache.error.orEmpty()
                                                cache.prefetchPaused -> "后台预缓冲已暂停"
                                                else -> "当前占用 ${tvSize(cache.usedBytes)}"
                                            }
                                            Text(
                                                statusText,
                                                style = tvTextStyle(13, 18),
                                                color = if (cacheError != null || cache.error != null) MaterialTheme.colorScheme.error
                                                else LocalTvSurfaces.current.secondaryText,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                            )
                                        }
                                        if (cache.prefetchPaused) {
                                            TvButton("恢复预缓冲", {
                                                cacheOperation { model.media.cache.resumePrefetch() }
                                            })
                                        }
                                        TvButton("清理视频缓存", { clearConfirm = true }, enabled = !cache.clearing)
                                    }
                                }
                            }
                            TvSettingsSection.REMOTE -> {
                                item(key = "remote-pair", contentType = "remote-pair") {
                                    val status = if (controllers.isEmpty()) "尚未配对设备" else "已配对 ${controllers.size} 台设备"
                                    val deviceName = host.device?.name?.takeIf { it.isNotBlank() }
                                    val error = host.error?.takeIf { it.isNotBlank() }
                                    val palette = LocalTvPalette.current
                                    Row(
                                        Modifier.fillMaxWidth().preferencePanel().padding(horizontal = 20.dp, vertical = 18.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(16.dp),
                                    ) {
                                        Box(
                                            Modifier.size(48.dp)
                                                .clip(RoundedCornerShape(14.dp))
                                                .background(palette.accent.copy(alpha = 0.14f))
                                                .border(1.dp, palette.accent.copy(alpha = 0.28f), RoundedCornerShape(14.dp)),
                                            contentAlignment = Alignment.Center,
                                        ) {
                                            Icon(
                                                painterResource(Art.drawable.fileway_ic_phone),
                                                null,
                                                Modifier.size(24.dp),
                                                tint = palette.accent,
                                            )
                                        }
                                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                            Text("配对手机", style = tvTextStyle(17, 23, FontWeight.SemiBold))
                                            Text(
                                                error ?: listOfNotNull(status, deviceName).joinToString("  ·  "),
                                                style = tvTextStyle(13.5f, 19f),
                                                color = if (error != null) MaterialTheme.colorScheme.error
                                                else LocalTvSurfaces.current.secondaryText,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                            )
                                        }
                                        TvRibbonAction(
                                            onClick = model.remote::requestPairing,
                                            primary = true,
                                        ) {
                                            Icon(painterResource(Art.drawable.fileway_ic_phone), null, Modifier.size(16.dp))
                                            Spacer(Modifier.width(6.dp))
                                            Text("连接手机", style = tvTextStyle(14.5f, 20f, FontWeight.Medium))
                                        }
                                    }
                                }
                                if (controllers.isNotEmpty()) {
                                    item(key = "remote-devices", contentType = "remote-devices") {
                                        val palette = LocalTvPalette.current
                                        Column(
                                            Modifier.fillMaxWidth().preferencePanel().padding(horizontal = 20.dp, vertical = 14.dp),
                                            verticalArrangement = Arrangement.spacedBy(10.dp),
                                        ) {
                                            Text(
                                                "已配对设备",
                                                style = tvTextStyle(13, 18, FontWeight.Medium),
                                                color = LocalTvSurfaces.current.secondaryText,
                                            )
                                            controllers.forEachIndexed { index, controller ->
                                                key(controller.id) {
                                                    if (index > 0) Box(
                                                        Modifier.fillMaxWidth().height(0.75.dp)
                                                            .background(LocalTvSurfaces.current.outline.copy(alpha = .4f)),
                                                    )
                                                    Row(
                                                        Modifier.fillMaxWidth().padding(vertical = 4.dp),
                                                        verticalAlignment = Alignment.CenterVertically,
                                                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                                                    ) {
                                                        Box(
                                                            Modifier.size(36.dp)
                                                                .clip(RoundedCornerShape(10.dp))
                                                                .background(Color.White.copy(alpha = 0.06f)),
                                                            contentAlignment = Alignment.Center,
                                                        ) {
                                                            Icon(
                                                                painterResource(Art.drawable.fileway_ic_phone),
                                                                null,
                                                                Modifier.size(18.dp),
                                                                tint = palette.accent,
                                                            )
                                                        }
                                                        Text(
                                                            controller.name,
                                                            Modifier.weight(1f),
                                                            style = tvTextStyle(15.5f, 21f, FontWeight.Medium),
                                                            maxLines = 1,
                                                            overflow = TextOverflow.Ellipsis,
                                                        )
                                                        TvButton(
                                                            "解除配对",
                                                            { model.remote.revokeController(controller.id) },
                                                            Modifier.semantics { contentDescription = "解除与${controller.name}的配对" },
                                                        )
                                                    }
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                            TvSettingsSection.UGREEN -> {
                                item(key = "ugreen", contentType = "ugreen") {
                                    TvUGreenSettingsSection(model)
                                }
                            }
                            TvSettingsSection.UPDATES -> Unit
                            TvSettingsSection.DEVICE -> {
                                item(key = "device", contentType = "device") {
                                    var info by remember { mutableStateOf<String?>(null) }
                                    val context = LocalContext.current
                                    LaunchedEffect(interactive) { if (interactive) info = withContext(Dispatchers.IO) { tvDeviceInfo(context) } }
                                    val details = info
                                    if (details != null) {
                                        val parsed = remember(details) { parseTvDeviceInfo(details) }
                                        Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
                                            if (parsed.hardware.isNotEmpty()) TvSettingsGroup("硬件与系统") {
                                                parsed.hardware.forEach { (k, v) -> TvKeyValueRow(k, v) }
                                            }
                                            if (parsed.capabilities.isNotEmpty()) TvSettingsGroup("显示与解码能力") {
                                                parsed.capabilities.forEach { (k, v) -> TvKeyValueRow(k, v) }
                                            }
                                            if (parsed.decoders.isNotEmpty()) TvSettingsGroup("视频解码器（${parsed.decoders.size}）") {
                                                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp),
                                                    verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                                    parsed.decoders.forEach { codec ->
                                                        Box(Modifier.clip(RoundedCornerShape(8.dp))
                                                            .background(LocalTvSurfaces.current.raised)
                                                            .padding(horizontal = 10.dp, vertical = 5.dp)) {
                                                            Text(codec, style = tvTextStyle(13, 18),
                                                                color = LocalTvSurfaces.current.secondaryText)
                                                        }
                                                    }
                                                }
                                            }
                                        }
                                    } else if (interactive) {
                                        Column(Modifier.fillMaxWidth().preferencePanel().padding(16.dp)) {
                                            Box(Modifier.fillMaxWidth().height(48.dp), contentAlignment = Alignment.Center) {
                                                if (delayedBusy(true)) TvLoadingLabel("正在读取设备信息")
                                            }
                                        }
                                    }
                                }
                            }
                            TvSettingsSection.ACCOUNT -> {
                                item(key = "account", contentType = "account") {
                                    TvSettingsGroup("当前服务器") {
                                        TvKeyValueRow("服务器地址", state.profile?.address.orEmpty().ifBlank { "未连接" })
                                        TvKeyValueRow("当前账号", model.context?.api?.identity?.username.orEmpty().ifBlank { "—" })
                                        TvKeyValueRow("应用版本", "栖卷 TV ${BuildConfig.VERSION_NAME}")
                                        Box(Modifier.fillMaxWidth().padding(vertical = 4.dp).height(0.75.dp)
                                            .background(LocalTvSurfaces.current.outline.copy(alpha = 0.6f)))
                                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Start) {
                                            val logoutInteraction = remember { MutableInteractionSource() }
                                            val logoutFocused by logoutInteraction.collectIsFocusedAsState()
                                            val logoutShape = RoundedCornerShape(10.dp)
                                            Row(
                                                Modifier.heightIn(min = 42.dp)
                                                    .clip(logoutShape)
                                                    .background(
                                                        if (logoutFocused) Color(0xFFD94C4C) else Color(0x28E05A5A),
                                                        logoutShape,
                                                    )
                                                    .border(
                                                        if (logoutFocused) 2.dp else 1.dp,
                                                        if (logoutFocused) Color(0xFFFFD8D8) else Color(0x66E05A5A),
                                                        logoutShape,
                                                    )
                                                    .clickable(
                                                        interactionSource = logoutInteraction,
                                                        indication = null,
                                                        role = androidx.compose.ui.semantics.Role.Button,
                                                        onClick = { logoutConfirm = true },
                                                    )
                                                    .padding(horizontal = 18.dp, vertical = 8.dp),
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                            ) {
                                                Icon(
                                                    painterResource(Art.drawable.fileway_ic_logout),
                                                    null,
                                                    Modifier.size(18.dp),
                                                    tint = if (logoutFocused) Color.White else Color(0xFFFF9B9B),
                                                )
                                                Text(
                                                    "退出登录",
                                                    style = tvTextStyle(14.5f, 20f, FontWeight.Medium),
                                                    color = if (logoutFocused) Color.White else Color(0xFFFFB2B2),
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                            else -> Unit
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun TvSettingsSidebarItem(
    label: String,
    icon: Int,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    compact: Boolean = false,
) {
    val active = LocalTvInteractive.current
    val dark = LocalTvRibbonDark.current
    val colors = LocalTvPalette.current
    val interaction = remember { MutableInteractionSource() }
    val focused by interaction.collectIsFocusedAsState()
    val hovered by interaction.collectIsHoveredAsState()
    val pressed by interaction.collectIsPressedAsState()
    val shape = if (compact) CircleShape else RoundedCornerShape(10.dp)
    val fill = when {
        pressed -> if (dark) colors.accent else colors.selected
        focused -> if (dark) colors.focus else colors.surface
        hovered -> colors.raised
        selected -> colors.selected
        else -> Color.Transparent
    }
    val foreground = when {
        pressed || focused -> if (dark) Color(0xFF101D20) else colors.text
        selected -> colors.accent
        else -> colors.text
    }
    val edge = when {
        focused && active -> colors.focus
        selected -> colors.accent.copy(alpha = .48f)
        else -> Color.Transparent
    }
    Surface(
        onClick = onClick,
        enabled = active,
        interactionSource = interaction,
        modifier = modifier.heightIn(min = if (compact) 33.dp else 36.dp)
            .tvTouch(onClick, active, interaction)
            .hoverable(interaction, enabled = active)
            .semantics {
                role = Role.Tab
                this.selected = selected
            },
        shape = ClickableSurfaceDefaults.shape(shape),
        scale = ClickableSurfaceDefaults.scale(focusedScale = 1f, pressedScale = 1f),
        border = ClickableSurfaceDefaults.border(focusedBorder = Border.None),
        colors = ClickableSurfaceDefaults.colors(
            containerColor = fill,
            focusedContainerColor = fill,
            pressedContainerColor = fill,
            contentColor = foreground,
            focusedContentColor = foreground,
            pressedContentColor = foreground,
        ),
    ) {
        Row(
            Modifier.fillMaxSize()
                .border(if (focused) 1.5.dp else if (selected) .75.dp else 0.dp, edge, shape)
                .padding(horizontal = if (compact) 6.dp else 10.dp, vertical = 5.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = if (compact) Arrangement.Center else Arrangement.Start,
        ) {
            Icon(painterResource(icon), null, Modifier.size(if (compact) 15.dp else 17.dp), tint = foreground)
            Spacer(Modifier.width(if (compact) 5.dp else 9.dp))
            Text(
                label,
                modifier = if (compact) Modifier else Modifier.weight(1f),
                style = tvTextStyle(if (compact) 13f else 14.5f, 19f, if (selected || focused) FontWeight.Medium else FontWeight.Normal),
                color = foreground,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (selected && !compact) Box(Modifier.size(6.dp).background(foreground, CircleShape))
        }
    }
}

@Composable private fun TvSettingsHeader(section: TvSettingsSection) {
    Text(section.title, style = tvTextStyle(21, 29, FontWeight.Medium))
}

@Composable internal fun TvSettingsGroup(title: String, content: @Composable ColumnScope.() -> Unit) {
    Column(
        Modifier.fillMaxWidth().preferencePanel().padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        TvSectionTitle(title)
        content()
    }
}

private enum class TvCacheCapacityPreset(val mib: Long, val label: String) {
    MB_500(500L, "500 MB"),
    GB_1(1024L, "1 GB"),
    GB_2(2048L, "2 GB"),
    GB_4(4096L, "4 GB"),
    CUSTOM_NONE(-1L, "自定义");

    companion object {
        val labels = linkedMapOf(
            MB_500 to MB_500.label,
            GB_1 to GB_1.label,
            GB_2 to GB_2.label,
            GB_4 to GB_4.label,
        )
    }
}

private enum class TvRewindPreset(val minutes: Int?, val label: String) {
    MIN_1(1, "1 分钟"),
    MIN_2(2, "2 分钟"),
    MIN_5(5, "5 分钟"),
    MIN_10(10, "10 分钟"),
    FOREVER(null, "永久");

    companion object {
        val labels = entries.associateWith { it.label }
    }
}

private enum class TvExitPreset(val minutes: Int?, val label: String) {
    NOW(0, "立即"),
    MIN_30(30, "30 分钟"),
    HOUR_2(120, "2 小时"),
    HOUR_24(1440, "24 小时"),
    FOREVER(null, "永久");

    companion object {
        val labels = entries.associateWith { it.label }
    }
}

@Composable
private fun TvKeyValueRow(label: String, value: String) {
    Row(Modifier.fillMaxWidth().padding(vertical = 2.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.widthIn(min = 96.dp), style = MaterialTheme.typography.bodyMedium,
            color = LocalTvSurfaces.current.secondaryText)
        Text(value, Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge,
            maxLines = 2, overflow = TextOverflow.Ellipsis)
    }
}

internal data class TvDeviceInfoSections(
    val hardware: List<Pair<String, String>> = emptyList(),
    val capabilities: List<Pair<String, String>> = emptyList(),
    val decoders: List<String> = emptyList(),
)

internal fun parseTvDeviceInfo(raw: String): TvDeviceInfoSections {
    val lines = raw.lines().map(String::trim).filter(String::isNotEmpty)
    if (lines.isEmpty()) return TvDeviceInfoSections()
    val decoderHeader = lines.indexOf("视频解码器")
    val metaLines = if (decoderHeader >= 0) lines.take(decoderHeader) else lines
    val decoders = if (decoderHeader >= 0) lines.drop(decoderHeader + 1) else emptyList()
    val hardware = mutableListOf<Pair<String, String>>()
    val capabilities = mutableListOf<Pair<String, String>>()
    val capabilityKeys = setOf("逻辑画布", "显示 HDR 能力", "音频扩展")
    metaLines.forEachIndexed { index, line ->
        val split = line.indexOf('：')
        when {
            split > 0 -> {
                val key = line.substring(0, split).trim()
                val value = line.substring(split + 1).trim()
                if (key in capabilityKeys) capabilities.add(key to value)
                else hardware.add(key to value)
            }
            index == 0 -> hardware.add("设备型号" to line)
            index == 1 -> hardware.add("系统版本" to line)
            else -> hardware.add("信息" to line)
        }
    }
    return TvDeviceInfoSections(hardware, capabilities, decoders)
}

fun tvDeviceInfo(context: Context): String {
    val manager = context.getSystemService(ActivityManager::class.java)
    val memory = ActivityManager.MemoryInfo().also(manager::getMemoryInfo)
    val display = context.getSystemService(DisplayManager::class.java).getDisplay(Display.DEFAULT_DISPLAY)
    val types = display?.hdrCapabilities?.supportedHdrTypes?.joinToString {
        when (it) {
            Display.HdrCapabilities.HDR_TYPE_HDR10 -> "HDR10"
            Display.HdrCapabilities.HDR_TYPE_HLG -> "HLG"
            Display.HdrCapabilities.HDR_TYPE_DOLBY_VISION -> "Dolby Vision"
            else -> "类型 $it"
        }
    }.orEmpty().ifEmpty { "未报告 HDR 类型" }
    val codecs = MediaCodecList(MediaCodecList.ALL_CODECS).codecInfos.filter { !it.isEncoder && it.supportedTypes.any { type -> type.startsWith("video/") } }
    return "${Build.MANUFACTURER} ${Build.MODEL}\nAndroid ${Build.VERSION.RELEASE} · API ${Build.VERSION.SDK_INT}\n" +
        "ABI：${Build.SUPPORTED_ABIS.joinToString()}\nRAM：${memory.totalMem / 1048576} MB\n可用内存：${memory.availMem / 1048576} MB\n低内存设备：${if (manager.isLowRamDevice) "是" else "否"}\n" +
        "逻辑画布：${context.resources.configuration.screenWidthDp} × ${context.resources.configuration.screenHeightDp} dp\n显示 HDR 能力：$types\n音频扩展：${tvAudioExtensionInfo()}\n\n视频解码器\n${codecs.joinToString("\n") { it.name }}"
}

internal fun tvAudioExtensionInfo(): String {
    if (!BuildConfig.HAS_FFMPEG_AUDIO) return "未包含，仅使用系统解码器"
    return runCatching {
        val library = Class.forName("androidx.media3.decoder.ffmpeg.FfmpegLibrary")
        if (library.getMethod("isAvailable").invoke(null) == true)
            "已加载 FFmpeg ${library.getMethod("getVersion").invoke(null)}"
        else "已包含，原生库加载失败"
    }.getOrElse { "已包含，加载检查失败" }
}
