package io.github.kkwans.nasfilebrowser.ui

import io.github.kkwans.nasfilebrowser.app.tvOperationFeedback

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.clickable
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.layout
import io.github.kkwans.fileway.design.R as Art
import androidx.compose.ui.semantics.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import io.github.kkwans.nasfilebrowser.ui.designsystem.FilewayGroupedOptionRow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import io.github.kkwans.fileway.remote.RemoteSnapshot
import io.github.kkwans.nasfilebrowser.R
import io.github.kkwans.nasfilebrowser.app.ClientModel
import io.github.kkwans.nasfilebrowser.app.TvControlModel
import io.github.kkwans.nasfilebrowser.data.VideoDecodePolicy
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
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())
        .padding(horizontal = TvRemoteStyle.pageInset, vertical = TvRemoteStyle.gap),
        horizontalAlignment = Alignment.CenterHorizontally) {
        Column(Modifier.widthIn(max = TvRemoteStyle.panelWidth).fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(20.dp)) {
            TvRemoteLocalSettings(model)
            SettingsGroup("电视 · $tvName") {
                TvSettingsSections(model, phone, snapshot, busy, tvName)
            }
        }
    }
}

@Composable
private fun TvSettingsSections(model: TvControlModel, phone: ClientModel, snapshot: RemoteSnapshot,
    busy: Boolean, tvName: String) {
    val preferences = snapshot.content.optJSONObject("preferences") ?: JSONObject()
    val hud = TvRemoteHudPreferences.from(preferences)
    val cache = snapshot.content.optJSONObject("cache")
    val updates = snapshot.content.optJSONObject("updates")
    val scope = rememberCoroutineScope()
    var loadingDeviceInfo by remember { mutableStateOf(false) }
    var deviceInfo by remember { mutableStateOf<String?>(null) }
    var editingUpdateDirectory by rememberSaveable { mutableStateOf(false) }
    var updateDirectoryError by remember { mutableStateOf<String?>(null) }
    val supportsReset = snapshot.capabilities.optInt("preferenceReset") > 0
    val errors = remember { mutableStateMapOf<String, String>() }
    fun send(operation: String, payload: JSONObject = JSONObject()) = model.work {
        val key = payload.optString("section", operation)
        errors.remove(key)
        try {
            model.remoteRequest(snapshot, operation, payload)
        } catch (failure: Exception) {
            errors[key] = tvOperationFeedback(failure, "电视未能完成操作，请重试")
        }
    }
    fun reset(section: String): (() -> Unit)? = if (!supportsReset) null else {
        { send("app.resetPreferences", JSONObject().put("section", section)) }
    }
    @Composable fun toggle(key: String, label: String, fallback: Boolean = false) {
        if (!preferences.has(key)) return
        val (checked, change, error) = rememberTvSetting(model, snapshot, key, preferences.optBoolean(key, fallback))
        TvSettingSwitch(label, checked, !busy, change = change)
        TvSettingError(error)
    }
    @Composable fun slider(key: String, label: String, range: IntRange, unit: String = "", step: Int = 1,
        format: (Int) -> String = { "$it$unit" }) {
        if (!preferences.has(key)) return
        val (value, change, error) = rememberTvSetting(model, snapshot, key, preferences.optInt(key))
        TvSettingSlider(label, value / step, range, !busy, { format(it * step) }) { change(it * step) }
        TvSettingError(error)
    }
    @Composable fun choices(key: String, label: String, options: List<Pair<String, String>>) {
        if (!preferences.has(key)) return
        val (value, change, error) = rememberTvSetting(model, snapshot, key, preferences.optString(key))
        TvRemoteChoices(label, value, options, busy, change = change)
        TvSettingError(error)
    }
    if (listOf("dark", "gridColumns", "safePercent", "fontPercent", "hideHashFolders").any(preferences::has)) {
        TvSettingsGroup("界面与显示", R.drawable.ic_visibility, busy = busy, reset = reset("INTERFACE")) {
            TvSettingError(errors["INTERFACE"])
            toggle("dark", "深色外观")
            slider("fontPercent", "界面字号", 18..23, "%", 5)
            slider("safePercent", "安全边距", 0..8, "%")
            slider("gridColumns", "文件列数", 2..6, " 列")
            toggle("hideHashFolders", "隐藏以 # 开头的文件夹", true)
        }
    }
    if (listOf("motionMode", "speedPercent", "focusPercent", "fadeBackground", "rotateHome", "transparency").any(preferences::has)) {
        TvSettingsGroup("动效与焦点", R.drawable.ic_refresh, busy = busy, reset = reset("MOTION")) {
            TvSettingError(errors["MOTION"])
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
        TvSettingsGroup("播放与遥控", Art.drawable.fileway_ic_monitor, busy = busy, reset = reset("PLAYBACK"),
            resetMessage = "将重置 TV 的遥控操作、播放控件、解码器和播放信息。") {
            TvSettingError(errors["PLAYBACK"])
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
    if (cache != null && cache.length() > 0) TvSettingsGroup("视频缓存", R.drawable.ic_storage,
        "已用 ${readableSize(cache.optLong("usedBytes"))} / ${readableSize(cache.optLong("limitBytes"))}") {
        TvRemoteCacheSettings(model, snapshot, cache, tvName)
    }
    if (snapshot.capabilities.optInt("settingsControl") > 0) TvSettingsGroup("设备与更新", R.drawable.ic_settings,
        updates?.optString("message")?.takeUnless { it.isBlank() || it == "null" }) {
        TvSettingsAction("设备信息", if (loadingDeviceInfo) "正在读取…" else "查看 TV 的系统、解码和显示能力",
            R.drawable.ic_info, enabled = !loadingDeviceInfo) {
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
        TvSettingError(errors["settings.updates"])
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
        deviceInfo?.let { details ->
            TvSettingDetail("设备信息", { deviceInfo = null }) {
                Text(details, Modifier.verticalScroll(rememberScrollState()))
            }
        }
        if (editingUpdateDirectory) {
            val currentDirectory = updates?.optString("directory").orEmpty().takeUnless { it == "null" }.orEmpty()
            var draftDirectory by rememberSaveable { mutableStateOf(currentDirectory) }
            var savingDirectory by remember { mutableStateOf(false) }
            val updating = updates?.optString("phase") in setOf("CHECKING", "PREPARING", "DOWNLOADING", "VERIFYING")
            TvSettingDetail("安装包保存目录", { editingUpdateDirectory = false }, canDismiss = !savingDirectory) {
                Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(bottom = 16.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    val trimmed = draftDirectory.trim()
                    TvSettingField("TV 本地路径", draftDirectory, {
                        draftDirectory = it
                        updateDirectoryError = null
                    }, enabled = !savingDirectory && !updating, valid = trimmed.isNotEmpty(), numeric = false) {
                        if (savingDirectory || updating || trimmed.isEmpty()) return@TvSettingField
                        if (trimmed == currentDirectory) {
                            editingUpdateDirectory = false
                            return@TvSettingField
                        }
                        savingDirectory = true
                        scope.launch {
                            try {
                                model.remoteRequest(snapshot, "settings.updates",
                                    JSONObject().put("action", "setDirectory").put("path", trimmed))
                                editingUpdateDirectory = false
                            } catch (failure: Exception) {
                                updateDirectoryError = tvOperationFeedback(failure, "目录无效或当前无法修改")
                            } finally {
                                savingDirectory = false
                            }
                        }
                    }
                    if (savingDirectory) LinearProgressIndicator(Modifier.fillMaxWidth())
                    val error = when {
                        updating -> "更新结束后可修改目录"
                        trimmed.isEmpty() -> "请输入 TV 本地路径"
                        else -> updateDirectoryError
                    }
                    error?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error) }
                }
            }
        }
    }
    TvSettingDivider(Modifier.padding(start = 48.dp, end = 16.dp))
    val source = phone.tvAuthorizationContext()
    TvSettingsGroup("账号与连接", R.drawable.ic_phone,
        snapshot.content.optJSONObject("session")?.optString("username")?.takeUnless { it.isBlank() || it == "null" }?.let { "已登录 · $it" }) {
        snapshot.content.optJSONObject("session")?.optString("username")
            ?.takeUnless { it.isBlank() || it == "null" }?.let { username ->
            Text("TV 当前登录 · $username",
                style = MaterialTheme.typography.bodyMedium)
        }
        TvSettingsAction("将手机当前账号用于 TV", if (busy) "正在授权…" else "在 TV 上独立登录",
            R.drawable.ic_person, enabled = !busy && source != null, navigation = false) { model.authorize(phone, source) }
        TvSettingsAction("连接另一部手机", "在 TV 上打开连接入口", R.drawable.ic_phone, navigation = false) { send("device.enablePairing") }
        TvSettingError(errors["device.enablePairing"])
    }
}

@Composable
private fun TvSettingsAction(
    title: String, subtitle: String?, icon: Int, enabled: Boolean = true,
    navigation: Boolean = true, menu: Boolean = false, action: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val detail = if (enabled) colors.onSurfaceVariant else colors.outline
    Row(Modifier.fillMaxWidth().clip(TvRemoteStyle.shape)
        .clickable(enabled = enabled, role = Role.Button, onClick = action)
        .heightIn(min = 56.dp).padding(horizontal = if (menu) 16.dp else 0.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        FilewayIcon(icon, null, Modifier.size(20.dp), tint = if (menu) colors.primary else detail)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(title, style = MaterialTheme.typography.bodyMedium, color = if (enabled) colors.onSurface else detail)
            if (subtitle != null) Text(subtitle, style = MaterialTheme.typography.bodySmall, color = detail,
                maxLines = if (navigation) 2 else Int.MAX_VALUE, overflow = TextOverflow.Ellipsis)
        }
        if (navigation) FilewayIcon(R.drawable.ic_arrow_forward, null, Modifier.size(18.dp), tint = detail)
    }
}

@Composable
private fun TvSettingsGroup(
    title: String, icon: Int, summary: String? = null, busy: Boolean = false, reset: (() -> Unit)? = null,
    resetMessage: String = "将重置 TV 上本组的全部设置，其他分组保持不变。",
    content: @Composable ColumnScope.() -> Unit,
) {
    var open by rememberSaveable { mutableStateOf(false) }
    TvSettingsAction(title, summary, icon, menu = true) { open = true }
    if (!open) return
    var confirming by remember { mutableStateOf(false) }
    val pane = remember { TvSettingsPane() }
    val page = pane.page
    FileOperationSheet(page?.title ?: title, page?.back ?: { open = false },
        canDismiss = page?.canDismiss ?: true, back = page != null, backDescription = "返回上一级",
        headerActions = if (reset == null || page != null) null else ({
            FilewayTextButton(onClick = { confirming = true }, enabled = !busy) { Text("恢复默认") }
        })) {
        // Keep scroll position and live TV edit state while the group is off screen.
        val visibility = if (page == null) Modifier else Modifier.layout { _, _ -> layout(0, 0) {} }
        CompositionLocalProvider(LocalTvSettingsPane provides pane) {
            Column(visibility.fillMaxWidth().verticalScroll(rememberScrollState()).padding(bottom = 16.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp), content = content)
        }
        if (page != null) page.body(this)
    }
    if (confirming && reset != null) FilewayAlertDialog(
        shape = TvRemoteStyle.shape,
        onDismissRequest = { confirming = false },
        title = { Text("恢复「$title」默认设置？") },
        text = { Text(resetMessage) },
        dismissButton = { FilewayTextButton(onClick = { confirming = false }) { Text("取消") } },
        confirmButton = { FilewayTextButton(enabled = !busy, onClick = { confirming = false; reset() }) { Text("恢复默认") } },
    )
}

@Composable
internal fun TvSettingSwitch(label: String, value: Boolean, enabled: Boolean, icon: Int? = null, change: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().clip(TvRemoteStyle.shape)
        .toggleable(value, enabled = enabled, role = Role.Switch, onValueChange = change)
        .heightIn(min = if (icon != null) 56.dp else 48.dp)
        .padding(horizontal = if (icon != null) 16.dp else 0.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        if (icon != null) FilewayIcon(icon, null, Modifier.size(20.dp), tint = MaterialTheme.colorScheme.primary)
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
private fun TvCacheChoice(
    title: String, selected: Long?, finite: Long, range: LongRange, unit: String,
    options: List<Pair<Long?, String>>, pending: Boolean, fieldLabel: String = title, save: (Long?) -> Unit,
) {
    val current = if (selected == null) "永久" else options.firstOrNull { it.first == selected }
        ?.second?.substringAfter(" · ") ?: "$selected $unit"
    var open by rememberSaveable { mutableStateOf(false) }
    TvSettingValue(title, current, !pending) { open = true }
    if (!open) return
    var editing by rememberSaveable { mutableStateOf(false) }
    var input by rememberSaveable { mutableStateOf(finite.toString()) }
    TvSettingDetail(if (editing) "$title（$unit）" else title, {
        if (editing) editing = false else open = false
    }) {
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(bottom = 12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (editing) {
                val target = input.toLongOrNull()?.takeIf { it in range }
                TvSettingField(fieldLabel, input, { input = it }, !pending,
                    valid = target != null, numeric = true) {
                    if (target != null && !pending) {
                        if (target != selected) save(target)
                        open = false
                    }
                }
                if (target == null && input.isNotEmpty()) TvSettingError("请输入 ${range.first}–${range.last} $unit 的整数")
            } else {
                Column(Modifier.fillMaxWidth().clip(MaterialTheme.shapes.medium).selectableGroup()) {
                    options.forEach { (next, label) ->
                        FilewayGroupedOptionRow(label, selected = selected == next, enabled = !pending, showDivider = true) {
                            if (selected != next) save(next)
                            open = false
                        }
                    }
                    val custom = options.none { it.first == selected }
                    FilewayGroupedOptionRow(if (custom) "自定义 · $current" else "自定义（$unit）",
                        selected = custom, enabled = !pending) { editing = true }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable private fun TvRemoteCacheSettings(model: TvControlModel, snapshot: RemoteSnapshot, cache: JSONObject,
    tvName: String) {
    val limit = cache.optLong("limitBytes") / 1_048_576
    val minimum = cache.optLong("minMiB", 500)
    val maximum = cache.optLong("maxMiB", 20_480)
    var confirm by remember { mutableStateOf(false) }
    var pending by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var failedKey by remember { mutableStateOf("") }
    @Composable fun showError(vararg keys: String) {
        if (failedKey in keys) error?.let { Text(it, color = MaterialTheme.colorScheme.error,
            style = MaterialTheme.typography.bodySmall) }
    }
    fun change(operation: String, payload: JSONObject) = model.work {
        if (pending) return@work
        pending = true
        error = null
        try { model.remoteRequest(snapshot, operation, payload) }
        catch (failure: Exception) {
            failedKey = payload.optString("key", operation)
            error = tvOperationFeedback(failure, "TV 缓存操作未完成")
        }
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
            TvCacheChoice("缓存上限", limit, limit, minimum..maximum, "MB", presets.map { mib ->
                mib to if (mib < 1024) "$mib MB" else "${mib / 1024} GB"
            }, pending) { it?.let { mib -> save(mib) } }
            showError("cacheMiB")
            TvRemoteRewind.from(cache)?.let { retention ->
                val options = buildList<Pair<Long?, String>> {
                    add(0L to "0 分钟 · 不保留回退")
                    for (minutes in listOf(1L, 2L, 5L, 10L)) add(minutes to "$minutes 分钟")
                    if (retention.forever != null) add(null to "永久 · 播放期间不清理")
                }
                TvCacheChoice("播放中回退保留", retention.selectedMinutes?.toLong(), retention.minutes.toLong(),
                    0L..30L, "分钟", options, pending, fieldLabel = "回退保留时间") {
                    change("app.setPreference", retention.payload(it?.toInt()))
                }
                showError("cacheRewindMinutes", "cacheRewindForever")
            }
            TvRemoteExitRetention.from(cache)?.let { retention ->
                val options = buildList<Pair<Long?, String>> {
                    add(0L to "0 分钟 · 立即到期")
                    add(30L to "30 分钟")
                    if (retention.forever != null) add(null to "永久 · 不按时间清理")
                }
                TvCacheChoice("退出后保留", retention.selectedMinutes?.toLong(), retention.minutes.toLong(),
                    0L..TvRemoteExitRetention.MAX_MINUTES.toLong(), "分钟", options, pending, fieldLabel = "退出后保留时间") {
                    change("app.setPreference", retention.payload(it?.toInt()))
                }
                showError("cacheExitMinutes", "cacheExitForever")
            }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilewayOutlinedButton(onClick = { confirm = true }, enabled = !pending && !clearing) { Text("清理 TV 缓存") }
                if (cache.optBoolean("prefetchPaused")) FilewayTextButton(onClick = {
                    change("cache.resume", JSONObject())
                }, enabled = !pending) { Text("恢复预缓冲") }
            }
            if (pending) LinearProgressIndicator(Modifier.fillMaxWidth())
            showError("cache.clear", "cache.resume")
            val message = cache.optString("error").takeUnless { it.isBlank() || it == "null" || it == error }
            message?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        }
    }
    if (confirm) FilewayAlertDialog(shape = TvRemoteStyle.shape, onDismissRequest = { confirm = false }, title = { Text("清理 TV 视频缓存？") },
        text = { Text("目标 " + tvName + "，已用 " + readableSize(cache.optLong("usedBytes")) + "。当前播放继续，后台预缓冲暂停。",
            Modifier.verticalScroll(rememberScrollState())) },
        dismissButton = { FilewayTextButton(onClick = { confirm = false }) { Text("取消") } },
        confirmButton = { FilewayTextButton(onClick = {
            confirm = false
            change("cache.clear", JSONObject().put("confirmed", true))
        }) { Text("清理") } })
}
