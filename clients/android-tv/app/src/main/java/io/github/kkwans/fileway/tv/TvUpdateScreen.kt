package io.github.kkwans.fileway.tv

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.LocalActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.border
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.tv.material3.Icon
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import io.github.kkwans.fileway.design.R as Art
import kotlinx.coroutines.delay

@Composable
internal fun TvUpdateScreen(model: TvModel, onBack: () -> Unit) {
    val layout = LocalTvLayout.current
    val checkFocus = remember { FocusRequester() }
    TvUpdatePane(
        model = model,
        bodyFocus = checkFocus,
        modifier = Modifier.fillMaxSize().padding(layout.horizontal, layout.vertical),
        onBack = onBack,
        compact = true,
    )
}

@Composable
internal fun TvUpdatePane(
    model: TvModel,
    bodyFocus: FocusRequester,
    modifier: Modifier = Modifier,
    onBack: (() -> Unit)? = null,
    compact: Boolean = false,
) {
    val state by model.updates.state.collectAsStateWithLifecycle()
    val interactive = LocalTvInteractive.current
    val activity = LocalActivity.current
    var pendingDownload by remember { mutableStateOf<TvUpdateOffer?>(null) }
    val downloadPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        val offer = pendingDownload
        pendingDownload = null
        if (offer != null) model.updates.download(offer)
        else if (!granted) model.updates.publicDownloadDenied()
    }
    fun publicStorageGranted() = Build.VERSION.SDK_INT >= 29 ||
        activity?.checkSelfPermission(Manifest.permission.WRITE_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED
    var directoryDraft by remember(state.directory) { mutableStateOf(state.directory) }
    var directoryError by remember { mutableStateOf<String?>(null) }
    var directoryOpen by remember { mutableStateOf(false) }

    LaunchedEffect(interactive, compact) {
        if (interactive && compact) {
            withFrameNanos {}
            bodyFocus.requestFocus()
        }
    }
    LaunchedEffect(state.phase) {
        if (interactive && state.phase == TvUpdatePhase.ERROR && state.offers.isEmpty()) {
            withFrameNanos {}
            bodyFocus.requestFocus()
        }
    }

    Column(modifier) {
        Row(Modifier.fillMaxWidth().height(TvSettingsHeaderHeight), horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.CenterVertically) {
            if (compact && onBack != null) TvToolbarAction("返回设置", Art.drawable.fileway_ic_arrow_back, onBack)
            Text("应用更新", Modifier.weight(1f), style = if (compact) MaterialTheme.typography.titleLarge else tvTextStyle(21, 29, FontWeight.Medium))
            TvButton("安装包目录", {
                directoryDraft = state.directory
                directoryError = null
                directoryOpen = true
            }, enabled = !state.busy)
            TvButton(
                when {
                    state.transferring -> "取消下载"
                    state.phase == TvUpdatePhase.WAITING_INSTALL -> "结束等待"
                    state.phase == TvUpdatePhase.CHECKING -> "正在检查…"
                    state.phase == TvUpdatePhase.INSTALLING -> "正在准备安装…"
                    state.phase == TvUpdatePhase.DISCONNECTED -> "重新连接"
                    else -> "检查更新"
                },
                {
                    when {
                        state.transferring -> model.updates.cancelDownload()
                        state.phase == TvUpdatePhase.WAITING_INSTALL -> model.updates.resetPendingInstall()
                        state.phase == TvUpdatePhase.DISCONNECTED -> model.reconnect()
                        !state.busy -> model.updates.check()
                    }
                },
                Modifier.focusRequester(bodyFocus),
            )
        }
        Spacer(Modifier.height(TvSettingsHeaderGap))
        LazyColumn(
            Modifier.fillMaxWidth().weight(1f),
            verticalArrangement = Arrangement.spacedBy(12.dp),
            contentPadding = PaddingValues(bottom = 16.dp),
        ) {
            item("status") { TvUpdateStatus(state) }
            items(state.offers, key = { it.manifest.channel }) { offer ->
                val selected = state.selected == offer
                val manifest = offer.manifest
                val action = when {
                    selected && state.transferring -> "取消下载"
                    selected && state.phase == TvUpdatePhase.READY -> "安装更新"
                    selected && state.phase == TvUpdatePhase.WAITING_INSTALL -> "重新发起安装"
                    selected && state.phase == TvUpdatePhase.INSTALLING -> "正在准备安装…"
                    selected && state.phase == TvUpdatePhase.ERROR -> "重试下载"
                    else -> "下载此版本"
                }
                Column(
                    Modifier.fillMaxWidth().preferencePanel().padding(18.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Row(Modifier.weight(0.74f), verticalAlignment = Alignment.CenterVertically) {
                            TvUpdateVersion("当前版本", BuildConfig.VERSION_NAME)
                            Row(
                                Modifier.weight(1f).padding(horizontal = 16.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Box(Modifier.weight(1f).height(1.dp).background(LocalTvSurfaces.current.outline.copy(alpha = .35f)))
                                Box(
                                    Modifier.padding(horizontal = 10.dp).size(30.dp)
                                        .clip(CircleShape).background(LocalTvSurfaces.current.raised),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Icon(
                                        painterResource(Art.drawable.fileway_ic_arrow_forward),
                                        contentDescription = null,
                                        modifier = Modifier.size(16.dp),
                                        tint = MaterialTheme.colorScheme.primary,
                                    )
                                }
                                Box(Modifier.weight(1f).height(1.dp).background(LocalTvSurfaces.current.outline.copy(alpha = .35f)))
                            }
                            TvUpdateVersion("目标版本", manifest.versionName, highlight = true, badge = manifest.channel.title)
                        }
                        Spacer(Modifier.width(20.dp))
                        Box(Modifier.width(1.dp).height(34.dp).background(LocalTvSurfaces.current.outline.copy(alpha = .45f)))
                        Spacer(Modifier.width(20.dp))
                        Box(Modifier.weight(0.26f), contentAlignment = Alignment.CenterStart) {
                            TvUpdateVersion("安装包", tvSize(manifest.size), alignment = Alignment.Start)
                        }
                    }
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp),
                        verticalAlignment = Alignment.CenterVertically) {
                        Text("${manifest.channel.title} · ${tvSize(manifest.size)}",
                            style = MaterialTheme.typography.bodyMedium, color = LocalTvSurfaces.current.secondaryText)
                        Box(Modifier.weight(1f))
                        TvButton(action, {
                            when {
                                selected && state.transferring -> model.updates.cancelDownload()
                                selected && state.phase in setOf(TvUpdatePhase.READY, TvUpdatePhase.WAITING_INSTALL) ->
                                    activity?.let(model.updates::install)
                                !state.busy && state.phase != TvUpdatePhase.WAITING_INSTALL -> {
                                    if (publicStorageGranted()) model.updates.download(offer)
                                    else if (pendingDownload == null) {
                                        pendingDownload = offer
                                        downloadPermission.launch(Manifest.permission.WRITE_EXTERNAL_STORAGE)
                                    }
                                }
                            }
                        }, enabled = selected && state.transferring || !state.busy && (selected || state.phase != TvUpdatePhase.WAITING_INSTALL))
                    }
                    if (manifest.notes.isNotBlank()) {
                        Box(Modifier.fillMaxWidth().height(.75.dp).background(LocalTvSurfaces.current.outline.copy(alpha = .35f)))
                        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text(
                                "更新日志",
                                style = tvTextStyle(12.5f, 17f, FontWeight.Medium),
                                color = LocalTvSurfaces.current.secondaryText,
                            )
                            val notesShape = RoundedCornerShape(10.dp)
                            val notesBg = if (LocalTvRibbonDark.current) LocalTvPalette.current.canvas.copy(alpha = 0.68f) else LocalTvSurfaces.current.raised.copy(alpha = .5f)
                            Box(
                                Modifier.fillMaxWidth()
                                    .heightIn(min = 120.dp, max = 380.dp)
                                    .clip(notesShape)
                                    .background(notesBg)
                                    .border(.75.dp, LocalTvSurfaces.current.outline.copy(alpha = .4f), notesShape)
                                    .padding(horizontal = 16.dp, vertical = 12.dp),
                            ) {
                                TvUpdateNotesInline(manifest.notes)
                            }
                        }
                    }
                }
            }
        }
        if (directoryOpen) TvUpdateDirectoryDialog(
            directory = directoryDraft,
            error = directoryError,
            enabled = !state.busy,
            onDirectory = { directoryDraft = it; directoryError = null },
            onDismiss = { directoryOpen = false },
            onApply = {
                if (model.updates.setDirectory(directoryDraft)) {
                    directoryError = null
                    directoryOpen = false
                } else directoryError = "请输入 Documents 或 Download 下的有效目录"
            },
        )
    }
}

@Composable
private fun TvUpdateDirectoryDialog(
    directory: String,
    error: String?,
    enabled: Boolean,
    onDirectory: (String) -> Unit,
    onDismiss: () -> Unit,
    onApply: () -> Unit,
) {
    val focus = remember { FocusRequester() }
    val interactive = LocalTvInteractive.current
    val overlaySpec = LocalTvDisplay.current.resolvedOverlaySpec()
    Dialog(onDismissRequest = { if (interactive) onDismiss() },
        properties = DialogProperties(usePlatformDefaultWidth = false, dismissOnClickOutside = false)) {
        TvApplyDialogBlur(overlaySpec.blurDp)
        if (interactive) TvRemoteDialogKeys(onDismiss)
        LaunchedEffect(interactive) {
            if (interactive) {
                withFrameNanos {}
                runCatching { focus.requestFocus() }
            }
        }
        Box(Modifier.fillMaxSize().background(Color(0xFF03090C).copy(alpha = overlaySpec.scrimAlpha)), contentAlignment = Alignment.Center) {
        Column(
            Modifier.widthIn(max = 720.dp).fillMaxWidth(0.9f)
                .tvOverlayGlassSurface(MaterialTheme.colorScheme.surface, TvShape, overlaySpec)
                .padding(24.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Text("安装包目录", style = MaterialTheme.typography.titleLarge)
            Text("默认保存到 Documents/Fileway。可填写 Documents 或 Download 下的自定义目录；安装不依赖文件选择器。",
                style = MaterialTheme.typography.bodyMedium, color = LocalTvSurfaces.current.secondaryText)
            TvField("目录", directory, onDirectory, Modifier.fillMaxWidth().focusRequester(focus))
            error?.let {
                Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.weight(1f))
                TvButton("取消", onDismiss, enabled = enabled)
                TvButton("应用目录", onApply, enabled = enabled)
            }
        }
        }
    }
}

@Composable
private fun TvUpdateVersion(
    label: String,
    version: String,
    modifier: Modifier = Modifier,
    highlight: Boolean = false,
    badge: String? = null,
    alignment: Alignment.Horizontal = Alignment.Start,
) {
    Column(modifier, horizontalAlignment = alignment, verticalArrangement = Arrangement.spacedBy(3.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(label, style = MaterialTheme.typography.bodySmall, color = LocalTvSurfaces.current.secondaryText)
            if (!badge.isNullOrBlank()) {
                Box(Modifier.clip(RoundedCornerShape(5.dp))
                    .background(MaterialTheme.colorScheme.primary.copy(alpha = .16f))
                    .padding(horizontal = 7.dp, vertical = 2.5.dp)) {
                    Text(badge, style = tvTextStyle(11, 14, FontWeight.Medium),
                        color = MaterialTheme.colorScheme.primary, maxLines = 1)
                }
            }
        }
        Text(version, style = MaterialTheme.typography.titleMedium.copy(fontFeatureSettings = "tnum"),
            color = if (highlight) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
            maxLines = 1)
    }
}

@Composable
private fun TvUpdateNotesInline(notes: String) {
    val blocks = remember(notes) { parseTvMarkdown(notes) }
    val primary = MaterialTheme.colorScheme.onSurface
    val secondary = LocalTvSurfaces.current.secondaryText
    val accent = MaterialTheme.colorScheme.primary
    val codeBg = LocalTvSurfaces.current.raised
    val divider = LocalTvSurfaces.current.outline.copy(alpha = .45f)
    val scroll = rememberScrollState()
    val scrollable by remember(scroll) { derivedStateOf { scroll.maxValue in 1 until Int.MAX_VALUE } }
    var focused by remember { mutableStateOf(false) }
    val step = with(LocalDensity.current) { 72.dp.toPx() * fontScale }
    Column(
        Modifier.fillMaxWidth()
            .heightIn(max = 520.dp)
            .clip(RoundedCornerShape(10.dp))
            .then(if (scrollable && focused) Modifier.border(1.5.dp, accent, RoundedCornerShape(10.dp)) else Modifier)
            .onFocusChanged { focused = it.isFocused }
            .tvRemoteKeys { event ->
                if (!scrollable) return@tvRemoteKeys false
                when (event.nativeKeyEvent.keyCode) {
                    android.view.KeyEvent.KEYCODE_DPAD_UP -> scroll.dispatchRawDelta(-step) != 0f
                    android.view.KeyEvent.KEYCODE_DPAD_DOWN -> scroll.dispatchRawDelta(step) != 0f
                    else -> false
                }
            }
            .focusable(enabled = scrollable)
            .padding(horizontal = if (scrollable) 6.dp else 0.dp, vertical = 4.dp)
            .verticalScroll(scroll),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        blocks.forEachIndexed { index, block ->
            when (block) {
                is TvMarkdownBlock.Heading -> {
                    if (index > 0) Spacer(Modifier.height(if (block.level <= 2) 6.dp else 2.dp))
                    Text(
                        tvMarkdownInline(block.text, codeBg, accent),
                        style = if (block.level <= 2) tvTextStyle(15.5f, 22f, FontWeight.SemiBold)
                        else tvTextStyle(14.5f, 20f, FontWeight.Medium),
                        color = if (block.level <= 2) primary else accent,
                    )
                }
                is TvMarkdownBlock.Bullet -> Row(
                    Modifier.fillMaxWidth().padding(start = 6.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.Top,
                ) {
                    Text(block.marker, Modifier.width(if (block.marker == "•") 10.dp else 22.dp),
                        style = MaterialTheme.typography.bodyMedium, color = accent, fontWeight = FontWeight.Medium)
                    Text(tvMarkdownInline(block.text, codeBg, accent), Modifier.weight(1f),
                        style = MaterialTheme.typography.bodyMedium, color = secondary)
                }
                is TvMarkdownBlock.Paragraph -> Text(
                    tvMarkdownInline(block.text, codeBg, accent),
                    style = MaterialTheme.typography.bodyMedium,
                    color = secondary,
                )
                TvMarkdownBlock.Divider -> Box(Modifier.fillMaxWidth().padding(vertical = 4.dp).height(1.dp).background(divider))
            }
        }
    }
}

@Composable
private fun TvUpdateStatus(state: TvUpdateState) {
    var waiting by remember(state.phase) { mutableStateOf(false) }
    LaunchedEffect(state.phase) {
        if (state.busy) {
            delay(220)
            waiting = true
        }
    }
    val title = when (state.phase) {
        TvUpdatePhase.DISCONNECTED -> "连接服务器后可检查更新"
        TvUpdatePhase.CHECKING -> "正在检查更新".takeIf { waiting }
        TvUpdatePhase.PREPARING -> "服务器正在准备更新"
        TvUpdatePhase.DOWNLOADING -> "正在下载到电视"
        TvUpdatePhase.VERIFYING -> "正在校验安装包".takeIf { waiting }
        TvUpdatePhase.READY -> "安装包已通过校验，等待安装"
        TvUpdatePhase.INSTALLING -> "正在为系统安装准备文件".takeIf { waiting }
        else -> null
    }
    val message = state.message
    if (title == null && message == null && state.offers.isEmpty() && !state.busy) {
        Text("当前版本 ${BuildConfig.VERSION_NAME}", style = MaterialTheme.typography.bodyLarge)
    }
    if (title != null || message != null) {
        Column(Modifier.fillMaxWidth().preferencePanel().padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)) {
            val hasDeterminateBar = (state.phase == TvUpdatePhase.PREPARING || state.phase == TvUpdatePhase.DOWNLOADING) && state.total != null
            title?.let {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    if (state.busy && !hasDeterminateBar) {
                        TvWaitArc(Modifier.size(18.dp), tint = MaterialTheme.colorScheme.primary)
                    }
                    Text(it, Modifier.semantics { liveRegion = LiveRegionMode.Polite }, style = MaterialTheme.typography.bodyLarge)
                }
            }
            if (state.phase == TvUpdatePhase.PREPARING || state.phase == TvUpdatePhase.DOWNLOADING) {
                val total = state.total
                Text(
                    if (total == null) "已接收 ${tvSize(state.received)}"
                    else "${tvSize(state.received)} / ${tvSize(total)}",
                    style = MaterialTheme.typography.bodySmall, color = LocalTvSurfaces.current.secondaryText,
                )
                if (total != null) {
                    val fraction = (state.received.toDouble() / total).toFloat().coerceIn(0f, 1f)
                    Box(Modifier.fillMaxWidth().height(4.dp).clip(TvShape).background(LocalTvSurfaces.current.outline)
                        .semantics { progressBarRangeInfo = ProgressBarRangeInfo(fraction, 0f..1f) }) {
                        Box(Modifier.fillMaxWidth(fraction).height(4.dp).background(MaterialTheme.colorScheme.primary))
                    }
                }
            }
            message?.let {
                Text(it, Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                    style = MaterialTheme.typography.bodyMedium,
                    color = if (state.phase == TvUpdatePhase.ERROR) MaterialTheme.colorScheme.error else LocalTvSurfaces.current.secondaryText)
            }
        }
    }
}
