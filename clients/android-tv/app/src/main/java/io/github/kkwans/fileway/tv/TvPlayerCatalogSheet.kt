package io.github.kkwans.fileway.tv

import android.graphics.drawable.ColorDrawable
import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.*
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.tv.material3.*
import coil3.compose.AsyncImage
import io.github.kkwans.fileway.design.R as Art
import io.github.kkwans.fileway.tv.medialibrary.MediaProgress
import io.github.kkwans.fileway.tv.medialibrary.tvMediaEpisodeTitle
import io.github.kkwans.fileway.tv.medialibrary.tvVariantKey
import io.github.kkwans.nasfilebrowser.data.*

private val StoryPadding = 16.dp
private val StoryValueStyle = tvTextStyle(15, 20, FontWeight.Medium)

@Composable
internal fun TvPlayerCatalogSheet(
    model: TvModel, catalog: TvPlayerCatalog, article: ScrollState, origin: TvPlayerPage,
    audioLabel: String?, subtitleLabel: String?, quality: String?,
    onBack: () -> Unit, onMenu: (TvPlayerPage) -> Unit,
) {
    val layout = LocalTvLayout.current
    Dialog(onDismissRequest = onBack, properties = DialogProperties(
        usePlatformDefaultWidth = false, decorFitsSystemWindows = false, dismissOnClickOutside = false,
    )) {
        TvTheme(dark = true, media = true) {
            TvRemoteDialogKeys(onBack)
            val view = LocalView.current
            DisposableEffect(view) {
                (view.parent as? DialogWindowProvider)?.window?.let { window ->
                    window.setDimAmount(0f)
                    window.setBackgroundDrawable(ColorDrawable(android.graphics.Color.TRANSPARENT))
                    WindowCompat.getInsetsController(window, view).hide(WindowInsetsCompat.Type.systemBars())
                }
                onDispose { }
            }
            val first = remember { FocusRequester() }
            val trigger = remember { FocusRequester() }
            fun Modifier.restore(page: TvPlayerPage) = if (origin == page) focusRequester(trigger) else this
            val dismiss by rememberUpdatedState(onBack)
            Box(Modifier.fillMaxSize()) {
                Box(Modifier.matchParentSize().pointerInput(Unit) { detectTapGestures { dismiss() } })
                val density = LocalDensity.current
                val scale = density.fontScale
                val narrow = layout.storyWidth() < 264.dp * scale
                val episodes = catalog.series && catalog.activeEpisodes.isNotEmpty() &&
                    layout.height - layout.playerVertical * 2 >= 408.dp * scale && catalog.storyError == null
                Column(Modifier.align(Alignment.CenterEnd)
                    .padding(end = layout.playerHorizontal, top = layout.playerVertical, bottom = layout.playerVertical)
                    .width(layout.storyWidth())
                    .clip(PanelShape).background(PanelSurface).border(1.dp, TvPlayerDesign.divider, PanelShape)
                    .pointerInput(Unit) { detectTapGestures { } }.padding(horizontal = StoryPadding, vertical = 8.dp)) {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Text("作品详情", Modifier.weight(1f), style = tvTextStyle(17, 24, FontWeight.Medium),
                            color = TvPlayerDesign.secondary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        TvHudAction("播放信息", Art.drawable.fileway_ic_info, { onMenu(TvPlayerPage.INFO) },
                            Modifier.focusRequester(first).width(if (narrow) 48.dp else 48.dp + 64.dp * scale),
                            label = if (narrow) null else "播放信息", fontSize = 15f, size = 20.dp, header = true)
                        TvHudAction("关闭作品详情", Art.drawable.fileway_ic_close, onBack,
                            Modifier.width(48.dp), size = 22.dp, header = true)
                    }
                    Box(Modifier.fillMaxWidth().height(1.dp).background(TvPlayerDesign.divider))
                    CatalogStatus(catalog.storyError, catalog.loading, catalog::retryStory, switching = catalog.switching)
                    if (catalog.accessible) {
                        TvPlayerStoryArticle(model, catalog, article, Modifier.weight(1f, fill = false))
                        if (episodes) {
                            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                Text(catalog.activeSeason?.label ?: "分集", Modifier.weight(1f),
                                    style = tvTextStyle(16, 22, FontWeight.Medium), maxLines = 1, overflow = TextOverflow.Ellipsis)
                                TvPlayerPanelButton("全部剧集", false, { onMenu(TvPlayerPage.QUEUE) },
                                    Modifier.restore(TvPlayerPage.QUEUE), pill = true)
                            }
                            EpisodeStrip(model, catalog, catalog.activeEpisodes, null, false, onBack)
                        }
                        Spacer(Modifier.height(8.dp))
                        val showEpisodes = catalog.series && !episodes
                        val episode = if (showEpisodes) catalog.activeEpisode?.episodeNumber else null
                        val width = layout.storyWidth() - StoryPadding * 2
                        val gap = 6.dp
                        val count = if (showEpisodes) 4 else 3
                        val minimum = maxOf(48.dp, 8.dp + 56.dp * scale)
                        val columns = if (width < minimum * count + gap * (count - 1)) 2 else count
                        val slot = (width - gap * (columns - 1)) / columns
                        // Drop the leading glyphs as a group before truncating the source specification.
                        val measurer = rememberTextMeasurer()
                        val qualityWidth = remember(quality, measurer, density) {
                            with(density) { measurer.measure(quality ?: "未识别", StoryValueStyle, maxLines = 1).size.width.toDp() }
                        }
                        val showIcons = slot >= 40.dp + maxOf(64.dp * scale, qualityWidth)
                        val shortcuts = remember(showEpisodes, episode, audioLabel, subtitleLabel, quality, columns) {
                            buildList {
                                if (showEpisodes) add(StoryShortcut(TvPlayerPage.QUEUE, Art.drawable.fileway_ic_playlist_play,
                                    episode?.let { "第 $it 集" } ?: "全部剧集", "选集"))
                                add(StoryShortcut(TvPlayerPage.AUDIO, Art.drawable.fileway_ic_audio_track, audioLabel ?: "未识别"))
                                add(StoryShortcut(TvPlayerPage.SUBTITLE, Art.drawable.fileway_ic_subtitles, subtitleLabel ?: "关闭"))
                                add(StoryShortcut(TvPlayerPage.SOURCES, Art.drawable.fileway_ic_high_quality, quality ?: "未识别"))
                            }.chunked(columns)
                        }
                        shortcuts.forEachIndexed { index, row ->
                            if (index > 0) Spacer(Modifier.height(gap))
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(gap)) {
                                row.forEach { item ->
                                    key(item.page) {
                                        StoryShortcutButton(item, showIcons, Modifier.weight(1f).restore(item.page)) {
                                            onMenu(item.page)
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
            LaunchedEffect(Unit) {
                if (origin == TvPlayerPage.INFO || !runCatching { trigger.requestFocus() }.getOrDefault(false)) {
                    first.requestFocus()
                }
            }
        }
    }
}

private data class StoryShortcut(val page: TvPlayerPage, val icon: Int, val value: String, val label: String = page.title)

@Composable
private fun StoryShortcutButton(item: StoryShortcut, showIcon: Boolean, modifier: Modifier, onClick: () -> Unit) {
    val interaction = remember { MutableInteractionSource() }
    val focused by interaction.collectIsFocusedAsState()
    val hovered by interaction.collectIsHoveredAsState()
    val reveal = (focused || hovered) && !LocalTvMotion.current.reduced
    Button(onClick = onClick, interactionSource = interaction,
        modifier = modifier.heightIn(min = 48.dp).hoverable(interaction).tvTouch(onClick, interaction = interaction)
            .semantics {
                role = Role.Button
                contentDescription = item.label
                stateDescription = item.value
            },
        contentPadding = PaddingValues(horizontal = if (showIcon) 8.dp else 4.dp, vertical = 5.dp),
        shape = ButtonDefaults.shape(TvShape), scale = ButtonDefaults.scale(focusedScale = 1f),
        border = ButtonDefaults.border(focusedBorder = Border.None),
        colors = ButtonDefaults.colors(
            containerColor = if (hovered) TvPlayerDesign.selected else TvPlayerDesign.raised,
            contentColor = TvPlayerDesign.text, focusedContentColor = PanelInk, focusedContainerColor = PanelFocus,
            pressedContentColor = PanelInk, pressedContainerColor = TvPlayerDesign.accent,
        )) {
        Row(Modifier.fillMaxWidth().clearAndSetSemantics { }, verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            if (showIcon) Icon(painterResource(item.icon), null, Modifier.size(18.dp))
            Column(Modifier.weight(1f), horizontalAlignment = if (showIcon) Alignment.Start else Alignment.CenterHorizontally) {
                Text(item.label, style = tvTextStyle(13, 18), color = LocalContentColor.current.copy(alpha = .76f),
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(item.value, if (reveal) Modifier.basicMarquee() else Modifier,
                    style = StoryValueStyle, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

@Composable
private fun CatalogStatus(
    error: String?, loading: Boolean, retry: () -> Unit, modifier: Modifier = Modifier, switching: Boolean = false,
) {
    if (error != null) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(error, Modifier.weight(1f), style = tvTextStyle(15, 22), color = Color(0xFFFFC1BA))
            TvPlayerPanelButton("重试", false, retry, modifier, pill = true)
        }
    } else if (delayedBusy(loading || switching)) {
        Text(if (switching) "正在切换分集…" else "正在读取影视资料…",
            style = tvTextStyle(15, 22), color = TvPlayerDesign.secondary)
    }
}

@Composable
internal fun ColumnScope.TvPlayerSources(catalog: TvPlayerCatalog, focus: TvPlayerPanelFocus, onBack: () -> Unit) {
    LaunchedEffect(catalog, catalog.accessible) {
        if (catalog.accessible) catalog.loadSources()
    }
    val retry = {
        focus.retarget(null)
        if (catalog.accessible) catalog.loadSources(refresh = true) else catalog.reload()
    }
    if (!catalog.sourcesLoaded) {
        CatalogStatus(catalog.sourceError, catalog.sourcesLoading || catalog.loading, retry, focus.target("retry", true))
        return
    }
    val rows = catalog.sources.distinctBy(::tvVariantKey).map { source ->
        val current = catalog.isCurrent(source)
        val reason = when (source.availability) {
            MediaCatalogSourceAvailability.AVAILABLE -> null
            MediaCatalogSourceAvailability.MISSING -> "文件缺失"
            MediaCatalogSourceAvailability.OFFLINE -> "来源离线"
            MediaCatalogSourceAvailability.CHANGED -> "文件已变化，需要重新核对"
            MediaCatalogSourceAvailability.UNVERIFIED -> "文件身份尚未验证"
            MediaCatalogSourceAvailability.DENIED -> "当前账号无权访问此片源"
            else -> "片源暂时不可用"
        }
        TvPlayerRow.Choice(tvVariantKey(source), source.displayName, current, enabled = source.available,
            supporting = listOfNotNull(reason, source.editionName, source.sourceLabel, source.resolution,
                source.size.takeIf { it > 0 }?.let(::tvSize)).filter { it.isNotBlank() }.joinToString(" · "),
            value = "正在播放".takeIf { current },
            action = { if (current) onBack() else catalog.selectSource(source) })
    }
    if (rows.none { it.enabled }) {
        Text("暂无可播放片源", style = tvTextStyle(16, 24), color = TvPlayerDesign.secondary)
    }
    TvPlayerChoiceList(rows + TvPlayerRow.Choice("reload", "刷新片源", selectable = false, action = retry),
        focus, Modifier.weight(1f), alignSelectedRow = true)
}

@Composable
internal fun ColumnScope.TvPlayerEpisodes(model: TvModel, catalog: TvPlayerCatalog, focus: TvPlayerPanelFocus, onBack: () -> Unit) {
    var numbers by remember { mutableStateOf(false) }
    val seasonFocus = remember { FocusRequester() }
    val season = catalog.preview
    val emptySeason = !catalog.loading && catalog.episodeError == null && catalog.episodes.none {
        it.ref == catalog.variant.ref || it.card.actions.can(MediaCatalogAction.PLAY)
    }
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Row(Modifier.weight(1f).horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            catalog.seasons.forEach { item ->
                val current = season == item
                TvPlayerPanelButton(item.label, current, {
                    if (current && catalog.episodes.isNotEmpty()) focus.retarget(null)
                    else catalog.previewSeason(item)
                }, focus.target("season/${item.ref.itemId}", emptySeason && current,
                    if (current) Modifier.focusRequester(seasonFocus) else Modifier)
                    .focusProperties { up = focus.header }, pill = true)
            }
        }
        if (catalog.episodes.isNotEmpty()) {
            Text("共 ${catalog.episodes.size} 集", Modifier.padding(horizontal = 8.dp),
                style = tvTextStyle(14, 20), color = TvPlayerDesign.secondary, maxLines = 1)
            TvPlayerPanelButton(if (numbers) "剧照选集" else "数字选集", numbers, { numbers = !numbers },
                Modifier.focusProperties { up = focus.header }, pill = true)
        }
    }
    CatalogStatus(catalog.episodeError, catalog.loading, {
        focus.retarget(null)
        catalog.retryEpisodes()
    }, focus.target("retry", catalog.episodes.isEmpty()), switching = catalog.switching)
    if (emptySeason) {
        Text(if (catalog.episodes.isEmpty()) "本季暂无分集" else "本季暂无可播放分集",
            style = tvTextStyle(16, 24), color = TvPlayerDesign.secondary)
    }
    key(season) { EpisodeStrip(model, catalog, catalog.episodes, focus, numbers, onBack, seasonFocus) }
}

@Composable
private fun EpisodeStrip(
    model: TvModel, catalog: TvPlayerCatalog, episodes: List<MediaCatalogEpisode>,
    focus: TvPlayerPanelFocus?, numbers: Boolean, onBack: () -> Unit, season: FocusRequester? = null,
) {
    if (episodes.isEmpty()) return
    val active = episodes.indexOfFirst { it.ref == catalog.variant.ref }
    val preferred = episodes.indexOfFirst { it.ref.itemId == focus?.initialKey && it.card.actions.can(MediaCatalogAction.PLAY) }.takeIf { it >= 0 }
        ?: active.takeIf { it >= 0 } ?: episodes.indexOfFirst { it.card.actions.can(MediaCatalogAction.PLAY) }.coerceAtLeast(0)
    val list = rememberLazyListState((preferred - 1).coerceAtLeast(0))
    LaunchedEffect(focus?.pending, preferred) {
        if (focus?.pending == true && list.layoutInfo.visibleItemsInfo.none { it.index == preferred }) {
            list.scrollToItem((preferred - 1).coerceAtLeast(0))
        }
    }
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val compact = focus == null
        val gap = if (compact) 7.dp else 13.dp
        val columns = when {
            numbers -> 8
            compact -> 3
            LocalDensity.current.fontScale >= 1.1f -> 4
            else -> 5
        }
        val width = ((maxWidth - gap * (columns - 1)) / columns).coerceAtLeast(64.dp)
        LazyRow(Modifier.fillMaxWidth(), state = list, horizontalArrangement = Arrangement.spacedBy(gap)) {
            itemsIndexed(episodes, key = { _, item -> item.ref.itemId }) { index, episode ->
                val current = index == active
                val playable = current || episode.card.actions.can(MediaCatalogAction.PLAY)
                val interaction = remember { MutableInteractionSource() }
                val focused by interaction.collectIsFocusedAsState()
                val action = { if (current) onBack() else catalog.selectEpisode(episode) }
                val label = tvMediaEpisodeTitle("第 ${episode.episodeNumber} 集", episode.card.title)
                val target = focus?.target(episode.ref.itemId, playable && index == preferred) ?: Modifier
                Button(onClick = action, enabled = playable, interactionSource = interaction,
                    modifier = target.width(width).tvTouch(action, playable, interaction)
                        .focusProperties { canFocus = playable; if (season != null) up = season }
                        .semantics { selected = current; contentDescription = label },
                    contentPadding = PaddingValues(0.dp), shape = ButtonDefaults.shape(TvShape),
                    scale = ButtonDefaults.scale(focusedScale = 1f), border = ButtonDefaults.border(focusedBorder = Border.None),
                    colors = ButtonDefaults.colors(containerColor = Color.Transparent, focusedContainerColor = Color.Transparent)) {
                    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                        Box(Modifier.fillMaxWidth().then(if (numbers) Modifier.height(54.dp) else Modifier.aspectRatio(16f / 9f))
                            .clip(TvShape).background(if (focused && numbers) PanelFocus else TvPlayerDesign.raised)
                            .border(2.dp, if (focused) PanelFocus else Color.Transparent, TvShape), contentAlignment = Alignment.Center) {
                            Text(episode.episodeNumber.toString(),
                                Modifier.padding(bottom = if (numbers && (current || !playable)) 17.dp else 0.dp),
                                color = if (focused && numbers) PanelInk else TvPlayerDesign.text,
                                style = tvTextStyle(17, 24, FontWeight.Medium))
                            if (!numbers) catalog.art.forArtwork(episode.card.artwork)?.let {
                                AsyncImage(it.request, contentDescription = null, imageLoader = model.imageLoader,
                                    modifier = Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
                            }
                            MediaProgress(episode.progress, Modifier.align(Alignment.BottomCenter).fillMaxWidth())
                            if (current || !playable) Text(if (current) "正在播放" else "不可播放",
                                Modifier.align(Alignment.BottomStart).padding(4.dp).background(PanelInk, TvShape).padding(horizontal = 5.dp),
                                style = tvTextStyle(12, 17), color = TvPlayerDesign.accent, maxLines = 1)
                        }
                        if (!numbers) Text(label, Modifier.then(if (focused) Modifier.basicMarquee() else Modifier),
                            style = tvTextStyle(if (compact) 13 else 15, 22, FontWeight.Medium),
                            color = if (current) TvPlayerDesign.accent else TvPlayerDesign.text,
                            maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
        }
    }
}
