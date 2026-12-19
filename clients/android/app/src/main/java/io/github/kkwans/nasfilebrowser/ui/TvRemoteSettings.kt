package io.github.kkwans.nasfilebrowser.ui

import io.github.kkwans.nasfilebrowser.app.tvOperationFeedback

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.kkwans.fileway.remote.RemoteSnapshot
import io.github.kkwans.nasfilebrowser.R
import io.github.kkwans.nasfilebrowser.app.ClientModel
import io.github.kkwans.nasfilebrowser.app.TvControlModel
import io.github.kkwans.nasfilebrowser.data.VideoDecodePolicy
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.json.JSONObject
import kotlin.math.roundToInt

@OptIn(ExperimentalLayoutApi::class)
@Composable internal fun TvRemoteSettings(model: TvControlModel, phone: ClientModel, snapshot: RemoteSnapshot,
    busy: Boolean, tvName: String) {
    val preferences = snapshot.content.optJSONObject("preferences") ?: JSONObject()
    val hud = TvRemoteHudPreferences.from(preferences)
    val cache = snapshot.content.optJSONObject("cache")
    val updates = snapshot.content.optJSONObject("updates")
    val backgroundGrace by model.backgroundGraceMinutes.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    var deviceInfo by remember { mutableStateOf<String?>(null) }
    var editingUpdateDirectory by remember { mutableStateOf(false) }
    var updateDirectoryError by remember { mutableStateOf<String?>(null) }
    val supportsReset = snapshot.capabilities.optInt("preferenceReset") > 0
    fun send(operation: String, payload: JSONObject = JSONObject()) = model.work {
        model.remoteRequest(snapshot, operation, payload)
    }
    fun set(key: String, value: Any) = send("app.setPreference", JSONObject().put("key", key).put("value", value))
    fun resetSection(section: String) = send("app.resetPreferences", JSONObject().put("section", section))
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)) {
        if (listOf("dark", "gridColumns", "safePercent", "fontPercent", "hideHashFolders").any(preferences::has)) item {
            SettingsGroup("显示") {
                if (preferences.has("dark")) TvSettingSwitch("深色外观", preferences.optBoolean("dark")) { set("dark", it) }
                if (preferences.has("fontPercent")) TvSettingSlider("界面字号", preferences.optInt("fontPercent", 100) / 5,
                    18..23, format = { "${it * 5}%" }) { set("fontPercent", it * 5) }
                if (preferences.has("gridColumns")) TvSettingSlider("文件列数", preferences.optInt("gridColumns"), 2..6) { set("gridColumns", it) }
                if (preferences.has("hideHashFolders")) TvSettingSwitch("隐藏以 # 开头的文件夹",
                    preferences.optBoolean("hideHashFolders", true)) { set("hideHashFolders", it) }
                if (preferences.has("safePercent")) TvSettingSlider("安全边距", preferences.optInt("safePercent"), 0..8, "%") { set("safePercent", it) }
                if (supportsReset) TvGroupResetButton(busy) { resetSection("INTERFACE") }
            }
        }
        if (listOf("motionMode", "speedPercent", "focusPercent", "fadeBackground", "rotateHome", "transparency").any(preferences::has)) item {
            SettingsGroup("动效与焦点") {
                if (preferences.has("motionMode")) TvRemoteChoices("动效模式", preferences.optString("motionMode"),
                    listOf("auto" to "跟随系统", "full" to "完整动效", "smooth" to "流畅优先", "reduced" to "减少动效"),
                    busy) { set("motionMode", it) }
                if (preferences.has("speedPercent")) TvSettingSlider("动效速度",
                    preferences.optInt("speedPercent", 100) / 10, 6..16, format = { "${it * 10}%" }) {
                    set("speedPercent", it * 10)
                }
                if (preferences.has("focusPercent")) TvSettingSlider("焦点放大",
                    preferences.optInt("focusPercent", 103), 100..105, "%") { set("focusPercent", it) }
                if (preferences.has("fadeBackground")) TvSettingSwitch("背景淡入淡出",
                    preferences.optBoolean("fadeBackground", true)) { set("fadeBackground", it) }
                if (preferences.has("rotateHome")) TvSettingSwitch("首页自动轮播",
                    preferences.optBoolean("rotateHome", false)) { set("rotateHome", it) }
                if (preferences.has("transparency")) TvSettingSwitch("面板透明效果",
                    preferences.optBoolean("transparency", true)) { set("transparency", it) }
                if (supportsReset) TvGroupResetButton(busy) { resetSection("MOTION") }
            }
        }
        if (listOf("seekStepSeconds", "detailsHoldMillis").any(preferences::has)) item {
            SettingsGroup("遥控操作") {
                if (preferences.has("seekStepSeconds")) TvSettingSlider("快进 / 后退", preferences.optInt("seekStepSeconds"), 3..30, " 秒") { set("seekStepSeconds", it) }
                if (preferences.has("detailsHoldMillis")) TvSettingSlider("查看详情长按", preferences.optInt("detailsHoldMillis") / 250,
                    2..8, format = { (it * .25).toString() + " 秒" }) { set("detailsHoldMillis", it * 250) }
            }
        }
        if (hud.modern) item(key = "playback-readouts") {
            TvRemoteHudSettings(model, snapshot, hud, busy)
        }
        if (hud.clockAlways != null || hud.speedAlways != null ||
            listOf("controlsTimeoutSeconds", "pauseInfoMode", "decoder").any(preferences::has)) item {
            SettingsGroup("播放") {
                if (preferences.has("controlsTimeoutSeconds")) TvSettingSlider("播放控件自动隐藏",
                    preferences.optInt("controlsTimeoutSeconds"), 2..30, " 秒") { set("controlsTimeoutSeconds", it) }
                hud.clockAlways?.let { TvSettingSwitch("常驻北京时间", it) { value -> set("clockAlways", value) } }
                hud.speedAlways?.let { TvSettingSwitch("常驻缓冲速度", it) { value -> set("speedAlways", value) } }
                if (preferences.has("pauseInfoMode")) TvRemoteChoices("暂停时显示", preferences.optString("pauseInfoMode"),
                    listOf("FULL" to "完整资料", "COMPACT" to "简要信息", "ICON_ONLY" to "仅图标"),
                    busy) { set("pauseInfoMode", it) }
                if (preferences.has("decoder")) Column(Modifier.padding(12.dp)) {
                    Text("视频解码器", style = MaterialTheme.typography.bodyMedium)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        VideoDecodePolicy.entries.forEach { policy ->
                            FilterChip(preferences.optString("decoder") == policy.name,
                                onClick = { set("decoder", policy.name) }, label = { Text(policy.label) })
                        }
                    }
                }
                if (supportsReset) TvGroupResetButton(busy) { resetSection("PLAYBACK") }
            }
        }
        if (cache != null) item {
            SettingsGroup("缓冲缓存") {
                TvRemoteCacheSettings(model, snapshot, cache, tvName)
            }
        }
        if (snapshot.capabilities.optInt("settingsControl") > 0) item {
            SettingsGroup("设备与更新") {
                SettingsAction("设备信息", "查看 TV 的系统、解码和显示能力", R.drawable.ic_storage) {
                    scope.launch {
                        try { deviceInfo = model.remoteRequest(snapshot, "settings.deviceInfo", JSONObject()).getString("details") }
                        catch (cancelled: CancellationException) { throw cancelled }
                        catch (failure: Exception) { deviceInfo = tvOperationFeedback(failure, "暂时无法读取设备信息") }
                    }
                }
                val updateDirectory = updates?.optString("directory")
                    ?.takeUnless { it == "null" || it.isBlank() }
                val phase = updates?.optString("phase")
                val busyUpdate = phase in setOf("CHECKING", "PREPARING", "DOWNLOADING", "VERIFYING")
                if (updateDirectory != null) {
                    SettingsAction("安装包保存目录", updateDirectory, R.drawable.ic_folder, enabled = !busyUpdate) {
                        updateDirectoryError = null
                        editingUpdateDirectory = true
                    }
                }
                val message = updates?.optString("message")?.takeUnless { it == "null" || it.isBlank() }
                SettingsAction("检查 TV 更新", message ?: "下载完成后在 TV 上确认安装", R.drawable.ic_download,
                    enabled = !busyUpdate) {
                    send("settings.updates", JSONObject().put("action", "check"))
                }
                if (phase == "DOWNLOADING" || phase == "PREPARING" || phase == "VERIFYING") {
                    SettingsAction("取消 TV 更新下载", readableSize(updates?.optLong("received") ?: 0), R.drawable.ic_download) {
                        send("settings.updates", JSONObject().put("action", "cancel"))
                    }
                }
                if (phase == "AVAILABLE") updates?.optJSONArray("offers")?.let { offers ->
                    repeat(offers.length()) { index ->
                        val offer = offers.getJSONObject(index)
                        SettingsAction("下载 TV " + offer.optString("version"), "在 TV 上确认安装", R.drawable.ic_download) {
                            send("settings.updates", JSONObject().put("action", "download").put("id", offer.getString("id")))
                        }
                    }
                }
            }
        }
        item {
            val source = phone.tvAuthorizationContext()
            SettingsGroup("账号与连接") {
                Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("手机遥控后台保活", style = MaterialTheme.typography.titleSmall)
                    Text("锁屏或进入后台后继续自动恢复连接，超时后停止。", style = MaterialTheme.typography.bodySmall)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf(10 to "10 分钟", 30 to "30 分钟", 60 to "60 分钟", -1 to "始终").forEach { (minutes, label) ->
                            FilterChip(backgroundGrace == minutes, onClick = { model.setBackgroundGraceMinutes(minutes) },
                                label = { Text(label) })
                        }
                    }
                }
                snapshot.content.optJSONObject("session")?.let { session ->
                    Text("TV 当前登录 · " + session.optString("username"), Modifier.padding(12.dp),
                        style = MaterialTheme.typography.bodyMedium)
                }
                SettingsAction("将手机当前账号用于 TV", if (busy) "正在授权…" else "在 TV 上独立登录",
                    R.drawable.ic_person, enabled = !busy && source != null, navigation = false) { model.authorize(phone, source) }
                SettingsAction("连接另一部手机", "在 TV 上打开连接入口", R.drawable.ic_person) { send("device.enablePairing") }
            }
        }
    }
    deviceInfo?.let { details ->
        AlertDialog(onDismissRequest = { deviceInfo = null }, title = { Text("TV 设备信息") },
            text = { Text(details) }, confirmButton = { FilewayTextButton(onClick = { deviceInfo = null }) { Text("关闭") } })
    }
    if (editingUpdateDirectory) {
        val currentDirectory = updates?.optString("directory").orEmpty().takeUnless { it == "null" }.orEmpty()
        var draftDirectory by remember(currentDirectory) { mutableStateOf(currentDirectory) }
        var savingDirectory by remember { mutableStateOf(false) }
        AlertDialog(
            onDismissRequest = { if (!savingDirectory) editingUpdateDirectory = false },
            title = { Text("安装包保存目录") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = draftDirectory,
                        onValueChange = { draftDirectory = it; updateDirectoryError = null },
                        modifier = Modifier.fillMaxWidth(),
                        singleLine = true,
                        enabled = !savingDirectory,
                        label = { Text("TV 本地路径") },
                    )
                    updateDirectoryError?.let { err ->
                        Text(err, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                    }
                }
            },
            dismissButton = {
                FilewayTextButton(onClick = { editingUpdateDirectory = false }, enabled = !savingDirectory) { Text("取消") }
            },
            confirmButton = {
                FilewayTextButton(
                    enabled = !savingDirectory && draftDirectory.trim().isNotEmpty(),
                    onClick = {
                        val trimmed = draftDirectory.trim()
                        if (trimmed == currentDirectory) {
                            editingUpdateDirectory = false
                            return@FilewayTextButton
                        }
                        scope.launch {
                            savingDirectory = true
                            updateDirectoryError = null
                            try {
                                model.remoteRequest(snapshot, "settings.updates",
                                    JSONObject().put("action", "setDirectory").put("path", trimmed))
                                editingUpdateDirectory = false
                            } catch (cancelled: CancellationException) {
                                throw cancelled
                            } catch (failure: Exception) {
                                updateDirectoryError = tvOperationFeedback(failure, "目录无效或当前无法修改")
                            } finally {
                                savingDirectory = false
                            }
                        }
                    },
                ) { Text(if (savingDirectory) "保存中…" else "保存") }
            },
        )
    }
}

@Composable private fun TvGroupResetButton(busy: Boolean, onReset: () -> Unit) {
    Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp), horizontalArrangement = Arrangement.End) {
        FilewayTextButton(onClick = onReset, enabled = !busy) { Text("恢复默认") }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable private fun TvRemoteChoices(
    label: String, value: String, options: List<Pair<String, String>>, busy: Boolean, change: (String) -> Unit,
) {
    Column(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp)) {
        Text(label, style = MaterialTheme.typography.bodyMedium)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            options.forEach { (key, text) ->
                FilterChip(selected = key == value, enabled = !busy, label = { Text(text) },
                    onClick = { if (key != value) change(key) })
            }
        }
    }
}

@Composable private fun TvSettingSwitch(label: String, value: Boolean, change: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.weight(1f))
        Switch(value, onCheckedChange = change)
    }
}

@Composable private fun TvSettingSlider(label: String, value: Int, range: IntRange, unit: String = "",
    format: (Int) -> String = { it.toString() + unit }, change: (Int) -> Unit) {
    var draft by remember { mutableStateOf<Float?>(null) }
    var pending by remember { mutableStateOf<Int?>(null) }
    LaunchedEffect(value, pending) { if (value == pending) pending = null }
    LaunchedEffect(pending) {
        if (pending != null) { delay(4500); pending = null }
    }
    val shown = draft ?: (pending ?: value).coerceIn(range).toFloat()
    Column(Modifier.fillMaxWidth().padding(horizontal = 12.dp)) {
        Text("$label · " + format(shown.roundToInt()))
        Slider(shown, onValueChange = { draft = it }, onValueChangeFinished = {
            draft?.roundToInt()?.let { pending = it; change(it) }
            draft = null
        }, valueRange = range.first.toFloat()..range.last.toFloat(), steps = range.last - range.first - 1)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable private fun TvRemoteCacheSettings(model: TvControlModel, snapshot: RemoteSnapshot, cache: JSONObject,
    tvName: String) {
    val limit = cache.optLong("limitBytes") / 1_048_576
    val minimum = cache.optLong("minMiB", 500)
    val maximum = cache.optLong("maxMiB", 20_480)
    var draft by remember(limit) { mutableStateOf(limit.toString()) }
    var confirm by remember { mutableStateOf(false) }
    var pending by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    fun change(operation: String, payload: JSONObject) = scope.launch {
        if (pending) return@launch
        pending = true
        error = null
        try { model.remoteRequest(snapshot, operation, payload) }
        catch (cancelled: CancellationException) { throw cancelled }
        catch (failure: Exception) { error = tvOperationFeedback(failure, "TV 缓存操作未完成") }
        finally { pending = false }
    }
    fun save(mib: Long) = change("app.setPreference", JSONObject().put("key", "cacheMiB").put("value", mib))
    Column(Modifier.fillMaxWidth().padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(readableSize(cache.optLong("usedBytes")) + " / " + readableSize(cache.optLong("limitBytes")) +
            " · " + tvRemoteSpeed(cache.optLong("bytesPerSecond")))
        if (snapshot.capabilities.optInt("cacheControl") == 0) {
            Text("此 TV 版本仅提供缓存状态", style = MaterialTheme.typography.bodySmall)
        } else {
            val clearing = cache.optBoolean("clearing")
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                listOf(500L, 1024L, 2048L, 4096L, 10240L, 20480L).filter { it in minimum..maximum }.forEach { mib ->
                    FilterChip(limit == mib, onClick = { save(mib) }, enabled = !pending,
                        label = { Text(if (mib < 1024) "$mib MB" else (mib / 1024).toString() + " GB") })
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                OutlinedTextField(draft, { draft = it.filter(Char::isDigit).take(5) },
                    modifier = Modifier.weight(1f), singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), label = { Text("缓存上限（MB）") })
                FilewayButton(onClick = { draft.toLongOrNull()?.let { save(it) } },
                    enabled = !pending && draft.toLongOrNull()?.let { it in minimum..maximum && it != limit } == true) { Text("应用") }
            }
            if (cache.has("rewindMinutes") && cache.has("exitMinutes")) {
                Text("保留时间", style = MaterialTheme.typography.titleSmall)
                TvRemoteCacheMinutes("回退窗口（分钟）", cache.optInt("rewindMinutes"), 30, pending) {
                    change("app.setPreference", JSONObject().put("key", "cacheRewindMinutes").put("value", it))
                }
                TvRemoteCacheMinutes("退出后保留（分钟）", cache.optInt("exitMinutes"), 1440, pending) {
                    change("app.setPreference", JSONObject().put("key", "cacheExitMinutes").put("value", it))
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilewayOutlinedButton(onClick = { confirm = true }, enabled = !pending && !clearing) { Text("清理 TV 缓存") }
                if (cache.optBoolean("prefetchPaused")) FilewayTextButton(onClick = {
                    change("cache.resume", JSONObject())
                }, enabled = !pending) { Text("恢复预缓冲") }
            }
            if (clearing) Text("正在清理，剩余 " + readableSize(cache.optLong("usedBytes")))
            if (pending) LinearProgressIndicator(Modifier.fillMaxWidth())
            val message = error ?: cache.optString("error").takeUnless { it.isBlank() || it == "null" }
            message?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        }
    }
    if (confirm) AlertDialog(onDismissRequest = { confirm = false }, title = { Text("清理 TV 视频缓存？") },
        text = { Text("目标 " + tvName + "，已用 " + readableSize(cache.optLong("usedBytes")) + "。当前播放继续，后台预缓冲暂停。") },
        dismissButton = { FilewayTextButton(onClick = { confirm = false }) { Text("取消") } },
        confirmButton = { FilewayTextButton(onClick = {
            confirm = false
            change("cache.clear", JSONObject().put("confirmed", true))
        }) { Text("清理") } })
}

@Composable private fun TvRemoteCacheMinutes(label: String, value: Int, maximum: Int, pending: Boolean, save: (Int) -> Unit) {
    var input by remember(value) { mutableStateOf(value.toString()) }
    val minutes = input.toIntOrNull()?.takeIf { it in 0..maximum }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        OutlinedTextField(input, { input = it.filter(Char::isDigit).take(4) }, Modifier.weight(1f),
            singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
            label = { Text(label) }, supportingText = { Text("0–$maximum") })
        FilewayButton(onClick = { minutes?.let(save) }, enabled = !pending && minutes != null && minutes != value) {
            Text("应用")
        }
    }
}
