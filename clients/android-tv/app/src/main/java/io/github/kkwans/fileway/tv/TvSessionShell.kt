package io.github.kkwans.fileway.tv

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.*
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
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.tv.material3.Icon
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import io.github.kkwans.fileway.design.R as Art
import io.github.kkwans.fileway.tv.medialibrary.TvMediaRoute
import io.github.kkwans.fileway.tv.medialibrary.TvMediaCard
import io.github.kkwans.nasfilebrowser.app.SessionContext
import io.github.kkwans.nasfilebrowser.data.MediaLibraryRepository
import kotlinx.coroutines.CancellationException

internal val LocalTvPreviewCards = compositionLocalOf<List<TvMediaCard>> { emptyList() }

@Composable
internal fun TvSessionShell(model: TvModel, session: SessionContext, playing: Boolean, exit: () -> Unit) {
    val shell = model.shell
    var previews by remember(session) { mutableStateOf(emptyList<TvMediaCard>()) }
    val host by model.remote.state.collectAsStateWithLifecycle()
    val downloadsState by model.downloads.state.collectAsStateWithLifecycle()
    var openMediaDownloadsToken by remember(session) { mutableLongStateOf(0L) }
    val pairedDialog = host.approval != null || host.pairingOpen || host.invitation != null
    val active = !playing && !pairedDialog
    val targets = remember { TvDestination.entries.associateWith { FocusRequester() } }
    val selected = shell.selected ?: TvDestination.FILES
    val media = shell.mediaDestination
    val dark = LocalTvRibbonDark.current || media == TvDestination.HOME || media == TvDestination.LIBRARY
    var hidden by remember { mutableIntStateOf(0) }
    val hide: () -> Unit = remember { { hidden++ } }
    val show: () -> Unit = remember { { hidden-- } }
    val bodyActive = active && !shell.ribbonFocused
    var retry by remember { mutableIntStateOf(0) }
    val catalog by produceState<Result<MediaLibraryRepository>?>(null, session, retry) {
        value = null
        try {
            val repository = model.catalogRepository(session)
            if (model.context === session) value = Result.success(repository)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            if (model.context === session) value = Result.failure(failure)
        }
    }

    fun openMedia(destination: TvDestination) {
        model.leaveFiles()
        shell.showMedia(destination)
    }
    fun backToHome() {
        if (media == TvDestination.HOME) exit() else openMedia(TvDestination.HOME)
    }
    fun select(destination: TvDestination) {
        if (shell.selected == destination) {
            shell.enterBody()
            return
        }
        val route = destination.route
        if (route == null || destination == TvDestination.HISTORY || destination == TvDestination.FAVORITES) {
            openMedia(destination)
        } else model.openTab(route)
        shell.focusRibbon()
    }

    val bridge = TvRibbonBridge(targets.getValue(selected), shell.enterRevision, bodyActive,
        shell::focusRibbon, shell::focusRibbonAt, { openMedia(TvDestination.LIBRARY) }, hide, show,
        longPressMillis = { model.state.value.detailsHoldMillis })
    val body = remember { FocusRequester() }
    var playbackReturn by remember(session, media) { mutableStateOf<(() -> Boolean)?>(null) }
    var bodyFocused by remember { mutableStateOf(false) }
    val foreground = rememberUpdatedState(active)
    BackHandler(active) { backToHome() }
    CompositionLocalProvider(LocalTvRibbon provides bridge, LocalTvInteractive provides active, LocalTvRibbonDark provides dark) {
        Box(Modifier.fillMaxSize().tvRibbonBackdrop(LocalTvRibbonDark.current)
            .focusRequester(body).onFocusChanged {
                bodyFocused = it.hasFocus
                if (it.hasFocus) shell.onBodyFocus()
            }.focusGroup()
            .pointerInput(shell) {
                awaitPointerEventScope {
                    while (true) {
                        val event = awaitPointerEvent(PointerEventPass.Initial)
                        if (foreground.value && event.changes.any { it.pressed && !it.previousPressed }) {
                            shell.onBodyFocus()
                        }
                    }
                }
            }) {
            // The coordinator survives a tab switch. It emits no hidden catalogue UI.
            val repository = catalog?.getOrNull()
            if (repository != null) {
                TvMediaRoute(session, repository, model.imageLoader,
                    destination = media, playing = playing, onExit = ::backToHome,
                    onPreview = { previews = it },
                    onHomeReady = shell::firstContentReady,
                    currentSourceId = model.media::currentCatalogSourceId,
                    lastPlayed = model.media::lastPlayedCatalogItem,
                    onFiles = { model.openTab(TvRoute.FILES) },
                    onPersonalFiles = { model.openTab(if (media == TvDestination.FAVORITES) TvRoute.FAVORITES else TvRoute.RECENT) },
                    onPlayback = { variant, fromStart, checkpoint, restoreAction ->
                        if (model.context === session) {
                            val local = model.findLocalCatalogDownload(variant)
                            if (local != null) {
                                model.openDownload(local, fromStart = fromStart, autoSwitched = true)
                            } else {
                                model.media.openCatalog(repository, variant, fromStart, checkpoint)
                            }
                            playbackReturn = restoreAction.takeIf { model.media.state.value.file != null }
                        }
                    },
                    onDownload = { if (model.context === session) model.downloadMedia(it) },
                    onUGreenPlayback = { video, detail, file, resumeMs ->
                        if (model.context === session) model.media.openUGreen(repository, video, file, resumeMs, detail)
                    },
                    onLibraryColumns = { next ->
                        model.setDisplayPreferences(model.state.value.display.copy(libraryColumns = next))
                    },
                    onConfigureUGreen = {
                        model.openTab(TvRoute.SETTINGS)
                    },
                    downloads = model.downloads,
                    onOpenDownload = { record ->
                        if (model.context === session) model.openDownload(record)
                    },
                    onAllDownloads = { model.openTab(TvRoute.DOWNLOADS) },
                    openDownloadsToken = openMediaDownloadsToken)
            } else if (media != null && catalog == null) {
                val skeleton = when (media) {
                    TvDestination.LIBRARY -> TvSkeleton.LIBRARY
                    TvDestination.SEARCH -> TvSkeleton.SEARCH
                    TvDestination.FAVORITES -> TvSkeleton.MEDIA_FAVORITES
                    TvDestination.HISTORY -> TvSkeleton.HISTORY
                    else -> TvSkeleton.HOME
                }
                // The search results normally inherit these insets from the keyboard page.
                // During repository startup the shell is still the only owner of the viewport.
                val viewport = if (skeleton == TvSkeleton.SEARCH) {
                    val safe = LocalTvLayout.current
                    Modifier.padding(safe.horizontal, safe.contentTop, safe.horizontal, safe.vertical)
                } else Modifier
                TvLoadingSkeleton(skeleton, viewport)
            } else if (media != null) {
                Column(Modifier.align(Alignment.Center).padding(top = LocalTvLayout.current.contentTop),
                    verticalArrangement = Arrangement.spacedBy(16.dp),
                    horizontalAlignment = Alignment.CenterHorizontally) {
                    Text("暂时无法打开影视目录，请检查连接。")
                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        TvButton("重试", { retry++ })
                        TvButton("浏览文件", { model.openTab(TvRoute.FILES) })
                        TvButton("设置", { model.openTab(TvRoute.SETTINGS) })
                    }
                }
            }
            if (media == null) {
                CompositionLocalProvider(LocalTvPreviewCards provides previews) {
                    TvBrowseScreen(model, ::backToHome, active = bodyActive,
                        onCatalog = { openMedia(TvDestination.HOME) },
                        onMediaPersonal = {
                            openMedia(if (model.state.value.route == TvRoute.FAVORITES) TvDestination.FAVORITES else TvDestination.HISTORY)
                        },
                        onMediaDownloads = {
                            openMedia(TvDestination.LIBRARY)
                            openMediaDownloadsToken++
                        })
                }
            }
        }
    }
    // A registered page anchor takes precedence. A newly available body without an
    // anchor can still receive Down, including the repository failure actions.
    LaunchedEffect(bodyActive, shell.enterRevision, catalog, media) {
        // File pages have an explicit anchor. A second request on the group can
        // focus the outgoing toolbar during an asynchronous directory change.
        // Search restores its own virtual key. Focusing the group first would
        // briefly activate the text editor and show the platform IME over it.
        val ownsSearchFocus = media == TvDestination.SEARCH && catalog?.isSuccess == true
        if (bodyActive && media != null) {
            withFrameNanos { }
            val restore = playbackReturn
            playbackReturn = null
            if (!shell.ribbonFocused && restore?.invoke() != true && !bodyFocused && !ownsSearchFocus) {
                body.requestFocus()
            }
        }
    }
    if (active && hidden == 0) {
        CompositionLocalProvider(LocalTvRibbonDark provides dark) { TvRibbon(shell, targets, ::select) }
        BackHandler(shell.ribbonFocused) {
            if (model.state.value.openingRoute != null) model.backDirectory() else shell.enterBody()
        }
    }
    downloadsState.prompt?.takeIf { !playing }?.let { prompt ->
        Dialog(
            onDismissRequest = model.downloads::dismissPrompt,
            properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
        ) {
            TvTheme(dark = true, media = true) {
                TvRemoteDialogKeys(model.downloads::dismissPrompt)
                val primaryFocus = remember(prompt.id) { FocusRequester() }
                LaunchedEffect(prompt.id) { withFrameNanos { }; primaryFocus.requestFocus() }
                val cardShape = RoundedCornerShape(20.dp)
                val accent = if (prompt.error) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary
                Box(Modifier.fillMaxSize().background(Color(0xB8040A0D)), contentAlignment = Alignment.Center) {
                    Column(
                        Modifier.widthIn(min = 460.dp, max = 560.dp)
                            .clip(cardShape)
                            .background(Color(0xF6111D21))
                            .border(1.dp, Color.White.copy(alpha = .14f), cardShape)
                            .padding(26.dp),
                        verticalArrangement = Arrangement.spacedBy(16.dp),
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            Box(
                                Modifier.size(36.dp).clip(CircleShape).background(accent.copy(alpha = .16f)),
                                contentAlignment = Alignment.Center,
                            ) {
                                Icon(
                                    painterResource(if (prompt.error) Art.drawable.fileway_ic_close else Art.drawable.fileway_ic_check),
                                    contentDescription = null,
                                    modifier = Modifier.size(20.dp),
                                    tint = accent,
                                )
                            }
                            Text(
                                prompt.title,
                                style = MaterialTheme.typography.titleLarge,
                                color = MaterialTheme.colorScheme.onSurface,
                            )
                        }
                        Text(
                            prompt.message,
                            style = MaterialTheme.typography.bodyMedium,
                            color = LocalTvSurfaces.current.secondaryText,
                        )
                        Box(Modifier.fillMaxWidth().height(.75.dp).background(Color.White.copy(alpha = .09f)))
                        Row(
                            Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            if (!prompt.error) {
                                TvRibbonAction(model.downloads::dismissPrompt, quiet = true) {
                                    Text("继续浏览", style = MaterialTheme.typography.labelLarge)
                                }
                                Spacer(Modifier.weight(1f))
                                TvButton("下载管理", {
                                    model.downloads.dismissPrompt()
                                    model.openTab(TvRoute.DOWNLOADS)
                                })
                                TvRibbonAction(
                                    {
                                        model.downloads.dismissPrompt()
                                        openMedia(TvDestination.LIBRARY)
                                        openMediaDownloadsToken++
                                    },
                                    Modifier.focusRequester(primaryFocus),
                                    primary = true,
                                ) {
                                    Icon(painterResource(Art.drawable.fileway_ic_download), null, Modifier.size(18.dp))
                                    Spacer(Modifier.width(6.dp))
                                    Text("查看影视下载", style = MaterialTheme.typography.labelLarge)
                                }
                            } else {
                                Spacer(Modifier.weight(1f))
                                TvRibbonAction(
                                    model.downloads::dismissPrompt,
                                    Modifier.focusRequester(primaryFocus),
                                    primary = true,
                                ) {
                                    Text("我知道了", style = MaterialTheme.typography.labelLarge)
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
