package io.github.kkwans.nasfilebrowser.ui

import io.github.kkwans.nasfilebrowser.ui.adaptive.FilewayBackHandler as BackHandler
import androidx.activity.compose.LocalActivity
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.Alignment
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.kkwans.nasfilebrowser.app.ClientState
import io.github.kkwans.nasfilebrowser.app.ClientDestination
import io.github.kkwans.nasfilebrowser.app.destination
import io.github.kkwans.nasfilebrowser.app.ClientMainDestination
import io.github.kkwans.nasfilebrowser.app.ClientModel
import io.github.kkwans.nasfilebrowser.app.ResourceRef
import io.github.kkwans.nasfilebrowser.app.mediaKind
import io.github.kkwans.nasfilebrowser.app.mediaKey
import io.github.kkwans.nasfilebrowser.app.MediaKind
import io.github.kkwans.nasfilebrowser.app.FileLayout
import io.github.kkwans.nasfilebrowser.app.RecentSection
import io.github.kkwans.nasfilebrowser.app.TaskCenterSection
import io.github.kkwans.nasfilebrowser.app.clientPageStateKey
import io.github.kkwans.nasfilebrowser.app.connectionDraftKey
import io.github.kkwans.nasfilebrowser.app.settingsPageKey
import io.github.kkwans.nasfilebrowser.app.nextSettingsVisit
import io.github.kkwans.nasfilebrowser.R
import io.github.kkwans.nasfilebrowser.data.PlaybackSnapshot
import io.github.kkwans.nasfilebrowser.data.ProgressSync
import io.github.kkwans.nasfilebrowser.data.MediaLibraryRepository
import io.github.kkwans.nasfilebrowser.ui.medialibrary.PhoneMediaRoute
import io.github.kkwans.nasfilebrowser.ui.medialibrary.MediaLoading
import io.github.kkwans.nasfilebrowser.ui.medialibrary.MediaProblem
import io.github.kkwans.nasfilebrowser.ui.medialibrary.MediaProblemCard
import dev.chrisbanes.haze.hazeSource
import dev.chrisbanes.haze.rememberHazeState
import io.github.kkwans.nasfilebrowser.ui.designsystem.FilewayCenteredEmptyStage
import io.github.kkwans.nasfilebrowser.ui.designsystem.FilewayCompactPagerTabs
import io.github.kkwans.nasfilebrowser.ui.designsystem.FilewayTopAppBar
import io.github.kkwans.nasfilebrowser.ui.adaptive.FileDetailWorkspace
import io.github.kkwans.nasfilebrowser.ui.adaptive.FilewayPredictiveBackContainer
import io.github.kkwans.nasfilebrowser.ui.adaptive.FilewaySplitWorkspace
import io.github.kkwans.nasfilebrowser.ui.adaptive.FilewayWorkspaceHost
import io.github.kkwans.nasfilebrowser.ui.adaptive.LocalFilewayDetailFullscreenOwner
import io.github.kkwans.nasfilebrowser.ui.adaptive.LocalFilewayWindowLayout
import io.github.kkwans.nasfilebrowser.ui.adaptive.LocalFilewayWorkspaceHost
import io.github.kkwans.nasfilebrowser.ui.adaptive.LocalPredictiveBackEnabled
import io.github.kkwans.nasfilebrowser.ui.adaptive.PredictiveBackPreferences
import io.github.kkwans.nasfilebrowser.ui.adaptive.SplitPaneSpec
import io.github.kkwans.nasfilebrowser.ui.adaptive.TabletClickAction
import io.github.kkwans.nasfilebrowser.ui.adaptive.TabletWorkspacePolicy
import io.github.kkwans.nasfilebrowser.ui.adaptive.dismissEmbeddedViewersForSwitch
import io.github.kkwans.nasfilebrowser.ui.adaptive.rememberFilewaySplitWorkspaceState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import java.util.Locale

@OptIn(ExperimentalLayoutApi::class)
@Composable fun ClientApp(model: ClientModel) {
    val appContext = androidx.compose.ui.platform.LocalContext.current.applicationContext
    val predictive by PredictiveBackPreferences.observe(appContext).collectAsStateWithLifecycle()
    val uiState by model.state.collectAsStateWithLifecycle()
    val windowLayout = LocalFilewayWindowLayout.current
    val rootHaze = rememberHazeState()
    val navContext = androidx.compose.ui.platform.LocalContext.current
    val navAppearance by remember(navContext) {
        io.github.kkwans.nasfilebrowser.data.NavBarAppearancePreference.observe(navContext)
    }.collectAsStateWithLifecycle()
    val bottomBarVisible = uiState.connected && !windowLayout.useNavigationRail &&
        uiState.destination.main != null && !uiState.searchDisplayed &&
        uiState.destination.main != ClientMainDestination.MEDIA
    val toastBottomClearance = when {
        !bottomBarVisible -> 16.dp
        navAppearance.navBarStyle == io.github.kkwans.nasfilebrowser.data.FilewayNavBarStyle.FLOATING_PILL -> 94.dp
        else -> 80.dp
    }
    CompositionLocalProvider(LocalPredictiveBackEnabled provides predictive, LocalFilewayHazeState provides rootHaze) {
        Box(Modifier.fillMaxSize()) {
            Box(Modifier.fillMaxSize().hazeSource(rootHaze)) {
                io.github.kkwans.nasfilebrowser.ui.adaptive.FilewayBackHost { ClientContent(model) }
            }
            FilewayFeedbackHost(hazeState = rootHaze, bottomClearance = toastBottomClearance)
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable private fun ClientContent(model: ClientModel) {
    val state by model.state.collectAsStateWithLifecycle()
    val context = androidx.compose.ui.platform.LocalContext.current
    LaunchedEffect(model, context) {
        model.feedbackEvents.collect { event -> context.showFilewayFeedback(event.message) }
    }
    LaunchedEffect(state.previewScope) {
        context.dismissFilewayFeedback()
    }
    LaunchedEffect(state.notice, state.previewScope) {
        state.notice?.takeIf { it.isNotBlank() }?.let { message ->
            context.showFilewayFeedback(message)
            model.consumeNotice(message, state.previewScope)
        }
    }
    val recent by model.recent.collectAsStateWithLifecycle()
    val search by model.search.state.collectAsStateWithLifecycle()
    val document by model.documents.state.collectAsStateWithLifecycle()
    val documentEdit by model.documentEdits.state.collectAsStateWithLifecycle()
    val archive by model.archives.state.collectAsStateWithLifecycle()
    val archiveEntry by model.archiveEntry.state.collectAsStateWithLifecycle()
    val shell by model.shell.state.collectAsStateWithLifecycle()
    val predictiveBackEnabled = LocalPredictiveBackEnabled.current
    val windowLayout = LocalFilewayWindowLayout.current
    val tabletConfig = io.github.kkwans.nasfilebrowser.ui.adaptive.LocalTabletLayoutConfig.current
    // The file browser and both recent tabs have independent inspections,
    // including their callbacks. Never expose a previous tab's item as selected.
    val splitSceneKey = if (state.tab == "recent") "recent" else "files"
    val fileHost = remember(state.previewScope) { FilewayWorkspaceHost() }
    val recentHost = remember(state.previewScope, state.recentSection) { FilewayWorkspaceHost() }
    val workspaceHost = if (splitSceneKey == "recent") recentHost else fileHost
    val fileSplitState = rememberFilewaySplitWorkspaceState(
        sceneKey = splitSceneKey,
        spec = SplitPaneSpec(defaultRatio = tabletConfig.primaryWorkspaceDefaultRatio(), minLeftDp = 300f, minRightDp = 360f),
    )
    val supportsUnifiedFileSplit = state.connected && tabletConfig.useWorkspaceDualPane(windowLayout) &&
        !state.searchDisplayed && (state.tab == "files" || state.tab == "recent")
    LaunchedEffect(supportsUnifiedFileSplit) {
        if (!supportsUnifiedFileSplit && fileSplitState.detailFullscreen) {
            fileSplitState.setDetailFullscreen(false)
        }
    }
    val pageState = key(state.previewScope) { rememberSaveableStateHolder() }
    val settingsVisitsSaver = remember {
        androidx.compose.runtime.saveable.listSaver<Map<String, Int>, Any>(
            save = { map -> map.entries.flatMap { listOf(it.key, it.value) } },
            restore = { list -> list.chunked(2).associate { (it[0] as String) to (it[1] as Int) } },
        )
    }
    var settingsVisits by rememberSaveable(state.previewScope, stateSaver = settingsVisitsSaver) { mutableStateOf<Map<String, Int>>(emptyMap()) }
    fun openSettings(target: ClientDestination) {
        pageState.removeState(target.settingsPageKey(settingsVisits))
        settingsVisits = target.nextSettingsVisit(settingsVisits)
        model.tab(target.route)
    }
    // Keep one offline editor across auxiliary pages. Signing in discards its holder.
    // Saving a new profile assigns an ID without changing editors. Keep the in-progress form.
    val draftKey = key(state.connected, state.previewScope, state.editorVersion) {
        rememberSaveable { state.connectionDraftKey() }
    }
    val connectionDraft = if (!state.connected) key(draftKey) { rememberSaveableStateHolder() } else null
    // Device pages have no server scope. Keep their state while a viewer is open.
    val localPageState = rememberSaveableStateHolder()
    val activity = LocalActivity.current
    val focus = LocalFocusManager.current
    val keyboard = LocalSoftwareKeyboardController.current
    val imeVisible = WindowInsets.isImeVisible
    fun requestBack() {
        if (imeVisible) { keyboard?.hide(); focus.clearFocus() }
        else if (supportsUnifiedFileSplit && fileSplitState.detailFullscreen) {
            fileSplitState.setDetailFullscreen(false)
        } else if (supportsUnifiedFileSplit && workspaceHost.activeViewerKey == null && workspaceHost.inspectedFile != null) {
            workspaceHost.clearInspection()
        } else if (!model.back()) activity?.finish()
    }
    // Register before every route/early return, so an external picker result
    // survives Activity/process recreation and restores its original task.
    var uploadSourceId by rememberSaveable { mutableStateOf<String?>(null) }
    var uploadSourceGeneration by rememberSaveable { mutableLongStateOf(0L) }
    var uploadSourceRestart by rememberSaveable { mutableStateOf(false) }
    val uploadSource = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        val id = uploadSourceId; val generation = uploadSourceGeneration; val restart = uploadSourceRestart; uploadSourceId = null
        if (id != null) {
            model.openUploads()
            if (uri == null) model.uploads.sourceSelectionCanceled()
            else if (restart) model.uploads.prepareRestart(id, generation, uri)
            else model.uploads.reselectSource(id, generation, uri)
        }
    }
    var localVideoSelection by rememberSaveable { mutableStateOf<String?>(null) }
    val localVideoPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        val token = localVideoSelection
        localVideoSelection = null
        model.selectedLocalVideo(uri, token)
    }
    fun selectLocalVideo() {
        localVideoSelection = model.localVideoPickerToken()
        try { localVideoPicker.launch(arrayOf("video/*")) }
        catch (_: Exception) { localVideoSelection = null; model.localVideoPickerFailed() }
    }
    // Same-level root actions (parent directory, tab switch, exit) never animate the whole shell.
    BackHandler(state.connected || state.image != null || state.selected != null || state.tab != "files", animate = false) { requestBack() }
    BackHandler(state.startupPending) { model.cancel() }
    if (state.connected) LibraryTheme { FileTransferSheet(model); CreateDirectoryDialog(model); FolderDownloadDialog(model); UploadSelectionDialog(model)
        CreateFileDialog(model.documentEdits, model::verifyDocumentDirectory)
    }
    if (state.startupPending) {
        FilewayHazeContainer { StartupRestoreScreen(state = state, onCancel = model::cancel) }
        return
    }
    val searchShownOverlay = state.searchDisplayed && search.open
    val isAuxiliaryOverlayTab = (state.tab == "account" && state.connected) ||
        (state.tab == "admin-users" && state.connected) ||
        (state.tab == "server-settings" && state.connected) ||
        state.tab == "cache-images" ||
        state.tab == "local-files" ||
        (!state.connected && state.tab == "downloads") ||
        state.destination.isSettingsEntry ||
        state.destination == ClientDestination.UPDATES ||
        searchShownOverlay
    var lastShellTab by remember(state.previewScope, state.connected) {
        mutableStateOf(if (state.connected) "files" else "connection")
    }
    if (!isAuxiliaryOverlayTab) {
        lastShellTab = state.tab
    }
    var lastSettingsDestination by remember(state.previewScope) {
        mutableStateOf(ClientDestination.SETTINGS)
    }
    if (state.destination.isSettingsEntry) {
        lastSettingsDestination = state.destination
    }
    val overlayKind = when {
        !supportsUnifiedFileSplit && state.image != null -> ClientOverlayKind.IMAGE
        !supportsUnifiedFileSplit && documentEdit.file != null -> ClientOverlayKind.DOCUMENT_EDIT
        !supportsUnifiedFileSplit && document.file != null -> ClientOverlayKind.DOCUMENT_PREVIEW
        !supportsUnifiedFileSplit && archive.file != null -> ClientOverlayKind.ARCHIVE
        state.destination == ClientDestination.UPDATES -> ClientOverlayKind.UPDATES
        state.destination.isSettingsEntry -> ClientOverlayKind.SETTINGS
        searchShownOverlay -> ClientOverlayKind.SEARCH
        state.tab == "account" && state.connected -> ClientOverlayKind.ACCOUNT
        state.tab == "admin-users" && state.connected -> ClientOverlayKind.ADMIN_USERS
        state.tab == "server-settings" && state.connected -> ClientOverlayKind.SERVER_SETTINGS
        shell.open && state.connected -> ClientOverlayKind.SHELL
        state.tab == "cache-images" -> ClientOverlayKind.CACHE_IMAGES
        state.tab == "local-files" -> ClientOverlayKind.LOCAL_FILES
        !state.connected && state.tab == "downloads" -> ClientOverlayKind.LOCAL_DOWNLOADS
        else -> ClientOverlayKind.NONE
    }
    val hasMediaOverlay = !supportsUnifiedFileSplit && state.selected != null
    val hasOverlay = hasMediaOverlay || overlayKind != ClientOverlayKind.NONE
    val shellRootState = if (isAuxiliaryOverlayTab) state.copy(tab = lastShellTab, searchDisplayed = false) else state
    CompositionLocalProvider(
        LocalPredictiveBackEnabled provides predictiveBackEnabled,
        LocalFilewayBack provides ::requestBack,
    ) {
    Box(Modifier.fillMaxSize()) {
    Box(if (hasOverlay) Modifier.fillMaxSize().clearAndSetSemantics {} else Modifier.fillMaxSize()) {
    FilewayAppShell(model, shellRootState, ::requestBack, ::openSettings) { mainPage ->
    val state = if (mainPage == null) shellRootState else shellRootState.copy(
        tab = if (mainPage == ClientMainDestination.TASKS) shellRootState.taskCenterSection.route else mainPage.route)
    CompositionLocalProvider(LocalFilewayPageActive provides !hasOverlay) {
    val taskGroup = TaskCenterSection.forRoute(state.tab)
    if (taskGroup != null && state.connected) {
        LibraryTheme {
            TaskCenterScaffold(model, taskGroup) { pageGroup ->
                val holder = if (pageGroup == TaskCenterSection.DOWNLOADS || pageGroup == TaskCenterSection.UPLOADS) localPageState else pageState
                holder.SaveableStateProvider("taskcenter/${pageGroup.route}") {
                    when (pageGroup) {
                        TaskCenterSection.DOWNLOADS -> DownloadsScreen(model)
                        TaskCenterSection.UPLOADS -> UploadsScreen(model) { row, restart ->
                            uploadSourceId = row.id; uploadSourceGeneration = row.generation; uploadSourceRestart = restart
                            try { uploadSource.launch(arrayOf("*/*")) }
                            catch (_: Exception) { uploadSourceId = null; model.uploads.reportError("无法打开系统文件选择器，原任务保留") }
                        }
                        TaskCenterSection.BACKGROUND -> if (state.connected) ServerTasksScreen(model, state) else TaskConnectionGuide(model::showConnection)
                        TaskCenterSection.HISTORY -> OperationHistoryContent(model.operationHistory, state.connected, model::showConnection)
                    }
                }
            }
        }
    } else if (!state.connected && !state.destination.isSettingsEntry &&
        state.destination != ClientDestination.UPDATES && state.destination != ClientDestination.RECENT) {
        Column(Modifier.fillMaxSize().statusBarsPadding().consumeWindowInsets(WindowInsets.statusBars)) {
            FilewayPageHeader("连接服务器") {
                FilewayTextButton(onClick = ::selectLocalVideo) { Text("播放本机视频") }
                FilewayIconButton({ openSettings(ClientDestination.SETTINGS) }, Modifier.size(48.dp)) {
                    FilewayIcon(R.drawable.ic_settings, "本机设置", Modifier.size(24.dp))
                }
            }
            Box(Modifier.weight(1f).consumeWindowInsets(WindowInsets.navigationBars)) {
                connectionDraft?.SaveableStateProvider(draftKey) { ConnectionScreen(model, state) }
            }
            if (!imeVisible) Surface(color = MaterialTheme.colorScheme.surface) {
                Column(Modifier.fillMaxWidth().navigationBarsPadding()) {
                    HorizontalDivider(thickness = 0.5.dp, color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.65f))
                    Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                        Row(Modifier.widthIn(max = 560.dp).fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp),
                            horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                            listOf(Triple(ClientDestination.CACHE_IMAGES, "图片缓存", R.drawable.ic_image),
                                Triple(ClientDestination.DOWNLOADS, "下载文件", R.drawable.ic_download),
                                Triple(ClientDestination.CACHE_SETTINGS, "缓存设置", R.drawable.ic_settings)).forEach { (target, label, icon) ->
                                FilewayTextButton({
                                    if (target.isSettingsEntry) openSettings(target) else model.tab(target.route)
                                }, Modifier.weight(1f).heightIn(min = 48.dp)) {
                                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                        FilewayIcon(icon, null, Modifier.size(22.dp))
                                        Text(label, style = MaterialTheme.typography.labelSmall)
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    } else {
    val searchShown = state.searchDisplayed && search.open
    val pageKey = when {
        // Keep input focus and selection alive; FileCollection owns layout/filter anchors.
        searchShown -> clientPageStateKey("search", search.baseWirePath)
        state.tab == "files" -> clientPageStateKey("files", state.wirePath)
        state.tab == "library" -> "library"
        state.destination.isSettingsEntry -> state.destination.settingsPageKey(settingsVisits)
        else -> state.tab
    }
    pageState.SaveableStateProvider(pageKey) {
        LibraryTheme {
            val recentAccessState by model.recentAccess.state.collectAsStateWithLifecycle()
            val recentIsEmpty = state.tab == "recent" &&
                workspaceHost.inspectedFile == null &&
                workspaceHost.activeViewerKey == null &&
                ((state.recentSection == RecentSection.PLAYBACK && recent.isEmpty() && !state.busy) ||
                    (state.recentSection == RecentSection.ACCESS && recentAccessState.items.isEmpty() && !recentAccessState.loading))
            val isSplitTarget = supportsUnifiedFileSplit && (state.tab == "files" || (state.tab == "recent" && !recentIsEmpty))
            if (isSplitTarget) {
                val shellRegisterFullscreen = LocalFilewayDetailFullscreenOwner.current
                val workspaceFullscreenToken = remember { Any() }
                LaunchedEffect(shellRegisterFullscreen, workspaceFullscreenToken, fileSplitState.detailFullscreen) {
                    shellRegisterFullscreen(workspaceFullscreenToken, fileSplitState.detailFullscreen)
                }
                DisposableEffect(shellRegisterFullscreen, workspaceFullscreenToken) {
                    onDispose { shellRegisterFullscreen(workspaceFullscreenToken, false) }
                }
                CompositionLocalProvider(LocalFilewayWorkspaceHost provides workspaceHost) {
                    FilewaySplitWorkspace(
                        state = fileSplitState,
                        listPane = {
                            if (state.tab == "files") BrowserScreen(model, state, ::selectLocalVideo)
                            else RecentScreen(model, state, recent)
                        },
                        detailPane = {
                            FileDetailWorkspace(
                                model = model,
                                state = state,
                                host = workspaceHost,
                                splitState = fileSplitState,
                                onRequestBack = ::requestBack,
                            )
                        },
                    )
                }
            } else {
                when {
                    searchShown -> SearchScreen(model, state)
                    state.tab == "files" -> BrowserScreen(model, state, ::selectLocalVideo)
                    state.tab == "media" -> MediaCatalogDestination(model) { openSettings(ClientDestination.PLAYBACK_SETTINGS) }
                    state.tab == "cache-images" -> CacheGalleryScreen(model)
                    state.destination.isSettingsEntry -> SettingsScreen(model, state,
                        initialCategory = state.destination.initialSettingsCategory, onBack = ::requestBack)
                    state.destination == ClientDestination.UPDATES -> AppUpdatesScreen(model, onBack = ::requestBack)
                    state.tab == "library" -> LibraryPagerContent(model, state) { section -> when (section) {
                        io.github.kkwans.nasfilebrowser.app.LibrarySection.FAVORITES -> FavoritesScreen(model, state)
                        io.github.kkwans.nasfilebrowser.app.LibrarySection.TAGS -> TagsScreen(model, state)
                        // Compatibility only: old task routes render in the unified center.
                        io.github.kkwans.nasfilebrowser.app.LibrarySection.TASKS -> TaskCenterScaffold(model, TaskCenterSection.BACKGROUND) { ServerTasksScreen(model, state) }
                        io.github.kkwans.nasfilebrowser.app.LibrarySection.TRASH -> TrashScreen(model, state)
                        io.github.kkwans.nasfilebrowser.app.LibrarySection.TOOLS -> StorageToolsScreen(model, state)
                    } }
                    else -> RecentScreen(model, state, recent)
                }
            }
        }
    }
    }
    }
    }
    }
    AnimatedContent(
        targetState = overlayKind,
        modifier = Modifier.fillMaxSize(),
        transitionSpec = {
            if (targetState == ClientOverlayKind.NONE) {
                fadeIn(tween(180)) togetherWith
                    (fadeOut(tween(180)) + slideOutHorizontally(tween(220)) { it / 10 })
            } else {
                (fadeIn(tween(220)) + slideInHorizontally(tween(240)) { it / 10 }) togetherWith
                    fadeOut(tween(160))
            }
        },
        label = "clientOverlay",
    ) { kind ->
        if (kind != ClientOverlayKind.NONE) {
            FilewayPredictiveBackContainer(
                enabled = predictiveBackEnabled,
                active = kind == overlayKind && !hasMediaOverlay,
                onBack = ::requestBack,
                modifier = Modifier.fillMaxSize(),
            ) {
                Box(
                    Modifier
                        .fillMaxSize()
                        .background(
                            if (kind == ClientOverlayKind.IMAGE) androidx.compose.ui.graphics.Color.Black
                            else MaterialTheme.colorScheme.background,
                        ),
                ) {
                    when (kind) {
                        ClientOverlayKind.IMAGE -> state.image?.let { img ->
                            FilewayHazeContainer { ImageScreen(model, img) }
                        }
                        ClientOverlayKind.DOCUMENT_EDIT -> documentEdit.file?.let {
                            FilewayHazeContainer { LibraryTheme { DocumentEditorScreen(model.documentEdits, {}) } }
                        }
                        ClientOverlayKind.DOCUMENT_PREVIEW -> document.file?.let { docFile ->
                            FilewayHazeContainer {
                                LibraryTheme {
                                    DocumentPreviewScreen(
                                        model.documents,
                                        model::closeTemporaryContent,
                                        model::download,
                                        docFile.downloadId.isEmpty() && state.permissions.download && !model.isTemporaryContent(docFile),
                                        onEdit = if (docFile.downloadId.isEmpty() && state.permissions.modify && !model.isTemporaryContent(docFile)) {
                                            file, text -> model.documentEdits.open(file, text, state.previewScope)
                                        } else null,
                                        imageCache = model.cache,
                                    )
                                }
                            }
                        }
                        ClientOverlayKind.ARCHIVE -> archive.file?.let { archiveFile ->
                            FilewayHazeContainer {
                                LibraryTheme {
                                    ArchiveScreen(
                                        model.archives,
                                        ::requestBack,
                                        { model.closeArchive(); model.showFileTask() },
                                        { directory -> model.archives.close(); model.verifyDocumentDirectory(directory) },
                                        onOpenEntry = { entry -> model.openArchiveEntry(entry, state.previewScope) },
                                    )
                                    if (archiveEntry.archive?.mediaKey == archiveFile.mediaKey &&
                                        (archiveEntry.preparing || archiveEntry.canceling || archiveEntry.error != null)
                                    ) {
                                        FilewayAlertDialog(
                                            onDismissRequest = { if (archiveEntry.preparing) model.archiveEntry.cancel() else model.archiveEntry.dismissError() },
                                            title = { Text(if (archiveEntry.error != null) "包内文件未能打开" else "正在准备包内文件") },
                                            text = {
                                                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                                                    Text(archiveEntry.error ?: archiveEntry.stage)
                                                    if (archiveEntry.preparing) {
                                                        val progress = archiveEntry.progress
                                                        if (progress != null) LinearProgressIndicator(progress = { progress }, modifier = Modifier.fillMaxWidth())
                                                        else LinearProgressIndicator(Modifier.fillMaxWidth())
                                                        if (archiveEntry.size > 0) {
                                                            Text(
                                                                "${readableSize(archiveEntry.processedBytes)} / ${readableSize(archiveEntry.size)}",
                                                                style = MaterialTheme.typography.bodySmall,
                                                            )
                                                        }
                                                    }
                                                }
                                            },
                                            confirmButton = {
                                                FilewayTextButton(
                                                    { if (archiveEntry.preparing) model.archiveEntry.cancel() else model.archiveEntry.dismissError() },
                                                    enabled = !archiveEntry.canceling,
                                                ) {
                                                    Text(if (archiveEntry.preparing) "取消准备" else "关闭")
                                                }
                                            },
                                        )
                                    }
                                }
                            }
                        }
                        ClientOverlayKind.ACCOUNT -> FilewayHazeContainer {
                            CompositionLocalProvider(LocalFilewaySessionModel provides model) {
                                LibraryTheme { AccountSettingsScreen(model.accountSettings, ::requestBack, model::disconnect) }
                            }
                        }
                        ClientOverlayKind.ADMIN_USERS -> FilewayHazeContainer {
                            CompositionLocalProvider(LocalFilewaySessionModel provides model) {
                                LibraryTheme { AdminUsersScreen(model.adminUsers, ::requestBack, model::disconnect) }
                            }
                        }
                        ClientOverlayKind.SERVER_SETTINGS -> FilewayHazeContainer {
                            CompositionLocalProvider(LocalFilewaySessionModel provides model) {
                                LibraryTheme { ServerSettingsScreen(model.serverSettings, ::requestBack, model::disconnect) }
                            }
                        }
                        ClientOverlayKind.SHELL -> FilewayHazeContainer {
                            CompositionLocalProvider(LocalFilewaySessionModel provides model) {
                                LibraryTheme { ShellScreen(model.shell, model::finishShellNavigation) }
                            }
                        }
                        ClientOverlayKind.CACHE_IMAGES -> FilewayHazeContainer { CacheGalleryScreen(model) }
                        ClientOverlayKind.LOCAL_FILES -> FilewayHazeContainer {
                            localPageState.SaveableStateProvider("local-files") {
                                LibraryTheme {
                                    LocalDeviceBrowserScreen(
                                        connected = state.connected,
                                        onBack = {
                                            localPageState.removeState("local-files")
                                            model.closeLocalDeviceBrowser()
                                        },
                                        onOpenMedia = { file, siblings -> model.openLocalDeviceMedia(file, siblings) },
                                    )
                                }
                            }
                        }
                        ClientOverlayKind.UPDATES -> FilewayHazeContainer {
                            LibraryTheme { AppUpdatesScreen(model, onBack = ::requestBack) }
                        }
                        ClientOverlayKind.SETTINGS -> FilewayHazeContainer {
                            val settingsDestination = if (state.destination.isSettingsEntry) state.destination else lastSettingsDestination
                            pageState.SaveableStateProvider(settingsDestination.settingsPageKey(settingsVisits)) {
                                LibraryTheme {
                                    SettingsScreen(model, state,
                                        initialCategory = settingsDestination.initialSettingsCategory, onBack = ::requestBack)
                                }
                            }
                        }
                        ClientOverlayKind.SEARCH -> FilewayHazeContainer {
                            pageState.SaveableStateProvider(clientPageStateKey("search", search.baseWirePath)) {
                                LibraryTheme { SearchScreen(model, state) }
                            }
                        }
                        ClientOverlayKind.LOCAL_DOWNLOADS -> FilewayHazeContainer {
                            LocalDownloadsScaffold(::requestBack) {
                                CompositionLocalProvider(LocalSkipBottomNavigation provides true) { DownloadsScreen(model) }
                            }
                        }
                        ClientOverlayKind.NONE -> Unit
                    }
                }
            }
        }
    }
    if (hasMediaOverlay) {
        val selected = state.selected!!
        FilewayPredictiveBackContainer(
            enabled = predictiveBackEnabled,
            onBack = ::requestBack,
            modifier = Modifier.fillMaxSize(),
        ) {
            if (selected.mediaKind() == MediaKind.AUDIO) {
                Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
                    FilewayHazeContainer { AudioScreen(model, selected) }
                }
            } else {
                Box(Modifier.fillMaxSize().background(androidx.compose.ui.graphics.Color.Black)) {
                    PlayerScreen(model, selected)
                }
            }
        }
    }
    val derpGuard by model.pendingDerpGuard.collectAsStateWithLifecycle()
    derpGuard?.let { guard ->
        FilewayAlertDialog(
            onDismissRequest = model::dismissDerpGuard,
            title = { Text("当前正通过中继传输") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("当前连接为「${guard.channelLabel}」，已开启“仅 P2P 允许播片/下载”，继续${guard.actionLabel}将消耗中继流量。")
                    guard.retryHint?.let {
                        Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            },
            confirmButton = {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilewayTextButton(
                        onClick = model::retryDirectForDerpGuard,
                        enabled = !guard.retrying,
                    ) {
                        if (guard.retrying) {
                            CircularProgressIndicator(Modifier.size(13.dp), strokeWidth = 2.dp)
                            Spacer(Modifier.width(6.dp))
                            Text("重试中")
                        } else {
                            Text("重试 P2P")
                        }
                    }
                    FilewayButton(
                        onClick = model::proceedDerpGuard,
                        enabled = !guard.retrying,
                    ) { Text("本次继续") }
                }
            },
            dismissButton = {
                FilewayOutlinedButton(onClick = model::dismissDerpGuard) { Text("取消") }
            },
        )
    }
    }
    }
}

private enum class ClientOverlayKind {
    NONE,
    IMAGE,
    DOCUMENT_EDIT,
    DOCUMENT_PREVIEW,
    ARCHIVE,
    ACCOUNT,
    ADMIN_USERS,
    SERVER_SETTINGS,
    SHELL,
    CACHE_IMAGES,
    LOCAL_FILES,
    LOCAL_DOWNLOADS,
    SETTINGS,
    UPDATES,
    SEARCH,
}

@Composable
private fun MediaCatalogDestination(model: ClientModel, onPlaybackSettings: () -> Unit) {
    val session = model.tvAuthorizationContext() ?: return
    val state by model.state.collectAsStateWithLifecycle()
    val onExit = LocalFilewayBack.current ?: { model.back(); Unit }
    var attempt by remember(session) { mutableIntStateOf(0) }
    val initialRepository = remember(session) {
        model.cachedMediaLibraryRepository(session)?.let { Result.success(it) }
    }
    val result by produceState<Result<MediaLibraryRepository>?>(initialRepository, session, attempt) {
        if (value == null || attempt > 0) {
            if (attempt > 0) value = null
            value = try { Result.success(model.mediaLibraryRepository(session)) }
            catch (canceled: CancellationException) { throw canceled }
            catch (failure: Exception) { Result.failure(failure) }
        }
    }
    val repository = result?.getOrNull()
    if (repository != null) {
      key(repository.scope.account) { io.github.kkwans.nasfilebrowser.ui.medialibrary.PhoneMediaTheme {
        PhoneMediaRoute(session, repository, model.previewImageLoader, onExit,
            currentSourceId = model::currentCatalogSourceId,
            onHandoff = LocalMediaTvHandoff.current,
            onPlayback = { variant, fromStart, checkpoint, workTitle ->
                model.openCatalogVideo(repository, variant, fromStart, checkpoint, workTitle)
            },
            onDownload = model::downloadMedia,
            downloads = model.downloads,
            onOpenDownload = model::openDownload,
            onUGreenPlayback = { video, file, resumeMs -> model.openUGreenVideo(repository, video, file, resumeMs) },
            ugreenReturnVideo = state.ugreenReturnVideo,
            onUGreenReturnConsumed = model::consumeUGreenReturnVideo,
            onPlaybackSettings = onPlaybackSettings,
        )
      } }
    } else io.github.kkwans.nasfilebrowser.ui.medialibrary.PhoneMediaTheme { Column(Modifier.fillMaxSize().statusBarsPadding().consumeWindowInsets(WindowInsets.statusBars)) {
        FilewayTopAppBar("影视中心", leadingIcon = R.drawable.ic_arrow_back, leadingDescription = "返回", onLeadingClick = onExit)
        if (result == null) MediaLoading("正在打开影视中心")
        else MediaProblemCard(
            MediaProblem("影视中心暂时无法打开", "无法读取本机媒体库操作记录。", "重试"),
            { attempt++ }, Modifier.padding(16.dp),
        )
    } }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable private fun RecentScreen(model: ClientModel, state: ClientState, recent: List<PlaybackSnapshot>) {
    val colors = MaterialTheme.colorScheme
    val pager = rememberFilewayPager(state.recentSection.ordinal, RecentSection.entries.size) { model.recentSection(RecentSection.entries[it]) }
    var details by remember(state.previewScope) { mutableStateOf<ResourceRef?>(null) }
    var detailsActionsEnabled by remember(state.previewScope) { mutableStateOf(true) }
    val pageActive = LocalFilewayPageActive.current
    val headers = remember { FilewayPageActionRegistry() }
    val selection = rememberFilewayTaskSelection(state.previewScope, recent.map { it.resourceKey }, pageActive && state.recentSection == RecentSection.PLAYBACK)
    var playbackDeletion by remember(state.previewScope) { mutableStateOf<Set<String>?>(null) }
    val recentEnabled = state.connected && !state.busy && !state.recentPlaybackDeleting && !state.recentPlaybackLoading
    val workspaceHost = LocalFilewayWorkspaceHost.current
    val tabletConfig = io.github.kkwans.nasfilebrowser.ui.adaptive.LocalTabletLayoutConfig.current
    val splitController = io.github.kkwans.nasfilebrowser.ui.adaptive.LocalSplitWorkspaceController.current
    val accessState by model.recentAccess.state.collectAsStateWithLifecycle()
    LaunchedEffect(workspaceHost, state.recentSection, recent, accessState.items) {
        if (workspaceHost != null && workspaceHost.activeViewerKey == null) {
            workspaceHost.inspectedFile?.let { selected ->
                val present = if (state.recentSection == RecentSection.PLAYBACK)
                    recent.any { recentPlaybackResource(it).mediaKey == selected.mediaKey }
                else accessState.items.any { it.openable && it.resource().mediaKey == selected.mediaKey }
                if (!present) workspaceHost.clearInspection()
            }
            if (workspaceHost.inspectedFile == null) {
                if (state.recentSection == RecentSection.PLAYBACK) {
                    recent.firstOrNull()?.let { snap ->
                        val file = recentPlaybackResource(snap)
                        workspaceHost.inspect(
                            file,
                            onOpen = { model.openRecent(snap) },
                            onLocation = { model.openContainingDirectory(file) },
                        )
                    }
                } else {
                    accessState.items.firstOrNull { it.openable }?.let { item ->
                        val res = item.resource()
                        workspaceHost.inspect(
                            res,
                            onOpen = { model.openRecentAccess(item, accessState.scope) },
                            onLocation = { model.openRecentAccessLocation(item, accessState.scope) },
                        )
                    }
                }
            }
        }
    }
    LaunchedEffect(workspaceHost, state.recentSection, recent.size, accessState.items.size) {
        if (workspaceHost != null) {
            workspaceHost.batchSummary = null
            val isPlayback = state.recentSection == RecentSection.PLAYBACK
            val imageCount = if (isPlayback) 0 else accessState.items.count { it.resource().mediaKind() == MediaKind.IMAGE }
            val videoCount = if (isPlayback) recent.size else accessState.items.count { it.resource().mediaKind() == MediaKind.VIDEO }
            val audioCount = if (isPlayback) 0 else accessState.items.count { it.resource().mediaKind() == MediaKind.AUDIO }
            val totalCount = if (isPlayback) recent.size else accessState.items.size
            workspaceHost.directoryOverview = io.github.kkwans.nasfilebrowser.ui.adaptive.TabletDirectoryOverview(
                title = state.recentSection.label,
                path = "",
                totalCount = totalCount,
                folderCount = 0,
                imageCount = imageCount,
                videoCount = videoCount,
                audioCount = audioCount,
                otherCount = (totalCount - imageCount - videoCount - audioCount).coerceAtLeast(0),
                quickActions = listOf(
                    io.github.kkwans.nasfilebrowser.ui.adaptive.TabletQuickAction(
                        label = "浏览全部文件",
                        icon = R.drawable.ic_folder,
                        onClick = { model.tab("files") },
                    ),
                ),
            )
        }
    }
    LaunchedEffect(state.previewScope, state.connected, state.recentSection, pageActive) {
        if (pageActive && state.connected && state.recentSection == RecentSection.PLAYBACK) while (isActive) {
            model.refreshRecentPlayback(); delay(15_000)
        }
    }
    DisposableEffect(state.previewScope, state.recentSection) {
        onDispose { model.stopRecentPlaybackRefresh(state.previewScope) }
    }
    MaterialTheme(colorScheme = colors) {
        Scaffold(
            containerColor = colors.background,
            contentWindowInsets = WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal),
            bottomBar = { ClientNavigation(model, "recent") },
        ) { insets ->
            Column(Modifier.fillMaxSize().padding(insets).consumeWindowInsets(insets)) {
                val recentLabels = RecentSection.entries.map { it.label }
                if (LocalFilewayWindowLayout.current.useNavigationRail) {
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .statusBarsPadding()
                            .heightIn(min = 58.dp)
                            .padding(horizontal = 16.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        FilewayCompactPagerTabs(pager, recentLabels)
                        Spacer(Modifier.weight(1f))
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            headers.actions[RecentSection.entries[pager.currentPage]]?.invoke(this)
                        }
                    }
                    HorizontalDivider(color = colors.outlineVariant.copy(alpha = 0.45f))
                } else {
                    FilewayPageHeader("最近", actions = { headers.actions[RecentSection.entries[pager.currentPage]]?.invoke(this) })
                    FilewayPagerTabs(pager, recentLabels)
                }
                val recentState = rememberSaveableStateHolder()
                androidx.compose.foundation.pager.HorizontalPager(pager, Modifier.weight(1f).fillMaxWidth(), beyondViewportPageCount = 1) { page ->
                CompositionLocalProvider(LocalTaskHeaders provides headers, LocalTaskHeaderSection provides RecentSection.entries[page],
                    LocalFilewayPageActive provides (pageActive && pager.currentPage == page)) {
                recentState.SaveableStateProvider(RecentSection.entries[page].name) {
                    if (RecentSection.entries[page] == RecentSection.ACCESS) {
                        val access by model.recentAccess.state.collectAsStateWithLifecycle()
                        val sourceScope = access.scope
                        Column(Modifier.fillMaxSize()) {
                            state.error?.let { message ->
                                Surface(
                                    Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp),
                                    color = colors.errorContainer.copy(alpha = 0.88f),
                                    shape = RoundedCornerShape(12.dp),
                                ) {
                                    Row(
                                        Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 10.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                                    ) {
                                        FilewayIcon(R.drawable.ic_info, null, Modifier.size(18.dp), tint = colors.error)
                                        Text(message, Modifier.weight(1f), style = MaterialTheme.typography.bodySmall, color = colors.onErrorContainer)
                                    }
                                }
                            }
                            val showRecentAccessBusy = rememberAntiFlashVisible(
                                active = state.busy,
                                showDelayMs = 200L,
                                minShowMs = 360L,
                            )
                            if (showRecentAccessBusy) Row(Modifier.padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                                CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                                Text(state.stage, Modifier.weight(1f).padding(horizontal = 12.dp))
                                FilewayTextButton(model::cancel) { Text("取消") }
                            }
                            RecentAccessContent(model.recentAccess, state.connected, model::showConnection,
                                onLocation = { model.openRecentAccessLocation(it, sourceScope) },
                                onDetails = { item ->
                                    if (workspaceHost != null) {
                                        val res = item.resource()
                                        dismissEmbeddedViewersForSwitch(model)
                                        workspaceHost.inspect(
                                            res,
                                            onOpen = { model.openRecentAccess(item, sourceScope) },
                                            onLocation = { model.openRecentAccessLocation(item, sourceScope) },
                                        )
                                    } else {
                                        detailsActionsEnabled = false; details = item.resource()
                                    }
                                }) { item ->
                                if (workspaceHost != null) {
                                    val res = item.resource()
                                    when (tabletConfig.resolveClickAction(TabletWorkspacePolicy.actionFor(res))) {
                                        TabletClickAction.STAGE_VIDEO, TabletClickAction.INSPECT_FILE -> {
                                            dismissEmbeddedViewersForSwitch(model)
                                            workspaceHost.inspect(
                                                res,
                                                onOpen = { model.openRecentAccess(item, sourceScope) },
                                                onLocation = { model.openRecentAccessLocation(item, sourceScope) },
                                            )
                                        }
                                        TabletClickAction.OPEN_FULLSCREEN -> {
                                            workspaceHost.clearInspection()
                                            dismissEmbeddedViewersForSwitch(model)
                                            splitController?.setDetailFullscreen(true)
                                            model.openRecentAccess(item, sourceScope)
                                        }
                                        else -> {
                                            workspaceHost.clearInspection()
                                            dismissEmbeddedViewersForSwitch(model)
                                            model.openRecentAccess(item, sourceScope)
                                        }
                                    }
                                } else {
                                    model.openRecentAccess(item, sourceScope)
                                }
                            }
                        }
                    } else FilewayRefresh(state.recentPlaybackLoading, { model.refreshRecentPlayback(force = true) }) { Column(Modifier.fillMaxSize()) {
                        FilewayPageHeaderActions {
                            FilewaySelectionToggle(selection, "多选播放记录", recentEnabled && recent.isNotEmpty())
                            FilewayIconButton({ playbackDeletion = emptySet() }, enabled = recentEnabled && recent.isNotEmpty()) { FilewayIcon(R.drawable.ic_trash, "清空最近播放", Modifier.size(24.dp), tint = colors.error) }
                        }
                        if (selection.active) FilewayTaskSelectionBar(selection, recentEnabled, {
                            selection.select(if (selection.ids.size == recent.size) emptyList() else recent.map { it.resourceKey })
                        }) {
                            FilewayIconButton({ if (selection.ids.size == recent.size) playbackDeletion = selection.ids.toSet() else model.deleteRecentPlayback(selection.ids, onSaved = selection::close) }, enabled = recentEnabled && selection.ids.isNotEmpty()) {
                                FilewayIcon(R.drawable.ic_trash, "删除所选播放记录", tint = colors.error)
                            }
                        }

                        FilewayToast(state.recentPlaybackError)
                        state.error?.let { message ->
                            Surface(
                                Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp),
                                color = colors.errorContainer.copy(alpha = 0.88f),
                                shape = RoundedCornerShape(12.dp),
                            ) {
                                Row(
                                    Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 10.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                                ) {
                                    FilewayIcon(R.drawable.ic_info, null, Modifier.size(18.dp), tint = colors.error)
                                    Text(message, Modifier.weight(1f), style = MaterialTheme.typography.bodySmall, color = colors.onErrorContainer)
                                    if (state.connected) FilewayTextButton(onClick = model::retry) { Text("重试") }
                                }
                            }
                        }
                        val showRecentPlaybackBusy = rememberAntiFlashVisible(
                            active = state.busy,
                            showDelayMs = 200L,
                            minShowMs = 360L,
                        )
                        val showRecentPlaybackSkeleton = rememberAntiFlashVisible(
                            active = state.busy && recent.isEmpty(),
                            showDelayMs = 160L,
                            minShowMs = 360L,
                        )
                        if (showRecentPlaybackBusy && recent.isNotEmpty()) {
                            Row(Modifier.padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) { CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp); Spacer(Modifier.width(12.dp)); Text(state.stage, modifier = Modifier.weight(1f)); FilewayTextButton(onClick = model::cancel) { Text("取消") } }
                        }
                        val navBottom = filewayContentBottomClearance()
                        if (showRecentPlaybackSkeleton && recent.isEmpty()) {
                            FileListSkeleton(modifier = Modifier.weight(1f).fillMaxWidth(), count = 8)
                        } else if (recent.isEmpty() && !state.busy) {
                            FilewayCenteredEmptyStage(
                                icon = R.drawable.ic_history,
                                title = "还没有播放记录",
                                description = "从文件页打开视频，观看进度会保存在这里。",
                                actionLabel = "浏览文件",
                                onAction = { model.tab("files") },
                                modifier = Modifier.weight(1f).fillMaxWidth().padding(bottom = navBottom),
                            )
                        } else {
                        LazyColumn(Modifier.weight(1f).semantics { contentDescription = "最近播放列表" }, contentPadding = PaddingValues(start = 16.dp, top = 12.dp, end = 16.dp, bottom = 12.dp + navBottom), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            items(recent, key = { it.resourceKey }) { snapshot ->
                                val file = recentPlaybackResource(snapshot)
                                FileEntry(model, file, FileLayout.DETAIL, enabled = recentEnabled,
                                    open = { if (selection.active) selection.toggle(snapshot.resourceKey) else model.openRecent(snapshot) },
                                    details = {
                                        if (workspaceHost != null) {
                                            when (tabletConfig.resolveClickAction(TabletWorkspacePolicy.actionFor(file))) {
                                                TabletClickAction.STAGE_VIDEO, TabletClickAction.INSPECT_FILE -> {
                                                    dismissEmbeddedViewersForSwitch(model)
                                                    workspaceHost.inspect(
                                                        file,
                                                        onOpen = { model.openRecent(snapshot) },
                                                        onLocation = { model.openContainingDirectory(file) },
                                                    )
                                                }
                                                TabletClickAction.OPEN_FULLSCREEN -> {
                                                    workspaceHost.clearInspection()
                                                    dismissEmbeddedViewersForSwitch(model)
                                                    splitController?.setDetailFullscreen(true)
                                                    model.openRecent(snapshot)
                                                }
                                                else -> {
                                                    workspaceHost.clearInspection()
                                                    dismissEmbeddedViewersForSwitch(model)
                                                    model.openRecent(snapshot)
                                                }
                                            }
                                        } else {
                                            detailsActionsEnabled = true; details = file
                                        }
                                    },
                                    onMoreClick = if (workspaceHost != null) {
                                        {
                                            dismissEmbeddedViewersForSwitch(model)
                                            workspaceHost.inspect(
                                                file,
                                                onOpen = { model.openRecent(snapshot) },
                                                onLocation = { model.openContainingDirectory(file) },
                                            )
                                        }
                                    } else null,
                                    metadata = { RecentProgress(snapshot) },
                                    remoteArtwork = { artModifier, contentScale, _ ->
                                        io.github.kkwans.nasfilebrowser.ui.adaptive.PlaybackFrameOrPosterThumbnail(
                                            model = model,
                                            file = file,
                                            snapshot = snapshot,
                                            modifier = artModifier.fileThumbnailFrame(),
                                            contentScale = contentScale,
                                            placeholderIconSize = 24.dp,
                                        )
                                    },
                                    selected = if (selection.active) snapshot.resourceKey in selection.ids else null,
                                    focused = workspaceHost != null && workspaceHost.focusedFileKey == file.mediaKey,
                                    onSelect = { selection.start(snapshot.resourceKey) })
                            }
                        }
                        }
                    }
                    }
                }
                }
            }
            }
            playbackDeletion?.let { ids -> FilewayAlertDialog(onDismissRequest = { playbackDeletion = null }, title = { Text(if (ids.isEmpty()) "清空最近播放？" else "删除所选播放记录？") },
                text = { Text("将删除" + (if (ids.isEmpty()) "全部播放记录和续播位置" else "所选 ${ids.size} 条播放记录和续播位置") + "，文件保留。") },
                confirmButton = { FilewayButton({ model.deleteRecentPlayback(ids, clear = ids.isEmpty(), onSaved = selection::close); playbackDeletion = null }, enabled = recentEnabled) { Text("删除记录") } },
                dismissButton = { FilewayOutlinedButton({ playbackDeletion = null }) { Text("取消") } }) }
            details?.let { file -> FileDetailsDialog(file, model = model, openEnabled = !state.busy,
                actions = if (detailsActionsEnabled) { { FileActions(model, file) { details = null } } } else null,
                onLocation = { details = null; model.openContainingDirectory(file) }, onDismiss = { details = null }) }
        }
    }
}

private fun recentPlaybackResource(snapshot: PlaybackSnapshot): ResourceRef {
    val wire = snapshot.wirePath.ifBlank {
        if (snapshot.resourceKey.startsWith("/")) snapshot.resourceKey else ""
    }
    val path = snapshot.path.ifBlank {
        val raw = wire.ifBlank { snapshot.resourceKey }
        if (raw.isNotBlank()) runCatching { android.net.Uri.decode(raw) }.getOrDefault(raw) else ""
    }
    return ResourceRef(
        path = path,
        wirePath = wire,
        name = snapshot.name,
        directory = false,
        type = if (mediaKind(snapshot.name) == MediaKind.AUDIO) "audio" else "video",
        size = 0L,
    )
}

@Composable private fun RecentProgress(snapshot: PlaybackSnapshot) {
    val colors = MaterialTheme.colorScheme
    Text("${if (snapshot.sync == ProgressSync.IDENTITY_CHANGED) "原记录 " else ""}${clock(snapshot.positionMs)} / ${if (snapshot.durationMs > 0) clock(snapshot.durationMs) else "时长待确认"}",
        style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace, color = colors.onSurfaceVariant)
    if (snapshot.sync != ProgressSync.SYNCED) Text(when (snapshot.sync) {
            ProgressSync.SYNCED -> ""
            ProgressSync.PENDING -> "待同步"
            ProgressSync.IDENTITY_CHANGED -> "文件已变化"
            ProgressSync.UNSUPPORTED -> "仅本机保存"
        }, style = MaterialTheme.typography.labelSmall, color = if (snapshot.sync == ProgressSync.IDENTITY_CHANGED) colors.error else colors.onSurfaceVariant)
    if (snapshot.durationMs > 0 && snapshot.sync != ProgressSync.IDENTITY_CHANGED) {
        LinearProgressIndicator(progress = { (snapshot.positionMs.toDouble() / snapshot.durationMs).toFloat().coerceIn(0f, 1f) },
            modifier = Modifier.fillMaxWidth().height(3.dp), color = colors.primary,
            trackColor = colors.outlineVariant, gapSize = 0.dp, drawStopIndicator = {})
    }
}

internal fun clock(ms: Long): String { val s = ms.coerceAtLeast(0) / 1000; return if (s >= 3600) String.format(Locale.ROOT, "%d:%02d:%02d", s / 3600, s / 60 % 60, s % 60) else String.format(Locale.ROOT, "%d:%02d", s / 60, s % 60) }

@Composable
private fun FilewayHazeContainer(
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    val hazeState = rememberHazeState()
    CompositionLocalProvider(LocalFilewayHazeState provides hazeState) {
        Box(modifier.fillMaxSize().hazeSource(hazeState)) {
            content()
        }
    }
}

@Composable
private fun StartupRestoreScreen(state: ClientState, onCancel: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val profile = state.profile
    val networkBadge = when {
        state.stage == "正在选择连接线路" && state.activeTransport == null -> "正在选择线路"
        (state.activeTransport ?: profile?.network) == io.github.kkwans.nasfilebrowser.data.ConnectionMode.TAILNET -> "Tailscale 隧道"
        (state.activeTransport ?: profile?.network) == io.github.kkwans.nasfilebrowser.data.ConnectionMode.DIRECT -> "直连"
        else -> null
    }
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(colors.background)
            .safeDrawingPadding()
            .padding(horizontal = 28.dp),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            modifier = Modifier.widthIn(max = 360.dp).fillMaxWidth(),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(20.dp),
        ) {
            Surface(
                modifier = Modifier.size(72.dp),
                shape = androidx.compose.foundation.shape.RoundedCornerShape(20.dp),
                color = colors.surfaceContainerLow,
                shadowElevation = 6.dp,
            ) {
                androidx.compose.ui.viewinterop.AndroidView(
                    factory = { ctx ->
                        android.widget.ImageView(ctx).apply {
                            setImageDrawable(ctx.packageManager.getApplicationIcon(ctx.applicationInfo))
                            scaleType = android.widget.ImageView.ScaleType.CENTER_CROP
                        }
                    },
                    modifier = Modifier.fillMaxSize(),
                )
            }
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Text(
                    text = "栖卷 · Fileway",
                    style = MaterialTheme.typography.titleLarge.copy(fontWeight = androidx.compose.ui.text.font.FontWeight.SemiBold),
                    color = colors.onBackground,
                )
                if (profile != null) {
                    val accountLine = listOfNotNull(
                        profile.name.takeIf(String::isNotBlank),
                        state.accountName.takeIf(String::isNotBlank),
                    ).distinct().joinToString(" · ")
                    if (accountLine.isNotBlank()) {
                        Text(
                            text = accountLine,
                            style = MaterialTheme.typography.bodyMedium,
                            color = colors.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                if (networkBadge != null) {
                    Surface(
                        shape = androidx.compose.foundation.shape.RoundedCornerShape(999.dp),
                        color = colors.primaryContainer.copy(alpha = 0.65f),
                        modifier = Modifier.padding(top = 4.dp),
                    ) {
                        Text(
                            text = networkBadge,
                            style = MaterialTheme.typography.labelSmall.copy(fontWeight = androidx.compose.ui.text.font.FontWeight.Medium),
                            color = colors.primary,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                        )
                    }
                }
            }
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = androidx.compose.foundation.shape.RoundedCornerShape(16.dp),
                color = colors.surfaceContainerLow,
                border = androidx.compose.foundation.BorderStroke(0.5.dp, colors.outlineVariant.copy(alpha = 0.6f)),
            ) {
                Column(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 14.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Text(
                        text = state.stage.ifBlank { "正在恢复登录…" },
                        style = MaterialTheme.typography.bodyMedium,
                        color = colors.onSurface,
                    )
                    LinearProgressIndicator(
                        modifier = Modifier.fillMaxWidth().height(5.dp),
                        color = colors.primary,
                        trackColor = colors.surfaceContainerHighest,
                    )
                }
            }
            FilewayTextButton(onClick = onCancel) { Text("取消并切换服务器") }
        }
    }
}
