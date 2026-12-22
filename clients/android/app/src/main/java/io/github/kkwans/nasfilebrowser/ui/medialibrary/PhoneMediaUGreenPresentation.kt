package io.github.kkwans.nasfilebrowser.ui.medialibrary

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.grid.*
import androidx.compose.foundation.lazy.grid.items as gridItems
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.input.*
import androidx.compose.ui.unit.dp
import coil3.ImageLoader
import io.github.kkwans.nasfilebrowser.R
import io.github.kkwans.nasfilebrowser.data.*
import io.github.kkwans.nasfilebrowser.ui.FileOperationSheet
import io.github.kkwans.nasfilebrowser.ui.medialibrary.PhoneMediaEmptyState as FilewayEmptyState
import io.github.kkwans.nasfilebrowser.ui.designsystem.FilewaySelectionRow
import io.github.kkwans.nasfilebrowser.ui.medialibrary.PhoneMediaTopAppBar as FilewayTopAppBar
import io.github.kkwans.nasfilebrowser.ui.readableSize
import io.github.kkwans.fileway.design.R as Art

@Composable internal fun UGreenConnectionForm(
    connection: UGreenConnection?, busy: Boolean, error: String?, onBack: () -> Unit,
    onSave: (String, Int, String, String, Boolean) -> Unit,
) {
    var host by remember(connection) { mutableStateOf(connection?.host.orEmpty()) }
    var port by remember(connection) { mutableStateOf((connection?.port ?: 9443).toString()) }
    var username by remember(connection) { mutableStateOf(connection?.username.orEmpty()) }
    var password by remember { mutableStateOf("") }
    var insecure by remember(connection) { mutableStateOf(connection?.insecureSkipVerify ?: true) }
    val valid = host.isNotBlank() && username.isNotBlank() && (password.isNotBlank() || connection?.configured == true) &&
        port.toIntOrNull() in 1..65535
    Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).statusBarsPadding()) {
        FilewayTopAppBar("连接绿联影视源", leadingIcon = R.drawable.ic_arrow_back,
            leadingDescription = "返回", onLeadingClick = onBack)
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text("使用绿联 NAS 账号连接影视中心。密码只保存在 Fileway 服务端的加密凭据中。", style = PhoneMediaType.secondary)
            OutlinedTextField(host, { host = it }, label = { Text("NAS 地址") }, placeholder = { Text("例如 192.168.1.10") }, singleLine = true,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Next), modifier = Modifier.fillMaxWidth())
            OutlinedTextField(port, { port = it }, label = { Text("端口") }, singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = ImeAction.Next), modifier = Modifier.fillMaxWidth())
            OutlinedTextField(username, { username = it }, label = { Text("账号") }, singleLine = true,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Next), modifier = Modifier.fillMaxWidth())
            OutlinedTextField(password, { password = it }, label = { Text(if (connection?.configured == true) "新密码（留空则保持不变）" else "密码") },
                singleLine = true, visualTransformation = PasswordVisualTransformation(),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, imeAction = ImeAction.Done), modifier = Modifier.fillMaxWidth())
            Row(verticalAlignment = Alignment.CenterVertically) {
                Checkbox(insecure, { insecure = it }, enabled = !busy)
                Text("允许自签名 NAS 证书", style = PhoneMediaType.secondary)
            }
            error?.let { MediaProblemCard(MediaProblem("连接未完成", it), {}) }
            Button(
                onClick = { onSave(host.trim(), port.toInt(), username.trim(), password, insecure) },
                enabled = !busy && valid,
                shape = androidx.compose.foundation.shape.RoundedCornerShape(12.dp),
                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
            ) { Text("保存并检查") }
            if (busy) PhoneDetailLoading("正在连接绿联")
        }
    }
}

private fun formatUGreenScore(score: Double): String = String.format(java.util.Locale.ROOT, "%.1f", score)

internal fun ugreenPoster(video: UGreenVideo): MediaPoster = MediaPoster(
    id = "${video.libraryId}/${video.id}", title = video.name, subtitle = video.year.takeIf { it > 0 }?.toString().orEmpty(),
    poster = video.poster?.let { MediaArtwork(endpoint = it.url) }, backdrop = video.backdrop?.let { MediaArtwork(endpoint = it.url) },
    primaryRating = video.score.takeIf { it > 0 && it.isFinite() }?.let { MediaRating("ugreen", "绿联", formatUGreenScore(it)) },
    cornerBadge = if (video.type == 2) "剧集" else null,
)

internal fun ugreenDetailState(
    scope: String,
    detail: UGreenDetail,
    loading: Boolean,
    error: String?,
    fallbackVideo: UGreenVideo? = null,
): PhoneMediaDetailState {
    val video = detail.video
    val isSeries = video.type == 2
    val files = detail.files.sortedWith(compareBy<UGreenFile> { it.episode.takeIf { n -> n > 0 } ?: Int.MAX_VALUE }.thenBy { it.id })
    val runtimeMinutes = files.firstOrNull { it.durationMs >= 60_000L }?.let { (it.durationMs / 60_000L).toInt() }
    val metadataLine = listOfNotNull(
        video.year.takeIf { it > 0 }?.toString(),
        runtimeMinutes?.let { "${it}分钟" },
        if (isSeries) "剧集" else "电影",
    ).joinToString("  ")
    val resolvedPoster = (video.poster ?: fallbackVideo?.poster)?.let { MediaArtwork(endpoint = it.url) }
    val resolvedBackdrop = (video.backdrop ?: fallbackVideo?.backdrop)?.let { MediaArtwork(endpoint = it.url) } ?: resolvedPoster
    val fallbackStill = resolvedBackdrop ?: resolvedPoster
    val score = video.score.takeIf { it > 0 && it.isFinite() } ?: fallbackVideo?.score?.takeIf { it > 0 && it.isFinite() }
    return PhoneMediaDetailState(scope, "${video.libraryId}/${video.id}", "",
        title = video.name, metadata = metadataLine,
        backdrop = resolvedBackdrop, poster = resolvedPoster,
        ratings = listOfNotNull(score?.let { MediaRating("ugreen", "绿联", formatUGreenScore(it)) }),
        overview = video.introduction.takeIf(String::isNotBlank), canPlay = files.isNotEmpty(), canSelectSources = files.size > 1,
        sourceCount = files.size, sourceSummary = files.size.takeIf { it > 0 }?.let { "$it 个文件" },
        playLabel = when {
            detail.progressMs > 0 -> "继续播放"
            isSeries -> "播放第 1 集"
            else -> "播放"
        },
        credits = MediaSection(detail.actors.take(12).map { MediaCredit(it.id.toString(), it.name, ugreenActorRole(it),
            portrait = it.avatar?.let { art -> MediaArtwork(endpoint = art.url) }) }),
        episodes = MediaSection(if (isSeries) files.map { file -> MediaEpisode(
            id = file.id.toString(),
            numberLabel = if (file.episode > 0) "第 ${file.episode} 集" else file.name,
            title = if (file.episode > 0) "第 ${file.episode} 集" else file.name,
            subtitle = ugreenFileSubtitle(video.type, file),
            image = fallbackStill,
            progress = if (file.durationMs > 0 && detail.progressFileId == file.id) (detail.progressMs.toFloat() / file.durationMs).coerceIn(0f, 1f) else null,
        ) } else emptyList()),
        episodeSummary = if (isSeries) "共 ${files.size} 集" else null,
        files = files.map { MediaDetailFile(it.id.toString(), it.name, readableSize(it.size)) },
        isSeries = isSeries,
        loading = loading, problem = error?.let { MediaProblem("无法读取影视详情", it, "重试") },
        canDownload = false, canOpenPeople = false, canOpenEpisodeDetails = false, canSelectEpisodeSources = false)
}

@Composable internal fun UGreenVideoGrid(
    entries: List<UGreenVideo>, loader: ImageLoader, display: PhoneMediaDisplayPreferences,
    loading: Boolean, error: String?, hasMore: Boolean, searched: Boolean, emptyText: String,
    onRetry: () -> Unit, onMore: () -> Unit, onOpen: (UGreenVideo) -> Unit,
) {
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val fontScale = LocalDensity.current.fontScale
        val spec = phoneMediaGridSpec(maxWidth, fontScale)
        val columns = phoneMediaCatalogColumns(spec.columns, display.density).coerceAtMost(if (maxWidth < 360.dp || fontScale > 1.2f) spec.columns else 6)
        val scroll = rememberLazyGridState()
        PhoneMediaGridLoadMore(scroll, hasMore, loading, error != null, enabled = searched, onLoadMore = onMore)
        LazyVerticalGrid(GridCells.Fixed(columns), Modifier.fillMaxSize(), state = scroll,
            contentPadding = PaddingValues(start = spec.pageInset, end = spec.pageInset, top = 12.dp, bottom = 24.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(18.dp)) {
            if (!searched) item(span = { GridItemSpan(maxLineSpan) }) {
                FilewayEmptyState(Art.drawable.fileway_ic_search, "搜索绿联影视", "输入片名后搜索电影与剧集。")
            }
            gridItems(entries, key = { "${it.libraryId}/${it.id}" }) { video ->
                MediaPosterCard(ugreenPoster(video), loader, display.showCardRatings) { onOpen(video) }
            }
            if (searched && entries.isEmpty() && !loading && error == null) item(span = { GridItemSpan(maxLineSpan) }) {
                FilewayEmptyState(Art.drawable.fileway_ic_video, "暂无影视", emptyText)
            }
            if (loading) item(span = { GridItemSpan(maxLineSpan) }) { PhoneDetailLoading("正在加载影视") }
            error?.let { issue -> item(span = { GridItemSpan(maxLineSpan) }) { MediaProblemCard(MediaProblem("读取未完成", issue, "重试"), onRetry) } }
            if (hasMore && !loading && error == null) item(span = { GridItemSpan(maxLineSpan) }) {
                TextButton(onMore, Modifier.fillMaxWidth().heightIn(min = 48.dp)) { Text("加载更多") }
            }
        }
    }
}

@Composable internal fun UGreenCredits(detail: UGreenDetail, loader: ImageLoader, onBack: () -> Unit) {
    val credits = remember(detail.actors) {
        detail.actors.map { actor ->
            MediaCredit(
                id = actor.id.toString(),
                name = actor.name,
                role = ugreenActorRole(actor),
                portrait = actor.avatar?.let { MediaArtwork(endpoint = it.url) },
            )
        }
    }
    PhoneMediaCredits(
        title = detail.video.name,
        credits = credits,
        loading = false,
        problem = null,
        hasMore = false,
        imageLoader = loader,
        onBack = onBack,
        onAction = {},
    )
}

@Composable internal fun UGreenFileChooser(detail: UGreenDetail, selectedId: Long?, playOnConfirm: Boolean,
    onDismiss: () -> Unit, onSelected: (Long) -> Unit, onConfirm: (UGreenFile) -> Unit) {
    val selected = detail.files.firstOrNull { it.id == selectedId }
    FileOperationSheet("片源与版本", onDismiss, footer = {
        Button({ selected?.let(onConfirm) }, enabled = selected != null, shape = MaterialTheme.shapes.medium) {
            Text(if (playOnConfirm) "播放此版本" else "使用所选片源")
        }
    }) {
        Text(detail.video.name, style = PhoneMediaType.itemTitle)
        Text(if (playOnConfirm) "选择本次播放的文件" else "选择后不会自动播放", style = PhoneMediaType.secondary)
        LazyColumn(Modifier.weight(1f, fill = false), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            items(detail.files, key = { it.id }) { file ->
                FilewaySelectionRow(file.name, subtitle = ugreenFileSubtitle(detail.video.type, file), selected = file.id == selectedId,
                    onClick = { onSelected(file.id) }, minHeight = 72.dp, titleStyle = PhoneMediaType.itemTitle)
            }
        }
    }
}
