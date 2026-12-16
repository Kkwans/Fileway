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
import io.github.kkwans.nasfilebrowser.ui.adaptive.FilewayBackHandler as BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items as gridItems
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil3.compose.AsyncImage
import coil3.request.ImageRequest
import coil3.request.crossfade
import io.github.kkwans.fileway.design.R as Art
import io.github.kkwans.nasfilebrowser.R
import io.github.kkwans.nasfilebrowser.app.DocumentPreviewController
import io.github.kkwans.nasfilebrowser.app.FileLayout
import io.github.kkwans.nasfilebrowser.app.ResourceRef
import io.github.kkwans.nasfilebrowser.ui.adaptive.FilewaySplitWorkspace
import io.github.kkwans.nasfilebrowser.ui.adaptive.LocalFilewayWindowLayout
import io.github.kkwans.nasfilebrowser.ui.adaptive.LocalTabletLayoutConfig
import io.github.kkwans.nasfilebrowser.ui.adaptive.SplitPaneSpec
import io.github.kkwans.nasfilebrowser.ui.adaptive.rememberFilewaySplitWorkspaceState
import io.github.kkwans.nasfilebrowser.ui.designsystem.FilewayFilterPill
import io.github.kkwans.nasfilebrowser.ui.designsystem.FilewayFilterPillBar
import io.github.kkwans.nasfilebrowser.ui.designsystem.FilewayFilterPillItem
import io.github.kkwans.nasfilebrowser.ui.designsystem.FilewaySelectionRow
import io.github.kkwans.nasfilebrowser.ui.designsystem.FilewaySettingsCard
import io.github.kkwans.nasfilebrowser.ui.designsystem.FilewayTopAppBar
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private enum class LocalWorkspaceTab(val label: String, val icon: Int) {
    FILES("文件", R.drawable.ic_folder),
    RECENT("最近", R.drawable.ic_nav_history_077),
    FAVORITES("收藏", R.drawable.ic_bookmark),
    TAGS("标签", R.drawable.ic_tag),
}

private enum class LocalSortOrder(val label: String) {
    NAME_ASC("名称 A–Z"),
    MODIFIED_DESC("最新修改"),
    SIZE_DESC("体积从大到小"),
}

private enum class LocalCategoryFilter(val label: String) {
    ALL("全部"),
    VIDEO("视频"),
    IMAGE("图片"),
    AUDIO("音频"),
    TEXT("文档"),
}

private enum class LocalFileType { DIRECTORY, VIDEO, AUDIO, IMAGE, TEXT, OTHER }

private data class LocalOpenRequest(val file: File, val siblings: List<File>)

private fun File.openPreferenceKey() = when (val ext = extension.lowercase(Locale.ROOT)) {
    "md", "markdown" -> "markdown"
    else -> ext
}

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
        ext == "pdf" || ext in LOCAL_TEXT_EXTS -> LocalFileType.TEXT
        else -> LocalFileType.OTHER
    }
}

private fun localFileIcon(type: LocalFileType): Int = when (type) {
    LocalFileType.DIRECTORY -> R.drawable.ic_folder
    LocalFileType.VIDEO -> R.drawable.ic_file_video_clean
    LocalFileType.AUDIO -> R.drawable.ic_audio
    LocalFileType.IMAGE -> R.drawable.ic_image
    LocalFileType.TEXT, LocalFileType.OTHER -> R.drawable.ic_file
}

private fun File.toLocalResourceRef(): ResourceRef {
    val type = when (classifyLocalFile(this)) {
        LocalFileType.DIRECTORY -> ""
        LocalFileType.VIDEO -> "video"
        LocalFileType.AUDIO -> "audio"
        LocalFileType.IMAGE -> "image"
        LocalFileType.TEXT -> if (extension.equals("pdf", ignoreCase = true)) "pdf" else "text"
        LocalFileType.OTHER -> ""
    }
    val modified = if (lastModified() > 0L) {
        SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.US).format(Date(lastModified()))
    } else ""
    return ResourceRef(
        path = absolutePath,
        wirePath = absolutePath,
        name = name,
        directory = isDirectory,
        type = type,
        size = if (isDirectory) 0L else length().coerceAtLeast(0L),
        modified = modified,
    )
}

private val localVideoThumbCache = android.util.LruCache<String, android.graphics.Bitmap>(96)

@Composable
internal fun LocalVideoThumbnail(
    file: File,
    modifier: Modifier,
    contentScale: ContentScale,
) {
    val key = remember(file.absolutePath, file.lastModified()) { "${file.absolutePath}|${file.lastModified()}" }
    var bitmap by remember(key) { mutableStateOf(localVideoThumbCache.get(key)) }
    LaunchedEffect(key) {
        if (bitmap != null) return@LaunchedEffect
        val loaded = withContext(Dispatchers.IO) {
            runCatching {
                android.media.ThumbnailUtils.createVideoThumbnail(file, android.util.Size(480, 320), null)
            }.getOrNull()
        }
        if (loaded != null) {
            localVideoThumbCache.put(key, loaded)
            bitmap = loaded
        }
    }
    Box(modifier.background(MaterialTheme.colorScheme.surfaceContainer), contentAlignment = Alignment.Center) {
        val current = bitmap
        if (current != null) {
            androidx.compose.foundation.Image(
                bitmap = current.asImageBitmap(),
                contentDescription = file.name,
                modifier = Modifier.fillMaxSize(),
                contentScale = contentScale,
            )
        } else {
            FilewayIcon(R.drawable.ic_file_video_clean, null, Modifier.size(28.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun LocalNativeFileCollection(
    files: List<File>,
    layout: FileLayout,
    resetKey: Any?,
    modifier: Modifier = Modifier,
    selecting: Boolean = false,
    selectedPaths: Set<String> = emptySet(),
    secondaryFiles: List<File> = emptyList(),
    secondaryHeader: (@Composable () -> Unit)? = null,
    footer: (@Composable () -> Unit)? = null,
    bottomPadding: androidx.compose.ui.unit.Dp = 0.dp,
    onOpen: (File) -> Unit,
    onMore: (File) -> Unit,
    onToggleSelect: (File) -> Unit = {},
    onStartSelect: (File) -> Unit = {},
) {
    val context = LocalContext.current
    FileCollection(
        entries = files,
        layout = layout,
        modifier = modifier,
        description = layout.collectionDescription(),
        resetKey = resetKey,
        keyOf = { it.absolutePath },
        secondaryEntries = secondaryFiles,
        secondaryHeader = secondaryHeader,
        footer = if (footer != null || bottomPadding > 0.dp) {
            {
                Column {
                    footer?.invoke()
                    if (bottomPadding > 0.dp) Spacer(Modifier.height(bottomPadding))
                }
            }
        } else null,
    ) { file ->
        val ref = remember(file.absolutePath, file.length(), file.lastModified()) { file.toLocalResourceRef() }
        val fileType = remember(file.absolutePath, file.isDirectory) { classifyLocalFile(file) }
        FileEntry(
            model = null,
            file = ref,
            layout = layout,
            enabled = true,
            open = {
                if (selecting) onToggleSelect(file) else onOpen(file)
            },
            details = {
                if (selecting) onToggleSelect(file)
                else onMore(file)
            },
            selected = if (selecting) file.absolutePath in selectedPaths else null,
            onSelect = { onStartSelect(file) },
            singleTapOpen = false,
            onMoreClick = { onMore(file) },
            remoteArtwork = when (fileType) {
                LocalFileType.IMAGE -> {
                    { artModifier, scale, _ ->
                        AsyncImage(
                            model = ImageRequest.Builder(context).data(file).crossfade(true).build(),
                            contentDescription = file.name,
                            modifier = artModifier,
                            contentScale = scale,
                        )
                    }
                }
                LocalFileType.VIDEO -> {
                    { artModifier, scale, _ ->
                        LocalVideoThumbnail(file, artModifier, scale)
                    }
                }
                else -> null
            },
        )
    }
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
                modifier = Modifier.size(38.dp),
                shape = RoundedCornerShape(11.dp),
                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                border = BorderStroke(0.5.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)),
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
                    "本机文件工作台（免登录）",
                    style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                    color = MaterialTheme.colorScheme.onSurface,
                )
                Text(
                    "像远程服务器一样浏览本机目录 · 支持搜索、收藏、标签与媒体播放列表",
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
    onOpenMedia: (File, List<File>) -> Unit,
) {
    val context = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val windowLayout = LocalFilewayWindowLayout.current
    val useDual = LocalTabletLayoutConfig.current.useWorkspaceDualPane(windowLayout)
    val workspace by remember(context) { LocalWorkspaceStore.state(context) }.collectAsStateWithLifecycle()
    val visibilityMode by remember(context) { FileVisibilityRules.mode(context) }.collectAsStateWithLifecycle()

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
    var activeTab by rememberSaveable { mutableStateOf(LocalWorkspaceTab.FILES) }
    var currentRootPath by rememberSaveable { mutableStateOf(primaryRoot) }
    var currentPath by rememberSaveable { mutableStateOf(primaryRoot) }
    var sortOrder by rememberSaveable { mutableStateOf(LocalSortOrder.MODIFIED_DESC) }
    LaunchedEffect(currentPath) {
        val savedName = FileVisibilityRules.directorySortOrder(context, "local|$currentPath")
        sortOrder = LocalSortOrder.entries.firstOrNull { it.name == savedName } ?: LocalSortOrder.MODIFIED_DESC
    }
    var categoryFilter by rememberSaveable { mutableStateOf(LocalCategoryFilter.ALL) }
    var layout by rememberSaveable { mutableStateOf(FileLayout.COVER) }
    var layoutMenuOpen by remember { mutableStateOf(false) }
    var selecting by rememberSaveable { mutableStateOf(false) }
    var selectedPaths by remember { mutableStateOf<Set<String>>(emptySet()) }
    var foldedExpanded by remember(currentPath) { mutableStateOf(false) }
    var searchOpen by rememberSaveable { mutableStateOf(false) }
    var searchQuery by rememberSaveable { mutableStateOf("") }
    var recursiveSearch by rememberSaveable { mutableStateOf(false) }
    var sortMenuOpen by remember { mutableStateOf(false) }
    var refreshTick by remember { mutableIntStateOf(0) }
    var selectedTag by rememberSaveable { mutableStateOf<String?>(null) }
    var newTagDialogOpen by remember { mutableStateOf(false) }
    var newTagName by remember { mutableStateOf("") }
    var actionFile by remember { mutableStateOf<File?>(null) }
    var actionSiblings by remember { mutableStateOf(emptyList<File>()) }
    var inspectedFile by remember { mutableStateOf<File?>(null) }
    var inspectedSiblings by remember { mutableStateOf(emptyList<File>()) }
    LaunchedEffect(useDual, actionFile) {
        if (useDual && actionFile != null) {
            inspectedFile = actionFile
            inspectedSiblings = actionSiblings
            actionFile = null
        }
    }
    var openRequest by remember { mutableStateOf<LocalOpenRequest?>(null) }
    val openPreferences = remember(context) { context.getSharedPreferences("local-open-defaults", android.content.Context.MODE_PRIVATE) }

    var entries by remember { mutableStateOf<List<File>>(emptyList()) }
    var searchResults by remember { mutableStateOf<List<File>>(emptyList()) }
    var searchingRecursive by remember { mutableStateOf(false) }
    var loading by remember { mutableStateOf(false) }
    var readError by remember { mutableStateOf<String?>(null) }

    var viewerImages by remember { mutableStateOf<List<File>?>(null) }
    var viewerImageIndex by remember { mutableIntStateOf(0) }
    var viewerDocumentPath by rememberSaveable { mutableStateOf<String?>(null) }
    val documentScope = rememberCoroutineScope()
    val browserState = rememberSaveableStateHolder()
    val localDocuments = remember(context.applicationContext, documentScope) {
        DocumentPreviewController(context.applicationContext, documentScope, isCurrent = { false })
    }
    DisposableEffect(localDocuments) { onDispose { localDocuments.close() } }
    LaunchedEffect(viewerDocumentPath, currentRootPath, hasAccess) {
        val path = viewerDocumentPath
        if (path != null && hasAccess) {
            val file = File(path)
            localDocuments.openDevice(File(currentRootPath), file, file.toLocalResourceRef())
        } else {
            localDocuments.close()
            if (!hasAccess) viewerDocumentPath = null
        }
    }

    val storageStats by produceState<Pair<Long, Long>?>(null, currentRootPath, hasAccess, refreshTick) {
        if (!hasAccess) value = null
        else value = withContext(Dispatchers.IO) {
            runCatching { StatFs(currentRootPath).let { it.availableBytes to it.totalBytes } }.getOrNull()
        }
    }
    val storageSummary = remember(storageStats) {
        storageStats?.let { (avail, total) ->
            "可用 ${readableSize(avail)} / 共 ${readableSize(total)}"
        }
    }

    LaunchedEffect(currentPath, hasAccess, sortOrder, refreshTick) {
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
            val sorted = raw.sortedWith(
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

    LaunchedEffect(searchQuery, recursiveSearch, currentPath, hasAccess) {
        val q = searchQuery.trim()
        if (!recursiveSearch || q.isEmpty() || !hasAccess) {
            searchResults = emptyList()
            searchingRecursive = false
            return@LaunchedEffect
        }
        searchingRecursive = true
        searchResults = withContext(Dispatchers.IO) {
            val found = ArrayList<File>(64)
            val queue = ArrayDeque<File>()
            queue.add(File(currentPath))
            var visitedDirs = 0
            while (queue.isNotEmpty() && found.size < 200 && visitedDirs < 600) {
                val dir = queue.removeFirst()
                visitedDirs++
                val children = dir.listFiles() ?: continue
                for (child in children) {
                    if (child.name.contains(q, ignoreCase = true)) {
                        found.add(child)
                        if (found.size >= 200) break
                    }
                    if (child.isDirectory && !child.name.startsWith(".")) {
                        queue.addLast(child)
                    }
                }
            }
            found
        }
        searchingRecursive = false
    }

    val filePartition = remember(entries, searchQuery, recursiveSearch, searchResults, categoryFilter, visibilityMode) {
        val q = searchQuery.trim()
        val base = when {
            q.isNotEmpty() && recursiveSearch -> searchResults
            q.isNotEmpty() -> entries.filter { it.name.contains(q, ignoreCase = true) }
            else -> entries
        }
        val byCat = if (categoryFilter == LocalCategoryFilter.ALL) base else base.filter { file ->
            when (categoryFilter) {
                LocalCategoryFilter.ALL -> true
                LocalCategoryFilter.VIDEO -> classifyLocalFile(file) == LocalFileType.VIDEO
                LocalCategoryFilter.IMAGE -> classifyLocalFile(file) == LocalFileType.IMAGE
                LocalCategoryFilter.AUDIO -> classifyLocalFile(file) == LocalFileType.AUDIO
                LocalCategoryFilter.TEXT -> classifyLocalFile(file) == LocalFileType.TEXT
            }
        }
        if (q.isNotEmpty()) FilePartition(byCat, emptyList())
        else FileVisibilityRules.split(byCat, visibilityMode) { it.name }
    }
    val normalEntries = filePartition.normal
    val expandedHiddenEntries = if (foldedExpanded) filePartition.hidden else emptyList()
    val foldedCount = filePartition.hidden.size
    val visibleEntries = remember(normalEntries, expandedHiddenEntries) { normalEntries + expandedHiddenEntries }

    val canNavigateUp = remember(currentPath, currentRootPath) {
        val cur = File(currentPath).canonicalPath
        val root = File(currentRootPath).canonicalPath
        cur != root && cur.startsWith(root)
    }

    fun navigateBackInsideWorkspace() {
        when {
            viewerImages != null -> viewerImages = null
            viewerDocumentPath != null -> viewerDocumentPath = null
            newTagDialogOpen -> newTagDialogOpen = false
            actionFile != null -> actionFile = null
            layoutMenuOpen -> layoutMenuOpen = false
            sortMenuOpen -> sortMenuOpen = false
            selecting -> {
                selecting = false
                selectedPaths = emptySet()
            }
            searchOpen -> {
                searchOpen = false
                searchQuery = ""
                recursiveSearch = false
            }
            activeTab != LocalWorkspaceTab.FILES -> activeTab = LocalWorkspaceTab.FILES
            canNavigateUp -> {
                val parent = File(currentPath).parentFile
                currentPath = if (parent != null && parent.canonicalPath.startsWith(File(currentRootPath).canonicalPath)) {
                    parent.absolutePath
                } else currentRootPath
            }
            // Mini-program exit model: system back never exits Local Device Browser.
            // Only the top-right exit button exits back to main server/login.
            else -> Unit
        }
    }

    BackHandler { navigateBackInsideWorkspace() }

    if (viewerImages != null) {
        LocalImageGalleryViewer(
            images = viewerImages!!,
            initialIndex = viewerImageIndex,
            onClose = { viewerImages = null },
        )
        return
    }

    viewerDocumentPath?.let { path ->
        DocumentPreviewScreen(localDocuments, onClose = { viewerDocumentPath = null },
            onDownload = {}, canDownload = false,
            onOpenExternal = { openLocalFileWithSystem(context, File(path)) })
        return
    }

    fun openEntry(file: File, contextList: List<File>, useDefault: Boolean = true) {
        val type = classifyLocalFile(file)
        if (useDefault && type != LocalFileType.DIRECTORY && type != LocalFileType.OTHER) {
            when (openPreferences.getString(file.openPreferenceKey(), "internal")) {
                "ask" -> {
                    openRequest = LocalOpenRequest(file, contextList)
                    return
                }
                "external" -> {
                    if (openLocalFileWithSystem(context, file, choose = false)) {
                        LocalWorkspaceStore.recordRecent(context, file.absolutePath)
                    } else openRequest = LocalOpenRequest(file, contextList)
                    return
                }
            }
        }
        when (type) {
            LocalFileType.DIRECTORY -> {
                activeTab = LocalWorkspaceTab.FILES
                searchQuery = ""
                recursiveSearch = false
                currentPath = file.absolutePath
            }
            LocalFileType.VIDEO, LocalFileType.AUDIO -> {
                LocalWorkspaceStore.recordRecent(context, file.absolutePath)
                val siblings = contextList.filter { classifyLocalFile(it) == type }
                    .ifEmpty {
                        file.parentFile?.listFiles().orEmpty()
                            .filter { classifyLocalFile(it) == type }
                            .sortedWith(compareBy(String.CASE_INSENSITIVE_ORDER) { it.name })
                    }
                onOpenMedia(file, siblings)
            }
            LocalFileType.IMAGE -> {
                LocalWorkspaceStore.recordRecent(context, file.absolutePath)
                val imgs = contextList.filter { classifyLocalFile(it) == LocalFileType.IMAGE }
                    .ifEmpty {
                        file.parentFile?.listFiles().orEmpty()
                            .filter { classifyLocalFile(it) == LocalFileType.IMAGE }
                            .sortedWith(compareBy(String.CASE_INSENSITIVE_ORDER) { it.name })
                    }
                val idx = imgs.indexOfFirst { it.absolutePath == file.absolutePath }.coerceAtLeast(0)
                viewerImageIndex = idx
                viewerImages = imgs.ifEmpty { listOf(file) }
            }
            LocalFileType.TEXT -> {
                LocalWorkspaceStore.recordRecent(context, file.absolutePath)
                viewerDocumentPath = file.absolutePath
            }
            LocalFileType.OTHER -> {
                LocalWorkspaceStore.recordRecent(context, file.absolutePath)
                openLocalFileWithSystem(context, file)
            }
        }
    }

    val useRail = windowLayout.useNavigationRail
    val bodyContent: @Composable (Modifier) -> Unit = { bodyModifier ->
        Column(bodyModifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
            val showingSubdirBack = activeTab == LocalWorkspaceTab.FILES && canNavigateUp
            val capacityBelow = !selecting && activeTab == LocalWorkspaceTab.FILES && hasAccess && !useRail &&
                (windowLayout.widthDp < (if (showingSubdirBack) 424 else 370) *
                    androidx.compose.ui.platform.LocalDensity.current.fontScale.coerceAtLeast(1f))
            Surface(color = MaterialTheme.colorScheme.background) {
                Box(Modifier.statusBarsPadding()) {
                    FilewayTopAppBar(
                        if (selecting) "已选择 ${selectedPaths.size} 项" else when (activeTab) {
                            LocalWorkspaceTab.FILES -> storageRoots.firstOrNull { it.path == currentRootPath }?.label ?: "本机文件"
                            LocalWorkspaceTab.RECENT -> "最近访问"
                            LocalWorkspaceTab.FAVORITES -> "收藏"
                            LocalWorkspaceTab.TAGS -> "标签"
                        },
                        when {
                            selecting -> "长按可多选文件"
                            capacityBelow || !hasAccess -> null
                            activeTab == LocalWorkspaceTab.FILES -> storageSummary
                            else -> "本机存储"
                        },
                        if (selecting) R.drawable.art_close else if (showingSubdirBack) R.drawable.ic_arrow_back else null,
                        if (selecting) "退出多选" else if (showingSubdirBack) "返回上一级" else "",
                        if (selecting) ({ selecting = false; selectedPaths = emptySet() }) else if (showingSubdirBack) ::navigateBackInsideWorkspace else null,
                    ) {
                        if (selecting) {
                            FilewayTextButton(onClick = {
                                selectedPaths = if (selectedPaths.size == visibleEntries.size) emptySet()
                                else visibleEntries.map { it.absolutePath }.toSet()
                                if (selectedPaths.isEmpty()) selecting = false
                            }) { Text(if (selectedPaths.size == visibleEntries.size) "全不选" else "全选") }
                            FilewayTextButton(onClick = {
                                selectedPaths.forEach { p ->
                                    if (p !in workspace.favoritePaths) LocalWorkspaceStore.toggleFavorite(context, p)
                                }
                                selecting = false; selectedPaths = emptySet()
                            }, enabled = selectedPaths.isNotEmpty()) { Text("收藏") }
                        } else {
                            if (activeTab == LocalWorkspaceTab.FILES) {
                                FilewayIconButton(onClick = { searchOpen = !searchOpen; if (!searchOpen) { searchQuery = ""; recursiveSearch = false } }) {
                                    FilewayIcon(R.drawable.ic_search, "搜索本机文件")
                                }
                            } else if (activeTab == LocalWorkspaceTab.RECENT && workspace.recentPaths.isNotEmpty()) {
                                FilewayTextButton(onClick = { LocalWorkspaceStore.clearRecent(context) }) { Text("清空") }
                            } else if (activeTab == LocalWorkspaceTab.TAGS) {
                                FilewayTextButton(onClick = { newTagName = ""; newTagDialogOpen = true }) { Text("新建标签") }
                            }
                            FilewayIconButton(onClick = { layoutMenuOpen = true }) {
                                FilewayIcon(
                                    if (layout == FileLayout.LIST || layout == FileLayout.DETAIL) R.drawable.media_ic_list else R.drawable.media_ic_grid_four,
                                    "切换布局方式",
                                )
                            }
                            if (!useRail) {
                                FilewayIconButton(onClick = onBack) {
                                    FilewayIcon(
                                        R.drawable.media_ic_sign_out,
                                        if (connected) "返回服务器" else "退出本机文件",
                                    )
                                }
                            }
                        }
                    }
                }
            }

            if (capacityBelow && storageSummary != null) {
                Text(storageSummary, Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, bottom = 6.dp),
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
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

            when (activeTab) {
                LocalWorkspaceTab.FILES -> {
                    if (storageRoots.size > 1) {
                        FilewayFilterPillBar(
                            items = storageRoots.map { FilewayFilterPillItem(it.path, it.label) },
                            selected = currentRootPath,
                            onSelect = { path ->
                                currentRootPath = path
                                currentPath = path
                                searchQuery = ""
                                recursiveSearch = false
                            },
                            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 4.dp),
                        )
                    }

                    if (searchOpen) {
                        Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            OutlinedTextField(
                                value = searchQuery,
                                onValueChange = { searchQuery = it },
                                modifier = Modifier.fillMaxWidth(),
                                placeholder = { Text(if (recursiveSearch) "搜索当前目录及子目录…" else "筛选当前目录文件名…") },
                                singleLine = true,
                                shape = RoundedCornerShape(14.dp),
                            )
                            FilewayFilterPillBar(
                                items = listOf(
                                    FilewayFilterPillItem(false, "当前目录"),
                                    FilewayFilterPillItem(true, "递归搜索子目录"),
                                ),
                                selected = recursiveSearch,
                                onSelect = { recursiveSearch = it },
                                contentPadding = PaddingValues(vertical = 2.dp),
                                trailing = {
                                    if (searchingRecursive) {
                                        CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
                                    }
                                },
                            )
                        }
                    }

                    if (canNavigateUp) {
                        LocalPathBreadcrumbs(
                            rootLabel = storageRoots.firstOrNull { it.path == currentRootPath }?.label ?: "本机存储",
                            rootPath = currentRootPath,
                            currentPath = currentPath,
                            onNavigate = { target ->
                                searchQuery = ""
                                recursiveSearch = false
                                currentPath = target
                            },
                        )
                    }

                    FilewayFilterPillBar(
                        items = LocalCategoryFilter.entries.map { FilewayFilterPillItem(it, it.label) },
                        selected = categoryFilter,
                        onSelect = { categoryFilter = it },
                        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 4.dp),
                    )

                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 2.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text(
                            "${visibleEntries.size} 项",
                            style = MaterialTheme.typography.labelMedium.copy(fontFeatureSettings = "tnum"),
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.weight(1f),
                        )
                        FilewayTextButton(onClick = { sortMenuOpen = true }) {
                            Text(sortOrder.label)
                            FilewayIcon(R.drawable.ic_expand_more, null, Modifier.size(18.dp))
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
                        visibleEntries.isEmpty() && foldedCount == 0 -> Box(Modifier.fillMaxSize().padding(24.dp), contentAlignment = Alignment.Center) {
                            Text(
                                if (searchQuery.isNotBlank()) "没有匹配“$searchQuery”的文件" else "此目录为空",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        else -> LocalNativeFileCollection(
                            files = normalEntries,
                            layout = layout,
                            resetKey = listOf("local-files", currentPath, sortOrder, categoryFilter, visibilityMode, searchQuery, recursiveSearch),
                            modifier = Modifier.weight(1f).fillMaxWidth(),
                            selecting = selecting,
                            selectedPaths = selectedPaths,
                            secondaryFiles = expandedHiddenEntries,
                            secondaryHeader = if (expandedHiddenEntries.isNotEmpty()) {
                                { HiddenFilesSectionDivider(expandedHiddenEntries.size) }
                            } else null,
                            footer = if (foldedCount > 0) {
                                { FoldedSystemFilesBar(foldedCount, foldedExpanded) { foldedExpanded = !foldedExpanded } }
                            } else null,
                            bottomPadding = if (useRail) WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding() else 0.dp,
                            onOpen = { openEntry(it, visibleEntries) },
                            onMore = { actionSiblings = visibleEntries; actionFile = it },
                            onToggleSelect = { f ->
                                selectedPaths = if (f.absolutePath in selectedPaths) selectedPaths - f.absolutePath else selectedPaths + f.absolutePath
                                if (selectedPaths.isEmpty()) selecting = false
                            },
                            onStartSelect = { f ->
                                selecting = true
                                selectedPaths = selectedPaths + f.absolutePath
                            },
                        )
                    }
                }

                LocalWorkspaceTab.RECENT -> {
                    val recentFiles = remember(workspace.recentPaths) {
                        workspace.recentPaths.map(::File).filter { it.exists() }
                    }
                    if (recentFiles.isEmpty()) {
                        Box(Modifier.fillMaxSize().padding(24.dp), contentAlignment = Alignment.Center) {
                            Text("还没有本机最近访问记录", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    } else {
                        LocalNativeFileCollection(
                            files = recentFiles,
                            layout = layout,
                            resetKey = listOf("local-recent", recentFiles.size),
                            modifier = Modifier.weight(1f).fillMaxWidth(),
                            bottomPadding = if (useRail) WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding() else 0.dp,
                            onOpen = { openEntry(it, recentFiles) },
                            onMore = { actionSiblings = recentFiles; actionFile = it },
                        )
                    }
                }

                LocalWorkspaceTab.FAVORITES -> {
                    val favFiles = remember(workspace.favoritePaths) {
                        workspace.favoritePaths.map(::File).filter { it.exists() }
                            .sortedWith(compareByDescending<File> { it.isDirectory }.thenBy(String.CASE_INSENSITIVE_ORDER) { it.name })
                    }
                    if (favFiles.isEmpty()) {
                        Box(Modifier.fillMaxSize().padding(24.dp), contentAlignment = Alignment.Center) {
                            Text("还没有收藏的本机文件，点击文件右侧“更多”即可收藏", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    } else {
                        LocalNativeFileCollection(
                            files = favFiles,
                            layout = layout,
                            resetKey = listOf("local-favorites", favFiles.size),
                            modifier = Modifier.weight(1f).fillMaxWidth(),
                            bottomPadding = if (useRail) WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding() else 0.dp,
                            onOpen = { openEntry(it, favFiles) },
                            onMore = { actionSiblings = favFiles; actionFile = it },
                        )
                    }
                }

                LocalWorkspaceTab.TAGS -> {
                    Column(Modifier.weight(1f).fillMaxWidth()) {
                        FilewayFilterPillBar(
                            items = buildList {
                                add(FilewayFilterPillItem<String?>(null, "全部已打标"))
                                workspace.tags.forEach { tag ->
                                    val count = workspace.fileTags.values.count { tag in it }
                                    add(FilewayFilterPillItem(tag, "$tag ($count)"))
                                }
                            },
                            selected = selectedTag,
                            onSelect = { selectedTag = it },
                            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
                        )
                        val taggedFiles = remember(workspace.fileTags, selectedTag) {
                            workspace.fileTags.entries
                                .filter { (_, tags) -> selectedTag == null || selectedTag in tags }
                                .map { File(it.key) }
                                .filter { it.exists() }
                                .sortedWith(compareBy(String.CASE_INSENSITIVE_ORDER) { it.name })
                        }
                        if (taggedFiles.isEmpty()) {
                            Box(Modifier.fillMaxSize().padding(24.dp), contentAlignment = Alignment.Center) {
                                Text("暂无匹配该标签的本机文件，点击文件右侧“更多”可添加标签", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        } else {
                            LocalNativeFileCollection(
                                files = taggedFiles,
                                layout = layout,
                                resetKey = listOf("local-tags", selectedTag, taggedFiles.size),
                                modifier = Modifier.weight(1f).fillMaxWidth(),
                                bottomPadding = if (useRail) WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding() else 0.dp,
                                onOpen = { openEntry(it, taggedFiles) },
                                onMore = { actionSiblings = taggedFiles; actionFile = it },
                            )
                        }
                    }
                }
            }
        }
    }

    if (useRail) {
        val colors = MaterialTheme.colorScheme
        val isLightCanvas = colors.surface.luminance() > 0.5f
        val railSurface = if (isLightCanvas) Color(0xFFF6F8FC) else Color(0xFF0E131D)
        Row(Modifier.fillMaxSize().background(colors.background)) {
            NavigationRail(
                modifier = Modifier
                    .width(80.dp)
                    .fillMaxHeight(),
                containerColor = railSurface,
                windowInsets = WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Start),
                header = {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        modifier = Modifier.padding(top = 6.dp, bottom = 10.dp),
                    ) {
                        FilewayIconButton(onClick = onBack, modifier = Modifier.size(48.dp)) {
                            FilewayIcon(
                                R.drawable.media_ic_sign_out,
                                if (connected) "返回服务器" else "退出本机文件",
                                Modifier.size(22.dp),
                                tint = colors.onSurfaceVariant,
                            )
                        }
                    }
                },
            ) {
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .verticalScroll(rememberScrollState())
                        .navigationBarsPadding()
                        .selectableGroup(),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    LocalWorkspaceTab.entries.forEach { tab ->
                        val selected = activeTab == tab
                        val interactionSource = remember { MutableInteractionSource() }
                        val pressed by interactionSource.collectIsPressedAsState()
                        val pressScale by animateFloatAsState(
                            targetValue = if (pressed) 0.95f else 1f,
                            animationSpec = spring(dampingRatio = 0.84f, stiffness = 600f),
                            label = "local_rail_pill_scale",
                        )
                        val shape = RoundedCornerShape(14.dp)
                        Surface(
                            modifier = Modifier
                                .size(width = 56.dp, height = 50.dp)
                                .graphicsLayer { scaleX = pressScale; scaleY = pressScale }
                                .clip(shape)
                                .selectable(
                                    selected = selected,
                                    interactionSource = interactionSource,
                                    indication = null,
                                    role = Role.Tab,
                                    onClick = { activeTab = tab },
                                ),
                            shape = shape,
                            color = if (selected) colors.primary.copy(alpha = if (isLightCanvas) 0.12f else 0.18f) else Color.Transparent,
                            border = if (selected) BorderStroke(0.5.dp, colors.primary.copy(alpha = if (isLightCanvas) 0.35f else 0.45f)) else null,
                        ) {
                            Column(
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(2.dp, Alignment.CenterVertically),
                            ) {
                                FilewayIcon(
                                    tab.icon,
                                    tab.label,
                                    Modifier.size(21.dp),
                                    tint = if (selected) colors.primary else colors.onSurfaceVariant,
                                )
                                Text(
                                    text = tab.label,
                                    style = MaterialTheme.typography.labelSmall.copy(
                                        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                                    ),
                                    color = if (selected) colors.primary else colors.onSurfaceVariant,
                                    maxLines = 1,
                                )
                            }
                        }
                    }
                }
            }
            VerticalDivider(
                thickness = 0.5.dp,
                color = colors.outlineVariant.copy(alpha = if (isLightCanvas) 0.55f else 0.40f),
            )
            if (useDual) {
                val splitState = rememberFilewaySplitWorkspaceState(
                    sceneKey = "local_device_browser",
                    spec = SplitPaneSpec(defaultRatio = 0.38f, minLeftDp = 300f, minRightDp = 360f),
                )
                FilewaySplitWorkspace(
                    state = splitState,
                    modifier = Modifier.weight(1f),
                    listPane = {
                        browserState.SaveableStateProvider("browser") {
                            bodyContent(Modifier.fillMaxSize())
                        }
                    },
                    detailPane = {
                        LocalDeviceInspectorPane(
                            file = inspectedFile?.takeIf { it.exists() },
                            siblings = inspectedSiblings,
                            currentPath = currentPath,
                            storageStats = storageStats,
                            entryCount = entries.size,
                            workspace = workspace,
                            onSearchClick = {
                                activeTab = LocalWorkspaceTab.FILES
                                searchOpen = !searchOpen
                                if (!searchOpen) { searchQuery = ""; recursiveSearch = false }
                            },
                            onLayoutClick = { layoutMenuOpen = true },
                            onOpen = { f, sibs -> openEntry(f, sibs, useDefault = false) },
                            onOpenWith = { f, sibs -> openRequest = LocalOpenRequest(f, sibs) },
                            onToggleFavorite = { f -> LocalWorkspaceStore.toggleFavorite(context, f.absolutePath) },
                            onToggleTag = { f, tag -> LocalWorkspaceStore.toggleFileTag(context, f.absolutePath, tag) },
                            onCreateTag = { newTagName = ""; newTagDialogOpen = true },
                            onClear = { inspectedFile = null },
                        )
                    },
                )
            } else {
                browserState.SaveableStateProvider("browser") { bodyContent(Modifier.weight(1f)) }
            }
        }
    } else {
        Scaffold(
            containerColor = MaterialTheme.colorScheme.background,
            bottomBar = {
                NavigationBar(containerColor = MaterialTheme.colorScheme.surface) {
                    LocalWorkspaceTab.entries.forEach { tab ->
                        NavigationBarItem(
                            selected = activeTab == tab,
                            onClick = { activeTab = tab },
                            icon = { FilewayIcon(tab.icon, tab.label, Modifier.size(22.dp)) },
                            label = { Text(tab.label) },
                        )
                    }
                }
            },
        ) { innerPadding ->
            browserState.SaveableStateProvider("browser") {
                bodyContent(Modifier.padding(bottom = innerPadding.calculateBottomPadding()))
            }
        }
    }

    openRequest?.let { request ->
        val file = request.file
        val key = file.openPreferenceKey()
        val default = openPreferences.getString(key, "internal")
        var external by rememberSaveable(file.absolutePath) { mutableStateOf(default == "external") }
        fun launch(rememberChoice: Boolean) {
            if (external && !openLocalFileWithSystem(context, file, choose = !rememberChoice)) return
            if (rememberChoice) openPreferences.edit().putString(key, if (external) "external" else "internal").apply()
            openRequest = null
            if (external) LocalWorkspaceStore.recordRecent(context, file.absolutePath)
            else openEntry(file, request.siblings, useDefault = false)
        }
        FileOperationSheet("打开方式", { openRequest = null }) {
            Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(file.name, maxLines = 2, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyMedium)
                FilewaySelectionRow("栖卷内置", selected = !external) { external = false }
                FilewaySelectionRow("其他应用", "由系统选择可用的应用", selected = external) { external = true }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    FilewayOutlinedButton({ launch(false) }, Modifier.weight(1f)) { Text("仅此一次") }
                    FilewayButton({ launch(true) }, Modifier.weight(1f)) { Text("始终用于 ${key.uppercase(Locale.ROOT)}") }
                }
                if (default != "ask") {
                    FilewayTextButton({
                        openPreferences.edit().putString(key, "ask").apply()
                        openRequest = null
                        context.showFilewayFeedback("下次打开此类文件时询问")
                    }) { Text("以后每次询问") }
                }
            }
        }
    }

    if (!useDual) actionFile?.let { file ->
        val isFav = file.absolutePath in workspace.favoritePaths
        val currentTags = workspace.fileTags[file.absolutePath].orEmpty()
        val folderStats by produceState<Pair<Long, Int>?>(null, file.absolutePath) {
            if (!file.isDirectory) { value = null; return@produceState }
            value = withContext(Dispatchers.IO) {
                var totalBytes = 0L
                var count = 0
                val stack = ArrayDeque<File>()
                stack.add(file)
                var visited = 0
                while (stack.isNotEmpty() && visited < 4000) {
                    val cur = stack.removeFirst()
                    val children = cur.listFiles() ?: continue
                    for (c in children) {
                        visited++
                        if (c.isDirectory) {
                            stack.addLast(c)
                        } else {
                            totalBytes += c.length().coerceAtLeast(0L)
                            count++
                        }
                    }
                }
                totalBytes to count
            }
        }
        FileOperationSheet(file.name, { actionFile = null }) {
            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                val sizeSummary = if (file.isDirectory) {
                    folderStats?.let { (bytes, cnt) -> "文件夹 · 共 $cnt 个文件 · ${readableSize(bytes)}" } ?: "文件夹 · 正在统计占用空间…"
                } else readableSize(file.length())
                Text(
                    "${file.absolutePath}\n$sizeSummary",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                FilewayButton(
                    onClick = { actionFile = null; openEntry(file, actionSiblings, useDefault = false) },
                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                ) {
                    Text(when (classifyLocalFile(file)) {
                        LocalFileType.DIRECTORY -> "打开文件夹"
                        LocalFileType.VIDEO, LocalFileType.AUDIO -> "立即播放"
                        LocalFileType.IMAGE, LocalFileType.TEXT -> "查看文件"
                        LocalFileType.OTHER -> "打开文件"
                    })
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilewayOutlinedButton(
                        onClick = { LocalWorkspaceStore.toggleFavorite(context, file.absolutePath) },
                        modifier = Modifier.weight(1f),
                    ) { Text(if (isFav) "取消收藏" else "收藏") }
                    if (!file.isDirectory && classifyLocalFile(file) != LocalFileType.OTHER) {
                        FilewayOutlinedButton(
                            onClick = { openRequest = LocalOpenRequest(file, actionSiblings); actionFile = null },
                            modifier = Modifier.weight(1f),
                        ) { Text("打开方式") }
                    }
                }
                Text("本地标签", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Row(
                    modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    workspace.tags.forEach { tag ->
                        FilewayFilterPill(
                            label = tag,
                            selected = tag in currentTags,
                            onClick = { LocalWorkspaceStore.toggleFileTag(context, file.absolutePath, tag) },
                        )
                    }
                    FilewayFilterPill(
                        label = "+ 新标签",
                        selected = false,
                        onClick = { newTagName = ""; newTagDialogOpen = true },
                    )
                }
            }
        }
    }

    if (layoutMenuOpen) {
        FileOperationSheet("排列与视图", { layoutMenuOpen = false }) {
            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                FileLayout.entries.forEach { option ->
                    FilewaySelectionRow(
                        title = option.collectionDescription(),
                        selected = layout == option,
                        onClick = { layout = option; layoutMenuOpen = false },
                    )
                }
            }
        }
    }

    if (sortMenuOpen) {
        FileOperationSheet("排序与隐藏规则", { sortMenuOpen = false }) {
            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("排序方式", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
                LocalSortOrder.entries.forEach { option ->
                    FilewaySelectionRow(
                        title = option.label,
                        selected = sortOrder == option,
                        onClick = {
                            sortOrder = option
                            FileVisibilityRules.setDirectorySortOrder(context, "local|$currentPath", option.name)
                            sortMenuOpen = false
                        },
                    )
                }
                HorizontalDivider(Modifier.padding(vertical = 4.dp), color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
                Text("系统与隐藏文件", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
                FileVisibilityMode.entries.forEach { mode ->
                    FilewaySelectionRow(
                        title = mode.title,
                        subtitle = mode.subtitle,
                        selected = visibilityMode == mode,
                        onClick = { FileVisibilityRules.setMode(context, mode); sortMenuOpen = false },
                    )
                }
            }
        }
    }

    if (newTagDialogOpen) {
        FilewayAlertDialog(
            onDismissRequest = { newTagDialogOpen = false },
            title = { Text("新建本地标签") },
            text = {
                OutlinedTextField(
                    value = newTagName,
                    onValueChange = { newTagName = it.take(24) },
                    label = { Text("标签名称") },
                    singleLine = true,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth(),
                )
            },
            confirmButton = {
                FilewayTextButton(
                    onClick = {
                        LocalWorkspaceStore.createTag(context, newTagName)
                        actionFile?.let { LocalWorkspaceStore.toggleFileTag(context, it.absolutePath, newTagName) }
                        newTagDialogOpen = false
                    },
                    enabled = newTagName.trim().isNotEmpty(),
                ) { Text("确定") }
            },
            dismissButton = { FilewayTextButton({ newTagDialogOpen = false }) { Text("取消") } },
        )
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
                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        FilewayIcon(R.drawable.ic_folder, null, Modifier.size(28.dp), tint = MaterialTheme.colorScheme.primary)
                    }
                }
                Text("需要本机文件访问权限", style = MaterialTheme.typography.titleMedium)
                Text(
                    "授权后即可免登录浏览本机全部存储目录，并使用内置播放器、图片浏览器、搜索、收藏与标签功能。",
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
private fun LocalFileListRow(
    file: File,
    favorite: Boolean,
    tags: Set<String>,
    onClick: () -> Unit,
    onMore: () -> Unit,
) {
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
                .padding(start = 12.dp, end = 4.dp, top = 8.dp, bottom = 8.dp),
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
                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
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
                val suffix = buildString {
                    if (!file.isDirectory) append("${readableSize(file.length())} · ")
                    append(dateLabel)
                    if (favorite) append(" · ★")
                    if (tags.isNotEmpty()) append(" · ${tags.take(2).joinToString("/")}")
                }
                Text(
                    suffix,
                    style = MaterialTheme.typography.bodySmall.copy(fontFeatureSettings = "tnum"),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            FilewayIconButton(onClick = onMore) {
                FilewayIcon(Art.drawable.fileway_ic_more_vert, "更多操作", Modifier.size(20.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

@Composable
private fun LocalFileGridCard(
    file: File,
    favorite: Boolean,
    onClick: () -> Unit,
    onMore: () -> Unit,
) {
    val type = remember(file.absolutePath, file.isDirectory) { classifyLocalFile(file) }
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surface,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier.padding(8.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .aspectRatio(1f)
                    .clip(RoundedCornerShape(10.dp))
                    .background(MaterialTheme.colorScheme.surfaceContainerHigh),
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
                if (favorite) {
                    Surface(
                        modifier = Modifier.align(Alignment.TopStart).padding(6.dp),
                        shape = RoundedCornerShape(999.dp),
                        color = Color.Black.copy(alpha = 0.52f),
                    ) {
                        Text("★", modifier = Modifier.padding(horizontal = 6.dp, vertical = 1.dp), color = Color(0xFFFFD580), style = MaterialTheme.typography.labelSmall)
                    }
                }
            }
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    file.name,
                    modifier = Modifier.weight(1f),
                    style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.Medium),
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                IconButton(onClick = onMore, modifier = Modifier.size(28.dp)) {
                    FilewayIcon(Art.drawable.fileway_ic_more_vert, "更多", Modifier.size(16.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
    }
}

@Composable
private fun LocalImageGalleryViewer(images: List<File>, initialIndex: Int, onClose: () -> Unit) {
    val pager = rememberPagerState(initialIndex.coerceIn(0, (images.size - 1).coerceAtLeast(0))) { images.size }
    val thumbListState = rememberLazyListState()
    val scope = rememberCoroutineScope()
    var showChrome by rememberSaveable { mutableStateOf(true) }
    var showFilmstrip by rememberSaveable { mutableStateOf(true) }
    val zoomedPages = remember { mutableStateMapOf<String, Boolean>() }
    val current = images.getOrNull(pager.currentPage)
    val isCurrentZoomed = current?.let { zoomedPages[it.absolutePath] == true } == true
    LaunchedEffect(pager.currentPage, showFilmstrip) {
        if (images.size > 1 && showFilmstrip) {
            runCatching { thumbListState.animateScrollToItem(pager.currentPage) }
        }
    }
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black),
    ) {
        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth(),
        ) {
            HorizontalPager(
                state = pager,
                modifier = Modifier.fillMaxSize(),
                beyondViewportPageCount = 1,
                userScrollEnabled = !isCurrentZoomed,
                key = { images[it].absolutePath },
            ) { page ->
                val file = images[page]
                val zoomState = me.saket.telephoto.zoomable.rememberZoomableState(
                    zoomSpec = me.saket.telephoto.zoomable.ZoomSpec(maxZoomFactor = 5f),
                )
                val imageState = me.saket.telephoto.zoomable.rememberZoomableImageState(zoomState)
                LaunchedEffect(zoomState.zoomFraction) {
                    zoomedPages[file.absolutePath] = (zoomState.zoomFraction ?: 0f) > 0.02f
                }
                me.saket.telephoto.zoomable.coil3.ZoomableAsyncImage(
                    model = ImageRequest.Builder(LocalContext.current).data(file).build(),
                    contentDescription = file.name,
                    state = imageState,
                    modifier = Modifier.fillMaxSize(),
                    contentScale = ContentScale.Fit,
                    onClick = { showChrome = !showChrome },
                )
            }
            if (showChrome) {
                Row(
                    modifier = Modifier
                        .align(Alignment.TopCenter)
                        .fillMaxWidth()
                        .background(Color.Black.copy(alpha = 0.58f))
                        .statusBarsPadding()
                        .padding(horizontal = 8.dp, vertical = 6.dp),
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
                    if (images.size > 1) {
                        FilewayIconButton(onClick = { showFilmstrip = !showFilmstrip }) {
                            FilewayIcon(
                                R.drawable.ic_playlist_play,
                                if (showFilmstrip) "隐藏图片列表" else "显示图片列表",
                                tint = if (showFilmstrip) MaterialTheme.colorScheme.primary else Color.White.copy(alpha = 0.85f),
                            )
                        }
                    }
                }
            }
        }
        if (images.size > 1 && showFilmstrip) {
            HorizontalDivider(color = Color.White.copy(alpha = 0.12f))
            LazyRow(
                state = thumbListState,
                modifier = Modifier
                    .fillMaxWidth()
                    .background(Color(0xFF0B0D11))
                    .navigationBarsPadding()
                    .padding(vertical = 10.dp),
                contentPadding = PaddingValues(horizontal = 14.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                itemsIndexed(images, key = { _, f -> f.absolutePath }) { idx, img ->
                    val active = idx == pager.currentPage
                    Surface(
                        onClick = { scope.launch { pager.animateScrollToPage(idx) } },
                        shape = RoundedCornerShape(8.dp),
                        color = Color.White.copy(alpha = 0.08f),
                        border = BorderStroke(if (active) 2.dp else 0.6.dp, if (active) Color.White else Color.White.copy(alpha = 0.25f)),
                        modifier = Modifier.height(68.dp).widthIn(min = 44.dp, max = 148.dp),
                    ) {
                        AsyncImage(
                            model = ImageRequest.Builder(LocalContext.current).data(img).crossfade(true).build(),
                            contentDescription = img.name,
                            contentScale = ContentScale.FillHeight,
                            modifier = Modifier.fillMaxHeight().wrapContentWidth(),
                        )
                    }
                }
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

private fun openLocalFileWithSystem(context: android.content.Context, file: File, choose: Boolean = true): Boolean {
    return runCatching {
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.updates", file)
        val mime = MimeTypeMap.getSingleton().getMimeTypeFromExtension(file.extension.lowercase(Locale.ROOT))
            ?: if (classifyLocalFile(file) == LocalFileType.TEXT) "text/plain" else "*/*"
        val intent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, mime)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        context.startActivity(if (choose) Intent.createChooser(intent, "打开文件") else intent)
    }.onFailure {
        context.showFilewayFeedback("没有可打开此文件的应用")
    }.isSuccess
}

@Composable
private fun LocalDeviceInspectorPane(
    file: File?,
    siblings: List<File>,
    currentPath: String,
    storageStats: Pair<Long, Long>?,
    entryCount: Int,
    workspace: LocalWorkspaceSnapshot,
    onSearchClick: () -> Unit,
    onLayoutClick: () -> Unit,
    onOpen: (File, List<File>) -> Unit,
    onOpenWith: (File, List<File>) -> Unit,
    onToggleFavorite: (File) -> Unit,
    onToggleTag: (File, String) -> Unit,
    onCreateTag: () -> Unit,
    onClear: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val navBottomPadding = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    if (file == null) {
        Box(Modifier.fillMaxSize().padding(24.dp), contentAlignment = Alignment.Center) {
            Column(
                Modifier.widthIn(max = 460.dp).fillMaxWidth().verticalScroll(rememberScrollState()).padding(bottom = navBottomPadding),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                FileTypeIcon(
                    name = "本机内部存储",
                    directory = true,
                    modifier = Modifier.size(56.dp),
                )
                Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    val directoryTitle = when (currentPath.trimEnd('/')) {
                        "/storage/emulated/0", "" -> "本机内部存储"
                        else -> File(currentPath).name.ifBlank { "本机内部存储" }
                    }
                    Text(
                        directoryTitle,
                        style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.SemiBold),
                        textAlign = TextAlign.Center,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        currentPath,
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.onSurfaceVariant,
                        textAlign = TextAlign.Center,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                FilewaySettingsCard(Modifier.fillMaxWidth()) {
                    Column(
                        Modifier.fillMaxWidth().padding(18.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(14.dp),
                    ) {
                        if (storageStats != null && storageStats.second > 0L) {
                            val (avail, total) = storageStats
                            val usedFraction = ((total - avail).toDouble() / total.toDouble()).toFloat().coerceIn(0f, 1f)
                            LinearProgressIndicator(
                                progress = { usedFraction },
                                modifier = Modifier.fillMaxWidth().height(6.dp).clip(CircleShape),
                                gapSize = 0.dp,
                                drawStopIndicator = {},
                            )
                        }
                        Row(
                            Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceEvenly,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                Text("项目数", style = MaterialTheme.typography.labelSmall, color = colors.onSurfaceVariant)
                                Text("$entryCount 项", style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold, fontFeatureSettings = "tnum"), color = colors.onSurface)
                            }
                            if (storageStats != null) {
                                Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                    Text("可用", style = MaterialTheme.typography.labelSmall, color = colors.onSurfaceVariant)
                                    Text(readableSize(storageStats.first), style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold, fontFeatureSettings = "tnum"), color = colors.primary)
                                }
                                Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                    Text("总容量", style = MaterialTheme.typography.labelSmall, color = colors.onSurfaceVariant)
                                    Text(readableSize(storageStats.second), style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold, fontFeatureSettings = "tnum"), color = colors.onSurface)
                                }
                            }
                        }
                    }
                }
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.CenterHorizontally),
                ) {
                    FilewayOutlinedButton(onClick = onSearchClick, modifier = Modifier.weight(1f)) {
                        FilewayIcon(R.drawable.ic_search, null, Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("搜索本机", maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    FilewayOutlinedButton(onClick = onLayoutClick, modifier = Modifier.weight(1f)) {
                        FilewayIcon(R.drawable.media_ic_grid_four, null, Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("切换视图", maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
        }
        return
    }

    val type = remember(file.absolutePath, file.isDirectory) { classifyLocalFile(file) }
    val isFav = file.absolutePath in workspace.favoritePaths
    val currentTags = workspace.fileTags[file.absolutePath].orEmpty()
    val modifiedText = remember(file.absolutePath, file.lastModified()) {
        if (file.lastModified() > 0L) SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.getDefault()).format(Date(file.lastModified()))
        else "未知"
    }
    Box(Modifier.fillMaxSize().padding(horizontal = 20.dp, vertical = 20.dp), contentAlignment = Alignment.TopCenter) {
        Column(
            Modifier.widthIn(max = 560.dp).fillMaxSize().verticalScroll(rememberScrollState()).padding(bottom = navBottomPadding),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text("属性与预览", Modifier.weight(1f), style = MaterialTheme.typography.titleLarge)
                FilewayIconButton(onClick = onClear) { FilewayIcon(R.drawable.ic_close, "关闭预览") }
            }
            when (type) {
                LocalFileType.IMAGE -> {
                    Surface(
                        shape = RoundedCornerShape(16.dp),
                        color = colors.surfaceContainerLow,
                        modifier = Modifier.fillMaxWidth().aspectRatio(16f / 10f).clip(RoundedCornerShape(16.dp)).clickable { onOpen(file, siblings) },
                    ) {
                        AsyncImage(
                            model = ImageRequest.Builder(LocalContext.current).data(file).crossfade(true).build(),
                            contentDescription = file.name,
                            modifier = Modifier.fillMaxSize(),
                            contentScale = ContentScale.Crop,
                        )
                    }
                }
                LocalFileType.VIDEO -> {
                    Box(
                        Modifier.fillMaxWidth().aspectRatio(16f / 9f).clip(RoundedCornerShape(16.dp)).clickable { onOpen(file, siblings) },
                        contentAlignment = Alignment.Center,
                    ) {
                        LocalVideoThumbnail(file, Modifier.fillMaxSize(), ContentScale.Crop)
                        Surface(
                            shape = RoundedCornerShape(999.dp),
                            color = Color.Black.copy(alpha = 0.52f),
                            modifier = Modifier.size(52.dp),
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                FilewayIcon(R.drawable.art_play, "播放视频", Modifier.size(26.dp), tint = Color.White)
                            }
                        }
                    }
                }
                else -> {
                    Surface(
                        shape = RoundedCornerShape(16.dp),
                        color = colors.surfaceContainerLow,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                            Surface(Modifier.size(48.dp), shape = RoundedCornerShape(12.dp), color = colors.primary.copy(alpha = 0.12f)) {
                                Box(contentAlignment = Alignment.Center) {
                                    FilewayIcon(localFileIcon(type), null, Modifier.size(24.dp), tint = colors.primary)
                                }
                            }
                            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                Text(file.name, style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                                Text(
                                    if (file.isDirectory) "本机文件夹" else "${file.extension.uppercase(Locale.ROOT).ifBlank { "文件" }} · ${readableSize(file.length())}",
                                    style = MaterialTheme.typography.bodySmall.copy(fontFeatureSettings = "tnum"),
                                    color = colors.onSurfaceVariant,
                                )
                            }
                        }
                    }
                }
            }
            if (type == LocalFileType.IMAGE || type == LocalFileType.VIDEO) {
                Text(file.name, style = MaterialTheme.typography.titleMedium)
            }
            Surface(
                shape = RoundedCornerShape(14.dp),
                color = colors.surfaceContainerLow,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("路径：${file.absolutePath}", style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
                    if (!file.isDirectory) {
                        Text("大小：${readableSize(file.length())}", style = MaterialTheme.typography.bodySmall.copy(fontFeatureSettings = "tnum"), color = colors.onSurfaceVariant)
                    }
                    Text("修改时间：$modifiedText", style = MaterialTheme.typography.bodySmall.copy(fontFeatureSettings = "tnum"), color = colors.onSurfaceVariant)
                }
            }
            FilewayButton(
                onClick = { onOpen(file, siblings) },
                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
            ) {
                Text(
                    when (type) {
                        LocalFileType.DIRECTORY -> "打开文件夹"
                        LocalFileType.VIDEO, LocalFileType.AUDIO -> "立即播放"
                        LocalFileType.IMAGE, LocalFileType.TEXT -> "查看文件"
                        LocalFileType.OTHER -> "打开文件"
                    },
                )
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                FilewayOutlinedButton(
                    onClick = { onToggleFavorite(file) },
                    modifier = Modifier.weight(1f),
                ) { Text(if (isFav) "取消收藏" else "加入收藏") }
                if (!file.isDirectory && type != LocalFileType.OTHER) {
                    FilewayOutlinedButton(
                        onClick = { onOpenWith(file, siblings) },
                        modifier = Modifier.weight(1f),
                    ) { Text("打开方式") }
                }
            }
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("本地标签", style = MaterialTheme.typography.labelLarge, color = colors.onSurfaceVariant)
                Row(
                    modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    workspace.tags.forEach { tag ->
                        FilewayFilterPill(
                            label = tag,
                            selected = tag in currentTags,
                            onClick = { onToggleTag(file, tag) },
                        )
                    }
                    FilewayFilterPill(
                        label = "+ 新建标签",
                        selected = false,
                        onClick = onCreateTag,
                    )
                }
            }
        }
    }
}
