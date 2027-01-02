package io.github.kkwans.fileway.tv

import android.graphics.drawable.ColorDrawable
import android.view.KeyEvent
import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import io.github.kkwans.nasfilebrowser.player.PlayerState
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.*
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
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
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.tv.material3.*
import io.github.kkwans.fileway.design.R as Art
import io.github.kkwans.fileway.tv.medialibrary.MediaArtworkStyle
import io.github.kkwans.fileway.tv.medialibrary.MediaProgress
import io.github.kkwans.fileway.tv.medialibrary.MediaSurface
import io.github.kkwans.fileway.tv.medialibrary.TvEpisodeCover
import io.github.kkwans.fileway.tv.medialibrary.displayTitle
import io.github.kkwans.fileway.tv.medialibrary.episodeCard
import io.github.kkwans.fileway.tv.medialibrary.statusLabel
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
    val overlaySpec = LocalTvDisplay.current.resolvedOverlaySpec()
    Dialog(onDismissRequest = onBack, properties = DialogProperties(
        usePlatformDefaultWidth = false, decorFitsSystemWindows = false, dismissOnClickOutside = false,
    )) {
        TvTheme(dark = true, media = true) {
            TvApplyDialogBlur(overlaySpec.blurDp)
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
                // Reserve enough reading space above the two landscape cards. At larger fonts
                // or shorter viewports the same action stays available in the shortcut row.
                val episodes = catalog.series && catalog.activeEpisodes.isNotEmpty() &&
                    layout.storyWidth() >= 292.dp * scale &&
                    layout.height - layout.playerVertical * 2 >= 448.dp * scale && catalog.storyError == null
                Column(Modifier.align(Alignment.CenterEnd)
                    .padding(end = layout.playerHorizontal, top = layout.playerVertical, bottom = layout.playerVertical)
                    .width(layout.storyWidth())
                    .tvOverlayGlassSurface(PanelSurface, PanelShape, overlaySpec)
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
                        Spacer(Modifier.height(10.dp))
                        Spacer(Modifier.fillMaxWidth().height(1.dp).background(TvPlayerDesign.divider))
                        Spacer(Modifier.height(10.dp))
                        val showEpisodes = catalog.series && !episodes
                        val episode = if (showEpisodes) catalog.activeEpisode?.episodeNumber else null
                        val width = layout.storyWidth() - StoryPadding * 2
                        val gap = 6.dp
                        val count = if (showEpisodes) 4 else 3
                        val minimum = maxOf(48.dp, 8.dp + 66.dp * scale)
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
        modifier = modifier.heightIn(min = 56.dp).hoverable(interaction).tvTouch(onClick, interaction = interaction)
            .semantics {
                role = Role.Button
                contentDescription = item.label
                stateDescription = item.value
            },
        contentPadding = PaddingValues(horizontal = if (showIcon) 8.dp else 4.dp, vertical = 5.dp),
        shape = ButtonDefaults.shape(TvShape), scale = ButtonDefaults.scale(focusedScale = 1f),
        border = ButtonDefaults.border(focusedBorder = Border.None),
        colors = ButtonDefaults.colors(
            containerColor = if (hovered) TvPlayerDesign.selected else Color.Transparent,
            contentColor = TvPlayerDesign.text, focusedContentColor = PanelInk, focusedContainerColor = PanelFocus,
            pressedContentColor = PanelInk, pressedContainerColor = TvPlayerDesign.accent,
        )) {
        Row(Modifier.fillMaxWidth().clearAndSetSemantics { }, verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            if (showIcon) Icon(painterResource(item.icon), null, Modifier.size(18.dp))
            Column(Modifier.weight(1f), horizontalAlignment = if (showIcon) Alignment.Start else Alignment.CenterHorizontally) {
                Text(item.label, style = tvTextStyle(14, 20), color = LocalContentColor.current.copy(alpha = .78f),
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(item.value, if (reveal) Modifier.basicMarquee() else Modifier,
                    style = StoryValueStyle, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

@Composable
private fun TvCompactPanelPill(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val interaction = remember { MutableInteractionSource() }
    val focused by interaction.collectIsFocusedAsState()
    val hovered by interaction.collectIsHoveredAsState()
    Button(
        onClick = onClick,
        interactionSource = interaction,
        modifier = modifier
            .heightIn(min = 34.dp)
            .border(
                when {
                    focused -> 1.5.dp
                    selected -> 1.dp
                    else -> .75.dp
                },
                when {
                    focused -> PanelFocus
                    selected -> TvPlayerDesign.accent.copy(alpha = .6f)
                    else -> Color.White.copy(alpha = .10f)
                },
                CircleShape,
            )
            .hoverable(interaction)
            .tvTouch(onClick, interaction = interaction)
            .semantics { this.selected = selected },
        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 5.dp),
        shape = ButtonDefaults.shape(CircleShape),
        scale = ButtonDefaults.scale(focusedScale = 1f),
        border = ButtonDefaults.border(focusedBorder = Border.None),
        colors = ButtonDefaults.colors(
            containerColor = when {
                selected -> TvPlayerDesign.selected
                hovered -> TvPlayerDesign.raised
                else -> Color(0x22FFFFFF)
            },
            contentColor = if (selected) TvPlayerDesign.accent else TvPlayerDesign.text.copy(alpha = .85f),
            focusedContainerColor = if (selected) TvPlayerDesign.selected else TvPlayerDesign.raised,
            focusedContentColor = PanelFocus,
            pressedContainerColor = TvPlayerDesign.accent,
            pressedContentColor = PanelInk,
        ),
    ) {
        Text(
            label,
            style = tvTextStyle(13.5f, 18f, if (selected || focused) FontWeight.SemiBold else FontWeight.Medium),
            maxLines = 1,
            softWrap = false,
        )
    }
}

@Composable
private fun CatalogStatus(
    error: String?, loading: Boolean, retry: () -> Unit, modifier: Modifier = Modifier, switching: Boolean = false,
) {
    if (error != null) {
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(error, Modifier.weight(1f), style = tvTextStyle(15, 22), color = Color(0xFFFFC1BA))
            TvCompactPanelPill("重试", false, retry, modifier)
        }
    } else if (delayedBusy(loading || switching)) {
        TvLoadingLabel(
            if (switching) "正在切换分集" else "正在读取影视资料",
            inline = true,
        )
    }
}

internal enum class TvSpecTone { RESOLUTION_4K, RESOLUTION_HD, HDR_DV, HDR_WARM, SDR, ORIGIN, CODEC, ACTIVE }
internal data class TvSpecBadge(val label: String, val tone: TvSpecTone)

private val Spec4kRegex = Regex("(?i)(?:^|[^0-9])(2160p|4k|uhd)(?:[^0-9a-z]|$)")
private val Spec2kRegex = Regex("(?i)(?:^|[^0-9])(1440p|2k)(?:[^0-9a-z]|$)")
private val Spec1080Regex = Regex("(?i)(?:^|[^0-9])1080[pi](?:[^0-9a-z]|$)")
private val Spec720Regex = Regex("(?i)(?:^|[^0-9])720p(?:[^0-9a-z]|$)")
private val SpecDvRegex = Regex("(?i)(?:^|[^a-z0-9])(dolby[ ._-]?vision|dovi|dv)(?:[^a-z0-9]|$)")
private val SpecHlgRegex = Regex("(?i)(?:^|[^a-z0-9])hlg(?:[^a-z0-9]|$)")
private val SpecHdrRegex = Regex("(?i)(?:^|[^a-z0-9])hdr(?:[^a-z0-9]|$)")
private val SpecHevcRegex = Regex("(?i)(hevc|h\\.?265|x265)")
private val SpecAvcRegex = Regex("(?i)(avc|h\\.?264|x264)")
private val SpecAv1Regex = Regex("(?i)(?:^|[^a-z0-9])av1(?:[^a-z0-9]|$)")

internal fun tvSourceSpecBadges(
    source: MediaCatalogVariant,
    isCurrent: Boolean,
    player: PlayerState? = null,
): List<TvSpecBadge> {
    val badges = mutableListOf<TvSpecBadge>()
    val seen = mutableSetOf<String>()
    fun add(label: String?, tone: TvSpecTone) {
        val clean = label?.trim()?.takeIf { it.isNotEmpty() } ?: return
        if (seen.add(clean.lowercase())) badges += TvSpecBadge(clean, tone)
    }

    // 1. Origin
    val originLabel = source.sourceLabel.trim().ifBlank {
        when (source.sourceKind) {
            MediaCatalogSourceKind.SERVER -> "本地来源"
            MediaCatalogSourceKind.CLOUD -> "云盘来源"
            MediaCatalogSourceKind.NETWORK -> "网络来源"
            MediaCatalogSourceKind.UNKNOWN -> "片源"
        }
    }
    add(originLabel, TvSpecTone.ORIGIN)

    val combined = "${source.editionName} ${source.displayName}"
    val lower = combined.lowercase()

    // 2. Resolution
    val rawRes = source.resolution?.trim()?.lowercase()?.replace('×', 'x').orEmpty()
    val resLabel: String? = when {
        rawRes.contains("2160") || rawRes.contains("3840") || rawRes.contains("4096") || rawRes == "4k" -> "4K"
        rawRes.contains("1440") || rawRes.contains("2560") || rawRes == "2k" -> "2K"
        rawRes.contains("1080") -> "1080P"
        rawRes.contains("720") -> "720P"
        isCurrent && player != null && player.width > 0 -> when {
            player.width >= 3800 || player.height >= 2100 -> "4K"
            player.width >= 2500 || player.height >= 1400 -> "2K"
            player.width >= 1800 || player.height >= 1000 -> "1080P"
            player.width >= 1200 || player.height >= 700 -> "720P"
            else -> "${player.width}×${player.height}"
        }
        Spec4kRegex.containsMatchIn(lower) -> "4K"
        Spec2kRegex.containsMatchIn(lower) -> "2K"
        Spec1080Regex.containsMatchIn(lower) -> "1080P"
        Spec720Regex.containsMatchIn(lower) -> "720P"
        else -> null
    }
    if (resLabel != null) {
        add(resLabel, if (resLabel == "4K") TvSpecTone.RESOLUTION_4K else TvSpecTone.RESOLUTION_HD)
    }

    // 3. HDR / Dynamic Range
    val playerDr = if (isCurrent && player != null) player.sourceDynamicRange.trim().lowercase() else ""
    when {
        playerDr.contains("dolby") || playerDr == "dv" || playerDr == "dovi" -> add("Dolby Vision", TvSpecTone.HDR_DV)
        playerDr.contains("hdr10+") -> add("HDR10+", TvSpecTone.HDR_WARM)
        playerDr == "pq" || playerDr.contains("hdr10") -> add("HDR10", TvSpecTone.HDR_WARM)
        playerDr == "hlg" -> add("HLG", TvSpecTone.HDR_WARM)
        playerDr == "sdr" -> add("SDR", TvSpecTone.SDR)
        SpecDvRegex.containsMatchIn(lower) -> add("Dolby Vision", TvSpecTone.HDR_DV)
        lower.contains("hdr10+") -> add("HDR10+", TvSpecTone.HDR_WARM)
        lower.contains("hdr10") -> add("HDR10", TvSpecTone.HDR_WARM)
        SpecHlgRegex.containsMatchIn(lower) -> add("HLG", TvSpecTone.HDR_WARM)
        SpecHdrRegex.containsMatchIn(lower) -> add("HDR", TvSpecTone.HDR_WARM)
        isCurrent -> add("SDR", TvSpecTone.SDR)
    }

    // 4. Video / Audio Codec (up to 2 concise badges)
    val codecBadges = mutableListOf<String>()
    val pCodec = if (isCurrent && player != null) player.sourceVideoCodec.trim().lowercase() else ""
    when {
        pCodec.contains("hevc") || pCodec.contains("h265") || pCodec.contains("h.265") -> codecBadges += "HEVC"
        pCodec.contains("avc") || pCodec.contains("h264") || pCodec.contains("h.264") -> codecBadges += "H.264"
        pCodec.contains("av01") || pCodec.contains("av1") -> codecBadges += "AV1"
        SpecHevcRegex.containsMatchIn(lower) -> codecBadges += "HEVC"
        SpecAvcRegex.containsMatchIn(lower) -> codecBadges += "H.264"
        SpecAv1Regex.containsMatchIn(lower) -> codecBadges += "AV1"
    }
    when {
        lower.contains("10bit") || lower.contains("10-bit") -> codecBadges += "10-bit"
        lower.contains("atmos") -> codecBadges += "Atmos"
        lower.contains("dts-hd") || lower.contains("dtshd") -> codecBadges += "DTS-HD"
        lower.contains("truehd") -> codecBadges += "TrueHD"
    }
    codecBadges.take(2).forEach { add(it, TvSpecTone.CODEC) }
    return badges
}

@Composable
private fun TvSpecBadgePill(badge: TvSpecBadge) {
    val (bg, border, fg) = when (badge.tone) {
        TvSpecTone.RESOLUTION_4K -> Triple(Color(0x33F2C45A), Color(0x88F2C45A), Color(0xFFF6D78A))
        TvSpecTone.RESOLUTION_HD -> Triple(Color(0x2856C7D6), Color(0x6656C7D6), Color(0xFF9DE6F0))
        TvSpecTone.HDR_DV -> Triple(Color(0x33A78BFA), Color(0x78A78BFA), Color(0xFFD6C8FF))
        TvSpecTone.HDR_WARM -> Triple(Color(0x33FB923C), Color(0x78FB923C), Color(0xFFFED0A8))
        TvSpecTone.SDR -> Triple(Color(0x22FFFFFF), Color(0x38FFFFFF), Color(0xFFD1DCDB))
        TvSpecTone.ORIGIN -> Triple(Color(0x26FFFFFF), Color(0x45FFFFFF), TvPlayerDesign.text.copy(alpha = .92f))
        TvSpecTone.CODEC -> Triple(Color(0x1EFFFFFF), Color(0x2EFFFFFF), Color(0xFFD3DFDE))
        TvSpecTone.ACTIVE -> Triple(TvPlayerDesign.accent.copy(alpha = .22f), TvPlayerDesign.accent.copy(alpha = .60f), TvPlayerDesign.accent)
    }
    val shape = RoundedCornerShape(6.dp)
    Box(
        Modifier.clip(shape)
            .background(bg)
            .border(.75.dp, border, shape)
            .padding(horizontal = 7.dp, vertical = 2.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            badge.label,
            style = tvTextStyle(11.5f, 15f, FontWeight.Medium),
            color = fg,
            maxLines = 1,
        )
    }
}

@Composable
private fun TvSourceSpecCard(
    source: MediaCatalogVariant,
    current: Boolean,
    player: PlayerState,
    onClick: () -> Unit,
    modifier: Modifier,
) {
    val interaction = remember { MutableInteractionSource() }
    val focused by interaction.collectIsFocusedAsState()
    val hovered by interaction.collectIsHoveredAsState()
    val enabled = source.available
    val shape = RoundedCornerShape(12.dp)
    val reason = when (source.availability) {
        MediaCatalogSourceAvailability.AVAILABLE -> null
        MediaCatalogSourceAvailability.MISSING -> "文件缺失"
        MediaCatalogSourceAvailability.OFFLINE -> "来源离线"
        MediaCatalogSourceAvailability.CHANGED -> "文件已变化，需要重新核对"
        MediaCatalogSourceAvailability.UNVERIFIED -> "文件身份尚未验证"
        MediaCatalogSourceAvailability.DENIED -> "当前账号无权访问此片源"
        else -> "片源暂时不可用"
    }
    val badges = remember(source, current, player.width, player.height, player.sourceDynamicRange, player.sourceVideoCodec) {
        tvSourceSpecBadges(source, current, player)
    }
    val sizeLabel = source.size.takeIf { it > 0 }?.let(::tvSize)
    val bg = when {
        focused -> Color(0xFF1A3633)
        hovered -> Color(0x66172B2E)
        current -> Color(0x5A122826)
        else -> Color(0x52101F23)
    }
    val borderColor = when {
        focused -> PanelFocus
        current -> TvPlayerDesign.accent.copy(alpha = .52f)
        else -> Color.White.copy(alpha = .09f)
    }
    Surface(
        onClick = onClick,
        enabled = enabled,
        interactionSource = interaction,
        modifier = modifier.heightIn(min = 84.dp)
            .border(if (focused) 2.dp else .75.dp, borderColor, shape)
            .hoverable(interaction, enabled = enabled)
            .tvTouch(onClick, enabled = enabled, interaction = interaction),
        shape = ClickableSurfaceDefaults.shape(shape),
        scale = ClickableSurfaceDefaults.scale(focusedScale = 1f, pressedScale = 1f),
        border = ClickableSurfaceDefaults.border(focusedBorder = Border.None),
        colors = ClickableSurfaceDefaults.colors(
            containerColor = bg,
            contentColor = TvPlayerDesign.text,
            focusedContainerColor = TvPlayerDesign.selected,
            focusedContentColor = TvPlayerDesign.text,
            pressedContainerColor = TvPlayerDesign.raised,
            pressedContentColor = TvPlayerDesign.text,
            disabledContainerColor = Color(0x360C1618),
            disabledContentColor = TvPlayerDesign.muted,
        ),
    ) {
        Column(
            Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                FlowRow(
                    Modifier.weight(1f),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(5.dp),
                ) {
                    if (current) TvSpecBadgePill(TvSpecBadge("正在播放", TvSpecTone.ACTIVE))
                    badges.forEach { TvSpecBadgePill(it) }
                }
                if (sizeLabel != null) {
                    Text(
                        sizeLabel,
                        style = tvTextStyle(16f, 20f, FontWeight.Medium).copy(fontFeatureSettings = "tnum"),
                        color = if (focused || current) TvPlayerDesign.accent else TvPlayerDesign.text,
                        maxLines = 1,
                    )
                }
            }
            Text(
                source.displayName,
                Modifier.fillMaxWidth().then(if (focused && !LocalTvMotion.current.reduced) Modifier.basicMarquee() else Modifier),
                style = tvTextStyle(14.5f, 20f, FontWeight.Medium),
                color = if (!enabled) TvPlayerDesign.muted else if (focused) Color.White else TvPlayerDesign.text.copy(alpha = .92f),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            val detail = listOfNotNull(reason, source.editionName.takeIf { it.isNotBlank() && !source.displayName.contains(it, ignoreCase = true) })
                .joinToString(" · ")
            if (detail.isNotBlank()) {
                Text(
                    detail,
                    style = tvTextStyle(12f, 16f),
                    color = if (reason != null) Color(0xFFFFC1BA) else TvPlayerDesign.secondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
internal fun ColumnScope.TvPlayerSources(
    catalog: TvPlayerCatalog,
    player: PlayerState,
    focus: TvPlayerPanelFocus,
    onBack: () -> Unit,
) {
    LaunchedEffect(catalog, catalog.accessible) {
        if (catalog.accessible) catalog.loadSources()
    }
    val retry = {
        focus.retarget(null)
        if (catalog.accessible) catalog.loadSources(refresh = true) else catalog.reload()
    }
    val cardShape = RoundedCornerShape(14.dp)
    if (!catalog.sourcesLoaded) {
        Box(
            Modifier.weight(1f).fillMaxWidth().clip(cardShape).background(Color(0x45122024))
                .border(.75.dp, Color.White.copy(alpha = .09f), cardShape).padding(16.dp),
            contentAlignment = Alignment.Center,
        ) {
            CatalogStatus(catalog.sourceError, catalog.sourcesLoading || catalog.loading, retry, focus.target("retry", true))
        }
        return
    }
    val distinctSources = catalog.sources.distinctBy(::tvVariantKey)
    val reloadFocus = remember { FocusRequester() }
    val scale = LocalDensity.current.fontScale.coerceAtLeast(1f)
    val preferred = focus.initialKey?.takeIf { key ->
        key == "reload" || distinctSources.any { tvVariantKey(it) == key }
    } ?: distinctSources.firstOrNull { catalog.isCurrent(it) }?.let(::tvVariantKey)
        ?: distinctSources.firstOrNull { it.available }?.let(::tvVariantKey)
        ?: "reload"
    Column(
        Modifier.weight(1f).fillMaxWidth().clip(cardShape).background(Color(0x45122024))
            .border(.75.dp, Color.White.copy(alpha = .09f), cardShape)
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text("可选片源", style = tvTextStyle(12f, 16f, FontWeight.Medium), color = TvPlayerDesign.accent.copy(alpha = .85f))
            Text("共 ${distinctSources.size} 个", Modifier.weight(1f),
                style = tvTextStyle(12f, 16f), color = TvPlayerDesign.secondary)
            TvCompactPanelPill(
                "刷新",
                false,
                retry,
                focus.target("reload", preferred == "reload",
                    Modifier.focusRequester(reloadFocus).focusProperties { up = focus.header }),
            )
        }
        if (distinctSources.none { it.available }) {
            Text("暂无可播放片源", style = tvTextStyle(14.5f, 20f), color = TvPlayerDesign.secondary)
        }
        BoxWithConstraints(Modifier.weight(1f).fillMaxWidth()) {
            val cols = if (distinctSources.size >= 2 && maxWidth >= 560.dp * scale) 2 else 1
            val gap = 12.dp
            Column(
                Modifier.fillMaxSize().verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(gap),
            ) {
                distinctSources.chunked(cols).forEachIndexed { rowIndex, row ->
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(gap)) {
                        row.forEachIndexed { colIndex, source ->
                            val key = tvVariantKey(source)
                            val current = catalog.isCurrent(source)
                            TvSourceSpecCard(
                                source = source,
                                current = current,
                                player = player,
                                onClick = { if (current) onBack() else catalog.selectSource(source) },
                                modifier = focus.target(
                                    key,
                                    preferred == key,
                                    Modifier.weight(1f).focusProperties {
                                        if (rowIndex == 0) up = reloadFocus
                                        if (colIndex == 0) left = FocusRequester.Cancel
                                        if (colIndex == row.lastIndex) right = FocusRequester.Cancel
                                    },
                                ),
                            )
                        }
                        if (row.size < cols) repeat(cols - row.size) { Spacer(Modifier.weight(1f)) }
                    }
                }
            }
        }
    }
}

@Composable
internal fun ColumnScope.TvPlayerEpisodes(model: TvModel, catalog: TvPlayerCatalog, focus: TvPlayerPanelFocus, onBack: () -> Unit) {
    val interfaceState by model.state.collectAsStateWithLifecycle()
    val numbers = interfaceState.display.playerEpisodeNumberMode
    val seasonFocus = remember { FocusRequester() }
    val season = catalog.preview
    val episodes = catalog.episodes
    val hasPlayable = remember(episodes, catalog) {
        episodes.any { it.ref == catalog.variant.ref || it.card.actions.can(MediaCatalogAction.PLAY) }
    }
    val emptySeason = !catalog.loading && catalog.episodeError == null && !hasPlayable
    val retry = {
        focus.retarget(null)
        catalog.retryEpisodes()
    }
    fun enterEpisodes() = focus.retarget(season?.ref?.itemId?.let(catalog::episodeAnchor))
    val toggleFocus = remember { FocusRequester() }
    val showSeasonPills = catalog.seasons.size > 1
    TvPanelViewModeBar(
        leading = {
            if (showSeasonPills) {
                Row(
                    Modifier.weight(1f).horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    catalog.seasons.forEach { item ->
                        val current = season == item
                        val key = "season/${item.ref.itemId}"
                        TvCompactPanelPill(
                            item.label,
                            current,
                            {
                                if (current && episodes.isNotEmpty()) {
                                    if (!emptySeason) enterEpisodes()
                                } else catalog.previewSeason(item)
                            },
                            focus.target(
                                key,
                                focus.initialKey == key || (emptySeason && current &&
                                    (focus.initialKey != "episode-mode" || episodes.isEmpty()) &&
                                    focus.initialKey?.startsWith("season/") != true && focus.initialKey?.startsWith("header/") != true),
                                if (current) Modifier.focusRequester(seasonFocus) else Modifier,
                            ).focusProperties { up = focus.header },
                        )
                    }
                }
            } else {
                Spacer(Modifier.weight(1f))
            }
            if (catalog.episodeError != null && episodes.isNotEmpty()) {
                CatalogStatus(catalog.episodeError, false, retry, focus.target("retry", focus.initialKey == "retry"))
            } else {
                val status = when {
                    emptySeason -> "本季暂无可播放分集"
                    delayedBusy(catalog.switching) -> "正在切换分集…"
                    else -> "共 ${episodes.size} 集"
                }
                Text(
                    status,
                    style = tvTextStyle(13f, 17f, FontWeight.Medium).copy(fontFeatureSettings = "tnum"),
                    color = TvPlayerDesign.secondary,
                    maxLines = 1,
                )
            }
            Box(Modifier.width(1.dp).height(14.dp).background(Color.White.copy(alpha = .16f)))
        },
        firstLabel = "剧照",
        secondLabel = "数字",
        secondActive = numbers,
        onSelectSecond = { model.setPlayerEpisodeNumberMode(it) },
        toggleKey = "episode-mode",
        toggleRequester = toggleFocus,
        focus = focus,
        modifier = Modifier.padding(bottom = 10.dp),
    )
    if (episodes.isEmpty()) {
        Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
            when {
                catalog.episodeError != null || catalog.loading || catalog.switching ->
                    CatalogStatus(catalog.episodeError, catalog.loading, retry, focus.target("retry", true), switching = catalog.switching)
                emptySeason -> Text("本季暂无分集", style = tvTextStyle(15.5f, 22f), color = TvPlayerDesign.secondary)
            }
        }
    } else key(season?.ref?.itemId, numbers) {
        EpisodeStrip(model, catalog, episodes, focus, numbers, onBack, if (showSeasonPills) seasonFocus else toggleFocus)
    }
}

@Composable
private fun EpisodeStrip(
    model: TvModel, catalog: TvPlayerCatalog, episodes: List<MediaCatalogEpisode>,
    focus: TvPlayerPanelFocus?, numbers: Boolean, onBack: () -> Unit, season: FocusRequester? = null,
) {
    if (episodes.isEmpty()) return
    val compact = focus == null
    val initialKey = focus?.initialKey
    val pending = focus?.pending == true
    val active = remember(episodes, catalog) { episodes.indexOfFirst { it.ref == catalog.variant.ref } }
    val preferred = remember(episodes, catalog, initialKey, compact, active) {
        val anchor = if (compact) null else catalog.episodeAnchor(episodes.first().seasonId)
        fun indexOf(id: String?) = id?.let {
            episodes.indexOfFirst { it.ref.itemId == id &&
                (it.ref == catalog.variant.ref || it.card.actions.can(MediaCatalogAction.PLAY)) }.takeIf { it >= 0 }
        }
        indexOf(anchor) ?: indexOf(initialKey) ?: active.takeIf { it >= 0 }
            ?: episodes.indexOfFirst { it.card.actions.can(MediaCatalogAction.PLAY) }.coerceAtLeast(0)
    }
    val enterStrip = initialKey?.startsWith("header/") != true && initialKey?.startsWith("season/") != true &&
        initialKey != "episode-mode" && !(initialKey == "retry" && catalog.episodeError != null)
    val start = (preferred - if (compact) 0 else 1).coerceAtLeast(0)
    val list = rememberLazyListState(start)
    LaunchedEffect(list, pending, preferred, enterStrip) {
        if (pending && enterStrip && list.layoutInfo.visibleItemsInfo.none { it.index == preferred }) list.scrollToItem(start)
    }
    val motion = LocalTvMotion.current
    val fontScale = LocalDensity.current.fontScale
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val gap = if (numbers) 12.dp else 15.dp
        val edge = if (numbers) 8.dp else 11.dp
        val vertical = 8.dp
        val columns = when {
            numbers -> (maxWidth / (86.dp * fontScale)).toInt().coerceIn(3, 8)
            compact -> 2
            else -> (maxWidth / (178.dp * fontScale)).toInt().coerceIn(2, 4)
        }
        val slot = ((maxWidth - edge * 2 - gap * (columns - 1)) / columns).coerceAtLeast(64.dp)
        val titleSpace = 6.dp + 23.dp * fontScale
        val width = if (numbers) slot else minOf(slot, (maxHeight - vertical * 2 - titleSpace).coerceAtLeast(50.dp) * (16f / 9f))
        LazyRow(Modifier.fillMaxWidth().focusGroup(), state = list,
            contentPadding = PaddingValues(horizontal = edge, vertical = vertical),
            horizontalArrangement = Arrangement.spacedBy(gap)) {
            itemsIndexed(episodes, key = { _, item -> item.ref.itemId },
                contentType = { _, _ -> if (numbers) "number" else "episode" }) { index, episode ->
                val current = index == active
                val card = remember(episode, catalog.art, numbers) { catalog.art.episodeCard(episode, withImage = !numbers) }
                val enabled = current || card.canPlay
                val title = card.displayTitle()
                val badge = card.statusLabel(current)
                val description = listOfNotNull(title, badge, card.extentLabel).joinToString("，")
                val target = focus?.target(episode.ref.itemId, enterStrip && enabled && index == preferred) ?: Modifier
                var focused by remember { mutableStateOf(false) }
                Column(Modifier.width(width), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    MediaSurface({ if (current) onBack() else { if (!compact) onBack(); catalog.selectEpisode(episode) } },
                        target.fillMaxWidth().then(if (numbers) Modifier.heightIn(min = 62.dp) else Modifier.aspectRatio(16f / 9f))
                            .onFocusChanged {
                                focused = it.isFocused
                                if (it.isFocused && !compact && !pending) catalog.rememberEpisode(episode)
                            }
                            .focusProperties { canFocus = enabled; if (season != null) up = season }
                            .semantics { contentDescription = description },
                        enabled = enabled, selected = current, artworkStyle = MediaArtworkStyle.Detail, usePosterFrame = true,
                        container = if (numbers && focused) PanelFocus else TvPlayerDesign.raised,
                        selectionContainer = !focused) {
                        if (numbers) {
                            Column(Modifier.fillMaxWidth().heightIn(min = 62.dp).padding(4.dp),
                                horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                                Text(episode.episodeNumber.toString(), style = tvTextStyle(19, 26, FontWeight.Medium),
                                    color = if (focused) PanelInk else TvPlayerDesign.text, maxLines = 1)
                                if (badge != null) Text(badge, style = tvTextStyle(14, 20),
                                    color = if (focused) PanelInk else TvPlayerDesign.accent,
                                    maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                        } else TvEpisodeCover(card, model.imageLoader, Modifier.fillMaxSize(), badge = badge,
                            showNumber = title != card.numberLabel, showExtent = !compact)
                        val bar = Modifier.align(Alignment.BottomCenter).fillMaxWidth()
                        if (current) {
                            if (episode.playback?.mode == MediaCatalogPlaybackMode.SINGLE &&
                                episode.playback?.independentStart == true) PlayingEpisodeProgress(model, bar)
                        } else MediaProgress(card.progress, bar)
                    }
                    if (!numbers) Text(title.removePrefix(card.numberLabel + " · "),
                        Modifier.fillMaxWidth().then(if (focused && !motion.reduced) Modifier.basicMarquee() else Modifier),
                        style = tvTextStyle(if (compact) 15 else 16, 23, FontWeight.Medium),
                        color = if (current || focused) TvPlayerDesign.accent else TvPlayerDesign.text,
                        maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
        }
    }
}

@Composable
private fun PlayingEpisodeProgress(model: TvModel, modifier: Modifier) {
    // Observe the original timeline only for the visible playing item. A checkpoint from
    // another edition must never replace a missing or as-yet unknown duration.
    val player by model.media.player.state.collectAsStateWithLifecycle()
    if (player.durationMs > 0 && player.positionMs > 0) {
        MediaProgress((player.positionMs.toFloat() / player.durationMs).coerceAtMost(1f), modifier)
    }
}
