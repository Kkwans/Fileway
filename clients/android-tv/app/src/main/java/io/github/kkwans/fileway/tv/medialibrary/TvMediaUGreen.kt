package io.github.kkwans.fileway.tv.medialibrary

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.unit.dp
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import coil3.ImageLoader
import io.github.kkwans.fileway.design.R as Art
import io.github.kkwans.nasfilebrowser.app.SessionContext
import io.github.kkwans.nasfilebrowser.data.MediaLibraryRepository
import io.github.kkwans.nasfilebrowser.data.MediaReadResult
import io.github.kkwans.nasfilebrowser.data.UGreenConnection
import io.github.kkwans.nasfilebrowser.data.UGreenDetail
import io.github.kkwans.nasfilebrowser.data.UGreenFile
import io.github.kkwans.nasfilebrowser.data.UGreenLibrary
import io.github.kkwans.nasfilebrowser.data.UGreenVideo
import io.github.kkwans.nasfilebrowser.data.ugreenActorRole
import io.github.kkwans.nasfilebrowser.data.ugreenResumeMs
import io.github.kkwans.nasfilebrowser.data.ugreenFileSubtitle
import io.github.kkwans.nasfilebrowser.data.ugreenVideoSubtitle
import io.github.kkwans.fileway.tv.LocalTvInteractive
import io.github.kkwans.fileway.tv.TvField
import io.github.kkwans.fileway.tv.TvOptionRow
import kotlinx.coroutines.launch

@Composable internal fun TvMediaUGreenScreen(
    session: SessionContext,
    repository: MediaLibraryRepository,
    imageLoader: ImageLoader,
    artworkRequests: TvCatalogArtworkRequests,
    onBack: () -> Unit,
    onPlayback: (UGreenVideo, UGreenFile, Long) -> Unit,
) {
    val scope = rememberCoroutineScope()
    val interactive = LocalTvInteractive.current
    val focus = remember { FocusRequester() }
    val formFocus = remember { FocusRequester() }
    val contentFocus = remember { FocusRequester() }
    val detailFocus = remember { FocusRequester() }
    val libraryFocus = remember { FocusRequester() }
    var connection by remember { mutableStateOf<UGreenConnection?>(null) }
    var editing by remember { mutableStateOf(false) }
    var libraries by remember { mutableStateOf<List<UGreenLibrary>>(emptyList()) }
    var selected by remember { mutableStateOf<UGreenLibrary?>(null) }
    var videos by remember { mutableStateOf<List<UGreenVideo>>(emptyList()) }
    var detail by remember { mutableStateOf<UGreenDetail?>(null) }
    var searching by remember { mutableStateOf(false) }
    var query by remember { mutableStateOf("") }
    var results by remember { mutableStateOf<List<UGreenVideo>>(emptyList()) }
    var searchLoading by remember { mutableStateOf(false) }
    var pendingVideo by remember { mutableStateOf<UGreenVideo?>(null) }
    var detailError by remember { mutableStateOf<String?>(null) }
    var loading by remember { mutableStateOf(true) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }

    fun loadLibraries() {
        loading = true; error = null
        scope.launch {
            when (val result = repository.ugreenLibraries()) {
                is MediaReadResult.Success -> { libraries = result.value; selected = null; videos = emptyList(); detail = null; searching = false; results = emptyList(); detailError = null }
                is MediaReadResult.Failure -> error = "无法读取绿联媒体库，请重试。"
            }
            loading = false
        }
    }

    fun loadVideos(library: UGreenLibrary) {
        loading = true; error = null
        scope.launch {
            when (val result = repository.ugreenVideos(library.id)) {
                is MediaReadResult.Success -> { videos = result.value.items; error = null }
                is MediaReadResult.Failure -> error = "无法读取这个媒体库，请重试。"
            }
            loading = false
        }
    }

    fun openVideo(video: UGreenVideo) {
        pendingVideo = video; detailError = null; detail = null; loading = true; error = null
        scope.launch {
            when (val result = repository.ugreenDetail(video.libraryId, video.id)) {
                is MediaReadResult.Success -> { detail = result.value; detailError = null }
                is MediaReadResult.Failure -> detailError = "无法读取影视详情，请重试。"
            }
            loading = false
        }
    }

    fun searchVideos() {
        if (query.isBlank() || searchLoading) return
        searchLoading = true; error = null
        scope.launch {
            when (val result = repository.ugreenSearch(query)) {
                is MediaReadResult.Success -> { results = result.value.movies + result.value.tv; error = null }
                is MediaReadResult.Failure -> error = "搜索失败，请稍后重试。"
            }
            searchLoading = false
        }
    }

    LaunchedEffect(repository) {
        loading = true
        when (val result = repository.ugreenConnection()) {
            is MediaReadResult.Success -> connection = result.value
            is MediaReadResult.Failure -> error = "无法读取绿联连接配置。"
        }
        loading = false
        if (connection?.configured == true) loadLibraries()
    }
    LaunchedEffect(interactive, editing, searching, connection?.configured) {
        if (interactive && connection != null) {
            if (editing || searching || connection?.configured != true) formFocus.requestFocus() else focus.requestFocus()
        }
    }
    LaunchedEffect(interactive, selected?.id, videos.size, detail == null) {
        if (interactive && selected != null && detail == null && videos.isNotEmpty()) {
            withFrameNanos { }
            contentFocus.requestFocus()
        }
    }
    LaunchedEffect(interactive, searching, results.size, detail == null) {
        if (interactive && searching && detail == null && results.isNotEmpty()) {
            withFrameNanos { }
            contentFocus.requestFocus()
        }
    }
    LaunchedEffect(interactive, detail?.video?.id, detail?.files?.size) {
        if (interactive && detail != null && detail!!.files.isEmpty()) {
            withFrameNanos { }
            focus.requestFocus()
        }
    }
    LaunchedEffect(interactive, libraries.map { it.id }, selected?.id, searching, editing, detail?.video?.id) {
        if (interactive && !editing && !searching && selected == null && detail == null && libraries.isNotEmpty()) {
            withFrameNanos { }
            runCatching { libraryFocus.requestFocus() }
        }
    }
    fun goBack() {
        when {
            editing -> { editing = false; error = null }
            detail != null -> { detail = null; detailError = null }
            searching -> { searching = false; results = emptyList(); error = null; detailError = null }
            selected != null -> { selected = null; videos = emptyList(); detailError = null }
            else -> onBack()
        }
    }
    BackHandler(enabled = interactive) { goBack() }

    TvMediaTheme {
        Column(Modifier.fillMaxSize().padding(32.dp).focusGroup(), verticalArrangement = Arrangement.spacedBy(20.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                MediaAction("返回", ::goBack, Modifier.focusRequester(focus), icon = Art.drawable.fileway_ic_arrow_back)
                Text(when {
                    detail != null -> detail!!.video.name
                    searching -> "搜索绿联影视"
                    selected != null -> selected!!.name
                    else -> "绿联影视源"
                }, style = MediaType.pageTitle)
            }
            when {
                detail != null -> TvUGreenDetail(detail!!, imageLoader, artworkRequests, detailFocus, onPlayback)
                searching -> Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                        TvField("片名", query, { query = it }, Modifier.width(520.dp).focusRequester(formFocus),
                            options = KeyboardOptions(imeAction = ImeAction.Search),
                            keyboardActions = KeyboardActions(onSearch = { searchVideos() }))
                        if (query.isNotBlank()) MediaIconAction("清空搜索", {
                            query = ""
                            runCatching { formFocus.requestFocus() }
                        }, Art.drawable.fileway_ic_close)
                        MediaAction("搜索", ::searchVideos, enabled = !searchLoading && query.isNotBlank(), primary = true)
                    }
                    when {
                        searchLoading || loading -> MediaStatus(if (searchLoading) "正在搜索绿联影视" else "正在读取影视详情")
                        error != null -> MediaStatus(error!!, ::searchVideos)
                        detailError != null -> MediaStatus(detailError!!, { pendingVideo?.let(::openVideo) })
                        results.isEmpty() -> MediaStatus(if (query.isBlank()) "输入片名搜索绿联媒体库" else "没有找到相关影视")
                        else -> LazyRow(horizontalArrangement = Arrangement.spacedBy(20.dp)) {
                            itemsIndexed(results, key = { _, video -> video.id }) { index, video ->
                                Column(Modifier.width(150.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                    MediaSurface({ openVideo(video) },
                                        Modifier.height(225.dp).then(if (index == 0) Modifier.focusRequester(contentFocus) else Modifier)) {
                                        MediaArtwork(video.poster?.let { artworkRequests.forEndpoint(it.url) }, imageLoader,
                                            Modifier.fillMaxSize(), fallbackTitle = video.name)
                                    }
                                    Text(video.name, style = MediaType.itemTitle, maxLines = 1)
                                    Text(video.year.toString(), style = MediaType.secondary)
                                }
                            }
                        }
                    }
                }
                selected != null -> Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
                    if (loading) MediaStatus("正在读取绿联影视")
                    else if (detailError != null) MediaStatus(detailError!!, { pendingVideo?.let(::openVideo) })
                    else if (error != null) MediaStatus(error!!, { selected?.let(::loadVideos) })
                    else if (videos.isEmpty()) MediaStatus("这个媒体库还没有可浏览的影视。")
                    else LazyRow(horizontalArrangement = Arrangement.spacedBy(20.dp)) {
                        itemsIndexed(videos, key = { _, video -> video.id }) { index, video ->
                            Column(Modifier.width(150.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                MediaSurface({ openVideo(video) }, Modifier.height(225.dp).then(if (index == 0) Modifier.focusRequester(contentFocus) else Modifier)) {
                                    MediaArtwork(video.poster?.let { artworkRequests.forEndpoint(it.url) }, imageLoader,
                                        Modifier.fillMaxSize(), fallbackTitle = video.name)
                                }
                                Text(video.name, style = MediaType.itemTitle, maxLines = 1)
                                Text(video.year.toString(), style = MediaType.secondary)
                            }
                        }
                    }
                }
                connection == null && loading -> MediaStatus("正在读取绿联连接配置")
                connection?.configured == true && !editing -> Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text("已连接 · ${connection!!.username} · ${connection!!.host}:${connection!!.port}", style = MediaType.secondary)
                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        MediaAction("搜索", { selected = null; videos = emptyList(); results = emptyList(); searching = true; error = null }, primary = true)
                        MediaAction("刷新", ::loadLibraries)
                        MediaAction("重新配置", { editing = true })
                    }
                    if (loading) MediaStatus("正在读取媒体库")
                    else if (error != null) MediaStatus(error!!, ::loadLibraries)
                    else if (libraries.isEmpty()) MediaStatus("还没有可浏览的绿联媒体库。")
                    else LazyColumn(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        itemsIndexed(libraries, key = { _, library -> library.id }) { index, library ->
                            MediaAction("${library.name} · ${library.videoCount} 个视频", {
                                selected = library
                                loadVideos(library)
                            }, Modifier.fillMaxWidth().then(if (index == 0) Modifier.focusRequester(libraryFocus) else Modifier),
                                icon = Art.drawable.fileway_ic_library)
                        }
                    }
                }
                else -> TvUGreenConnectionForm(connection, busy, error, Modifier.weight(1f), formFocus,
                    onSave = { host, port, username, password, insecure ->
                        busy = true; error = null
                        scope.launch {
                            when (val result = repository.saveUGreenConnection(host, port, username, password, connection?.revision ?: 0, insecure)) {
                                is MediaReadResult.Success -> {
                                    connection = result.value
                                    when (val checked = repository.checkUGreenConnection()) {
                                        is MediaReadResult.Success -> if (checked.value) { editing = false; loadLibraries() }
                                            else error = "连接已保存，但绿联检查失败，请确认 NAS 服务已启动。"
                                        is MediaReadResult.Failure -> error = "连接已保存，但暂时无法检查绿联服务，请稍后重试。"
                                    }
                                }
                                is MediaReadResult.Failure -> error = "无法保存绿联连接，请检查地址、账号和密码。"
                            }
                            busy = false
                        }
                    }, onCancel = { editing = false; error = null })
            }
        }
    }
}

@Composable private fun TvUGreenConnectionForm(
    connection: UGreenConnection?,
    busy: Boolean,
    error: String?,
    modifier: Modifier,
    focus: FocusRequester,
    onSave: (String, Int, String, String, Boolean) -> Unit,
    onCancel: () -> Unit,
) {
    var host by remember(connection) { mutableStateOf(connection?.host.orEmpty()) }
    var port by remember(connection) { mutableStateOf((connection?.port ?: 9443).toString()) }
    var username by remember(connection) { mutableStateOf(connection?.username.orEmpty()) }
    var password by remember { mutableStateOf("") }
    var insecure by remember(connection) { mutableStateOf(connection?.insecureSkipVerify ?: true) }
    val valid = host.isNotBlank() && username.isNotBlank() &&
        (password.isNotBlank() || connection?.configured == true) && port.toIntOrNull() in 1..65535
    Column(modifier.widthIn(max = 720.dp).fillMaxWidth().verticalScroll(rememberScrollState()).imePadding(),
        verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text("连接绿联影视源", style = MediaType.sectionTitle)
        Text("密码只保存在 Fileway 服务端的加密凭据中。", style = MediaType.secondary)
        TvField("NAS 地址", host, { host = it }, Modifier.focusRequester(focus))
        TvField("端口", port, { port = it })
        TvField("账号", username, { username = it })
        TvField("密码", password, { password = it }, password = true)
        TvOptionRow("允许自签名 NAS 证书", { insecure = !insecure }, selected = insecure)
        error?.let { MediaStatus(it) }
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            MediaAction("保存并检查", { onSave(host.trim(), port.toInt(), username.trim(), password, insecure) }, enabled = !busy && valid, primary = true)
            MediaAction("取消", onCancel, enabled = !busy)
        }
        if (busy) MediaStatus("正在连接绿联")
    }
}

@Composable private fun TvUGreenDetail(
    detail: UGreenDetail,
    imageLoader: ImageLoader,
    artworkRequests: TvCatalogArtworkRequests,
    focus: FocusRequester,
    onPlayback: (UGreenVideo, UGreenFile, Long) -> Unit,
) {
    val video = detail.video
    val listState = rememberLazyListState()
    val scope = rememberCoroutineScope()
    LaunchedEffect(detail.video.id, focus) {
        if (detail.files.isNotEmpty()) {
            listState.scrollToItem(2)
            withFrameNanos { }
            focus.requestFocus()
        }
    }
    LazyColumn(state = listState, verticalArrangement = Arrangement.spacedBy(20.dp)) {
        item {
            Box(Modifier.fillMaxWidth().height(300.dp)) {
                MediaBackdrop(video.backdrop?.let { artworkRequests.forEndpoint(it.url) }, imageLoader, Modifier.fillMaxSize())
                Column(Modifier.align(Alignment.BottomStart).padding(24.dp)) {
                    Text(video.name, style = MediaType.workTitle)
                    Text(ugreenVideoSubtitle(video), style = MediaType.secondary)
                }
            }
        }
        item { Text(video.introduction, style = MediaType.body) }
        item {
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                if (detail.files.isNotEmpty()) {
                    MediaAction("播放", { onPlayback(video, detail.files.first(), ugreenResumeMs(detail, detail.files.first())) },
                        Modifier.focusRequester(focus), icon = Art.drawable.fileway_ic_play_arrow, primary = true)
                }
                if (detail.files.size > 1) {
                    MediaAction("片源 · ${detail.files.size}", { scope.launch { listState.animateScrollToItem(3) } })
                }
            }
        }
        if (detail.files.isEmpty()) item { MediaStatus("该作品没有可播放文件。") }
        if (detail.files.size > 1) itemsIndexed(detail.files, key = { _, file -> file.id }) { index, file ->
            MediaAction(ugreenFileSubtitle(video.type, file).ifBlank { "文件 ${index + 1}" }, { onPlayback(video, file, ugreenResumeMs(detail, file)) },
                Modifier.fillMaxWidth(), icon = Art.drawable.fileway_ic_play_arrow)
        }
        if (detail.actors.isNotEmpty()) item {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("演职人员", style = MediaType.sectionTitle)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(20.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                    detail.actors.take(8).forEach { actor ->
                        Column(Modifier.width(150.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Box(Modifier.size(96.dp).clip(CircleShape).background(MaterialTheme.colorScheme.surface),
                                contentAlignment = Alignment.Center) {
                                val avatar = actor.avatar
                                if (avatar != null) {
                                    MediaArtwork(artworkRequests.forEndpoint(avatar.url), imageLoader, Modifier.fillMaxSize())
                                } else {
                                    Text(actor.name.take(1), style = MediaType.sectionTitle)
                                }
                            }
                            Text(actor.name, style = MediaType.itemTitle, maxLines = 1)
                            Text(ugreenActorRole(actor), style = MediaType.secondary, maxLines = 1)
                        }
                    }
                }
            }
        }
    }
}
