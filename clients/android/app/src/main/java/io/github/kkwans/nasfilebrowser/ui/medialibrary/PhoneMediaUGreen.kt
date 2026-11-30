package io.github.kkwans.nasfilebrowser.ui.medialibrary

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items as gridItems
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Checkbox
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import coil3.ImageLoader
import io.github.kkwans.nasfilebrowser.app.SessionContext
import io.github.kkwans.nasfilebrowser.data.MediaLibraryRepository
import io.github.kkwans.nasfilebrowser.data.MediaReadResult
import io.github.kkwans.nasfilebrowser.data.UGreenConnection
import io.github.kkwans.nasfilebrowser.data.UGreenDetail
import io.github.kkwans.nasfilebrowser.data.UGreenFile
import io.github.kkwans.nasfilebrowser.data.UGreenLibrary
import io.github.kkwans.nasfilebrowser.data.UGreenVideo
import io.github.kkwans.nasfilebrowser.data.ugreenVideoSubtitle
import io.github.kkwans.nasfilebrowser.data.ugreenFileSubtitle
import io.github.kkwans.nasfilebrowser.data.ugreenActorRole
import io.github.kkwans.nasfilebrowser.data.ugreenResumeMs
import io.github.kkwans.nasfilebrowser.ui.designsystem.FilewayTopAppBar
import io.github.kkwans.fileway.design.R as Art
import io.github.kkwans.nasfilebrowser.R
import kotlinx.coroutines.launch

@Composable internal fun PhoneMediaUGreenScreen(
    session: SessionContext,
    repository: MediaLibraryRepository,
    imageLoader: ImageLoader,
    onBack: () -> Unit,
    onPlayback: (UGreenVideo, UGreenFile, Long) -> Unit,
    initialVideo: UGreenVideo? = null,
    onInitialVideoConsumed: () -> Unit = {},
) {
    val scope = rememberCoroutineScope()
    var connection by remember { mutableStateOf<UGreenConnection?>(null) }
    var libraries by remember { mutableStateOf<List<UGreenLibrary>>(emptyList()) }
    var selectedLibrary by remember { mutableStateOf<UGreenLibrary?>(null) }
    var videos by remember { mutableStateOf<List<UGreenVideo>>(emptyList()) }
    var detail by remember { mutableStateOf<UGreenDetail?>(null) }
    var searching by remember { mutableStateOf(false) }
    var query by remember { mutableStateOf("") }
    var results by remember { mutableStateOf<List<UGreenVideo>>(emptyList()) }
    var searched by remember { mutableStateOf(false) }
    var searchLoading by remember { mutableStateOf(false) }
    var pendingVideo by remember { mutableStateOf<UGreenVideo?>(null) }
    var detailError by remember { mutableStateOf<String?>(null) }
    var loading by remember { mutableStateOf(true) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var refresh by remember { mutableIntStateOf(0) }

    fun loadLibraries() {
        loading = true; error = null
        scope.launch {
            when (val result = repository.ugreenLibraries()) {
                is MediaReadResult.Success -> { libraries = result.value; selectedLibrary = null; videos = emptyList() }
                is MediaReadResult.Failure -> error = "无法读取绿联媒体库，请检查连接后重试。"
            }
            loading = false
        }
    }

    fun openVideo(video: UGreenVideo) {
        pendingVideo = video; detailError = null; detail = null; loading = true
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
                is MediaReadResult.Success -> { results = result.value.movies + result.value.tv; searched = true; error = null }
                is MediaReadResult.Failure -> error = "搜索失败，请稍后重试。"
            }
            searchLoading = false
        }
    }

    fun goBack() {
        when {
            detail != null -> { detail = null; detailError = null }
            searching -> { searching = false; searched = false; results = emptyList(); error = null; detailError = null }
            selectedLibrary != null -> { selectedLibrary = null; videos = emptyList() }
            else -> onBack()
        }
    }

    LaunchedEffect(repository, refresh) {
        loading = true; error = null
        when (val result = repository.ugreenConnection()) {
            is MediaReadResult.Success -> connection = result.value
            is MediaReadResult.Failure -> error = "无法读取绿联连接配置。"
        }
        loading = false
        if (connection?.configured == true) loadLibraries()
        if (initialVideo != null) {
            openVideo(initialVideo)
            onInitialVideoConsumed()
        }
    }
    BackHandler { goBack() }

    when {
        detail != null -> UGreenDetailContent(detail!!, imageLoader, loading, busy, detailError,
            onBack = ::goBack, onPlayback = onPlayback, onRetry = { pendingVideo?.let(::openVideo) })
        searching -> Column(Modifier.fillMaxSize()) {
            FilewayTopAppBar("搜索绿联影视", leadingIcon = R.drawable.ic_arrow_back,
                leadingDescription = "返回", onLeadingClick = ::goBack)
            Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                OutlinedTextField(query, { query = it }, label = { Text("片名") }, singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                    keyboardActions = KeyboardActions(onSearch = { searchVideos() }),
                    trailingIcon = if (query.isNotBlank()) {
                        { TextButton(onClick = { query = "" }, enabled = !searchLoading) { Text("清空") } }
                    } else null)
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    TextButton(onClick = ::searchVideos, enabled = !searchLoading && query.isNotBlank()) { Text("搜索") }
                }
                error?.let { MediaProblemCard(MediaProblem("无法搜索", it, "重试"), ::searchVideos) }
                detailError?.let { MediaProblemCard(MediaProblem("无法打开影视", it, "重试"), { pendingVideo?.let(::openVideo) }) }
            }
            when {
                searchLoading || loading -> LazyVerticalGrid(GridCells.Adaptive(112.dp), Modifier.fillMaxSize().padding(16.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                    gridItems(List(8) { it }, key = { "ugreen-search-skeleton/$it" }) { PhonePosterSkeleton() }
                }
                results.isEmpty() && error == null && detailError == null -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Text(if (searched) "没有找到相关影视" else "输入片名搜索绿联媒体库")
                }
                else -> LazyVerticalGrid(GridCells.Adaptive(112.dp), Modifier.fillMaxSize().padding(16.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                    gridItems(results, key = { it.id }) { video ->
                        MediaPosterCard(ugreenPoster(video), imageLoader) { openVideo(video) }
                    }
                }
            }
        }
        selectedLibrary != null -> Column(Modifier.fillMaxSize()) {
            FilewayTopAppBar(selectedLibrary!!.name, leadingIcon = R.drawable.ic_arrow_back,
                leadingDescription = "返回", onLeadingClick = ::goBack)
            when {
                loading -> LazyVerticalGrid(GridCells.Adaptive(112.dp), Modifier.fillMaxSize().padding(16.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                    gridItems(List(8) { it }, key = { "ugreen-library-skeleton/$it" }) { PhonePosterSkeleton() }
                }
                detailError != null -> MediaProblemCard(MediaProblem("无法打开影视", detailError!!, "重试"),
                    { pendingVideo?.let(::openVideo) }, Modifier.padding(16.dp))
                error != null -> MediaProblemCard(MediaProblem("无法读取影视", error!!, "重试"), {
                    scope.launch {
                        loading = true
                        when (val result = repository.ugreenVideos(selectedLibrary!!.id)) {
                            is MediaReadResult.Success -> { videos = result.value.items; error = null }
                            is MediaReadResult.Failure -> error = "绿联影片暂时无法读取，请重试。"
                        }
                        loading = false
                    }
                }, Modifier.padding(16.dp))
                videos.isEmpty() -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { Text("这个媒体库还没有可浏览的影视。") }
                else -> LazyVerticalGrid(GridCells.Adaptive(112.dp), Modifier.fillMaxSize().padding(16.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                    gridItems(videos, key = { it.id }) { video ->
                        MediaPosterCard(ugreenPoster(video), imageLoader) { openVideo(video) }
                    }
                }
            }
        }
        connection?.configured == true -> Column(Modifier.fillMaxSize()) {
            FilewayTopAppBar("绿联影视源", leadingIcon = R.drawable.ic_arrow_back,
                leadingDescription = "返回", onLeadingClick = onBack)
            LazyColumn(Modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                item { MediaSearchEntry(onClick = { query = ""; searched = false; results = emptyList(); searching = true; error = null; detailError = null }, placeholder = "搜索绿联电影和剧集") }
                item {
                    MediaSettingsGroup("连接状态") {
                        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text("已连接", style = PhoneMediaType.itemTitle, color = MaterialTheme.colorScheme.primary)
                            Text("${connection!!.username} · ${connection!!.host}:${connection!!.port}", style = PhoneMediaType.secondary)
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                TextButton(onClick = { refresh++ }) { Text("刷新") }
                                TextButton(onClick = { connection = connection!!.copy(configured = false) }) { Text("重新配置") }
                            }
                        }
                    }
                }
                if (loading) item { PhoneDetailLoading("正在读取媒体库") }
                error?.let { item { MediaProblemCard(MediaProblem("无法读取媒体库", it, "重试"), ::loadLibraries) } }
                if (!loading && error == null && libraries.isEmpty()) item {
                    Box(Modifier.fillMaxWidth().padding(vertical = 48.dp), contentAlignment = Alignment.Center) {
                        Text("还没有可浏览的绿联媒体库。", style = PhoneMediaType.body)
                    }
                }
                items(libraries, key = { it.id }) { library ->
                    MediaSettingsAction(library.name, "${library.videoCount} 个视频", R.drawable.ic_library) {
                        selectedLibrary = library; loading = true; error = null
                        scope.launch {
                            when (val result = repository.ugreenVideos(library.id)) {
                                is MediaReadResult.Success -> { videos = result.value.items; error = null }
                                is MediaReadResult.Failure -> error = "无法读取这个媒体库，请重试。"
                            }
                            loading = false
                        }
                    }
                }
            }
        }
        else -> UGreenConnectionForm(connection, busy, error, onBack = onBack, onSave = { host, port, username, password, insecure ->
            busy = true; error = null
            scope.launch {
                when (val result = repository.saveUGreenConnection(host, port, username, password, connection?.revision ?: 0, insecure)) {
                    is MediaReadResult.Success -> {
                        connection = result.value
                        when (val checked = repository.checkUGreenConnection()) {
                            is MediaReadResult.Success -> if (checked.value) loadLibraries()
                                else error = "连接已保存，但绿联检查失败，请确认 NAS 服务已启动。"
                            is MediaReadResult.Failure -> error = "连接已保存，但暂时无法检查绿联服务，请稍后刷新。"
                        }
                    }
                    is MediaReadResult.Failure -> error = "无法保存绿联连接，请检查地址、账号和密码。"
                }
                busy = false
            }
        })
    }
}

@Composable private fun UGreenConnectionForm(
    connection: UGreenConnection?, busy: Boolean, error: String?, onBack: () -> Unit,
    onSave: (String, Int, String, String, Boolean) -> Unit,
) {
    var host by remember(connection) { mutableStateOf(connection?.host.orEmpty()) }
    var port by remember(connection) { mutableStateOf((connection?.port ?: 9443).toString()) }
    var username by remember(connection) { mutableStateOf(connection?.username.orEmpty()) }
    var password by remember { mutableStateOf("") }
    var insecure by remember { mutableStateOf(true) }
    val valid = host.isNotBlank() && username.isNotBlank() && (password.isNotBlank() || connection?.configured == true) &&
        port.toIntOrNull() in 1..65535
    Column(Modifier.fillMaxSize()) {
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
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                TextButton(onClick = { onSave(host.trim(), port.toInt(), username.trim(), password, insecure) },
                    enabled = !busy && valid) { Text("保存并检查") }
            }
            if (busy) PhoneDetailLoading("正在连接绿联")
        }
    }
}

@Composable private fun UGreenDetailContent(
    detail: UGreenDetail, imageLoader: ImageLoader, loading: Boolean, busy: Boolean, error: String?,
    onBack: () -> Unit, onPlayback: (UGreenVideo, UGreenFile, Long) -> Unit, onRetry: () -> Unit,
) {
    val video = detail.video
    Column(Modifier.fillMaxSize()) {
        FilewayTopAppBar("影视详情", leadingIcon = R.drawable.ic_arrow_back,
            leadingDescription = "返回", onLeadingClick = onBack)
        LazyColumn(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            item { MediaBackdrop(ugreenPoster(video), imageLoader, Modifier.padding(horizontal = 16.dp)) }
            item {
                Column(Modifier.padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(ugreenVideoSubtitle(video), style = PhoneMediaType.secondary)
                    if (video.introduction.isNotBlank()) Text(video.introduction, style = PhoneMediaType.body)
                    if (video.tagline.isNotBlank()) Text(video.tagline, style = PhoneMediaType.secondary)
                }
            }
            if (error != null) item { MediaProblemCard(MediaProblem("无法读取详情", error, "重试"), onRetry, Modifier.padding(horizontal = 16.dp)) }
            if (detail.files.isEmpty()) item {
                Box(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 32.dp), contentAlignment = Alignment.Center) {
                    Text("该作品没有可播放文件。", style = PhoneMediaType.body)
                }
            }
            items(detail.files, key = { it.id }) { file ->
                MediaSettingsAction(file.name, ugreenFileSubtitle(video.type, file),
                    Art.drawable.fileway_ic_play_arrow, enabled = !busy && !loading) { onPlayback(video, file, ugreenResumeMs(detail, file)) }
            }
            if (detail.actors.isNotEmpty()) item {
                Column(Modifier.padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text("演职人员", style = PhoneMediaType.sectionTitle)
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                        items(detail.actors.take(8), key = { it.id }) { actor ->
                            Column(Modifier.width(88.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                Box(Modifier.size(64.dp).clip(CircleShape).background(MaterialTheme.colorScheme.surfaceVariant),
                                    contentAlignment = Alignment.Center) {
                                    val avatar = actor.avatar
                                    if (avatar != null) MediaImage(MediaArtwork(endpoint = avatar.url), imageLoader, Modifier.fillMaxSize())
                                    else Text(actor.name.take(1), style = PhoneMediaType.body)
                                }
                                Text(actor.name, style = PhoneMediaType.secondary, maxLines = 1)
                                Text(ugreenActorRole(actor), style = PhoneMediaType.secondary, maxLines = 1)
                            }
                        }
                    }
                }
            }
        }
    }
}

private fun ugreenPoster(video: UGreenVideo): MediaPoster = MediaPoster(
    id = video.id.toString(), title = video.name, subtitle = video.year.takeIf { it > 0 }?.toString().orEmpty(),
    poster = video.poster?.let { MediaArtwork(endpoint = it.url) },
    backdrop = video.backdrop?.let { MediaArtwork(endpoint = it.url) },
)
