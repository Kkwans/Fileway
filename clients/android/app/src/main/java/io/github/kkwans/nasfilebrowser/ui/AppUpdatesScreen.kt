package io.github.kkwans.nasfilebrowser.ui

import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.kkwans.nasfilebrowser.BuildConfig
import io.github.kkwans.nasfilebrowser.R
import io.github.kkwans.nasfilebrowser.app.ClientModel
import io.github.kkwans.nasfilebrowser.update.*
import io.github.kkwans.nasfilebrowser.ui.adaptive.FilewaySplitWorkspace
import io.github.kkwans.nasfilebrowser.ui.adaptive.LocalFilewayWindowLayout
import io.github.kkwans.nasfilebrowser.ui.adaptive.SplitPaneMath
import io.github.kkwans.nasfilebrowser.ui.adaptive.SplitPaneSpec
import io.github.kkwans.nasfilebrowser.ui.adaptive.rememberFilewaySplitWorkspaceState
import io.github.kkwans.nasfilebrowser.ui.designsystem.FilewaySettingsCard
import io.github.kkwans.nasfilebrowser.ui.designsystem.FilewayTopAppBar
import kotlinx.coroutines.launch

@Composable internal fun AppUpdatesScreen(model: ClientModel, onBack: () -> Unit = { model.back() }) {
    val context = LocalContext.current
    val updates = model.updates
    val state by updates.state.collectAsStateWithLifecycle()
    val history by updates.history.collectAsStateWithLifecycle()
    LaunchedEffect(updates) { updates.loadHistory() }
    val installer = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { }
    fun install() = updates.install { installer.launch(it) }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        if (context.packageManager.canRequestPackageInstalls()) install() else updates.installPermissionDenied()
    }
    AppUpdateContent(state, back = onBack, check = updates::check, download = updates::download, cancel = updates::cancel,
        install = {
            if (context.packageManager.canRequestPackageInstalls()) install()
            else try { permission.launch(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${context.packageName}"))) }
            catch (_: Exception) { updates.installPermissionDenied() }
        }, select = updates::select, history = history, retryHistory = { updates.loadHistory(force = true) })
}

/** Inherits the native settings palette and hierarchy; release notes stay readable. */
@Composable internal fun AppUpdateContent(state: UpdateState, back: () -> Unit, check: () -> Unit, download: () -> Unit,
    cancel: () -> Unit, install: () -> Unit, select: (Long) -> Unit = {}, history: ReleaseHistoryState = ReleaseHistoryState(), retryHistory: () -> Unit = {}) {
    val colors = MaterialTheme.colorScheme
    val layout = LocalFilewayWindowLayout.current
    val candidate = state.update?.release
    var selectedTag by rememberSaveable { mutableStateOf<String?>(null) }
    val reading = remember(history.releases, candidate, selectedTag) {
        ReleaseReading(history.releases, BuildConfig.VERSION_NAME, candidate, selectedTag)
    }
    // A failed shared request already has a retry in the controls. Do not present a second
    // retry that would reload only the notes and leave the check in its failed state.
    val checkFailed = state.phase == UpdatePhase.FAILED && candidate == null && history.message != null
    val listState = rememberLazyListState()
    val detailState = rememberLazyListState()
    val scope = rememberCoroutineScope()
    val spec = SplitPaneSpec(defaultRatio = 0.36f, minLeftDp = 288f, minRightDp = 380f)
    val navBottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    Scaffold(
        containerColor = colors.background,
        contentWindowInsets = WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal),
        topBar = {
            Box(Modifier.statusBarsPadding()) {
                FilewayTopAppBar("检查更新", null, R.drawable.ic_arrow_back, "返回", back)
            }
        },
    ) { insets ->
        BoxWithConstraints(
            Modifier.fillMaxSize().padding(insets).consumeWindowInsets(insets),
            contentAlignment = Alignment.TopCenter,
        ) {
            val dual = layout.useDualPane && maxWidth >= SplitPaneMath.minimumSplitWidthDp(spec).dp
            val entries = remember(reading) {
                if (reading.installed == null && reading.records.isNotEmpty()) listOf(null) + reading.records
                else reading.records
            }
            val controls: @Composable () -> Unit = {
                LazyColumn(
                    Modifier.widthIn(max = if (dual) maxWidth else layout.formMaxWidth).fillMaxSize()
                        .semantics { contentDescription = if (dual) "应用更新控制面板" else "应用更新内容" },
                    state = listState,
                    contentPadding = PaddingValues(start = 16.dp, top = 16.dp, end = 16.dp, bottom = 24.dp + navBottom),
                ) {
                    item("summary") {
                        FilewaySettingsCard(Modifier.fillMaxWidth(), shape = RoundedCornerShape(12.dp)) {
                            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                                UpdateVersionSummary(state, reading.localCandidate && !history.cached && !history.loading)
                                UpdateStatusBlock(state) { id ->
                                    selectedTag = state.choices.firstOrNull { it.asset.id == id }?.release?.tag
                                    select(id)
                                    if (dual) scope.launch { detailState.scrollToItem(0) }
                                }
                                UpdateActionButtonsBlock(
                                    state = state,
                                    check = {
                                        if (selectedTag == null && candidate != null) selectedTag = candidate.tag
                                        check()
                                    },
                                    download = download,
                                    cancel = cancel,
                                    install = install,
                                    modifier = Modifier.fillMaxWidth(),
                                )
                            }
                        }
                    }
                    if (!dual) item("notes") {
                        Spacer(Modifier.height(16.dp))
                        ReleaseDetails(reading, history, checkFailed, retryHistory)
                    }
                    if (entries.isNotEmpty()) {
                        item("records") {
                            Text("更新记录", Modifier.padding(top = 20.dp, bottom = 8.dp),
                                style = MaterialTheme.typography.titleSmall, color = colors.onSurfaceVariant)
                        }
                        itemsIndexed(entries, key = { _, release -> release?.tag ?: "installed" }) { index, release ->
                            ReleaseRecordRow(
                                release, installed = release?.tag == reading.installed?.tag,
                                candidate = release != null && release.tag == candidate?.tag,
                                selected = release?.tag == reading.selected?.tag,
                                first = index == 0, last = index == entries.lastIndex,
                            ) {
                                selectedTag = release?.tag.orEmpty()
                                scope.launch {
                                    if (dual) detailState.scrollToItem(0) else listState.scrollToItem(1)
                                }
                            }
                        }
                    }
                }
            }
            if (dual) {
                FilewaySplitWorkspace(
                    state = rememberFilewaySplitWorkspaceState(sceneKey = "app_updates", spec = spec),
                    listPane = controls,
                    detailPane = {
                        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
                            LazyColumn(
                                Modifier.widthIn(max = layout.readerMaxWidth).fillMaxSize()
                                    .semantics { contentDescription = "应用更新内容" },
                                state = detailState,
                                contentPadding = PaddingValues(start = 16.dp, top = 16.dp, end = 24.dp, bottom = 24.dp + navBottom),
                            ) {
                                item("notes") {
                                    Text("更新说明", Modifier.padding(bottom = 8.dp),
                                        style = MaterialTheme.typography.titleSmall, color = colors.onSurfaceVariant)
                                    ReleaseDetails(reading, history, checkFailed, retryHistory)
                                }
                            }
                        }
                    },
                )
            } else controls()
        }
    }
}

@Composable private fun UpdateVersionSummary(state: UpdateState, localCandidate: Boolean) {
    val colors = MaterialTheme.colorScheme
    val installed = BuildConfig.VERSION_NAME
    val label = when (state.phase) {
        UpdatePhase.IDLE -> "尚未检查"
        UpdatePhase.RESTORING -> state.status.ifEmpty { "正在恢复更新" }
        UpdatePhase.CHECKING -> "正在检查"
        UpdatePhase.CURRENT -> if (localCandidate) "本地候选" else "已是最新版本"
        UpdatePhase.AVAILABLE -> "发现新版本"
        UpdatePhase.DOWNLOADING -> "正在下载"
        UpdatePhase.VERIFYING -> "正在核对"
        UpdatePhase.READY -> "等待安装"
        UpdatePhase.FAILED -> "更新未完成"
    }
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Box(Modifier.size(48.dp).clip(RoundedCornerShape(12.dp))) {
            Image(painterResource(R.drawable.ic_launcher_background), null, Modifier.fillMaxSize())
            Image(painterResource(R.drawable.ic_launcher_foreground), null, Modifier.fillMaxSize().scale(1.5f))
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text("Fileway $installed", style = MaterialTheme.typography.titleLarge.copy(fontFeatureSettings = "tnum"))
            val channel = if (installed.contains("preview")) "预览版" else "正式版"
            Text("$channel · $label", style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant)
        }
    }
    state.update?.release?.let { release ->
        if (state.phase != UpdatePhase.AVAILABLE || state.choices.size <= 1) {
            Text("${release.displayVersion} · ${release.channelName}", color = colors.primary, style = MaterialTheme.typography.titleMedium)
        }
    }
}

private val AppRelease.channelName: String get() = if (preview) "预览版" else "正式版"

@Composable private fun ReleaseDetails(reading: ReleaseReading, history: ReleaseHistoryState, checkFailed: Boolean, retry: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val release = reading.selected
    val message = history.message
    if (!checkFailed && (message != null || history.loading && history.cached)) {
        Row(Modifier.fillMaxWidth().padding(bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(message ?: "正在刷新缓存记录…", Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium,
                color = colors.onSurfaceVariant)
            if (message != null) FilewayTextButton(retry, enabled = !history.loading, modifier = Modifier.heightIn(min = 48.dp)) {
                Text("重试读取")
            }
        }
    }
    if (release != null) {
        key(release.tag, release.notes) { ReleaseNotesCard(release, reading.previous) }
    } else if (message == null || reading.records.isNotEmpty()) {
        FilewaySettingsCard(Modifier.fillMaxWidth(), shape = RoundedCornerShape(12.dp), contentPadding = PaddingValues(20.dp)) {
            Text("版本 ${BuildConfig.VERSION_NAME}", style = MaterialTheme.typography.titleMedium)
            Spacer(Modifier.height(8.dp))
            val hint = when {
                history.cached -> "缓存中没有当前版本的说明"
                history.loading -> "正在读取版本记录…"
                message != null -> "已读取的记录中没有当前版本的说明"
                reading.localCandidate -> "本地候选，暂无公开说明"
                else -> "当前版本暂无公开说明"
            }
            Text(hint, style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant)
        }
    }
}

@Composable private fun ReleaseRecordRow(
    release: AppRelease?, installed: Boolean, candidate: Boolean, selected: Boolean,
    first: Boolean, last: Boolean, onClick: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val top = if (first) 12.dp else 0.dp
    val bottom = if (last) 12.dp else 0.dp
    val detail = remember(release) {
        if (release == null) "本机安装" else {
            val headline = release.notes.lineSequence().map { it.trim().trimStart('#', '*', '-', ' ') }
                .firstOrNull { it.isNotBlank() }?.take(120)
            "${release.channelName} · ${headline ?: "未提供说明"}"
        }
    }
    Surface(
        shape = RoundedCornerShape(top, top, bottom, bottom),
        color = if (selected) colors.primaryContainer else colors.surface,
    ) {
        Column(Modifier.fillMaxWidth().selectable(selected, role = Role.RadioButton, onClick = onClick)) {
            Row(Modifier.fillMaxWidth().heightIn(min = 64.dp).padding(horizontal = 16.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                val foreground = if (selected) colors.onPrimaryContainer else colors.onSurface
                FilewayIcon(R.drawable.ic_history, null, Modifier.size(20.dp), tint = if (selected) foreground else colors.primary)
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(release?.displayVersion ?: BuildConfig.VERSION_NAME, color = foreground,
                        style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold, fontFeatureSettings = "tnum"))
                    Text(detail, color = if (selected) foreground else colors.onSurfaceVariant,
                        style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                if (installed || candidate) Text(if (installed) "当前版本" else "可更新",
                    color = if (selected) foreground else colors.primary, style = MaterialTheme.typography.labelMedium)
            }
            if (!last) HorizontalDivider(color = colors.outlineVariant.copy(alpha = 0.45f), thickness = 0.5.dp)
        }
    }
}

@Composable private fun UpdateActionButtonsBlock(
    state: UpdateState,
    check: () -> Unit,
    download: () -> Unit,
    cancel: () -> Unit,
    install: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val update = state.update
    Column(
        modifier,
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        when (state.phase) {
            UpdatePhase.AVAILABLE -> {
                FilewayButton(onClick = download, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
                    FilewayIcon(R.drawable.ic_download, null, Modifier.size(20.dp))
                    Spacer(Modifier.width(8.dp))
                    Text("下载更新 · ${readableSize(update?.asset?.size ?: 0)}")
                }
                FilewayTextButton(onClick = check, modifier = Modifier.heightIn(min = 48.dp)) { Text("重新检查更新") }
            }
            UpdatePhase.READY -> {
                FilewayButton(onClick = install, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) { Text("安装更新") }
                FilewayTextButton(onClick = cancel, modifier = Modifier.heightIn(min = 48.dp)) { Text("删除安装包") }
            }
            UpdatePhase.FAILED -> {
                if (update != null) {
                    FilewayButton(onClick = download, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) { Text("重新下载") }
                    FilewayTextButton(onClick = check, modifier = Modifier.heightIn(min = 48.dp)) { Text("重新检查更新") }
                } else {
                    FilewayButton(onClick = check, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) { Text("重试检查") }
                }
            }
            UpdatePhase.DOWNLOADING -> FilewayTextButton(onClick = cancel, modifier = Modifier.heightIn(min = 48.dp)) { Text("取消下载") }
            UpdatePhase.IDLE, UpdatePhase.CURRENT -> FilewayButton(onClick = check, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) { Text("检查更新") }
            else -> Unit
        }
    }
}

@Composable private fun UpdateStatusBlock(
    state: UpdateState,
    select: (Long) -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val update = state.update
    when (state.phase) {
        UpdatePhase.CHECKING -> UpdateCheckingProgress(state.status)
        UpdatePhase.VERIFYING -> Text("正在核对版本、包名和签名", style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant)
        UpdatePhase.DOWNLOADING -> {
            val fraction = if (state.total > 0) (state.bytes.toDouble() / state.total).toFloat().coerceIn(0f, 0.99f) else 0f
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text(
                    if (state.total > 0) "${readableSize(state.bytes)} / ${readableSize(state.total)}" else "已下载 ${readableSize(state.bytes)}",
                    style = MaterialTheme.typography.bodyMedium.copy(fontFeatureSettings = "tnum"),
                )
                if (state.total > 0) {
                    Text(
                        "${(fraction * 100).toInt()}%",
                        style = MaterialTheme.typography.labelLarge.copy(fontFeatureSettings = "tnum"),
                        color = colors.primary,
                    )
                }
            }
            if (state.total > 0) {
                LinearProgressIndicator(
                    progress = { fraction },
                    modifier = Modifier.fillMaxWidth().semantics { contentDescription = "更新下载进度" },
                    trackColor = colors.outlineVariant,
                    gapSize = 0.dp,
                    drawStopIndicator = {},
                )
            } else {
                LinearProgressIndicator(Modifier.fillMaxWidth().semantics { contentDescription = "更新下载进度" })
            }
            Text(state.status, style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant)
        }
        UpdatePhase.READY -> Text("将通过系统覆盖安装，已有账号、文件与设置保留。", style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant)
        else -> Unit
    }
    state.error?.let { Text(it, color = colors.error, style = MaterialTheme.typography.bodyMedium) }
    if (state.phase == UpdatePhase.IDLE || state.phase == UpdatePhase.CURRENT || state.phase == UpdatePhase.AVAILABLE) {
        if (state.status.isNotEmpty()) Text(state.status, style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant)
    }
    if (update != null && state.phase == UpdatePhase.AVAILABLE && state.choices.size > 1) {
        Column(Modifier.selectableGroup(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            state.choices.forEachIndexed { index, choice ->
                io.github.kkwans.nasfilebrowser.ui.designsystem.FilewaySelectionRow(
                    choice.release.displayVersion,
                    subtitle = "${if (choice.release.preview) "预览版" else "正式版"} · ${readableSize(choice.asset.size)}${if (index == 0) " · 推荐" else ""}",
                    selected = update.asset.id == choice.asset.id,
                ) { select(choice.asset.id) }
            }
        }
    }
}

@Composable
private fun UpdateCheckingProgress(status: String) {
    val colors = MaterialTheme.colorScheme
    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            CircularProgressIndicator(
                modifier = Modifier.size(14.dp),
                strokeWidth = 2.dp,
                color = colors.primary,
            )
            Text(
                text = status.ifBlank { "正在检查更新…" },
                style = MaterialTheme.typography.bodyMedium,
                color = colors.onSurfaceVariant,
            )
        }
        LinearProgressIndicator(
            modifier = Modifier
                .fillMaxWidth()
                .height(3.dp)
                .clip(CircleShape)
                .semantics { contentDescription = "检查更新进度" },
            color = colors.primary,
            trackColor = colors.outlineVariant.copy(alpha = 0.45f),
        )
    }
}
