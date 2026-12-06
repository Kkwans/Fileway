package io.github.kkwans.nasfilebrowser.ui

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.StatFs
import android.provider.Settings
import android.webkit.MimeTypeMap
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items as gridItems
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import coil3.compose.AsyncImage
import coil3.request.ImageRequest
import coil3.request.crossfade
import io.github.kkwans.nasfilebrowser.R
import io.github.kkwans.nasfilebrowser.ui.designsystem.FilewayTopAppBar
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private enum class LocalSortOrder(val label: String) {
    NAME_ASC("名称 A–Z"),
    MODIFIED_DESC("最新修改"),
    SIZE_DESC("体积从大到小"),
}

private enum class LocalFileType { DIRECTORY, VIDEO, AUDIO, IMAGE, TEXT, OTHER }

private data class LocalStorageRoot(val label: String, val path: String)

private val LOCAL_VIDEO_EXTS = setOf("mp4", "mkv", "mov", "avi", "webm", "m4v", "ts", "m2ts", "flv", "wmv", "3gp", "rmvb")
private val LOCAL_AUDIO_EXTS = setOf("mp3", "flac", "wav", "m4a", "aac", "ogg", "opus", "wma", "alac", "aiff")
private val LOCAL_IMAGE_EXTS = setOf("jpg", "jpeg", "png", "webp", "gif", "bmp", "heic", "heif", "avif")
private val LOCAL_TEXT_EXTS = setOf("txt", "md", "markdown", "json", "xml", "yml", "yaml", "csv", "log", "ini", "conf", "properties", "kt", "java", "go", "py", "js", "ts", "tsx", "css", "html", "sh", "sql", "gradle", "toml", "c", "cpp", "h")

private fun classifyLocalFile(file: File): LocalFileType {
    if (file.isDirectory) return LocalFileType.DIRECTORY
    val ext = file.extension.lowercase(Locale.ROOT)
    return when {
        ext in LOCAL_VIDEO_EXTS -> LocalFileType.VIDEO
        ext in LOCAL_AUDIO_EXTS -> LocalFileType.AUDIO
        ext in LOCAL_IMAGE_EXTS -> LocalFileType.IMAGE
        ext in LOCAL_TEXT_EXTS -> LocalFileType.TEXT
        else -> LocalFileType.OTHER
    }
}

private fun localFileIcon(type: LocalFileType): Int = when (type) {
    LocalFileType.DIRECTORY -> R.drawable.ic_folder
    LocalFileType.VIDEO -> R.drawable.ic_video
    LocalFileType.AUDIO -> R.drawable.ic_audio
    LocalFileType.IMAGE -> R.drawable.ic_image
    LocalFileType.TEXT, LocalFileType.OTHER -> R.drawable.ic_file
}

@Composable
internal fun LocalDeviceBrowseEntryCard(enabled: Boolean, onClick: () -> Unit) {
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick),
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.7f)),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Surface(
                modifier = Modifier.size(40.dp),
                shape = RoundedCornerShape(12.dp),
                color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.7f),
            ) {
                Box(contentAlignment = Alignment.Center) {
                    FilewayIcon(
                        R.drawable.ic_storage,
                        null,
                        Modifier.size(20.dp),
                        tint = MaterialTheme.colorScheme.primary,
                    )
                }
            }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    "直接浏览本机文件",
                    style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                    color = MaterialTheme.colorScheme.onSurface,
                )
                Text(
                    "免登录服务器 · 浏览本机存储并查看图片、视频与文档",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            FilewayIcon(
                R.drawable.ic_arrow_forward,
                null,
                Modifier.size(18.dp),
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun LocalDeviceBrowserScreen(
    connected: Boolean,
    onBack: () -> Unit,
    onOpenMedia: (File) -> Unit,
) {
    val context = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle

    fun checkPermission(): Boolean = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
        Environment.isExternalStorageManager()
    } else {
        context.checkSelfPermission(Manifest.permission.READ_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED
    }

    var hasAccess by remember { mutableStateOf(checkPermission()) }
    val legacyPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        hasAccess = granted
    }
    DisposableEffect(lifecycle) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) hasAccess = checkPermission()
        }
        lifecycle.addObserver(observer)
        onDispose { lifecycle.removeObserver(observer) }
    }

    val storageRoots = remember(context) { discoverLocalStorageRoots(context) }
    val primaryRoot = storageRoots.firstOrNull()?.path ?: Environment.getExternalStorageDirectory().absolutePath
    var currentRootPath by rememberSaveable { mutableStateOf(primaryRoot) }
    var currentPath by rememberSaveable { mutableStateOf(primaryRoot) }
    var sortOrder by rememberSaveable { mutableStateOf(LocalSortOrder.NAME_ASC) }
    var gridMode by rememberSaveable { mutableStateOf(false) }
    var showHidden by rememberSaveable { mutableStateOf(false) }
    var searchOpen by rememberSaveable { mutableStateOf(false) }
    var searchQuery by rememberSaveable { mutableStateOf("") }
    var sortMenuOpen by remember { mutableStateOf(false) }
    var refreshTick by remember { mutableIntStateOf(0) }

    var entries by remember { mutableStateOf<List<File>>(emptyList()) }
    var loading by remember { mutableStateOf(false) }
    var readError by remember { mutableStateOf<String?>(null) }

    var viewerImages by remember { mutableStateOf<List<File>?>(null) }
    var viewerImageIndex by remember { mutableIntStateOf(0) }
    var viewerTextFile by remember { mutableStateOf<File?>(null) }

    val storageSummary = remember(currentRootPath, hasAccess) {
        runCatching {
            val stat = StatFs(currentRootPath)
            val free = stat.availableBytes
            val total = stat.totalBytes
            "可用 ${readableSize(free)} / 共 ${readableSize(total)}"
        }.getOrNull()
    }

    LaunchedEffect(currentPath, hasAccess, showHidden, sortOrder, refreshTick) {
        if (!hasAccess) {
            entries = emptyList()
            readError = null
            return@LaunchedEffect
        }
        loading = true
        readError = null
        val (loaded, err) = withContext(Dispatchers.IO) {
            val dir = File(currentPath)
            if (!dir.exists() || !dir.isDirectory) return@withContext emptyList<File>() to "目录不存在或不可访问"
            val raw = dir.listFiles() ?: return@withContext emptyList<File>() to "无法读取该目录内容"
            val filtered = raw.filter { showHidden || !it.name.startsWith(".") }
            val sorted = filtered.sortedWith(
                compareByDescending<File> { it.isDirectory }.then(
                    when (sortOrder) {
                        LocalSortOrder.NAME_ASC -> compareBy(String.CASE_INSENSITIVE_ORDER) { it.name }
                        LocalSortOrder.MODIFIED_DESC -> compareByDescending<File> { it.lastModified() }
                            .thenBy(String.CASE_INSENSITIVE_ORDER) { it.name }
                        LocalSortOrder.SIZE_DESC -> compareByDescending<File> { if (it.isDirectory) 0L else it.length() }
                            .thenBy(String.CASE_INSENSITIVE_ORDER) { it.name }
                    },
                ),
            )
            sorted to null
        }
        entries = loaded
        readError = err
        loading = false
    }

    val visibleEntries = remember(entries, searchQuery) {
        val q = searchQuery.trim()
        if (q.isEmpty()) entries else entries.filter { it.name.contains(q, ignoreCase = true) }
    }

    val canNavigateUp = remember(currentPath, currentRootPath) {
        val cur = File(currentPath).canonicalPath
        val root = File(currentRootPath).canonicalPath
        cur != root && cur.startsWith(root)
    }

    fun navigateUpOrExit() {
        when {
            viewerImages != null -> viewerImages = null
            viewerTextFile != null -> viewerTextFile = null
            searchOpen -> {
                searchOpen = false
                searchQuery = ""
            }
            canNavigateUp -> {
                val parent = File(currentPath).parentFile
                if (parent != null && parent.canonicalPath.startsWith(File(currentRootPath).canonicalPath)) {
                    currentPath = parent.absolutePath
                } else {
                    currentPath = currentRootPath
                }
            }
            else -> onBack()
        }
    }

    BackHandler { navigateUpOrExit() }

    if (viewerImages != null) {
        LocalImageGalleryViewer(
            images = viewerImages!!,
            initialIndex = viewerImageIndex,
            onClose = { viewerImages = null },
        )
        return
    }

    if (viewerTextFile != null) {
        LocalTextFileViewer(
            file = viewerTextFile!!,
            onClose = { viewerTextFile = null },
        )
        return
    }

    fun openEntry(file: File) {
        when (classifyLocalFile(file)) {
            LocalFileType.DIRECTORY -> {
                searchQuery = ""
                currentPath = file.absolutePath
            }
            LocalFileType.VIDEO, LocalFileType.AUDIO -> onOpenMedia(file)
            LocalFileType.IMAGE -> {
                val imgs = visibleEntries.filter { classifyLocalFile(it) == LocalFileType.IMAGE }
                val idx = imgs.indexOfFirst { it.absolutePath == file.absolutePath }.coerceAtLeast(0)
                viewerImageIndex = idx
                viewerImages = imgs.ifEmpty { listOf(file) }
            }
            LocalFileType.TEXT -> viewerTextFile = file
            LocalFileType.OTHER -> openLocalFileWithSystem(context, file)
        }
    }

    Scaffold(
        topBar = {
            Surface(color = MaterialTheme.colorScheme.background) {
                Box(Modifier.statusBarsPadding()) {
                    FilewayTopAppBar(
                        storageRoots.firstOrNull { it.path == currentRootPath }?.label ?: "本机文件",
                        storageSummary ?: "免登录本机目录浏览",
                        R.drawable.ic_arrow_back,
                        "返回",
                        ::navigateUpOrExit,
                    ) {
                        FilewayIconButton(onClick = { searchOpen = !searchOpen; if (!searchOpen) searchQuery = "" }) {
                            FilewayIcon(R.drawable.ic_search, "筛选当前目录")
                        }
                        FilewayTextButton(onClick = onBack) {
                            Text(if (connected) "回服务器" else "连接服务器")
                        }
                    }
                }
            }
        },
        containerColor = MaterialTheme.colorScheme.background,
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding),
        ) {
            if (!hasAccess) {
                LocalStoragePermissionPrompt(
                    onRequest = {
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                            val intent = Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION).apply {
                                data = Uri.parse("package:${context.packageName}")
                            }
                            runCatching { context.startActivity(intent) }.onFailure {
                                runCatching { context.startActivity(Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION)) }
                            }
                        } else {
                            legacyPermission.launch(Manifest.permission.READ_EXTERNAL_STORAGE)
                        }
                    },
                )
                return@Column
            }

            if (storageRoots.size > 1) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState())
                        .padding(horizontal = 16.dp, vertical = 6.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    storageRoots.forEach { root ->
                        FilterChip(
                            selected = root.path == currentRootPath,
                            onClick = {
                                currentRootPath = root.path
                                currentPath = root.path
                                searchQuery = ""
                            },
                            label = { Text(root.label) },
                            shape = RoundedCornerShape(12.dp),
                        )
                    }
                }
            }

            if (searchOpen) {
                OutlinedTextField(
                    value = searchQuery,
                    onValueChange = { searchQuery = it },
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 6.dp),
                    placeholder = { Text("筛选当前目录文件名…") },
                    singleLine = true,
                    shape = RoundedCornerShape(14.dp),
                )
            }

            LocalPathBreadcrumbs(
                rootLabel = storageRoots.firstOrNull { it.path == currentRootPath }?.label ?: "本机存储",
                rootPath = currentRootPath,
                currentPath = currentPath,
                onNavigate = { target ->
                    searchQuery = ""
                    currentPath = target
                },
            )

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    "${visibleEntries.size} 项",
                    style = MaterialTheme.typography.labelMedium.copy(fontFeatureSettings = "tnum"),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.weight(1f),
                )
                Box {
                    FilewayTextButton(onClick = { sortMenuOpen = true }) {
                        Text(sortOrder.label)
                        FilewayIcon(R.drawable.ic_expand_more, null, Modifier.size(18.dp))
                    }
                    DropdownMenu(expanded = sortMenuOpen, onDismissRequest = { sortMenuOpen = false }) {
                        LocalSortOrder.entries.forEach { option ->
                            DropdownMenuItem(
                                text = { Text(option.label) },
                                onClick = {
                                    sortOrder = option
                                    sortMenuOpen = false
                                },
                            )
                        }
                        HorizontalDivider()
                        DropdownMenuItem(
                            text = { Text(if (showHidden) "隐藏以 . 开头的文件" else "显示隐藏文件") },
                            onClick = {
                                showHidden = !showHidden
                                sortMenuOpen = false
                            },
                        )
                    }
                }
                FilewayTextButton(onClick = { gridMode = !gridMode }) {
                    Text(if (gridMode) "列表" else "网格")
                }
            }

            when {
                loading -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator(Modifier.size(28.dp), strokeWidth = 2.5.dp)
                }
                readError != null -> Box(Modifier.fillMaxSize().padding(24.dp), contentAlignment = Alignment.Center) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        Text(readError!!, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error)
                        FilewayOutlinedButton(onClick = { refreshTick++ }) { Text("重试") }
                    }
                }
                visibleEntries.isEmpty() -> Box(Modifier.fillMaxSize().padding(24.dp), contentAlignment = Alignment.Center) {
                    Text(
                        if (searchQuery.isNotBlank()) "当前目录没有匹配“$searchQuery”的文件" else "此目录为空",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                gridMode -> LazyVerticalGrid(
                    columns = GridCells.Adaptive(minSize = 112.dp),
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(16.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    gridItems(visibleEntries, key = { it.absolutePath }) { file ->
                        LocalFileGridCard(file) { openEntry(file) }
                    }
                }
                else -> LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    items(visibleEntries, key = { it.absolutePath }) { file ->
                        LocalFileListRow(file) { openEntry(file) }
                    }
                }
            }
        }
    }
}

@Composable
private fun LocalStoragePermissionPrompt(onRequest: () -> Unit) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .padding(24.dp),
        contentAlignment = Alignment.Center,
    ) {
        Surface(
            modifier = Modifier.widthIn(max = 400.dp).fillMaxWidth(),
            shape = RoundedCornerShape(20.dp),
            color = MaterialTheme.colorScheme.surface,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.65f)),
        ) {
            Column(
                modifier = Modifier.padding(24.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Surface(
                    modifier = Modifier.size(56.dp),
                    shape = RoundedCornerShape(16.dp),
                    color = MaterialTheme.colorScheme.primaryContainer,
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        FilewayIcon(R.drawable.ic_storage, null, Modifier.size(28.dp), tint = MaterialTheme.colorScheme.primary)
                    }
                }
                Text("需要本机文件访问权限", style = MaterialTheme.typography.titleMedium)
                Text(
                    "授权后即可免登录直接浏览本机存储目录，并使用内置播放器与查看器打开图片、视频、音频和文本文件。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.height(4.dp))
                FilewayButton(
                    onClick = onRequest,
                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                ) {
                    Text("前往授权本机存储访问")
                }
            }
        }
    }
}

@Composable
private fun LocalPathBreadcrumbs(
    rootLabel: String,
    rootPath: String,
    currentPath: String,
    onNavigate: (String) -> Unit,
) {
    val relative = currentPath.removePrefix(rootPath).trimStart(File.separatorChar)
    val parts = if (relative.isBlank()) emptyList() else relative.split(File.separatorChar).filter { it.isNotBlank() }
    val scroll = rememberScrollState()
    LaunchedEffect(currentPath) { scroll.animateScrollTo(scroll.maxValue) }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .horizontalScroll(scroll)
            .padding(horizontal = 16.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Surface(
            onClick = { onNavigate(rootPath) },
            shape = RoundedCornerShape(8.dp),
            color = if (parts.isEmpty()) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainerLow,
        ) {
            Text(
                rootLabel,
                modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                style = MaterialTheme.typography.labelMedium,
                color = if (parts.isEmpty()) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        var acc = rootPath
        parts.forEachIndexed { idx, segment ->
            acc = File(acc, segment).absolutePath
            val target = acc
            val isLast = idx == parts.lastIndex
            Text("›", color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.labelMedium)
            Surface(
                onClick = { if (!isLast) onNavigate(target) },
                shape = RoundedCornerShape(8.dp),
                color = if (isLast) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainerLow,
            ) {
                Text(
                    segment,
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                    style = MaterialTheme.typography.labelMedium,
                    color = if (isLast) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                )
            }
        }
    }
}

@Composable
private fun LocalFileListRow(file: File, onClick: () -> Unit) {
    val type = remember(file.absolutePath, file.isDirectory) { classifyLocalFile(file) }
    val dateLabel = remember(file.lastModified()) {
        SimpleDateFormat("yyyy/MM/dd HH:mm", Locale.getDefault()).format(Date(file.lastModified()))
    }
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surface,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 60.dp)
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            if (type == LocalFileType.IMAGE) {
                AsyncImage(
                    model = ImageRequest.Builder(LocalContext.current).data(file).crossfade(true).build(),
                    contentDescription = file.name,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.size(44.dp).clip(RoundedCornerShape(10.dp))
                        .background(MaterialTheme.colorScheme.surfaceContainerHigh),
                )
            } else {
                Surface(
                    modifier = Modifier.size(44.dp),
                    shape = RoundedCornerShape(10.dp),
                    color = if (type == LocalFileType.DIRECTORY) MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.55f)
                    else MaterialTheme.colorScheme.surfaceContainerHigh,
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        FilewayIcon(
                            localFileIcon(type),
                            null,
                            Modifier.size(22.dp),
                            tint = if (type == LocalFileType.DIRECTORY) MaterialTheme.colorScheme.primary
                            else MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    file.name,
                    style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Medium),
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    if (file.isDirectory) dateLabel else "${readableSize(file.length())} · $dateLabel",
                    style = MaterialTheme.typography.bodySmall.copy(fontFeatureSettings = "tnum"),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                )
            }
            if (file.isDirectory) {
                FilewayIcon(R.drawable.ic_arrow_forward, null, Modifier.size(16.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

@Composable
private fun LocalFileGridCard(file: File, onClick: () -> Unit) {
    val type = remember(file.absolutePath, file.isDirectory) { classifyLocalFile(file) }
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surface,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier.padding(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .aspectRatio(1f)
                    .clip(RoundedCornerShape(10.dp))
                    .background(
                        if (type == LocalFileType.DIRECTORY) MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.45f)
                        else MaterialTheme.colorScheme.surfaceContainerHigh,
                    ),
                contentAlignment = Alignment.Center,
            ) {
                if (type == LocalFileType.IMAGE) {
                    AsyncImage(
                        model = ImageRequest.Builder(LocalContext.current).data(file).crossfade(true).build(),
                        contentDescription = file.name,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize(),
                    )
                } else {
                    FilewayIcon(
                        localFileIcon(type),
                        null,
                        Modifier.size(32.dp),
                        tint = if (type == LocalFileType.DIRECTORY) MaterialTheme.colorScheme.primary
                        else MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            Text(
                file.name,
                style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.Medium),
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun LocalImageGalleryViewer(images: List<File>, initialIndex: Int, onClose: () -> Unit) {
    val pager = rememberPagerState(initialIndex.coerceIn(0, (images.size - 1).coerceAtLeast(0))) { images.size }
    val current = images.getOrNull(pager.currentPage)
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black),
    ) {
        HorizontalPager(
            state = pager,
            modifier = Modifier.fillMaxSize(),
        ) { page ->
            val file = images[page]
            var scale by remember(file.absolutePath) { mutableFloatStateOf(1f) }
            var offset by remember(file.absolutePath) { mutableStateOf(Offset.Zero) }
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .pointerInput(file.absolutePath) {
                        detectTapGestures(onDoubleTap = {
                            if (scale > 1.1f) {
                                scale = 1f
                                offset = Offset.Zero
                            } else {
                                scale = 2.5f
                            }
                        })
                    }
                    .pointerInput(file.absolutePath) {
                        detectTransformGestures { _, pan, zoom, _ ->
                            val nextScale = (scale * zoom).coerceIn(1f, 5f)
                            scale = nextScale
                            offset = if (nextScale > 1f) offset + pan else Offset.Zero
                        }
                    },
                contentAlignment = Alignment.Center,
            ) {
                AsyncImage(
                    model = ImageRequest.Builder(LocalContext.current).data(file).build(),
                    contentDescription = file.name,
                    contentScale = ContentScale.Fit,
                    modifier = Modifier
                        .fillMaxSize()
                        .graphicsLayer(
                            scaleX = scale,
                            scaleY = scale,
                            translationX = offset.x,
                            translationY = offset.y,
                        ),
                )
            }
        }
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .statusBarsPadding()
                .background(Color.Black.copy(alpha = 0.45f))
                .padding(horizontal = 8.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            FilewayIconButton(onClick = onClose) {
                FilewayIcon(R.drawable.ic_arrow_back, "返回", tint = Color.White)
            }
            Column(Modifier.weight(1f)) {
                Text(
                    current?.name.orEmpty(),
                    style = MaterialTheme.typography.titleSmall,
                    color = Color.White,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    "${pager.currentPage + 1} / ${images.size}" + (current?.let { " · ${readableSize(it.length())}" } ?: ""),
                    style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                    color = Color.White.copy(alpha = 0.78f),
                )
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun LocalTextFileViewer(file: File, onClose: () -> Unit) {
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current
    var content by remember(file.absolutePath) { mutableStateOf<String?>(null) }
    var error by remember(file.absolutePath) { mutableStateOf<String?>(null) }
    LaunchedEffect(file.absolutePath) {
        val (text, err) = withContext(Dispatchers.IO) {
            try {
                if (file.length() > 2L * 1024 * 1024) {
                    null to "文件超过 2 MB，请使用外部应用打开查看"
                } else {
                    file.readText(Charsets.UTF_8) to null
                }
            } catch (e: Exception) {
                null to (e.message ?: "无法读取文本内容")
            }
        }
        content = text
        error = err
    }
    Scaffold(
        topBar = {
            Surface(color = MaterialTheme.colorScheme.background) {
                Box(Modifier.statusBarsPadding()) {
                    FilewayTopAppBar(
                        file.name,
                        readableSize(file.length()),
                        R.drawable.ic_arrow_back,
                        "返回",
                        onClose,
                    ) {
                        if (content != null) {
                            FilewayTextButton(onClick = {
                                clipboard.setText(AnnotatedString(content!!))
                                Toast.makeText(context, "已复制全部文本", Toast.LENGTH_SHORT).show()
                            }) { Text("复制") }
                        }
                    }
                }
            }
        },
        containerColor = MaterialTheme.colorScheme.background,
    ) { padding ->
        when {
            error != null -> Box(Modifier.fillMaxSize().padding(padding).padding(24.dp), contentAlignment = Alignment.Center) {
                Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text(error!!, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error)
                    FilewayOutlinedButton(onClick = { openLocalFileWithSystem(context, file) }) { Text("使用其他应用打开") }
                }
            }
            content == null -> Box(Modifier.fillMaxSize().padding(padding), contentAlignment = Alignment.Center) {
                CircularProgressIndicator(Modifier.size(28.dp), strokeWidth = 2.5.dp)
            }
            else -> SelectionContainer {
                Text(
                    text = content!!,
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(padding)
                        .verticalScroll(rememberScrollState())
                        .padding(16.dp),
                    style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                    color = MaterialTheme.colorScheme.onBackground,
                )
            }
        }
    }
}

private fun discoverLocalStorageRoots(context: android.content.Context): List<LocalStorageRoot> {
    val result = mutableListOf<LocalStorageRoot>()
    val primary = Environment.getExternalStorageDirectory()
    if (primary != null) {
        result += LocalStorageRoot("本机存储", primary.absolutePath)
    }
    val dirs = context.getExternalFilesDirs(null).orEmpty().filterNotNull()
    dirs.forEachIndexed { idx, dir ->
        if (idx == 0) return@forEachIndexed
        val rootPath = dir.absolutePath.substringBefore("/Android/data", missingDelimiterValue = "")
        if (rootPath.isNotBlank() && result.none { it.path == rootPath } && File(rootPath).exists()) {
            result += LocalStorageRoot("外部存储 $idx", rootPath)
        }
    }
    return result
}

private fun openLocalFileWithSystem(context: android.content.Context, file: File) {
    runCatching {
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.updates", file)
        val mime = MimeTypeMap.getSingleton().getMimeTypeFromExtension(file.extension.lowercase(Locale.ROOT)) ?: "*/*"
        val intent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, mime)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        context.startActivity(Intent.createChooser(intent, "打开文件"))
    }.onFailure {
        Toast.makeText(context, "没有可打开此文件的应用", Toast.LENGTH_SHORT).show()
    }
}
