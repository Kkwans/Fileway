package io.github.kkwans.nasfilebrowser.ui.medialibrary

import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import dev.chrisbanes.haze.HazeInput
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.blur.HazeBlurStyle
import dev.chrisbanes.haze.blur.HazeColorEffect
import dev.chrisbanes.haze.blur.hazeBlur
import dev.chrisbanes.haze.hazeSource
import dev.chrisbanes.haze.rememberHazeState
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.lazy.grid.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.BiasAlignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import kotlinx.coroutines.launch
import io.github.kkwans.nasfilebrowser.ui.FilewayAlertDialog
import io.github.kkwans.nasfilebrowser.ui.FilewayMenu
import io.github.kkwans.nasfilebrowser.ui.FilewayMenuEntry
import io.github.kkwans.nasfilebrowser.ui.FilewayMenuSelection
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import coil3.ImageLoader
import io.github.kkwans.nasfilebrowser.R
import io.github.kkwans.nasfilebrowser.ui.LocalFilewayDarkCanvasOwner
import io.github.kkwans.nasfilebrowser.ui.LocalFilewayLightStatusIconsOwner
import io.github.kkwans.nasfilebrowser.data.MediaTechnicalFormatter
import io.github.kkwans.nasfilebrowser.ui.medialibrary.PhoneMediaIcon as FilewayIcon
import io.github.kkwans.nasfilebrowser.ui.medialibrary.PhoneMediaMenuItem as FilewayMenuItem
import io.github.kkwans.nasfilebrowser.ui.designsystem.FilewayCustomColorTheme
import io.github.kkwans.nasfilebrowser.ui.designsystem.FilewayMediaTechnicalPanel
import io.github.kkwans.nasfilebrowser.ui.designsystem.FilewayCustomColorTheme
import io.github.kkwans.nasfilebrowser.ui.designsystem.FilewayMediaTechnicalPanelStyle
import io.github.kkwans.nasfilebrowser.ui.designsystem.FilewayTheme
import io.github.kkwans.nasfilebrowser.ui.medialibrary.PhoneMediaTopAppBar as FilewayTopAppBar
import io.github.kkwans.fileway.design.R as Art

/** Insets and account-scoped data belong to the route; only local presentation lives here. */
internal fun phoneMediaDetailShowsPlaybackBar(canSelectSources: Boolean, canHandoff: Boolean): Boolean =
    canSelectSources || canHandoff

@Composable
internal fun PhoneMediaDetail(state: PhoneMediaDetailState, imageLoader: ImageLoader,
    onAction: (PhoneMediaAction) -> Unit, modifier: Modifier = Modifier,
    listState: LazyListState = rememberLazyListState(),
    display: PhoneMediaDisplayPreferences = PhoneMediaDisplayPreferences()) {
    key(state.scopeKey, state.id) {
        var fullTitle by rememberSaveable { mutableStateOf(false) }
        var expanded by rememberSaveable { mutableStateOf(false) }
        var episodesOpen by rememberSaveable { mutableStateOf(false) }
        val episodesGrid = display.episodeNumbers
        var episodeAnchor by rememberSaveable { mutableStateOf<String?>(null) }
        var menu by remember { mutableStateOf(false) }
        var ratingsOpen by remember { mutableStateOf(false) }
        var technicalOpen by remember { mutableStateOf(false) }
        val workScroll = rememberLazyListState()
        val creditsScroll = rememberLazyListState()
        val latestAction by rememberUpdatedState(onAction)
        val hasEpisodes = state.seasons.isNotEmpty() || state.seasonsLoading || state.seasonsHasMore || state.seasonsProblem != null ||
            state.episodes.entries.isNotEmpty() || state.episodes.loading || state.episodes.hasMore || state.episodes.problem != null
        LaunchedEffect(creditsScroll, state.credits.hasMore, state.credits.loading, state.credits.problem, display.showCredits) {
            if (display.showCredits && state.credits.hasMore && !state.credits.loading && state.credits.problem == null) snapshotFlow {
                (creditsScroll.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: -1) to creditsScroll.layoutInfo.totalItemsCount
            }.collect { (last, count) ->
                if (phoneMediaShouldLoadMore(last, count, true, false)) latestAction(PhoneMediaAction.LoadMore("credits"))
            }
        }
        val detailToneScope = rememberCoroutineScope()
        val heroArtForTone = state.backdrop ?: state.poster
        var detailHeroTone by remember(
            state.scopeKey,
            state.id,
            heroArtForTone?.catalog?.assetId,
            heroArtForTone?.catalog?.revision,
            heroArtForTone?.endpoint,
        ) { mutableStateOf<Color?>(null) }
        val animatedDetailTone by androidx.compose.animation.animateColorAsState(
            targetValue = detailHeroTone ?: PhoneMediaInk.defaultHeroTone,
            animationSpec = tween(380),
            label = "detailHeroTone",
        )
        val detailHazeState = rememberHazeState()
        val canvas = lerp(Color(0xFF0E1015), animatedDetailTone, 0.36f)
        val darkScheme = immersiveCinemaDarkColorScheme(canvas, MaterialTheme.colorScheme)
        FilewayCustomColorTheme(colorScheme = darkScheme, dark = true) {
        CompositionLocalProvider(LocalContentColor provides darkScheme.onBackground) {
        BoxWithConstraints(modifier.fillMaxSize()) {
            val font = LocalDensity.current.fontScale.coerceAtLeast(1f)
            val isTabletCinematic = maxWidth >= 600.dp && maxHeight >= 480.dp
            Box(Modifier.matchParentSize().background(canvas))
            val split = false
            val workWidth = maxWidth
            val heroArt = state.backdrop ?: state.poster
            var heroUnavailable by remember(state.scopeKey, state.id, heroArt?.catalog?.assetId,
                heroArt?.catalog?.revision, heroArt?.endpoint, heroArt?.request) { mutableStateOf(false) }
            val heroHeight = if (isTabletCinematic) {
                if (maxWidth >= 840.dp && maxWidth > maxHeight) (maxHeight * .65f).coerceIn(380.dp, 620.dp)
                else (maxHeight * 0.56f).coerceIn(360.dp, 500.dp)
            } else if (maxHeight < 480.dp) {
                if (heroUnavailable || heroArt == null) 132.dp else (maxHeight * 0.44f).coerceIn(148.dp, 210.dp)
            } else if (heroUnavailable) 180.dp
            else if (state.backdrop != null) {
                (maxHeight * 0.48f).coerceIn(260.dp, 440.dp).coerceAtMost(maxHeight * 0.56f)
            } else if (state.poster != null) (maxHeight * 0.42f).coerceIn(240.dp, 300.dp) else 180.dp
            val activeWorkScroll = listState
            val collapseThreshold = with(LocalDensity.current) { (heroHeight * .55f).roundToPx() }
            val collapsed by remember(activeWorkScroll, collapseThreshold) { derivedStateOf {
                activeWorkScroll.firstVisibleItemIndex > 0 || activeWorkScroll.firstVisibleItemScrollOffset > collapseThreshold
            } }
            val stickyPlayback by remember(listState) { derivedStateOf {
                listState.firstVisibleItemIndex > 0 && listState.layoutInfo.visibleItemsInfo.none { it.key == "primary-actions" || it.key == "hero" }
            } }
            val statusIcons = LocalFilewayLightStatusIconsOwner.current
            val statusOwner = remember { Any() }
            SideEffect {
                statusIcons(statusOwner, true)
            }
            DisposableEffect(statusIcons, statusOwner) { onDispose { statusIcons(statusOwner, null) } }
            val registerDarkCanvas = LocalFilewayDarkCanvasOwner.current
            val canvasOwner = remember { Any() }
            DisposableEffect(registerDarkCanvas, canvasOwner) {
                registerDarkCanvas(canvasOwner, true)
                onDispose { registerDarkCanvas(canvasOwner, false) }
            }
            val statusTop = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
            val navBottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
            val inset = if (isTabletCinematic) 32.dp else PhoneMediaSpace.gutterPhone
            val columns = ((maxWidth - inset * 2) / (56.dp * font)).toInt().coerceIn(1, 6)

            val wantsInitialSkeleton = state.initialLoading && state.backdrop == null && state.poster == null
            var showFullSkeleton by remember(state.scopeKey, state.id) { mutableStateOf(false) }
            LaunchedEffect(wantsInitialSkeleton) {
                if (wantsInitialSkeleton) {
                    kotlinx.coroutines.delay(150)
                    showFullSkeleton = true
                } else {
                    showFullSkeleton = false
                }
            }
            Crossfade(
                targetState = showFullSkeleton,
                animationSpec = tween(240),
                label = "detailSkeletonCrossfade",
                modifier = Modifier.fillMaxSize(),
            ) { isSkeleton ->
            if (isSkeleton) {
                DetailContentSkeleton(
                    isTabletCinematic = isTabletCinematic,
                    heroHeight = heroHeight,
                    inset = inset,
                    modifier = Modifier.fillMaxSize(),
                )
            } else {
            Box(Modifier.fillMaxSize()) {
            fun LazyListScope.workItems() {
                item(key = "hero") {
                    if (isTabletCinematic) {
                        TabletCinematicDetailHero(
                            state = state,
                            imageLoader = imageLoader,
                            heroHeight = heroHeight,
                            inset = inset,
                            canvas = canvas,
                            showRatings = display.showRatings,
                            showTechnical = display.showTechnical,
                            onAction = onAction,
                            onArtworkBitmap = { bmp ->
                                if (detailHeroTone == null) {
                                    detailToneScope.launch {
                                        detailHeroTone = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
                                            extractDominantHeroTone(bmp)
                                        }
                                    }
                                }
                            },
                        )
                    } else {
                        DetailHero(
                            state = state,
                            imageLoader = imageLoader,
                            heroHeight = heroHeight,
                            inset = inset,
                            fullTitle = fullTitle,
                            onFullTitle = { fullTitle = !fullTitle },
                            tabletCard = false,
                            tone = animatedDetailTone,
                            heroUnavailable = heroUnavailable,
                            onHeroUnavailable = { heroUnavailable = true },
                            onArtworkBitmap = { bmp ->
                                if (detailHeroTone == null) {
                                    detailToneScope.launch {
                                        detailHeroTone = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
                                            extractDominantHeroTone(bmp)
                                        }
                                    }
                                }
                            },
                        )
                    }
                }
                if (state.loading) item(key = "loading") {
                    PhoneDetailLoading("正在加载详情…", Modifier.padding(horizontal = inset))
                }
                state.problem?.let { issue -> item(key = "problem") { MediaProblemCard(issue,
                    { onAction(PhoneMediaAction.Retry("detail")) }, Modifier.padding(horizontal = inset)) } }
                if (!isTabletCinematic && display.showRatings && state.ratings.isNotEmpty()) item(key = "ratings-strip") {
                    DetailThreeRatings(state.ratings, Modifier.padding(horizontal = inset))
                }
                if (!isTabletCinematic) {
                    item(key = "primary-actions") { DetailPrimaryActions(state, onAction, Modifier.padding(horizontal = inset)) }
                }
                state.userStateProblem?.let { issue -> item(key = "user-state") { MediaProblemCard(issue,
                    { onAction(PhoneMediaAction.Retry("user-state")) }, Modifier.padding(horizontal = inset)) } }
                state.playProblem?.let { issue -> item(key = "play-problem") { MediaProblemCard(issue,
                    { onAction(PhoneMediaAction.Retry("playback")) }, Modifier.padding(horizontal = inset)) } }
                if (display.showOverview && !state.overview.isNullOrBlank()) item(key = "overview") {
                    PhoneMediaOverview(state.overview, expanded, { expanded = !expanded }, Modifier.padding(horizontal = inset))
                }
            }
            fun LazyListScope.contentItems() {
                if (hasEpisodes) item(key = "episodes-paging") {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        val hasSeasons = state.seasons.isNotEmpty() || state.seasonsHasMore || state.seasonsLoading || state.seasonsProblem != null
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(horizontal = inset),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            if (hasSeasons) {
                                PhoneMediaSeasonTabs(state, onAction, Modifier.weight(1f))
                            } else {
                                Text(
                                    "剧集",
                                    style = PhoneDetailType.section,
                                    color = MaterialTheme.colorScheme.onBackground,
                                    modifier = Modifier.weight(1f).semantics { heading() },
                                )
                            }
                            PhoneDetailAction(
                                if (!state.episodes.hasMore && state.episodes.entries.isNotEmpty())
                                    "${state.episodes.entries.size} 集" else "全部",
                                Art.drawable.fileway_ic_arrow_forward,
                                { episodesOpen = true },
                            )
                        }
                        PhoneMediaEpisodeRail(state, imageLoader, onAction, inset, numbers = episodesGrid)
                    }
                }
                if (display.showCredits && (state.credits.entries.isNotEmpty() || state.credits.loading || state.credits.problem != null || state.credits.hasMore))
                    item(key = "credits") {
                        LaunchedEffect(creditsScroll, state.credits.hasMore, state.credits.loading, state.credits.entries.size) {
                            if (state.credits.hasMore && !state.credits.loading) {
                                snapshotFlow {
                                    val info = creditsScroll.layoutInfo
                                    val last = info.visibleItemsInfo.lastOrNull()?.index ?: 0
                                    info.totalItemsCount > 0 && last >= info.totalItemsCount - 3
                                }.collect { nearEnd ->
                                    if (nearEnd && state.credits.hasMore && !state.credits.loading) {
                                        onAction(PhoneMediaAction.LoadMore("credits"))
                                    }
                                }
                            }
                        }
                        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            PhoneDetailHeading("演职人员", Modifier.padding(horizontal = inset)) {
                                PhoneDetailAction("全部", Art.drawable.fileway_ic_arrow_forward, { onAction(PhoneMediaAction.AllCredits(state.id)) })
                            }
                            LazyRow(state = creditsScroll, contentPadding = PaddingValues(horizontal = inset), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                                items(state.credits.entries, key = { it.id }) { credit -> CreditColumn(credit, imageLoader,
                                    if (state.canOpenPeople) ({ onAction(PhoneMediaAction.OpenPerson(credit.personId)) }) else null) }
                                if (state.credits.loading) item(key = "credits-loading") {
                                    Box(Modifier.width(56.dp).height(96.dp), contentAlignment = Alignment.Center) {
                                        CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                                    }
                                }
                            }
                            state.credits.problem?.let { MediaProblemCard(it, { onAction(PhoneMediaAction.Retry("credits")) }, Modifier.padding(horizontal = inset)) }
                        }
                    }
                if (state.collections.isNotEmpty()) item(key = "collections") {
                    Column(Modifier.padding(horizontal = inset), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        PhoneDetailHeading("所属系列")
                        state.collections.forEach { collectionName ->
                            Surface(
                                onClick = { onAction(PhoneMediaAction.OpenCollectionByName(collectionName.substringBefore(" · 编号").trim())) },
                                shape = RoundedCornerShape(12.dp),
                                color = MaterialTheme.colorScheme.surfaceContainerLow,
                                border = androidx.compose.foundation.BorderStroke(0.5.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f)),
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 12.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                                ) {
                                    Text(
                                        collectionName,
                                        modifier = Modifier.weight(1f),
                                        style = PhoneDetailType.item,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    Text("查看合集", style = PhoneDetailType.metadata, color = MaterialTheme.colorScheme.primary)
                                    FilewayIcon(Art.drawable.fileway_ic_arrow_forward, null, Modifier.size(16.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                            }
                        }
                    }
                }
                if (display.showFiles && (state.canSelectSources || state.files.isNotEmpty())) item(key = "files") {
                    Column(Modifier.padding(horizontal = inset), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        PhoneDetailHeading("文件源")
                        val file = state.files.firstOrNull { it.id == state.selectedSourceId }
                        Surface(
                            onClick = { onAction(PhoneMediaAction.Sources(state.sourceItemId ?: state.id)) },
                            shape = RoundedCornerShape(PhoneMediaRadius.card),
                            color = MaterialTheme.colorScheme.surfaceContainerLow,
                            border = androidx.compose.foundation.BorderStroke(0.5.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f)),
                            enabled = state.canSelectSources,
                        ) {
                            Row(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 12.dp), horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                                Surface(
                                    modifier = Modifier.size(38.dp),
                                    shape = RoundedCornerShape(PhoneMediaRadius.concentricInner(PhoneMediaRadius.card, 4.dp)),
                                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                                    border = androidx.compose.foundation.BorderStroke(0.5.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)),
                                ) {
                                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                                        FilewayIcon(R.drawable.media_ic_folder_simple, null, Modifier.size(20.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                                    }
                                }
                                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                                    Text(file?.name ?: "选择可用文件源", style = PhoneDetailType.item, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    Text(file?.summary?.ifBlank { "选择其他版本或来源" } ?: state.sourceSummary ?: "查看不同版本、清晰度与来源",
                                        style = PhoneDetailType.metadata, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis)
                                }
                                FilewayIcon(R.drawable.media_ic_caret_right, "切换文件源", Modifier.size(18.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                    }
                }
            }

            if (split) Row(Modifier.fillMaxSize()) {
                LazyColumn(Modifier.width(workWidth).fillMaxHeight(), state = workScroll,
                    contentPadding = PaddingValues(top = 64.dp + statusTop + 8.dp, bottom = 28.dp + navBottom), verticalArrangement = Arrangement.spacedBy(18.dp)) { workItems() }
                VerticalDivider(Modifier.padding(top = 64.dp + statusTop), color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = .45f))
                LazyColumn(Modifier.weight(1f).fillMaxHeight(), state = listState,
                    contentPadding = PaddingValues(top = 64.dp + statusTop + 8.dp, bottom = 28.dp + navBottom), verticalArrangement = Arrangement.spacedBy(20.dp)) {
                    contentItems()
                }
            } else io.github.kkwans.nasfilebrowser.ui.FilewayRefresh(
                refreshing = state.refreshing,
                onRefresh = { onAction(PhoneMediaAction.Refresh("detail")) },
                modifier = Modifier.width(workWidth).fillMaxHeight().align(Alignment.TopCenter),
            ) {
                LazyColumn(Modifier.fillMaxSize().hazeSource(detailHazeState), state = listState,
                    contentPadding = PaddingValues(bottom = (if (state.canPlay) 88.dp else 24.dp) + navBottom),
                    verticalArrangement = Arrangement.spacedBy(16.dp)) { workItems(); contentItems() }
            }

            DetailAppBar(state, if (split) true else collapsed, menu, { menu = it }, onAction,
                imageLoader, Modifier.fillMaxWidth(), overArtwork = !split && workWidth == this@BoxWithConstraints.maxWidth && (state.backdrop != null || isTabletCinematic) && !collapsed,
                collapsedCanvas = canvas,
                hazeState = detailHazeState,
                onTechnical = { technicalOpen = true },
                onRatings = if (display.showRatings && state.ratings.isNotEmpty()) ({ ratingsOpen = true }) else null)
            if (!split && stickyPlayback && state.canPlay) Surface(Modifier.align(Alignment.BottomCenter).fillMaxWidth(),
                color = canvas, tonalElevation = 0.dp) {
                Column(Modifier.navigationBarsPadding()) {
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = .5f))
                    DetailPlayback(state, onAction, Modifier.padding(horizontal = inset, vertical = 8.dp), showProblem = false)
                }
            }
            }
            if (episodesOpen) PhoneMediaEpisodePicker(state, imageLoader, onAction,
                grid = episodesGrid, onGrid = { onAction(PhoneMediaAction.SetEpisodeNumbers(it)) }, anchor = episodeAnchor,
                onAnchor = { episodeAnchor = it }, onDismiss = { episodesOpen = false })
            if (ratingsOpen) io.github.kkwans.nasfilebrowser.ui.FileOperationSheet("评分信息", { ratingsOpen = false }) {
                Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                    state.ratings.forEach { rating ->
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Text(rating.source, style = PhoneMediaType.itemTitle)
                                listOfNotNull(rating.metric, rating.count).takeIf { it.isNotEmpty() }?.let { Text(it.joinToString(" · "), style = PhoneMediaType.secondary) }
                            }
                            Text(rating.detailValue, style = phoneMediaTextStyle(20, 28, androidx.compose.ui.text.font.FontWeight.Medium))
                        }
                    }
                }
            }
            if (technicalOpen) io.github.kkwans.nasfilebrowser.ui.FileOperationSheet("详细信息", { technicalOpen = false }) {
                Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text("基本资料", style = PhoneMediaType.badge, color = MaterialTheme.colorScheme.primary)
                        DetailInfoRow("片名", state.title)
                        state.originalTitle?.takeIf { it.isNotBlank() && it != state.title }?.let {
                            DetailInfoRow("原名", it)
                        }
                        if (state.metadata.isNotBlank()) DetailInfoRow("发行与分类", state.metadata)
                        if (state.collections.isNotEmpty()) DetailInfoRow("所属系列", state.collections.joinToString(" · "))
                        state.sourceSummary?.takeIf(String::isNotBlank)?.let { DetailInfoRow("片源概览", it) }
                    }
                    if (state.ratings.isNotEmpty()) {
                        HorizontalDivider(thickness = 0.5.dp, color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text("评分来源", style = PhoneMediaType.badge, color = MaterialTheme.colorScheme.primary)
                            state.ratings.forEach { rating ->
                                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                        Text(rating.source, style = PhoneMediaType.itemTitle)
                                        listOfNotNull(rating.metric, rating.count).takeIf { it.isNotEmpty() }?.let {
                                            Text(it.joinToString(" · "), style = PhoneMediaType.secondary, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                        }
                                    }
                                    Text(rating.value, style = phoneMediaTextStyle(18, 24, FontWeight.SemiBold, tabularNumerals = true))
                                }
                            }
                        }
                    }
                    val techLines = state.technical?.let { MediaTechnicalFormatter.lines(it) }.orEmpty()
                    if (techLines.isNotEmpty()) {
                        HorizontalDivider(thickness = 0.5.dp, color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text("视频与音轨参数", style = PhoneMediaType.badge, color = MaterialTheme.colorScheme.primary)
                            techLines.forEach { line ->
                                val parts = line.split("：", ":", limit = 2)
                                if (parts.size == 2) DetailInfoRow(parts[0].trim(), parts[1].trim())
                                else Text(line, style = PhoneMediaType.secondary, color = MaterialTheme.colorScheme.onSurface)
                            }
                        }
                    }
                    if (state.files.isNotEmpty()) {
                        HorizontalDivider(thickness = 0.5.dp, color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text("媒体文件（${state.files.size}）", style = PhoneMediaType.badge, color = MaterialTheme.colorScheme.primary)
                            state.files.forEach { file ->
                                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                    Text(file.name, style = PhoneMediaType.secondary.copy(fontWeight = FontWeight.Medium), color = MaterialTheme.colorScheme.onSurface)
                                    if (file.summary.isNotBlank()) {
                                        Text(file.summary, style = PhoneMediaType.badge, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                    }
                                }
                            }
                        }
                    }
                    state.overview?.takeIf(String::isNotBlank)?.let { synopsis ->
                        HorizontalDivider(thickness = 0.5.dp, color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text("剧情简介", style = PhoneMediaType.badge, color = MaterialTheme.colorScheme.primary)
                            Text(synopsis, style = PhoneMediaType.secondary, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
            }
        }
        }
        }
        }
        }
    }
}

@Composable private fun DetailPrimaryActions(state: PhoneMediaDetailState, onAction: (PhoneMediaAction) -> Unit, modifier: Modifier) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            val largeText = LocalDensity.current.fontScale > 1.3f || maxWidth < 300.dp
            val states: @Composable RowScope.() -> Unit = {
                if (state.canChangeUserState) {
                    FilledTonalIconButton({ onAction(PhoneMediaAction.Favorite(state.id, !state.favorite, state.userStateRevision)) },
                        Modifier.size(50.dp).semantics { selected = state.favorite }, enabled = !state.userStateBusy,
                        shape = RoundedCornerShape(PhoneMediaRadius.card),
                        colors = IconButtonDefaults.filledTonalIconButtonColors(
                            containerColor = if (state.favorite) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainer,
                            contentColor = if (state.favorite) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant)) {
                        FilewayIcon(Art.drawable.fileway_ic_bookmark, if (state.favorite) "取消收藏" else "收藏")
                    }
                }
            }
            val play: @Composable (Modifier) -> Unit = { actionModifier ->
                DetailPlayPrimaryButton(
                    label = formatDetailPlayButtonLabel(state.playLabel, state.resumeProgress),
                    progress = state.resumeProgress,
                    enabled = state.canPlay && !state.busy,
                    onClick = { onAction(PhoneMediaAction.Play(state.id)) },
                    containerColor = MaterialTheme.colorScheme.primary,
                    contentColor = MaterialTheme.colorScheme.onPrimary,
                    trackColor = MaterialTheme.colorScheme.onPrimary.copy(alpha = 0.24f),
                    progressColor = MaterialTheme.colorScheme.onPrimary,
                    modifier = actionModifier.heightIn(min = 50.dp),
                )
            }
            if (largeText) Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                play(Modifier.fillMaxWidth())
                Row(horizontalArrangement = Arrangement.spacedBy(9.dp), content = states)
            } else Row(horizontalArrangement = Arrangement.spacedBy(9.dp), verticalAlignment = Alignment.CenterVertically) {
                states(); play(Modifier.weight(1f))
            }
        }
        if (!state.canPlay && !state.loading && state.problem == null) Text("暂无可播放片源", style = PhoneDetailType.metadata, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable private fun DetailLinks(links: List<MediaDetailLink>, modifier: Modifier) {
    val uri = androidx.compose.ui.platform.LocalUriHandler.current
    var failed by remember { mutableStateOf(false) }
    Column(modifier, verticalArrangement = Arrangement.spacedBy(12.dp)) {
        PhoneDetailHeading("相关链接")
        links.forEach { link ->
            Surface(onClick = { failed = runCatching { uri.openUri(link.url) }.isFailure },
                shape = MaterialTheme.shapes.medium, color = MaterialTheme.colorScheme.surfaceContainerLow) {
                Row(Modifier.fillMaxWidth().heightIn(min = 64.dp).padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(link.label, Modifier.weight(1f), style = PhoneDetailType.item)
                    FilewayIcon(Art.drawable.fileway_ic_link, "打开 ${link.label}", Modifier.size(24.dp))
                }
            }
        }
        if (failed) Text("无法打开链接，请确认本机已安装浏览器。", style = PhoneDetailType.metadata, color = MaterialTheme.colorScheme.error)
    }
}

@Composable
private fun DetailInfoRow(label: String, value: String) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.Top,
    ) {
        Text(
            text = label,
            style = PhoneMediaType.secondary,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.width(84.dp),
        )
        Text(
            text = value,
            style = PhoneMediaType.secondary,
            color = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.weight(1f),
        )
    }
}

@Composable
private fun DetailContentSkeleton(
    isTabletCinematic: Boolean,
    heroHeight: Dp,
    inset: Dp,
    modifier: Modifier = Modifier,
) {
    val shimmer = rememberMediaShimmerBrush()
    val isLight = MaterialTheme.colorScheme.background.luminance() > 0.5f
    val fgBar = if (isLight) Color.Black.copy(alpha = 0.08f) else Color.White.copy(alpha = 0.14f)
    Column(
        modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(bottom = 32.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Box(Modifier.fillMaxWidth().height(heroHeight)) {
            Column(
                modifier = Modifier
                    .align(if (isTabletCinematic) Alignment.BottomStart else Alignment.BottomCenter)
                    .fillMaxWidth()
                    .padding(horizontal = inset, vertical = 22.dp),
                horizontalAlignment = if (isTabletCinematic) Alignment.Start else Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Box(Modifier.width(if (isTabletCinematic) 260.dp else 188.dp).height(30.dp).clip(RoundedCornerShape(8.dp)).background(fgBar))
                Box(Modifier.width(if (isTabletCinematic) 180.dp else 140.dp).height(14.dp).clip(RoundedCornerShape(6.dp)).background(fgBar))
                if (isTabletCinematic) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        repeat(3) { Box(Modifier.width(68.dp).height(26.dp).clip(CircleShape).background(fgBar)) }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.width(184.dp).height(48.dp).clip(RoundedCornerShape(12.dp)).background(fgBar))
                        repeat(2) { Box(Modifier.size(48.dp).clip(RoundedCornerShape(12.dp)).background(fgBar)) }
                    }
                }
            }
        }
        if (!isTabletCinematic) {
            Row(
                Modifier.fillMaxWidth().padding(horizontal = inset),
                horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
            ) {
                repeat(3) { Box(Modifier.width(74.dp).height(28.dp).clip(CircleShape).background(shimmer)) }
            }
            Row(
                Modifier.fillMaxWidth().padding(horizontal = inset),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(Modifier.weight(1f).height(50.dp).clip(RoundedCornerShape(12.dp)).background(shimmer))
                repeat(2) { Box(Modifier.size(48.dp).clip(CircleShape).background(shimmer)) }
            }
        }
        Column(Modifier.padding(horizontal = inset), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Box(Modifier.fillMaxWidth(0.30f).height(18.dp).clip(RoundedCornerShape(6.dp)).background(shimmer))
            Box(Modifier.fillMaxWidth().height(13.dp).clip(RoundedCornerShape(6.dp)).background(shimmer))
            Box(Modifier.fillMaxWidth(0.92f).height(13.dp).clip(RoundedCornerShape(6.dp)).background(shimmer))
            Box(Modifier.fillMaxWidth(0.68f).height(13.dp).clip(RoundedCornerShape(6.dp)).background(shimmer))
        }
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Box(Modifier.padding(horizontal = inset).width(96.dp).height(18.dp).clip(RoundedCornerShape(6.dp)).background(shimmer))
            Row(Modifier.padding(horizontal = inset), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                repeat(4) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Box(Modifier.size(62.dp).clip(CircleShape).background(shimmer))
                        Box(Modifier.width(48.dp).height(11.dp).clip(RoundedCornerShape(4.dp)).background(shimmer))
                    }
                }
            }
        }
        Column(Modifier.padding(horizontal = inset), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Box(Modifier.width(72.dp).height(18.dp).clip(RoundedCornerShape(6.dp)).background(shimmer))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                repeat(2) {
                    Box(Modifier.weight(1f).aspectRatio(16f / 9f).clip(RoundedCornerShape(10.dp)).background(shimmer))
                }
            }
        }
    }
}

internal fun phoneEpisodeJumpNumber(value: String): Int? = value.toIntOrNull()?.takeIf { it in 1..9999 }

@Composable private fun DetailThreeRatings(ratings: List<MediaRating>, modifier: Modifier) {
    val selected = phoneMediaDetailRatings(ratings).associateBy { it.source }
    val providers = listOf(
        "豆瓣" to PhoneMediaInk.doubanGreen,
        "IMDb" to PhoneMediaInk.imdbYellow,
        "烂番茄" to PhoneMediaInk.rottenRed,
    ).filter { (source, _) -> selected[source] != null }
    val fallbackTmdb = if (providers.isEmpty()) ratings.firstOrNull { it.source == "TMDB" || it.source == "绿联" } else null
    val activeList: List<Pair<String, Pair<Color, MediaRating>>> = if (providers.isNotEmpty()) {
        providers.mapNotNull { (source, dotColor) -> selected[source]?.let { source to (dotColor to it) } }
    } else if (fallbackTmdb != null) {
        listOf(fallbackTmdb.source to (MaterialTheme.colorScheme.primary to fallbackTmdb))
    } else emptyList()
    if (activeList.isEmpty()) return
    if (activeList.size == 1) {
        val (source, pair) = activeList.first()
        val (dotColor, rating) = pair
        Box(modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
            Surface(
                shape = RoundedCornerShape(999.dp),
                color = MaterialTheme.colorScheme.surfaceContainerLow,
                border = androidx.compose.foundation.BorderStroke(0.5.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)),
            ) {
                Row(
                    modifier = Modifier
                        .padding(horizontal = 16.dp, vertical = 8.dp)
                        .semantics(mergeDescendants = true) {
                            contentDescription = listOfNotNull(source, rating.metric, rating.value, rating.count).joinToString("，")
                        },
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Box(Modifier.size(7.dp).clip(androidx.compose.foundation.shape.CircleShape).background(dotColor.copy(alpha = 0.92f)))
                    Text(source, style = phoneMediaTextStyle(13, 18, androidx.compose.ui.text.font.FontWeight.Medium), color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text(rating.value, style = phoneMediaTextStyle(17, 22, androidx.compose.ui.text.font.FontWeight.Bold, tabularNumerals = true), color = MaterialTheme.colorScheme.onSurface)
                    rating.metric?.takeIf(String::isNotBlank)?.let {
                        Text(it, style = phoneMediaTextStyle(11, 14), color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
                    }
                }
            }
        }
        return
    }
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(PhoneMediaRadius.card),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
    ) {
        Row(Modifier.fillMaxWidth().padding(vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            activeList.forEachIndexed { index, (source, pair) ->
                val (dotColor, rating) = pair
                if (index > 0) {
                    Box(Modifier.width(0.5.dp).height(28.dp).background(MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f)))
                }
                Column(Modifier.weight(1f).semantics(mergeDescendants = true) {
                    contentDescription = listOfNotNull(source, rating.metric, rating.value, rating.count).joinToString("，")
                }, horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                        Box(Modifier.size(6.dp).clip(androidx.compose.foundation.shape.CircleShape).background(dotColor.copy(alpha = 0.9f)))
                        Text(source, style = phoneMediaTextStyle(12, 16, androidx.compose.ui.text.font.FontWeight.Medium),
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Text(rating.value, style = phoneMediaTextStyle(19, 25, androidx.compose.ui.text.font.FontWeight.SemiBold, tabularNumerals = true),
                        color = MaterialTheme.colorScheme.onSurface)
                    rating.metric?.takeIf(String::isNotBlank)?.let {
                        Text(it, style = phoneMediaTextStyle(11, 14), color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
                    }
                }
            }
        }
    }
}

@Composable private fun PhoneEpisodeJumpDialog(busy: Boolean, problem: MediaProblem?, onDismiss: () -> Unit, onSubmit: (Int) -> Unit) {
    var value by remember { mutableStateOf("") }
    val number = phoneEpisodeJumpNumber(value)
    FilewayAlertDialog(
        onDismissRequest = { if (!busy) onDismiss() },
        title = { Text("跳到第几集") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                OutlinedTextField(
                    value = value,
                    onValueChange = { next -> if (next.length <= 4 && next.all(Char::isDigit)) value = next },
                    label = { Text("集数") },
                    placeholder = { Text("例如 42") },
                    singleLine = true,
                    enabled = !busy,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = ImeAction.Done),
                    keyboardActions = KeyboardActions(onDone = { number?.let(onSubmit) }),
                )
                if (value.isNotEmpty() && number == null) Text("请输入 1–9999", style = PhoneDetailType.metadata,
                    color = MaterialTheme.colorScheme.error)
                problem?.let { Text(it.message, style = PhoneDetailType.metadata, color = MaterialTheme.colorScheme.error) }
                if (busy) PhoneDetailLoading("正在查找剧集")
            }
        },
        confirmButton = {
            TextButton(onClick = { number?.let(onSubmit) }, enabled = number != null && !busy) {
                Text(if (busy) "正在查找…" else "跳转")
            }
        },
        dismissButton = { TextButton(onClick = onDismiss, enabled = !busy) { Text("取消") } },
    )
}

@Composable
private fun DetailTitle(
    state: PhoneMediaDetailState,
    imageLoader: ImageLoader,
    color: Color,
    logoSize: Modifier,
    fullTitle: Boolean = false,
    onFullTitle: (() -> Unit)? = null,
    startAligned: Boolean = false,
) {
    val art = state.titleArtwork
    val alignment = if (startAligned) Alignment.CenterStart else Alignment.Center
    var ready by remember(state.scopeKey, state.id, art, imageLoader) { mutableStateOf(false) }
    var overflows by remember(state.title) { mutableStateOf(false) }
    Box(Modifier.fillMaxWidth(), contentAlignment = alignment) {
        if (art == null || !ready) {
            Text(
                state.title,
                style = if (startAligned) phoneMediaTextStyle(34, 42, FontWeight.Bold) else PhoneDetailType.title,
                color = color, maxLines = if (fullTitle) Int.MAX_VALUE else 2, overflow = TextOverflow.Ellipsis,
                textAlign = if (startAligned) androidx.compose.ui.text.style.TextAlign.Start else androidx.compose.ui.text.style.TextAlign.Center,
                modifier = Modifier.semantics { heading() }.then(if (onFullTitle != null && (overflows || fullTitle))
                    Modifier.clickable(onClickLabel = if (fullTitle) "收起片名" else "展开片名", onClick = onFullTitle) else Modifier),
                onTextLayout = { if (!fullTitle) overflows = it.hasVisualOverflow },
            )
        }
        if (art != null) {
            // Pending and failed requests take no layout space. Only a decoded
            // title image may replace the readable, accessible text heading.
            MediaImage(
                art, imageLoader,
                if (ready) logoSize.semantics { heading() } else Modifier.matchParentSize().alpha(0f),
                description = state.title.takeIf { ready },
                framed = false, showPlaceholder = false,
                scale = androidx.compose.ui.layout.ContentScale.Fit, alignment = alignment,
                onLoadedChange = { ready = it },
            )
        }
    }
}

@Composable
private fun TabletCinematicDetailHero(
    state: PhoneMediaDetailState,
    imageLoader: ImageLoader,
    heroHeight: Dp,
    inset: Dp,
    canvas: Color,
    showRatings: Boolean,
    showTechnical: Boolean,
    onAction: (PhoneMediaAction) -> Unit,
    onArtworkBitmap: (android.graphics.Bitmap) -> Unit = {},
) {
    val heroArt = state.backdrop ?: state.poster
    Box(Modifier.fillMaxWidth().height(heroHeight)) {
        val heroGuard = if (canvas.luminance() > 0.5f) Color(0xFF0E1117) else canvas
        Box(Modifier.fillMaxSize().background(heroGuard))
        if (heroArt != null) {
            MediaImage(
                heroArt,
                imageLoader,
                Modifier.fillMaxSize(),
                framed = false, showPlaceholder = false,
                alignment = BiasAlignment(0f, -0.20f),
                maxDecodePx = 1440,
                onBitmapLoaded = onArtworkBitmap,
            )
        }
        // Left-to-right atmospheric readability scrim (NetEase Filmly / Apple TV style)
        Box(
            Modifier.fillMaxSize().background(
                Brush.horizontalGradient(
                    0.00f to heroGuard.copy(alpha = 0.86f),
                    0.36f to heroGuard.copy(alpha = 0.52f),
                    0.72f to heroGuard.copy(alpha = 0.14f),
                    1.00f to Color.Transparent,
                ),
            ),
        )
        // Top status bar + dark cinema guard behind white title & primary button
        Box(
            Modifier.fillMaxSize().background(
                Brush.verticalGradient(
                    0.00f to Color.Black.copy(alpha = 0.36f),
                    0.20f to Color.Transparent,
                    0.50f to Color.Transparent,
                    0.76f to heroGuard.copy(alpha = 0.56f),
                    0.92f to heroGuard.copy(alpha = 0.86f),
                    1.00f to heroGuard.copy(alpha = 0.94f),
                ),
            ),
        )
        // Gentle bottom edge melt into page canvas (no white fog over hero artwork)
        Box(
            Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(28.dp).background(
                Brush.verticalGradient(0.00f to Color.Transparent, 1.00f to canvas)
            )
        )
        Column(
            modifier = Modifier
                .align(Alignment.BottomStart)
                .widthIn(max = 660.dp)
                .fillMaxWidth()
                .padding(start = inset, end = inset, bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            DetailTitle(state, imageLoader, Color.White,
                Modifier.widthIn(max = 360.dp).fillMaxWidth().height(84.dp), startAligned = true)
            state.originalTitle?.takeIf { state.titleArtwork == null && it.isNotBlank() && it != state.title }?.let {
                Text(
                    text = it,
                    style = phoneMediaTextStyle(14, 20, FontWeight.Medium),
                    color = Color.White.copy(alpha = 0.78f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            val techBadges = if (showTechnical) state.technical?.let(MediaTechnicalFormatter::badges).orEmpty().take(4) else emptyList()
            val ratings = if (showRatings) {
                phoneMediaDetailRatings(state.ratings).ifEmpty {
                    state.ratings.filter { it.source == "TMDB" || it.source == "绿联" }.take(1)
                }
            } else emptyList()
            if (ratings.isNotEmpty() || techBadges.isNotEmpty()) {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                    itemVerticalAlignment = Alignment.CenterVertically,
                ) {
                    ratings.forEach { rating ->
                        val dot = when (rating.source) {
                            "豆瓣" -> PhoneMediaInk.doubanGreen
                            "IMDb" -> PhoneMediaInk.imdbYellow
                            "烂番茄" -> PhoneMediaInk.rottenRed
                            else -> MaterialTheme.colorScheme.primary
                        }
                        Surface(
                            shape = RoundedCornerShape(6.dp),
                            color = Color.Black.copy(alpha = 0.42f),
                            border = androidx.compose.foundation.BorderStroke(0.5.dp, Color.White.copy(alpha = 0.18f)),
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(5.dp),
                            ) {
                                Box(Modifier.size(6.dp).clip(CircleShape).background(dot))
                                Text(
                                    rating.source,
                                    style = phoneMediaTextStyle(12, 16, FontWeight.Medium),
                                    color = Color.White.copy(alpha = 0.86f),
                                )
                                Text(
                                    rating.value,
                                    style = phoneMediaTextStyle(13, 17, FontWeight.Bold, tabularNumerals = true),
                                    color = Color.White,
                                )
                            }
                        }
                    }
                    techBadges.forEach { badge ->
                        Surface(
                            shape = RoundedCornerShape(6.dp),
                            color = Color.White.copy(alpha = 0.14f),
                            border = androidx.compose.foundation.BorderStroke(0.5.dp, Color.White.copy(alpha = 0.20f)),
                        ) {
                            Text(
                                badge,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                                style = phoneMediaTextStyle(11, 16, FontWeight.SemiBold, tabularNumerals = true),
                                color = Color.White.copy(alpha = 0.92f),
                                maxLines = 1,
                            )
                        }
                    }
                }
            }
            if (state.metadata.isNotBlank()) {
                Text(
                    text = state.metadata,
                    style = phoneMediaTextStyle(14, 20, FontWeight.Medium),
                    color = Color.White.copy(alpha = 0.90f),
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Row(
                modifier = Modifier.padding(top = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                DetailPlayPrimaryButton(
                    label = formatDetailPlayButtonLabel(state.playLabel, state.resumeProgress),
                    progress = state.resumeProgress,
                    enabled = state.canPlay && !state.busy,
                    onClick = { onAction(PhoneMediaAction.Play(state.id)) },
                    containerColor = Color.White,
                    contentColor = Color(0xFF141519),
                    trackColor = Color(0xFF141519).copy(alpha = 0.14f),
                    progressColor = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.heightIn(min = 48.dp).widthIn(min = 168.dp, max = 256.dp),
                    horizontalPadding = 20.dp,
                    iconSize = 20.dp,
                    textStyle = phoneMediaTextStyle(15, 20, FontWeight.SemiBold),
                )
                if (state.canHandoff) {
                    FilledTonalButton(
                        onClick = { onAction(PhoneMediaAction.Handoff(state.id)) },
                        enabled = !state.busy, modifier = Modifier.heightIn(min = 48.dp), shape = RoundedCornerShape(12.dp),
                        border = androidx.compose.foundation.BorderStroke(0.5.dp, Color.White.copy(alpha = 0.24f)),
                        colors = ButtonDefaults.filledTonalButtonColors(containerColor = Color.White.copy(alpha = .16f), contentColor = Color.White),
                    ) {
                        FilewayIcon(Art.drawable.fileway_ic_cast, null, Modifier.size(20.dp))
                        Spacer(Modifier.width(8.dp))
                        Text("在 TV 播放")
                    }
                }
                if (state.canChangeUserState) {
                    Surface(
                        onClick = { onAction(PhoneMediaAction.Favorite(state.id, !state.favorite, state.userStateRevision)) },
                        enabled = !state.userStateBusy,
                        shape = RoundedCornerShape(12.dp),
                        color = if (state.favorite) MaterialTheme.colorScheme.primary.copy(alpha = 0.85f) else Color.Black.copy(alpha = 0.44f),
                        border = androidx.compose.foundation.BorderStroke(0.5.dp, Color.White.copy(alpha = 0.28f)),
                        modifier = Modifier.size(48.dp),
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            FilewayIcon(Art.drawable.fileway_ic_bookmark, if (state.favorite) "取消收藏" else "收藏", Modifier.size(21.dp), tint = Color.White)
                        }
                    }
                }
                if (state.canDownload) {
                    Surface(
                        onClick = { onAction(if (state.isSeries) PhoneMediaAction.DownloadSeason else PhoneMediaAction.DownloadItem) },
                        enabled = !state.downloadBusy,
                        shape = RoundedCornerShape(12.dp),
                        color = Color.Black.copy(alpha = 0.44f),
                        border = androidx.compose.foundation.BorderStroke(0.5.dp, Color.White.copy(alpha = 0.28f)),
                        modifier = Modifier.size(48.dp),
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            FilewayIcon(Art.drawable.fileway_ic_download, "下载", Modifier.size(21.dp), tint = Color.White)
                        }
                    }
                }
            }
        }
    }
}

private fun formatDetailPlayButtonLabel(playLabel: String, resumeProgress: Float?): String {
    val progress = resumeProgress?.takeIf { it > 0f && it < 1f } ?: return playLabel
    return if ("·" in playLabel) playLabel else "$playLabel · ${(progress * 100).toInt()}%"
}

@Composable
private fun DetailPlayPrimaryButton(
    label: String,
    progress: Float?,
    enabled: Boolean,
    onClick: () -> Unit,
    containerColor: Color,
    contentColor: Color,
    trackColor: Color,
    progressColor: Color,
    modifier: Modifier = Modifier,
    horizontalPadding: Dp = 18.dp,
    iconSize: Dp = 21.dp,
    textStyle: androidx.compose.ui.text.TextStyle = phoneMediaTextStyle(16, 22, FontWeight.SemiBold),
) {
    val shape = RoundedCornerShape(12.dp)
    val clampedProgress = progress?.takeIf { it > 0f && it < 1f }
    Surface(
        onClick = onClick,
        enabled = enabled,
        shape = shape,
        color = if (enabled) containerColor else containerColor.copy(alpha = 0.42f),
        contentColor = if (enabled) contentColor else contentColor.copy(alpha = 0.56f),
        modifier = modifier.clip(shape),
    ) {
        Row(
            modifier = Modifier
                .fillMaxHeight()
                .drawWithContent {
                    drawContent()
                    if (clampedProgress != null) {
                        val barHeight = 3.dp.toPx()
                        val top = size.height - barHeight
                        drawRect(
                            color = trackColor,
                            topLeft = Offset(0f, top),
                            size = Size(size.width, barHeight),
                        )
                        drawRect(
                            color = progressColor,
                            topLeft = Offset(0f, top),
                            size = Size(size.width * clampedProgress, barHeight),
                        )
                    }
                }
                .padding(horizontal = horizontalPadding),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.Center,
        ) {
            FilewayIcon(
                R.drawable.media_ic_play_fill,
                null,
                Modifier.size(iconSize).offset(x = 1.dp),
                tint = if (enabled) contentColor else contentColor.copy(alpha = 0.56f),
            )
            Spacer(Modifier.width(8.dp))
            Text(label, style = textStyle, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

@Composable
private fun DetailHero(
    state: PhoneMediaDetailState,
    imageLoader: ImageLoader,
    heroHeight: Dp,
    inset: Dp,
    fullTitle: Boolean,
    onFullTitle: () -> Unit,
    tabletCard: Boolean = false,
    tone: Color = PhoneMediaInk.defaultHeroTone,
    heroUnavailable: Boolean,
    onHeroUnavailable: () -> Unit,
    onArtworkBitmap: (android.graphics.Bitmap) -> Unit = {},
) {
    val canvas = MaterialTheme.colorScheme.background
    if (tabletCard) {
        Column(
            Modifier.fillMaxWidth().padding(horizontal = inset),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            val showcaseArt = state.poster ?: state.backdrop
            val isPoster = state.poster != null
            if (showcaseArt != null) {
                val size = if (isPoster) Modifier.width(196.dp).aspectRatio(2f / 3f) else Modifier.fillMaxWidth().aspectRatio(16f / 9f)
                MediaImage(showcaseArt, imageLoader, size.clip(RoundedCornerShape(16.dp)),
                    framed = false, showPlaceholder = false, onBitmapLoaded = onArtworkBitmap)
            }
            Column(
                Modifier.fillMaxWidth(),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                DetailTitle(state, imageLoader, MaterialTheme.colorScheme.onBackground,
                    Modifier.fillMaxWidth(.72f).height(64.dp), fullTitle, onFullTitle)
                state.originalTitle?.takeIf { state.titleArtwork == null && it.isNotBlank() && it != state.title }?.let {
                    Text(it, style = PhoneDetailType.metadata, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
                }
                if (state.metadata.isNotBlank()) {
                    Text(state.metadata, style = phoneMediaTextStyle(14, 21), color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = androidx.compose.ui.text.style.TextAlign.Center)
                }
            }
        }
        return
    }
    Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
        Box(Modifier.fillMaxWidth().height(heroHeight)) {
            if (!heroUnavailable && state.backdrop != null) {
                MediaImage(
                    state.backdrop,
                    imageLoader,
                    Modifier.fillMaxSize(),
                    framed = false, showPlaceholder = false,
                    alignment = BiasAlignment(0f, -0.20f),
                    maxDecodePx = 1440,
                    onUnavailable = onHeroUnavailable,
                    onBitmapLoaded = onArtworkBitmap,
                )
                Box(Modifier.fillMaxSize().background(Brush.verticalGradient(
                    0.00f to Color.Black.copy(alpha = 0.38f),
                    0.24f to Color.Transparent,
                    0.46f to Color.Transparent,
                    0.66f to tone.copy(alpha = 0.48f),
                    0.84f to tone.copy(alpha = 0.86f),
                    1.00f to tone.copy(alpha = 0.96f),
                )))
                Box(
                    Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(38.dp)
                        .background(Brush.verticalGradient(0f to Color.Transparent, 0.55f to canvas.copy(alpha = 0.52f), 1f to canvas))
                )
            } else if (!heroUnavailable && state.poster != null) {
                Box(Modifier.fillMaxSize().background(Brush.verticalGradient(
                    0.0f to tone.copy(alpha = 0.55f),
                    0.65f to tone.copy(alpha = 0.18f),
                    1.0f to canvas,
                )))
                MediaImage(state.poster, imageLoader,
                    Modifier.align(Alignment.TopCenter).padding(top = 68.dp).width(114.dp).aspectRatio(2f / 3f)
                        .clip(RoundedCornerShape(PhoneMediaRadius.card)),
                    framed = false, showPlaceholder = false, maxDecodePx = 540,
                    onUnavailable = onHeroUnavailable, onBitmapLoaded = onArtworkBitmap)
            }
            val titleColor = if (state.backdrop != null) Color.White else MaterialTheme.colorScheme.onBackground
            val subtitleColor = if (state.backdrop != null) Color.White.copy(alpha = 0.82f) else MaterialTheme.colorScheme.onSurfaceVariant
            Column(Modifier.align(Alignment.BottomCenter).fillMaxWidth().padding(horizontal = inset, vertical = 14.dp),
                horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(4.dp)) {
                DetailTitle(state, imageLoader, titleColor,
                    Modifier.fillMaxWidth(.72f).height(82.dp), fullTitle, onFullTitle)
                state.originalTitle?.takeIf { state.titleArtwork == null && it.isNotBlank() && it != state.title }?.let {
                    Text(it, style = PhoneDetailType.metadata, color = subtitleColor)
                }
            }
        }
        if (state.metadata.isNotBlank()) Text(state.metadata, style = phoneMediaTextStyle(14, 21, FontWeight.Medium),
            color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = androidx.compose.ui.text.style.TextAlign.Center,
            modifier = Modifier.padding(horizontal = inset, vertical = 4.dp))
    }
}

@Composable
private fun DetailAppBar(state: PhoneMediaDetailState, collapsed: Boolean, menu: Boolean, onMenu: (Boolean) -> Unit,
    onAction: (PhoneMediaAction) -> Unit, imageLoader: ImageLoader, modifier: Modifier, overArtwork: Boolean,
    collapsedCanvas: Color = MaterialTheme.colorScheme.background,
    hazeState: HazeState? = null,
    onTechnical: (() -> Unit)? = null, onRatings: (() -> Unit)? = null) {
    val isLight = collapsedCanvas.luminance() > 0.5f
    val collapsedStyle = remember(collapsedCanvas, isLight) {
        val tint = collapsedCanvas.copy(alpha = if (isLight) 0.84f else 0.78f)
        val fallback = collapsedCanvas.copy(alpha = 0.94f)
        HazeBlurStyle {
            blurRadius(26.dp)
            noiseFactor(if (isLight) 0.02f else 0.03f)
            backgroundColor(fallback)
            colorEffects(listOf(HazeColorEffect.tint(tint)))
            fallbackColorEffect(HazeColorEffect.tint(fallback))
        }
    }
    val topBarBg = when {
        collapsed && hazeState != null -> Modifier.hazeBlur(HazeInput.Sources(hazeState), collapsedStyle)
        collapsed -> Modifier.background(collapsedCanvas)
        overArtwork -> Modifier.background(
            Brush.verticalGradient(
                0f to Color.Black.copy(alpha = 0.46f),
                0.7f to Color.Black.copy(alpha = 0.16f),
                1f to Color.Transparent,
            ),
        )
        else -> Modifier
    }
    Column(modifier.then(topBarBg).statusBarsPadding()) {
        if (collapsed) {
            FilewayTopAppBar(state.title, leadingIcon = Art.drawable.fileway_ic_arrow_back, leadingDescription = "返回",
                onLeadingClick = { onAction(PhoneMediaAction.Back) }, actions = {
                    DetailMoreMenu(state, menu, onMenu, onAction, imageLoader, onTechnical, onRatings)
                })
            HorizontalDivider(thickness = 0.5.dp, color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
        } else Row(Modifier.fillMaxWidth().heightIn(min = 56.dp).padding(horizontal = 12.dp),
            verticalAlignment = Alignment.CenterVertically) {
            val ink = if (overArtwork) Color.White else MaterialTheme.colorScheme.onBackground
            val buttonBg = PhoneMediaInk.glassTint(onDarkBackdrop = overArtwork)
            val buttonBorder = androidx.compose.foundation.BorderStroke(0.5.dp, PhoneMediaInk.glassBorder(onDarkBackdrop = overArtwork))
            val pillGlassStyle = remember(overArtwork, isLight) {
                val tint = if (overArtwork) Color.Black.copy(alpha = 0.36f) else if (isLight) Color.White.copy(alpha = 0.76f) else Color(0xFF1F2228).copy(alpha = 0.72f)
                val fallback = if (overArtwork) Color.Black.copy(alpha = 0.48f) else tint
                HazeBlurStyle {
                    blurRadius(20.dp)
                    backgroundColor(fallback)
                    colorEffects(listOf(HazeColorEffect.tint(tint)))
                    fallbackColorEffect(HazeColorEffect.tint(fallback))
                }
            }
            val pillGlassModifier = if (hazeState != null) {
                Modifier.clip(CircleShape).hazeBlur(HazeInput.Sources(hazeState), pillGlassStyle).border(buttonBorder, CircleShape)
            } else Modifier
            CompositionLocalProvider(LocalContentColor provides ink) {
                Surface(
                    onClick = { onAction(PhoneMediaAction.Back) },
                    modifier = Modifier.size(40.dp).then(pillGlassModifier),
                    shape = CircleShape,
                    color = if (hazeState != null) Color.Transparent else buttonBg,
                    border = if (hazeState != null) null else buttonBorder,
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        FilewayIcon(Art.drawable.fileway_ic_arrow_back, "返回", Modifier.size(20.dp), tint = ink)
                    }
                }
                Spacer(Modifier.weight(1f))
                Surface(
                    onClick = { onMenu(true) },
                    modifier = Modifier.size(40.dp).then(pillGlassModifier),
                    shape = CircleShape,
                    color = if (hazeState != null) Color.Transparent else buttonBg,
                    border = if (hazeState != null) null else buttonBorder,
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        FilewayIcon(Art.drawable.fileway_ic_more_vert, "更多操作", Modifier.size(20.dp), tint = ink)
                    }
                }
                if (menu) {
                    DetailMoreMenu(state, true, onMenu, onAction, imageLoader, onTechnical, onRatings, showTrigger = false)
                }
            }
        }
    }
}

@Composable
private fun DetailFavoriteButton(state: PhoneMediaDetailState, onAction: (PhoneMediaAction) -> Unit) {
    if (!state.canChangeUserState) return
    val tint = if (state.favorite) MaterialTheme.colorScheme.primary else LocalContentColor.current
    IconButton({ onAction(PhoneMediaAction.Favorite(state.id, !state.favorite, state.userStateRevision)) },
        Modifier.size(48.dp).semantics { selected = state.favorite }, enabled = !state.userStateBusy) {
        FilewayIcon(Art.drawable.fileway_ic_bookmark, if (state.favorite) "取消收藏" else "收藏",
            Modifier.size(24.dp), tint = tint)
    }
}

@Composable
private fun DetailMoreMenu(state: PhoneMediaDetailState, menu: Boolean, onMenu: (Boolean) -> Unit,
    onAction: (PhoneMediaAction) -> Unit, imageLoader: ImageLoader, onTechnical: (() -> Unit)? = null, onRatings: (() -> Unit)? = null,
    showTrigger: Boolean = true) {
    if (state.canChangeUserState || state.canReviewMatch || state.canEditMetadata || state.canDownload || state.canRefreshMetadata || state.canHandoff || state.canSelectSources || onTechnical != null || onRatings != null) Box {
        if (showTrigger) {
            IconButton({ onMenu(true) }, Modifier.size(48.dp)) {
                FilewayIcon(Art.drawable.fileway_ic_more_vert, "更多操作", Modifier.size(24.dp), tint = LocalContentColor.current)
            }
        }
        if (menu) io.github.kkwans.nasfilebrowser.ui.FileOperationSheet("更多操作", { onMenu(false) }) {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                    MediaImage(state.poster, imageLoader, Modifier.width(48.dp).aspectRatio(2f / 3f), showPlaceholder = false)
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(state.title, style = PhoneMediaType.itemTitle)
                        if (state.metadata.isNotBlank()) Text(state.metadata, style = PhoneMediaType.secondary, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
                    if (state.canChangeUserState) DetailMenuShortcut(if (state.favorite) "取消收藏" else "收藏", Art.drawable.fileway_ic_bookmark,
                        { onMenu(false); onAction(PhoneMediaAction.Favorite(state.id, !state.favorite, state.userStateRevision)) }, enabled = !state.userStateBusy)
                    if (state.canDownload) DetailMenuShortcut("下载", Art.drawable.fileway_ic_download,
                        { onMenu(false); onAction(if (state.isSeries) PhoneMediaAction.DownloadSeason else PhoneMediaAction.DownloadItem) }, enabled = !state.downloadBusy)
                }
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                if (state.canChangeUserState) FilewayMenuItem(if (state.watchStatePending) "观看状态待确认" else if (state.watched) "标记为未看" else "标记为已看", {
                    onMenu(false); onAction(PhoneMediaAction.Watched(state.id, !state.watched, state.userStateRevision))
                }, Art.drawable.fileway_ic_check, enabled = !state.userStateBusy && !state.watchStatePending)
                if (state.canSelectSources) FilewayMenuItem("文件源", {
                    onMenu(false); onAction(PhoneMediaAction.Sources(state.sourceItemId ?: state.id))
                }, Art.drawable.fileway_ic_video)
                FilewayMenuItem("我的下载", { onMenu(false); onAction(PhoneMediaAction.Downloads) }, Art.drawable.fileway_ic_download)
                if (onTechnical != null || onRatings != null || state.metadata.isNotBlank() || state.files.isNotEmpty()) {
                    FilewayMenuItem("详细信息", {
                        onMenu(false)
                        onTechnical?.invoke() ?: onRatings?.invoke()
                    }, R.drawable.media_ic_info)
                }
                if (state.canHandoff) FilewayMenuItem("在 TV 播放", {
                    onMenu(false); onAction(PhoneMediaAction.Handoff(state.id))
                }, Art.drawable.fileway_ic_cast)
                if (state.canReviewMatch) FilewayMenuItem("手动识别", {
                    onMenu(false); onAction(PhoneMediaAction.ReviewMatch(state.id))
                }, R.drawable.media_ic_scan)
                if (state.canEditMetadata) FilewayMenuItem("信息编辑", {
                    onMenu(false); onAction(PhoneMediaAction.EditMetadata(state.id))
                }, R.drawable.ic_edit)
                if (state.canRefreshMetadata) FilewayMenuItem("刷新资料", {
                    onMenu(false); onAction(PhoneMediaAction.RefreshMetadata(state.id))
                }, Art.drawable.fileway_ic_refresh)
            }
        }
    }
}

@Composable private fun DetailMenuShortcut(label: String, icon: Int, onClick: () -> Unit, enabled: Boolean) {
    Column(Modifier.widthIn(min = 88.dp).clip(RoundedCornerShape(12.dp)).clickable(enabled = enabled, onClick = onClick)
        .padding(horizontal = 16.dp, vertical = 14.dp), horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(8.dp)) {
        FilewayIcon(icon, null, Modifier.size(28.dp), tint = if (enabled) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant)
        Text(label, style = PhoneMediaType.action, color = if (enabled) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun DetailPlayback(state: PhoneMediaDetailState, onAction: (PhoneMediaAction) -> Unit, modifier: Modifier,
    showProblem: Boolean = true) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            val stack = maxWidth < 340.dp || LocalDensity.current.fontScale > 1.3f
            val play: @Composable (Modifier) -> Unit = { actionModifier ->
                Button({ onAction(PhoneMediaAction.Play(state.id)) }, actionModifier.heightIn(min = 52.dp),
                    enabled = state.canPlay && !state.busy, shape = MaterialTheme.shapes.medium,
                    contentPadding = PaddingValues(horizontal = 16.dp, vertical = 14.dp)) {
                    FilewayIcon(Art.drawable.fileway_ic_play_arrow, null, Modifier.size(24.dp))
                    Spacer(Modifier.width(8.dp)); Text(if (state.busy) "正在准备…" else state.playLabel, style = PhoneDetailType.item)
                }
            }
            val handoff: @Composable (Modifier) -> Unit = { actionModifier ->
                FilledTonalButton({ onAction(PhoneMediaAction.Handoff(state.id)) }, actionModifier.heightIn(min = 52.dp),
                    enabled = !state.busy, shape = MaterialTheme.shapes.medium,
                    contentPadding = PaddingValues(horizontal = 16.dp, vertical = 14.dp)) {
                    FilewayIcon(Art.drawable.fileway_ic_cast, null, Modifier.size(24.dp))
                    Spacer(Modifier.width(8.dp)); Text("在 TV 播放", style = PhoneDetailType.action)
                }
            }
            if (stack) Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                if (state.canPlay) play(Modifier.fillMaxWidth())
            } else Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                if (state.canPlay) play(Modifier.weight(1f))
            }
        }
        if (state.canSelectSources && (state.playLabel.startsWith("继续") || state.resumeProgress != null)) PhoneDetailAction("从头播放", Art.drawable.fileway_ic_restore,
            { onAction(PhoneMediaAction.Play(state.id, fromStart = true)) }, enabled = state.canPlay && !state.busy)
        if (showProblem) state.playProblem?.let { MediaProblemCard(it, { onAction(PhoneMediaAction.Retry("playback")) }) }
        if (!state.canPlay && state.playProblem == null && !state.loading) Text("暂无可播放片源",
            style = PhoneDetailType.metadata, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun DetailSourceRow(state: PhoneMediaDetailState, onAction: (PhoneMediaAction) -> Unit, modifier: Modifier) {
    Column(modifier) {
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        Surface(onClick = { onAction(PhoneMediaAction.Sources(state.id)) }, enabled = !state.busy,
            shape = MaterialTheme.shapes.medium, color = Color.Transparent) {
            Row(Modifier.fillMaxWidth().heightIn(min = 72.dp).padding(vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(state.sourceCount?.let { "文件源 · $it" } ?: "文件源", style = PhoneDetailType.item)
                    Text(state.sourceSummary?.takeIf(String::isNotBlank) ?: "查看可用片源与版本",
                        style = PhoneDetailType.metadata, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                FilewayIcon(Art.drawable.fileway_ic_arrow_forward, null, Modifier.size(24.dp))
            }
        }
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
    }
}

@Composable private fun DetailSourceStrip(state: PhoneMediaDetailState, showTechnical: Boolean,
    onAction: (PhoneMediaAction) -> Unit, modifier: Modifier) {
    val badges = if (showTechnical) state.technical?.let(MediaTechnicalFormatter::badges).orEmpty() else emptyList()
    val body: @Composable () -> Unit = {
        FlowRow(modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally),
            verticalArrangement = Arrangement.spacedBy(6.dp)) {
            badges.forEach { badge ->
                Surface(shape = androidx.compose.foundation.shape.RoundedCornerShape(4.dp), color = MaterialTheme.colorScheme.surfaceContainer) {
                    Text(badge, Modifier.padding(horizontal = 6.dp, vertical = 3.dp), style = phoneMediaTextStyle(12, 18),
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            if (state.canSelectSources) Row(Modifier.padding(horizontal = 4.dp, vertical = 3.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                if (badges.isEmpty()) Text("片源与版本", style = PhoneMediaType.secondary, color = MaterialTheme.colorScheme.onSurfaceVariant)
                FilewayIcon(Art.drawable.fileway_ic_expand_more, null, Modifier.size(16.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
    if (state.canSelectSources) Surface(onClick = { onAction(PhoneMediaAction.Sources(state.id)) },
        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).semantics { contentDescription = "查看片源与版本" },
        color = Color.Transparent, shape = MaterialTheme.shapes.medium, content = body)
    else body()
}

@Composable
private fun RatingSlot(source: String, rating: MediaRating, modifier: Modifier = Modifier) {
    Surface(modifier, shape = MaterialTheme.shapes.medium,
        color = MaterialTheme.colorScheme.surfaceContainerLow) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(source, style = PhoneDetailType.metadata, color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(rating.detailValue.substringBefore(" / ").trim(), style = PhoneMediaType.workTitle,
                color = FilewayTheme.status.warning,
                maxLines = 1)
            rating.count?.takeIf { it.isNotBlank() }?.let {
                Text(it, style = PhoneDetailType.metadata, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

@Composable
private fun CreditColumn(credit: MediaCredit, loader: ImageLoader, onClick: (() -> Unit)?) {
    val width = 76.dp * LocalDensity.current.fontScale.coerceAtLeast(1f)
    val body: @Composable () -> Unit = {
        Column(
            modifier = Modifier.padding(vertical = 2.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Surface(
                modifier = Modifier.size(62.dp),
                shape = CircleShape,
                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                border = androidx.compose.foundation.BorderStroke(0.5.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)),
            ) {
                MediaImage(
                    credit.portrait,
                    loader,
                    Modifier.fillMaxSize().clip(CircleShape),
                    person = true,
                    alignment = BiasAlignment(0f, -0.20f),
                    maxDecodePx = 360,
                )
            }
            Text(
                credit.name,
                style = phoneMediaTextStyle(13, 17, FontWeight.Medium),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (credit.role.isNotBlank()) {
                Text(
                    credit.role,
                    style = phoneMediaTextStyle(11, 15),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
    if (onClick == null) Surface(Modifier.width(width), shape = MaterialTheme.shapes.medium, color = Color.Transparent, content = body)
    else Surface(onClick, Modifier.width(width), shape = MaterialTheme.shapes.medium, color = Color.Transparent, content = body)
}

@Composable
internal fun PhoneMediaCredits(title: String, credits: List<MediaCredit>, loading: Boolean, problem: MediaProblem?,
    hasMore: Boolean, imageLoader: ImageLoader, onBack: () -> Unit, onAction: (PhoneMediaAction) -> Unit, modifier: Modifier = Modifier) {
    BoxWithConstraints(modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        val pageInset = phoneMediaGridSpec(maxWidth).pageInset
        val listState = rememberLazyListState()
        LaunchedEffect(listState, hasMore, loading, problem, credits.size) {
            if (hasMore && !loading && problem == null) {
                snapshotFlow {
                    val info = listState.layoutInfo
                    val last = info.visibleItemsInfo.lastOrNull()?.index ?: 0
                    info.totalItemsCount > 0 && last >= info.totalItemsCount - 4
                }.collect { nearEnd ->
                    if (nearEnd && hasMore && !loading && problem == null) {
                        onAction(PhoneMediaAction.LoadMore("credits"))
                    }
                }
            }
        }
        Column(Modifier.fillMaxSize()) {
            val creditsNavBottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
            FilewayTopAppBar("演职人员", subtitle = title.takeIf { it.isNotBlank() },
                leadingIcon = Art.drawable.fileway_ic_arrow_back, leadingDescription = "返回", onLeadingClick = onBack)
            LazyColumn(
                state = listState,
                modifier = Modifier.weight(1f).fillMaxWidth(),
                contentPadding = PaddingValues(start = pageInset, end = pageInset, top = 8.dp, bottom = 32.dp + creditsNavBottom),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (credits.isNotEmpty()) {
                    item(key = "count") {
                        Text(
                            "共 ${credits.size} 位演职人员",
                            style = PhoneMediaType.secondary.copy(fontFeatureSettings = "tnum"),
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(bottom = 4.dp),
                        )
                    }
                }
                items(credits, key = { "credit/${it.personId}/${it.role}/${it.id}" }) { credit ->
                    Surface(
                        onClick = { onAction(PhoneMediaAction.OpenPerson(credit.personId)) },
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(PhoneMediaRadius.card),
                        color = MaterialTheme.colorScheme.surfaceContainerLow,
                        border = androidx.compose.foundation.BorderStroke(0.5.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f)),
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            Surface(
                                modifier = Modifier.size(52.dp),
                                shape = CircleShape,
                                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                            ) {
                                MediaImage(credit.portrait, imageLoader, Modifier.fillMaxSize().clip(CircleShape), person = true)
                            }
                            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                                Text(
                                    credit.name,
                                    style = phoneMediaTextStyle(15, 20, FontWeight.SemiBold),
                                    color = MaterialTheme.colorScheme.onSurface,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                if (credit.role.isNotBlank()) {
                                    Text(
                                        credit.role,
                                        style = phoneMediaTextStyle(13, 18),
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                            }
                            FilewayIcon(Art.drawable.fileway_ic_arrow_forward, null, Modifier.size(16.dp),
                                tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f))
                        }
                    }
                }
                if (loading) item(key = "loading") {
                    Box(Modifier.fillMaxWidth().padding(vertical = 16.dp), contentAlignment = Alignment.Center) {
                        CircularProgressIndicator(Modifier.size(22.dp), strokeWidth = 2.dp)
                    }
                }
                if (problem != null) item(key = "problem") {
                    MediaProblemCard(problem, { onAction(PhoneMediaAction.Retry("credits")) })
                }
                if (credits.isEmpty() && !loading && problem == null && !hasMore) item(key = "empty") {
                    Text("暂无演职员资料", style = PhoneDetailType.metadata, color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(vertical = 24.dp))
                }
            }
        }
    }
}

internal fun phoneMediaEpisodeImage(artwork: MediaArtwork?, backdrop: MediaArtwork?): MediaArtwork? = artwork ?: backdrop

private val mediaEpisodeFilename = Regex("""(?i)(?:^|[._\s-])(?:S\d{1,2})?EP?(\d{1,3})(?=$|[._\s-])""")

internal fun phoneMediaEpisodeTitle(numberLabel: String, title: String): String =
    if (title.isBlank() || title.replace(" ", "") == numberLabel.replace(" ", "") || mediaEpisodeFilename.containsMatchIn(title)) numberLabel else "$numberLabel · $title"

@Composable
private fun EpisodeRow(episode: MediaEpisode, loader: ImageLoader, onAction: (PhoneMediaAction) -> Unit, busy: Boolean, inset: Dp,
    canOpenDetails: Boolean = true, canSelectSources: Boolean = true) {
    var menu by remember(episode.id) { mutableStateOf(false) }
    Surface(onClick = { onAction(if (episode.playable) PhoneMediaAction.Play(episode.id, kind = MediaTargetKind.EPISODE)
        else PhoneMediaAction.Sources(episode.id, MediaTargetKind.EPISODE)) }, enabled = !busy && (episode.playable || canSelectSources),
        modifier = Modifier.padding(horizontal = inset).fillMaxWidth(), shape = MaterialTheme.shapes.medium, color = Color.Transparent) {
        if (episode.image == null) {
            Column(Modifier.fillMaxWidth()) {
                Row(Modifier.fillMaxWidth().heightIn(min = 64.dp), verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Box(Modifier.size(48.dp).background(MaterialTheme.colorScheme.surfaceContainerHighest, MaterialTheme.shapes.medium),
                        contentAlignment = Alignment.Center) {
                        FilewayIcon(Art.drawable.fileway_ic_play_arrow, null, Modifier.size(20.dp),
                            tint = MaterialTheme.colorScheme.primary)
                    }
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(phoneMediaEpisodeTitle(episode.numberLabel, episode.title), style = PhoneDetailType.item,
                            maxLines = 2, overflow = TextOverflow.Ellipsis)
                        if (episode.unavailableReason != null || episode.subtitle.isNotBlank()) {
                            Text(episode.unavailableReason ?: episode.subtitle, style = PhoneDetailType.metadata,
                                color = if (episode.unavailableReason != null) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 2, overflow = TextOverflow.Ellipsis)
                        }
                    }
                    if (canOpenDetails || canSelectSources) Box {
                        MediaIconAction(Art.drawable.fileway_ic_more_vert, "${episode.numberLabel}的更多操作", { menu = true }, enabled = !busy)
                        FilewayMenu(
                            expanded = menu,
                            onDismissRequest = { menu = false },
                            items = buildList {
                                if (canOpenDetails) add(FilewayMenuEntry("detail", "查看剧集详情", R.drawable.ic_info))
                                if (canSelectSources) add(FilewayMenuEntry("sources", "片源与版本", R.drawable.ic_video))
                            },
                            selection = FilewayMenuSelection.None,
                        ) { entry ->
                            menu = false
                            when (entry.key) {
                                "detail" -> onAction(PhoneMediaAction.OpenItem(episode.id))
                                "sources" -> onAction(PhoneMediaAction.Sources(episode.id, MediaTargetKind.EPISODE))
                            }
                        }
                    }
                }
                MediaProgress(episode.progress, Modifier.fillMaxWidth())
            }
            return@Surface
        }
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            val stack = maxWidth < 300.dp || LocalDensity.current.fontScale > 1.3f
            val artwork: @Composable (Modifier) -> Unit = { imageModifier ->
                Box(imageModifier.clip(MaterialTheme.shapes.medium)) {
                    MediaImage(episode.image, loader, Modifier.fillMaxWidth().aspectRatio(16f / 9f), maxDecodePx = 720)
                    MediaProgress(episode.progress, Modifier.align(Alignment.BottomCenter))
                }
            }
            val information: @Composable (Modifier) -> Unit = { infoModifier ->
                Row(infoModifier, verticalAlignment = Alignment.Top, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(phoneMediaEpisodeTitle(episode.numberLabel, episode.title), style = PhoneDetailType.item,
                            maxLines = 3, overflow = TextOverflow.Ellipsis)
                        Text(episode.unavailableReason ?: episode.subtitle, style = PhoneDetailType.metadata,
                            color = if (episode.unavailableReason != null) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    if (canOpenDetails || canSelectSources) Box {
                        MediaIconAction(Art.drawable.fileway_ic_more_vert, "${episode.numberLabel}的更多操作", { menu = true }, enabled = !busy)
                        FilewayMenu(
                            expanded = menu,
                            onDismissRequest = { menu = false },
                            items = buildList {
                                if (canOpenDetails) add(FilewayMenuEntry("detail", "查看剧集详情", R.drawable.ic_info))
                                if (canSelectSources) add(FilewayMenuEntry("sources", "片源与版本", R.drawable.ic_video))
                            },
                            selection = FilewayMenuSelection.None,
                        ) { entry ->
                            menu = false
                            when (entry.key) {
                                "detail" -> onAction(PhoneMediaAction.OpenItem(episode.id))
                                "sources" -> onAction(PhoneMediaAction.Sources(episode.id, MediaTargetKind.EPISODE))
                            }
                        }
                    }
                }
            }
            if (stack) Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                artwork(Modifier.fillMaxWidth()); information(Modifier.fillMaxWidth())
            } else Row(verticalAlignment = Alignment.Top, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                artwork(Modifier.width(120.dp)); information(Modifier.weight(1f))
            }
        }
    }
}

@Composable
private fun DetailPaging(section: String, loading: Boolean, hasMore: Boolean,
    onAction: (PhoneMediaAction) -> Unit, modifier: Modifier = Modifier) {
    if (loading) PhoneDetailLoading("正在加载", modifier)
    else if (hasMore) TextButton({ onAction(PhoneMediaAction.LoadMore(section)) }, modifier.fillMaxWidth().heightIn(min = 48.dp)) {
        Text("加载更多", style = PhoneDetailType.action)
    }
}
