package io.github.kkwans.nasfilebrowser.ui.medialibrary

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.shape.RoundedCornerShape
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
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import coil3.ImageLoader
import io.github.kkwans.nasfilebrowser.R
import io.github.kkwans.nasfilebrowser.ui.LocalFilewayLightStatusIconsOwner
import io.github.kkwans.nasfilebrowser.data.MediaTechnicalFormatter
import io.github.kkwans.nasfilebrowser.ui.medialibrary.PhoneMediaIcon as FilewayIcon
import io.github.kkwans.nasfilebrowser.ui.medialibrary.PhoneMediaMenuItem as FilewayMenuItem
import io.github.kkwans.nasfilebrowser.ui.designsystem.FilewayMediaTechnicalPanel
import io.github.kkwans.nasfilebrowser.ui.designsystem.FilewayMediaTechnicalPanelStyle
import io.github.kkwans.nasfilebrowser.ui.designsystem.FilewayTheme
import io.github.kkwans.nasfilebrowser.ui.medialibrary.PhoneMediaTopAppBar as FilewayTopAppBar
import io.github.kkwans.fileway.design.R as Art
import kotlinx.coroutines.launch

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
        var compact by rememberSaveable { mutableStateOf(true) }
        var menu by remember { mutableStateOf(false) }
        var ratingsOpen by remember { mutableStateOf(false) }
        var technicalOpen by remember { mutableStateOf(false) }
        val workScroll = rememberLazyListState()
        val seasonScroll = rememberLazyListState()
        val creditsScroll = rememberLazyListState()
        val latestAction by rememberUpdatedState(onAction)
        val hasEpisodes = state.seasons.isNotEmpty() || state.seasonsLoading || state.seasonsHasMore || state.seasonsProblem != null ||
            state.episodes.entries.isNotEmpty() || state.episodes.loading || state.episodes.hasMore || state.episodes.problem != null
        LaunchedEffect(listState, state.episodes.hasMore, state.episodes.loading, state.episodes.problem) {
            if (!state.episodes.hasMore || state.episodes.loading || state.episodes.problem != null) return@LaunchedEffect
            snapshotFlow { listState.layoutInfo.visibleItemsInfo.any { it.key == "episodes-paging" } }.collect {
                if (it) latestAction(PhoneMediaAction.LoadMore("episodes"))
            }
        }
        LaunchedEffect(seasonScroll, state.seasonsHasMore, state.seasonsLoading, state.seasonsProblem) {
            if (state.seasonsHasMore && !state.seasonsLoading && state.seasonsProblem == null) snapshotFlow {
                (seasonScroll.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: -1) to seasonScroll.layoutInfo.totalItemsCount
            }.collect { (last, count) ->
                if (phoneMediaShouldLoadMore(last, count, true, false)) latestAction(PhoneMediaAction.LoadMore("seasons"))
            }
        }
        LaunchedEffect(creditsScroll, state.credits.hasMore, state.credits.loading, state.credits.problem, display.showCredits) {
            if (display.showCredits && state.credits.hasMore && !state.credits.loading && state.credits.problem == null) snapshotFlow {
                (creditsScroll.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: -1) to creditsScroll.layoutInfo.totalItemsCount
            }.collect { (last, count) ->
                if (phoneMediaShouldLoadMore(last, count, true, false)) latestAction(PhoneMediaAction.LoadMore("credits"))
            }
        }
        BoxWithConstraints(modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
            val font = LocalDensity.current.fontScale.coerceAtLeast(1f)
            val split = maxWidth >= 840.dp && maxHeight >= 480.dp && maxWidth >= (300.dp + 360.dp) * font.coerceAtMost(1.6f)
            val workWidth = if (split) (maxWidth * .4f).coerceIn(300.dp * font.coerceAtMost(1.4f), 500.dp) else maxWidth
            val heroHeight = if (state.backdrop != null) (workWidth * 1.12f).coerceAtMost(maxHeight * .64f).coerceAtLeast(180.dp)
                else if (state.poster != null) 252.dp else 180.dp
            val activeWorkScroll = if (split) workScroll else listState
            val collapseThreshold = with(LocalDensity.current) { (heroHeight * .55f).roundToPx() }
            val collapsed by remember(activeWorkScroll, collapseThreshold) { derivedStateOf {
                activeWorkScroll.firstVisibleItemIndex > 0 || activeWorkScroll.firstVisibleItemScrollOffset > collapseThreshold
            } }
            val stickyPlayback by remember(listState) { derivedStateOf {
                listState.firstVisibleItemIndex > 0 && listState.layoutInfo.visibleItemsInfo.none { it.key == "primary-actions" }
            } }
            val statusIcons = LocalFilewayLightStatusIconsOwner.current
            val statusOwner = remember { Any() }
            SideEffect { statusIcons(statusOwner, true.takeIf { !split && !collapsed && state.backdrop != null }) }
            DisposableEffect(statusIcons, statusOwner) { onDispose { statusIcons(statusOwner, null) } }
            val statusTop = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
            val inset = if (split) 24.dp else 23.dp
            val columns = ((if (split) maxWidth - workWidth - 48.dp else maxWidth - 40.dp) / (56.dp * font)).toInt().coerceIn(1, 6)
            val canvas = MaterialTheme.colorScheme.background

            fun LazyListScope.workItems() {
                item(key = "hero") { DetailHero(state, imageLoader, heroHeight, inset, fullTitle,
                    { fullTitle = !fullTitle }) }
                if (state.loading) item(key = "loading") { PhoneDetailLoading("正在加载影视详情", Modifier.padding(horizontal = inset)) }
                state.problem?.let { issue -> item(key = "problem") { MediaProblemCard(issue,
                    { onAction(PhoneMediaAction.Retry("detail")) }, Modifier.padding(horizontal = inset)) } }
                if (display.showRatings && phoneMediaDetailRatings(state.ratings).isNotEmpty()) item(key = "ratings-strip") {
                    DetailThreeRatings(state.ratings, Modifier.padding(horizontal = inset))
                }
                item(key = "primary-actions") { DetailPrimaryActions(state, onAction, Modifier.padding(horizontal = inset)) }
                state.userStateProblem?.let { issue -> item(key = "user-state") { MediaProblemCard(issue,
                    { onAction(PhoneMediaAction.Retry("user-state")) }, Modifier.padding(horizontal = inset)) } }
                state.playProblem?.let { issue -> item(key = "play-problem") { MediaProblemCard(issue,
                    { onAction(PhoneMediaAction.Retry("playback")) }, Modifier.padding(horizontal = inset)) } }
                if (display.showOverview && !state.overview.isNullOrBlank()) item(key = "overview") {
                    Column(Modifier.padding(horizontal = inset), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        var overflow by remember(state.overview) { mutableStateOf(false) }
                        Text(state.overview, style = PhoneDetailType.body,
                            maxLines = if (expanded) Int.MAX_VALUE else 2, overflow = TextOverflow.Ellipsis,
                            onTextLayout = { if (!expanded) overflow = it.hasVisualOverflow })
                        if (overflow || expanded) TextButton({ expanded = !expanded }, Modifier.align(Alignment.End).heightIn(min = 48.dp)) {
                            Text(if (expanded) "收起" else "更多", style = PhoneMediaType.action)
                        }
                    }
                }
            }
            fun LazyListScope.contentItems() {
                if (hasEpisodes) {
                    item(key = "seasons") {
                        Column(Modifier.padding(horizontal = inset), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            PhoneDetailHeading("选集") {
                                TextButton({ compact = !compact }) {
                                    Text(if (state.episodes.hasMore) "更多集数" else "${state.episodes.entries.size}集", style = PhoneDetailType.metadata)
                                    FilewayIcon(Art.drawable.fileway_ic_arrow_forward, if (compact) "展开剧集列表" else "显示集数", Modifier.size(20.dp))
                                }
                            }
                            state.episodeSummary?.takeIf(String::isNotBlank)?.let { Text(it, style = PhoneDetailType.metadata,
                                color = MaterialTheme.colorScheme.onSurfaceVariant) }
                            LazyRow(state = seasonScroll, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                items(state.seasons, key = { it.id }) { season ->
                                    TextButton({ onAction(PhoneMediaAction.SelectSeason(season.id)) }, Modifier.heightIn(min = 48.dp),
                                        contentPadding = PaddingValues(horizontal = 2.dp, vertical = 8.dp)) {
                                        Text(season.label, style = phoneMediaTextStyle(16, 24, androidx.compose.ui.text.font.FontWeight.SemiBold),
                                            color = if (state.selectedSeason == season.id) MaterialTheme.colorScheme.onBackground else MaterialTheme.colorScheme.onSurfaceVariant)
                                    }
                                }
                            }
                            state.seasonsProblem?.let { MediaProblemCard(it, { onAction(PhoneMediaAction.Retry("seasons")) }) }
                            DetailPaging("seasons", state.seasonsLoading, state.seasonsHasMore, onAction)
                        }
                    }
                    state.episodes.problem?.let { issue -> item(key = "episodes-error") { MediaProblemCard(issue,
                        { onAction(PhoneMediaAction.Retry("episodes")) }, Modifier.padding(horizontal = inset)) } }
                    if (compact) items(state.episodes.entries.chunked(columns), key = { "episode-row/${it.first().id}" }) { row ->
                        Row(Modifier.padding(horizontal = inset), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            row.forEach { episode ->
                                FilledTonalButton({ onAction(PhoneMediaAction.Play(episode.id, kind = MediaTargetKind.EPISODE)) },
                                    Modifier.weight(1f).heightIn(min = 56.dp).semantics {
                                        contentDescription = listOfNotNull(episode.numberLabel, episode.title, episode.unavailableReason).joinToString("，")
                                    }, enabled = episode.playable && !state.busy, shape = MaterialTheme.shapes.medium,
                                    contentPadding = PaddingValues(horizontal = 4.dp, vertical = 16.dp)) {
                                    Text(episode.numberLabel.removePrefix("第 ").removeSuffix(" 集"), style = PhoneMediaType.itemTitle)
                                }
                            }
                            repeat(columns - row.size) { Spacer(Modifier.weight(1f)) }
                        }
                    } else items(state.episodes.entries, key = { "episode/${it.id}" }) { episode ->
                        EpisodeRow(episode, imageLoader, onAction, state.busy, inset, state.canOpenEpisodeDetails, state.canSelectEpisodeSources)
                    }
                    if (compact) items(state.episodes.entries.filter { !it.playable }, key = { "unavailable/${it.id}" }) {
                        EpisodeRow(it, imageLoader, onAction, state.busy, inset, state.canOpenEpisodeDetails, state.canSelectEpisodeSources)
                    }
                    if (state.episodes.entries.isEmpty() && !state.episodes.loading && !state.episodes.hasMore && state.episodes.problem == null)
                        item(key = "episodes-empty") { Text("本季尚未收录单集", Modifier.padding(horizontal = inset),
                            style = PhoneDetailType.metadata, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                    item(key = "episodes-paging") { DetailPaging("episodes", state.episodes.loading, state.episodes.hasMore, onAction, Modifier.padding(horizontal = inset)) }
                }
                if (display.showCredits && (state.credits.entries.isNotEmpty() || state.credits.loading || state.credits.problem != null || state.credits.hasMore))
                    item(key = "credits") {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            PhoneDetailHeading("演职人员", Modifier.padding(horizontal = inset)) {
                                PhoneDetailAction("全部", Art.drawable.fileway_ic_arrow_forward, { onAction(PhoneMediaAction.AllCredits(state.id)) })
                            }
                            LazyRow(state = creditsScroll, contentPadding = PaddingValues(horizontal = inset), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                items(state.credits.entries, key = { it.id }) { credit -> CreditColumn(credit, imageLoader,
                                    if (state.canOpenPeople) ({ onAction(PhoneMediaAction.OpenPerson(credit.personId)) }) else null) }
                            }
                            state.credits.problem?.let { MediaProblemCard(it, { onAction(PhoneMediaAction.Retry("credits")) }, Modifier.padding(horizontal = inset)) }
                            DetailPaging("credits", state.credits.loading, state.credits.hasMore, onAction, Modifier.padding(horizontal = inset))
                        }
                    }
                if (state.collections.isNotEmpty()) item(key = "collections") {
                    Column(Modifier.padding(horizontal = inset), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        PhoneDetailHeading("所属合集")
                        state.collections.forEach { Text(it, style = PhoneDetailType.body) }
                    }
                }
                if (display.showFiles && (state.canSelectSources || state.files.isNotEmpty())) item(key = "files") {
                    Column(Modifier.padding(horizontal = inset), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        PhoneDetailHeading("文件源")
                        val file = state.files.firstOrNull { it.id == state.selectedSourceId }
                            Surface(onClick = { onAction(PhoneMediaAction.Sources(state.sourceItemId ?: state.id)) },
                            shape = RoundedCornerShape(9.dp), color = MaterialTheme.colorScheme.surfaceContainerLow,
                            enabled = state.canSelectSources) {
                            Row(Modifier.fillMaxWidth().padding(12.dp), horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                                FilewayIcon(R.drawable.media_ic_folder_simple, null, Modifier.size(30.dp), tint = MaterialTheme.colorScheme.primary)
                                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                    Text(file?.name ?: "选择可用文件源", style = PhoneDetailType.body, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    Text(file?.summary?.ifBlank { "选择其他版本或来源" } ?: state.sourceSummary ?: "查看不同版本、清晰度与来源",
                                        style = PhoneDetailType.metadata, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis)
                                }
                                FilewayIcon(R.drawable.media_ic_caret_right, "切换文件源", Modifier.size(20.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                    }
                }
            }

            if (split) Row(Modifier.fillMaxSize()) {
                LazyColumn(Modifier.width(workWidth).fillMaxHeight(), state = workScroll,
                    contentPadding = PaddingValues(top = 56.dp + statusTop, bottom = 24.dp), verticalArrangement = Arrangement.spacedBy(20.dp)) { workItems() }
                VerticalDivider(Modifier.padding(top = 64.dp), color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = .5f))
                LazyColumn(Modifier.weight(1f).fillMaxHeight(), state = listState,
                    contentPadding = PaddingValues(top = 64.dp + statusTop, bottom = 24.dp), verticalArrangement = Arrangement.spacedBy(20.dp)) {
                    contentItems()
                    if (!hasEpisodes && !display.showCredits && !display.showFiles)
                        item(key = "work-context") { Text(state.title, Modifier.padding(horizontal = inset), style = PhoneDetailType.title) }
                }
            } else LazyColumn(Modifier.fillMaxSize(), state = listState,
                contentPadding = PaddingValues(bottom = if (state.canPlay) 88.dp else 24.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp)) { workItems(); contentItems() }

            DetailAppBar(state, if (split) true else collapsed, menu, { menu = it }, onAction,
                imageLoader, Modifier.fillMaxWidth(), overArtwork = !split && state.backdrop != null && !collapsed,
                onTechnical = if (display.showTechnical && state.technical != null) ({ technicalOpen = true }) else null,
                onRatings = if (display.showRatings && state.ratings.isNotEmpty()) ({ ratingsOpen = true }) else null)
            if (!split && stickyPlayback && state.canPlay) Surface(Modifier.align(Alignment.BottomCenter).fillMaxWidth(),
                color = canvas, tonalElevation = 0.dp) {
                Column {
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = .5f))
                    DetailPlayback(state, onAction, Modifier.padding(horizontal = inset, vertical = 8.dp), showProblem = false)
                }
            }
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
            if (technicalOpen) io.github.kkwans.nasfilebrowser.ui.FileOperationSheet("技术信息", { technicalOpen = false }) {
                Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    state.technical?.let { technical ->
                        MediaTechnicalFormatter.lines(technical).forEach { line -> Text(line, style = PhoneMediaType.body) }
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
                        shape = androidx.compose.foundation.shape.RoundedCornerShape(9.dp),
                        colors = IconButtonDefaults.filledTonalIconButtonColors(
                            containerColor = if (state.favorite) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainer,
                            contentColor = if (state.favorite) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant)) {
                        FilewayIcon(Art.drawable.fileway_ic_bookmark, if (state.favorite) "取消收藏" else "收藏")
                    }
                }
            }
            val play: @Composable (Modifier) -> Unit = { actionModifier ->
                Button({ onAction(PhoneMediaAction.Play(state.id)) }, actionModifier.heightIn(min = 50.dp),
                    enabled = state.canPlay && !state.busy, shape = androidx.compose.foundation.shape.RoundedCornerShape(9.dp),
                    contentPadding = PaddingValues(horizontal = 16.dp, vertical = 14.dp)) {
                    FilewayIcon(R.drawable.media_ic_play_fill, null, Modifier.size(24.dp)); Spacer(Modifier.width(8.dp))
                    Text(state.playLabel, style = phoneMediaTextStyle(17, 24, androidx.compose.ui.text.font.FontWeight.SemiBold))
                }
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

internal fun phoneEpisodeJumpNumber(value: String): Int? = value.toIntOrNull()?.takeIf { it in 1..9999 }

@Composable private fun DetailThreeRatings(ratings: List<MediaRating>, modifier: Modifier) {
    val providers = listOf("豆瓣", "IMDb", "烂番茄")
    val selected = phoneMediaDetailRatings(ratings).associateBy { it.source }
    Row(modifier.fillMaxWidth().heightIn(min = 48.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        providers.forEach { source ->
            val rating = selected[source]
            Column(Modifier.weight(1f).semantics(mergeDescendants = true) {
                contentDescription = if (rating == null) "$source，暂无评分" else listOfNotNull(source, rating.metric, rating.value, rating.count).joinToString("，")
            }, horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text(source, style = phoneMediaTextStyle(12, 18, androidx.compose.ui.text.font.FontWeight.Medium),
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text(rating?.value ?: "—", style = phoneMediaTextStyle(20, 27, androidx.compose.ui.text.font.FontWeight.SemiBold),
                    color = if (rating != null) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant)
                rating?.metric?.takeIf(String::isNotBlank)?.let { Text(it, style = phoneMediaTextStyle(11, 16), color = MaterialTheme.colorScheme.onSurfaceVariant) }
            }
        }
    }
}

@Composable private fun PhoneEpisodeJumpDialog(busy: Boolean, problem: MediaProblem?, onDismiss: () -> Unit, onSubmit: (Int) -> Unit) {
    var value by remember { mutableStateOf("") }
    val number = phoneEpisodeJumpNumber(value)
    AlertDialog(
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
private fun DetailHero(state: PhoneMediaDetailState, imageLoader: ImageLoader, heroHeight: Dp, inset: Dp,
    fullTitle: Boolean, onFullTitle: () -> Unit) {
    val canvas = MaterialTheme.colorScheme.background
    Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
        Box(Modifier.fillMaxWidth().heightIn(min = heroHeight)) {
            if (state.backdrop != null) {
                MediaImage(state.backdrop, imageLoader, Modifier.matchParentSize(), framed = false)
                Box(Modifier.matchParentSize().background(Brush.verticalGradient(
                    0f to Color.Black.copy(alpha = .24f), .2f to Color.Transparent,
                    .64f to Color.Transparent, .88f to canvas.copy(alpha = .85f), 1f to canvas)))
            } else if (state.poster != null) {
                MediaImage(state.poster, imageLoader, Modifier.align(Alignment.TopCenter).padding(top = 64.dp)
                    .width(96.dp).aspectRatio(2f / 3f))
            }
            Column(Modifier.align(Alignment.BottomCenter).fillMaxWidth().padding(horizontal = inset, vertical = 4.dp),
                horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(4.dp)) {
                var overflows by remember(state.title) { mutableStateOf(false) }
                if (state.titleArtwork != null) MediaImage(state.titleArtwork, imageLoader,
                    Modifier.fillMaxWidth(if (state.isSeries) .4f else .68f).height(96.dp),
                    description = state.title, framed = false, scale = androidx.compose.ui.layout.ContentScale.Fit,
                    fallback = { Text(state.title, style = PhoneDetailType.title, modifier = Modifier.semantics { heading() }) })
                else {
                    Text(state.title, style = PhoneDetailType.title, color = MaterialTheme.colorScheme.onBackground,
                        maxLines = if (fullTitle) Int.MAX_VALUE else 2, overflow = TextOverflow.Ellipsis,
                        textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                        modifier = Modifier.semantics { heading() }, onTextLayout = { if (!fullTitle) overflows = it.hasVisualOverflow })
                    if (overflows || fullTitle) PhoneDetailAction(if (fullTitle) "收起片名" else "完整片名",
                        if (fullTitle) Art.drawable.fileway_ic_expand_less else Art.drawable.fileway_ic_expand_more, onFullTitle)
                }
                state.originalTitle?.takeIf { state.titleArtwork == null && it.isNotBlank() && it != state.title }?.let {
                    Text(it, style = PhoneDetailType.metadata, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
        if (state.metadata.isNotBlank()) Text(state.metadata, style = phoneMediaTextStyle(15, 24),
            color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = androidx.compose.ui.text.style.TextAlign.Center,
            modifier = Modifier.padding(horizontal = inset, vertical = 4.dp))
    }
}

@Composable
private fun DetailAppBar(state: PhoneMediaDetailState, collapsed: Boolean, menu: Boolean, onMenu: (Boolean) -> Unit,
    onAction: (PhoneMediaAction) -> Unit, imageLoader: ImageLoader, modifier: Modifier, overArtwork: Boolean,
    onTechnical: (() -> Unit)? = null, onRatings: (() -> Unit)? = null) {
    Box(modifier.background(if (collapsed) MaterialTheme.colorScheme.background else Color.Transparent).statusBarsPadding()) {
        if (collapsed) FilewayTopAppBar(state.title, leadingIcon = Art.drawable.fileway_ic_arrow_back, leadingDescription = "返回",
            onLeadingClick = { onAction(PhoneMediaAction.Back) }, actions = {
                DetailMoreMenu(state, menu, onMenu, onAction, imageLoader, onTechnical, onRatings)
            })
        else Row(Modifier.fillMaxWidth().heightIn(min = 56.dp).padding(horizontal = 4.dp),
            verticalAlignment = Alignment.CenterVertically) {
            val ink = if (overArtwork) Color.White else MaterialTheme.colorScheme.onBackground
            CompositionLocalProvider(LocalContentColor provides ink) {
                IconButton({ onAction(PhoneMediaAction.Back) }, Modifier.size(48.dp)) {
                    FilewayIcon(Art.drawable.fileway_ic_arrow_back, "返回", Modifier.size(24.dp), tint = ink)
                }
                Spacer(Modifier.weight(1f))
                DetailMoreMenu(state, menu, onMenu, onAction, imageLoader, onTechnical, onRatings)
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
    onAction: (PhoneMediaAction) -> Unit, imageLoader: ImageLoader, onTechnical: (() -> Unit)? = null, onRatings: (() -> Unit)? = null) {
    if (state.canReviewMatch || state.canEditMetadata || state.canDownload || state.canRefreshMetadata || state.canHandoff || state.canSelectSources || onTechnical != null || onRatings != null) Box {
        IconButton({ onMenu(true) }, Modifier.size(48.dp)) {
            FilewayIcon(Art.drawable.fileway_ic_more_vert, "更多操作", Modifier.size(24.dp), tint = LocalContentColor.current)
        }
        if (menu) io.github.kkwans.nasfilebrowser.ui.FileOperationSheet("更多操作", { onMenu(false) }) {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                    MediaImage(state.poster, imageLoader, Modifier.width(48.dp).aspectRatio(2f / 3f))
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(state.title, style = PhoneMediaType.itemTitle)
                        Text(state.metadata, style = PhoneMediaType.secondary, color = MaterialTheme.colorScheme.onSurfaceVariant)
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
                if (onRatings != null) FilewayMenuItem("评分信息", { onMenu(false); onRatings() }, R.drawable.ic_info)
                if (onTechnical != null) FilewayMenuItem("技术信息", { onMenu(false); onTechnical() }, R.drawable.ic_info)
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
        if (state.canSelectSources && state.playLabel == "继续播放") PhoneDetailAction("从头播放", Art.drawable.fileway_ic_restore,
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
                    Text(state.sourceCount?.let { "片源与版本 · $it" } ?: "片源与版本", style = PhoneDetailType.item)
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
    val width = 74.dp * LocalDensity.current.fontScale.coerceAtLeast(1f)
    CreditCard(credit, loader, onClick, Modifier.width(width))
}

@Composable
private fun CreditCard(credit: MediaCredit, loader: ImageLoader, onClick: (() -> Unit)?, modifier: Modifier = Modifier) {
    val body: @Composable () -> Unit = {
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            MediaImage(credit.portrait, loader, Modifier.fillMaxWidth().aspectRatio(1f).clip(MaterialTheme.shapes.small), person = true)
            Text(credit.name, style = phoneMediaTextStyle(15, 22), maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(credit.role, style = PhoneDetailType.metadata, color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
    if (onClick == null) Surface(modifier, shape = MaterialTheme.shapes.medium, color = Color.Transparent, content = body)
    else Surface(onClick, modifier, shape = MaterialTheme.shapes.medium, color = Color.Transparent, content = body)
}

@Composable
internal fun PhoneMediaCredits(title: String, credits: List<MediaCredit>, loading: Boolean, problem: MediaProblem?,
    hasMore: Boolean, imageLoader: ImageLoader, onBack: () -> Unit, onAction: (PhoneMediaAction) -> Unit, modifier: Modifier = Modifier) {
    BoxWithConstraints(modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        val pageInset = phoneMediaGridSpec(maxWidth).pageInset
        val gridState = rememberLazyGridState()
        PhoneMediaGridLoadMore(gridState, hasMore, loading, problem != null) {
            onAction(PhoneMediaAction.LoadMore("credits"))
        }
        Column(Modifier.fillMaxSize()) {
            FilewayTopAppBar("演职人员", leadingIcon = Art.drawable.fileway_ic_arrow_back, leadingDescription = "返回", onLeadingClick = onBack)
            LazyVerticalGrid(columns = GridCells.Adaptive(minSize = 136.dp), state = gridState, modifier = Modifier.weight(1f).fillMaxWidth(),
                contentPadding = PaddingValues(start = pageInset, end = pageInset, bottom = 32.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                item(key = "title", span = { GridItemSpan(maxLineSpan) }) {
                    Column(Modifier.fillMaxWidth().padding(bottom = 8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(title, style = PhoneMediaType.pageTitle)
                        Text("已加载 ${credits.size} 位演职人员", style = PhoneMediaType.secondary, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                items(credits, key = { "credit/${it.personId}/${it.role}" }) { credit ->
                    CreditCard(credit, imageLoader, { onAction(PhoneMediaAction.OpenPerson(credit.personId)) }, Modifier.fillMaxWidth())
                }
                if (loading) item(key = "loading", span = { GridItemSpan(maxLineSpan) }) {
                    PhoneDetailLoading("正在加载演职人员")
                }
                if (problem != null) item(key = "problem", span = { GridItemSpan(maxLineSpan) }) {
                    MediaProblemCard(problem, { onAction(PhoneMediaAction.Retry("credits")) })
                }
                if (hasMore && !loading) item(key = "more", span = { GridItemSpan(maxLineSpan) }) {
                    TextButton({ onAction(PhoneMediaAction.LoadMore("credits")) }, Modifier.fillMaxWidth().heightIn(min = 48.dp),
                        shape = MaterialTheme.shapes.medium) { Text("加载更多", style = PhoneDetailType.action) }
                }
                if (credits.isEmpty() && !loading && problem == null && !hasMore) item(key = "empty", span = { GridItemSpan(maxLineSpan) }) {
                    Text("暂无演职员资料", style = PhoneDetailType.metadata, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
    }
}

internal fun phoneMediaEpisodeImage(artwork: MediaArtwork?, backdrop: MediaArtwork?): MediaArtwork? = artwork ?: backdrop

private val mediaEpisodeFilename = Regex("""(?i)(?:^|[._\s-])(?:S\d{1,2})?EP?(\d{1,3})(?=$|[._\s-])""")

internal fun phoneMediaEpisodeTitle(numberLabel: String, title: String): String =
    if (title.isBlank() || mediaEpisodeFilename.containsMatchIn(title)) numberLabel else "$numberLabel · $title"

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
                        DropdownMenu(menu, { menu = false }) {
                            if (canOpenDetails) FilewayMenuItem("查看剧集详情", { menu = false; onAction(PhoneMediaAction.OpenItem(episode.id)) })
                            if (canSelectSources) FilewayMenuItem("片源与版本", { menu = false; onAction(PhoneMediaAction.Sources(episode.id, MediaTargetKind.EPISODE)) })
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
                    MediaImage(episode.image, loader, Modifier.fillMaxWidth().aspectRatio(16f / 9f))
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
                        DropdownMenu(menu, { menu = false }) {
                            if (canOpenDetails) FilewayMenuItem("查看剧集详情", { menu = false; onAction(PhoneMediaAction.OpenItem(episode.id)) })
                            if (canSelectSources) FilewayMenuItem("片源与版本", { menu = false; onAction(PhoneMediaAction.Sources(episode.id, MediaTargetKind.EPISODE)) })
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
