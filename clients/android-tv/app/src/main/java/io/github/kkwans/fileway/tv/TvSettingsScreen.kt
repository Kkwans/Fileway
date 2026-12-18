package io.github.kkwans.fileway.tv

import android.app.ActivityManager
import android.content.Context
import android.hardware.display.DisplayManager
import android.media.MediaCodecList
import android.os.Build
import android.view.Display
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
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
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.res.painterResource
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

@Composable
internal fun TvSettingsScreen(model: TvModel, onBack: () -> Unit) {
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
    var calibrating by rememberSaveable { mutableStateOf(false) }
    var detail by rememberSaveable { mutableStateOf<TvSettingsSection?>(null) }
    var inBody by remember { mutableStateOf(false) }
    var restore by remember { mutableStateOf<FocusRequester?>(null) }
    val calibration = remember { FocusRequester() }
    val links = remember { TvSettingsSection.entries.associateWith { FocusRequester() } }
    val preferenceState = rememberSaveableStateHolder()
    val current = detail ?: section
    LaunchedEffect(Unit) { model.media.cache.inspect() }
    if (calibrating) {
        ribbon.Hide()
        TvCalibration(state.safePercent, model::setSafePercent) {
            calibrating = false
            restore = calibration
        }
        return
    }
    fun closeDetail() {
        restore = links.getValue(current)
        detail = null
    }
    if (current == TvSettingsSection.UPDATES) {
        ribbon.Hide()
        BackHandler(interactive) { closeDetail() }
        TvUpdateScreen(model, ::closeDetail)
        return
    }
    fun returnToMenu() {
        if (detail != null) closeDetail() else navigation.getValue(section).requestFocus()
    }
    BackHandler(interactive && ribbon.bodyActive) {
        if (detail != null || inBody) returnToMenu() else onBack()
    }
    LaunchedEffect(ribbon.enterRevision, ribbon.bodyActive, detail, interactive) {
        if (!interactive || !ribbon.bodyActive) return@LaunchedEffect
        withFrameNanos {}
        if (inBody && restore == null && detail == null) return@LaunchedEffect
        val target = restore ?: if (detail != null) body else navigation.getValue(section)
        target.requestFocus()
        restore = null
    }
    val density = LocalDensity.current
    val categoryWidth = (layout.contentWidth * .24f).coerceIn(184.dp, 224.dp)
    val gap = if (layout.contentWidth < 720.dp) 16.dp else 24.dp
    Row(
        Modifier.fillMaxSize().padding(layout.horizontal, layout.contentTop, layout.horizontal, layout.vertical)
            .wrapContentWidth().widthIn(max = categoryWidth + gap + 720.dp).fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(gap),
    ) {
        Column(Modifier.width(categoryWidth)) {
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
                            scope.launch { withFrameNanos {}; body.requestFocus() }
                        }, Modifier.fillMaxWidth()
                            .focusRequester(navigation.getValue(category))
                            .onFocusChanged {
                                if (it.isFocused) {
                                    section = category
                                    detail = null
                                }
                            }.focusProperties {
                                if (category == TvSettingsSection.INTERFACE) up = ribbon.up
                                right = body
                            }, selected = section == category, quiet = true) {
                            Icon(painterResource(category.icon), null, Modifier.size(TvOptionIconSize))
                            Spacer(Modifier.width(8.dp))
                            Text(category.title, Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
                            if (section == category) Box(Modifier.size(6.dp).background(LocalContentColor.current, CircleShape))
                        }
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(TvRoute.MUSIC to "音乐", TvRoute.DOWNLOADS to "下载").forEach { (route, label) ->
                        TvRibbonAction({ model.openTab(route) }, Modifier.weight(1f).preferencePill(), quiet = true) {
                            Icon(painterResource(if (route == TvRoute.MUSIC) Art.drawable.fileway_ic_music else
                                Art.drawable.fileway_ic_download), null, Modifier.size(20.dp))
                            Spacer(Modifier.width(6.dp))
                            Text(label, style = MaterialTheme.typography.labelMedium)
                        }
                    }
                }
            }
        }
        key(current) {
            val panel = Modifier.weight(1f).fillMaxHeight()
                .onFocusChanged { inBody = it.hasFocus }
                .focusProperties { left = navigation.getValue(section) }.focusGroup()
            if (current in listOf(TvSettingsSection.INTERFACE, TvSettingsSection.MOTION, TvSettingsSection.PLAYBACK)) {
                preferenceState.SaveableStateProvider(current.name) {
                    TvPreferencesPanel(panel, model, state, current, body, calibration, { calibrating = true },
                        ::returnToMenu, bytesPerSecond = cache.bytesPerSecond)
                }
            } else {
                val list = rememberLazyListState()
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
                        if (detail != null) {
                            TvButton("返回", ::closeDetail)
                            Spacer(Modifier.width(12.dp))
                        }
                        TvSettingsHeader(current)
                    }
                    LazyColumn(
                        Modifier.fillMaxWidth().weight(1f).focusRequester(body).then(reading),
                        state = list,
                        verticalArrangement = Arrangement.spacedBy(16.dp),
                        contentPadding = PaddingValues(bottom = 32.dp),
                    ) {
                        when (current) {
                            TvSettingsSection.CACHE -> {
                                item(key = "capacity") {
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
                                        cache.retention?.let { retention ->
                                            TvSectionTitle("保留时间")
                                            TvCacheMinutesRow("回退窗口", retention.rewindMinutes, 30) { minutes ->
                                                cacheOperation { model.media.cache.setRetentionConfirmed(rewindMinutes = minutes) }
                                            }
                                            TvCacheMinutesRow("退出后保留", retention.exitMinutes, 1440) { minutes ->
                                                cacheOperation { model.media.cache.setRetentionConfirmed(exitMinutes = minutes) }
                                            }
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
                                item(key = "maintenance") {
                                    TvSettingsGroup("缓存维护") {
                                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                            TvButton("清理视频缓存", { clearConfirm = true }, enabled = !cache.clearing)
                                            if (cache.prefetchPaused) TvButton("恢复预缓冲", {
                                                cacheOperation { model.media.cache.resumePrefetch() }
                                            })
                                        }
                                        (cacheError ?: cache.feedback)?.let { message ->
                                            Text(message, style = MaterialTheme.typography.bodyMedium,
                                                color = if (cache.error != null) MaterialTheme.colorScheme.error else LocalTvSurfaces.current.secondaryText)
                                        }
                                    }
                                }
                            }
                            TvSettingsSection.REMOTE -> {
                                item(key = "connections") {
                                    Column(Modifier.preferencePanel().padding(8.dp)) {
                                        TvSettingsSection.entries.drop(4).forEach { destination ->
                                            TvOptionRow(destination.title, { detail = destination },
                                                Modifier.focusRequester(links.getValue(destination)), icon = destination.icon,
                                                destination = true, dense = true)
                                        }
                                    }
                                }
                                item(key = "remote") {
                                    TvSettingsGroup("手机遥控") {
                                        TvOptionRow("连接手机", model.remote::requestPairing, supporting = host.error,
                                            icon = Art.drawable.fileway_ic_phone, destination = true)
                                        if (controllers.isEmpty()) Text("尚未配对手机", style = MaterialTheme.typography.bodyMedium,
                                            color = LocalTvSurfaces.current.secondaryText)
                                        controllers.forEach { controller ->
                                            TvOptionRow("解除配对", { model.remote.revokeController(controller.id) }, supporting = controller.name)
                                        }
                                    }
                                }
                            }
                            TvSettingsSection.DEVICE -> {
                                item(key = "device") {
                                    TvSettingsGroup("设备信息") {
                                        var info by remember { mutableStateOf<String?>(null) }
                                        val context = LocalContext.current
                                        LaunchedEffect(interactive) { if (interactive) info = withContext(Dispatchers.IO) { tvDeviceInfo(context) } }
                                        val details = info
                                        if (details != null) {
                                            Text(details, style = MaterialTheme.typography.bodyMedium, color = LocalTvSurfaces.current.secondaryText)
                                        } else if (interactive && delayedBusy(true)) TvLoadingLabel("正在读取设备信息")
                                    }
                                }
                            }
                            TvSettingsSection.ACCOUNT -> {
                                item(key = "account") {
                                    TvSettingsGroup("登录信息") {
                                        Text(state.profile?.address.orEmpty(), style = MaterialTheme.typography.bodyLarge)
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
        FlowRow(Modifier.focusGroup(), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            choices.forEach { (label, selected) -> TvButton(label, { onChoose(label) }, selected = selected) }
        }
    }
}

@Composable private fun TvCacheMinutesRow(label: String, value: Int, maximum: Int, save: (Int) -> Unit) {
    var editing by rememberSaveable { mutableStateOf(false) }
    TvOptionRow(label, { editing = true }, value = "$value 分钟", destination = true)
    if (editing) TvCacheMinutesDialog(label, value, maximum, onDismiss = { editing = false }) { minutes ->
        editing = false
        save(minutes)
    }
}

@Composable private fun TvCacheMinutesDialog(label: String, value: Int, maximum: Int, onDismiss: () -> Unit, save: (Int) -> Unit) {
    var input by remember { mutableStateOf(value.toString()) }
    val draft = input.toIntOrNull()?.takeIf { it in 0..maximum }
    val decrease = remember { FocusRequester() }
    val confirm = remember { FocusRequester() }
    Dialog(onDismissRequest = onDismiss) {
        TvRemoteDialogKeys(onDismiss)
        Surface(shape = TvShape) {
            Column(Modifier.widthIn(max = 420.dp).fillMaxWidth().padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(label, style = MaterialTheme.typography.titleLarge)
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    TvButton("减小", { input = ((draft ?: value) - 1).coerceAtLeast(0).toString() },
                        Modifier.focusRequester(decrease).focusProperties { if (draft != null && draft != value) down = confirm })
                    Text(draft?.let { "$it 分钟" } ?: "—", Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge,
                        textAlign = androidx.compose.ui.text.style.TextAlign.Center)
                    TvButton("增大", { input = ((draft ?: value) + 1).coerceAtMost(maximum).toString() },
                        Modifier.focusProperties { if (draft != null && draft != value) down = confirm })
                }
                TvField("分钟（0–$maximum）", input, { input = it.filter(Char::isDigit).take(4) },
                    options = KeyboardOptions(keyboardType = KeyboardType.Number))
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End)) {
                    TvButton("取消", onDismiss)
                    TvButton("保存", { draft?.let(save) }, Modifier.focusRequester(confirm), enabled = draft != null && draft != value)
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
