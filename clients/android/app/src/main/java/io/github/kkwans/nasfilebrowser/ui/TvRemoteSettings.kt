package io.github.kkwans.nasfilebrowser.ui

import io.github.kkwans.nasfilebrowser.app.tvOperationFeedback
import io.github.kkwans.nasfilebrowser.ui.adaptive.FilewayBackHandler as BackHandler

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import io.github.kkwans.fileway.design.R as Art
import io.github.kkwans.fileway.remote.RemoteSnapshot
import io.github.kkwans.nasfilebrowser.R
import io.github.kkwans.nasfilebrowser.app.ClientModel
import io.github.kkwans.nasfilebrowser.app.TvControlModel
import io.github.kkwans.nasfilebrowser.data.VideoDecodePolicy
import kotlinx.coroutines.launch
import org.json.JSONObject
import kotlin.math.roundToInt

private enum class TvSettingsSectionId(val title: String) {
    INTERFACE("界面与显示"),
    MOTION("动效与焦点"),
    PLAYBACK("播放与遥控"),
    CACHE("视频缓存"),
    DEVICE("设备与更新"),
    ACCOUNT("账号与连接"),
}

@Composable
internal fun TvRemoteSettings(
    model: TvControlModel,
    phone: ClientModel,
    snapshot: RemoteSnapshot,
    busy: Boolean,
    tvName: String,
) {
    key(snapshot.connectionId, snapshot.sessionEpoch) {
        TvSettingsContent(model, phone, snapshot, busy, tvName)
    }
}

@Composable
private fun TvSettingsContent(
    model: TvControlModel,
    phone: ClientModel,
    snapshot: RemoteSnapshot,
    busy: Boolean,
    tvName: String,
) {
    var activeSectionName by rememberSaveable { mutableStateOf<String?>(null) }
    val activeSection = activeSectionName?.let { name ->
        TvSettingsSectionId.entries.firstOrNull { it.name == name }
    }
    BackHandler(activeSection != null) { activeSectionName = null }

    AnimatedContent(
        targetState = activeSection,
        transitionSpec = {
            if (targetState != null && initialState == null) {
                (slideInHorizontally(tween(220)) { it / 4 } + fadeIn(tween(180))) togetherWith
                    (slideOutHorizontally(tween(180)) { -it / 6 } + fadeOut(tween(140)))
            } else {
                (slideInHorizontally(tween(200)) { -it / 6 } + fadeIn(tween(160))) togetherWith
                    (slideOutHorizontally(tween(200)) { it / 4 } + fadeOut(tween(140)))
            }
        },
        label = "tv-remote-settings-nav",
    ) { section ->
        if (section == null) {
            Column(
                Modifier.fillMaxSize().verticalScroll(rememberScrollState())
                    .padding(horizontal = TvRemoteStyle.pageInset, vertical = TvRemoteStyle.gap),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Column(
                    Modifier.widthIn(max = TvRemoteStyle.panelWidth).fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(20.dp),
                ) {
                    TvRemoteLocalSettings(model)
                    SettingsGroup("电视 · $tvName") {
                        TvSettingsIndex(snapshot, tvName) { activeSectionName = it.name }
                    }
                }
            }
        } else {
            TvSettingsDetailPage(
                section = section,
                model = model,
                phone = phone,
                snapshot = snapshot,
                busy = busy,
                tvName = tvName,
                onBack = { activeSectionName = null },
            )
        }
    }
}

@Composable
private fun TvSettingsIndex(
    snapshot: RemoteSnapshot,
    tvName: String,
    onOpen: (TvSettingsSectionId) -> Unit,
) {
    val preferences = snapshot.content.optJSONObject("preferences") ?: JSONObject()
    val hud = TvRemoteHudPreferences.from(preferences)
    val cache = snapshot.content.optJSONObject("cache")
    val updates = snapshot.content.optJSONObject("updates")
    val hasInterface = listOf("dark", "themeMode", "focusAccent", "gridColumns", "photoColumns", "safePercent", "fontPercent", "hideHashFolders", "castAvatarCircle", "fileGridTitleCenter", "homeMediaSource", "libraryMediaSource").any(preferences::has)
    val hasMotion = listOf("motionMode", "speedPercent", "focusPercent", "fadeBackground", "rotateHome", "transparency", "overlayStyle", "buttonStyle", "overlayOpacityPercent", "overlayBlurDp", "backdropScrimMode", "backdropBlurMode").any(preferences::has)
    val hasPlayback = hud.modern || hud.clockAlways != null || hud.speedAlways != null ||
        listOf("seekStepSeconds", "detailsHoldMillis", "controlsTimeoutSeconds", "pauseInfoMode", "decoder").any(preferences::has)
    val hasCache = cache != null && cache.length() > 0
    val hasDevice = snapshot.capabilities.optInt("settingsControl") > 0

    val entries = buildList {
        if (hasInterface) add(Triple(TvSettingsSectionId.INTERFACE, R.drawable.ic_visibility, null))
        if (hasMotion) add(Triple(TvSettingsSectionId.MOTION, R.drawable.ic_refresh, null))
        if (hasPlayback) add(Triple(TvSettingsSectionId.PLAYBACK, Art.drawable.fileway_ic_monitor, null))
        if (hasCache) {
            val summary = "已用 ${readableSize(cache!!.optLong("usedBytes"))} / ${readableSize(cache.optLong("limitBytes"))}"
            add(Triple(TvSettingsSectionId.CACHE, R.drawable.ic_storage, summary))
        }
        if (hasDevice) {
            val summary = updates?.optString("message")?.takeUnless { it.isBlank() || it == "null" }
            add(Triple(TvSettingsSectionId.DEVICE, R.drawable.ic_settings, summary))
        }
        val userSummary = snapshot.content.optJSONObject("session")?.optString("username")
            ?.takeUnless { it.isBlank() || it == "null" }?.let { "已登录 · $it" }
        add(Triple(TvSettingsSectionId.ACCOUNT, R.drawable.ic_phone, userSummary))
    }

    entries.forEachIndexed { index, (id, icon, summary) ->
        TvSettingsAction(id.title, summary, icon, menu = true) { onOpen(id) }
        if (index < entries.lastIndex) {
            TvSettingDivider(Modifier.padding(start = 48.dp, end = 16.dp))
        }
    }
}

@Composable
private fun TvSettingsDetailPage(
    section: TvSettingsSectionId,
    model: TvControlModel,
    phone: ClientModel,
    snapshot: RemoteSnapshot,
    busy: Boolean,
    tvName: String,
    onBack: () -> Unit,
) {
    val preferences = snapshot.content.optJSONObject("preferences") ?: JSONObject()
    val hud = TvRemoteHudPreferences.from(preferences)
    val cache = snapshot.content.optJSONObject("cache")
    val updates = snapshot.content.optJSONObject("updates")
    val supportsReset = snapshot.capabilities.optInt("preferenceReset") > 0
    val resetSectionKey = when (section) {
        TvSettingsSectionId.INTERFACE -> "INTERFACE"
        TvSettingsSectionId.MOTION -> "MOTION"
        TvSettingsSectionId.PLAYBACK -> "PLAYBACK"
        else -> null
    }
    var confirmReset by remember { mutableStateOf(false) }
    val errors = remember { mutableStateMapOf<String, String>() }
    val scope = rememberCoroutineScope()
    var loadingDeviceInfo by remember { mutableStateOf(false) }
    var deviceInfo by remember { mutableStateOf<String?>(null) }
    var editingUpdateDirectory by rememberSaveable { mutableStateOf(false) }
    var updateDirectoryError by remember { mutableStateOf<String?>(null) }

    fun send(operation: String, payload: JSONObject = JSONObject()) = model.work {
        val key = payload.optString("section", operation)
        errors.remove(key)
        try {
            model.remoteRequest(snapshot, operation, payload)
        } catch (failure: Exception) {
            errors[key] = tvOperationFeedback(failure, "电视未能完成操作，请重试")
        }
    }

    @Composable fun toggle(key: String, label: String, fallback: Boolean = false) {
        if (!preferences.has(key)) return
        val (checked, change, error) = rememberTvSetting(model, snapshot, key, preferences.optBoolean(key, fallback))
        TvSettingSwitch(label, checked, !busy, change = change)
        TvSettingError(error)
    }

    @Composable fun slider(
        key: String,
        label: String,
        range: IntRange,
        unit: String = "",
        step: Int = 1,
        format: (Int) -> String = { "$it$unit" },
    ) {
        if (!preferences.has(key)) return
        val (value, change, error) = rememberTvSetting(model, snapshot, key, preferences.optInt(key))
        TvSettingSlider(label, value / step, range, !busy, { format(it * step) }) { change(it * step) }
        TvSettingError(error)
    }

    @Composable fun choices(
        key: String,
        label: String,
        options: List<Pair<String, String>>,
        inlineSegmented: Boolean = false,
    ) {
        if (!preferences.has(key)) return
        val (value, change, error) = rememberTvSetting(model, snapshot, key, preferences.optString(key))
        TvRemoteChoices(label, value, options, busy, inlineSegmented = inlineSegmented, change = change)
        TvSettingError(error)
    }

    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState())
            .padding(horizontal = TvRemoteStyle.pageInset, vertical = TvRemoteStyle.gap),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Column(
            Modifier.widthIn(max = TvRemoteStyle.panelWidth).fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            // In-page navigation header — no modal sheet chrome!
            Row(
                Modifier.fillMaxWidth().heightIn(min = 44.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                FilewayIconButton(onBack) {
                    FilewayIcon(R.drawable.ic_arrow_back, "返回设置列表", Modifier.size(22.dp))
                }
                Text(
                    section.title,
                    style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
                    color = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.weight(1f),
                )
                if (supportsReset && resetSectionKey != null) {
                    FilewayTextButton(onClick = { confirmReset = true }, enabled = !busy) {
                        Text("恢复默认")
                    }
                }
            }

            when (section) {
                TvSettingsSectionId.INTERFACE -> {
                    TvSettingError(errors["INTERFACE"])
                    SettingsGroup("外观与布局") {
                        Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            if (preferences.has("themeMode")) {
                                choices(
                                    "themeMode",
                                    "外观主题",
                                    listOf("dark" to "深色", "light" to "浅色", "system" to "跟随系统"),
                                    inlineSegmented = true,
                                )
                            } else {
                                toggle("dark", "深色外观")
                            }
                            if (preferences.has("focusAccent")) {
                                choices(
                                    "focusAccent",
                                    "焦点高亮色",
                                    listOf(
                                        "mint" to "霜青",
                                        "moon" to "月白",
                                        "mist" to "雾蓝",
                                        "jade" to "松翠",
                                        "wisteria" to "暮紫",
                                    ),
                                )
                            }
                            if (preferences.has("castAvatarCircle")) {
                                val (circle, change, error) = rememberTvSetting(model, snapshot, "castAvatarCircle", preferences.optBoolean("castAvatarCircle", false))
                                TvInlineSegmentedChoices(
                                    label = "演职人员头像",
                                    value = circle,
                                    options = listOf(false to "圆角矩形", true to "圆形"),
                                    enabled = !busy,
                                    change = change,
                                )
                                TvSettingError(error)
                            }
                            slider("fontPercent", "界面字号", 18..23, "%", 5)
                            slider("safePercent", "安全边距", 0..8, "%")
                            slider("gridColumns", "文件列数", 2..6, " 列")
                            if (preferences.has("photoColumns")) {
                                slider("photoColumns", "图片列数", 2..6, " 列")
                            }
                            if (preferences.has("fileGridTitleCenter")) {
                                toggle("fileGridTitleCenter", "网格名称居中", true)
                            }
                            if (preferences.has("libraryColumns")) {
                                val (rawLib, saveLib, libErr) = rememberTvSetting(model, snapshot, "libraryColumns", preferences.optInt("libraryColumns", 0))
                                val uiLib = if (rawLib == 0) 3 else rawLib
                                TvSettingSlider("片库海报列数", uiLib, 3..8, !busy, { if (it == 3) "自动" else "$it 列" }) {
                                    saveLib(if (it == 3) 0 else it)
                                }
                                TvSettingError(libErr)
                            }
                            if (preferences.has("homeColumns")) {
                                val (rawHome, saveHome, homeErr) = rememberTvSetting(model, snapshot, "homeColumns", preferences.optInt("homeColumns", 0))
                                val uiHome = if (rawHome == 0) 4 else rawHome
                                TvSettingSlider("首页海报列数", uiHome, 4..9, !busy, { if (it == 4) "自动" else "$it 列" }) {
                                    saveHome(if (it == 4) 0 else it)
                                }
                                TvSettingError(homeErr)
                            }
                            if (preferences.has("homeMediaSource")) {
                                choices(
                                    "homeMediaSource",
                                    "首页数据源",
                                    listOf("fileway" to "栖卷影视", "ugreen" to "绿联影视"),
                                    inlineSegmented = true,
                                )
                            }
                            if (preferences.has("libraryMediaSource")) {
                                choices(
                                    "libraryMediaSource",
                                    "默认片库",
                                    listOf("fileway" to "栖卷影视", "ugreen" to "绿联影视"),
                                    inlineSegmented = true,
                                )
                            }
                            toggle("hideHashFolders", "隐藏以 # 开头的文件夹", true)
                        }
                    }
                }

                TvSettingsSectionId.MOTION -> {
                    TvSettingError(errors["MOTION"])
                    SettingsGroup("动效与焦点") {
                        Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            choices(
                                "motionMode",
                                "动效模式",
                                listOf("auto" to "跟随系统", "full" to "完整动效", "smooth" to "流畅优先", "reduced" to "减少动效"),
                            )
                            slider("speedPercent", "动效速度", 6..16, "%", 10)
                            slider("focusPercent", "焦点放大", 100..105, "%")
                            toggle("fadeBackground", "背景淡入淡出", true)
                            toggle("rotateHome", "首页自动轮播", true)
                            slider("homeRotateSeconds", "自动轮播间隔", 1..6, " 秒", 5)
                            if (preferences.has("overlayStyle")) {
                                choices(
                                    "overlayStyle",
                                    "弹窗浮层材质",
                                    listOf(
                                        "solid" to "深邃不透明",
                                        "translucent" to "轻盈透光",
                                        "frosted" to "高级质感",
                                        "custom" to "自定义",
                                    ),
                                )
                                val currentStyle = preferences.optString("overlayStyle", "solid")
                                if (currentStyle == "custom") {
                                    slider("overlayOpacityPercent", "表面不透明度", 11..20, "%", 5)
                                }
                            }
                            if (preferences.has("buttonStyle")) {
                                choices(
                                    "buttonStyle",
                                    "按钮样式",
                                    listOf(
                                        "soft" to "轻雅通透",
                                        "solid" to "深邃质感",
                                        "minimal" to "极简轻盈",
                                    ),
                                )
                            } else {
                                toggle("transparency", "面板透明效果", true)
                            }
                            if (preferences.has("backdropScrimMode")) {
                                choices(
                                    "backdropScrimMode",
                                    "弹窗背景遮罩",
                                    listOf("off" to "关闭", "soft" to "柔和", "deep" to "深邃"),
                                    inlineSegmented = true,
                                )
                            }
                            if (preferences.has("backdropBlurMode")) {
                                choices(
                                    "backdropBlurMode",
                                    "弹窗背景模糊",
                                    listOf("off" to "关闭", "light" to "轻柔", "medium" to "标准", "strong" to "浓厚"),
                                )
                            }
                        }
                    }
                }

                TvSettingsSectionId.PLAYBACK -> {
                    TvSettingError(errors["PLAYBACK"])
                    SettingsGroup("遥控与交互") {
                        Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            slider("seekStepSeconds", "快进 / 后退", 3..30, " 秒")
                            TvSettingDivider()
                            slider("detailsHoldMillis", "查看详情长按", 2..8, step = 250) { "${it / 1000.0} 秒" }
                            TvSettingDivider()
                            slider("controlsTimeoutSeconds", "控件自动隐藏", 2..30, " 秒")
                            if (preferences.has("pauseInfoMode")) {
                                TvSettingDivider()
                                choices(
                                    "pauseInfoMode",
                                    "暂停时显示",
                                    listOf("FULL" to "完整资料", "COMPACT" to "简要信息", "ICON_ONLY" to "仅图标"),
                                    inlineSegmented = true,
                                )
                            }
                            if (preferences.has("autoPlayNext")) {
                                TvSettingDivider()
                                toggle("autoPlayNext", "播完后自动连播下一集/下一条", false)
                            }
                        }
                    }
                    if (preferences.has("decoder")) {
                        SettingsGroup("画面与解码") {
                            Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp)) {
                                choices("decoder", "视频解码器", VideoDecodePolicy.entries.map { it.name to it.label })
                            }
                        }
                    }
                    if (hud.modern || hud.clockAlways != null || hud.speedAlways != null) {
                        SettingsGroup("播放信息与预览") {
                            Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                if (hud.clockAlways != null) toggle("clockAlways", "常驻北京时间")
                                if (hud.speedAlways != null) toggle("speedAlways", "常驻缓冲速度")
                                if (hud.modern) TvRemoteHudSettings(model, snapshot, hud, busy)
                            }
                        }
                    }
                }

                TvSettingsSectionId.CACHE -> {
                    if (cache != null) {
                        SettingsGroup("视频缓存") {
                            Column(Modifier.fillMaxWidth().padding(16.dp)) {
                                TvRemoteCacheSettings(model, snapshot, cache, tvName)
                            }
                        }
                    }
                }

                TvSettingsSectionId.DEVICE -> {
                    SettingsGroup("设备与更新") {
                        Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp)) {
                            TvSettingsAction(
                                "设备信息",
                                if (loadingDeviceInfo) "正在读取…" else "查看 TV 的系统、解码和显示能力",
                                R.drawable.ic_info,
                                enabled = !loadingDeviceInfo,
                            ) {
                                loadingDeviceInfo = true
                                scope.launch {
                                    try { deviceInfo = model.remoteRequest(snapshot, "settings.deviceInfo", JSONObject()).getString("details") }
                                    catch (failure: Exception) { deviceInfo = tvOperationFeedback(failure, "暂时无法读取设备信息") }
                                    finally { loadingDeviceInfo = false }
                                }
                            }
                            val updateDirectory = updates?.optString("directory")
                                ?.takeUnless { it == "null" || it.isBlank() }
                            val phase = updates?.optString("phase")
                            val busyUpdate = phase in setOf("CHECKING", "PREPARING", "DOWNLOADING", "VERIFYING")
                            if (updateDirectory != null) {
                                TvSettingDivider()
                                TvSettingsAction("安装包保存目录", updateDirectory, R.drawable.ic_folder, enabled = !busyUpdate) {
                                    updateDirectoryError = null
                                    editingUpdateDirectory = true
                                }
                            }
                            val message = updates?.optString("message")?.takeUnless { it == "null" || it.isBlank() }
                            TvSettingDivider()
                            TvSettingsAction(
                                "检查 TV 更新",
                                message ?: "下载完成后在 TV 上确认安装",
                                R.drawable.ic_download,
                                enabled = !busyUpdate,
                                navigation = false,
                            ) { send("settings.updates", JSONObject().put("action", "check")) }
                            TvSettingError(errors["settings.updates"])
                            if (phase == "DOWNLOADING" || phase == "PREPARING" || phase == "VERIFYING") {
                                TvSettingDivider()
                                TvSettingsAction("取消 TV 更新下载", readableSize(updates?.optLong("received") ?: 0), R.drawable.ic_close, navigation = false) {
                                    send("settings.updates", JSONObject().put("action", "cancel"))
                                }
                            }
                            if (phase == "AVAILABLE") updates?.optJSONArray("offers")?.let { offers ->
                                repeat(offers.length()) { index ->
                                    val offer = offers.getJSONObject(index)
                                    TvSettingDivider()
                                    TvSettingsAction("下载 TV " + offer.optString("version"), "在 TV 上确认安装", R.drawable.ic_download, navigation = false) {
                                        send("settings.updates", JSONObject().put("action", "download").put("id", offer.getString("id")))
                                    }
                                }
                            }
                        }
                    }
                }

                TvSettingsSectionId.ACCOUNT -> {
                    val source = phone.tvAuthorizationContext()
                    SettingsGroup("账号与连接") {
                        Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp)) {
                            snapshot.content.optJSONObject("session")?.optString("username")
                                ?.takeUnless { it.isBlank() || it == "null" }?.let { username ->
                                    Text(
                                        "TV 当前登录 · $username",
                                        style = MaterialTheme.typography.bodyMedium,
                                        modifier = Modifier.padding(vertical = 8.dp),
                                    )
                                    TvSettingDivider()
                                }
                            TvSettingsAction(
                                "将手机当前账号用于 TV",
                                if (busy) "正在授权…" else "在 TV 上独立登录",
                                R.drawable.ic_person,
                                enabled = !busy && source != null,
                                navigation = false,
                            ) { model.authorize(phone, source) }
                            TvSettingDivider()
                            TvSettingsAction("连接另一部手机", "在 TV 上打开连接入口", R.drawable.ic_phone, navigation = false) {
                                send("device.enablePairing")
                            }
                            TvSettingError(errors["device.enablePairing"])
                        }
                    }
                }
            }
        }
    }

    if (confirmReset && resetSectionKey != null) {
        val resetMessage = if (resetSectionKey == "PLAYBACK") {
            "将重置 TV 的遥控操作、播放控件、解码器和播放信息。"
        } else {
            "将重置 TV 上本组的全部设置，其他分组保持不变。"
        }
        FilewayAlertDialog(
            shape = TvRemoteStyle.shape,
            onDismissRequest = { confirmReset = false },
            title = { Text("恢复「${section.title}」默认设置？") },
            text = { Text(resetMessage) },
            dismissButton = { FilewayTextButton(onClick = { confirmReset = false }) { Text("取消") } },
            confirmButton = {
                FilewayTextButton(enabled = !busy, onClick = {
                    confirmReset = false
                    send("app.resetPreferences", JSONObject().put("section", resetSectionKey))
                }) { Text("恢复默认") }
            },
        )
    }

    deviceInfo?.let { details ->
        FilewayAlertDialog(
            shape = TvRemoteStyle.shape,
            onDismissRequest = { deviceInfo = null },
            title = { Text("设备信息") },
            text = { Text(details, Modifier.heightIn(max = 360.dp).verticalScroll(rememberScrollState()), style = MaterialTheme.typography.bodySmall) },
            confirmButton = { FilewayTextButton(onClick = { deviceInfo = null }) { Text("关闭") } },
        )
    }

    if (editingUpdateDirectory) {
        val currentDirectory = updates?.optString("directory").orEmpty().takeUnless { it == "null" }.orEmpty()
        var draftDirectory by rememberSaveable { mutableStateOf(currentDirectory) }
        var savingDirectory by remember { mutableStateOf(false) }
        val updating = updates?.optString("phase") in setOf("CHECKING", "PREPARING", "DOWNLOADING", "VERIFYING")
        val trimmed = draftDirectory.trim()
        FilewayAlertDialog(
            shape = TvRemoteStyle.shape,
            onDismissRequest = { if (!savingDirectory) editingUpdateDirectory = false },
            title = { Text("安装包保存目录") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    TvSettingField(
                        "TV 本地路径",
                        draftDirectory,
                        { draftDirectory = it; updateDirectoryError = null },
                        enabled = !savingDirectory && !updating,
                        valid = trimmed.isNotEmpty(),
                        numeric = false,
                    ) {
                        if (savingDirectory || updating || trimmed.isEmpty()) return@TvSettingField
                        if (trimmed == currentDirectory) { editingUpdateDirectory = false; return@TvSettingField }
                        savingDirectory = true
                        scope.launch {
                            try {
                                model.remoteRequest(snapshot, "settings.updates", JSONObject().put("action", "setDirectory").put("path", trimmed))
                                editingUpdateDirectory = false
                            } catch (failure: Exception) {
                                updateDirectoryError = tvOperationFeedback(failure, "目录无效或当前无法修改")
                            } finally {
                                savingDirectory = false
                            }
                        }
                    }
                    if (savingDirectory) LinearProgressIndicator(Modifier.fillMaxWidth())
                    val err = when {
                        updating -> "更新结束后可修改目录"
                        trimmed.isEmpty() -> "请输入 TV 本地路径"
                        else -> updateDirectoryError
                    }
                    err?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error) }
                }
            },
            dismissButton = {
                FilewayTextButton(enabled = !savingDirectory, onClick = { editingUpdateDirectory = false }) { Text("取消") }
            },
            confirmButton = {
                FilewayTextButton(
                    enabled = !savingDirectory && !updating && trimmed.isNotEmpty(),
                    onClick = {
                        if (trimmed == currentDirectory) { editingUpdateDirectory = false; return@FilewayTextButton }
                        savingDirectory = true
                        scope.launch {
                            try {
                                model.remoteRequest(snapshot, "settings.updates", JSONObject().put("action", "setDirectory").put("path", trimmed))
                                editingUpdateDirectory = false
                            } catch (failure: Exception) {
                                updateDirectoryError = tvOperationFeedback(failure, "目录无效或当前无法修改")
                            } finally {
                                savingDirectory = false
                            }
                        }
                    },
                ) { Text("保存") }
            },
        )
    }
}

@Composable
private fun TvSettingsAction(
    title: String,
    subtitle: String?,
    icon: Int,
    enabled: Boolean = true,
    navigation: Boolean = true,
    menu: Boolean = false,
    action: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val detail = if (enabled) colors.onSurfaceVariant else colors.outline
    Row(
        Modifier.fillMaxWidth().clip(TvRemoteStyle.shape)
            .clickable(enabled = enabled, role = Role.Button, onClick = action)
            .heightIn(min = 56.dp).padding(horizontal = if (menu) 16.dp else 0.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        FilewayIcon(icon, null, Modifier.size(20.dp), tint = if (menu) colors.primary else detail)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(title, style = MaterialTheme.typography.bodyMedium, color = if (enabled) colors.onSurface else detail)
            if (subtitle != null) Text(
                subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = detail,
                maxLines = if (navigation) 2 else Int.MAX_VALUE,
                overflow = TextOverflow.Ellipsis,
            )
        }
        if (navigation) FilewayIcon(R.drawable.ic_arrow_forward, null, Modifier.size(18.dp), tint = detail)
    }
}

@Composable
internal fun TvSettingSwitch(label: String, value: Boolean, enabled: Boolean, icon: Int? = null, change: (Boolean) -> Unit) {
    Row(
        Modifier.fillMaxWidth().clip(TvRemoteStyle.shape)
            .toggleable(value, enabled = enabled, role = Role.Switch, onValueChange = change)
            .heightIn(min = if (icon != null) 56.dp else 48.dp)
            .padding(horizontal = if (icon != null) 16.dp else 0.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        if (icon != null) FilewayIcon(icon, null, Modifier.size(20.dp), tint = MaterialTheme.colorScheme.primary)
        Text(label, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
        Switch(
            value,
            onCheckedChange = null,
            enabled = enabled,
            colors = SwitchDefaults.colors(
                uncheckedBorderColor = MaterialTheme.colorScheme.outlineVariant,
                uncheckedTrackColor = MaterialTheme.colorScheme.surfaceContainerHigh,
            ),
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun TvSettingSlider(
    label: String,
    value: Int,
    range: IntRange,
    enabled: Boolean,
    format: (Int) -> String,
    change: (Int) -> Unit,
) {
    val shown = value.coerceIn(range)
    val display = format(shown)
    Column {
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(label, Modifier.weight(1f).alignByBaseline(), style = MaterialTheme.typography.bodyMedium)
            Text(
                display,
                Modifier.alignByBaseline(),
                style = MaterialTheme.typography.titleSmall.copy(fontFeatureSettings = "tnum"),
                color = MaterialTheme.colorScheme.primary,
            )
        }
        val colors = MaterialTheme.colorScheme
        val accent = if (enabled) colors.primary else colors.outline
        val span = range.last - range.first
        val interval = when {
            span <= 5 -> 1
            span <= 10 -> 2
            else -> 10
        }
        Slider(
            shown.toFloat(),
            onValueChange = { change(it.roundToInt()) },
            enabled = enabled,
            modifier = Modifier.fillMaxWidth().height(48.dp).semantics {
                contentDescription = label
                stateDescription = display
            },
            valueRange = range.first.toFloat()..range.last.toFloat(),
            steps = span - 1,
            thumb = {
                Spacer(Modifier.width(20.dp).height(48.dp).drawBehind {
                    drawCircle(colors.surface, 10.dp.toPx())
                    drawCircle(accent, 8.dp.toPx())
                })
            },
            track = {
                Spacer(Modifier.fillMaxWidth().height(48.dp).drawBehind {
                    val stroke = 4.dp.toPx()
                    val rtl = layoutDirection == LayoutDirection.Rtl
                    val start = Offset(if (rtl) size.width else 0f, center.y)
                    val end = Offset(if (rtl) 0f else size.width, center.y)
                    val fraction = (shown - range.first).toFloat() / span
                    drawLine(colors.outlineVariant, start, end, stroke, StrokeCap.Round)
                    drawLine(accent, start, Offset(start.x + (end.x - start.x) * fraction, center.y), stroke, StrokeCap.Round)
                    for (step in (range.first / interval + 1) * interval until range.last step interval) {
                        val x = start.x + (end.x - start.x) * (step - range.first) / span
                        drawCircle(if (step < shown) colors.onPrimary else colors.outline, 1.dp.toPx(), Offset(x, center.y))
                    }
                })
            },
        )
    }
}

internal data class TvRemoteRewind(val minutes: Int, val forever: Boolean?) {
    val selectedMinutes: Int? get() = minutes.takeUnless { forever == true }

    fun payload(next: Int?): JSONObject {
        if (next == null) {
            require(forever != null)
            return JSONObject().put("key", "cacheRewindForever").put("value", true)
        }
        require(next in 0..30)
        return JSONObject().put("key", "cacheRewindMinutes").put("value", next)
    }

    companion object {
        fun from(cache: JSONObject): TvRemoteRewind? {
            val minutes = (cache.opt("rewindMinutes") as? Number)?.toDouble()
                ?.takeIf { it in 0.0..30.0 && it % 1.0 == 0.0 } ?: return null
            return TvRemoteRewind(minutes.toInt(), cache.opt("rewindForever") as? Boolean)
        }
    }
}

internal data class TvRemoteExitRetention(val minutes: Int, val forever: Boolean?) {
    val selectedMinutes: Int? get() = minutes.takeUnless { forever == true }

    fun payload(next: Int?): JSONObject {
        if (next == null) {
            require(forever != null)
            return JSONObject().put("key", "cacheExitForever").put("value", true)
        }
        require(next in 0..MAX_MINUTES)
        return JSONObject().put("key", "cacheExitMinutes").put("value", next)
    }

    companion object {
        const val MAX_MINUTES = 43200

        fun from(cache: JSONObject): TvRemoteExitRetention? {
            val minutes = (cache.opt("exitMinutes") as? Number)?.toDouble()
                ?.takeIf { it in 0.0..MAX_MINUTES.toDouble() && it % 1.0 == 0.0 } ?: return null
            return TvRemoteExitRetention(minutes.toInt(), cache.opt("exitForever") as? Boolean)
        }
    }
}

@Composable
private fun TvCacheChoice(
    title: String,
    selected: Long?,
    finite: Long,
    range: LongRange,
    unit: String,
    options: List<Pair<Long?, String>>,
    pending: Boolean,
    fieldLabel: String = title,
    save: (Long?) -> Unit,
) {
    val current = if (selected == null) "永久" else options.firstOrNull { it.first == selected }
        ?.second?.substringAfter(" · ") ?: "$selected $unit"
    var menuExpanded by remember { mutableStateOf(false) }
    var editing by rememberSaveable { mutableStateOf(false) }
    var input by rememberSaveable { mutableStateOf(finite.toString()) }
    val colors = MaterialTheme.colorScheme

    Box(Modifier.fillMaxWidth()) {
        TvSettingValue(title, current, !pending, expanded = menuExpanded) { menuExpanded = true }
        DropdownMenu(
            expanded = menuExpanded,
            onDismissRequest = { menuExpanded = false },
            shape = RoundedCornerShape(12.dp),
            containerColor = colors.surfaceContainerLow,
        ) {
            options.forEach { (next, label) ->
                val isSelected = selected == next
                DropdownMenuItem(
                    text = {
                        Row(Modifier.fillMaxWidth().widthIn(min = 140.dp), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                            Text(label, style = MaterialTheme.typography.bodyMedium, color = if (isSelected) colors.primary else colors.onSurface)
                            if (isSelected) {
                                Spacer(Modifier.width(12.dp))
                                FilewayIcon(R.drawable.ic_check, null, Modifier.size(16.dp), tint = colors.primary)
                            }
                        }
                    },
                    onClick = {
                        menuExpanded = false
                        if (selected != next) save(next)
                    },
                )
            }
            val custom = options.none { it.first == selected }
            DropdownMenuItem(
                text = { Text(if (custom) "自定义 · $current" else "自定义（$unit）", style = MaterialTheme.typography.bodyMedium, color = if (custom) colors.primary else colors.onSurface) },
                onClick = {
                    menuExpanded = false
                    input = finite.toString()
                    editing = true
                },
            )
        }
    }

    if (editing) {
        val target = input.toLongOrNull()?.takeIf { it in range }
        FilewayAlertDialog(
            shape = TvRemoteStyle.shape,
            onDismissRequest = { editing = false },
            title = { Text("$title（$unit）") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    TvSettingField(fieldLabel, input, { input = it }, !pending, valid = target != null, numeric = true) {
                        if (target != null && !pending) {
                            if (target != selected) save(target)
                            editing = false
                        }
                    }
                    if (target == null && input.isNotEmpty()) TvSettingError("请输入 ${range.first}–${range.last} $unit 的整数")
                }
            },
            dismissButton = { FilewayTextButton(onClick = { editing = false }) { Text("取消") } },
            confirmButton = {
                FilewayTextButton(
                    enabled = target != null && !pending,
                    onClick = {
                        if (target != null && target != selected) save(target)
                        editing = false
                    },
                ) { Text("确定") }
            },
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun TvRemoteCacheSettings(
    model: TvControlModel,
    snapshot: RemoteSnapshot,
    cache: JSONObject,
    tvName: String,
) {
    val limit = cache.optLong("limitBytes") / 1_048_576
    val minimum = cache.optLong("minMiB", 500)
    val maximum = cache.optLong("maxMiB", 20_480)
    var confirm by remember { mutableStateOf(false) }
    var pending by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var failedKey by remember { mutableStateOf("") }
    @Composable fun showError(vararg keys: String) {
        if (failedKey in keys) error?.let {
            Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
        }
    }
    fun change(operation: String, payload: JSONObject) = model.work {
        if (pending) return@work
        pending = true
        error = null
        try { model.remoteRequest(snapshot, operation, payload) }
        catch (failure: Exception) {
            failedKey = payload.optString("key", operation)
            error = tvOperationFeedback(failure, "TV 缓存操作未完成")
        } finally { pending = false }
    }
    fun save(mib: Long) = change("app.setPreference", JSONObject().put("key", "cacheMiB").put("value", mib))

    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        val used = cache.optLong("usedBytes")
        val total = cache.optLong("limitBytes")
        Text("已用 ${readableSize(used)} / ${readableSize(total)}", style = MaterialTheme.typography.titleSmall)
        if (total > 0) {
            LinearProgressIndicator(progress = { (used.toFloat() / total).coerceIn(0f, 1f) }, modifier = Modifier.fillMaxWidth())
        }
        val transfer = tvRemoteTransferStatus(cache)
        if (transfer.isNotEmpty()) {
            Text(transfer, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        TvCacheChoice(
            "缓存上限", limit, limit, minimum..maximum, "MB",
            listOf(500L to "500 MB", 2048L to "2 GB", 5120L to "5 GB", 10240L to "10 GB", 20480L to "20 GB"),
            pending, fieldLabel = "缓存上限（MB）",
        ) { next -> if (next != null) save(next) }
        showError("cacheMiB")

        TvRemoteRewind.from(cache)?.let { rewind ->
            val options = buildList {
                if (rewind.forever != null) add(null to "永久")
                add(0L to "不保留"); add(2L to "2 分钟"); add(5L to "5 分钟"); add(15L to "15 分钟"); add(30L to "30 分钟")
            }
            TvCacheChoice(
                "回退保留", rewind.selectedMinutes?.toLong(), rewind.minutes.toLong(), 0L..30L, "分钟",
                options, pending, fieldLabel = "回退保留（分钟）",
            ) { next -> change("app.setPreference", rewind.payload(next?.toInt())) }
            showError("cacheRewindMinutes", "cacheRewindForever")
        }

        TvRemoteExitRetention.from(cache)?.let { retention ->
            val options = buildList {
                if (retention.forever != null) add(null to "永久")
                add(0L to "立即清理"); add(60L to "1 小时"); add(1440L to "1 天"); add(10080L to "7 天")
            }
            TvCacheChoice(
                "退出后保留", retention.selectedMinutes?.toLong(), retention.minutes.toLong(),
                0L..TvRemoteExitRetention.MAX_MINUTES.toLong(), "分钟",
                options, pending, fieldLabel = "退出后保留（分钟）",
            ) { next -> change("app.setPreference", retention.payload(next?.toInt())) }
            showError("cacheExitMinutes", "cacheExitForever")
        }

        FilewayOutlinedButton(
            onClick = { confirm = true },
            enabled = !pending && !cache.optBoolean("clearing"),
            modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
        ) {
            Text(if (cache.optBoolean("clearing")) "正在清理…" else "清理 TV 视频缓存")
        }
        showError("cache.clear")
    }

    if (confirm) FilewayAlertDialog(
        shape = TvRemoteStyle.shape,
        onDismissRequest = { confirm = false },
        title = { Text("清理「$tvName」视频缓存？") },
        text = { Text("当前播放会保留已打开文件，其余缓存将被释放。") },
        dismissButton = { FilewayTextButton(onClick = { confirm = false }) { Text("取消") } },
        confirmButton = {
            FilewayTextButton(onClick = { confirm = false; change("cache.clear", JSONObject()) }) {
                Text("清理", color = MaterialTheme.colorScheme.error)
            }
        },
    )
}
