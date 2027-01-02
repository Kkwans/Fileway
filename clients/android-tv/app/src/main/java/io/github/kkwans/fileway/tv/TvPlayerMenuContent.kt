package io.github.kkwans.fileway.tv

import android.view.KeyEvent
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.gestures.LocalBringIntoViewSpec
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.tv.material3.Text
import androidx.tv.material3.Button
import androidx.tv.material3.ButtonDefaults
import androidx.tv.material3.ClickableSurfaceDefaults
import androidx.tv.material3.Border
import androidx.tv.material3.Icon
import androidx.tv.material3.Surface
import io.github.kkwans.fileway.design.R as Art
import io.github.kkwans.nasfilebrowser.app.*
import io.github.kkwans.nasfilebrowser.data.*
import io.github.kkwans.nasfilebrowser.player.*
import kotlinx.coroutines.*
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlinx.coroutines.flow.first

internal fun tvPlaybackRate(rate: Float): String =
    String.format(Locale.ROOT, "%.2f", rate).removeSuffix("0") + "×"

internal fun tvTrackFormat(codec: String): String? = when (codec.trim().lowercase(Locale.ROOT)) {
    "audio/mpeg", "mp3" -> "MP3"
    "audio/eac3-joc", "eac3-joc" -> "Dolby Digital Plus JOC"
    "audio/vnd.dts.hd", "dts-hd" -> "DTS-HD"
    "audio/vnd.dts.hd;profile=lbr" -> "DTS Express"
    "application/x-subrip", "subrip", "srt" -> "SRT"
    "text/vtt", "webvtt" -> "WebVTT"
    "text/x-ssa" -> "ASS / SSA"
    "ass", "ssa" -> codec.trim().uppercase(Locale.ROOT)
    "application/pgs", "hdmv_pgs_subtitle", "pgs", "sup" -> "PGS"
    "application/vobsub", "dvd_subtitle", "vobsub" -> "VobSub"
    "application/dvbsubs", "dvb_subtitle" -> "DVB"
    "application/x-sami", "sami" -> "SAMI"
    "application/ttml+xml", "ttml" -> "TTML"
    "application/x-quicktime-tx3g", "mov_text", "tx3g" -> "TX3G"
    else -> tvCodecLabel(codec)
}

/** Source stream indexes and in-player track IDs live in different namespaces. */
internal fun tvAuthoredSubtitle(state: TvMediaState, player: PlayerState): String? {
    val codec = state.sourceText.firstOrNull { it.index == state.selectedSourceSubtitle && it.index >= 0 }?.codec
        ?: player.subtitles.firstOrNull { it.id == player.selectedSubtitle && it.id >= 0 }?.codec
        ?: return null
    return tvTrackFormat(codec)?.takeIf {
        it == "ASS" || it == "SSA" || it == "ASS / SSA" || it == "PGS" || it == "VobSub" || it == "DVB"
    }
}

private val TvRatioLabels = listOf("适合屏幕", "拉伸", "裁切")

internal fun tvPlayerSettingsRows(
    state: TvMediaState, player: PlayerState, resize: Int, onNavigate: (TvPlayerPage) -> Unit,
): List<TvPlayerRow.Choice> {
    val audio = state.file?.mediaKind() == MediaKind.AUDIO
    fun destination(target: TvPlayerPage, value: String? = null) = TvPlayerRow.Choice(
        key = target.name, title = target.title, value = value, destination = true, selectable = false,
        icon = when (target) {
            TvPlayerPage.SPEED -> Art.drawable.fileway_ic_speed
            TvPlayerPage.RATIO -> Art.drawable.fileway_ic_fit_screen
            TvPlayerPage.HDR -> Art.drawable.fileway_ic_image
            else -> Art.drawable.fileway_ic_info
        },
        action = { onNavigate(target) },
    )
    return buildList {
        if (!audio) {
            add(destination(TvPlayerPage.RATIO, TvRatioLabels[resize]))
            val confirmedNonHdr = when {
                state.compatible -> false
                state.info != null -> !state.info.optBoolean("hdr")
                player.firstFrameRendered && player.sourceDynamicRange == "SDR" -> true
                else -> false
            }
            val hdrEnabled = !confirmedNonHdr
            add(destination(TvPlayerPage.HDR, if (hdrEnabled) state.mode.title else "非 HDR").copy(enabled = hdrEnabled))
        }
    }
}

/** Quick-menu sizing and rendering use the same filtered rows, including imported file origins. */
internal fun tvPlayerTrackRows(
    model: TvModel, page: TvPlayerPage, state: TvMediaState, player: PlayerState,
    select: (() -> Unit) -> Unit,
): List<TvPlayerRow.Choice> {
    fun choice(
        key: String, title: String, selected: Boolean, supporting: String? = null,
        value: String? = null, enabled: Boolean = true, action: () -> Unit,
    ) = TvPlayerRow.Choice(key, title, selected, enabled, supporting, value, action = { select(action) })
    fun track(key: String, title: String, selected: Boolean, language: String, codec: String,
        origin: String? = null, fileName: String? = null, enabled: Boolean = true, action: () -> Unit,
    ): TvPlayerRow.Choice {
        val label = tvTrackTitle(title, language)
        val format = tvTrackFormat(codec)
        val detail = listOfNotNull(origin, format?.takeUnless { label.contains(it, ignoreCase = true) })
            .joinToString(" · ").ifBlank { null }
        return choice(key, label, selected, supporting = fileName, enabled = enabled, action = action)
            .copy(value = detail, accessibilityDetail = listOfNotNull(fileName, detail).joinToString("，").ifBlank { null })
    }
    return when (page) {
        TvPlayerPage.AUDIO -> buildList {
            if (state.compatible) {
                add(choice("audio/off", "关闭音轨", state.sourceAudioOff, enabled = !state.busy) { model.media.selectSourceAudio(-1) })
                state.sourceAudio.forEach { track ->
                    add(track("source/${track.index}", track.title, !state.sourceAudioOff && state.selectedSourceAudio == track.index,
                        track.language, track.codec, enabled = !state.busy) { model.media.selectSourceAudio(track.index) })
                }
            } else player.audio.forEach { track ->
                val key = "native/${track.id}"
                val selected = player.selectedAudio == track.id
                val select = { model.media.selectAudio(track.id) }
                add(if (track.id == -1) choice(key, "关闭音轨", selected, enabled = !state.busy, action = select)
                    else track(key, track.title, selected, track.language, track.codec, enabled = !state.busy, action = select))
            }
        }
        TvPlayerPage.SUBTITLE -> buildList {
            add(choice("off", "关闭字幕", player.selectedSubtitle == -1 && state.selectedSourceSubtitle == -1) { model.media.subtitlesOff() })
            val source = state.sourceText.takeIf { state.sourceSubtitles }.orEmpty()
            val sidecarKeys = state.sidecars.mapTo(mutableSetOf()) { "external:${it.mediaKey}" }
            val selectedExternal = model.media.player.importedSubtitleIdentity(player.selectedSubtitle)?.sourceKey
            val tracks = player.subtitles.filter { it.id >= 0 && model.media.subtitleTrackPublished(it.id) }
                .map { it to model.media.player.importedSubtitleIdentity(it.id) }
            val embedded = tracks.filter { (_, imported) ->
                source.isEmpty() && (imported == null || imported.sourceKey.startsWith("source:"))
            }
            val importedFiles = tracks.filter { (_, imported) -> imported?.sourceKey?.let { it !in sidecarKeys && it.startsWith("external:") } == true }
            fun origin(imported: DecoderExternalSelection?) = if (imported?.sourceKey?.startsWith("external:local:") == true) "本机" else "服务器"
            val origins = mutableSetOf<String>()
            if (source.isNotEmpty() || embedded.isNotEmpty()) origins += "内嵌"
            importedFiles.forEach { (_, imported) -> origins += origin(imported) }
            if (state.sidecars.isNotEmpty()) origins += "同目录"
            val showOrigin = origins.size > 1
            source.forEach { track ->
                add(track("source/${track.index}", track.title, state.selectedSourceSubtitle == track.index,
                    track.language, track.codec, origin = "内嵌".takeIf { showOrigin }) { model.media.selectSourceSubtitle(track.index) })
            }
            embedded.forEach { (track, _) ->
                add(track("native/${track.id}", track.title, player.selectedSubtitle == track.id && state.selectedSourceSubtitle == -1,
                    track.language, track.codec, origin = "内嵌".takeIf { showOrigin }) { model.media.selectPlayerSubtitle(track.id) })
            }
            importedFiles.forEach { (track, imported) ->
                add(track("native/${track.id}", track.title, player.selectedSubtitle == track.id && state.selectedSourceSubtitle == -1,
                    track.language, track.codec, origin = origin(imported).takeIf { showOrigin }) { model.media.selectPlayerSubtitle(track.id) })
            }
            if (state.sidecars.isNotEmpty()) {
                val tracksBySource = tracks.groupBy { (_, imported) -> imported?.sourceKey }
                state.sidecars.forEach { file ->
                    val sourceKey = "external:${file.mediaKey}"
                    val fileTracks = tracksBySource[sourceKey].orEmpty()
                    if (fileTracks.size > 1) fileTracks.forEach { (track, _) ->
                        add(track("native/${track.id}", track.title, player.selectedSubtitle == track.id && state.selectedSourceSubtitle == -1,
                            track.language, track.codec, origin = "同目录".takeIf { showOrigin }, fileName = file.name) { model.media.selectPlayerSubtitle(track.id) })
                    } else add(choice("external/${file.mediaKey}", file.name, state.selectedSourceSubtitle == -1 && selectedExternal == sourceKey,
                        value = "同目录".takeIf { showOrigin }) {
                        model.media.selectExternalSubtitle(file)
                    })
                }
            }
        }
        else -> emptyList()
    }
}

internal fun tvFriendlyDecoder(raw: String?): String? {
    val value = tvKnownSpec(raw)?.lowercase(Locale.ROOT) ?: return null
    return when {
        "ffmpeg" in value -> "软件解码"
        value.startsWith("omx.") || value.startsWith("c2.") || "mediacodec" in value -> "系统解码"
        else -> tvKnownSpec(raw)
    }
}

private val PlayerCardShape = RoundedCornerShape(14.dp)
private val PlayerCardBg = Color(0x45122024)
private val PlayerCardBorder = Color.White.copy(alpha = .09f)

@Composable private fun TvSubtitleSourceCards(
    focus: TvPlayerPanelFocus, onNavigate: (TvPlayerPage) -> Unit,
) {
    val items = remember {
        listOf(
            Triple(TvPlayerPage.EXTERNAL, Art.drawable.fileway_ic_server, "当前服务器" to "浏览服务器目录中的字幕文件"),
            Triple(TvPlayerPage.LOCAL_SUBTITLE, Art.drawable.fileway_ic_storage, "本机字幕" to "浏览电视本地或 U 盘字幕文件"),
        )
    }
    val preferred = focus.initialKey?.takeIf { key -> items.any { it.first.name == key } } ?: items.first().first.name
    BoxWithConstraints(
        Modifier.fillMaxSize().clip(PlayerCardShape).background(PlayerCardBg)
            .border(.75.dp, PlayerCardBorder, PlayerCardShape)
            .padding(horizontal = 16.dp, vertical = 14.dp),
    ) {
        val split = maxWidth >= 460.dp * LocalDensity.current.fontScale.coerceAtLeast(1f)
        @Composable fun SourceCard(
            target: TvPlayerPage, icon: Int, title: String, subtitle: String, mod: Modifier,
        ) {
            val interaction = remember { MutableInteractionSource() }
            val focused by interaction.collectIsFocusedAsState()
            val hovered by interaction.collectIsHoveredAsState()
            val shape = RoundedCornerShape(12.dp)
            Surface(
                onClick = { onNavigate(target) },
                interactionSource = interaction,
                modifier = mod.height(98.dp).border(
                    if (focused) 2.dp else .75.dp,
                    if (focused) PanelFocus else Color.White.copy(alpha = .10f),
                    shape,
                ).hoverable(interaction).tvTouch({ onNavigate(target) }, interaction = interaction),
                shape = ClickableSurfaceDefaults.shape(shape),
                scale = ClickableSurfaceDefaults.scale(focusedScale = 1f, pressedScale = 1f),
                border = ClickableSurfaceDefaults.border(focusedBorder = Border.None),
                colors = ClickableSurfaceDefaults.colors(
                    containerColor = if (hovered) Color(0x66172B2E) else Color(0x52101F23),
                    contentColor = TvPlayerDesign.text,
                    focusedContainerColor = TvPlayerDesign.selected,
                    focusedContentColor = TvPlayerDesign.text,
                    pressedContainerColor = TvPlayerDesign.raised,
                    pressedContentColor = TvPlayerDesign.text,
                ),
            ) {
                Row(
                    Modifier.fillMaxSize().padding(horizontal = 18.dp, vertical = 14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    Box(
                        Modifier.size(44.dp).clip(RoundedCornerShape(11.dp))
                            .background(if (focused) PanelFocus else TvPlayerDesign.selected)
                            .border(.75.dp, if (focused) PanelFocus else TvPlayerDesign.accent.copy(alpha = .45f), RoundedCornerShape(11.dp)),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(painterResource(icon), null, Modifier.size(22.dp),
                            tint = if (focused) PanelInk else TvPlayerDesign.accent)
                    }
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(title, style = tvTextStyle(16.5f, 22f, FontWeight.Medium),
                            color = if (focused) PanelFocus else TvPlayerDesign.text, maxLines = 1)
                        Text(subtitle, style = tvTextStyle(13f, 18f), color = TvPlayerDesign.secondary,
                            maxLines = 2, overflow = TextOverflow.Ellipsis)
                    }
                    Icon(painterResource(Art.drawable.fileway_ic_expand_more), null,
                        Modifier.size(18.dp).rotate(-90f), tint = if (focused) PanelFocus else TvPlayerDesign.muted)
                }
            }
        }
        Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text("选择字幕来源", style = tvTextStyle(12f, 16f, FontWeight.Medium), color = TvPlayerDesign.accent.copy(alpha = .85f))
            Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                if (split) {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                        items.forEachIndexed { idx, (target, icon, labels) ->
                            SourceCard(
                                target, icon, labels.first, labels.second,
                                focus.target(target.name, preferred == target.name,
                                    Modifier.weight(1f).focusProperties {
                                        up = focus.header
                                        if (idx == 0 && focus.hasSection) left = focus.section
                                        if (idx == items.lastIndex) right = FocusRequester.Cancel
                                    }),
                            )
                        }
                    }
                } else {
                    Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        items.forEachIndexed { idx, (target, icon, labels) ->
                            SourceCard(
                                target, icon, labels.first, labels.second,
                                focus.target(target.name, preferred == target.name,
                                    Modifier.fillMaxWidth().focusProperties {
                                        if (idx == 0) up = focus.header
                                        if (focus.hasSection) left = focus.section
                                    }),
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable internal fun ColumnScope.TvPlayerMenuContent(
    model: TvModel, page: TvPlayerPage, state: TvMediaState, player: PlayerState, cache: TvCacheState, resize: Int,
    quick: Boolean, trackRows: List<TvPlayerRow.Choice>,
    focus: TvPlayerPanelFocus, onResize: (Int) -> Unit, onNavigate: (TvPlayerPage) -> Unit, onBack: () -> Unit,
    onClose: () -> Unit, onBrowserBack: ((() -> Unit)?) -> Unit,
    operationErrors: List<String>, subtitleLoading: Boolean, onTrackOperation: (TvPlayerPage) -> Unit,
) {
    val appearance by model.media.subtitleAppearance.collectAsStateWithLifecycle()
    val fonts by SubtitleFontCatalog.state.collectAsStateWithLifecycle()
    val closeLatest by rememberUpdatedState(onClose)
    val catalog = LocalTvPlayerCatalog.current
    fun choice(
        key: String, title: String, selected: Boolean = false, supporting: String? = null,
        icon: Int? = null, value: String? = null, destination: Boolean = false, enabled: Boolean = true,
        selectable: Boolean = true, action: () -> Unit,
    ) = TvPlayerRow.Choice(key, title, selected, enabled, supporting, value, icon, destination, selectable, action)
    fun destination(target: TvPlayerPage, value: String? = null, icon: Int? = null, title: String = target.title) =
        choice(target.name, title, value = value, icon = icon, destination = true, selectable = false) { onNavigate(target) }
    val rows: List<TvPlayerRow> = when (page) {
        TvPlayerPage.SETTINGS -> tvPlayerSettingsRows(state, player, resize, onNavigate)
        TvPlayerPage.AUDIO, TvPlayerPage.SUBTITLE -> trackRows
        TvPlayerPage.SUBTITLE_SOURCE -> listOf(
            destination(TvPlayerPage.EXTERNAL, icon = Art.drawable.fileway_ic_server, title = "当前服务器"),
            destination(TvPlayerPage.LOCAL_SUBTITLE, icon = Art.drawable.fileway_ic_storage),
        )
        TvPlayerPage.FONT -> fonts.options.map { font ->
            choice(font.key, font.label, appearance.fontKey == font.key, supporting = "栖卷 · Aa 0123") {
                model.media.editAppearance { copy(fontKey = font.key) }
                onBack()
            }.copy(fontFamily = FontFamily(font.typeface ?: android.graphics.Typeface.DEFAULT))
        }
        TvPlayerPage.SPEED -> listOf(.5f, .75f, 1f, 1.25f, 1.5f, 1.75f, 2f).map { rate ->
            choice("rate/$rate", tvPlaybackRate(rate), abs(player.rate - rate) < .001f) {
                model.media.player.rate(rate)
                if (quick) onBack()
            }
        }
        TvPlayerPage.HDR -> TvHdrMode.entries.map { mode ->
            choice(mode.name, mode.title, state.mode == mode, enabled = !state.busy && (mode != TvHdrMode.SDR || state.sdrAvailable)) {
                model.media.switchMode(mode)
            }
        }
        TvPlayerPage.RATIO -> TvRatioLabels.mapIndexed { index, title ->
            choice(index.toString(), title, resize == index) { onResize(index); onBack() }
        }
        TvPlayerPage.QUEUE -> remember(state.queue) {
            state.queue?.let { queue ->
                queue.items.mapIndexed { index, file ->
                    choice("queue/$index/${file.mediaKey}", file.name, index == queue.index, value = (index + 1).toString()) {
                        if (index != queue.index) model.media.navigateQueue(index - queue.index)
                        closeLatest()
                    }
                }
            }.orEmpty()
        }
        else -> emptyList()
    }

    if (operationErrors.isNotEmpty()) TvPlayerNote(operationErrors.joinToString(" · "), error = true)
    when (page) {
        TvPlayerPage.SETTINGS -> TvPlayerDirectSettings(model, state, player, resize, onResize, onNavigate, focus)
        TvPlayerPage.SUBTITLE_SOURCE -> TvSubtitleSourceCards(focus, onNavigate)
        TvPlayerPage.SOURCES -> if (catalog == null) TvPlayerMessage("当前作品没有可切换的片源", focus)
            else TvPlayerSources(catalog, player, focus, onBack)
        TvPlayerPage.SPEED -> if (quick) {
            TvPlayerChoiceList(rows, focus, Modifier.weight(1f, fill = false), quickTrack = true)
        } else TvSpeedEditor(rows.filterIsInstance<TvPlayerRow.Choice>(), player.rate, focus) { rate ->
            model.media.player.rate(rate)
        }
        TvPlayerPage.QUEUE -> {
            if (catalog?.series == true) TvPlayerEpisodes(model, catalog, focus, onBack)
            else if (rows.isEmpty()) {
                val singleFile = state.file
                if (singleFile != null) TvPlayerSingleQueueCard(model, state, singleFile, player, catalog, focus)
                else TvPlayerMessage("播放列表为空", focus)
            }
            else if (quick) TvPlayerChoiceList(rows, focus, Modifier.weight(1f, fill = false))
            else TvPlayerQueueStrip(model, state, player, rows.filterIsInstance<TvPlayerRow.Choice>(), focus)
        }
        TvPlayerPage.SUBTITLE_ADJUST -> TvSubtitleAdjust(
            model.media, appearance, player.subtitleDelayMs, tvAuthoredSubtitle(state, player), focus, onNavigate,
        )
        TvPlayerPage.APPEARANCE -> TvSubtitleAppearance(
            model.media, appearance, fonts.resolve(appearance.fontKey), focus,
            onChooseFont = { onNavigate(TvPlayerPage.FONT) },
        )
        TvPlayerPage.SYNC -> TvSubtitleSync(model.media, player.subtitleDelayMs, focus)
        TvPlayerPage.INFO -> TvPlayerInfo(model, state, player, cache, focus)
        TvPlayerPage.EXTERNAL -> TvSubtitleFiles(model, state, player, focus, onBack, onBrowserBack,
            subtitleLoading && operationErrors.isEmpty()) { onTrackOperation(TvPlayerPage.SUBTITLE) }
        TvPlayerPage.LOCAL_SUBTITLE -> TvLocalSubtitleBrowser(model.media, focus, onBack, onBrowserBack)
        else -> {
            if (page == TvPlayerPage.SUBTITLE && subtitleLoading && operationErrors.isEmpty()) {
                TvSubtitleStatus(
                    state.subtitleLoadDetail,
                    model.media.player.subtitleReadProgress.takeIf { player.subtitleLoading },
                    Modifier.padding(bottom = 10.dp),
                    style = TvSubtitleStatusStyle.BANNER,
                )
            }
            if (page == TvPlayerPage.FONT) {
                LaunchedEffect(Unit) { SubtitleFontCatalog.request() }
                if (fonts.loading && delayedBusy(true)) TvLoadingLabel("正在读取系统字体", Modifier.padding(bottom = 6.dp), inline = true)
                if (fonts.failed) TvPlayerNote("系统字体读取失败，仍可使用默认字体", error = true)
            }
            if (page == TvPlayerPage.HDR && !state.sdrAvailable) TvPlayerNote("当前片源未提供 SDR 兼容播放")
            if (page == TvPlayerPage.AUDIO || page == TvPlayerPage.SUBTITLE) {
                val audio = page == TvPlayerPage.AUDIO
                val tracks = rows.filterIsInstance<TvPlayerRow.Choice>()
                if (audio && tracks.isEmpty()) {
                    Box(
                        Modifier.weight(1f).fillMaxWidth().clip(PlayerCardShape).background(PlayerCardBg)
                            .border(.75.dp, PlayerCardBorder, PlayerCardShape).padding(16.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        if (state.busy) {
                            if (delayedBusy(true)) TvLoadingLabel("正在读取音轨")
                        } else {
                            Text("没有可用音轨", style = tvTextStyle(15, 21), color = TvPlayerDesign.secondary)
                        }
                    }
                } else if (quick) {
                    val more = TvPlayerRow.Choice("full", if (audio) "音轨设置" else "字幕设置",
                        selectable = false, destination = true, action = { onNavigate(page) })
                    val settingsFocus = remember { FocusRequester() }
                    val openSettings = tracks.none { it.enabled } || focus.initialKey == more.key
                    if (tracks.isNotEmpty()) {
                        TvPlayerChoiceList(tracks, focus, Modifier.weight(1f, fill = false),
                            afterLast = settingsFocus, preferList = !openSettings, quickTrack = true)
                        Spacer(Modifier.height(6.dp))
                    }
                    TvPlayerChoiceRow(more, focus.target(more.key, openSettings, Modifier.focusRequester(settingsFocus)))
                } else if (tracks.isNotEmpty()) {
                    TvPlayerTracks(tracks, focus, Modifier.weight(1f), audio,
                        if (audio) tvAudioInfo(state, player) else null,
                        if (audio) tvFriendlyDecoder(player.audioDecoder) else null)
                }
            } else if (rows.isNotEmpty()) {
                if (rows.filterIsInstance<TvPlayerRow.Choice>().none { it.enabled }) TvPlayerMessage("暂时无法切换", focus)
                Column(Modifier.weight(1f).fillMaxWidth().clip(PlayerCardShape).background(PlayerCardBg)
                    .border(.75.dp, PlayerCardBorder, PlayerCardShape).padding(12.dp)) {
                    TvPlayerChoiceList(rows, focus, Modifier.fillMaxSize())
                }
            }
        }
    }
}

// Read the latest draft on the main thread. Two different controls can fire between frames.
private inline fun TvMediaController.editAppearance(change: TextSubtitleAppearance.() -> TextSubtitleAppearance) =
    updateSubtitleAppearance(subtitleAppearance.value.change())

private fun tvPercent(value: Float) = "${(value * 100).roundToInt()}%"

private val OrdinarySubtitleKeys = setOf("appearance", "size", "area")

internal fun tvSubtitlePosition(offset: Float) = when (val percent = (offset * 100).roundToInt()) {
    0 -> "原位"
    else -> if (percent < 0) "上移 ${-percent}%" else "下移 $percent%"
}

internal fun tvSubtitleTime(delayMs: Long): String {
    if (delayMs == 0L) return "已同步"
    val seconds = String.format(Locale.ROOT, "%.3f", abs(delayMs) / 1000.0).trimEnd('0').trimEnd('.')
    return if (delayMs < 0) "提前 $seconds 秒" else "延后 $seconds 秒"
}

/** Collapse both columns into the same scroll surface at large type or narrow widths. */
@Composable
private fun TvPlayerPair(
    leftWidth: Dp?, gap: Dp = 16.dp, alignment: Alignment.Vertical = Alignment.CenterVertically,
    equalHeight: Boolean = false,
    start: @Composable () -> Unit, end: @Composable () -> Unit,
) {
    if (leftWidth == null) {
        start()
        end()
    } else Row(
        Modifier.fillMaxWidth().then(if (equalHeight) Modifier.height(IntrinsicSize.Max) else Modifier),
        horizontalArrangement = Arrangement.spacedBy(gap),
        verticalAlignment = alignment,
    ) {
        Box(Modifier.width(leftWidth).then(if (equalHeight) Modifier.fillMaxHeight() else Modifier)) { start() }
        Box(Modifier.weight(1f).then(if (equalHeight) Modifier.fillMaxHeight() else Modifier)) { end() }
    }
}

@Composable
private fun TvSubtitleAdjust(
    media: TvMediaController, appearance: TextSubtitleAppearance, delayMs: Long, authored: String?,
    focus: TvPlayerPanelFocus, onNavigate: (TvPlayerPage) -> Unit,
) {
    val ordinary = authored == null
    val initial = focus.initialKey?.takeUnless { !ordinary && it in OrdinarySubtitleKeys }
        ?: if (ordinary) "appearance" else "position"
    val appearanceAction = remember { FocusRequester() }
    val areaAction = remember { FocusRequester() }
    val position = remember { FocusRequester() }
    val earlier = remember { FocusRequester() }
    val syncAction = remember { FocusRequester() }
    LaunchedEffect(ordinary) {
        if (!ordinary && focus.focusedBodyKey in OrdinarySubtitleKeys) focus.retarget("position")
    }
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val scale = LocalDensity.current.fontScale.coerceAtLeast(1f)
        val split = maxWidth >= 560.dp * scale
        @Composable fun item(key: String, first: Boolean = false) = focus.target(key, initial == key,
            Modifier.focusProperties {
                if (first) up = focus.header
                if (focus.hasSection) left = focus.section
            })
        fun Modifier.confirmTo(action: FocusRequester) = tvRemoteKeys { event ->
            when (event.nativeKeyEvent.keyCode) {
                KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER -> {
                    if (event.nativeKeyEvent.repeatCount == 0) action.requestFocus()
                    true
                }
                else -> false
            }
        }
        val leftCard: @Composable (Modifier) -> Unit = { mod ->
            Column(
                mod.clip(PlayerCardShape).background(PlayerCardBg)
                    .border(.75.dp, PlayerCardBorder, PlayerCardShape)
                    .padding(horizontal = 14.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text("显示与外观", style = tvTextStyle(12f, 16f, FontWeight.Medium), color = TvPlayerDesign.accent.copy(alpha = .85f))
                if (ordinary) {
                    TvPlayerChoiceRow(
                        TvPlayerRow.Choice("appearance", "字幕外观",
                            selectable = false, destination = true, action = { onNavigate(TvPlayerPage.APPEARANCE) }),
                        item("appearance", first = true).focusRequester(appearanceAction),
                    )
                }
                val areaRow = if (ordinary) TvPlayerRow.Choice("area", "显示区域",
                    value = if (appearance.area == TextSubtitleArea.PICTURE) "画面内" else "包含黑边",
                    selectable = false, action = {
                        media.editAppearance {
                            copy(area = if (area == TextSubtitleArea.PICTURE) TextSubtitleArea.STAGE else TextSubtitleArea.PICTURE)
                        }
                    })
                else TvPlayerRow.Choice("restore", "恢复原位",
                    selectable = false, action = { media.editAppearance { copy(verticalOffset = 0f) } })
                TvPlayerChoiceRow(areaRow, item(areaRow.key, first = !ordinary).focusRequester(areaAction))
                TvPlayerChoiceRow(
                    TvPlayerRow.Choice("sync", "字幕同步",
                        value = tvSubtitleTime(delayMs),
                        selectable = false, destination = true, action = { onNavigate(TvPlayerPage.SYNC) }),
                    item("sync").focusRequester(syncAction),
                )
            }
        }
        val rightCard: @Composable (Modifier) -> Unit = { mod ->
            Column(
                mod.clip(PlayerCardShape).background(PlayerCardBg)
                    .border(.75.dp, PlayerCardBorder, PlayerCardShape)
                    .padding(horizontal = 14.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.SpaceBetween,
            ) {
                Text("实时微调", style = tvTextStyle(12f, 16f, FontWeight.Medium), color = TvPlayerDesign.accent.copy(alpha = .85f))
                if (ordinary) {
                    TvPlayerRange("字幕大小", appearance.scale, .5f..2f, .1f, ::tvPercent,
                        item("size", first = split).confirmTo(appearanceAction)
                            .focusProperties { if (split) down = position }) { size ->
                        media.editAppearance { copy(scale = size) }
                    }
                }
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Box(Modifier.weight(1f)) {
                        TvPlayerRange("字幕位置", appearance.verticalOffset, -1f..1f, .02f, ::tvSubtitlePosition,
                            item("position", first = !ordinary && split).focusRequester(position)
                                .confirmTo(areaAction).focusProperties { down = if (!split) syncAction else earlier },
                            previewOverVideo = true) { offset ->
                            media.editAppearance { copy(verticalOffset = offset) }
                        }
                    }
                    if (ordinary) TvPlaybackAction("恢复原位", Art.drawable.fileway_ic_refresh,
                        { media.editAppearance { copy(verticalOffset = 0f) } },
                        focus.target("restore", initial == "restore", Modifier.focusProperties { left = position }))
                }
                TvSubtitleTiming(media, delayMs, focus, initial, earlier, syncAction)
                if (authored != null) Text("$authored 字幕保留原样式，可整体移动位置或调整时间。",
                    style = tvTextStyle(12.5f, 17f), color = TvPlayerDesign.secondary, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        if (split) {
            Row(Modifier.fillMaxSize(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                leftCard(Modifier.width(264.dp * scale).fillMaxHeight())
                rightCard(Modifier.weight(1f).fillMaxHeight())
            }
        } else {
            TvPlayerScroll {
                leftCard(Modifier.fillMaxWidth())
                rightCard(Modifier.fillMaxWidth())
            }
        }
    }
}

@Composable
private fun TvSubtitleAppearance(
    media: TvMediaController, appearance: TextSubtitleAppearance, font: SubtitleFont, focus: TvPlayerPanelFocus,
    onChooseFont: () -> Unit,
) {
    val initial = focus.initialKey ?: "scale"
    val fontAction = remember { FocusRequester() }
    val resetAction = remember { FocusRequester() }
    val family = remember(font.typeface) { FontFamily(font.typeface ?: android.graphics.Typeface.DEFAULT) }
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val width = ((maxWidth - 40.dp) / 2).takeIf { maxWidth / LocalDensity.current.fontScale >= 560.dp }
        Column(
            Modifier.fillMaxSize().clip(PlayerCardShape).background(PlayerCardBg)
                .border(.75.dp, PlayerCardBorder, PlayerCardShape)
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            TvPlayerScroll {
                Box(Modifier.fillMaxWidth().heightIn(min = 48.dp)
                    .clip(RoundedCornerShape(10.dp)).background(Color(0x550A1316))
                    .border(.75.dp, Color.White.copy(alpha = .08f), RoundedCornerShape(10.dp)),
                    contentAlignment = Alignment.Center) {
                    Text("栖卷 · Aa 0123", Modifier.background(Color.Black.copy(alpha = appearance.backgroundOpacity),
                        RoundedCornerShape(4.dp)).padding(horizontal = 10.dp, vertical = 2.dp),
                        style = tvTextStyle(18, 24).copy(fontFamily = family,
                            fontSize = 18.sp * appearance.scale, lineHeight = 24.sp * appearance.scale),
                        color = Color.White, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                TvPlayerPair(width, start = {
                    TvPlayerRange("字号", appearance.scale, .5f..2f, .1f, ::tvPercent,
                        focus.target("scale", initial == "scale", Modifier.focusRequester(focus.appearanceScale)
                            .focusProperties { up = focus.header; down = fontAction })) { size ->
                        media.editAppearance { copy(scale = size) }
                    }
                }) {
                    TvPlayerRange("底边距", appearance.bottomPadding, 0f.. .4f, .02f, ::tvPercent,
                        focus.target("padding", initial == "padding", Modifier.focusProperties {
                            if (width != null) up = focus.header
                        })) { padding ->
                        media.editAppearance { copy(bottomPadding = padding) }
                    }
                }
                TvPlayerPair(width, start = {
                    TvPlayerChoiceRow(TvPlayerRow.Choice("font", "字体", value = font.label,
                        destination = true, selectable = false, action = onChooseFont),
                        focus.target("font", initial == "font", Modifier.focusRequester(fontAction)))
                }) {
                    TvPlayerRange("文字背景", appearance.backgroundOpacity, 0f..1f, .05f, ::tvPercent,
                        focus.target("background", initial == "background", Modifier.focusProperties {
                            if (width != null) down = resetAction
                        })) { opacity ->
                        media.editAppearance { copy(backgroundOpacity = opacity) }
                    }
                }
                TvPlayerChoiceRow(TvPlayerRow.Choice("reset", "恢复默认外观", icon = Art.drawable.fileway_ic_refresh,
                    selectable = false, action = { media.updateSubtitleAppearance(TextSubtitleAppearance()) }),
                    focus.target("reset", initial == "reset", Modifier.focusRequester(resetAction)))
            }
        }
    }
}

// A 20-minute linear track cannot show a 100-ms change at TV resolution.
@Composable
private fun TvSubtitleTiming(
    media: TvMediaController, delayMs: Long, focus: TvPlayerPanelFocus, initial: String,
    earlier: FocusRequester, syncAction: FocusRequester? = null,
) {
    @Composable fun button(key: String) = focus.target(key, initial == key, Modifier.focusProperties {
        if (syncAction == null) up = focus.header
        else if (key == "earlier") left = syncAction
    })
    Row(
        Modifier.fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(Color(0x550A1316))
            .border(.75.dp, Color.White.copy(alpha = .08f), RoundedCornerShape(10.dp))
            .padding(4.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        TvSpeedStepButton(
            label = "−0.1s",
            description = "提前 100 毫秒",
            enabled = true,
            onClick = { media.player.subtitleDelay(media.player.state.value.subtitleDelayMs - 100) },
            modifier = button("earlier").focusRequester(earlier).width(74.dp).height(34.dp),
        )
        TvSpeedActionChip(
            label = tvSubtitleTime(delayMs),
            onClick = { media.player.subtitleDelay(0) },
            modifier = button("sync-reset").weight(1f).height(34.dp).semantics {
                contentDescription = "恢复同步"; stateDescription = tvSubtitleTime(delayMs)
            },
        )
        TvSpeedStepButton(
            label = "+0.1s",
            description = "延后 100 毫秒",
            enabled = true,
            onClick = { media.player.subtitleDelay(media.player.state.value.subtitleDelayMs + 100) },
            modifier = button("later").width(74.dp).height(34.dp),
        )
    }
}

@Composable
private fun TvSubtitleSync(media: TvMediaController, delayMs: Long, focus: TvPlayerPanelFocus) {
    val initial = focus.initialKey ?: "earlier"
    var value by remember(delayMs) { mutableStateOf((delayMs / 1000.0).toString()) }
    val parsed = parseSubtitleDelayMillis(value)
    Column(
        Modifier.fillMaxSize().clip(PlayerCardShape).background(PlayerCardBg)
            .border(.75.dp, PlayerCardBorder, PlayerCardShape)
            .padding(horizontal = 16.dp, vertical = 14.dp),
    ) {
        TvPlayerScroll {
            Column(Modifier.widthIn(max = 520.dp).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("时间微调", style = tvTextStyle(12f, 16f, FontWeight.Medium), color = TvPlayerDesign.accent.copy(alpha = .85f))
                TvSubtitleTiming(media, delayMs, focus, initial, remember { FocusRequester() })
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.Bottom) {
                    TvField("精确延迟（秒，±600）", value, { value = it.take(16) },
                        focus.target("delay", initial == "delay", Modifier.weight(1f)),
                        options = KeyboardOptions(keyboardType = KeyboardType.Ascii), focusedBorderColor = PanelOutline)
                    TvButton("应用", { parsed?.let(media.player::subtitleDelay) },
                        focus.target("apply", initial == "apply"), enabled = parsed != null)
                }
                if (parsed == null && value.isNotBlank()) TvPlayerNote("请输入 −600 到 600 之间的秒数", error = true)
            }
        }
    }
}

// Include the selection mark and padding even before a preset is selected.
internal fun tvSpeedColumns(editorWidth: Dp, fontScale: Float): Int {
    val button = 52.dp * fontScale.coerceAtLeast(1f) + 34.dp
    return when {
        editorWidth >= button * 6 + 40.dp -> 6
        editorWidth >= button * 3 + 16.dp -> 3
        editorWidth >= button * 2 + 8.dp -> 2
        else -> 1
    }
}

@Composable
private fun TvSpeedEditor(
    presets: List<TvPlayerRow.Choice>, rate: Float, focus: TvPlayerPanelFocus, applyRate: (Float) -> Unit,
) {
    val slider = remember { FocusRequester() }
    val minusBtn = remember { FocusRequester() }
    val plusBtn = remember { FocusRequester() }
    val resetBtn = remember { FocusRequester() }
    val presetFocus = remember(presets.map { it.key }) { presets.associate { it.key to FocusRequester() } }
    val preferred = focus.initialKey ?: presets.firstOrNull { it.selected }?.key ?: "custom-speed"
    val isNormal = abs(rate - 1f) < 0.005f
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val scale = LocalDensity.current.fontScale.coerceAtLeast(1f)
        val split = maxWidth >= 600.dp * scale
        val heroShape = RoundedCornerShape(14.dp)
        val cardShape = RoundedCornerShape(14.dp)
        val heroBrush = remember {
            androidx.compose.ui.graphics.Brush.verticalGradient(listOf(Color(0x5A182E30), Color(0x5A0D191C)))
        }
        val readoutCard: @Composable (Modifier) -> Unit = { mod ->
            Column(
                mod.clip(heroShape)
                    .background(heroBrush)
                    .border(.75.dp, Color.White.copy(alpha = .10f), heroShape)
                    .padding(horizontal = 16.dp, vertical = 14.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.SpaceBetween,
            ) {
                Text("当前倍速", style = tvTextStyle(12.5f, 17f, FontWeight.Medium), color = TvPlayerDesign.secondary)
                Text(
                    tvPlaybackRate(rate),
                    style = tvTextStyle(42, 48, FontWeight.Medium).copy(fontFeatureSettings = "tnum"),
                    color = if (isNormal) TvPlayerDesign.text else TvPlayerDesign.accent,
                    maxLines = 1,
                )
                if (isNormal) {
                    Box(
                        Modifier.heightIn(min = 32.dp)
                            .clip(CircleShape)
                            .background(Color.White.copy(alpha = .07f))
                            .border(.75.dp, Color.White.copy(alpha = .09f), CircleShape)
                            .padding(horizontal = 12.dp, vertical = 5.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text("标准原速", style = tvTextStyle(12.5f, 16f, FontWeight.Medium), color = TvPlayerDesign.muted, maxLines = 1)
                    }
                } else {
                    TvSpeedActionChip("恢复 1.0×", { applyRate(1f) },
                        focus.target("speed-reset", preferred == "speed-reset",
                            Modifier.heightIn(min = 32.dp).focusRequester(resetBtn).focusProperties {
                                up = focus.header
                                right = presets.firstOrNull()?.key?.let(presetFocus::getValue) ?: slider
                            }))
                }
            }
        }
        val controlCard: @Composable (Modifier) -> Unit = { mod ->
            Column(
                mod.clip(cardShape)
                    .background(Color(0x45122024))
                    .border(.75.dp, Color.White.copy(alpha = .09f), cardShape)
                    .padding(horizontal = 18.dp, vertical = 14.dp),
                verticalArrangement = Arrangement.SpaceBetween,
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("常用倍速", style = tvTextStyle(12, 16, FontWeight.Medium), color = TvPlayerDesign.accent.copy(alpha = .85f))
                    Row(
                        Modifier.fillMaxWidth().height(40.dp)
                            .clip(RoundedCornerShape(10.dp))
                            .background(Color(0x550A1316))
                            .border(.75.dp, Color.White.copy(alpha = .08f), RoundedCornerShape(10.dp))
                            .padding(3.dp),
                        horizontalArrangement = Arrangement.spacedBy(3.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        presets.forEachIndexed { idx, preset ->
                            TvSpeedPreset(
                                preset,
                                focus.target(
                                    preset.key,
                                    preferred == preset.key,
                                    Modifier.weight(1f).fillMaxHeight()
                                        .focusRequester(presetFocus.getValue(preset.key))
                                        .focusProperties {
                                            up = focus.header
                                            down = slider
                                            if (idx == 0) left = if (!isNormal) resetBtn else FocusRequester.Cancel
                                            if (idx == presets.lastIndex) right = FocusRequester.Cancel
                                        },
                                ),
                            )
                        }
                    }
                }
                Box(Modifier.fillMaxWidth().height(.75.dp).background(Color.White.copy(alpha = .08f)))
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("精细微调", style = tvTextStyle(12, 16, FontWeight.Medium), color = TvPlayerDesign.accent.copy(alpha = .85f))
                    Row(
                        Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        verticalAlignment = Alignment.Top,
                    ) {
                        TvSpeedStepButton(
                            label = "−",
                            description = "减速 0.05 倍",
                            enabled = rate > 0.105f,
                            onClick = { applyRate(((rate - 0.05f) * 100f).roundToInt() / 100f) },
                            modifier = focus.target("speed-minus", preferred == "speed-minus",
                                Modifier.width(44.dp).height(34.dp).focusRequester(minusBtn).focusProperties {
                                    up = presets.firstOrNull()?.key?.let(presetFocus::getValue) ?: focus.header
                                    right = slider
                                    left = if (!isNormal) resetBtn else FocusRequester.Cancel
                                }),
                        )
                        Box(Modifier.weight(1f)) {
                            TvPlayerRange(
                                "微调倍速", rate, .1f..5f, .01f, ::tvPlaybackRate,
                                focus.target("custom-speed", preferred == "custom-speed",
                                    Modifier.focusRequester(slider).focusProperties {
                                        up = (presets.firstOrNull { it.selected } ?: presets.getOrNull(presets.size / 2))
                                            ?.key?.let(presetFocus::getValue) ?: focus.header
                                        left = minusBtn
                                        right = plusBtn
                                    }),
                                expandTrack = true,
                                accelerate = true,
                                trackHeight = 34.dp,
                                boundsGap = 0.dp,
                                boundsStyle = tvTextStyle(12.5f, 16f).copy(fontFeatureSettings = "tnum"),
                                onCommit = applyRate,
                            )
                        }
                        TvSpeedStepButton(
                            label = "+",
                            description = "加速 0.05 倍",
                            enabled = rate < 4.995f,
                            onClick = { applyRate(((rate + 0.05f) * 100f).roundToInt() / 100f) },
                            modifier = focus.target("speed-plus", preferred == "speed-plus",
                                Modifier.width(44.dp).height(34.dp).focusRequester(plusBtn).focusProperties {
                                    up = presets.lastOrNull()?.key?.let(presetFocus::getValue) ?: focus.header
                                    left = slider
                                    right = FocusRequester.Cancel
                                }),
                        )
                    }
                }
            }
        }
        if (split) {
            Row(
                Modifier.fillMaxSize(),
                horizontalArrangement = Arrangement.spacedBy(14.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                readoutCard(Modifier.width(196.dp * scale).fillMaxHeight())
                controlCard(Modifier.weight(1f).fillMaxHeight())
            }
        } else {
            Column(
                Modifier.fillMaxSize().verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                readoutCard(Modifier.fillMaxWidth().heightIn(min = 110.dp))
                controlCard(Modifier.fillMaxWidth())
            }
        }
    }
}

@Composable private fun TvSpeedActionChip(label: String, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val interaction = remember { MutableInteractionSource() }
    val focused by interaction.collectIsFocusedAsState()
    val hovered by interaction.collectIsHoveredAsState()
    Surface(
        onClick = onClick,
        interactionSource = interaction,
        modifier = modifier
            .border(if (focused) 2.dp else .75.dp, if (focused) PanelFocus else TvPlayerDesign.accent.copy(alpha = .45f), CircleShape)
            .hoverable(interaction)
            .tvTouch(onClick, interaction = interaction),
        shape = ClickableSurfaceDefaults.shape(CircleShape),
        scale = ClickableSurfaceDefaults.scale(focusedScale = 1f, pressedScale = 1f),
        border = ClickableSurfaceDefaults.border(focusedBorder = Border.None),
        colors = ClickableSurfaceDefaults.colors(
            containerColor = if (hovered) TvPlayerDesign.raised else TvPlayerDesign.selected,
            contentColor = TvPlayerDesign.accent,
            focusedContainerColor = PanelFocus,
            focusedContentColor = PanelInk,
            pressedContainerColor = TvPlayerDesign.accent,
            pressedContentColor = PanelInk,
        ),
    ) {
        Box(Modifier.fillMaxHeight().padding(horizontal = 12.dp), contentAlignment = Alignment.Center) {
            Text(label, style = tvTextStyle(12, 16, FontWeight.Medium), maxLines = 1)
        }
    }
}

@Composable private fun TvSpeedStepButton(
    label: String, description: String, enabled: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier,
) {
    val interaction = remember { MutableInteractionSource() }
    val focused by interaction.collectIsFocusedAsState()
    val hovered by interaction.collectIsHoveredAsState()
    val shape = RoundedCornerShape(9.dp)
    Surface(
        onClick = onClick,
        enabled = enabled,
        interactionSource = interaction,
        modifier = modifier
            .border(if (focused) 2.dp else .75.dp,
                if (focused) PanelFocus else Color.White.copy(alpha = if (enabled) .12f else .05f), shape)
            .hoverable(interaction, enabled = enabled)
            .tvTouch(onClick, enabled = enabled, interaction = interaction)
            .semantics { contentDescription = description },
        shape = ClickableSurfaceDefaults.shape(shape),
        scale = ClickableSurfaceDefaults.scale(focusedScale = 1f, pressedScale = 1f),
        border = ClickableSurfaceDefaults.border(focusedBorder = Border.None),
        colors = ClickableSurfaceDefaults.colors(
            containerColor = if (hovered) TvPlayerDesign.raised else Color(0x550A1316),
            contentColor = if (enabled) TvPlayerDesign.text else TvPlayerDesign.muted,
            focusedContainerColor = PanelFocus,
            focusedContentColor = PanelInk,
            pressedContainerColor = TvPlayerDesign.accent,
            pressedContentColor = PanelInk,
            disabledContainerColor = Color(0x280A1316),
            disabledContentColor = TvPlayerDesign.muted.copy(alpha = .5f),
        ),
    ) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Text(label, style = tvTextStyle(18, 22, FontWeight.Medium), maxLines = 1)
        }
    }
}

@Composable private fun TvSpeedPreset(preset: TvPlayerRow.Choice, modifier: Modifier) {
    val interaction = remember { MutableInteractionSource() }
    val focused by interaction.collectIsFocusedAsState()
    val hovered by interaction.collectIsHoveredAsState()
    val shape = RoundedCornerShape(7.dp)
    Surface(
        onClick = preset.action,
        interactionSource = interaction,
        modifier = modifier
            .border(
                when {
                    focused -> 1.5.dp
                    preset.selected -> .75.dp
                    else -> 0.dp
                },
                when {
                    focused -> PanelFocus
                    preset.selected -> TvPlayerDesign.accent.copy(alpha = .7f)
                    else -> Color.Transparent
                },
                shape,
            )
            .hoverable(interaction)
            .tvTouch(preset.action, interaction = interaction)
            .semantics { selected = preset.selected },
        shape = ClickableSurfaceDefaults.shape(shape),
        scale = ClickableSurfaceDefaults.scale(focusedScale = 1f, pressedScale = 1f),
        border = ClickableSurfaceDefaults.border(focusedBorder = Border.None),
        colors = ClickableSurfaceDefaults.colors(
            containerColor = when {
                hovered -> TvPlayerDesign.raised
                preset.selected -> TvPlayerDesign.selected
                else -> Color.Transparent
            },
            contentColor = if (preset.selected) TvPlayerDesign.accent else TvPlayerDesign.text,
            focusedContainerColor = PanelFocus,
            focusedContentColor = PanelInk,
            pressedContainerColor = TvPlayerDesign.accent,
            pressedContentColor = PanelInk,
        ),
    ) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Text(
                preset.title,
                style = tvTextStyle(14.5f, 19f, if (preset.selected || focused) FontWeight.Medium else FontWeight.Normal)
                    .copy(fontFeatureSettings = "tnum"),
                maxLines = 1,
            )
        }
    }
}

@Composable internal fun TvPanelViewModeBar(
    leading: @Composable RowScope.() -> Unit,
    firstLabel: String,
    secondLabel: String,
    secondActive: Boolean,
    onSelectSecond: (Boolean) -> Unit,
    toggleKey: String,
    toggleRequester: FocusRequester,
    focus: TvPlayerPanelFocus,
    modifier: Modifier = Modifier,
) {
    val interaction = remember { MutableInteractionSource() }
    val focused by interaction.collectIsFocusedAsState()
    val hovered by interaction.collectIsHoveredAsState()
    val trackShape = RoundedCornerShape(9.dp)
    val thumbShape = RoundedCornerShape(7.dp)
    Row(
        modifier.fillMaxWidth().heightIn(min = 38.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp), content = leading)
        Surface(
            onClick = { onSelectSecond(!secondActive) },
            interactionSource = interaction,
            modifier = focus.target(
                toggleKey,
                focus.initialKey == toggleKey,
                Modifier.heightIn(min = 34.dp)
                    .focusRequester(toggleRequester)
                    .focusProperties { up = focus.header },
            )
                .border(if (focused) 1.5.dp else .75.dp,
                    if (focused) PanelFocus else Color.White.copy(alpha = .12f), trackShape)
                .hoverable(interaction)
                .tvTouch({ onSelectSecond(!secondActive) }, interaction = interaction)
                .semantics {
                    contentDescription = "切换视图"
                    stateDescription = if (secondActive) secondLabel else firstLabel
                },
            shape = ClickableSurfaceDefaults.shape(trackShape),
            scale = ClickableSurfaceDefaults.scale(focusedScale = 1f, pressedScale = 1f),
            border = ClickableSurfaceDefaults.border(focusedBorder = Border.None),
            colors = ClickableSurfaceDefaults.colors(
                containerColor = if (hovered) Color(0x6616262A) else Color(0x550A1316),
                contentColor = TvPlayerDesign.text,
                focusedContainerColor = Color(0x7A16262A),
                focusedContentColor = TvPlayerDesign.text,
                pressedContainerColor = TvPlayerDesign.raised,
                pressedContentColor = TvPlayerDesign.text,
            ),
        ) {
            Row(Modifier.padding(2.dp), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                listOf(false to firstLabel, true to secondLabel).forEach { (isSecond, text) ->
                    val active = secondActive == isSecond
                    Box(
                        Modifier.clip(thumbShape)
                            .background(when {
                                active && focused -> PanelFocus
                                active -> TvPlayerDesign.selected
                                else -> Color.Transparent
                            })
                            .then(if (active && !focused) Modifier.border(.75.dp, TvPlayerDesign.accent.copy(alpha = .5f), thumbShape) else Modifier)
                            .padding(horizontal = 12.dp, vertical = 5.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text,
                            style = tvTextStyle(13f, 17f, if (active) FontWeight.Medium else FontWeight.Normal),
                            color = when {
                                active && focused -> PanelInk
                                active -> TvPlayerDesign.accent
                                else -> TvPlayerDesign.secondary
                            },
                            maxLines = 1,
                        )
                    }
                }
            }
        }
    }
}

@Composable private fun ColumnScope.TvPlayerQueueStrip(
    model: TvModel, state: TvMediaState, player: PlayerState,
    rows: List<TvPlayerRow.Choice>, focus: TvPlayerPanelFocus,
) {
    val items = state.queue?.items.orEmpty()
    val interfaceState by model.state.collectAsStateWithLifecycle()
    val listMode = interfaceState.display.playerQueueListMode
    val prefersHeader = focus.initialKey?.startsWith("header/") == true
    val preferred = rows.firstOrNull { it.enabled && it.key == focus.initialKey }?.key
        ?: rows.firstOrNull { it.enabled && it.selected }?.key ?: rows.firstOrNull { it.enabled }?.key
    val preferredIndex = rows.indexOfFirst { it.key == preferred }
    val activeNumber = (state.queue?.index ?: 0) + 1
    val toggleFocus = remember { FocusRequester() }
    TvPanelViewModeBar(
        leading = {
            Text(
                "第 $activeNumber / ${items.size} 项",
                style = tvTextStyle(13.5f, 18f, FontWeight.Medium).copy(fontFeatureSettings = "tnum"),
                color = TvPlayerDesign.secondary,
                maxLines = 1,
            )
        },
        firstLabel = "卡片",
        secondLabel = "列表",
        secondActive = listMode,
        onSelectSecond = { model.setPlayerQueueListMode(it) },
        toggleKey = "queue-mode",
        toggleRequester = toggleFocus,
        focus = focus,
        modifier = Modifier.padding(bottom = 8.dp),
    )
    if (listMode) {
        BoxWithConstraints(Modifier.weight(1f).fillMaxWidth()) {
            val scale = LocalDensity.current.fontScale.coerceAtLeast(1f)
            val columns = if (maxWidth >= 680.dp * scale) 2 else 1
            val targetRow = if (preferredIndex >= 0) preferredIndex / columns else -1
            val listScroll = rememberLazyListState()
            LaunchedEffect(targetRow, focus.pending, prefersHeader) {
                if (targetRow >= 0 && focus.pending && !prefersHeader) {
                    snapshotFlow { listScroll.layoutInfo.viewportSize.height }.first { it > 0 }
                    if (listScroll.layoutInfo.visibleItemsInfo.none { it.index == targetRow }) {
                        listScroll.scrollToItem(targetRow)
                    }
                }
            }
            val groups = remember(items, columns) { items.indices.chunked(columns) }
            LazyColumn(Modifier.fillMaxSize(), state = listScroll,
                verticalArrangement = Arrangement.spacedBy(6.dp), contentPadding = PaddingValues(vertical = 1.dp)) {
                itemsIndexed(groups, key = { rowIndex, _ -> "qrow/$rowIndex/${groups[rowIndex].first()}" }) { rowIndex, indices ->
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        indices.forEachIndexed { col, index ->
                            val file = items[index]
                            val row = rows.getOrNull(index) ?: return@forEachIndexed
                            val modifier = focus.target(row.key, row.key == preferred && !prefersHeader && focus.initialKey != "queue-mode",
                                Modifier.weight(1f).focusProperties {
                                    if (rowIndex == 0) up = toggleFocus
                                    if (col == 0) left = FocusRequester.Cancel
                                    if (col == indices.lastIndex) right = FocusRequester.Cancel
                                })
                            TvPlayerQueueListRow(model, state, file, index, row, player.playing, player.phase, modifier)
                        }
                        if (indices.size < columns) Spacer(Modifier.weight(1f))
                    }
                }
            }
        }
        return
    }
    if (items.size == 1 && rows.size == 1) {
        val row = rows.first()
        val interaction = remember { MutableInteractionSource() }
        val focused by interaction.collectIsFocusedAsState()
        Button(onClick = row.action, interactionSource = interaction,
            modifier = focus.target(row.key, !prefersHeader && focus.initialKey != "queue-mode",
                Modifier.widthIn(max = 640.dp).fillMaxWidth().focusProperties { up = toggleFocus })
                .border(2.dp, playerFocusColor(focused), TvShape).tvTouch(row.action, interaction = interaction)
                .semantics { selected = row.selected },
            shape = ButtonDefaults.shape(TvShape), scale = ButtonDefaults.scale(focusedScale = 1f),
            border = ButtonDefaults.border(focusedBorder = Border.None), contentPadding = PaddingValues(12.dp),
            colors = ButtonDefaults.colors(containerColor = Color(0x40142023), focusedContainerColor = TvPlayerDesign.raised,
                contentColor = TvPlayerDesign.text, focusedContentColor = TvPlayerDesign.text)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                TvPlayerQueueArtwork(model, state, items.first(), Modifier.width(128.dp).height(72.dp), TvShape)
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(items.first().name,
                        Modifier.then(if (focused) Modifier.basicMarquee() else Modifier),
                        style = tvTextStyle(19, 26, FontWeight.Medium), maxLines = if (focused) 1 else 2,
                        overflow = TextOverflow.Ellipsis)
                    Text("${player.phase} · 1 / 1", style = tvTextStyle(15, 22), color = TvPlayerDesign.secondary)
                }
                if (row.selected) Icon(painterResource(Art.drawable.fileway_ic_check), "当前项", Modifier.size(24.dp), tint = TvPlayerDesign.accent)
            }
        }
        return
    }
    val scroll = rememberLazyListState()
    LaunchedEffect(preferredIndex, focus.pending, prefersHeader) {
        if (preferredIndex >= 0 && focus.pending && !prefersHeader) {
            snapshotFlow { scroll.layoutInfo.viewportSize.width }.first { it > 0 }
            if (scroll.layoutInfo.visibleItemsInfo.none { it.index == preferredIndex }) scroll.scrollToItem(preferredIndex)
        }
    }
    BoxWithConstraints(Modifier.weight(1f).fillMaxWidth()) {
        val gap = 14.dp
        val count = if (LocalDensity.current.fontScale >= 1.1f) 3 else 4
        val cardWidth = ((maxWidth - gap * (count - 1)) / count).coerceIn(156.dp, 260.dp)
        val textReserve = 58.dp * LocalDensity.current.fontScale.coerceAtLeast(1f)
        val artworkHeight = minOf(cardWidth * (9f / 16f), (maxHeight - textReserve).coerceAtLeast(68.dp))
        LazyRow(Modifier.fillMaxSize(), state = scroll,
            contentPadding = PaddingValues(horizontal = 4.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(gap), verticalAlignment = Alignment.CenterVertically) {
            itemsIndexed(items, key = { index, file -> "queue/$index/${file.mediaKey}" }) { index, file ->
                val row = rows.getOrNull(index) ?: return@itemsIndexed
                val modifier = focus.target(row.key, row.key == preferred && !prefersHeader && focus.initialKey != "queue-mode",
                    Modifier.width(cardWidth).focusProperties {
                        up = toggleFocus
                        if (index == 0) left = FocusRequester.Cancel
                        if (index == items.lastIndex) right = FocusRequester.Cancel
                    })
                TvPlayerQueueCard(model, state, file, index, artworkHeight, row, player.playing, player.phase, modifier)
            }
        }
    }
}

@Composable private fun TvPlayerQueueArtwork(
    model: TvModel,
    state: TvMediaState,
    file: ResourceRef,
    modifier: Modifier,
    shape: androidx.compose.ui.graphics.Shape,
) {
    val ugreenMeta = state.ugreenMeta
    if (ugreenMeta != null && file.wirePath.startsWith("/@ugreen/")) {
        val owner = model.context
        val context = androidx.compose.ui.platform.LocalContext.current
        val artwork = remember(owner, ugreenMeta.repo, context, ugreenMeta.video.backdrop, ugreenMeta.video.poster) {
            if (owner == null) null
            else (ugreenMeta.video.backdrop ?: ugreenMeta.video.poster)?.let {
                io.github.kkwans.fileway.tv.medialibrary.TvCatalogArtworkRequests(owner, ugreenMeta.repo, context)
                    .forEndpoint(it.url)
            }
        }
        io.github.kkwans.fileway.tv.medialibrary.MediaArtwork(
            artwork = artwork,
            imageLoader = model.imageLoader,
            modifier = modifier.clip(shape),
            fallbackTitle = ugreenMeta.video.name,
        )
    } else {
        TvThumbnail(model, file, modifier, shape = shape, contentScale = ContentScale.Crop)
    }
}

@Composable private fun TvPlayerQueueListRow(
    model: TvModel, state: TvMediaState, file: ResourceRef, index: Int, row: TvPlayerRow.Choice,
    playing: Boolean, phase: String, modifier: Modifier = Modifier,
) {
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    var focused by remember { mutableStateOf(false) }
    val shape = RoundedCornerShape(10.dp)
    Button(onClick = row.action, enabled = row.enabled, interactionSource = interaction,
        modifier = modifier.heightIn(min = 54.dp).onFocusChanged { focused = it.isFocused }
            .border(if (focused) 2.dp else .75.dp,
                when { focused -> PanelFocus; row.selected -> TvPlayerDesign.accent.copy(alpha = .45f); else -> Color.White.copy(alpha = .08f) }, shape)
            .hoverable(interaction, enabled = row.enabled)
            .tvTouch(row.action, row.enabled, interaction).semantics {
                selected = row.selected
                if (row.selected) stateDescription = phase
            },
        contentPadding = PaddingValues(4.dp), shape = ButtonDefaults.shape(shape),
        scale = ButtonDefaults.scale(focusedScale = 1f), border = ButtonDefaults.border(focusedBorder = Border.None),
        colors = ButtonDefaults.colors(
            containerColor = when { hovered -> TvPlayerDesign.raised; row.selected -> TvPlayerDesign.selected; else -> Color(0x38121E22) },
            focusedContainerColor = TvPlayerDesign.raised, pressedContainerColor = TvPlayerDesign.raised,
            contentColor = TvPlayerDesign.text, focusedContentColor = TvPlayerDesign.text)) {
        Row(Modifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            val thumbShape = RoundedCornerShape(6.dp)
            Box(Modifier.width(82.dp).height(42.dp).clip(thumbShape)
                .then(if (row.selected) Modifier.border(1.25.dp, TvPlayerDesign.accent.copy(alpha = .78f), thumbShape) else Modifier)) {
                TvPlayerQueueArtwork(model, state, file, Modifier.fillMaxSize(), thumbShape)
            }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.dp)) {
                Text(file.name, Modifier.then(if (focused) Modifier.basicMarquee() else Modifier),
                    style = tvTextStyle(14.5f, 19f, FontWeight.Medium),
                    color = if (row.selected || focused) TvPlayerDesign.accent else TvPlayerDesign.text,
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(if (row.selected) "第 ${index + 1} 项 · ${if (playing) "播放中" else phase}" else "第 ${index + 1} 项" + (file.size.takeIf { it > 0L }?.let { " · ${tvSize(it)}" } ?: ""),
                    style = tvTextStyle(12f, 16f), color = if (row.selected) TvPlayerDesign.accent.copy(alpha = .85f) else TvPlayerDesign.secondary, maxLines = 1)
            }
            if (row.selected) Icon(painterResource(Art.drawable.fileway_ic_check), "当前播放",
                Modifier.padding(end = 6.dp).size(16.dp), tint = TvPlayerDesign.accent)
        }
    }
}

@Composable private fun TvPlayerQueueCard(
    model: TvModel, state: TvMediaState, file: ResourceRef, index: Int, artworkHeight: androidx.compose.ui.unit.Dp,
    row: TvPlayerRow.Choice, playing: Boolean, phase: String, modifier: Modifier = Modifier,
) {
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    val artworkShape = RoundedCornerShape(10.dp)
    var focused by remember { mutableStateOf(false) }
    val metaText = if (row.selected) "第 ${index + 1} 项 · ${if (playing) "播放中" else "当前"}"
    else "第 ${index + 1} 项" + (file.size.takeIf { it > 0L }?.let { " · ${tvSize(it)}" } ?: "")
    Button(onClick = row.action, enabled = row.enabled, interactionSource = interaction,
        modifier = modifier.onFocusChanged { focused = it.isFocused }
            .hoverable(interaction, enabled = row.enabled)
            .tvTouch(row.action, row.enabled, interaction).semantics {
                selected = row.selected
                if (row.selected) stateDescription = phase
            },
        contentPadding = PaddingValues(0.dp), shape = ButtonDefaults.shape(artworkShape),
        scale = ButtonDefaults.scale(focusedScale = 1f), border = ButtonDefaults.border(focusedBorder = Border.None),
        colors = ButtonDefaults.colors(containerColor = Color.Transparent, focusedContainerColor = Color.Transparent,
            pressedContainerColor = Color.Transparent, contentColor = Color.White, focusedContentColor = Color.White)) {
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Box(Modifier.fillMaxWidth().height(artworkHeight).clip(artworkShape)
                .border(
                    width = if (focused) 2.dp else if (row.selected) 1.25.dp else .75.dp,
                    color = when {
                        focused -> PanelFocus
                        row.selected -> TvPlayerDesign.accent.copy(alpha = .75f)
                        hovered -> Color.White.copy(alpha = .45f)
                        else -> Color.White.copy(alpha = .09f)
                    },
                    shape = artworkShape,
                )) {
                TvPlayerQueueArtwork(model, state, file, Modifier.fillMaxSize(), artworkShape)
                Box(Modifier.align(Alignment.TopStart).padding(6.dp)
                    .background(Color(0xB8081114), RoundedCornerShape(5.dp))
                    .padding(horizontal = 5.dp, vertical = 1.dp)) {
                    Text((index + 1).toString().padStart(2, '0'), style = tvTextStyle(11.5f, 15f, FontWeight.Medium),
                        color = if (row.selected || focused) TvPlayerDesign.accent else TvPlayerDesign.text)
                }
                if (row.selected) Box(Modifier.align(Alignment.BottomStart).padding(6.dp)
                    .background(Color(0xD80B191C), RoundedCornerShape(5.dp))
                    .border(.75.dp, TvPlayerDesign.accent.copy(alpha = .55f), RoundedCornerShape(5.dp))
                    .padding(horizontal = 6.dp, vertical = 2.dp)) {
                    Text(if (playing) "播放中" else "当前", style = tvTextStyle(11f, 14f, FontWeight.Medium),
                        color = TvPlayerDesign.accent, maxLines = 1)
                }
            }
            Column(Modifier.fillMaxWidth().padding(horizontal = 2.dp), verticalArrangement = Arrangement.spacedBy(1.dp)) {
                Text(file.name, Modifier.fillMaxWidth()
                    .then(if (focused) Modifier.basicMarquee() else Modifier),
                    style = tvTextStyle(14.5f, 19f, FontWeight.Medium),
                    color = if (row.selected || focused) TvPlayerDesign.accent else TvPlayerDesign.text,
                    maxLines = 1, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Start)
                Text(metaText, style = tvTextStyle(12f, 16f),
                    color = if (row.selected) TvPlayerDesign.accent.copy(alpha = .85f) else TvPlayerDesign.secondary,
                    maxLines = 1, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Start)
            }
        }
    }
}

internal fun tvSettingsColumns(count: Int, width: Dp, fontScale: Float): Int {
    val scale = fontScale.coerceAtLeast(1f)
    return when {
        count == 4 && width >= 576.dp * scale + 24.dp -> 2
        count == 3 && width >= 612.dp * scale + 48.dp -> 3
        count == 2 && width >= 448.dp * scale + 24.dp -> 2
        else -> 1
    }
}

@Composable private fun TvPlayerDirectSettings(
    model: TvModel, state: TvMediaState, player: PlayerState, resize: Int,
    onResize: (Int) -> Unit, onNavigate: (TvPlayerPage) -> Unit, focus: TvPlayerPanelFocus,
) {
    val audio = state.file?.mediaKind() == MediaKind.AUDIO
    val interfaceState by model.state.collectAsStateWithLifecycle()
    val decodePolicy by model.media.playbackPreferences.videoDecodePolicy.collectAsStateWithLifecycle()
    if (audio) {
        TvPlayerMessage("音频播放暂无画面设置，请在顶部「倍速」或「音轨」页签调整", focus)
        return
    }
    data class Option(val key: String, val label: String, val selected: Boolean, val enabled: Boolean = true, val action: () -> Unit)
    data class SettingRow(val key: String, val label: String, val options: List<Option>)

    fun TvReadoutMode.shortLabel() = when (this) {
        TvReadoutMode.OFF -> "关闭"
        TvReadoutMode.CONTROLS -> "跟随"
        TvReadoutMode.TOP_LEFT -> "左上"
        TvReadoutMode.TOP_RIGHT -> "右上"
    }

    val confirmedNonHdr = when {
        state.compatible -> false
        state.info != null -> !state.info.optBoolean("hdr")
        player.firstFrameRendered && player.sourceDynamicRange == "SDR" -> true
        else -> false
    }
    val hdrAvailable = !confirmedNonHdr
    val canSwitchSdr = !state.fileSource || state.sdrAvailable || android.os.Build.VERSION.SDK_INT >= 31
    val pictureRows = listOf(
        SettingRow("hdr", "动态范围", TvHdrMode.entries.map { mode ->
            Option(
                "hdr/${mode.name}",
                mode.title,
                selected = if (hdrAvailable) state.mode == mode else mode == TvHdrMode.NATIVE,
                enabled = hdrAvailable && !state.busy && (mode != TvHdrMode.SDR || canSwitchSdr),
            ) {
                model.media.switchMode(mode)
            }
        }),
        SettingRow("decode", "解码方式", listOf(
            Option("decode/AUTO", "自动", decodePolicy == VideoDecodePolicy.AUTO) {
                model.media.setVideoDecodePolicy(VideoDecodePolicy.AUTO)
            },
            Option("decode/HARDWARE", "硬解", decodePolicy == VideoDecodePolicy.HARDWARE) {
                model.media.setVideoDecodePolicy(VideoDecodePolicy.HARDWARE)
            },
            Option("decode/SOFTWARE", "软解", decodePolicy == VideoDecodePolicy.SOFTWARE) {
                model.media.setVideoDecodePolicy(VideoDecodePolicy.SOFTWARE)
            },
        )),
        SettingRow("pause", "暂停界面", TvPauseInfoMode.entries.map { mode ->
            val label = when (mode) {
                TvPauseInfoMode.FULL -> "完整资料"
                TvPauseInfoMode.COMPACT -> "简要信息"
                TvPauseInfoMode.ICON_ONLY -> "仅图标"
            }
            Option("pause/${mode.name}", label, interfaceState.pauseInfoMode == mode) {
                model.setPauseInfoMode(mode)
            }
        }),
        SettingRow("end", "播完后", listOf(
            Option("end/pause", "播完暂停", !interfaceState.display.autoPlayNext) {
                model.setDisplayPreferences(interfaceState.display.copy(autoPlayNext = false))
            },
            Option("end/next", "自动连播", interfaceState.display.autoPlayNext) {
                model.setDisplayPreferences(interfaceState.display.copy(autoPlayNext = true))
            },
        )),
    )
    val readoutRows = listOf(
        SettingRow("timeKind", "时间内容", listOf(
            Option("timeKind/CLOCK", "系统时间", interfaceState.timeReadoutKind == TvTimeReadoutKind.CLOCK) {
                model.setTimeReadoutKind(TvTimeReadoutKind.CLOCK)
            },
            Option("timeKind/PROGRESS", "播放进度", interfaceState.timeReadoutKind == TvTimeReadoutKind.PLAYBACK_PROGRESS) {
                model.setTimeReadoutKind(TvTimeReadoutKind.PLAYBACK_PROGRESS)
            },
        )),
        SettingRow("clock", "时间显示", TvReadoutMode.entries.map { mode ->
            Option(
                "clock/${mode.name}",
                mode.shortLabel(),
                selected = interfaceState.clockDisplay == mode,
                enabled = !(mode.persistent && interfaceState.speedDisplay == mode),
            ) {
                model.setClockDisplay(mode)
            }
        }),
        SettingRow("net", "缓冲速度", TvReadoutMode.entries.map { mode ->
            Option(
                "net/${mode.name}",
                mode.shortLabel(),
                selected = interfaceState.speedDisplay == mode,
                enabled = !(mode.persistent && interfaceState.clockDisplay == mode),
            ) {
                model.setSpeedDisplay(mode)
            }
        }),
        SettingRow("bottomBar", "底部进度", listOf(
            Option("bottomBar/off", "关闭", !interfaceState.bottomProgressBar) { model.setBottomProgressBar(false) },
            Option("bottomBar/on", "开启", interfaceState.bottomProgressBar) { model.setBottomProgressBar(true) },
        )),
    )
    val allRows = pictureRows + readoutRows
    val preferred = focus.initialKey?.takeIf { key ->
        key.startsWith("header/") || allRows.any { row -> row.options.any { it.enabled && it.key == key } }
    } ?: allRows.asSequence().flatMap { it.options.asSequence() }.firstOrNull { it.enabled && it.selected }?.key
        ?: allRows.asSequence().flatMap { it.options.asSequence() }.firstOrNull { it.enabled }?.key

    BoxWithConstraints(Modifier.fillMaxSize()) {
        val scale = LocalDensity.current.fontScale.coerceAtLeast(1f)
        val split = maxWidth >= 700.dp * scale
        val needsScroll = !split || maxHeight < 180.dp * scale
        val cardShape = RoundedCornerShape(14.dp)

        @Composable fun SegmentedRow(row: SettingRow, isFirstRow: Boolean, isLastRow: Boolean,
            isLeftCard: Boolean, isRightCard: Boolean) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(row.label, Modifier.width(68.dp * scale),
                    style = tvTextStyle(13.5f, 18f, FontWeight.Medium), color = TvPlayerDesign.text, maxLines = 1)
                Row(
                    Modifier.weight(1f).height((31.dp * scale).coerceAtLeast(31.dp))
                        .clip(RoundedCornerShape(8.dp))
                        .background(Color(0x550A1316))
                        .border(.75.dp, Color.White.copy(alpha = .08f), RoundedCornerShape(8.dp))
                        .padding(3.dp),
                    horizontalArrangement = Arrangement.spacedBy(3.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    row.options.forEachIndexed { col, option ->
                        TvSegmentedSettingOption(
                            label = option.label,
                            selected = option.selected,
                            enabled = option.enabled,
                            onClick = option.action,
                            modifier = focus.target(
                                option.key,
                                option.key == preferred,
                                Modifier.weight(1f).fillMaxHeight().focusProperties {
                                    if (isFirstRow) up = focus.header
                                    if (isLastRow) down = FocusRequester.Cancel
                                    if (isLeftCard && col == 0) left = FocusRequester.Cancel
                                    if (isRightCard && col == row.options.lastIndex) right = FocusRequester.Cancel
                                },
                            ),
                        )
                    }
                }
            }
        }

        val leftCard: @Composable (Modifier) -> Unit = { mod ->
            Column(
                mod.fillMaxHeight()
                    .clip(cardShape)
                    .background(Color(0x45122024))
                    .border(.75.dp, Color.White.copy(alpha = .09f), cardShape)
                    .padding(horizontal = 14.dp, vertical = 8.dp),
                verticalArrangement = if (needsScroll) Arrangement.spacedBy(6.dp) else Arrangement.SpaceBetween,
            ) {
                Text("画面与播放", style = tvTextStyle(12f, 16f, FontWeight.Medium), color = TvPlayerDesign.accent.copy(alpha = .85f))
                pictureRows.forEachIndexed { idx, row ->
                    SegmentedRow(row, isFirstRow = idx == 0, isLastRow = idx == pictureRows.lastIndex,
                        isLeftCard = true, isRightCard = !split)
                }
            }
        }
        val rightCard: @Composable (Modifier) -> Unit = { mod ->
            Column(
                mod.fillMaxHeight()
                    .clip(cardShape)
                    .background(Color(0x45122024))
                    .border(.75.dp, Color.White.copy(alpha = .09f), cardShape)
                    .padding(horizontal = 14.dp, vertical = 8.dp),
                verticalArrangement = if (needsScroll) Arrangement.spacedBy(6.dp) else Arrangement.SpaceBetween,
            ) {
                Text("常驻读数", style = tvTextStyle(12f, 16f, FontWeight.Medium), color = TvPlayerDesign.accent.copy(alpha = .85f))
                readoutRows.forEachIndexed { idx, row ->
                    SegmentedRow(row, isFirstRow = idx == 0, isLastRow = idx == readoutRows.lastIndex,
                        isLeftCard = !split, isRightCard = true)
                }
            }
        }

        if (split) {
            val rowMod = if (needsScroll) Modifier.fillMaxSize().verticalScroll(rememberScrollState()) else Modifier.fillMaxSize()
            Row(rowMod.then(if (needsScroll) Modifier.height(IntrinsicSize.Max) else Modifier),
                horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                leftCard(Modifier.weight(1f).fillMaxHeight())
                rightCard(Modifier.weight(1f).fillMaxHeight())
            }
        } else {
            Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)) {
                leftCard(Modifier.fillMaxWidth())
                rightCard(Modifier.fillMaxWidth())
            }
        }
    }
}

@Composable private fun TvSegmentedSettingOption(
    label: String, selected: Boolean, enabled: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier,
) {
    val interaction = remember { MutableInteractionSource() }
    val focused by interaction.collectIsFocusedAsState()
    val hovered by interaction.collectIsHoveredAsState()
    val shape = RoundedCornerShape(7.dp)
    val container = when {
        !enabled -> if (selected) Color.White.copy(alpha = .08f) else Color.Transparent
        focused -> PanelFocus
        hovered -> TvPlayerDesign.raised
        selected -> TvPlayerDesign.selected
        else -> Color.Transparent
    }
    val content = when {
        !enabled -> TvPlayerDesign.muted.copy(alpha = if (selected) .72f else .42f)
        focused -> PanelInk
        selected -> TvPlayerDesign.accent
        else -> TvPlayerDesign.text
    }
    Surface(
        onClick = onClick,
        enabled = enabled,
        interactionSource = interaction,
        modifier = modifier
            .border(
                when {
                    !enabled && selected -> .75.dp
                    focused -> 1.5.dp
                    selected -> .75.dp
                    else -> 0.dp
                },
                when {
                    !enabled && selected -> Color.White.copy(alpha = .16f)
                    focused -> PanelFocus
                    selected -> TvPlayerDesign.accent.copy(alpha = .68f)
                    else -> Color.Transparent
                },
                shape,
            )
            .hoverable(interaction, enabled = enabled)
            .tvTouch(onClick, enabled = enabled, interaction = interaction)
            .semantics { this.selected = selected },
        shape = ClickableSurfaceDefaults.shape(shape),
        scale = ClickableSurfaceDefaults.scale(focusedScale = 1f, pressedScale = 1f),
        border = ClickableSurfaceDefaults.border(focusedBorder = Border.None),
        colors = ClickableSurfaceDefaults.colors(
            containerColor = container,
            contentColor = content,
            focusedContainerColor = PanelFocus,
            focusedContentColor = PanelInk,
            pressedContainerColor = TvPlayerDesign.accent,
            pressedContentColor = PanelInk,
            disabledContainerColor = if (selected) Color.White.copy(alpha = .08f) else Color.Transparent,
            disabledContentColor = TvPlayerDesign.muted.copy(alpha = if (selected) .72f else .42f),
        ),
    ) {
        Box(Modifier.fillMaxSize().padding(horizontal = 4.dp), contentAlignment = Alignment.Center) {
            Text(
                label,
                style = tvTextStyle(12.5f, 16f, if (selected || focused) FontWeight.Medium else FontWeight.Normal),
                color = content,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable private fun TvPlayerSettings(rows: List<TvPlayerRow.Choice>, focus: TvPlayerPanelFocus) {
    val preferred = focus.initialKey?.takeIf { key -> key.startsWith("header/") || rows.any { it.key == key } }
        ?: rows.first().key
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val scale = LocalDensity.current.fontScale.coerceAtLeast(1f)
        val columns = tvSettingsColumns(rows.size, maxWidth, scale)
        val expanded = columns == rows.size
        val cellWidth = (maxWidth - 24.dp * (columns - 1)) / columns
        val lines = rows.chunked(columns)
        val gap = 16.dp
        val height = if (expanded) (maxHeight - 40.dp).coerceIn(120.dp * scale, 164.dp * scale) else
            ((maxHeight - gap * (lines.size - 1)) / lines.size).coerceIn(72.dp * scale, 92.dp * scale)
        Column(Modifier.fillMaxSize().wrapContentHeight(Alignment.CenterVertically)
            .verticalScroll(rememberScrollState())) {
            lines.forEachIndexed { line, group ->
                if (line > 0) Row(Modifier.fillMaxWidth().height(gap),
                    horizontalArrangement = Arrangement.spacedBy(24.dp), verticalAlignment = Alignment.CenterVertically) {
                    repeat(columns) {
                        Spacer(Modifier.weight(1f).padding(horizontal = 16.dp).height(1.dp)
                            .background(TvPlayerDesign.divider))
                    }
                }
                Row(Modifier.fillMaxWidth().height(height), verticalAlignment = Alignment.CenterVertically) {
                    group.forEachIndexed { column, item ->
                        if (column > 0) Spacer(Modifier.width(24.dp).wrapContentWidth().width(1.dp)
                            .fillMaxHeight(.66f).background(TvPlayerDesign.divider))
                        key(item.key) {
                            TvSettingDestination(item, expanded, cellWidth, focus.target(item.key, item.key == preferred,
                                Modifier.weight(1f).fillMaxHeight().focusProperties {
                                    if (line == 0) up = focus.header
                                    if (line == lines.lastIndex) down = FocusRequester.Cancel
                                    if (column == 0) left = FocusRequester.Cancel
                                    if (column == group.lastIndex) right = FocusRequester.Cancel
                                }))
                        }
                    }
                }
            }
        }
    }
}

@Composable private fun TvSettingDestination(item: TvPlayerRow.Choice, expanded: Boolean, cellWidth: Dp, modifier: Modifier) {
    val interaction = remember { MutableInteractionSource() }
    val focused by interaction.collectIsFocusedAsState()
    val hovered by interaction.collectIsHoveredAsState()
    val value = tvInfoValue(item.value)
    val marquee = (focused || hovered) && !LocalTvMotion.current.reduced
    val title = if (item.key == TvPlayerPage.INFO.name) "当前规格" else item.title
    val style = if (expanded) tvTextStyle(25, 34, FontWeight.Medium) else tvTextStyle(19, 26, FontWeight.Medium)
    val display = if (item.supporting != null) {
        val measure = rememberTextMeasurer()
        val width = with(LocalDensity.current) { (cellWidth - 34.dp).toPx() }
        remember(measure, value, item.supporting, width, style) {
            val full = "$value · ${item.supporting}"
            if (measure.measure(full, style, softWrap = false, maxLines = 1).size.width <= width) full else value
        }
    } else value
    Button(
        onClick = item.action, interactionSource = interaction,
        modifier = modifier.then(if (focused) Modifier.border(2.dp, PanelFocus, TvShape) else Modifier)
            .hoverable(interaction).tvTouch(item.action, interaction = interaction)
            .semantics { contentDescription = "${item.title}，$value" },
        contentPadding = PaddingValues(0.dp), shape = ButtonDefaults.shape(TvShape),
        scale = ButtonDefaults.scale(focusedScale = 1f), border = ButtonDefaults.border(focusedBorder = Border.None),
        colors = ButtonDefaults.colors(
            containerColor = if (hovered) TvPlayerDesign.raised else Color.Transparent,
            focusedContainerColor = TvPlayerDesign.selected, pressedContainerColor = TvPlayerDesign.raised,
            contentColor = TvPlayerDesign.text, focusedContentColor = TvPlayerDesign.text,
            pressedContentColor = TvPlayerDesign.text,
        ),
    ) {
        Column(Modifier.fillMaxSize().padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(if (expanded) 16.dp else 4.dp, Alignment.CenterVertically)) {
            val tint = if (focused) PanelFocus else TvPlayerDesign.secondary
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Icon(painterResource(requireNotNull(item.icon)), null, Modifier.size(24.dp), tint = tint)
                Text(title, Modifier.weight(1f), style = tvTextStyle(16, 24), color = tint,
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
                Icon(painterResource(Art.drawable.fileway_ic_expand_more), null,
                    Modifier.size(20.dp).rotate(-90f), tint = if (focused) PanelFocus else TvPlayerDesign.muted)
            }
            Text(display, if (marquee) Modifier.basicMarquee() else Modifier,
                style = style, maxLines = if (expanded && !marquee) 2 else 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

internal fun tvTrackColumns(count: Int, available: Dp, fontScale: Float): Int =
    if (count >= 4 && available >= 720.dp * fontScale.coerceAtLeast(1f) + 24.dp) 2 else 1

internal fun tvAdaptiveTrackColumns(
    count: Int, longestLabelDp: Dp, available: Dp, fontScale: Float,
): Int {
    if (count < 2) return 1
    val scale = fontScale.coerceAtLeast(1f)
    val gap = 10.dp
    val cellWidth = (available - gap) / 2
    val minNeeded = maxOf(220.dp * scale, longestLabelDp + 86.dp * scale)
    return if (cellWidth >= minNeeded) 2 else 1
}

@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable private fun TvPlayerTracks(
    tracks: List<TvPlayerRow.Choice>, focus: TvPlayerPanelFocus, modifier: Modifier, audio: Boolean,
    currentAudio: String?, decoder: String?,
) {
    val heroBrush = remember {
        androidx.compose.ui.graphics.Brush.verticalGradient(listOf(Color(0x5A182E30), Color(0x5A0D191C)))
    }
    val density = LocalDensity.current
    val measurer = rememberTextMeasurer()
    BoxWithConstraints(modifier.fillMaxWidth()) {
        val scale = density.fontScale.coerceAtLeast(1f)
        val split = audio && maxWidth >= 600.dp * scale
        val listAvailable = if (split) maxWidth - 288.dp * scale - 14.dp else maxWidth - 28.dp
        val gap = 10.dp
        val longestLabelDp = remember(tracks, density, measurer) {
            val style = tvTextStyle(16, 22, FontWeight.Medium)
            val maxPx = tracks.maxOfOrNull { row ->
                val text = listOfNotNull(row.title, row.supporting, row.value)
                    .filter { it.isNotBlank() && it != row.title }
                    .let { rest -> (listOf(row.title) + rest).joinToString("  ") }
                measurer.measure(text, style, softWrap = false, maxLines = 1).size.width
            } ?: 0
            with(density) { maxPx.toDp() }
        }
        val columns = tvAdaptiveTrackColumns(tracks.size, longestLabelDp, listAvailable - 28.dp, scale)
        val singleCompact = tracks.size == 1 && columns == 1 && longestLabelDp < listAvailable * 0.45f
        val cellWidth = (listAvailable - 28.dp - gap * (columns - 1)) / columns
        val keys = tracks.map { it.key }
        val requesters = remember(keys) { keys.associateWith { FocusRequester() } }
        val active = tracks.filter { it.enabled }.map { it.key }.toSet()
        var previousKeys by remember { mutableStateOf(keys) }
        LaunchedEffect(keys, active) {
            val focusedKey = focus.focusedBodyKey
            if (focusedKey != null && focusedKey in previousKeys && focusedKey !in active) {
                val index = previousKeys.indexOf(focusedKey)
                val adjacent = tracks.withIndex().filter { it.value.enabled }.minByOrNull { (position, _) ->
                    kotlin.math.abs(position - index)
                }?.value?.key
                if (adjacent != null) focus.retarget(adjacent)
                else if (focus.hasHeader) focus.header.requestFocus()
            }
            previousKeys = keys
        }
        val preferred = focus.initialKey?.takeIf { it in active }
            ?: tracks.firstOrNull { it.enabled && it.selected }?.key
            ?: tracks.firstOrNull { it.enabled }?.key
        fun target(index: Int) = tracks.getOrNull(index)?.key?.takeIf { it in active }?.let(requesters::getValue)
        val chrome = focus.initialKey?.let { it.startsWith("header/") || it.startsWith("group/") } == true
        val scroll = rememberScrollState()
        val countLabel = "共 ${tracks.count { it.key != "off" && it.key != "audio/off" && !it.key.endsWith("/-1") }} 条"
        @Composable fun TrackCard(mod: Modifier) {
            Column(
                mod.clip(PlayerCardShape).background(PlayerCardBg)
                    .border(.75.dp, PlayerCardBorder, PlayerCardShape)
                    .padding(horizontal = 14.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween) {
                    Text(if (audio) "可选音轨" else "可选字幕",
                        style = tvTextStyle(12f, 16f, FontWeight.Medium), color = TvPlayerDesign.accent.copy(alpha = .85f))
                    Text(countLabel, style = tvTextStyle(12f, 16f), color = TvPlayerDesign.secondary)
                }
                CompositionLocalProvider(LocalBringIntoViewSpec provides FullRowVisibility) {
                    Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(scroll),
                        verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        tracks.chunked(columns).forEachIndexed { rowIndex, row ->
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(gap)) {
                                row.forEachIndexed { column, track ->
                                    key(track.key) {
                                        val index = rowIndex * columns + column
                                        val slotModifier = if (singleCompact) Modifier.fillMaxWidth(0.5f) else Modifier.weight(1f)
                                        TvPlayerChoiceRow(track, focus.target(track.key, track.key == preferred && !chrome,
                                            slotModifier.heightIn(min = 48.dp)
                                                .focusRequester(requesters.getValue(track.key))
                                                .focusProperties {
                                                    left = if (column > 0) target(index - 1) ?: FocusRequester.Cancel
                                                        else if (focus.hasSection) focus.section else FocusRequester.Cancel
                                                    right = if (column + 1 < row.size) target(index + 1) ?: FocusRequester.Cancel
                                                        else FocusRequester.Cancel
                                                    up = target(index - columns) ?: if (rowIndex == 0 && focus.hasHeader) focus.header else FocusRequester.Cancel
                                                    down = target(index + columns)
                                                        ?: target((rowIndex + 1) * columns)
                                                        ?: FocusRequester.Default
                                                }), trackWidth = cellWidth.coerceAtLeast(120.dp))
                                    }
                                }
                                if (row.size < columns) repeat(columns - row.size) { Spacer(Modifier.weight(1f)) }
                            }
                        }
                    }
                }
            }
        }
        if (split) {
            val realAudioCount = tracks.count { it.key != "off" && it.key != "audio/off" && !it.key.endsWith("/-1") }
            val parts = currentAudio?.split("·")?.map { it.trim() }?.filter { it.isNotEmpty() }.orEmpty()
            val primaryAudioName = parts.firstOrNull() ?: "未选择音轨"
            val specPills = parts.drop(1)
            Row(Modifier.fillMaxSize(), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                Column(
                    Modifier.width(288.dp * scale).fillMaxHeight()
                        .clip(PlayerCardShape).background(heroBrush)
                        .border(.75.dp, Color.White.copy(alpha = .10f), PlayerCardShape)
                        .padding(horizontal = 16.dp, vertical = 14.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween) {
                        Text("当前音轨", style = tvTextStyle(12f, 16f, FontWeight.Medium), color = TvPlayerDesign.accent.copy(alpha = .85f))
                        Text("共 $realAudioCount 条", style = tvTextStyle(12f, 16f), color = TvPlayerDesign.secondary)
                    }
                    Text(primaryAudioName,
                        style = tvTextStyle(21, 28, FontWeight.Medium),
                        color = if (currentAudio != null && currentAudio != "已关闭") TvPlayerDesign.accent else TvPlayerDesign.text,
                        maxLines = 2, overflow = TextOverflow.Ellipsis)
                    if (specPills.isNotEmpty() || (decoder != null && currentAudio != null && currentAudio != "已关闭")) {
                        Spacer(Modifier.weight(1f))
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            specPills.forEach { pill ->
                                Box(Modifier.clip(RoundedCornerShape(6.dp))
                                    .background(Color(0x2856C7D6))
                                    .border(.75.dp, Color(0x5556C7D6), RoundedCornerShape(6.dp))
                                    .padding(horizontal = 8.dp, vertical = 3.dp)) {
                                    Text(pill, style = tvTextStyle(11.5f, 15f, FontWeight.Medium), color = Color(0xFFA7EBF4), maxLines = 1)
                                }
                            }
                            if (decoder != null && currentAudio != null && currentAudio != "已关闭") {
                                Box(Modifier.clip(RoundedCornerShape(6.dp))
                                    .background(Color.White.copy(alpha = .08f))
                                    .border(.75.dp, Color.White.copy(alpha = .12f), RoundedCornerShape(6.dp))
                                    .padding(horizontal = 8.dp, vertical = 3.dp)) {
                                    Text(decoder, style = tvTextStyle(11.5f, 15f, FontWeight.Medium), color = TvPlayerDesign.secondary, maxLines = 1)
                                }
                            }
                        }
                    }
                }
                TrackCard(Modifier.weight(1f).fillMaxHeight())
            }
        } else {
            TrackCard(Modifier.fillMaxSize())
        }
    }
}

@Composable private fun TvPlayerScroll(content: @Composable ColumnScope.() -> Unit) {
    Column(
        Modifier.fillMaxSize().wrapContentHeight(Alignment.CenterVertically).verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(8.dp), content = content,
    )
}

@Composable private fun TvPlayerMessage(text: String, focus: TvPlayerPanelFocus) {
    var focused by remember { mutableStateOf(false) }
    Text(text, focus.target("message", focus.initialKey?.startsWith("header/") != true,
        Modifier.fillMaxWidth().focusProperties { if (focus.hasHeader) up = focus.header })
        .onFocusChanged { focused = it.isFocused }.focusable()
        .border(2.dp, playerFocusColor(focused), TvShape).padding(12.dp)
        .then(if (focused) Modifier.basicMarquee() else Modifier),
        style = tvTextStyle(17, 25), color = TvPlayerDesign.secondary, maxLines = 1, overflow = TextOverflow.Ellipsis)
}

@Composable private fun TvPlayerNote(text: String, error: Boolean = false) {
    Text(text, Modifier.padding(horizontal = 12.dp, vertical = 2.dp), style = tvTextStyle(16, 22),
        color = if (error) Color(0xFFFFC1BA) else Color.White.copy(alpha = .74f),
        maxLines = 2, overflow = TextOverflow.Ellipsis)
}

internal fun tvInfoValue(value: String?): String = when (value?.trim()?.lowercase(Locale.ROOT)) {
    null, "", "null", "n/a", "missing" -> "暂无信息"
    "unknown", "未知", "unspecified" -> "未识别"
    "unsupported", "not supported" -> "不支持"
    else -> value.orEmpty().trim()
}

internal fun tvActiveStreamInfo(state: TvMediaState, player: PlayerState): String {
    val route = if (state.compatible) "SDR 兼容流" else "原始流"
    val codec = tvCodecLabel(player.sourceVideoCodec)
    val range = if (state.compatible) "SDR" else player.sourceDynamicRange
    val resolution = if (player.width > 0 && player.height > 0) {
        tvSourceQuality(player.width, player.height, null, range)
    } else {
        tvKnownSpec(range)?.let { raw ->
            when (raw.lowercase(Locale.ROOT)) {
                "pq" -> "HDR（PQ）"
                "hlg" -> "HDR（HLG）"
                "sdr" -> "SDR"
                "dolby-vision" -> "杜比视界"
                else -> raw
            }
        }
    }
    val summary = listOfNotNull(
        route,
        resolution,
        codec?.takeUnless { resolution?.contains(it, ignoreCase = true) == true },
    ).joinToString(" · ")
    return if (player.firstFrameRendered) summary else "$summary（等待首帧）"
}

/** During SDR conversion the player describes the converted stream, not the original file. */
internal fun tvSourceVideoInfo(state: TvMediaState, player: PlayerState): String {
    val codec = tvCodecLabel(state.info?.optString("videoCodec"))
        ?: tvCodecLabel(player.sourceVideoCodec.takeUnless { state.compatible })
    val rawRange = tvKnownSpec(state.info?.optString("dynamicRange"))
        ?: tvKnownSpec(player.sourceDynamicRange.takeUnless { state.compatible })
    val range = when (rawRange?.lowercase(Locale.ROOT)) {
        "pq" -> "HDR（PQ）"
        "hlg" -> "HDR（HLG）"
        "sdr" -> "SDR"
        "dolby-vision" -> "杜比视界"
        else -> rawRange
    }
    return listOfNotNull(codec, range).joinToString(" · ") { tvInfoValue(it) }.ifBlank {
        tvInfoValue(state.info?.optString("dynamicRange") ?: player.sourceDynamicRange.takeUnless { state.compatible })
    }
}

internal fun tvAudioInfo(state: TvMediaState, player: PlayerState): String? {
    fun describe(title: String, language: String, codec: String): String {
        val name = tvTrackTitle(title, language)
        val format = tvTrackFormat(codec)?.takeUnless { name.contains(it, ignoreCase = true) }
        return listOfNotNull(name, format).joinToString(" · ")
    }
    if (state.compatible) {
        if (state.sourceAudioOff) return "已关闭"
        return state.sourceAudio.firstOrNull { it.index == state.selectedSourceAudio }
            ?.let { describe(it.title, it.language, it.codec) }
    }
    if (player.selectedAudio == -1 && player.audio.any { it.id >= 0 }) return "已关闭"
    return player.audio.firstOrNull { it.id >= 0 && it.id == player.selectedAudio }
        ?.let { describe(it.title, it.language, it.codec) }
}

@Composable private fun TvPlayerInfo(model: TvModel, state: TvMediaState, player: PlayerState, cache: TvCacheState, focus: TvPlayerPanelFocus) {
    val scroll = rememberScrollState()
    val scope = rememberCoroutineScope()
    val video = state.file?.mediaKind() == MediaKind.VIDEO
    val catalog = LocalTvPlayerCatalog.current?.takeIf { it.accessible }
    val source = catalog?.variant
    var focused by remember { mutableStateOf(false) }
    val density = LocalDensity.current
    val step = with(density) { 48.dp.roundToPx() }
    BoxWithConstraints(focus.target("info", focus.initialKey?.startsWith("header/") != true, Modifier.fillMaxSize())
        .onFocusChanged { focused = it.isFocused }
        .tvRemoteKeys { event ->
            val delta = when (event.nativeKeyEvent.keyCode) {
                KeyEvent.KEYCODE_DPAD_DOWN -> step
                KeyEvent.KEYCODE_DPAD_UP -> -step
                else -> 0
            }
            when {
                delta == 0 -> false
                delta < 0 && !scroll.canScrollBackward -> { focus.header.requestFocus(); true }
                else -> { scope.launch { scroll.scrollTo((scroll.value + delta).coerceIn(0, scroll.maxValue)) }; true }
            }
        }.focusable()) {
        val twoColumns = maxWidth / LocalDensity.current.fontScale.coerceAtLeast(1f) >= 640.dp
        val sourceHeading = when {
            state.ugreenSource -> "绿联影视"
            state.downloadSource -> "本机下载"
            state.catalogSource -> "影视片库"
            state.compatible -> "SDR 兼容"
            else -> "原文件"
        }
        @Composable fun Source() {
            TvPlayerInfoGroup("片源与播放", Modifier.fillMaxHeight()) {
                TvPlayerInfoField("播放来源", listOfNotNull(sourceHeading, tvKnownSpec(source?.sourceLabel))
                    .distinct().joinToString(" · "))
                if (video) {
                    TvPlayerInfoField("原片视频", tvSourceVideoInfo(state, player))
                    if (state.fileSource) {
                        TvPlayerInfoField("请求模式", state.mode.title)
                        TvPlayerInfoField("实际播放流", tvActiveStreamInfo(state, player))
                    }
                }
                tvAudioInfo(state, player)?.let { TvPlayerInfoField("当前音轨", it) }
                val duration = state.sourceDurationMs.takeIf { it > 0 }
                    ?: player.durationMs.takeIf { !state.compatible && it > 0 }
                duration?.let { TvPlayerInfoField("总时长", tvTime(it)) }
            }
        }
        @Composable fun Output() {
            TvPlayerInfoGroup("解码与输出", Modifier.fillMaxHeight()) {
                if (video) {
                    if (player.width > 0 && player.height > 0) TvPlayerInfoField("画面尺寸", "${player.width} × ${player.height}")
                    TvPlayerInfoField("解码输出", tvOutputSignal(player))
                    TvPlayerInfoField("视频解码器", listOfNotNull(tvKnownSpec(player.videoDecoderKind), tvKnownSpec(player.videoDecoder))
                        .joinToString(" · ").ifBlank { tvInfoValue(player.videoDecoder) })
                }
                if (tvKnownSpec(player.audioDecoder) != null || player.selectedAudio >= 0) {
                    TvPlayerInfoField("音频解码器", tvInfoValue(player.audioDecoder))
                }
                if (player.audioRenderedBuffers > 0 || player.audioSkippedBuffers > 0) {
                    TvPlayerInfoField("音频缓冲块", "输出 ${player.audioRenderedBuffers} · 跳过 ${player.audioSkippedBuffers}")
                }
            }
        }
        @Composable fun FileDetails() {
            TvPlayerInfoGroup("媒体文件", Modifier.fillMaxHeight()) {
                TvPlayerInfoField("名称", state.file?.name?.takeIf { it.isNotBlank() } ?: "暂无信息")
                tvKnownSpec(source?.editionName)?.let { TvPlayerInfoField("版本", it) }
                val size = (source?.size ?: state.file?.size)?.takeIf { it > 0 }
                val spec = listOfNotNull(tvKnownSpec(catalog?.quality), size?.let(::tvSize))
                if (spec.isNotEmpty()) TvPlayerInfoField("文件规格", spec.joinToString(" · "))
                if (state.fileSource) state.file?.path?.takeIf { it.isNotBlank() }?.let { TvPlayerInfoField("路径", it) }
            }
        }
        @Composable fun Buffering() {
            TvPlayerInfoGroup("缓冲与传输", Modifier.fillMaxHeight()) {
                val bufferEnd = player.bufferedPositionMs.takeIf {
                    it > player.positionMs && (player.firstFrameRendered || !video && player.audioRenderedBuffers > 0)
                }?.plus(state.sourceOffsetMs)
                TvPlayerInfoField("连续缓冲至", bufferEnd?.let(::tvTime) ?: "暂无时间范围")
                if (video && !state.downloadSource) {
                    TvPlayerInfoField("磁盘缓存 / 上限", "${tvSize(cache.usedBytes)} / ${tvSize(cache.limitBytes)}")
                    val ranges = cache.ranges.firstOrNull()?.let { range ->
                        val first = "${tvTime(range.startMs)}–${tvTime(range.endMs)}"
                        if (cache.ranges.size == 1) first else "$first 等 ${cache.ranges.size} 段"
                    }
                    TvPlayerInfoField("缓存时间范围", ranges ?: "暂无时间范围")
                    TvPlayerInfoField("传输速度", tvSpeed(cache.bytesPerSecond))
                    val status = cache.feedback ?: when {
                        cache.prefetchPaused -> "预缓冲已暂停"
                        else -> when (cache.io.ahead) {
                            PlaybackAhead.FOREGROUND -> "前台读取中"
                            PlaybackAhead.WAITING_FOR_SPACE -> "等待可回收空间"
                            PlaybackAhead.BUFFERED_TO_END -> "后续已缓冲"
                            PlaybackAhead.UNKNOWN -> "—"
                        }
                    }
                    TvPlayerInfoField("缓冲状态", status)
                }
            }
        }
        val width = ((maxWidth - 16.dp - 12.dp) / 2).takeIf { twoColumns }
        Column(Modifier.fillMaxSize().padding(end = 14.dp).verticalScroll(scroll),
            verticalArrangement = Arrangement.spacedBy(12.dp)) {
            TvPlayerPair(width, 12.dp, Alignment.Top, equalHeight = true, start = { Source() }, end = { Output() })
            TvPlayerPair(width, 12.dp, Alignment.Top, equalHeight = true, start = { FileDetails() }, end = { Buffering() })
        }
        val maxScroll = scroll.maxValue
        if (maxScroll in 1 until Int.MAX_VALUE || focused) {
            val thumbColor = if (focused) TvPlayerDesign.focus else TvPlayerDesign.outline
            Canvas(Modifier.align(Alignment.CenterEnd).fillMaxHeight().width(4.dp)) {
                val trackHeight = size.height
                val range = maxScroll.takeIf { it in 1 until Int.MAX_VALUE }?.toFloat() ?: 0f
                val thumb = (trackHeight * trackHeight / (trackHeight + range))
                    .coerceIn(minOf(24.dp.toPx(), trackHeight), trackHeight)
                val start = if (range == 0f) 0f else (trackHeight - thumb) * scroll.value / range
                val radius = CornerRadius(2.dp.toPx())
                drawRoundRect(TvPlayerDesign.divider, cornerRadius = radius)
                drawRoundRect(thumbColor,
                    topLeft = Offset(0f, start), size = Size(size.width, thumb), cornerRadius = radius)
            }
        }
    }
}

@Composable private fun TvPlayerInfoGroup(title: String, modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    Column(
        modifier.fillMaxWidth().clip(PlayerCardShape).background(PlayerCardBg)
            .border(.75.dp, PlayerCardBorder, PlayerCardShape)
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Text(title, Modifier.padding(bottom = 2.dp), style = tvTextStyle(12.5f, 17f, FontWeight.Medium), color = TvPlayerDesign.accent.copy(alpha = .9f))
        content()
    }
}

@Composable private fun TvPlayerInfoField(title: String, value: String) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(title, Modifier.width(104.dp * LocalDensity.current.fontScale).alignByBaseline(),
            style = tvTextStyle(14, 22), color = TvPlayerDesign.secondary)
        Text(value, Modifier.weight(1f).alignByBaseline(), style = tvTextStyle(16, 24), color = TvPlayerDesign.text)
    }
}

@Composable private fun ColumnScope.TvSubtitleFiles(
    model: TvModel, state: TvMediaState, player: PlayerState, focus: TvPlayerPanelFocus,
    onBack: () -> Unit, onBrowserBack: ((() -> Unit)?) -> Unit, subtitleLoading: Boolean, onSelectSubtitle: () -> Unit,
) {
    data class Location(val path: String, val wire: String, val row: String? = null)
    val owner = model.context
    val source = state.file
    val mediaEpoch = model.media.controlEpoch
    val scope = rememberCoroutineScope()
    val firstWire = remember(source?.mediaKey, state.fileSource) {
        if (!state.fileSource) "/"
        else {
            val wire = source?.wirePath?.takeIf { it.isNotEmpty() && !it.startsWith("/@catalog/") && !it.startsWith("/@ugreen/") }
                ?: source?.path?.takeIf { it.isNotBlank() && '\uFFFD' !in it }?.let { SearchResult.encodePath(it) }
            wire?.substringBeforeLast('/')?.ifBlank { "/" }?.let {
                runCatching { recentAccessWireIdentity(it) }.getOrNull()
            } ?: "/"
        }
    }
    var location by remember {
        mutableStateOf(Location(if (firstWire == "/" || !state.fileSource) "/" else source?.path?.substringBeforeLast('/')?.ifBlank { "/" } ?: "/", firstWire))
    }
    val history = remember { mutableStateListOf<Location>() }
    var entries by remember { mutableStateOf<List<ResourceRef>>(emptyList()) }
    var busy by remember { mutableStateOf(true) }
    var error by remember { mutableStateOf<String?>(null) }
    var refresh by remember { mutableIntStateOf(0) }
    var generation by remember { mutableLongStateOf(0L) }
    fun isCurrent(token: Long, requested: Location) = generation == token && location == requested &&
        model.context === owner && model.media.controlEpoch == mediaEpoch && model.media.state.value.file?.mediaKey == source?.mediaKey
    fun message(failure: Exception): String = when ((failure as? ServiceException)?.status) {
        401 -> "登录已过期，请重新连接"
        403 -> "当前账号不能读取这个目录"
        404 -> "目录不存在，请返回上一级"
        else -> failure.message ?: "目录读取失败，请重试"
    }
    fun open(next: Location) {
        generation++
        entries = emptyList()
        error = null
        busy = true
        location = next
        refresh++
        focus.retarget(next.row)
    }
    fun navigate(path: String, wire: String, row: String) {
        history.add(location.copy(row = row))
        open(Location(path, wire))
    }
    fun previous() {
        if (history.isNotEmpty()) open(history.removeAt(history.lastIndex))
    }
    LaunchedEffect(owner?.owner, location.wire, refresh) {
        val requested = location
        val token = generation
        if (owner == null) {
            busy = false
            error = "当前未连接到服务器，请先登录"
            return@LaunchedEffect
        }
        busy = true
        error = null
        try {
            val all = TvModel.directoryFiles(owner.api.request("GET", "/api/resources${requested.wire}"))
            val filtered = all.filter { it.directory || isExternalSubtitle(it.name) }
                .sortedWith(compareByDescending<ResourceRef> { it.directory }.thenBy { it.name.lowercase(Locale.ROOT) })
            if (isCurrent(token, requested)) entries = filtered
        } catch (failure: Exception) {
            if (failure is CancellationException) throw failure
            if (isCurrent(token, requested)) {
                entries = emptyList()
                error = message(failure)
            }
        } finally {
            if (isCurrent(token, requested)) busy = false
        }
    }
    fun stepUp() {
        if (history.isNotEmpty()) open(history.removeAt(history.lastIndex))
        else if (location.wire != "/") open(Location(location.path.substringBeforeLast('/').ifBlank { "/" },
            location.wire.substringBeforeLast('/').ifBlank { "/" }, "parent"))
    }
    DisposableEffect(history.size, location.wire) {
        onBrowserBack(if (history.isNotEmpty() || location.wire != "/") ::stepUp else null)
        onDispose { onBrowserBack(null) }
    }
    val selected = model.media.player.importedSubtitleIdentity(player.selectedSubtitle)?.sourceKey
    val canGoUp = history.isNotEmpty() || location.wire != "/"
    val tiles = buildList {
        entries.forEach { file ->
            add(TvSubtitleTile(
                key = file.mediaKey,
                title = file.name,
                directory = file.directory,
                selected = !file.directory && selected == "external:${file.mediaKey}",
                enabled = !busy && (file.directory || file.size > 0),
            ) {
                if (file.directory) navigate(file.path, file.wirePath, file.mediaKey)
                else {
                    onSelectSubtitle()
                    model.media.selectExternalSubtitle(file)
                }
            })
        }
    }
    Box(Modifier.weight(1f).fillMaxWidth()) {
        key(location.wire) {
            TvSubtitleBrowserGrid(
                title = "服务器字幕",
                pathLabel = location.path,
                countLabel = if (!busy && error == null) "${entries.size} 项" else null,
                tiles = tiles,
                focus = focus,
                onBack = {
                    if (canGoUp) stepUp()
                    else {
                        onBrowserBack(null)
                        onBack()
                    }
                },
                backLabel = if (canGoUp) "上一级" else "返回",
                loading = busy,
                statusText = if (busy) "正在读取目录…" else null,
                errorText = error,
                onRetry = if (error != null) ({
                    focus.retarget("retry")
                    generation++
                    entries = emptyList()
                    refresh++
                }) else null,
                emptyText = "此目录没有字幕或子文件夹",
            )
        }
        if (subtitleLoading) {
            TvSubtitleStatus(
                detail = state.subtitleLoadDetail,
                source = model.media.player.subtitleReadProgress.takeIf { player.subtitleLoading },
                style = TvSubtitleStatusStyle.OVERLAY,
            )
        }
    }
}

@Composable
private fun ColumnScope.TvPlayerSingleQueueCard(
    model: TvModel,
    state: TvMediaState,
    file: ResourceRef,
    player: PlayerState,
    catalog: TvPlayerCatalog?,
    focus: TvPlayerPanelFocus,
) {
    val interfaceState by model.state.collectAsStateWithLifecycle()
    val listMode = interfaceState.display.playerQueueListMode
    val toggleFocus = remember { FocusRequester() }
    val displayTitle = catalog?.title?.takeIf(String::isNotBlank) ?: file.name
    val resolutionLabel = if (player.width > 0 && player.height > 0) when {
        player.height >= 2000 || player.width >= 3800 -> "4K"
        player.height >= 1000 || player.width >= 1900 -> "1080P"
        player.height >= 700 || player.width >= 1200 -> "720P"
        else -> "${player.height}P"
    } else null
    val metaParts = buildList {
        add("第 1 / 1 项")
        resolutionLabel?.let(::add)
        if (file.size > 0) add(tvSize(file.size))
        add(player.phase)
    }
    Column(Modifier.weight(1f).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        TvPanelViewModeBar(
            leading = {
                Text(
                    "第 1 / 1 项",
                    style = tvTextStyle(13.5f, 18f, FontWeight.Medium).copy(fontFeatureSettings = "tnum"),
                    color = TvPlayerDesign.secondary,
                    maxLines = 1,
                )
            },
            firstLabel = "卡片",
            secondLabel = "列表",
            secondActive = listMode,
            onSelectSecond = model::setPlayerQueueListMode,
            toggleKey = "header/single-queue-mode",
            toggleRequester = toggleFocus,
            focus = focus,
        )
        val interaction = remember { MutableInteractionSource() }
        val focused by interaction.collectIsFocusedAsState()
        val itemShape = RoundedCornerShape(if (listMode) 12.dp else 14.dp)
        if (!listMode) {
            Surface(
                onClick = {},
                interactionSource = interaction,
                shape = ClickableSurfaceDefaults.shape(itemShape),
                scale = ClickableSurfaceDefaults.scale(focusedScale = 1f, pressedScale = 1f),
                border = ClickableSurfaceDefaults.border(focusedBorder = Border.None),
                colors = ClickableSurfaceDefaults.colors(
                    containerColor = Color(0x45122024),
                    focusedContainerColor = Color(0x701B2E34),
                    contentColor = TvPlayerDesign.text,
                    focusedContentColor = TvPlayerDesign.text,
                ),
                modifier = focus.target(
                    "single-queue",
                    focus.initialKey == null || focus.initialKey == "single-queue",
                    Modifier.widthIn(max = 620.dp).fillMaxWidth()
                        .focusProperties { up = toggleFocus }
                        .border(
                            if (focused) 2.dp else .75.dp,
                            if (focused) LocalTvPalette.current.focus else Color.White.copy(alpha = .12f),
                            itemShape,
                        ),
                ),
            ) {
                Row(
                    Modifier.fillMaxWidth().padding(12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(16.dp),
                ) {
                    Box(Modifier.width(176.dp).aspectRatio(16f / 9f).clip(RoundedCornerShape(10.dp))) {
                        TvPlayerQueueArtwork(model, state, file, Modifier.fillMaxSize(), RoundedCornerShape(0.dp))
                        Text(
                            "播放中",
                            Modifier.align(Alignment.BottomStart).padding(6.dp)
                                .clip(RoundedCornerShape(4.dp))
                                .background(Color(0xD80A1417))
                                .padding(horizontal = 6.dp, vertical = 2.dp),
                            style = tvTextStyle(11f, 14f, FontWeight.Medium),
                            color = TvPlayerDesign.accent,
                        )
                    }
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(
                            displayTitle,
                            Modifier.then(if (focused) Modifier.basicMarquee() else Modifier),
                            style = tvTextStyle(17, 23, FontWeight.SemiBold),
                            color = TvPlayerDesign.text,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            metaParts.joinToString("  ·  "),
                            style = tvTextStyle(13, 18),
                            color = TvPlayerDesign.secondary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        if (displayTitle != file.name) {
                            Text(
                                file.name,
                                style = tvTextStyle(12, 16),
                                color = TvPlayerDesign.muted,
                                maxLines = 1,
                                overflow = TextOverflow.MiddleEllipsis,
                            )
                        }
                    }
                }
            }
        } else {
            val compactMeta = buildList {
                resolutionLabel?.let(::add)
                if (file.size > 0) add(tvSize(file.size))
                add(player.phase)
            }.joinToString(" · ")
            Surface(
                onClick = {},
                interactionSource = interaction,
                shape = ClickableSurfaceDefaults.shape(itemShape),
                scale = ClickableSurfaceDefaults.scale(focusedScale = 1f, pressedScale = 1f),
                border = ClickableSurfaceDefaults.border(focusedBorder = Border.None),
                colors = ClickableSurfaceDefaults.colors(
                    containerColor = Color(0x45122024),
                    focusedContainerColor = Color(0x701B2E34),
                    contentColor = TvPlayerDesign.text,
                    focusedContentColor = TvPlayerDesign.text,
                ),
                modifier = focus.target(
                    "single-queue",
                    focus.initialKey == null || focus.initialKey == "single-queue",
                    Modifier.fillMaxWidth().heightIn(min = 58.dp)
                        .focusProperties { up = toggleFocus }
                        .border(
                            if (focused) 2.dp else .75.dp,
                            if (focused) LocalTvPalette.current.focus else Color.White.copy(alpha = .12f),
                            itemShape,
                        ),
                ),
            ) {
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    Text(
                        "01",
                        style = tvTextStyle(14f, 18f, FontWeight.SemiBold).copy(fontFeatureSettings = "tnum"),
                        color = TvPlayerDesign.accent,
                    )
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(
                            displayTitle,
                            Modifier.then(if (focused) Modifier.basicMarquee() else Modifier),
                            style = tvTextStyle(15.5f, 21f, FontWeight.Medium),
                            color = TvPlayerDesign.text,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        if (displayTitle != file.name) {
                            Text(
                                file.name,
                                style = tvTextStyle(11.5f, 15f),
                                color = TvPlayerDesign.muted,
                                maxLines = 1,
                                overflow = TextOverflow.MiddleEllipsis,
                            )
                        }
                    }
                    if (compactMeta.isNotBlank()) {
                        Text(
                            compactMeta,
                            style = tvTextStyle(12.5f, 17f).copy(fontFeatureSettings = "tnum"),
                            color = TvPlayerDesign.secondary,
                            maxLines = 1,
                        )
                    }
                    Text(
                        "播放中",
                        Modifier.clip(RoundedCornerShape(6.dp))
                            .background(TvPlayerDesign.selected)
                            .border(.75.dp, TvPlayerDesign.accent.copy(alpha = .5f), RoundedCornerShape(6.dp))
                            .padding(horizontal = 8.dp, vertical = 3.dp),
                        style = tvTextStyle(11.5f, 15f, FontWeight.Medium),
                        color = TvPlayerDesign.accent,
                        maxLines = 1,
                    )
                }
            }
        }
    }
}
