package io.github.kkwans.nasfilebrowser.ui

import io.github.kkwans.nasfilebrowser.app.tvOperationFeedback

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.border
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.style.TextAlign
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
import kotlinx.coroutines.launch
import org.json.JSONObject
import kotlin.math.roundToInt

@Composable internal fun TvRemoteSettings(model: TvControlModel, phone: ClientModel, snapshot: RemoteSnapshot,
    busy: Boolean, tvName: String) {
    key(snapshot.connectionId, snapshot.sessionEpoch) {
        TvSettingsContent(model, phone, snapshot, busy, tvName)
    }
}

@Composable
private fun TvSettingsContent(model: TvControlModel, phone: ClientModel, snapshot: RemoteSnapshot,
    busy: Boolean, tvName: String) {
    val preferences = snapshot.content.optJSONObject("preferences") ?: JSONObject()
    val hud = TvRemoteHudPreferences.from(preferences)
    val cache = snapshot.content.optJSONObject("cache")
    val updates = snapshot.content.optJSONObject("updates")
    val backgroundGrace by model.backgroundGraceMinutes.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    var loadingDeviceInfo by remember { mutableStateOf(false) }
    var deviceInfo by remember { mutableStateOf<String?>(null) }
    var editingUpdateDirectory by remember { mutableStateOf(false) }
    var updateDirectoryError by remember { mutableStateOf<String?>(null) }
    val supportsReset = snapshot.capabilities.optInt("preferenceReset") > 0
    fun send(operation: String, payload: JSONObject = JSONObject()) = model.work {
        model.remoteRequest(snapshot, operation, payload)
    }
    fun reset(section: String): (() -> Unit)? = if (!supportsReset) null else {
        { send("app.resetPreferences", JSONObject().put("section", section)) }
    }
    @Composable fun toggle(key: String, label: String, fallback: Boolean = false) {
        if (!preferences.has(key)) return
        val (checked, change) = rememberTvSetting(model, snapshot, key, preferences.optBoolean(key, fallback))
        TvSettingSwitch(label, checked, !busy, change)
    }
    @Composable fun slider(key: String, label: String, range: IntRange, unit: String = "", step: Int = 1,
        format: (Int) -> String = { "$it$unit" }) {
        if (!preferences.has(key)) return
        val (value, change) = rememberTvSetting(model, snapshot, key, preferences.optInt(key))
        TvSettingSlider(label, value / step, range, !busy, { format(it * step) }) { change(it * step) }
    }
    @Composable fun choices(key: String, label: String, options: List<Pair<String, String>>) {
        if (!preferences.has(key)) return
        val (value, change) = rememberTvSetting(model, snapshot, key, preferences.optString(key))
        TvRemoteChoices(label, value, options, busy, change)
    }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())
        .padding(horizontal = TvRemoteStyle.pageInset, vertical = TvRemoteStyle.gap),
        horizontalAlignment = Alignment.CenterHorizontally) {
        Column(Modifier.widthIn(max = TvRemoteStyle.panelWidth).fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(TvRemoteStyle.gap)) {
            if (listOf("dark", "gridColumns", "safePercent", "fontPercent", "hideHashFolders").any(preferences::has)) {
                TvSettingsGroup("界面与显示", R.drawable.ic_visibility, busy, reset("INTERFACE")) {
                    toggle("dark", "深色外观")
                    slider("fontPercent", "界面字号", 18..23, "%", 5)
                    slider("safePercent", "安全边距", 0..8, "%")
                    slider("gridColumns", "文件列数", 2..6, " 列")
                    toggle("hideHashFolders", "隐藏以 # 开头的文件夹", true)
                }
            }
            if (listOf("motionMode", "speedPercent", "focusPercent", "fadeBackground", "rotateHome", "transparency").any(preferences::has)) {
                TvSettingsGroup("动效与焦点", R.drawable.ic_refresh, busy, reset("MOTION")) {
                    choices("motionMode", "动效模式", listOf("auto" to "跟随系统", "full" to "完整动效",
                        "smooth" to "流畅优先", "reduced" to "减少动效"))
                    slider("speedPercent", "动效速度", 6..16, "%", 10)
                    slider("focusPercent", "焦点放大", 100..105, "%")
                    toggle("fadeBackground", "背景淡入淡出", true)
                    toggle("rotateHome", "首页自动轮播")
                    toggle("transparency", "面板透明效果", true)
                }
            }
            if (hud.modern || hud.clockAlways != null || hud.speedAlways != null ||
                listOf("seekStepSeconds", "detailsHoldMillis", "controlsTimeoutSeconds", "pauseInfoMode", "decoder").any(preferences::has)) {
                TvSettingsGroup("播放与遥控", R.drawable.ic_video, busy, reset("PLAYBACK"),
                    resetMessage = "将重置 TV 的遥控操作、播放控件、解码器和播放信息。") {
                    slider("seekStepSeconds", "快进 / 后退", 3..30, " 秒")
                    slider("detailsHoldMillis", "查看详情长按", 2..8, step = 250) { "${it / 1000.0} 秒" }
                    slider("controlsTimeoutSeconds", "播放控件自动隐藏", 2..30, " 秒")
                    choices("pauseInfoMode", "暂停时显示", listOf("FULL" to "完整资料", "COMPACT" to "简要信息", "ICON_ONLY" to "仅图标"))
                    choices("decoder", "视频解码器", VideoDecodePolicy.entries.map { it.name to it.label })
                    if (hud.clockAlways != null) toggle("clockAlways", "常驻北京时间")
                    if (hud.speedAlways != null) toggle("speedAlways", "常驻缓冲速度")
                    if (hud.modern) TvRemoteHudSettings(model, snapshot, hud, busy)
                }
            }
            if (cache != null && cache.length() > 0) TvSettingsGroup("视频缓存", R.drawable.ic_storage) {
                TvRemoteCacheSettings(model, snapshot, cache, tvName)
            }
            if (snapshot.capabilities.optInt("settingsControl") > 0) TvSettingsGroup("设备与更新", R.drawable.ic_settings) {
                TvSettingsAction("设备信息", if (loadingDeviceInfo) "正在读取…" else "查看 TV 的系统、解码和显示能力",
                    R.drawable.ic_info, enabled = !loadingDeviceInfo) {
                    loadingDeviceInfo = true
                    scope.launch {
                        try { deviceInfo = model.remoteRequest(snapshot, "settings.deviceInfo", JSONObject()).getString("details") }
                        catch (cancelled: CancellationException) { throw cancelled }
                        catch (failure: Exception) { deviceInfo = tvOperationFeedback(failure, "暂时无法读取设备信息") }
                        finally { loadingDeviceInfo = false }
                    }
                }
                val updateDirectory = updates?.optString("directory")
                    ?.takeUnless { it == "null" || it.isBlank() }
                val phase = updates?.optString("phase")
                val busyUpdate = phase in setOf("CHECKING", "PREPARING", "DOWNLOADING", "VERIFYING")
                if (updateDirectory != null) {
                    TvSettingsAction("安装包保存目录", updateDirectory, R.drawable.ic_folder, enabled = !busyUpdate) {
                        updateDirectoryError = null
                        editingUpdateDirectory = true
                    }
                }
                val message = updates?.optString("message")?.takeUnless { it == "null" || it.isBlank() }
                TvSettingsAction("检查 TV 更新", message ?: "下载完成后在 TV 上确认安装", R.drawable.ic_download,
                    enabled = !busyUpdate, navigation = false) {
                    send("settings.updates", JSONObject().put("action", "check"))
                }
                if (phase == "DOWNLOADING" || phase == "PREPARING" || phase == "VERIFYING") {
                    TvSettingsAction("取消 TV 更新下载", readableSize(updates?.optLong("received") ?: 0), R.drawable.ic_close, navigation = false) {
                        send("settings.updates", JSONObject().put("action", "cancel"))
                    }
                }
                if (phase == "AVAILABLE") updates?.optJSONArray("offers")?.let { offers ->
                    repeat(offers.length()) { index ->
                        val offer = offers.getJSONObject(index)
                        TvSettingsAction("下载 TV " + offer.optString("version"), "在 TV 上确认安装", R.drawable.ic_download, navigation = false) {
                            send("settings.updates", JSONObject().put("action", "download").put("id", offer.getString("id")))
                        }
                    }
                }
            }
            val source = phone.tvAuthorizationContext()
            TvSettingsGroup("账号与连接", R.drawable.ic_phone) {
                TvRemoteChoices("锁屏或切到后台后自动重连", backgroundGrace,
                    listOf(10 to "10 分钟", 30 to "30 分钟", 60 to "60 分钟", -1 to "始终"),
                    false) { model.setBackgroundGraceMinutes(it) }
                snapshot.content.optJSONObject("session")?.optString("username")
                    ?.takeUnless { it.isBlank() || it == "null" }?.let { username ->
                    Text("TV 当前登录 · $username",
                        style = MaterialTheme.typography.bodyMedium)
                }
                TvSettingsAction("将手机当前账号用于 TV", if (busy) "正在授权…" else "在 TV 上独立登录",
                    R.drawable.ic_person, enabled = !busy && source != null, navigation = false) { model.authorize(phone, source) }
                TvSettingsAction("连接另一部手机", "在 TV 上打开连接入口", R.drawable.ic_phone, navigation = false) { send("device.enablePairing") }
            }
        }
    }
    deviceInfo?.let { details ->
        AlertDialog(shape = TvRemoteStyle.shape, onDismissRequest = { deviceInfo = null }, title = { Text("TV 设备信息") },
            text = { Text(details, Modifier.verticalScroll(rememberScrollState())) }, confirmButton = { FilewayTextButton(onClick = { deviceInfo = null }) { Text("关闭") } })
    }
    if (editingUpdateDirectory) {
        val currentDirectory = updates?.optString("directory").orEmpty().takeUnless { it == "null" }.orEmpty()
        var draftDirectory by remember(currentDirectory) { mutableStateOf(currentDirectory) }
        var savingDirectory by remember { mutableStateOf(false) }
        AlertDialog(
            shape = TvRemoteStyle.shape,
            onDismissRequest = { if (!savingDirectory) editingUpdateDirectory = false },
            title = { Text("安装包保存目录") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        shape = TvRemoteStyle.shape,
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

@Composable
private fun TvSettingsAction(
    title: String, subtitle: String, icon: Int, enabled: Boolean = true,
    navigation: Boolean = true, action: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val detail = if (enabled) colors.onSurfaceVariant else colors.outline
    Row(Modifier.fillMaxWidth().clip(TvRemoteStyle.shape)
        .clickable(enabled = enabled, role = Role.Button, onClick = action)
        .heightIn(min = 56.dp).padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        FilewayIcon(icon, null, Modifier.size(20.dp), tint = detail)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(title, style = MaterialTheme.typography.bodyMedium, color = if (enabled) colors.onSurface else detail)
            Text(subtitle, style = MaterialTheme.typography.bodySmall, color = detail,
                maxLines = if (navigation) 2 else Int.MAX_VALUE, overflow = TextOverflow.Ellipsis)
        }
        if (navigation) FilewayIcon(R.drawable.ic_arrow_forward, null, Modifier.size(18.dp), tint = detail)
    }
}

@Composable
private fun TvSettingsGroup(
    title: String, icon: Int, busy: Boolean = false, reset: (() -> Unit)? = null,
    resetMessage: String = "将重置 TV 上本组的全部设置，其他分组保持不变。",
    content: @Composable ColumnScope.() -> Unit,
) {
    var confirming by remember { mutableStateOf(false) }
    TvRemotePanel {
        Row(Modifier.fillMaxWidth().heightIn(min = 40.dp), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            FilewayIcon(icon, null, Modifier.size(20.dp), tint = MaterialTheme.colorScheme.primary)
            Text(title, Modifier.weight(1f).semantics { heading() }, style = MaterialTheme.typography.titleMedium)
            if (reset != null) FilewayTextButton(onClick = { confirming = true }, enabled = !busy) {
                Text("恢复默认")
            }
        }
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            content()
        }
    }
    if (confirming && reset != null) AlertDialog(
        shape = TvRemoteStyle.shape,
        onDismissRequest = { confirming = false },
        title = { Text("恢复「$title」默认设置？") },
        text = { Text(resetMessage) },
        dismissButton = { FilewayTextButton(onClick = { confirming = false }) { Text("取消") } },
        confirmButton = { FilewayTextButton(enabled = !busy, onClick = { confirming = false; reset() }) { Text("恢复默认") } },
    )
}

@Composable
internal fun <T> TvRemoteChoices(
    label: String, value: T, options: List<Pair<T, String>>, busy: Boolean, change: (T) -> Unit,
) {
    if (options.isEmpty()) return
    val colors = MaterialTheme.colorScheme
    val measurer = rememberTextMeasurer()
    val textStyle = MaterialTheme.typography.labelLarge
    val widest = remember(measurer, textStyle, options) {
        options.maxOf { measurer.measure(it.second, textStyle, softWrap = false).size.width }
    }
    val minCell = with(LocalDensity.current) { widest.toDp() } + 24.dp
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(label, style = MaterialTheme.typography.bodyMedium)
        BoxWithConstraints(Modifier.fillMaxWidth().selectableGroup()) {
            val columns = (options.size downTo 1).firstOrNull { count ->
                options.size % count == 0 && minCell * count + 8.dp * (count - 1) <= maxWidth
            } ?: 1
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                options.chunked(columns).forEach { row ->
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        row.forEach { (key, text) ->
                            val selected = key == value
                            Box(Modifier.weight(1f).heightIn(min = 48.dp).clip(TvRemoteStyle.shape)
                                .background(if (selected) colors.primaryContainer else colors.surfaceContainerLow)
                                .then(if (selected) Modifier.border(1.dp, colors.primary, TvRemoteStyle.shape) else Modifier)
                                .selectable(selected, enabled = !busy, role = Role.RadioButton) {
                                    if (!selected) change(key)
                                }.semantics { contentDescription = "$label，$text" }.padding(8.dp),
                                contentAlignment = Alignment.Center) {
                                Text(text, style = textStyle, textAlign = TextAlign.Center,
                                    color = if (selected) colors.onPrimaryContainer else colors.onSurfaceVariant)
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun TvSettingSwitch(label: String, value: Boolean, enabled: Boolean, change: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).clip(TvRemoteStyle.shape)
        .toggleable(value, enabled = enabled, role = Role.Switch, onValueChange = change),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(label, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
        Switch(value, onCheckedChange = null, enabled = enabled, colors = SwitchDefaults.colors(
            uncheckedBorderColor = MaterialTheme.colorScheme.outlineVariant,
            uncheckedTrackColor = MaterialTheme.colorScheme.surfaceContainerHigh,
        ))
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun TvSettingSlider(
    label: String, value: Int, range: IntRange, enabled: Boolean,
    format: (Int) -> String, change: (Int) -> Unit,
) {
    val shown = value.coerceIn(range)
    val display = format(shown)
    Column {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(label, Modifier.weight(1f).alignByBaseline(), style = MaterialTheme.typography.bodyMedium)
            Text(display, Modifier.alignByBaseline(), style = MaterialTheme.typography.titleSmall.copy(fontFeatureSettings = "tnum"),
                color = MaterialTheme.colorScheme.primary)
        }
        val colors = MaterialTheme.colorScheme
        val accent = if (enabled) colors.primary else colors.outline
        val span = range.last - range.first
        val interval = when {
            span <= 5 -> 1
            span <= 10 -> 2
            else -> 10
        }
        Slider(shown.toFloat(), onValueChange = { change(it.roundToInt()) }, enabled = enabled,
            modifier = Modifier.fillMaxWidth().height(48.dp).semantics {
                contentDescription = label
                stateDescription = display
            },
            valueRange = range.first.toFloat()..range.last.toFloat(), steps = span - 1,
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
                    // Only mark major steps; keep every integer reachable by touch and keyboard.
                    for (step in (range.first / interval + 1) * interval until range.last step interval) {
                        val x = start.x + (end.x - start.x) * (step - range.first) / span
                        drawCircle(if (step < shown) colors.onPrimary else colors.outline, 1.dp.toPx(), Offset(x, center.y))
                    }
                })
            },
        )
    }
}

/** null means the TV did not advertise the permanent option. Keep its last finite value
 * so applying the same number can switch back from permanent mode in one request. */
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

@Composable
private fun TvRewindSettings(retention: TvRemoteRewind, pending: Boolean, update: (JSONObject) -> Unit) {
    val supported = retention.forever != null
    val options = remember(supported) {
        buildList<Pair<Int?, String>> {
            if (supported) add(0 to "0 分钟")
            for (minutes in listOf(1, 2, 5, 10)) add(minutes to "$minutes 分钟")
            if (supported) add(null to "永久")
        }
    }
    val current = retention.selectedMinutes?.let { "$it 分钟" } ?: "永久"
    TvRemoteChoices("播放中回退保留 · $current", retention.selectedMinutes, options, pending) {
        update(retention.payload(it))
    }
    val description = when (retention.forever) {
        null -> "空间不足时优先保留最近所选时长，0 分钟不优先保留。"
        true -> "播放期间不自动清理，缓存满后预缓冲会等待。退出后的保留时间单独设置。"
        false -> {
            val protection = if (retention.minutes == 0) "不保留回退时长，跳过和未看的片段仍会保留。"
                else "保留最近 $current 的缓存，以及跳过和未看的片段。"
            "默认保护最近 2 分钟。" + protection + "缓存满且仍需预缓冲时，才从保护范围外最早看完的整段开始清理。没有可清理的片段时，预缓冲会等待。"
        }
    }
    Text(description,
        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    TvRemoteCacheMinutes("自定义回退（分钟）", retention.minutes, 30, pending,
        allowSame = retention.forever == true) { update(retention.payload(it)) }
}

/** A missing Boolean is an older TV. Zero minutes still expires on exit. */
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
private fun TvExitRetentionSettings(retention: TvRemoteExitRetention, pending: Boolean, update: (JSONObject) -> Unit) {
    val supported = retention.forever != null
    val options = remember(supported) {
        buildList<Pair<Int?, String>> {
            add(0 to "立即到期")
            add(30 to "30 分钟")
            if (supported) add(null to "永久")
        }
    }
    val current = when (val minutes = retention.selectedMinutes) {
        null -> "永久"
        0 -> "立即到期"
        else -> "$minutes 分钟"
    }
    TvRemoteChoices("退出后保留 · $current", retention.selectedMinutes, options, pending) {
        update(retention.payload(it))
    }
    val hint = when (retention.forever) {
        null -> "从退出播放开始计时，0 分钟表示立即到期。"
        true -> "永久不按时间清理。缓存满时，仍会为正在播放的新视频腾出空间。"
        false -> "默认 30 分钟。从退出播放开始计时，重开后再次退出时重新计时。"
    }
    Text(hint, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    TvRemoteCacheMinutes("自定义（分钟）", retention.minutes, TvRemoteExitRetention.MAX_MINUTES, pending,
        allowSame = retention.forever == true) { update(retention.payload(it)) }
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
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        val used = cache.optLong("usedBytes")
        val total = cache.optLong("limitBytes")
        Text("已用 ${readableSize(used)} / ${readableSize(total)}", style = MaterialTheme.typography.titleSmall)
        if (total > 0) LinearProgressIndicator(progress = { (used.toFloat() / total).coerceIn(0f, 1f) },
            modifier = Modifier.fillMaxWidth())
        val transfer = tvRemoteTransferStatus(cache)
        if (transfer.isNotEmpty()) Text(transfer, style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant)
        if (snapshot.capabilities.optInt("cacheControl") == 0) {
            Text("此 TV 版本仅提供缓存状态", style = MaterialTheme.typography.bodySmall)
        } else {
            val clearing = cache.optBoolean("clearing")
            val presets = listOf(500L, 1024L, 2048L, 4096L, 10240L, 20480L).filter { it in minimum..maximum }
            TvRemoteChoices("缓存上限", limit, presets.map { mib ->
                mib to if (mib < 1024) "$mib MB" else "${mib / 1024} GB"
            }, pending) { save(it) }
            val target = draft.toLongOrNull()?.takeIf { it in minimum..maximum }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                OutlinedTextField(draft, { draft = it.filter(Char::isDigit).take(5) },
                    modifier = Modifier.weight(1f), shape = TvRemoteStyle.shape, singleLine = true,
                    enabled = !pending, isError = draft.isNotEmpty() && target == null,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), label = { Text("自定义上限（MB）") })
                FilewayButton(onClick = { target?.let { save(it) } },
                    enabled = !pending && target != null && target != limit) { Text("应用") }
            }
            if (target == null) Text("请输入 $minimum–$maximum MB", style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error)
            TvRemoteRewind.from(cache)?.let { retention ->
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                TvRewindSettings(retention, pending) { change("app.setPreference", it) }
            }
            TvRemoteExitRetention.from(cache)?.let { retention ->
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                TvExitRetentionSettings(retention, pending) { change("app.setPreference", it) }
            }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilewayOutlinedButton(onClick = { confirm = true }, enabled = !pending && !clearing) { Text("清理 TV 缓存") }
                if (cache.optBoolean("prefetchPaused")) FilewayTextButton(onClick = {
                    change("cache.resume", JSONObject())
                }, enabled = !pending) { Text("恢复预缓冲") }
            }
            if (pending) LinearProgressIndicator(Modifier.fillMaxWidth())
            val message = error ?: cache.optString("error").takeUnless { it.isBlank() || it == "null" }
            message?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        }
    }
    if (confirm) AlertDialog(shape = TvRemoteStyle.shape, onDismissRequest = { confirm = false }, title = { Text("清理 TV 视频缓存？") },
        text = { Text("目标 " + tvName + "，已用 " + readableSize(cache.optLong("usedBytes")) + "。当前播放继续，后台预缓冲暂停。",
            Modifier.verticalScroll(rememberScrollState())) },
        dismissButton = { FilewayTextButton(onClick = { confirm = false }) { Text("取消") } },
        confirmButton = { FilewayTextButton(onClick = {
            confirm = false
            change("cache.clear", JSONObject().put("confirmed", true))
        }) { Text("清理") } })
}

@Composable private fun TvRemoteCacheMinutes(label: String, value: Int, maximum: Int, pending: Boolean,
    allowSame: Boolean = false, save: (Int) -> Unit) {
    var input by remember(value, allowSame) { mutableStateOf(value.toString()) }
    val minutes = input.toIntOrNull()?.takeIf { it in 0..maximum }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        OutlinedTextField(input, { input = it.filter(Char::isDigit) }, Modifier.weight(1f),
            shape = TvRemoteStyle.shape, singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
            enabled = !pending, isError = input.isNotEmpty() && minutes == null, label = { Text(label) })
        FilewayButton(onClick = { minutes?.let(save) }, enabled = !pending && minutes != null && (allowSame || minutes != value)) {
            Text("应用")
        }
    }
    if (minutes == null) Text("请输入 0–$maximum 分钟", style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.error)
}
