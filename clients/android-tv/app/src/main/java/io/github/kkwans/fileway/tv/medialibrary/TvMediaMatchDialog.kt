package io.github.kkwans.fileway.tv.medialibrary

import android.graphics.Bitmap
import android.media.MediaMetadataRetriever
import android.os.Build
import android.util.LruCache
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.tv.material3.Text
import coil3.ImageLoader
import io.github.kkwans.fileway.tv.LocalTvSurfaces
import io.github.kkwans.fileway.tv.TvField
import io.github.kkwans.fileway.tv.TvRibbonColors
import io.github.kkwans.fileway.tv.tvOverlayGlassSurface
import io.github.kkwans.fileway.tv.tvTextStyle
import io.github.kkwans.nasfilebrowser.data.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/** Concise file metadata shown on unmatched or sparse video detail pages. */
data class TvUnmatchedFileInfo(
    val fileName: String,
    val sizeLabel: String?,
    val durationLabel: String?,
    val sourceLabel: String?,
    val specTags: List<String>,
)

/** Small in-memory cache of keyframes sampled for unmatched videos with no poster/backdrop. */
internal object TvVideoFrameCache {
    private val cache = LruCache<String, ImageBitmap>(12)

    fun get(key: String): ImageBitmap? = synchronized(cache) { cache.get(key) }

    suspend fun load(
        key: String,
        repository: MediaLibraryRepository,
        variant: MediaCatalogVariant,
    ): ImageBitmap? {
        get(key)?.let { return it }
        return withTimeoutOrNull(4_000L) {
            withContext(Dispatchers.IO) {
                var lease: CatalogPlaybackLease? = null
                val retriever = MediaMetadataRetriever()
                try {
                    val resolution = (repository.resolvePlayback(variant, trackProgress = false)
                        as? MediaReadResult.Success)?.value ?: return@withContext null
                    lease = repository.openPlaybackLease(resolution)
                    retriever.setDataSource(lease.url, emptyMap())
                    val frame: Bitmap? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
                        retriever.getScaledFrameAtTime(
                            10_000_000L,
                            MediaMetadataRetriever.OPTION_CLOSEST_SYNC,
                            960,
                            540,
                        )
                    } else {
                        retriever.getFrameAtTime(10_000_000L, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
                    }
                    frame?.asImageBitmap()?.also { bitmap ->
                        synchronized(cache) { cache.put(key, bitmap) }
                    }
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    null
                } finally {
                    runCatching { retriever.release() }
                    lease?.release()
                }
            }
        }
    }
}

private fun MediaFailureKind.displayMessage(fallback: String): String = when (this) {
    MediaFailureKind.FORBIDDEN -> "当前会话缺少编辑权限，请在手机端或管理员账号下操作。"
    MediaFailureKind.AUTHENTICATION -> "登录已过期，请重新登录后重试。"
    MediaFailureKind.CONFLICT -> "条目状态已变更，请刷新详情页后重试。"
    MediaFailureKind.NETWORK -> "网络连接异常，请检查与服务器的连接。"
    else -> fallback
}

@Composable
internal fun TvMediaMatchDialog(
    repository: MediaLibraryRepository,
    ref: MediaCatalogRef,
    art: TvCatalogArtworkRequests,
    imageLoader: ImageLoader,
    autoMode: Boolean,
    initialTitle: String,
    onDismiss: () -> Unit,
    onMatched: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    val colors = LocalMediaColors.current
    val surfaces = LocalTvSurfaces.current
    var identification by remember(ref) { mutableStateOf<MediaProviderIdentification?>(null) }
    var loadingId by remember(ref) { mutableStateOf(true) }
    var kind by remember(ref) { mutableStateOf(MediaProviderMatchKind.MOVIE) }
    var query by remember(ref) { mutableStateOf(initialTitle) }
    var yearText by remember(ref) { mutableStateOf("") }
    var searching by remember(ref) { mutableStateOf(false) }
    var applying by remember(ref) { mutableStateOf(false) }
    var candidates by remember(ref) { mutableStateOf<List<MediaProviderCandidate>>(emptyList()) }
    var error by remember(ref) { mutableStateOf<String?>(null) }
    var notice by remember(ref) { mutableStateOf<String?>(null) }

    suspend fun runSearch(targetId: MediaProviderIdentification, searchTitle: String, searchYear: Int?) {
        searching = true
        error = null
        notice = null
        when (val result = repository.searchMatchCandidates(
            identification = targetId,
            kind = kind,
            page = 1,
            title = searchTitle.trim().takeIf(String::isNotBlank),
            year = searchYear,
        )) {
            is MediaReadResult.Success -> {
                candidates = result.value.items
                if (result.value.items.isEmpty()) {
                    notice = "没有找到匹配候选，可尝试调整片名或年份后重试。"
                }
            }
            is MediaReadResult.Failure -> {
                error = result.error.kind.displayMessage("在线匹配搜索失败，请检查资料源配置或权限。")
            }
        }
        searching = false
    }

    LaunchedEffect(ref) {
        loadingId = true
        error = null
        when (val result = repository.identification(ref)) {
            is MediaReadResult.Success -> {
                val id = result.value
                identification = id
                kind = if (id.structureKind == MediaItemKind.SERIES) MediaProviderMatchKind.SERIES
                    else MediaProviderMatchKind.MOVIE
                val parsed = id.file?.parsedTitle?.trim()?.takeIf(String::isNotBlank) ?: id.title.ifBlank { initialTitle }
                query = parsed
                val year = id.file?.year ?: id.year
                yearText = year?.toString().orEmpty()
                loadingId = false
                if (autoMode && parsed.isNotBlank()) {
                    runSearch(id, parsed, year)
                }
            }
            is MediaReadResult.Failure -> {
                loadingId = false
                error = result.error.kind.displayMessage("无法读取条目识别信息，当前会话可能缺少编辑权限。")
            }
        }
    }

    val overlaySpec = io.github.kkwans.fileway.tv.LocalTvDisplay.current.resolvedOverlaySpec()
    val closeFocus = remember { FocusRequester() }
    Dialog(
        onDismissRequest = { if (!applying) onDismiss() },
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        io.github.kkwans.fileway.tv.TvApplyDialogBlur(overlaySpec.blurDp)
        if (!applying) io.github.kkwans.fileway.tv.TvRemoteDialogKeys(onDismiss)
        BackHandler(enabled = !applying) { onDismiss() }
        LaunchedEffect(Unit) {
            withFrameNanos {}
            runCatching { closeFocus.requestFocus() }
        }
        Box(
            Modifier.fillMaxSize()
                .background(Color(0xFF050B0E).copy(alpha = overlaySpec.scrimAlpha))
                .padding(horizontal = 56.dp, vertical = 32.dp),
            contentAlignment = Alignment.Center,
        ) {
            Column(
                Modifier.fillMaxWidth()
                    .widthIn(max = 920.dp)
                    .heightIn(max = 620.dp)
                    .tvOverlayGlassSurface(Color(0xFF111C21), RoundedCornerShape(20.dp), overlaySpec)
                    .padding(horizontal = 24.dp, vertical = 20.dp)
                    .focusGroup(),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(
                            if (autoMode) "自动匹配影视资料" else "手动匹配影视资料",
                            style = tvTextStyle(22, 28, FontWeight.SemiBold),
                            color = colors.text,
                        )
                        identification?.file?.filename?.takeIf(String::isNotBlank)?.let { filename ->
                            Text(
                                filename,
                                style = tvTextStyle(12.5f, 17f),
                                color = colors.secondary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                    MediaQuietAction("关闭", onDismiss, Modifier.focusRequester(closeFocus), enabled = !applying)
                }

                // Type switcher + search bar (two-phase TvField: focus never pops IME automatically)
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalAlignment = Alignment.Bottom,
                ) {
                    TvField(
                        label = "片名关键词",
                        value = query,
                        onValueChange = { query = it },
                        modifier = Modifier.weight(1f),
                        placeholder = "输入中文或英文片名",
                    )
                    TvField(
                        label = "年份",
                        value = yearText,
                        onValueChange = { yearText = it.filter(Char::isDigit).take(4) },
                        modifier = Modifier.width(120.dp),
                        placeholder = "可选",
                    )
                    MediaAction(
                        label = if (searching) "搜索中…" else "搜索",
                        onClick = {
                            val id = identification ?: return@MediaAction
                            scope.launch { runSearch(id, query, yearText.toIntOrNull()) }
                        },
                        enabled = identification != null && !searching && !applying && query.isNotBlank(),
                        primary = true,
                    )
                }

                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    listOf(
                        MediaProviderMatchKind.MOVIE to "电影",
                        MediaProviderMatchKind.SERIES to "剧集",
                    ).forEach { (option, label) ->
                        val selected = kind == option
                        var focused by remember { mutableStateOf(false) }
                        Box(
                            Modifier.clip(CircleShape)
                                .background(if (selected) colors.accent.copy(alpha = .24f) else Color(0x33FFFFFF))
                                .border(
                                    if (focused) 2.dp else .75.dp,
                                    if (focused) colors.focus else if (selected) colors.accent.copy(alpha = .65f) else surfaces.outline,
                                    CircleShape,
                                )
                                .onFocusChanged { focused = it.isFocused }
                                .clickable(enabled = !applying) { kind = option }
                                .padding(horizontal = 16.dp, vertical = 6.dp),
                        ) {
                            Text(label, style = tvTextStyle(13.5f, 18f, if (selected) FontWeight.SemiBold else FontWeight.Normal),
                                color = if (selected) colors.accent else colors.text)
                        }
                    }
                    val id = identification
                    if (id != null && id.externalIds.isNotEmpty()) {
                        Spacer(Modifier.weight(1f))
                        MediaQuietAction("刷新现有资料", {
                            scope.launch {
                                applying = true
                                error = null
                                when (val res = repository.refreshMetadata(MediaOperation.new(repository.scope.account), id)) {
                                    is MediaWriteResult.Success -> onMatched()
                                    is MediaWriteResult.Failure -> error = res.error.kind.displayMessage("刷新资料失败")
                                }
                                applying = false
                            }
                        }, enabled = !applying && !searching)
                    }
                }

                error?.let { msg ->
                    Box(
                        Modifier.fillMaxWidth()
                            .clip(RoundedCornerShape(10.dp))
                            .background(Color(0x33D9534F))
                            .border(.75.dp, Color(0x66FF7B72), RoundedCornerShape(10.dp))
                            .padding(horizontal = 14.dp, vertical = 8.dp),
                    ) {
                        Text(msg, style = tvTextStyle(13.5f, 19f), color = Color(0xFFFFD6D3))
                    }
                }
                notice?.let { msg ->
                    Text(msg, style = tvTextStyle(13.5f, 19f), color = colors.secondary)
                }

                when {
                    loadingId || (searching && candidates.isEmpty()) -> {
                        Box(Modifier.fillMaxWidth().height(200.dp), contentAlignment = Alignment.Center) {
                            io.github.kkwans.fileway.tv.TvLoadingLabel(
                                if (loadingId) "正在读取识别信息" else "正在检索候选影视资料",
                            )
                        }
                    }
                    candidates.isNotEmpty() -> {
                        LazyColumn(
                            Modifier.fillMaxWidth().weight(1f, fill = false),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            items(candidates, key = { "${it.provider}:${it.kind}:${it.externalId}" }) { candidate ->
                                var focused by remember { mutableStateOf(false) }
                                val poster = candidate.posterEndpoint?.let(art::forEndpoint)
                                Row(
                                    Modifier.fillMaxWidth()
                                        .clip(RoundedCornerShape(12.dp))
                                        .background(if (focused) Color(0x2A60C6B2) else Color(0x14FFFFFF))
                                        .border(
                                            if (focused) 2.dp else .75.dp,
                                            if (focused) colors.focus else Color.White.copy(alpha = .12f),
                                            RoundedCornerShape(12.dp),
                                        )
                                        .onFocusChanged { focused = it.isFocused }
                                        .clickable(enabled = !applying && candidate.canConfirm) {
                                            scope.launch {
                                                applying = true
                                                error = null
                                                when (val res = repository.confirmMatch(MediaOperation.new(repository.scope.account), candidate)) {
                                                    is MediaWriteResult.Success -> onMatched()
                                                    is MediaWriteResult.Failure -> error = res.error.kind.displayMessage("确认匹配失败，请重试")
                                                }
                                                applying = false
                                            }
                                        }
                                        .padding(10.dp),
                                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Box(
                                        Modifier.width(56.dp).height(84.dp)
                                            .clip(RoundedCornerShape(8.dp))
                                            .background(Color(0xFF1A2830)),
                                    ) {
                                        if (poster != null) {
                                            MediaArtwork(poster, imageLoader, Modifier.fillMaxSize())
                                        }
                                    }
                                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                            Text(
                                                candidate.title,
                                                style = tvTextStyle(16, 22, FontWeight.SemiBold),
                                                color = colors.text,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                                modifier = Modifier.weight(1f, fill = false),
                                            )
                                            candidate.year?.let { year ->
                                                Text(year.toString(), style = tvTextStyle(13.5f, 18f), color = colors.accent)
                                            }
                                        }
                                        candidate.originalTitle?.takeIf { it.isNotBlank() && !it.equals(candidate.title, true) }?.let { orig ->
                                            Text(orig, style = tvTextStyle(13, 18), color = colors.secondary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                        }
                                        val meta = buildList {
                                            if (candidate.cast.isNotEmpty()) add(candidate.cast.take(3).joinToString(" / "))
                                            if (candidate.evidence.isNotEmpty()) add(candidate.evidence.take(2).joinToString(" · "))
                                        }.joinToString(" · ")
                                        if (meta.isNotBlank()) {
                                            Text(meta, style = tvTextStyle(12.5f, 17f), color = colors.secondary, maxLines = 2, overflow = TextOverflow.Ellipsis)
                                        }
                                    }
                                    Box(
                                        Modifier.clip(CircleShape)
                                            .background(if (focused) colors.accent else Color(0x28FFFFFF))
                                            .padding(horizontal = 14.dp, vertical = 6.dp),
                                    ) {
                                        Text(
                                            if (applying) "应用中…" else "确认匹配",
                                            style = tvTextStyle(13, 17, FontWeight.Medium),
                                            color = if (focused) Color(0xFF061512) else colors.text,
                                        )
                                    }
                                }
                            }
                        }
                    }
                    else -> {
                        Box(Modifier.fillMaxWidth().height(120.dp), contentAlignment = Alignment.Center) {
                            Text("输入片名后按确认搜索候选影视资料。", style = tvTextStyle(14, 20), color = colors.secondary)
                        }
                    }
                }
            }
        }
    }
}
