package io.github.kkwans.fileway.tv

import android.app.ActivityManager
import android.content.Context
import android.hardware.display.DisplayManager
import android.media.MediaCodecList
import android.os.Build
import android.view.Display
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.gestures.LocalBringIntoViewSpec
import androidx.compose.foundation.shape.CircleShape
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
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.tv.material3.*
import io.github.kkwans.fileway.design.R as Art
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first

internal enum class TvSettingsSection(val title: String, val icon: Int, val subtitle: String) {
    INTERFACE("显示与布局", Art.drawable.fileway_ic_monitor, ""),
    MOTION("动效与焦点", Art.drawable.fileway_ic_sliders, ""),
    PLAYBACK("播放偏好", Art.drawable.fileway_ic_play_arrow, ""),
    REMOTE("设备与连接", Art.drawable.fileway_ic_cast, ""),
    CACHE("视频缓存", Art.drawable.fileway_ic_storage, "预缓冲容量、保留时间与清理"),
    DEVICE("设备信息", Art.drawable.fileway_ic_info, "显示、音频与视频解码能力"),
    UPDATES("应用更新", Art.drawable.fileway_ic_update, "检查并安装新版本"),
    ACCOUNT("登录信息", Art.drawable.fileway_ic_person, "当前服务器、账号与版本"),
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun TvSettingsScreen(model: TvModel, onBack: () -> Unit) {
    CompositionLocalProvider(LocalBringIntoViewSpec provides FullRowVisibility) {
        SettingsContent(model, onBack)
    }
}

@Composable
private fun SettingsContent(model: TvModel, onBack: () -> Unit) {
    val state by model.state.collectAsStateWithLifecycle()
    val controllers by remember(model) { model.remote.store.dao.controllers() }.collectAsStateWithLifecycle(initialValue = emptyList())
    val cache by model.media.cache.state.collectAsStateWithLifecycle()
    val host by model.remote.state.collectAsStateWithLifecycle()
    val interactive = LocalTvInteractive.current
    var section by rememberSaveable { mutableStateOf(TvSettingsSection.INTERFACE) }
    var cacheInput by remember { mutableStateOf((cache.limitBytes / TvVideoCache.MIB).toString()) }
    val cacheLimitMib = cacheInput.toLongOrNull()
    val cacheLimitValid = cacheLimitMib != null && cacheLimitMib in TvVideoCache.MIN_MIB..TvVideoCache.MAX_MIB
    val cacheLimitError = when {
        cacheInput.isBlank() -> "请输入缓存容量"
        cacheLimitMib == null -> "请输入有效数字"
        !cacheLimitValid -> "容量需在 ${TvVideoCache.MIN_MIB}–${TvVideoCache.MAX_MIB} MB 之间"
        else -> null
    }
    val body = remember { FocusRequester() }
    val navigation = remember { TvSettingsSection.entries.associateWith { FocusRequester() } }
    val scope = rememberCoroutineScope()
    var clearConfirm by remember { mutableStateOf(false) }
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

    LaunchedEffect(cache.limitBytes) { cacheInput = (cache.limitBytes / TvVideoCache.MIB).toString() }
    if (clearConfirm) Dialog(onDismissRequest = { clearConfirm = false }) {
        Surface(shape = TvShape) {
            Column(Modifier.widthIn(max = 440.dp).padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("清理视频缓存？", style = MaterialTheme.typography.titleLarge)
                Text("已使用 " + tvSize(cache.usedBytes) + "。当前播放继续，后台预缓冲暂停。")
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    TvButton("取消", { clearConfirm = false })
                    TvButton("清理", {
                        clearConfirm = false
                        cacheOperation { model.media.cache.clear() }
                    })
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
    if (current == TvSettingsSection.UPDATES) {
        ribbon.Hide()
        BackHandler(interactive) { closeDetail() }
        TvUpdateScreen(model, ::closeDetail)
        return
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
        else (100.dp + 98.dp * density.fontScale.coerceAtLeast(1f)).coerceAtMost(230.dp)
    val gap = if (layout.contentWidth < 720.dp) 16.dp else 24.dp
    Row(
        Modifier.fillMaxSize().padding(layout.horizontal, layout.contentTop, layout.horizontal, layout.vertical)
            .wrapContentWidth().widthIn(max = if (compact && !showBody) categoryWidth else categoryWidth + gap + 680.dp).fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(gap),
    ) {
        if (!compact || !showBody) Column(Modifier.width(categoryWidth)) {
            Box(Modifier.heightIn(min = 48.dp).padding(start = 12.dp), contentAlignment = Alignment.CenterStart) {
                Text("设置", style = MaterialTheme.typography.titleLarge)
            }
            Spacer(Modifier.height(8.dp))
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                Column(Modifier.fillMaxWidth().preferencePanel().padding(6.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    TvSettingsSection.entries.take(4).forEach { category ->
                        TvRibbonAction({
                            section = category
                            detail = null
                            replacePane(body)
                            if (compact) opened = true
                        }, Modifier.fillMaxWidth()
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
                            }, selected = section == category, quiet = true) {
                            Icon(painterResource(category.icon), null, Modifier.size(TvOptionIconSize))
                            Spacer(Modifier.width(8.dp))
                            Text(category.title, Modifier.weight(1f), style = tvTextStyle(17, 25))
                            if (section == category) Box(Modifier.size(6.dp).background(LocalContentColor.current, CircleShape))
                        }
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(TvRoute.MUSIC to "音乐", TvRoute.DOWNLOADS to "下载").forEach { (route, label) ->
                        TvRibbonAction({ model.openTab(route) }, Modifier.weight(1f).preferencePill(), quiet = true) {
                            if (categoryWidth >= 104.dp + 84.dp * density.fontScale) {
                                Icon(painterResource(if (route == TvRoute.MUSIC) Art.drawable.fileway_ic_music else
                                    Art.drawable.fileway_ic_download), null, Modifier.size(20.dp))
                                Spacer(Modifier.width(6.dp))
                            }
                            Text(label, style = MaterialTheme.typography.labelMedium)
                        }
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
                Column(panel, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(Modifier.heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
                        if (detail != null || compact) {
                            TvButton("返回", ::returnToMenu, Modifier.focusRequester(backButton))
                            Spacer(Modifier.width(12.dp))
                        }
                        TvSettingsHeader(current)
                    }
                    LazyColumn(
                        Modifier.fillMaxWidth().weight(1f).focusRequester(body).then(reading),
                        state = list,
                        verticalArrangement = Arrangement.spacedBy(if (current == TvSettingsSection.REMOTE) 10.dp else 16.dp),
                        contentPadding = PaddingValues(bottom = 32.dp),
                    ) {
                        when (current) {
                            TvSettingsSection.CACHE -> {
                                item(key = "capacity", contentType = "capacity") {
                                    TvSettingsGroup("视频预缓冲") {
                                        Text("已使用 ${tvSize(cache.usedBytes)} / ${tvSize(cache.limitBytes)}", style = MaterialTheme.typography.bodyLarge)
                                        TvSettingsChoices("缓存容量", listOf(500 to "500 MB", 1024 to "1 GB", 2048 to "2 GB", 4096 to "4 GB")
                                            .map { (mib, label) -> label to (cache.limitBytes == mib * TvVideoCache.MIB) }) { label ->
                                            val mib = when (label) {
                                                "500 MB" -> 500L
                                                "1 GB" -> 1024L
                                                "2 GB" -> 2048L
                                                else -> 4096L
                                            }
                                            cacheOperation { model.media.cache.setLimitConfirmed(mib) }
                                        }
                                        TvField("自定义容量（MB）", cacheInput, { cacheInput = it }, options = KeyboardOptions(keyboardType = KeyboardType.Number))
                                        cacheLimitError?.let { message ->
                                            Text(message, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error)
                                        }
                                        TvButton("应用容量", { cacheLimitMib?.let { mib ->
                                            cacheOperation { model.media.cache.setLimitConfirmed(mib) }
                                        } }, enabled = cacheLimitValid)
                                    }
                                }
                                cache.retention?.let { retention ->
                                    item(key = "rewind-retention", contentType = "rewind-retention") {
                                        TvSettingsGroup("播放中回退保护") {
                                            FlowRow(Modifier.focusGroup(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                                listOf(1, 2, 5, 10).forEach { minutes ->
                                                    CacheChoice("$minutes 分钟", !retention.rewindForever && retention.rewindMinutes == minutes) {
                                                        cacheOperation { model.media.cache.setRetentionConfirmed(rewindMinutes = minutes) }
                                                    }
                                                }
                                                CacheChoice("永久", retention.rewindForever) {
                                                    cacheOperation { model.media.cache.setRetentionConfirmed(rewindForever = true) }
                                                }
                                            }
                                            Text("默认保护最近 2 分钟。缓存满时只清理保护期外已看完的片段，未看或跳过的片段保留。永久保护不自动清理，空间不足时预缓冲会等待。",
                                                style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                            TvCacheMinutesRow("自定义回退时间", retention.rewindMinutes, 30, retention.rewindForever) { minutes ->
                                                cacheOperation { model.media.cache.setRetentionConfirmed(rewindMinutes = minutes) }
                                            }
                                        }
                                    }
                                    item(key = "exit-retention", contentType = "exit-retention") {
                                        TvSettingsGroup("退出后保留") {
                                            FlowRow(Modifier.focusGroup(), horizontalArrangement = Arrangement.spacedBy(4.dp),
                                                verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                                for (minutes in listOf(0, 30)) {
                                                    val selected = !retention.exitForever && retention.exitMinutes == minutes
                                                    CacheChoice(if (minutes == 0) "立即到期" else "30 分钟", selected) {
                                                        if (!selected) saveExit(minutes)
                                                    }
                                                }
                                                CacheChoice("永久", retention.exitForever) {
                                                    if (!retention.exitForever) saveExit(null)
                                                }
                                            }
                                            Text(if (retention.exitForever)
                                                "永久不按时间清理。缓存满时，仍会为正在播放的新视频腾出空间。"
                                            else "默认 30 分钟。从退出播放开始计时，重开后再次退出时重新计时。",
                                                style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                            TvCacheMinutesRow("自定义退出保留时间", retention.exitMinutes, 43200, retention.exitForever) { saveExit(it) }
                                            if (delayedBusy(savingExit)) TvLoadingLabel("正在保存退出保留时间", Modifier.fillMaxWidth(), inline = true)
                                            else exitError?.let { Text(it, style = MaterialTheme.typography.bodyMedium,
                                                color = MaterialTheme.colorScheme.error) }
                                        }
                                    }
                                }
                                item(key = "maintenance", contentType = "maintenance") {
                                    TvSettingsGroup("缓存维护") {
                                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                            TvButton("清理视频缓存", { clearConfirm = true }, enabled = !cache.clearing)
                                            if (cache.prefetchPaused) TvButton("恢复预缓冲", {
                                                cacheOperation { model.media.cache.resumePrefetch() }
                                            })
                                        }
                                        if (delayedBusy(cache.clearing)) TvLoadingLabel("正在清理视频缓存", Modifier.fillMaxWidth(), inline = true)
                                        else (cacheError ?: cache.feedback)?.let { message ->
                                            Text(message, style = MaterialTheme.typography.bodyMedium,
                                                color = if (cache.error != null) MaterialTheme.colorScheme.error else LocalTvSurfaces.current.secondaryText)
                                        }
                                    }
                                }
                            }
                            TvSettingsSection.REMOTE -> {
                                item(key = "connections", contentType = "connections") {
                                    Column(Modifier.preferencePanel().padding(6.dp)) {
                                        val inline = (if (compact) layout.contentWidth else layout.contentWidth - categoryWidth - gap) >=
                                            420.dp * density.fontScale.coerceAtLeast(1f)
                                        TvSettingsSection.entries.drop(4).forEach { destination ->
                                            TvOptionRow(destination.title, {
                                                replacePane(body)
                                                detail = destination
                                            },
                                                Modifier.focusRequester(links.getValue(destination)), icon = destination.icon,
                                                supporting = if (inline) null else destination.subtitle,
                                                value = if (inline) destination.subtitle else null,
                                                destination = true, dense = true)
                                        }
                                    }
                                }
                                item(key = "remote", contentType = "remote") {
                                    Column(Modifier.fillMaxWidth().preferencePanel().padding(6.dp)) {
                                        val status = if (controllers.isEmpty()) "尚未配对手机" else "已配对 ${controllers.size} 台手机"
                                        val error = host.error?.takeIf { it.isNotBlank() }
                                        // Keep pairing status within the focused row's scroll bounds.
                                        TvOptionRow("连接手机", model.remote::requestPairing,
                                            supporting = error ?: "手机遥控 · $status", value = if (error != null) status else null,
                                            icon = Art.drawable.fileway_ic_phone,
                                            destination = true, dense = true)
                                        controllers.forEach { controller ->
                                            key(controller.id) {
                                                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                                    Text(controller.name, Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
                                                    Spacer(Modifier.width(12.dp))
                                                    TvButton("解除配对", { model.remote.revokeController(controller.id) },
                                                        Modifier.semantics { contentDescription = "解除与${controller.name}的配对" })
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                            TvSettingsSection.DEVICE -> {
                                item(key = "device", contentType = "device") {
                                    Column(Modifier.fillMaxWidth().preferencePanel().padding(16.dp)) {
                                        var info by remember { mutableStateOf<String?>(null) }
                                        val context = LocalContext.current
                                        LaunchedEffect(interactive) { if (interactive) info = withContext(Dispatchers.IO) { tvDeviceInfo(context) } }
                                        val details = info
                                        if (details != null) {
                                            Text(details, style = MaterialTheme.typography.bodyMedium, color = LocalTvSurfaces.current.secondaryText)
                                        } else if (interactive) {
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
                                        Text(state.profile?.address.orEmpty(), style = MaterialTheme.typography.bodyLarge)
                                        TvSectionTitle("账号")
                                        Text(model.context?.api?.identity?.username.orEmpty(), style = MaterialTheme.typography.bodyLarge)
                                        TvOptionRow("退出登录", model::disconnect, icon = Art.drawable.fileway_ic_arrow_back)
                                        Text("栖卷 TV ${BuildConfig.VERSION_NAME}", style = MaterialTheme.typography.bodySmall,
                                            color = LocalTvSurfaces.current.secondaryText)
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

@Composable private fun TvSettingsHeader(section: TvSettingsSection) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(section.title, style = MaterialTheme.typography.titleLarge)
        if (section.subtitle.isNotEmpty()) Text(section.subtitle, style = MaterialTheme.typography.bodyMedium, color = LocalTvSurfaces.current.secondaryText)
    }
}

@Composable private fun TvSettingsGroup(title: String, content: @Composable ColumnScope.() -> Unit) {
    Column(
        Modifier.fillMaxWidth().preferencePanel().padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        TvSectionTitle(title)
        content()
    }
}

@Composable private fun TvSettingsChoices(title: String, choices: List<Pair<String, Boolean>>, onChoose: (String) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(title, style = MaterialTheme.typography.bodyLarge)
        FlowRow(Modifier.focusGroup(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            choices.forEach { (label, selected) -> CacheChoice(label, selected) { onChoose(label) } }
        }
    }
}

@Composable
private fun CacheChoice(label: String, checked: Boolean, choose: () -> Unit) {
    TvRibbonAction(choose, selected = checked, quiet = true) {
        Box(Modifier.size(18.dp), contentAlignment = Alignment.Center) {
            if (checked) Icon(painterResource(Art.drawable.fileway_ic_check), null, Modifier.fillMaxSize())
        }
        Spacer(Modifier.width(4.dp))
        Text(label, style = MaterialTheme.typography.labelLarge)
    }
}

@Composable private fun TvCacheMinutesRow(label: String, value: Int, maximum: Int, forever: Boolean = false, save: (Int) -> Unit) {
    var editing by rememberSaveable { mutableStateOf(false) }
    TvOptionRow(label, { editing = true }, value = if (forever) "永久" else "$value 分钟", destination = true)
    if (editing) TvCacheMinutesDialog(label, value, maximum, forever, onDismiss = { editing = false }) { minutes ->
        editing = false
        save(minutes)
    }
}

@Composable private fun TvCacheMinutesDialog(label: String, value: Int, maximum: Int, forever: Boolean, onDismiss: () -> Unit, save: (Int) -> Unit) {
    var input by remember { mutableStateOf(value.toString()) }
    val draft = input.toIntOrNull()?.takeIf { it in 0..maximum }
    val canSave = draft != null && (forever || draft != value)
    val decrease = remember { FocusRequester() }
    val confirm = remember { FocusRequester() }
    Dialog(onDismissRequest = onDismiss) {
        TvRemoteDialogKeys(onDismiss)
        Surface(shape = TvShape) {
            Column(Modifier.widthIn(max = 420.dp).fillMaxWidth().verticalScroll(rememberScrollState()).padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(label, style = MaterialTheme.typography.titleLarge)
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    TvButton("减小", { input = ((draft ?: value) - 1).coerceAtLeast(0).toString() },
                        Modifier.focusRequester(decrease).focusProperties { if (canSave) down = confirm })
                    Text(draft?.let { "$it 分钟" } ?: "—", Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge,
                        textAlign = androidx.compose.ui.text.style.TextAlign.Center)
                    TvButton("增大", { input = ((draft ?: value) + 1).coerceAtMost(maximum).toString() },
                        Modifier.focusProperties { if (canSave) down = confirm })
                }
                TvField("分钟（0–$maximum）", input, { input = it.filter(Char::isDigit) },
                    options = KeyboardOptions(keyboardType = KeyboardType.Number))
                if (draft == null) Text("请输入 0–$maximum 分钟", style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.error)
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End)) {
                    TvButton("取消", onDismiss)
                    TvButton("保存", { draft?.let(save) }, Modifier.focusRequester(confirm), enabled = canSave)
                }
            }
        }
        LaunchedEffect(Unit) { withFrameNanos {}; decrease.requestFocus() }
    }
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
