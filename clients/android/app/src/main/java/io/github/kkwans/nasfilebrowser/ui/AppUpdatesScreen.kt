package io.github.kkwans.nasfilebrowser.ui

import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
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
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.kkwans.nasfilebrowser.BuildConfig
import io.github.kkwans.nasfilebrowser.R
import io.github.kkwans.nasfilebrowser.app.ClientModel
import io.github.kkwans.nasfilebrowser.ui.adaptive.FilewaySplitWorkspace
import io.github.kkwans.nasfilebrowser.ui.adaptive.LocalFilewayWindowLayout
import io.github.kkwans.nasfilebrowser.ui.adaptive.SplitPaneMath
import io.github.kkwans.nasfilebrowser.ui.adaptive.SplitPaneSpec
import io.github.kkwans.nasfilebrowser.ui.adaptive.rememberFilewaySplitWorkspaceState
import io.github.kkwans.nasfilebrowser.ui.designsystem.FilewaySettingsCard
import io.github.kkwans.nasfilebrowser.ui.designsystem.FilewayTheme
import io.github.kkwans.nasfilebrowser.ui.designsystem.FilewayTopAppBar
import io.github.kkwans.nasfilebrowser.update.*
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
    AppUpdateContent(
        state,
        back = onBack,
        check = updates::check,
        download = updates::download,
        cancel = updates::cancel,
        install = {
            if (context.packageManager.canRequestPackageInstalls()) install()
            else try { permission.launch(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${context.packageName}"))) }
            catch (_: Exception) { updates.installPermissionDenied() }
        },
        select = updates::select,
        history = history,
        retryHistory = { updates.loadHistory(force = true) },
    )
}

/** Clean, compact updates page with zero verbose copy, anti-flash verifying, and collapsible history. */
@Composable internal fun AppUpdateContent(
    state: UpdateState,
    back: () -> Unit,
    check: () -> Unit,
    download: () -> Unit,
    cancel: () -> Unit,
    install: () -> Unit,
    select: (Long) -> Unit = {},
    history: ReleaseHistoryState = ReleaseHistoryState(),
    retryHistory: () -> Unit = {},
) {
    val colors = MaterialTheme.colorScheme
    val layout = LocalFilewayWindowLayout.current
    val candidate = state.update?.release
    var selectedTag by rememberSaveable { mutableStateOf<String?>(null) }
    var recordsExpanded by rememberSaveable { mutableStateOf(false) }
    val reading = remember(history.releases, candidate, selectedTag) {
        ReleaseReading(history.releases, BuildConfig.VERSION_NAME, candidate, selectedTag)
    }
    val checkFailed = state.phase == UpdatePhase.FAILED && candidate == null && history.message != null
    val listState = rememberLazyListState()
    val detailState = rememberLazyListState()
    val scope = rememberCoroutineScope()
    val spec = SplitPaneSpec(defaultRatio = 0.36f, minLeftDp = 288f, minRightDp = 380f)
    val navBottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    val showVerifying = rememberAntiFlashVisible(
        active = state.phase == UpdatePhase.VERIFYING,
        showDelayMs = 200L,
        minShowMs = 400L,
    )
    val showChecking = rememberAntiFlashVisible(
        active = state.phase == UpdatePhase.CHECKING,
        showDelayMs = 150L,
        minShowMs = 360L,
    )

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
                    contentPadding = PaddingValues(start = 16.dp, top = 12.dp, end = 16.dp, bottom = 24.dp + navBottom),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    item("summary") {
                        FilewaySettingsCard(Modifier.fillMaxWidth(), shape = RoundedCornerShape(14.dp)) {
                            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                                UpdateVersionSummary(
                                    state = state,
                                    localCandidate = reading.localCandidate && !history.cached && !history.loading,
                                    showChecking = showChecking,
                                )
                                UpdateStatusBlock(
                                    state = state,
                                    showChecking = showChecking,
                                    showVerifying = showVerifying,
                                    select = { id ->
                                        selectedTag = state.choices.firstOrNull { it.asset.id == id }?.release?.tag
                                        select(id)
                                        if (dual) scope.launch { detailState.scrollToItem(0) }
                                    },
                                )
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
                    if (!dual) {
                        item("notes") {
                            ReleaseDetails(reading, history, checkFailed, retryHistory)
                        }
                    }
                    if (entries.isNotEmpty()) {
                        item("records-collapsible") {
                            CollapsibleReleaseRecordsCard(
                                entries = entries,
                                reading = reading,
                                candidateTag = candidate?.tag,
                                expanded = recordsExpanded,
                                onToggle = { recordsExpanded = !recordsExpanded },
                                onSelect = { release ->
                                    selectedTag = release?.tag.orEmpty()
                                    scope.launch {
                                        if (dual) detailState.scrollToItem(0) else listState.animateScrollToItem(1)
                                    }
                                },
                            )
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
                                contentPadding = PaddingValues(start = 16.dp, top = 12.dp, end = 24.dp, bottom = 24.dp + navBottom),
                                verticalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                item("notes") {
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

@Composable private fun UpdateVersionSummary(
    state: UpdateState,
    localCandidate: Boolean,
    showChecking: Boolean,
) {
    val colors = MaterialTheme.colorScheme
    val installed = BuildConfig.VERSION_NAME
    val channel = if (installed.contains("preview")) "预览版" else "正式版"
    val statusPill: Pair<String, Color>? = when (state.phase) {
        UpdatePhase.CHECKING -> if (showChecking) "检查中" to colors.primary else null
        UpdatePhase.CURRENT -> (if (localCandidate) "本地候选" else "已是最新") to FilewayTheme.status.success
        UpdatePhase.AVAILABLE -> "有新版本" to colors.primary
        UpdatePhase.DOWNLOADING -> "下载中" to colors.primary
        UpdatePhase.VERIFYING, UpdatePhase.READY -> "待安装" to colors.primary
        UpdatePhase.FAILED -> "未完成" to colors.error
        UpdatePhase.RESTORING -> "恢复中" to colors.primary
        UpdatePhase.IDLE -> null
    }
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Box(Modifier.size(44.dp).clip(RoundedCornerShape(11.dp))) {
            Image(painterResource(R.drawable.ic_launcher_background), null, Modifier.fillMaxSize())
            Image(painterResource(R.drawable.ic_launcher_foreground), null, Modifier.fillMaxSize().scale(1.5f))
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                text = "Fileway $installed",
                style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold, fontFeatureSettings = "tnum"),
                color = colors.onSurface,
            )
            Text(
                text = channel,
                style = MaterialTheme.typography.labelSmall,
                color = colors.onSurfaceVariant,
            )
        }
        statusPill?.let { (pillText, pillTint) ->
            Surface(
                shape = CircleShape,
                color = pillTint.copy(alpha = 0.12f),
            ) {
                Text(
                    text = pillText,
                    style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Medium),
                    color = pillTint,
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                )
            }
        }
    }
    state.update?.let { update ->
        if (state.phase != UpdatePhase.AVAILABLE || state.choices.size <= 1) {
            Surface(
                shape = RoundedCornerShape(10.dp),
                color = colors.primaryContainer.copy(alpha = 0.48f),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 9.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        text = "${update.release.displayVersion} · ${update.release.channelName}",
                        style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold, fontFeatureSettings = "tnum"),
                        color = colors.primary,
                    )
                    if (update.asset.size > 0) {
                        Text(
                            text = readableSize(update.asset.size),
                            style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                            color = colors.onSurfaceVariant,
                        )
                    }
                }
            }
        }
    }
}

private val AppRelease.channelName: String get() = if (preview) "预览版" else "正式版"

@Composable private fun ReleaseDetails(reading: ReleaseReading, history: ReleaseHistoryState, checkFailed: Boolean, retry: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val release = reading.selected
    val message = history.message
    if (!checkFailed && (message != null || (history.loading && history.cached))) {
        Row(Modifier.fillMaxWidth().padding(bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(
                message ?: "正在刷新记录…",
                Modifier.weight(1f),
                style = MaterialTheme.typography.bodySmall,
                color = colors.onSurfaceVariant,
            )
            if (message != null) FilewayTextButton(retry, enabled = !history.loading, modifier = Modifier.heightIn(min = 40.dp)) {
                Text("重试")
            }
        }
    }
    if (release != null) {
        key(release.tag, release.notes) { ReleaseNotesCard(release, reading.previous) }
    } else if (message == null || reading.records.isNotEmpty()) {
        FilewaySettingsCard(Modifier.fillMaxWidth(), shape = RoundedCornerShape(14.dp), contentPadding = PaddingValues(16.dp)) {
            Text(
                "版本 ${BuildConfig.VERSION_NAME}",
                style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold, fontFeatureSettings = "tnum"),
            )
            Spacer(Modifier.height(4.dp))
            val hint = when {
                history.cached -> "缓存中暂无当前版本说明"
                history.loading -> "正在读取版本记录…"
                message != null -> "未找到当前版本说明"
                reading.localCandidate -> "本地候选，暂无公开说明"
                else -> "暂无公开说明"
            }
            Text(hint, style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
        }
    }
}

@Composable private fun CollapsibleReleaseRecordsCard(
    entries: List<AppRelease?>,
    reading: ReleaseReading,
    candidateTag: String?,
    expanded: Boolean,
    onToggle: () -> Unit,
    onSelect: (AppRelease?) -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val arrowRotation by animateFloatAsState(
        targetValue = if (expanded) 180f else 0f,
        animationSpec = tween(220),
        label = "recordsChevron",
    )
    FilewaySettingsCard(Modifier.fillMaxWidth(), shape = RoundedCornerShape(14.dp)) {
        Column(Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier.fillMaxWidth()
                    .clickable(role = Role.Button, onClick = onToggle)
                    .padding(horizontal = 16.dp, vertical = 13.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                FilewayIcon(R.drawable.ic_history, null, Modifier.size(18.dp), tint = colors.primary)
                Text(
                    text = "更新记录",
                    style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                    color = colors.onSurface,
                    modifier = Modifier.weight(1f),
                )
                Text(
                    text = "${entries.size} 个版本",
                    style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                    color = colors.onSurfaceVariant,
                )
                FilewayIcon(
                    R.drawable.ic_expand_more,
                    if (expanded) "收起更新记录" else "展开更新记录",
                    Modifier.size(18.dp).rotate(arrowRotation),
                    tint = colors.onSurfaceVariant,
                )
            }
            AnimatedVisibility(
                visible = expanded,
                enter = expandVertically(tween(220)) + fadeIn(tween(180)),
                exit = shrinkVertically(tween(180)) + fadeOut(tween(140)),
            ) {
                Column(Modifier.fillMaxWidth().selectableGroup()) {
                    HorizontalDivider(color = colors.outlineVariant.copy(alpha = 0.45f), thickness = 0.5.dp)
                    entries.forEachIndexed { index, release ->
                        ReleaseRecordRow(
                            release = release,
                            installed = release?.tag == reading.installed?.tag,
                            candidate = release != null && release.tag == candidateTag,
                            selected = release?.tag == reading.selected?.tag,
                            last = index == entries.lastIndex,
                            onClick = { onSelect(release) },
                        )
                    }
                }
            }
        }
    }
}

private fun releaseHeadlineSummary(release: AppRelease?): String {
    if (release == null) return "本机安装"
    val cleanLines = release.notes
        .removePrefix("\uFEFF")
        .lineSequence()
        .map { raw ->
            raw.trim()
                .trimStart('#', '*', '-', '•', '>', ' ')
                .replace("**", "")
                .replace("`", "")
                .trim()
        }
        .filter { it.isNotBlank() }
        .filterNot { line ->
            val lower = line.lowercase()
            lower.startsWith("fileway android v") ||
                lower == "更新内容" ||
                lower == "更新日志" ||
                lower == "release notes" ||
                lower == "changes"
        }
    val headline = cleanLines.firstOrNull()?.take(80)
    return if (headline != null) "${release.channelName} · $headline" else release.channelName
}

@Composable private fun ReleaseRecordRow(
    release: AppRelease?,
    installed: Boolean,
    candidate: Boolean,
    selected: Boolean,
    last: Boolean,
    onClick: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val detail = remember(release) { releaseHeadlineSummary(release) }
    val bg = if (selected) colors.primaryContainer.copy(alpha = 0.55f) else Color.Transparent
    val fg = if (selected) colors.primary else colors.onSurface
    Column(
        Modifier.fillMaxWidth()
            .background(bg)
            .selectable(selected, role = Role.RadioButton, onClick = onClick),
    ) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 11.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    release?.displayVersion ?: BuildConfig.VERSION_NAME,
                    color = fg,
                    style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold, fontFeatureSettings = "tnum"),
                )
                Text(
                    detail,
                    color = colors.onSurfaceVariant,
                    style = MaterialTheme.typography.labelSmall,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (installed || candidate) {
                Surface(
                    shape = CircleShape,
                    color = (if (candidate) colors.primary else colors.outline).copy(alpha = 0.12f),
                ) {
                    Text(
                        text = if (installed) "当前" else "可更新",
                        color = if (candidate) colors.primary else colors.onSurfaceVariant,
                        style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Medium),
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
                    )
                }
            }
        }
        if (!last) HorizontalDivider(Modifier.padding(horizontal = 16.dp), color = colors.outlineVariant.copy(alpha = 0.35f), thickness = 0.5.dp)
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
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        when (state.phase) {
            UpdatePhase.AVAILABLE -> {
                FilewayButton(
                    onClick = download,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth().height(44.dp),
                ) {
                    FilewayIcon(R.drawable.ic_download, null, Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("下载更新")
                }
                FilewayTextButton(onClick = check, modifier = Modifier.heightIn(min = 38.dp)) { Text("重新检查", style = MaterialTheme.typography.labelLarge) }
            }
            // Keep the install button mounted stably during fast verification to avoid height jump and flashes.
            UpdatePhase.READY, UpdatePhase.VERIFYING -> {
                val verifying = state.phase == UpdatePhase.VERIFYING
                FilewayButton(
                    onClick = install,
                    enabled = !verifying,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth().height(44.dp),
                ) {
                    Text("安装更新")
                }
                FilewayTextButton(onClick = cancel, enabled = !verifying, modifier = Modifier.heightIn(min = 38.dp)) {
                    Text("删除安装包", style = MaterialTheme.typography.labelLarge)
                }
            }
            UpdatePhase.FAILED -> {
                if (update != null) {
                    FilewayButton(onClick = download, shape = RoundedCornerShape(12.dp), modifier = Modifier.fillMaxWidth().height(44.dp)) { Text("重新下载") }
                    FilewayTextButton(onClick = check, modifier = Modifier.heightIn(min = 38.dp)) { Text("重新检查", style = MaterialTheme.typography.labelLarge) }
                } else {
                    FilewayButton(onClick = check, shape = RoundedCornerShape(12.dp), modifier = Modifier.fillMaxWidth().height(44.dp)) { Text("重试检查") }
                }
            }
            UpdatePhase.DOWNLOADING -> {
                FilewayTextButton(onClick = cancel, modifier = Modifier.heightIn(min = 38.dp)) {
                    Text("取消下载", style = MaterialTheme.typography.labelLarge)
                }
            }
            UpdatePhase.IDLE, UpdatePhase.CURRENT -> {
                FilewayButton(onClick = check, shape = RoundedCornerShape(12.dp), modifier = Modifier.fillMaxWidth().height(44.dp)) { Text("检查更新") }
            }
            else -> Unit
        }
    }
}

@Composable private fun UpdateStatusBlock(
    state: UpdateState,
    showChecking: Boolean,
    showVerifying: Boolean,
    select: (Long) -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val update = state.update
    when (state.phase) {
        UpdatePhase.CHECKING -> if (showChecking) {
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
        UpdatePhase.VERIFYING -> if (showVerifying) {
            LinearProgressIndicator(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(3.dp)
                    .clip(CircleShape)
                    .semantics { contentDescription = "核对安装包进度" },
                color = colors.primary,
                trackColor = colors.outlineVariant.copy(alpha = 0.45f),
            )
        }
        UpdatePhase.DOWNLOADING -> {
            val fraction = if (state.total > 0) (state.bytes.toDouble() / state.total).toFloat().coerceIn(0f, 0.99f) else 0f
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Text(
                    if (state.total > 0) "${readableSize(state.bytes)} / ${readableSize(state.total)}" else "已下载 ${readableSize(state.bytes)}",
                    style = MaterialTheme.typography.bodySmall.copy(fontFeatureSettings = "tnum"),
                    color = colors.onSurfaceVariant,
                )
                if (state.total > 0) {
                    Text(
                        "${(fraction * 100).toInt()}%",
                        style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold, fontFeatureSettings = "tnum"),
                        color = colors.primary,
                    )
                }
            }
            if (state.total > 0) {
                LinearProgressIndicator(
                    progress = { fraction },
                    modifier = Modifier.fillMaxWidth().height(4.dp).clip(CircleShape).semantics { contentDescription = "更新下载进度" },
                    trackColor = colors.outlineVariant.copy(alpha = 0.4f),
                    gapSize = 0.dp,
                    drawStopIndicator = {},
                )
            } else {
                LinearProgressIndicator(Modifier.fillMaxWidth().height(4.dp).clip(CircleShape).semantics { contentDescription = "更新下载进度" })
            }
        }
        else -> Unit
    }
    state.error?.let { Text(it, color = colors.error, style = MaterialTheme.typography.bodySmall) }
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
