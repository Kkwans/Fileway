package io.github.kkwans.fileway.tv

import androidx.compose.foundation.background
import androidx.compose.foundation.basicMarquee
import androidx.compose.foundation.border
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.tv.material3.*
import io.github.kkwans.fileway.design.R as Art
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.withTimeout
import java.util.Locale

internal data class TvSubtitleTile(
    val key: String,
    val title: String,
    val detail: String? = null,
    val badge: String? = null,
    val icon: Int? = null,
    val directory: Boolean = false,
    val selected: Boolean = false,
    val enabled: Boolean = true,
    val action: () -> Unit,
)

private fun subtitleExtBadge(name: String): String? {
    val ext = name.substringAfterLast('.', "").uppercase(Locale.ROOT)
    return ext.takeIf { it in setOf("ASS", "SSA", "SRT", "SUP", "VTT", "SUB", "LRC", "SMI") }
}

private fun subtitleBadgeColors(ext: String): Pair<Color, Color> = when (ext) {
    "ASS", "SSA" -> Color(0x2E7C6EF2) to Color(0xFFD5D0FF)
    "SRT", "VTT" -> Color(0x2E4CD99A) to Color(0xFFA8F5D2)
    "SUP", "SUB" -> Color(0x2EF2B84B) to Color(0xFFFFDF9B)
    else -> Color(0x26FFFFFF) to TvPlayerDesign.secondary
}

@Composable
private fun TvSubtitleHeaderBar(
    title: String,
    pathLabel: String?,
    countLabel: String?,
    backLabel: String,
    onHeaderBack: () -> Unit,
    backRequester: FocusRequester,
    downTarget: FocusRequester?,
    focus: TvPlayerPanelFocus,
    trailingAction: (@Composable () -> Unit)? = null,
) {
    val backInteraction = remember { MutableInteractionSource() }
    val backFocused by backInteraction.collectIsFocusedAsState()
    Row(
        Modifier.fillMaxWidth().heightIn(min = 38.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Surface(
            onClick = onHeaderBack,
            interactionSource = backInteraction,
            shape = ClickableSurfaceDefaults.shape(CircleShape),
            scale = ClickableSurfaceDefaults.scale(focusedScale = 1f, pressedScale = 1f),
            border = ClickableSurfaceDefaults.border(focusedBorder = Border.None),
            colors = ClickableSurfaceDefaults.colors(
                containerColor = Color(0x28FFFFFF),
                contentColor = TvPlayerDesign.text,
                focusedContainerColor = TvPlayerDesign.selected,
                focusedContentColor = PanelFocus,
            ),
            modifier = focus.target(
                "back",
                downTarget == null,
                Modifier.heightIn(min = 34.dp)
                    .focusRequester(backRequester)
                    .border(
                        if (backFocused) 2.dp else .75.dp,
                        if (backFocused) PanelFocus else Color.White.copy(alpha = .12f),
                        CircleShape,
                    )
                    .focusProperties {
                        if (focus.hasSection) left = focus.section
                        up = focus.header
                        down = downTarget ?: FocusRequester.Cancel
                    }
                    .tvTouch(onHeaderBack, interaction = backInteraction),
            ),
        ) {
            Row(
                Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(5.dp),
            ) {
                Icon(painterResource(Art.drawable.fileway_ic_arrow_back), null, Modifier.size(16.dp))
                Text(backLabel, style = tvTextStyle(13, 18, FontWeight.Medium), maxLines = 1)
            }
        }
        Text(title, style = tvTextStyle(16, 22, FontWeight.SemiBold), color = TvPlayerDesign.text, maxLines = 1)
        if (!pathLabel.isNullOrBlank()) {
            Box(Modifier.width(1.dp).height(14.dp).background(Color.White.copy(alpha = .16f)))
            Box(Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
                Text(
                    pathLabel,
                    style = tvTextStyle(13, 18),
                    color = TvPlayerDesign.secondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        } else {
            Spacer(Modifier.weight(1f))
        }
        countLabel?.takeIf(String::isNotBlank)?.let { count ->
            Text(count, style = tvTextStyle(12.5f, 17f).copy(fontFeatureSettings = "tnum"),
                color = TvPlayerDesign.muted, maxLines = 1)
        }
        trailingAction?.invoke()
    }
}

@Composable
internal fun TvSubtitleBrowserGrid(
    title: String,
    pathLabel: String?,
    countLabel: String?,
    tiles: List<TvSubtitleTile>,
    focus: TvPlayerPanelFocus,
    onBack: () -> Unit,
    statusText: String? = null,
    errorText: String? = null,
    emptyText: String? = null,
    loading: Boolean = false,
    backLabel: String = "返回",
    onRetry: (() -> Unit)? = null,
    trailingAction: (@Composable () -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    val density = LocalDensity.current
    val scale = density.fontScale.coerceAtLeast(1f)
    val backRequester = remember { FocusRequester() }
    val retryRequester = remember { FocusRequester() }
    val keys = tiles.map { it.key }
    val requesters = remember(keys) { keys.associateWith { FocusRequester() } }
    val activeKeys = tiles.filter { it.enabled }.map { it.key }.toSet()
    val preferred = focus.initialKey?.takeIf { it in activeKeys }
        ?: tiles.firstOrNull { it.enabled && it.selected }?.key
        ?: tiles.firstOrNull { it.enabled }?.key

    val cardShape = RoundedCornerShape(14.dp)
    val cardBg = Color(0x45122024)
    val cardBorder = Color.White.copy(alpha = .09f)
    BoxWithConstraints(
        modifier.fillMaxSize()
            .clip(cardShape)
            .background(cardBg)
            .border(.75.dp, cardBorder, cardShape)
            .padding(horizontal = 14.dp, vertical = 12.dp),
    ) {
        val textMeasurer = androidx.compose.ui.text.rememberTextMeasurer()
        val columns = remember(tiles, maxWidth, scale, textMeasurer) {
            val baseCols = if (maxWidth >= 780.dp * scale) 3 else 2
            if (tiles.isEmpty()) baseCols else {
                val style = tvTextStyle(13.5f, 18f, FontWeight.Medium)
                val widths = tiles.take(24).map { tile ->
                    with(density) {
                        textMeasurer.measure(androidx.compose.ui.text.AnnotatedString(tile.title), style, softWrap = false, maxLines = 1).size.width.toDp()
                    }
                }.sorted()
                val p80 = widths[(widths.lastIndex * 0.8f).toInt().coerceIn(widths.indices)]
                val tileNeed = p80 + 72.dp
                ((maxWidth + 8.dp) / (tileNeed + 8.dp)).toInt().coerceIn(2, 5)
            }
        }
        val scroll = rememberScrollState()
        fun req(index: Int): FocusRequester? =
            tiles.getOrNull(index)?.takeIf { it.enabled }?.key?.let(requesters::get)
        val firstDown = when {
            errorText != null && tiles.isEmpty() && onRetry != null -> retryRequester
            else -> req(0)
        }

        Column(Modifier.fillMaxSize().focusGroup(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            TvSubtitleHeaderBar(
                title = title,
                pathLabel = pathLabel,
                countLabel = countLabel,
                backLabel = backLabel,
                onHeaderBack = onBack,
                backRequester = backRequester,
                downTarget = firstDown,
                focus = focus,
                trailingAction = trailingAction,
            )

            // Non-empty notices only (never duplicate loading text above an empty grid)
            if (tiles.isNotEmpty() && (errorText != null || statusText != null)) {
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                    errorText?.let {
                        Text(it, style = tvTextStyle(13, 18), color = Color(0xFFFFB4AB), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    statusText?.let {
                        Text(it, style = tvTextStyle(13, 18), color = TvPlayerDesign.secondary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
            }

            when {
                loading && tiles.isEmpty() -> {
                    Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                        if (delayedBusy(true)) {
                            Row(
                                Modifier.clip(RoundedCornerShape(14.dp))
                                    .background(Color(0xD8112227))
                                    .border(.75.dp, TvPlayerDesign.accent.copy(alpha = .32f), RoundedCornerShape(14.dp))
                                    .padding(horizontal = 20.dp, vertical = 14.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(12.dp),
                            ) {
                                TvWaitArc(Modifier.size(20.dp))
                                Text(
                                    statusText ?: "正在读取目录…",
                                    style = tvTextStyle(14.5f, 20f, FontWeight.Medium),
                                    color = TvPlayerDesign.text,
                                    maxLines = 1,
                                )
                            }
                        }
                    }
                }
                errorText != null && tiles.isEmpty() -> {
                    Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            Text(
                                errorText,
                                style = tvTextStyle(14.5f, 20f),
                                color = Color(0xFFFFB4AB),
                                textAlign = TextAlign.Center,
                            )
                            if (onRetry != null) {
                                val retryInteraction = remember { MutableInteractionSource() }
                                val retryFocused by retryInteraction.collectIsFocusedAsState()
                                Button(
                                    onClick = onRetry,
                                    interactionSource = retryInteraction,
                                    shape = ButtonDefaults.shape(CircleShape),
                                    scale = ButtonDefaults.scale(focusedScale = 1f),
                                    border = ButtonDefaults.border(focusedBorder = Border.None),
                                    contentPadding = PaddingValues(horizontal = 20.dp, vertical = 8.dp),
                                    colors = ButtonDefaults.colors(
                                        containerColor = TvPlayerDesign.selected,
                                        contentColor = TvPlayerDesign.accent,
                                        focusedContainerColor = PanelFocus,
                                        focusedContentColor = PanelInk,
                                    ),
                                    modifier = focus.target(
                                        "retry",
                                        true,
                                        Modifier.heightIn(min = 38.dp)
                                            .focusRequester(retryRequester)
                                            .focusProperties { up = backRequester }
                                            .border(
                                                if (retryFocused) 2.dp else .75.dp,
                                                if (retryFocused) PanelFocus else TvPlayerDesign.accent.copy(alpha = .5f),
                                                CircleShape,
                                            )
                                            .tvTouch(onRetry, interaction = retryInteraction),
                                    ),
                                ) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                                    ) {
                                        Icon(painterResource(Art.drawable.fileway_ic_refresh), null, Modifier.size(16.dp))
                                        Text("重试", style = tvTextStyle(14, 18, FontWeight.Medium))
                                    }
                                }
                            }
                        }
                    }
                }
                tiles.isEmpty() -> {
                    Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                        Text(emptyText ?: "当前目录为空", style = tvTextStyle(14.5f, 20f), color = TvPlayerDesign.secondary)
                    }
                }
                else -> {
                    Column(
                        Modifier.weight(1f).fillMaxWidth().verticalScroll(scroll),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        tiles.chunked(columns).forEachIndexed { rowIndex, rowTiles ->
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                rowTiles.forEachIndexed { colIndex, tile ->
                                    val idx = rowIndex * columns + colIndex
                                    val tileRequester = requesters.getValue(tile.key)
                                    val minTileHeight = if (tile.detail != null) 58.dp else 50.dp
                                    key(tile.key) {
                                        SubtitleGridTile(
                                            tile = tile,
                                            modifier = focus.target(tile.key, tile.key == preferred,
                                                Modifier.weight(1f).heightIn(min = minTileHeight)
                                                    .focusRequester(tileRequester)
                                                    .focusProperties {
                                                        left = when {
                                                            idx > 0 -> req(idx - 1) ?: backRequester
                                                            focus.hasSection -> focus.section
                                                            else -> req(minOf(columns - 1, tiles.lastIndex)) ?: FocusRequester.Cancel
                                                        }
                                                        right = when {
                                                            idx + 1 < tiles.size -> req(idx + 1) ?: FocusRequester.Cancel
                                                            else -> req(rowIndex * columns) ?: FocusRequester.Cancel
                                                        }
                                                        up = if (rowIndex == 0) backRequester else req(idx - columns) ?: backRequester
                                                        down = req(idx + columns)
                                                            ?: if (rowIndex < (tiles.size - 1) / columns) req(tiles.lastIndex) ?: FocusRequester.Cancel
                                                            else FocusRequester.Cancel
                                                    }),
                                        )
                                    }
                                }
                                if (rowTiles.size < columns) repeat(columns - rowTiles.size) { Spacer(Modifier.weight(1f)) }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SubtitleGridTile(tile: TvSubtitleTile, modifier: Modifier) {
    val interaction = remember { MutableInteractionSource() }
    val focused by interaction.collectIsFocusedAsState()
    val hovered by interaction.collectIsHoveredAsState()
    val shape = RoundedCornerShape(11.dp)
    val badge = tile.badge ?: if (!tile.directory) subtitleExtBadge(tile.title) else null
    val iconRes = tile.icon ?: if (tile.directory) Art.drawable.fileway_ic_folder else null

    Surface(
        onClick = tile.action,
        enabled = tile.enabled,
        interactionSource = interaction,
        shape = ClickableSurfaceDefaults.shape(shape),
        scale = ClickableSurfaceDefaults.scale(focusedScale = 1f, pressedScale = 1f),
        border = ClickableSurfaceDefaults.border(focusedBorder = Border.None),
        colors = ClickableSurfaceDefaults.colors(
            containerColor = when {
                tile.selected -> TvPlayerDesign.selected
                hovered -> Color(0x52172B2E)
                else -> Color(0x3D101F23)
            },
            contentColor = TvPlayerDesign.text,
            focusedContainerColor = TvPlayerDesign.selected,
            focusedContentColor = TvPlayerDesign.text,
            disabledContainerColor = Color(0x20101F23),
            disabledContentColor = TvPlayerDesign.muted,
        ),
        modifier = modifier
            .border(
                if (focused) 2.dp else .75.dp,
                when {
                    focused -> PanelFocus
                    tile.selected -> TvPlayerDesign.accent.copy(alpha = .5f)
                    else -> Color.White.copy(alpha = .09f)
                },
                shape,
            )
            .hoverable(interaction)
            .tvTouch(tile.action, enabled = tile.enabled, interaction = interaction),
    ) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 9.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            if (badge != null) {
                val (bg, fg) = subtitleBadgeColors(badge)
                Box(
                    Modifier.clip(RoundedCornerShape(6.dp)).background(bg)
                        .padding(horizontal = 7.dp, vertical = 3.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(badge, style = tvTextStyle(11, 14, FontWeight.SemiBold), color = fg, maxLines = 1)
                }
            } else if (iconRes != null) {
                Icon(
                    painterResource(iconRes),
                    null,
                    Modifier.size(20.dp),
                    tint = if (focused) PanelFocus else if (tile.directory) TvPlayerDesign.accent else TvPlayerDesign.secondary,
                )
            }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    tile.title,
                    if (focused && !LocalTvMotion.current.reduced) Modifier.basicMarquee() else Modifier,
                    style = tvTextStyle(14, 19, FontWeight.Medium),
                    color = if (focused) PanelFocus else if (tile.selected) TvPlayerDesign.accent else TvPlayerDesign.text,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                tile.detail?.takeIf(String::isNotBlank)?.let { sub ->
                    Text(sub, style = tvTextStyle(12f, 16f), color = TvPlayerDesign.secondary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
            if (tile.selected) {
                Icon(painterResource(Art.drawable.fileway_ic_check), null, Modifier.size(16.dp),
                    tint = if (focused) PanelFocus else TvPlayerDesign.accent)
            } else if (tile.directory) {
                Icon(painterResource(Art.drawable.fileway_ic_expand_more), null,
                    Modifier.size(16.dp).rotate(-90f),
                    tint = if (focused) PanelFocus else TvPlayerDesign.muted)
            }
        }
    }
}

private data class LocalMenuOption(
    val key: String,
    val title: String,
    val description: String,
    val icon: Int,
    val browsable: Boolean = false,
    val enabled: Boolean = true,
    val action: () -> Unit,
)

@Composable
private fun TvLocalSubtitleRootMenu(
    options: List<LocalMenuOption>,
    focus: TvPlayerPanelFocus,
    onBack: () -> Unit,
    statusText: String?,
    errorText: String?,
    loading: Boolean,
    onRetry: (() -> Unit)?,
    modifier: Modifier = Modifier,
) {
    val cardShape = RoundedCornerShape(14.dp)
    val backRequester = remember { FocusRequester() }
    val keys = remember(options) { options.map { it.key } }
    val requesters = remember(keys) { keys.associateWith { FocusRequester() } }
    val activeKeys = options.filter { it.enabled }.map { it.key }.toSet()
    val preferred = focus.initialKey?.takeIf { it in activeKeys } ?: options.firstOrNull { it.enabled }?.key
    val scale = LocalDensity.current.fontScale.coerceAtLeast(1f)
    val scroll = rememberScrollState()

    BoxWithConstraints(
        modifier.fillMaxSize()
            .clip(cardShape)
            .background(Color(0x45122024))
            .border(.75.dp, Color.White.copy(alpha = .09f), cardShape)
            .padding(horizontal = 16.dp, vertical = 12.dp),
    ) {
        val columns = when {
            options.size <= 3 -> options.size.coerceAtLeast(1)
            options.size == 4 -> if (maxWidth >= 760.dp * scale) 4 else 2
            else -> if (maxWidth >= 760.dp * scale) 3 else 2
        }
        val firstDown = options.firstOrNull { it.enabled }?.key?.let(requesters::get)

        Column(Modifier.fillMaxSize().focusGroup(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            TvSubtitleHeaderBar(
                title = "本机字幕",
                pathLabel = "选择来源或授权目录",
                countLabel = null,
                backLabel = "返回",
                onHeaderBack = onBack,
                backRequester = backRequester,
                downTarget = firstDown,
                focus = focus,
            )

            if (errorText != null || statusText != null) {
                Row(
                    Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    errorText?.let {
                        Text(it, style = tvTextStyle(13, 18), color = Color(0xFFFFB4AB), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    statusText?.let {
                        Text(it, style = tvTextStyle(13, 18), color = TvPlayerDesign.secondary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    Spacer(Modifier.weight(1f))
                    if (errorText != null && onRetry != null) {
                        TvSubtitleMiniPill("重试", onRetry)
                    }
                }
            }

            if (options.isEmpty() && loading) {
                Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                    if (delayedBusy(true)) TvLoadingLabel("正在读取本机来源…")
                }
            } else {
                Column(
                    Modifier.weight(1f).fillMaxWidth().verticalScroll(scroll),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    val rows = options.chunked(columns)
                    val cardMinHeight = if (rows.size == 1) 118.dp else 94.dp
                    rows.forEachIndexed { rowIndex, row ->
                        Row(
                            Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            row.forEachIndexed { colIndex, item ->
                                val idx = rowIndex * columns + colIndex
                                val req = requesters.getValue(item.key)
                                key(item.key) {
                                    TvLocalMenuOptionCard(
                                        option = item,
                                        minHeight = cardMinHeight,
                                        modifier = focus.target(
                                            item.key,
                                            item.key == preferred,
                                            Modifier.weight(1f)
                                                .focusRequester(req)
                                                .focusProperties {
                                                    left = when {
                                                        colIndex > 0 -> options.getOrNull(idx - 1)?.key?.let(requesters::get) ?: backRequester
                                                        focus.hasSection -> focus.section
                                                        else -> options.getOrNull((rowIndex * columns + row.lastIndex))?.key?.let(requesters::get) ?: FocusRequester.Cancel
                                                    }
                                                    right = when {
                                                        colIndex < row.lastIndex -> options.getOrNull(idx + 1)?.key?.let(requesters::get) ?: FocusRequester.Cancel
                                                        else -> options.getOrNull(rowIndex * columns)?.key?.let(requesters::get) ?: FocusRequester.Cancel
                                                    }
                                                    up = if (rowIndex == 0) backRequester else options.getOrNull(idx - columns)?.key?.let(requesters::get) ?: backRequester
                                                    down = options.getOrNull(idx + columns)?.key?.let(requesters::get)
                                                        ?: if (rowIndex < rows.lastIndex) options.lastOrNull()?.key?.let(requesters::get) ?: FocusRequester.Cancel
                                                        else FocusRequester.Cancel
                                                },
                                        ),
                                    )
                                }
                            }
                            if (row.size < columns) repeat(columns - row.size) { Spacer(Modifier.weight(1f)) }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun TvLocalMenuOptionCard(
    option: LocalMenuOption,
    minHeight: androidx.compose.ui.unit.Dp,
    modifier: Modifier,
) {
    val interaction = remember { MutableInteractionSource() }
    val focused by interaction.collectIsFocusedAsState()
    val hovered by interaction.collectIsHoveredAsState()
    val shape = RoundedCornerShape(13.dp)
    Surface(
        onClick = option.action,
        enabled = option.enabled,
        interactionSource = interaction,
        shape = ClickableSurfaceDefaults.shape(shape),
        scale = ClickableSurfaceDefaults.scale(focusedScale = 1f, pressedScale = 1f),
        border = ClickableSurfaceDefaults.border(focusedBorder = Border.None),
        colors = ClickableSurfaceDefaults.colors(
            containerColor = if (hovered) Color(0x52172B2E) else Color(0x45101F23),
            contentColor = TvPlayerDesign.text,
            focusedContainerColor = TvPlayerDesign.selected,
            focusedContentColor = TvPlayerDesign.text,
            disabledContainerColor = Color(0x22101F23),
            disabledContentColor = TvPlayerDesign.muted,
        ),
        modifier = modifier
            .heightIn(min = minHeight)
            .border(
                if (focused) 2.dp else .75.dp,
                if (focused) PanelFocus else Color.White.copy(alpha = .10f),
                shape,
            )
            .hoverable(interaction)
            .tvTouch(option.action, enabled = option.enabled, interaction = interaction),
    ) {
        Column(
            Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Box(
                    Modifier.size(38.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(if (focused) PanelFocus.copy(alpha = .16f) else TvPlayerDesign.accent.copy(alpha = .14f)),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        painterResource(option.icon),
                        null,
                        Modifier.size(20.dp),
                        tint = if (focused) PanelFocus else TvPlayerDesign.accent,
                    )
                }
                Spacer(Modifier.weight(1f))
                if (option.browsable) {
                    Icon(
                        painterResource(Art.drawable.fileway_ic_expand_more),
                        null,
                        Modifier.size(18.dp).rotate(-90f),
                        tint = if (focused) PanelFocus else TvPlayerDesign.muted,
                    )
                }
            }
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    option.title,
                    style = tvTextStyle(15.5f, 21f, FontWeight.SemiBold),
                    color = if (focused) PanelFocus else TvPlayerDesign.text,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    option.description,
                    style = tvTextStyle(12.5f, 17f),
                    color = if (focused) TvPlayerDesign.text.copy(alpha = .85f) else TvPlayerDesign.secondary,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
private fun TvSubtitleMiniPill(label: String, onClick: () -> Unit, destructive: Boolean = false, modifier: Modifier = Modifier) {
    val interaction = remember { MutableInteractionSource() }
    val focused by interaction.collectIsFocusedAsState()
    Button(
        onClick = onClick,
        interactionSource = interaction,
        shape = ButtonDefaults.shape(CircleShape),
        scale = ButtonDefaults.scale(focusedScale = 1f),
        border = ButtonDefaults.border(focusedBorder = Border.None),
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 7.dp),
        colors = ButtonDefaults.colors(
            containerColor = if (destructive) Color(0x33FF5A52) else TvPlayerDesign.selected,
            contentColor = if (destructive) Color(0xFFFFB4AB) else TvPlayerDesign.accent,
            focusedContainerColor = if (destructive) Color(0xFFFF6B63) else PanelFocus,
            focusedContentColor = if (destructive) Color(0xFF1A0909) else PanelInk,
        ),
        modifier = modifier
            .heightIn(min = 36.dp)
            .border(
                if (focused) 2.dp else .75.dp,
                when {
                    focused -> if (destructive) Color(0xFFFF9E99) else PanelFocus
                    destructive -> Color(0x66FF5A52)
                    else -> TvPlayerDesign.accent.copy(alpha = .5f)
                },
                CircleShape,
            )
            .tvTouch(onClick, interaction = interaction),
    ) {
        Text(label, style = tvTextStyle(13.5f, 18f, FontWeight.Medium), maxLines = 1)
    }
}

private class LocalPage(val directory: TvLocalSubtitleStorage.Node? = null, val offset: Int = 0) {
    var data by mutableStateOf<TvLocalSubtitleStorage.Page?>(null)
    var error by mutableStateOf<String?>(null)
    var focusKey: String? = null
}

private class LocalBrowserLifetime { var active = true }

@Composable
internal fun ColumnScope.TvLocalSubtitleBrowser(
    media: TvMediaController,
    focus: TvPlayerPanelFocus,
    onBack: () -> Unit,
    onBrowserBack: ((() -> Unit)?) -> Unit,
) {
    val context = LocalContext.current
    val mediaState by media.state.collectAsStateWithLifecycle()
    val nativeState by media.player.state.collectAsStateWithLifecycle()
    val epoch = media.controlEpoch
    val picker = LocalTvSubtitlePicker.current
    val latestBack by rememberUpdatedState(onBack)
    val browser = remember(epoch) { LocalBrowserLifetime() }
    var history by remember(epoch) { mutableStateOf(listOf(LocalPage())) }
    var refresh by remember(epoch) { mutableIntStateOf(0) }
    var pickerBusy by remember(epoch) { mutableStateOf(false) }
    var selected by remember(epoch) { mutableStateOf<TvLocalSubtitleOperation?>(null) }
    var message by remember(epoch) { mutableStateOf<String?>(null) }
    var confirmation by remember(epoch) { mutableStateOf<TvLocalSubtitleStorage.Node?>(null) }
    var showImportError by remember(epoch) { mutableStateOf(false) }
    val latestOperation by rememberUpdatedState(selected)
    val location = history.last()
    val fence = media.localSubtitleFence()
    val canPickTree = remember(context) { canResolveLocalSubtitlePicker(context, TvLocalPickerMode.TREE) }
    val canPickFile = remember(context) { canResolveLocalSubtitlePicker(context, TvLocalPickerMode.FILE) }

    fun reload(key: String? = null) {
        location.data = null
        location.error = null
        focus.retarget(key)
        refresh++
    }

    fun select(node: TvLocalSubtitleStorage.Node, expected: TvLocalSubtitleFence?) {
        message = null
        selected = expected?.let { media.selectLocalSubtitle(node, it) }
        showImportError = selected != null
        if (selected == null) message = "播放内容已变化，请重新选择"
        else focus.retarget("cancel-import")
    }

    fun open(mode: TvLocalPickerMode) {
        if (picker == null) {
            message = "系统选择器尚未就绪"
            return
        }
        pickerBusy = true
        message = null
        showImportError = false
        picker.open(mode, { browser.active }) { outcome ->
            pickerBusy = false
            val trigger = when (mode) {
                TvLocalPickerMode.TREE -> "grant-tree"
                TvLocalPickerMode.FILE -> "pick-file"
                TvLocalPickerMode.LEGACY_READ -> "grant-shared"
            }
            focus.retarget(trigger)
            when (outcome) {
                is TvLocalPickerOutcome.Message -> message = outcome.text
                is TvLocalPickerOutcome.Folder -> {
                    message = if (outcome.persistent) "已添加文件夹" else "本次可用"
                    reload()
                }
                TvLocalPickerOutcome.LegacyGranted -> reload("shared")
                is TvLocalPickerOutcome.File -> { location.focusKey = trigger; select(outcome.node, outcome.fence) }
            }
        }
    }

    fun push(page: LocalPage, from: String) {
        if (history.size >= 48) {
            message = "目录层级过深"
            return
        }
        location.focusKey = from
        history = history + page
        message = null
        showImportError = false
        focus.retarget(null)
    }

    fun previous() {
        val current = selected
        when {
            current != null -> {
                current.cancel()
                selected = null
                showImportError = false
                focus.retarget(location.focusKey)
            }
            confirmation != null -> {
                confirmation = null
                focus.retarget("revoke")
            }
            history.size > 1 -> {
                history = history.dropLast(1)
                message = null
                showImportError = false
                focus.retarget(history.last().focusKey)
            }
            else -> latestBack()
        }
    }

    DisposableEffect(browser) {
        onDispose { browser.active = false; latestOperation?.cancel?.invoke() }
    }
    DisposableEffect(browser, history.size, selected, confirmation) {
        onBrowserBack(if (history.size > 1 || selected != null || confirmation != null) ::previous else null)
        onDispose { onBrowserBack(null) }
    }
    LaunchedEffect(location, refresh, fence?.account) {
        if (location.data != null || fence == null) return@LaunchedEffect
        location.error = null
        try {
            location.data = withTimeout(12_000) {
                val directory = location.directory
                if (directory == null) media.localSubtitles.roots(fence.account)
                else media.localSubtitles.page(fence.account, directory, location.offset)
            }
        } catch (_: TimeoutCancellationException) { location.error = "读取超时，请重试" }
        catch (failure: TvLocalSubtitleFailure) { location.error = failure.message }
    }
    LaunchedEffect(selected) {
        val current = selected ?: return@LaunchedEffect
        val applied = current.result.await()
        if (selected === current) {
            selected = null
            if (applied) {
                onBrowserBack(null)
                latestBack()
            } else {
                focus.retarget(location.focusKey)
                if (media.state.value.subtitleError == null) message = "已取消"
            }
        }
    }

    val data = location.data
    val directory = location.directory
    val importing = selected != null
    val busy = pickerBusy || importing || fence == null
    val targetToRevoke = confirmation
    val error = location.error ?: if (showImportError) mediaState.subtitleError
        ?: nativeState.operationError?.takeIf { it.contains("字幕") } else null
    val isLoadingDir = data == null && location.error == null && fence != null
    val status = when {
        pickerBusy && delayedBusy(true) -> "等待系统选择…"
        fence == null -> "视频尚未准备好"
        else -> message
    }

    Box(Modifier.weight(1f).fillMaxWidth()) {
        when {
            targetToRevoke != null -> {
                val keepFocus = remember { FocusRequester() }
                LaunchedEffect(targetToRevoke) {
                    withFrameNanos { }
                    runCatching { keepFocus.requestFocus() }
                }
                val cardShape = RoundedCornerShape(14.dp)
                Box(
                    Modifier.fillMaxSize()
                        .clip(cardShape)
                        .background(Color(0x45122024))
                        .border(.75.dp, Color.White.copy(alpha = .09f), cardShape),
                    contentAlignment = Alignment.Center,
                ) {
                    Column(
                        Modifier.widthIn(max = 460.dp).padding(24.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(16.dp),
                    ) {
                        Text(
                            "移除「${targetToRevoke.label}」目录授权？",
                            style = tvTextStyle(16, 22, FontWeight.SemiBold),
                            color = TvPlayerDesign.text,
                            textAlign = TextAlign.Center,
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            TvSubtitleMiniPill(
                                "保留授权",
                                ::previous,
                                modifier = focus.target("keep", true, Modifier.focusRequester(keepFocus)),
                            )
                            TvSubtitleMiniPill(
                                "撤销授权",
                                {
                                    val owner = fence?.account
                                    val grant = targetToRevoke.grantId
                                    if (owner != null && grant != null && media.revokeLocalSubtitleTree(owner, grant)) {
                                        confirmation = null
                                        history = listOf(LocalPage())
                                        message = "已撤销授权"
                                        showImportError = false
                                        focus.retarget("grant-tree")
                                    } else message = "授权已变化"
                                },
                                destructive = true,
                                modifier = focus.target("confirm", false),
                            )
                        }
                    }
                }
            }
            directory == null -> {
                val rootOptions = buildList {
                    if (tvLegacySubtitleStorage && !media.localSubtitles.hasLegacyRead) {
                        add(
                            LocalMenuOption(
                                key = "grant-shared",
                                title = "开启本机存储",
                                description = "授权读取电视本机与外接 U 盘字幕",
                                icon = Art.drawable.fileway_ic_storage,
                                enabled = !busy,
                            ) { open(TvLocalPickerMode.LEGACY_READ) },
                        )
                    }
                    if (canPickTree) {
                        add(
                            LocalMenuOption(
                                key = "grant-tree",
                                title = "添加文件夹",
                                description = "只读授权本地目录以便反复选用",
                                icon = Art.drawable.fileway_ic_folder,
                                enabled = !busy,
                            ) { open(TvLocalPickerMode.TREE) },
                        )
                    }
                    if (canPickFile) {
                        add(
                            LocalMenuOption(
                                key = "pick-file",
                                title = "选单个文件",
                                description = "通过系统选择器导入（仅当前视频）",
                                icon = Art.drawable.fileway_ic_subtitles,
                                enabled = !busy,
                            ) { open(TvLocalPickerMode.FILE) },
                        )
                    }
                    data?.rows?.forEach { node ->
                        val desc = when {
                            node.id == "shared" -> "浏览电视本机存储与外接 U 盘"
                            node.label.startsWith("应用目录") -> "浏览栖卷 TV 专属字幕目录"
                            !node.detail.isNullOrBlank() -> node.detail
                            node.directory -> "已授权目录，点击浏览字幕"
                            else -> "本机字幕文件"
                        }
                        add(
                            LocalMenuOption(
                                key = node.id,
                                title = node.label,
                                description = desc,
                                icon = if (node.id == "shared") Art.drawable.fileway_ic_storage
                                else if (node.directory) Art.drawable.fileway_ic_folder
                                else Art.drawable.fileway_ic_subtitles,
                                browsable = node.directory,
                                enabled = !busy,
                            ) {
                                if (node.directory) push(LocalPage(node), node.id)
                                else {
                                    location.focusKey = node.id
                                    select(node, media.localSubtitleFence())
                                }
                            },
                        )
                    }
                }
                TvLocalSubtitleRootMenu(
                    options = rootOptions,
                    focus = focus,
                    onBack = {
                        selected = null
                        confirmation = null
                        onBrowserBack(null)
                        onBack()
                    },
                    statusText = status,
                    errorText = error,
                    loading = isLoadingDir,
                    onRetry = if (location.error != null) ({ reload("retry") }) else null,
                )
            }
            else -> {
                val tiles = buildList {
                    data?.rows?.forEach { node ->
                        add(TvSubtitleTile(
                            key = node.id,
                            title = node.label,
                            detail = node.detail,
                            directory = node.directory,
                            enabled = !busy,
                        ) {
                            if (node.directory) push(LocalPage(node), node.id)
                            else {
                                location.focusKey = node.id
                                select(node, media.localSubtitleFence())
                            }
                        })
                    }
                    data?.next?.let { next ->
                        add(TvSubtitleTile("more", "更多文件", icon = Art.drawable.fileway_ic_expand_more, enabled = !busy) {
                            push(LocalPage(directory, next), "more")
                        })
                    }
                }
                val canRevoke = location.offset == 0 && directory.detail != null && directory.grantId != null
                TvSubtitleBrowserGrid(
                    title = "本机字幕",
                    pathLabel = directory.label,
                    countLabel = data?.rows?.size?.let { "$it 项" },
                    tiles = tiles,
                    focus = focus,
                    onBack = ::previous,
                    backLabel = "上一级",
                    statusText = status,
                    errorText = error,
                    loading = isLoadingDir,
                    onRetry = if (location.error != null) ({ reload("retry") }) else null,
                    emptyText = "没有可用字幕或文件夹",
                    trailingAction = if (canRevoke) ({
                        TvSubtitleMiniPill(
                            "移除此目录",
                            {
                                confirmation = directory
                                focus.retarget("keep")
                            },
                            destructive = true,
                        )
                    }) else null,
                )
            }
        }
        if (importing) {
            TvSubtitleStatus(
                detail = mediaState.subtitleLoadDetail ?: "正在载入本机字幕…",
                source = media.player.subtitleReadProgress,
                style = TvSubtitleStatusStyle.OVERLAY,
                onCancel = ::previous,
            )
        }
    }
}
