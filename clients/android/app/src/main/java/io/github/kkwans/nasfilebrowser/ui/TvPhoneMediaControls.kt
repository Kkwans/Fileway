package io.github.kkwans.nasfilebrowser.ui

import io.github.kkwans.nasfilebrowser.app.tvOperationFeedback

import androidx.compose.foundation.background
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.zIndex
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import io.github.kkwans.nasfilebrowser.ui.designsystem.FilewayTheme
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.media3.common.MimeTypes
import io.github.kkwans.fileway.design.R as Art
import io.github.kkwans.fileway.remote.RemoteSnapshot
import io.github.kkwans.nasfilebrowser.app.ClientModel
import io.github.kkwans.nasfilebrowser.app.TvControlModel
import io.github.kkwans.nasfilebrowser.app.TvSubtitleSource
import io.github.kkwans.nasfilebrowser.app.subtitlePosition
import io.github.kkwans.nasfilebrowser.data.TextSubtitleAppearance
import io.github.kkwans.nasfilebrowser.data.TextSubtitleArea
import io.github.kkwans.nasfilebrowser.data.parsePlaybackRate
import io.github.kkwans.nasfilebrowser.data.parseSubtitleDelayMillis
import io.github.kkwans.nasfilebrowser.player.CachedPlaybackRange
import io.github.kkwans.nasfilebrowser.player.PlaybackAhead
import io.github.kkwans.nasfilebrowser.ui.designsystem.FilewaySelectionRow
import io.github.kkwans.nasfilebrowser.ui.medialibrary.LocalMediaArtworkBinding
import io.github.kkwans.nasfilebrowser.ui.medialibrary.MediaImage
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.collectLatest
import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.roundToLong

private enum class RemoteMediaPanel(val title:String, val subtitleSource: TvSubtitleSource? = null) {
    AUDIO("音轨"), SUBTITLE("字幕"), SERVER_SUBTITLES("TV 当前服务器", TvSubtitleSource.SERVER),
    LOCAL_SUBTITLES("TV 本机字幕", TvSubtitleSource.LOCAL), SIDECARS("同目录外挂"),
    APPEARANCE("字幕调整"), FONT("字幕字体"),
    SPEED("播放速度"), OPTIONS("播放设置"), QUEUE("队列"), CATALOG_EPISODES("选集"),
}

/** The same phone components and source-fenced actions across video, music and images. */
@Composable internal fun TvPhoneMediaControls(
    phone: ClientModel,
    model: TvControlModel,
    snapshot: RemoteSnapshot,
    compact: Boolean = false,
    onSeekDraggingChange: (Boolean) -> Unit = {},
    onBrowse: () -> Unit,
) {
    val owner="${snapshot.connectionId}/${snapshot.sessionEpoch}/${snapshot.mediaEpoch}"
    var panel by remember(owner){mutableStateOf<RemoteMediaPanel?>(null)}
    val player=snapshot.content.optJSONObject("playback")?:JSONObject()
    val cache = snapshot.content.optJSONObject("cache")
    val queue=snapshot.content.optJSONObject("queue")?:JSONObject()
    val index=queue.optInt("index",-1);val count=queue.optInt("count",0)
    val mediaName=snapshot.content.optJSONObject("media")?.optString("name")?.takeIf{it.isNotBlank()&&it!="null"}?:"TV 媒体"
    val matchedMedia = rememberTvMatchedMedia(phone, snapshot, mediaName)
    val canSelectEpisodes = matchedMedia?.episode != null && phone.previewImageLoader != null &&
        snapshot.capabilities.optInt("catalogEpisodeControl") > 0
    fun send(operation:String,payload:JSONObject=JSONObject())=model.commandFor(snapshot,operation,payload)
    if(snapshot.scene !in setOf("VIDEO","AUDIO","IMAGE")) {
        Column(Modifier.fillMaxWidth().padding(vertical = 24.dp), horizontalAlignment=Alignment.CenterHorizontally,
            verticalArrangement=Arrangement.spacedBy(12.dp)) {
            Text("TV 当前没有打开媒体",style=MaterialTheme.typography.titleMedium)
            FilewayOutlinedButton(onClick=onBrowse){Text("浏览 TV 文件")}
        };return
    }
    val compactTransport = compact && snapshot.scene != "IMAGE"
    val transportWidth = if (compactTransport) 480.dp else TvRemoteStyle.panelWidth
    val viewport = remember { RemoteSeekViewport() }
    Column(Modifier.fillMaxWidth().onPlaced { viewport.host = it },
        verticalArrangement = Arrangement.spacedBy(if (compactTransport) 4.dp else 12.dp)) {
        val media = snapshot.content.optJSONObject("media")
        val mediaId = media?.label("id").orEmpty()
        val mediaLabel=when(snapshot.scene){"VIDEO"->"视频";"AUDIO"->"音乐";else->"图片"}
        // A catalog item also carries a media ID, but preview.open accepts only server files.
        val hasPreview = !snapshot.content.has("catalog") && media != null && mediaId.isNotEmpty() &&
            !media.optBoolean("directory") && media.optString("kind", snapshot.scene) == snapshot.scene &&
            snapshot.capabilities.optInt("mediaPreview") > 0
        val revision = media?.optString("modified").orEmpty()
        val details: @Composable () -> Unit = {
            Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(mediaName, style = MaterialTheme.typography.titleMedium, textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth(), overflow = TextOverflow.Ellipsis, maxLines = 3)
                Text(mediaLabel, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        val hasQueue = canSelectEpisodes || count > 0
        val queueTitle = if (canSelectEpisodes) "选集" else if (index >= 0) "队列 · ${index + 1} / $count" else "队列 · $count 项"
        val openQueue = { panel = if (canSelectEpisodes) RemoteMediaPanel.CATALOG_EPISODES else RemoteMediaPanel.QUEUE }
        val queueAction: @Composable () -> Unit = {
            if (hasQueue) {
                FilewayOutlinedButton(
                    onClick = openQueue,
                    modifier = Modifier.align(Alignment.CenterHorizontally).widthIn(max = transportWidth).fillMaxWidth().heightIn(min = 48.dp),
                ) {
                    FilewayIcon(Art.drawable.fileway_ic_playlist_play, null, Modifier.size(22.dp))
                    Spacer(Modifier.width(8.dp))
                    Text(queueTitle)
                }
            }
        }
        if(snapshot.scene=="IMAGE") {
            TvRemotePanel {
                if (hasPreview) TvRemoteImagePager(model, snapshot, queue, mediaId, mediaName, compact)
                details()
            }
            val image=snapshot.content.optJSONObject("image")?:JSONObject()
            val actual=image.optDouble("scale",1.0).toFloat().coerceIn(1f,3f)
            var preview by remember(owner){mutableStateOf<Float?>(null)}
            var requested by remember(owner){mutableStateOf<Float?>(null)}
            LaunchedEffect(actual,requested){if(requested?.let{kotlin.math.abs(actual-it)<.02f}==true)requested=null}
            LaunchedEffect(requested){if(requested!=null){delay(5000);requested=null}}
            Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.SpaceBetween,verticalAlignment=Alignment.CenterVertically) {
                FilewayIconButton(onClick={send("image.previous")},enabled=index>0){FilewayIcon(Art.drawable.fileway_ic_skip_previous,"上一张")}
                Text(if(index>=0)"${index+1} / $count"else "",style=MaterialTheme.typography.titleMedium)
                FilewayIconButton(onClick={send("image.next")},enabled=index>=0&&index<count-1){FilewayIcon(Art.drawable.fileway_ic_skip_next,"下一张")}
            }
            Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically) {
                Text("缩放 ${((preview?:requested?:actual)*100).toInt()}%",Modifier.weight(1f))
                FilewayTextButton(onClick={preview=null;requested=1f;send("image.setTransform",JSONObject().put("scale",1).put("x",0).put("y",0))}){Text("适合屏幕")}
            }
            val setPagerLocked = LocalTvPagerSwipeLock.current
            Box(
                Modifier.fillMaxWidth()
                    .pointerInput(Unit) {
                        awaitEachGesture {
                            awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                            setPagerLocked(true)
                            try {
                                do {
                                    val event = awaitPointerEvent(pass = PointerEventPass.Initial)
                                } while (event.changes.any { it.pressed })
                            } finally {
                                setPagerLocked(false)
                            }
                        }
                    },
            ) {
                PlayerSlider(preview?:requested?:actual,3f,"TV 图片缩放",true,{preview=it},finish={preview?.let{requested=it;send("image.setTransform",JSONObject().put("scale",it).put("x",image.optDouble("x")).put("y",image.optDouble("y")))};preview=null},minimum=1f,mediaSurface=false,description="${((preview?:requested?:actual)*100).toInt()}%")
            }
            if(actual>1f) {
                Text("移动图片",style=MaterialTheme.typography.labelLarge)
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf("左" to (-.2 to 0.0),"上" to (0.0 to -.2),"下" to (0.0 to .2),"右" to (.2 to 0.0)).forEach{(label,delta)->
                        FilewayOutlinedButton(modifier = Modifier.weight(1f).heightIn(min = 48.dp), contentPadding = PaddingValues(4.dp), onClick={send("image.setTransform",JSONObject().put("scale",actual).put("x",(image.optDouble("x")+delta.first).coerceIn(-1.0,1.0)).put("y",(image.optDouble("y")+delta.second).coerceIn(-1.0,1.0)))}){Text(label)}
                    }
                }
            }
            queueAction()
        } else {
            val knownDuration=player.optLong("durationMs").coerceAtLeast(0)
            val duration=knownDuration.coerceAtLeast(1)
            val position=player.optLong("positionMs").coerceAtLeast(0).let{if(knownDuration>0)it.coerceAtMost(duration)else it}
            val bufferedThrough = player.optLong("bufferedMs", -1).takeIf {
                knownDuration > 0 && it > position && !player.optBoolean("seeking") && !player.optBoolean("preparing")
            }?.coerceAtMost(knownDuration)
            val cachedIntervals = remoteCacheIntervals(cache, knownDuration)
            val cached = cachedIntervals.progressFractions(duration)
            val seek = remember(owner, mediaId, snapshot.scene, knownDuration) { RemoteSeekState() }
            seek.Observe(snapshot.revision, position, player.optBoolean("seeking") || player.optBoolean("preparing"),
                player.label("seekError"))
            val timeline: @Composable (Modifier) -> Unit = { modifier ->
                RemoteSeekTimeline(phone, snapshot, seek, position, knownDuration, player.optBoolean("seekable"),
                    bufferedThrough, cached, modifier, viewport, onDraggingChange = onSeekDraggingChange) { target ->
                    send("playback.seekTo", JSONObject().put("positionMs", target))
                }
            }
            val largeText = LocalDensity.current.fontScale > 1.3f
            val inlineTimeline = compactTransport && !largeText
            // Reserve the longest timestamp so crossing 9:59 or 59:59 cannot move the track under the finger.
            val clockWidth = if (inlineTimeline) {
                val measurer = rememberTextMeasurer()
                val style = FilewayTheme.text.numeric
                val template = tvRemoteTime(duration).map { if (it.isDigit()) '8' else it }.joinToString("")
                val pixels = remember(measurer, template, style) { measurer.measure(template, style).size.width }
                with(LocalDensity.current) { pixels.toDp() }
            } else 0.dp
            val clock: @Composable () -> Unit = {
                Row(Modifier.fillMaxWidth().zIndex(if (inlineTimeline) 1f else 0f),
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(tvRemoteTime(seek.shown(position)), Modifier.widthIn(min = clockWidth),
                        style = FilewayTheme.text.numeric, color = MaterialTheme.colorScheme.primary)
                    if (inlineTimeline) timeline(Modifier.weight(1f))
                    else if (largeText) Spacer(Modifier.weight(1f))
                    else Box(Modifier.weight(1f), contentAlignment = Alignment.Center) { RemotePlaybackStatus(player) }
                    Text(if (knownDuration > 0) tvRemoteTime(duration) else "--:--", style = FilewayTheme.text.clock,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                if (largeText) RemotePlaybackStatus(player)
            }
            if (compactTransport) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    val art = matchedMedia?.backdrop
                    val loader = phone.previewImageLoader
                    val thumbnail = Modifier.size(40.dp).clip(TvRemoteStyle.shape)
                        .background(MaterialTheme.colorScheme.surfaceContainerHigh)
                    if (matchedMedia != null && art != null && loader != null) {
                        CompositionLocalProvider(LocalMediaArtworkBinding provides matchedMedia.binding) {
                            MediaImage(art, loader, thumbnail, framed = false, maxDecodePx = 256, showPlaceholder = false)
                        }
                    } else if (hasPreview) {
                        TvRemoteArtwork(model, snapshot, mediaId, mediaName, thumbnail,
                            scale = ContentScale.Crop, contentRevision = revision, imageOnly = true)
                    }
                    Text(matchedMedia?.episodeTitle ?: matchedMedia?.title ?: mediaName, Modifier.weight(1f), style = MaterialTheme.typography.titleMedium,
                        maxLines = 1, overflow = TextOverflow.Ellipsis)
                    matchedMedia?.let { TvWorkDetailsButton(it, phone) }
                    if (inlineTimeline) Box(Modifier.widthIn(max = 176.dp)) { RemotePlaybackStatus(player, maxLines = 2) }
                }
                if (!inlineTimeline) timeline(Modifier.fillMaxWidth())
                clock()
            } else {
                // The preview may need the space below the card when its top has scrolled offscreen.
                Column(Modifier.fillMaxWidth().zIndex(1f)
                    .background(MaterialTheme.colorScheme.surface, TvRemoteStyle.shape).padding(TvRemoteStyle.gap),
                    verticalArrangement = Arrangement.spacedBy(TvRemoteStyle.gap)) {
                    val matched = matchedMedia
                    val posterSeekable = player.optBoolean("seekable") && knownDuration > 0L
                    var posterDragging by remember(owner, mediaId) { mutableStateOf(false) }
                    val setPagerLocked = LocalTvPagerSwipeLock.current
                    val posterSprite = if (snapshot.scene == "VIDEO")
                        rememberRemoteSprite(phone, snapshot, posterSeekable && posterDragging) else null
                    DisposableEffect(owner, mediaId) {
                        onDispose {
                            if (posterDragging) {
                                posterDragging = false
                                onSeekDraggingChange(false)
                                setPagerLocked(false)
                            }
                        }
                    }
                    Box(
                        Modifier
                            .fillMaxWidth()
                            .pointerInput(posterSeekable, knownDuration, position, snapshot.revision) {
                                if (!posterSeekable) return@pointerInput
                                val slop = viewConfiguration.touchSlop
                                awaitEachGesture {
                                    val down = awaitFirstDown(requireUnconsumed = false)
                                    var active = false
                                    var startPos = position
                                    var dragTarget = position
                                    val spanMs = minOf(knownDuration, maxOf(120_000L, (knownDuration * 0.35).roundToLong()))
                                    try {
                                        while (true) {
                                            val event = awaitPointerEvent()
                                            if (event.changes.count { it.pressed } > 1) break
                                            val ptr = event.changes.firstOrNull { it.id == down.id } ?: break
                                            if (!ptr.pressed) {
                                                if (active) {
                                                    seek.move(startPos, dragTarget)
                                                    seek.finish(snapshot.revision) { target ->
                                                        send("playback.seekTo", JSONObject().put("positionMs", target))
                                                    }
                                                }
                                                break
                                            }
                                            val dx = ptr.position.x - down.position.x
                                            val dy = ptr.position.y - down.position.y
                                            if (!active) {
                                                if (maxOf(abs(dx), abs(dy)) <= slop) continue
                                                if (abs(dx) > abs(dy) * 1.1f) {
                                                    active = true
                                                    startPos = seek.shown(position)
                                                    dragTarget = startPos
                                                    posterDragging = true
                                                    onSeekDraggingChange(true)
                                                    setPagerLocked(true)
                                                } else {
                                                    break
                                                }
                                            }
                                            ptr.consume()
                                            val frac = dx / size.width.coerceAtLeast(1).toFloat()
                                            dragTarget = (startPos + (frac * spanMs).roundToLong()).coerceIn(0L, knownDuration)
                                            seek.move(startPos, dragTarget)
                                        }
                                    } finally {
                                        if (active) {
                                            seek.cancel()
                                            posterDragging = false
                                            onSeekDraggingChange(false)
                                            setPagerLocked(false)
                                        }
                                    }
                                }
                            },
                    ) {
                        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(TvRemoteStyle.gap)) {
                            if (snapshot.scene == "VIDEO" && matched != null) {
                                TvMatchedMediaInfoSection(matched, phone)
                            } else {
                                if (hasPreview) TvRemoteArtwork(model, snapshot, mediaId, mediaName,
                                    Modifier.align(Alignment.CenterHorizontally).widthIn(max = if (snapshot.scene == "AUDIO") 224.dp else 460.dp)
                                        .fillMaxWidth().aspectRatio(if (snapshot.scene == "AUDIO") 1f else 16f / 9f).clip(RoundedCornerShape(12.dp)),
                                    contentRevision = revision, imageOnly = true)
                                details()
                            }
                        }
                        if (posterDragging && seek.drag != null) {
                            RemoteSeekBubble(
                                target = seek.drag!!,
                                start = seek.start,
                                duration = knownDuration,
                                asset = posterSprite,
                                modifier = Modifier.align(Alignment.Center),
                            )
                        }
                    }
                    Column(Modifier.fillMaxWidth()) {
                        timeline(Modifier.fillMaxWidth())
                        clock()
                    }
                }
            }
            val controls = Modifier.align(Alignment.CenterHorizontally)
                .widthIn(max = transportWidth).fillMaxWidth()
            val step = snapshot.content.optJSONObject("preferences")?.optInt("seekStepSeconds", 10)?.coerceIn(3, 30) ?: 10
            val playing = player.optBoolean("playing")
            Row(controls, verticalAlignment = Alignment.CenterVertically) {
                FilewayIconButton({ send("queue.previous") }, Modifier.weight(1f), enabled = index > 0) {
                    FilewayIcon(Art.drawable.fileway_ic_skip_previous, "上一项")
                }
                RemoteSeekKey(-step, player.optBoolean("seekable"), Modifier.weight(1f)) {
                    send("playback.seekBy", JSONObject().put("deltaMs", -step * 1000L))
                }
                FilledIconButton(onClick = { send(if (playing) "playback.pause" else "playback.play") },
                    modifier = Modifier.size(if (compactTransport) 56.dp else 64.dp)) {
                    FilewayIcon(if (playing) Art.drawable.fileway_ic_pause else Art.drawable.fileway_ic_play_arrow,
                        if (playing) "暂停" else "播放", Modifier.size(32.dp))
                }
                RemoteSeekKey(step, player.optBoolean("seekable"), Modifier.weight(1f)) {
                    send("playback.seekBy", JSONObject().put("deltaMs", step * 1000L))
                }
                FilewayIconButton({ send("queue.next") }, Modifier.weight(1f), enabled = index >= 0 && index < count - 1) {
                    FilewayIcon(Art.drawable.fileway_ic_skip_next, "下一项")
                }
            }
            val volumeLimit = snapshot.capabilities.optInt("volumeMax", 100).coerceIn(100, 200)
            player.optInt("volume", -1).takeIf { it in 0..volumeLimit }?.let { volume ->
                RemoteVolumeSlider(volume, volumeLimit, controls) {
                    send("playback.setVolume", JSONObject().put("volume", it))
                }
            }
            Row(controls) {
                TvRemoteAction("音轨", Art.drawable.fileway_ic_audio, Modifier.weight(1f)) { panel = RemoteMediaPanel.AUDIO }
                if (snapshot.scene == "VIDEO") {
                    TvRemoteAction("字幕", Art.drawable.fileway_ic_subtitles, Modifier.weight(1f)) { panel = RemoteMediaPanel.SUBTITLE }
                }
                TvRemoteAction("${player.optDouble("rate", 1.0)}×", Art.drawable.fileway_ic_speed, Modifier.weight(1f)) {
                    panel = RemoteMediaPanel.SPEED
                }
                TvRemoteAction("设置", Art.drawable.fileway_ic_settings, Modifier.weight(1f)) { panel = RemoteMediaPanel.OPTIONS }
                if (inlineTimeline && hasQueue) {
                    TvRemoteAction(queueTitle, Art.drawable.fileway_ic_playlist_play, Modifier.weight(1f), onClick = openQueue)
                }
            }
            if (!inlineTimeline) queueAction()
            if (snapshot.scene == "VIDEO" && cache != null) {
                RemoteCacheReadout(cache, seek, position, bufferedThrough, cachedIntervals)
            }
            if (!compactTransport) matchedMedia?.overview?.let { TvRemoteOverview(it) }
        }
    }
    val selectedSource = panel?.subtitleSource
    val canBrowseSubtitles = selectedSource?.supportedBy(snapshot.capabilities) ?: true
    LaunchedEffect(canBrowseSubtitles, selectedSource) {
        if (!canBrowseSubtitles) panel = RemoteMediaPanel.SUBTITLE
    }
    panel?.let { selected ->
        when (selected) {
            RemoteMediaPanel.SUBTITLE, RemoteMediaPanel.SIDECARS, RemoteMediaPanel.APPEARANCE, RemoteMediaPanel.FONT ->
                RemoteSubtitleSheet(model, snapshot, selected, { panel = null }, { panel = it })
            RemoteMediaPanel.SERVER_SUBTITLES, RemoteMediaPanel.LOCAL_SUBTITLES -> if (canBrowseSubtitles && selectedSource != null) {
                key(selectedSource, selectedSource.storageRevision(snapshot.content)) {
                    TvRemoteSubtitlePicker(model, snapshot, selectedSource, selected.title) { panel = RemoteMediaPanel.SUBTITLE }
                }
            }
            RemoteMediaPanel.CATALOG_EPISODES -> matchedMedia?.let { info ->
                val episode = info.episode
                val loader = phone.previewImageLoader
                if (episode != null && loader != null && canSelectEpisodes) {
                    TvCatalogEpisodePicker(info, episode, loader,
                        onSelect = { episodeId -> send("playback.selectCatalogEpisode", JSONObject().put("episodeId", episodeId)) },
                        onDismiss = { panel = null })
                }
            }
            else -> RemoteMediaSheet(model, snapshot, selected) { panel = null }
        }
    }
}

// Keep the full panel width when a short viewport caps the artwork height.
internal fun Modifier.remoteArtworkAspect(aspect: Float): Modifier = layout { measurable, constraints ->
    val height = (constraints.maxWidth / aspect).roundToInt().coerceIn(constraints.minHeight, constraints.maxHeight)
    val child = measurable.measure(constraints.copy(minHeight = height, maxHeight = height))
    layout(child.width, child.height) { child.placeRelative(0, 0) }
}

@Composable private fun TvRemoteImagePager(model: TvControlModel, snapshot: RemoteSnapshot,
    queue: JSONObject, mediaId: String, mediaName: String, compact: Boolean) {
    val current = queue.optInt("index", 0)
    val window = queue.optJSONArray("imageWindow")
    val rows = if (window != null && window.length() > 0) (0 until window.length()).map(window::getJSONObject) else listOf(
        JSONObject().put("id", mediaId).put("name", mediaName).put("index", current))
    val center = rows.indexOfFirst { it.getInt("index") == current }.coerceAtLeast(0)
    val pager = rememberPagerState(center) { rows.size }
    val visibleId = rows[center].getString("id")
    var aspect by remember(visibleId) { mutableFloatStateOf(4f / 3f) }
    var sending by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(pager, center) {
        snapshotFlow { pager.settledPage }.collectLatest { page ->
            if (page == center) return@collectLatest
            sending = true
            error = null
            try {
                model.remoteRequest(snapshot, "image.selectIndex",
                    JSONObject().put("index", rows[page].getInt("index")), mediaBound = true)
                // The surrounding playback scope is replaced when TV confirms its new media epoch.
                delay(2500)
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (failure: Exception) { error = tvOperationFeedback(failure, "TV 未切换图片") }
            finally { sending = false }
            pager.scrollToPage(center)
        }
    }
    HorizontalPager(pager, modifier = Modifier.fillMaxWidth()
            .heightIn(min = 104.dp, max = if (compact) 144.dp else 360.dp)
            .remoteArtworkAspect(aspect).clip(TvRemoteStyle.shape),
            userScrollEnabled = !sending, beyondViewportPageCount = 1) { page ->
            val row = rows[page]
            val id = row.getString("id")
            TvRemoteArtwork(model, snapshot, id, row.getString("name"), Modifier.fillMaxSize(),
                contentRevision = row.optString("modified"), roundedFit = true, imageOnly = true,
                onAspect = if (id == visibleId) {{ aspect = it }} else null)
        }
    error?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
}

@Composable
private fun RemoteSeekKey(seconds: Int, enabled: Boolean, modifier: Modifier, onClick: () -> Unit) {
    val label = if (seconds < 0) "后退 ${-seconds} 秒" else "前进 $seconds 秒"
    FilewayIconButton(onClick, modifier.heightIn(min = 48.dp).semantics { contentDescription = label }, enabled) {
        Text(if (seconds < 0) "−${-seconds}s" else "+${seconds}s", style = FilewayTheme.text.numeric, maxLines = 1)
    }
}

internal fun remoteVolumeReferenceFraction(limit: Int): Float? =
    if (limit > 100) 100f / limit.toFloat() else null

@Composable
private fun RemoteVolumeSlider(value: Int, limit: Int, modifier: Modifier, showIcon: Boolean = true, onCommit: (Int) -> Unit) {
    var drag by remember(limit) { mutableStateOf<Float?>(null) }
    var pending by remember(limit) { mutableStateOf<Int?>(null) }
    val shown = drag ?: (pending ?: value).toFloat()
    val referenceFraction = remoteVolumeReferenceFraction(limit)
    val referenceColor = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.72f)
    val target = pending
    if (target != null) {
        LaunchedEffect(target, target == value) {
            if (target != value) delay(5000)
            pending = null
        }
    }
    val setPagerLocked = LocalTvPagerSwipeLock.current
    DisposableEffect(Unit) { onDispose { setPagerLocked(false) } }
    Row(modifier, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        if (showIcon) FilewayIcon(Art.drawable.fileway_ic_volume_up, null, Modifier.size(22.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
        Box(
            Modifier.weight(1f)
                .pointerInput(Unit) {
                    awaitEachGesture {
                        awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                        setPagerLocked(true)
                        try {
                            do {
                                val event = awaitPointerEvent(pass = PointerEventPass.Initial)
                            } while (event.changes.any { it.pressed })
                        } finally {
                            setPagerLocked(false)
                        }
                    }
                },
        ) {
            if (referenceFraction != null) {
                Box(Modifier.matchParentSize().drawBehind {
                    val thumbRadius = 5.dp.toPx()
                    val usableWidth = (size.width - thumbRadius * 2f).coerceAtLeast(0f)
                    val x = thumbRadius + usableWidth * referenceFraction
                    val halfHeight = 6.dp.toPx()
                    drawLine(
                        color = referenceColor,
                        start = androidx.compose.ui.geometry.Offset(x, center.y - halfHeight),
                        end = androidx.compose.ui.geometry.Offset(x, center.y + halfHeight),
                        strokeWidth = 1.5.dp.toPx(),
                        cap = androidx.compose.ui.graphics.StrokeCap.Round,
                    )
                })
            }
            PlayerSlider(shown, limit.toFloat(), "TV 应用音量", true, { drag = it },
                finish = {
                    drag?.roundToInt()?.let { next ->
                        if (next != (pending ?: value)) {
                            pending = next
                            onCommit(next)
                        }
                    }
                    drag = null
                }, modifier = Modifier.fillMaxWidth(), mediaSurface = false, description = "${shown.roundToInt()}%")
        }
        Text("${shown.roundToInt()}%", Modifier.widthIn(min = 48.dp), style = FilewayTheme.text.numeric, textAlign = TextAlign.End)
    }
}

@Composable private fun RemotePlaybackStatus(player: JSONObject, maxLines: Int = Int.MAX_VALUE) {
    val error=player.optString("seekError").takeIf{it.isNotBlank()&&it!="null"}
    val text=error?:when {
        player.optBoolean("preparing")->"正在准备播放…"
        player.optBoolean("waitingForBuffer")->"缓冲 ${player.optInt("buffering").coerceIn(0,100)}%"
        player.optBoolean("seeking")->"正在跳转…"
        else->null
    }
    text?.let { Text(it, style = MaterialTheme.typography.bodySmall, maxLines = maxLines, overflow = TextOverflow.Ellipsis,
        color = if (error != null) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant) }
}

private fun remoteCacheIntervals(cache: JSONObject?, duration: Long): List<CachedPlaybackRange> {
    if (duration <= 0) return emptyList()
    val rows = cache?.optJSONArray("ranges") ?: return emptyList()
    return (0 until rows.length()).mapNotNull { index ->
        val range = rows.optJSONObject(index) ?: return@mapNotNull null
        val start = range.optLong("startMs", -1)
        val end = range.optLong("endMs", -1)
        if (start < 0 || end <= start || start >= duration) null
        else CachedPlaybackRange(start, end.coerceAtMost(duration))
    }
}

private fun List<CachedPlaybackRange>.progressFractions(duration: Long) = map {
    (it.startMs.toDouble() / duration).toFloat() to (it.endMs.toDouble() / duration).toFloat()
}

internal fun remoteCacheRanges(cache: JSONObject?, duration: Long): List<Pair<Float, Float>> =
    remoteCacheIntervals(cache, duration).progressFractions(duration)

internal fun tvRemoteSpeed(bytes: Long): String = if (bytes >= 1_048_576)
    String.format(Locale.ROOT, "%.1f MB/s", bytes / 1_048_576.0)
else "${bytes.coerceAtLeast(0) / 1024} KB/s"

@Composable private fun RemoteCacheReadout(cache: JSONObject, seek: RemoteSeekState, position: Long,
    bufferedThrough: Long?, intervals: List<CachedPlaybackRange>) {
    val shown = seek.shown(position)
    RemoteCacheStatus(cache, bufferedThrough.takeIf { shown == position }, shown == position,
        intervals.firstOrNull { shown in it.startMs..it.endMs }, intervals.size)
}

internal fun tvRemoteTransferStatus(cache: JSONObject, atPlaybackPosition: Boolean = true): String {
    val rate = cache.optLong("bytesPerSecond", -1).takeIf { it >= 0 }?.let(::tvRemoteSpeed)
    val ahead = when {
        cache.optString("error").let { it.isNotBlank() && it != "null" } -> null
        cache.optBoolean("clearing") -> "正在清理 TV 缓存"
        cache.optBoolean("prefetchPaused") -> "预缓冲已暂停"
        !atPlaybackPosition -> null
        else -> when (cache.optString("ahead")) {
            PlaybackAhead.FOREGROUND.name -> "前台读取中"
            PlaybackAhead.WAITING_FOR_SPACE.name -> "等待可回收空间"
            PlaybackAhead.BUFFERED_TO_END.name -> "后续已缓冲"
            else -> null
        }
    }
    return listOfNotNull(rate, ahead).joinToString("  ·  ")
}

@Composable private fun RemoteCacheStatus(
    cache: JSONObject,
    bufferedThrough: Long?,
    atPlaybackPosition: Boolean,
    cacheInterval: CachedPlaybackRange?,
    intervalCount: Int,
) {
    val bytes = cache.optLong("usedBytes", -1)
    val limit = cache.optLong("limitBytes", -1)
    val status = tvRemoteTransferStatus(cache, atPlaybackPosition)
    val storage = if (bytes >= 0 && limit > 0) "TV 缓存 ${readableSize(bytes)} / ${readableSize(limit)}" else null
    val feedback = cache.optString("error").takeIf { it.isNotBlank() && it != "null" }
    val buffer = bufferedThrough?.let { "播放缓冲至 ${tvRemoteTime(it)}" }
    val cached = cacheInterval?.let { "磁盘缓存 ${tvRemoteTime(it.startMs)}–${tvRemoteTime(it.endMs)}" }
        ?: if (intervalCount > 0) "当前时点不在已知磁盘缓存范围内" else null
    if (storage == null && status.isEmpty() && feedback == null && cached == null && buffer == null) return
    val colors = MaterialTheme.colorScheme
    Column(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp),
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(3.dp)) {
        val timelineStyle = MaterialTheme.typography.labelMedium.copy(fontFeatureSettings = "tnum")
        if (buffer != null || storage != null) Text(buffer ?: "播放缓冲至 —", style = timelineStyle,
            color = colors.onSurface, textAlign = TextAlign.Center)
        if (cached != null) Text(cached, style = timelineStyle, color = colors.onSurface, textAlign = TextAlign.Center)
        if (status.isNotEmpty()) Text(status, style = timelineStyle,
            color = colors.onSurface, textAlign = TextAlign.Center)
        storage?.let { Text(it,
            style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant, textAlign = TextAlign.Center) }
        feedback?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = colors.error,
            textAlign = TextAlign.Center) }
    }
}

internal fun RemoteSnapshot.canSwitchHdrMode(): Boolean {
    if (scene != "VIDEO") return false
    val player = content.optJSONObject("playback") ?: return false
    // Earlier TVs identify catalog playback in the content envelope.
    return player.optBoolean("hdrModeAvailable", !content.has("catalog") && player.has("hdrMode"))
}

@Composable private fun RemoteMediaSheet(model:TvControlModel,snapshot:RemoteSnapshot,panel:RemoteMediaPanel,onClose:()->Unit) {
    val player=snapshot.content.optJSONObject("playback")?:JSONObject()
    val queue=snapshot.content.optJSONObject("queue")?:JSONObject()
    val choices=when(panel){
        RemoteMediaPanel.AUDIO->rememberMediaChoices(model,snapshot,"audio",player.optInt("audioCount"))
        RemoteMediaPanel.QUEUE->rememberMediaChoices(model,snapshot,"queue",queue.optInt("count"))
        else->null
    }
    val scroll=remember(panel){LazyListState()}
    LaunchedEffect(panel,choices?.rows) {
        val selected=choices?.rows?.indexOfFirst { row->when(panel){
            RemoteMediaPanel.QUEUE->row.optInt("index")==queue.optInt("index")
            RemoteMediaPanel.AUDIO->row.optInt("id")==player.optInt("selectedAudio")
            else->false
        }}?:-1
        if(selected>=0){withFrameNanos{};scroll.scrollToItem(selected)}
    }
    fun send(operation:String,payload:JSONObject=JSONObject())=model.commandFor(snapshot,operation,payload)
    FileOperationSheet(if(panel==RemoteMediaPanel.QUEUE)"队列 · ${queue.optInt("count")}"else panel.title,onClose) {
        LazyColumn(Modifier.fillMaxWidth().weight(1f,fill=false),state=scroll,verticalArrangement=Arrangement.spacedBy(4.dp)) {
            when(panel) {
                RemoteMediaPanel.AUDIO -> mediaChoiceRows(requireNotNull(choices),{it.optInt("id")==player.optInt("selectedAudio")}) {
                    send("audio.select",JSONObject().put("id",it.getInt("id")).put("source",it.optBoolean("source")));onClose()
                }
                RemoteMediaPanel.QUEUE -> mediaChoiceRows(requireNotNull(choices),{it.optInt("index")==queue.optInt("index")}){send("queue.select",JSONObject().put("index",it.getInt("index")));onClose()}
                RemoteMediaPanel.SPEED -> {
                    item(key = "rates", contentType = "rates") {
                        Column(Modifier.fillMaxWidth().selectableGroup()) {
                            for (rate in listOf(.5, .75, 1.0, 1.25, 1.5, 2.0)) {
                                val selected = player.optDouble("rate", 1.0) == rate
                                FilewaySelectionRow("${rate}×", selected = selected, onClick = {
                                    if (!selected) send("playback.setRate", JSONObject().put("rate", rate))
                                    onClose()
                                })
                            }
                        }
                    }
                    item(key = "custom-rate", contentType = "custom-rate") {
                        var text by remember { mutableStateOf(player.optDouble("rate", 1.0).toString()) }
                        val parsed = parsePlaybackRate(text)
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedTextField(text, { text = it }, label = { Text("自定义速度（0.1–5）") },
                                shape = TvRemoteStyle.shape, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                                modifier = Modifier.fillMaxWidth(), singleLine = true)
                            FilewayButton(onClick = {
                                parsed?.let {
                                    if (it != player.optDouble("rate", 1.0).toFloat()) {
                                        send("playback.setRate", JSONObject().put("rate", it))
                                    }
                                    onClose()
                                }
                            }, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp), enabled = parsed != null) { Text("应用") }
                        }
                    }
                }
                RemoteMediaPanel.OPTIONS -> {
                    val volumeLimit = snapshot.capabilities.optInt("volumeMax", 100).coerceIn(100, 200)
                    val volume = player.optInt("volume", -1)
                    if (volume in 0..volumeLimit) {
                        item(key = "volume", contentType = "volume") {
                            Column {
                                TvPhoneVolumeKeys(model, snapshot, volume, volumeLimit, enabled = true)
                                RemoteVolumeSlider(volume, volumeLimit, Modifier.fillMaxWidth(), showIcon = false) {
                                    send("playback.setVolume", JSONObject().put("volume", it))
                                }
                            }
                        }
                    }
                    if(snapshot.scene=="VIDEO") {
                        if (player.has("ratio")) {
                            item { Text("画面比例", style = MaterialTheme.typography.titleSmall) }
                            items(listOf("适合屏幕", "拉伸", "裁切").withIndex().toList()) { (index, title) ->
                                FilewaySelectionRow(title, selected = player.optInt("ratio") == index,
                                    onClick = { send("playback.setRatio", JSONObject().put("index", index)) })
                            }
                        }
                        if (snapshot.canSwitchHdrMode()) {
                            item { Text("动态范围", Modifier.padding(top = 12.dp), style = MaterialTheme.typography.titleSmall) }
                            items(listOf("AUTO" to "自动", "NATIVE" to "原生 HDR", "SDR" to "SDR 兼容")) { (mode, title) ->
                                FilewaySelectionRow(title, selected = player.optString("hdrMode") == mode,
                                    enabled = mode != "SDR" || player.optBoolean("sdrAvailable"),
                                    onClick = { send("playback.setHdrMode", JSONObject().put("mode", mode)); onClose() })
                            }
                        }
                    }
                }
                else -> Unit // Subtitle pages use the shared player layout.
            }
        }
    }
}

@Composable
private fun RemoteSubtitleSheet(
    model: TvControlModel,
    snapshot: RemoteSnapshot,
    panel: RemoteMediaPanel,
    onClose: () -> Unit,
    onPanel: (RemoteMediaPanel) -> Unit,
) {
    val player = snapshot.content.optJSONObject("playback") ?: JSONObject()
    val subtitleLoading = player.optBoolean("subtitleLoading")
    val panelLists = snapshot.capabilities.optInt("mediaPanels") == 1
    val trackRevision = remember(player) {
        player.optJSONArray("sourceSubtitles")?.toString() to player.optJSONArray("subtitles")?.toString()
    }
    val trackChoices = rememberMediaChoices(model, snapshot, "subtitles", player.optInt("subtitleCount"), trackRevision)
    val tracks = remember(trackChoices.rows) {
        trackChoices.rows.orEmpty().mapNotNull(::remoteSubtitleTrack).distinctBy { it.key }
    }
    val selectedSource = player.optInt("selectedSourceSubtitle", -1)
    val selectedNative = player.optInt("selectedSubtitle", -1)
    // The native rendering ID of a source subtitle can also appear in the player list.
    val selectedTrack = tracks.firstOrNull { it.source && it.id == selectedSource }
        ?: tracks.firstOrNull { !it.source && it.id == selectedNative }
    val off = player.has("selectedSubtitle") && selectedSource < 0 && selectedNative < 0
    val appearanceJson = player.optJSONObject("subtitleAppearance")
    val position = snapshot.subtitlePosition()
    val appearance = remember(appearanceJson?.toString()) { remoteSubtitleAppearance(appearanceJson, position) }
    val back = when (panel) {
        RemoteMediaPanel.APPEARANCE, RemoteMediaPanel.SIDECARS -> RemoteMediaPanel.SUBTITLE
        RemoteMediaPanel.FONT -> RemoteMediaPanel.APPEARANCE
        else -> null
    }
    val tracksScroll = remember { LazyListState() }
    val sidecarsScroll = remember { LazyListState() }
    val modelNotice by model.notice.collectAsStateWithLifecycle()
    val initialNotice = remember { modelNotice }
    val commandNotice = modelNotice?.takeUnless { it == initialNotice }
    val tvNotice = snapshot.content.label("notice")
    val status: @Composable () -> Unit = {
        if (subtitleLoading || tvNotice != null || commandNotice != null) {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (subtitleLoading) RemoteSubtitleLoading(
                    player.optString("subtitleLoadDetail").take(80).ifBlank { "电视正在准备字幕…" },
                )
                tvNotice?.let { RemoteSubtitleNote(it) }
                commandNotice?.takeUnless { it == tvNotice }?.let { RemoteSubtitleNote(it, error = true) }
            }
        }
    }
    fun send(operation: String, payload: JSONObject = JSONObject()) = model.commandFor(snapshot, operation, payload)

    FileOperationSheet(panel.title, { if (back == null) onClose() else onPanel(back) },
        back = back != null, backDescription = "返回${back?.title.orEmpty()}") {
        when (panel) {
            RemoteMediaPanel.SUBTITLE -> {
                val rows = remember(tracks) {
                    val titles = tracks.groupingBy { it.title.lowercase(Locale.ROOT) }.eachCount()
                    listOf(PlayerTrackChoice("off", "关闭字幕")) + tracks.mapIndexed { index, track ->
                        val base = track.title.ifBlank { "字幕 ${index + 1}" }
                        val title = if (titles.getValue(track.title.lowercase(Locale.ROOT)) > 1 && track.title.isNotBlank())
                            "$base · ${index + 1}" else base
                        PlayerTrackChoice(track.key, title, playerTrackDetails(track.language, remoteSubtitleFormatLabel(track.codec), base))
                    }
                }
                val hasSidecars = player.optInt("sidecarCount") > 0 || (player.optJSONArray("sidecars")?.length() ?: 0) > 0
                val canBrowseServer = TvSubtitleSource.SERVER.supportedBy(snapshot.capabilities)
                val canBrowseLocal = TvSubtitleSource.LOCAL.supportedBy(snapshot.capabilities)
                LazyColumn(Modifier.fillMaxWidth().weight(1f, fill = false).selectableGroup(), state = tracksScroll) {
                    item(key = "actions") {
                        PlayerSubtitleActions(buildList {
                            add(PlayerSubtitleAction(Art.drawable.fileway_ic_edit, "字幕调整", { onPanel(RemoteMediaPanel.APPEARANCE) }))
                            if (canBrowseServer)
                                add(PlayerSubtitleAction(Art.drawable.fileway_ic_server, "服务器字幕",
                                    { onPanel(RemoteMediaPanel.SERVER_SUBTITLES) }))
                            if (canBrowseLocal)
                                add(PlayerSubtitleAction(Art.drawable.fileway_ic_folder, "本机字幕",
                                    { onPanel(RemoteMediaPanel.LOCAL_SUBTITLES) }))
                            if (hasSidecars && !canBrowseServer)
                                add(PlayerSubtitleAction(Art.drawable.fileway_ic_server, "同目录外挂", { onPanel(RemoteMediaPanel.SIDECARS) }))
                        }, mediaSurface = false)
                    }
                    if (hasSidecars && canBrowseServer) item(key = "sidecar-shortcut") {
                        FilewayTextButton(onClick = { onPanel(RemoteMediaPanel.SIDECARS) }) { Text("选择同目录字幕") }
                    }
                    if (!canBrowseServer) item(key = "server-subtitle-upgrade") {
                        RemoteSubtitleNote("要从其他目录添加字幕，请更新电视端和当前连接的服务器。")
                    }
                    item(key = "status") { status() }
                    playerTrackChoices(rows, if (off) "off" else selectedTrack?.key, mediaSurface = false) { key ->
                        if (key == "off") send("subtitle.disable")
                        else tracks.firstOrNull { it.key == key }?.let { track ->
                            send("subtitle.select", JSONObject().put("id", track.id).put("source", track.source))
                        }
                    }
                    subtitleListStatus(trackChoices, "当前没有已加载的字幕轨道")
                }
            }
            RemoteMediaPanel.SIDECARS -> {
                val sidecars = rememberMediaChoices(model, snapshot, "sidecars", player.optInt("sidecarCount"),
                    player.optJSONArray("sidecars")?.toString())
                LazyColumn(Modifier.fillMaxWidth().weight(1f, fill = false), state = sidecarsScroll) {
                    item(key = "status") {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            RemoteSubtitleNote("选择后在电视上加载，已选轨道可在字幕页查看。")
                            status()
                        }
                    }
                    val files = sidecars.rows.orEmpty().mapNotNull { row ->
                        row.label("id")?.let { id -> PlayerTrackChoice(id, row.label("name") ?: "字幕文件") }
                    }.distinctBy { it.key }
                    items(files, key = { "sidecar:${it.key}" }) { file ->
                        PlayerTrackRow(file.title, "", selected = null, pending = false,
                            mediaSurface = false, enabled = !subtitleLoading) {
                            send("subtitle.selectNasFile", JSONObject().put("id", file.key))
                        }
                    }
                    subtitleListStatus(sidecars, "当前目录没有可用的外挂字幕")
                }
            }
            RemoteMediaPanel.APPEARANCE -> {
                val pending by model.subtitlePosition.preview.collectAsStateWithLifecycle()
                val formatNote = remoteSubtitleFormatNote(subtitleLoading, off, selectedTrack?.codec, appearance, position != null)
                RemoteSubtitleAdjustments(
                    player.optLong("subtitleDelayMs"), appearance.takeIf { formatNote == null }, formatNote,
                    verticalOffset = position?.let { pending?.shownOn(snapshot) ?: it },
                    onVerticalOffset = { model.subtitlePosition.change(snapshot, (it * 100).roundToInt() / 100f) },
                    onVerticalOffsetFinished = { model.subtitlePosition.finish(snapshot) },
                    fontLabel = appearanceJson?.label("fontLabel")?.takeIf { panelLists },
                    onFont = { onPanel(RemoteMediaPanel.FONT) }, status = status,
                    onDelay = { send("subtitle.setDelay", JSONObject().put("delayMs", it)) },
                    onAppearance = { send("subtitle.setAppearance", it) },
                    modifier = Modifier.weight(1f, fill = false),
                )
            }
            RemoteMediaPanel.FONT -> {
                val fonts = rememberMediaChoices(model, snapshot, "fonts", 0)
                val rows = remember(fonts.rows) {
                    fonts.rows.orEmpty().mapNotNull { row ->
                        row.label("id")?.let { id -> row.label("title")?.let { title -> PlayerTrackChoice("font:$id", title) } }
                    }.distinctBy { it.key }
                }
                val supported = remoteSubtitleFormatNote(subtitleLoading, off, selectedTrack?.codec, appearance, position != null) == null
                val fontScroll = remember { LazyListState() }
                LaunchedEffect(rows) {
                    val selected = rows.indexOfFirst { it.key == "font:${appearance?.fontKey}" }
                    if (selected >= 0) fontScroll.scrollToItem(selected + 1)
                }
                LazyColumn(Modifier.fillMaxWidth().weight(1f, fill = false).selectableGroup(), state = fontScroll) {
                    item(key = "status") {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            RemoteSubtitleNote(if (supported) "字体保存在电视上，实际字形以电视显示为准。"
                                else "当前字幕不可调整字体。")
                            status()
                        }
                    }
                    playerTrackChoices(rows, appearance?.fontKey?.let { "font:$it" }, mediaSurface = false, enabled = supported) { key ->
                        if (key != "font:${appearance?.fontKey}")
                            send("subtitle.setAppearance", JSONObject().put("fontId", key.removePrefix("font:")))
                    }
                    subtitleListStatus(fonts, "电视没有提供可选字体")
                }
            }
            else -> Unit
        }
    }
}

private data class RemoteSubtitleTrack(val id: Int, val source: Boolean, val title: String, val codec: String, val language: String) {
    val key: String get() = if (source) "source:$id" else "native:$id"
}

private fun remoteSubtitleTrack(row: JSONObject): RemoteSubtitleTrack? {
    val id = row.optInt("id", -1).takeIf { it >= 0 } ?: return null
    return RemoteSubtitleTrack(id, row.optBoolean("source"), row.label("title").orEmpty(),
        row.label("codec").orEmpty(), row.label("language").orEmpty())
}

private fun JSONObject.label(key: String): String? = optString(key).takeIf { it.isNotBlank() && it != "null" }

@Composable private fun RemoteSubtitleNote(text: String, error: Boolean = false) {
    Text(text, style = MaterialTheme.typography.bodySmall,
        color = if (error) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant)
}

@Composable private fun RemoteSubtitleLoading(text: String, modifier: Modifier = Modifier) {
    var visible by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { delay(150); visible = true }
    if (visible) Row(modifier, verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
        RemoteSubtitleNote(text)
    }
}

private fun LazyListScope.subtitleListStatus(choices: MediaChoices, empty: String) {
    val error = choices.error
    when {
        error != null -> item(key = "list-error") {
            Column(Modifier.padding(horizontal = 12.dp, vertical = 8.dp)) {
                RemoteSubtitleNote(error, error = true)
                FilewayTextButton(onClick = choices.retry) { Text("重试") }
            }
        }
        choices.rows == null -> item(key = "list-loading") {
            RemoteSubtitleLoading("正在读取电视列表…", Modifier.padding(12.dp))
        }
        choices.rows.isEmpty() -> item(key = "list-empty") { Box(Modifier.padding(12.dp)) { RemoteSubtitleNote(empty) } }
    }
}

private data class MediaChoices(val rows:List<JSONObject>?,val error:String?,val retry:()->Unit)

@Composable private fun rememberMediaChoices(model:TvControlModel,snapshot:RemoteSnapshot,kind:String,count:Int,revision:Any?=null):MediaChoices {
    var rows by remember(snapshot.connectionId,snapshot.sessionEpoch,snapshot.mediaEpoch,kind,count,revision){mutableStateOf<List<JSONObject>?>(null)}
    var error by remember(snapshot.connectionId,snapshot.sessionEpoch,snapshot.mediaEpoch,kind,count,revision){mutableStateOf<String?>(null)}
    var retry by remember(kind){mutableIntStateOf(0)}
    LaunchedEffect(snapshot.connectionId,snapshot.sessionEpoch,snapshot.mediaEpoch,kind,count,revision,retry) {
        try {
            error=null
            rows=if(snapshot.capabilities.optInt("mediaPanels")==1)model.mediaList(snapshot,kind)else legacyMediaRows(snapshot,kind)
        } catch (failure: TimeoutCancellationException) {
            error = "读取电视列表超时，可重试"
        } catch (failure: Exception) {
            if (failure is CancellationException) throw failure
            error = tvOperationFeedback(failure, "列表暂不可用")
        }
    }
    return MediaChoices(rows,error){retry++}
}

private fun LazyListScope.mediaChoiceRows(state:MediaChoices,selected:(JSONObject)->Boolean,empty:String="暂无可用选项",onChoose:(JSONObject)->Unit) {
    if(state.rows==null&&state.error==null)item{LinearProgressIndicator(Modifier.fillMaxWidth())}
    items(state.rows.orEmpty(),key={"${it.optString("id")}/${it.optBoolean("source")}/${it.optInt("index",-1)}"}) { row->
        FilewaySelectionRow(row.optString("title",row.optString("name")),subtitle=listOf(row.optString("language"),row.optString("codec")).filter{it.isNotBlank()}.joinToString(" · ").ifBlank{null},selected=selected(row),onClick={onChoose(row)})
    }
    state.error?.let{message->item{Text(message,color=MaterialTheme.colorScheme.error);FilewayOutlinedButton(onClick=state.retry){Text("重试")}}}
    if(state.rows?.isEmpty()==true&&state.error==null)item{Text(empty,style=MaterialTheme.typography.bodyMedium,color=MaterialTheme.colorScheme.onSurfaceVariant)}
}

private fun legacyMediaRows(snapshot:RemoteSnapshot,kind:String):List<JSONObject> {
    val player=snapshot.content.optJSONObject("playback")?:JSONObject()
    fun JSONArray?.rows()=this?.let{(0 until length()).map{JSONObject(getJSONObject(it).toString())}}.orEmpty()
    return when(kind) {
        "audio"->player.optJSONArray("audio").rows()
        "subtitles"->{val source=player.optJSONArray("sourceSubtitles").rows();if(source.isNotEmpty())source.onEach{it.put("source",true)}else player.optJSONArray("subtitles").rows().filter{it.optInt("id")>=0}}
        "sidecars"->player.optJSONArray("sidecars").rows()
        "queue"->snapshot.content.optJSONObject("queue")?.optJSONArray("items").rows().onEachIndexed{index,row->row.put("index",index)}
        else->error("请升级 TV 客户端后使用此选项")
    }
}

private fun remoteSubtitleAppearance(value: JSONObject?, position: Float?): TextSubtitleAppearance? {
    if (value == null) return null
    val area = TextSubtitleArea.entries.firstOrNull { it.name == value.optString("area") } ?: return null
    val font = value.label("fontId") ?: return null
    val scale = value.optDouble("scale").toFloat()
    val margin = value.optDouble("bottomPadding").toFloat()
    val opacity = value.optDouble("backgroundOpacity").toFloat()
    if (scale !in .5f..2f || margin !in 0f.. .4f || opacity !in 0f..1f) return null
    return TextSubtitleAppearance(scale, margin, area, opacity, font, verticalOffset = position ?: 0f)
}

@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
private fun remoteSubtitleFormatLabel(codec: String): String = when (codec.trim().lowercase(Locale.ROOT)) {
    "srt", "subrip", MimeTypes.APPLICATION_SUBRIP -> "SRT"
    "ass", "ssa", "application/ass", "application/x-ass", MimeTypes.TEXT_SSA -> "ASS"
    "vtt", "webvtt", MimeTypes.TEXT_VTT, MimeTypes.APPLICATION_MP4VTT -> "WebVTT"
    "pgs", "hdmv_pgs_subtitle", MimeTypes.APPLICATION_PGS -> "PGS"
    "dvbsub", "dvb_subtitle", MimeTypes.APPLICATION_DVBSUBS -> "DVB"
    "vobsub", "dvd_subtitle", MimeTypes.APPLICATION_VOBSUB -> "VobSub"
    else -> codec.takeUnless { '/' in it }.orEmpty()
}

@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
private fun remoteSubtitleFormatNote(
    loading: Boolean, off: Boolean, codec: String?, appearance: TextSubtitleAppearance?, canMove: Boolean,
): String? {
    if (loading) return "字幕准备完成后会显示适用的外观设置。"
    if (off) return "选择一条字幕后可查看适用的外观设置。"
    return when (codec?.trim()?.lowercase(Locale.ROOT)) {
        "ass", "ssa", "application/ass", "application/x-ass", MimeTypes.TEXT_SSA ->
            if (canMove) SubtitleAuthorStyleNote else "ASS / SSA 保留片源样式。更新电视端后可调整字幕位置。"
        "pgs", "hdmv_pgs_subtitle", "dvbsub", "dvb_subtitle", "vobsub", "dvd_subtitle",
        MimeTypes.APPLICATION_PGS, MimeTypes.APPLICATION_DVBSUBS, MimeTypes.APPLICATION_VOBSUB ->
            if (canMove) SubtitleBitmapStyleNote else "位图字幕使用片源图像。更新电视端后可调整字幕位置。"
        "srt", "subrip", "vtt", "webvtt", "mov_text", "tx3g", "ttml", "sami", "application/x-sami",
        MimeTypes.APPLICATION_SUBRIP, MimeTypes.TEXT_VTT, MimeTypes.APPLICATION_MP4VTT,
        MimeTypes.APPLICATION_TX3G, MimeTypes.APPLICATION_TTML ->
            if (appearance == null) "电视未报告普通文字字幕的外观设置。" else null
        else -> "电视未确认当前轨道支持文字外观。"
    }
}

@Composable private fun RemoteSubtitleAdjustments(
    delayMs: Long,
    appearance: TextSubtitleAppearance?,
    formatNote: String?,
    verticalOffset: Float?,
    onVerticalOffset: (Float) -> Unit,
    onVerticalOffsetFinished: () -> Unit,
    fontLabel: String?,
    onFont: () -> Unit,
    status: @Composable () -> Unit,
    onDelay: (Long) -> Unit,
    onAppearance: (JSONObject) -> Unit,
    modifier: Modifier = Modifier,
) {
    var offset by remember { mutableStateOf("") }
    var offsetError by remember { mutableStateOf<String?>(null) }
    SubtitleAdjustmentContent(
        delayMs = delayMs,
        offsetText = offset,
        onOffsetText = { offset = it; offsetError = null },
        offsetError = offsetError,
        onDelay = { onDelay(it.coerceIn(-600000, 600000)) },
        onApplyOffset = {
            val parsed = parseSubtitleDelayMillis(offset)
            if (parsed == null) offsetError = "请输入 -600 到 600 秒"
            else { onDelay(parsed); offsetError = null }
        },
        appearance = appearance,
        formatNote = formatNote,
        verticalOffset = verticalOffset,
        onVerticalOffset = onVerticalOffset,
        onVerticalOffsetFinished = onVerticalOffsetFinished,
        onAppearance = { next ->
            if (appearance != null) {
                val patch = JSONObject()
                if (appearance.scale != next.scale) patch.put("scale", next.scale)
                if (appearance.bottomPadding != next.bottomPadding) patch.put("bottomPadding", next.bottomPadding)
                if (appearance.area != next.area) patch.put("area", next.area.name)
                if (appearance.backgroundOpacity != next.backgroundOpacity) patch.put("backgroundOpacity", next.backgroundOpacity)
                if (patch.length() > 0) onAppearance(patch)
            }
        },
        fontLabel = fontLabel,
        onChooseFont = onFont,
        modifier = modifier,
        mediaSurface = false,
        commitSliders = true,
        previewLabel = "样式示意 · Aa",
        fontHint = "外观更改会保存到电视，实际字形以电视显示为准。",
        status = status,
        reset = {
            FilewayOutlinedButton(
                onClick = { onAppearance(JSONObject().put("reset", true)) },
                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
            ) { Text("恢复默认外观") }
        },
    )
}

internal fun tvRemoteTime(ms:Long):String {
    val seconds=ms.coerceAtLeast(0)/1000
    return if(seconds>=3600)"%d:%02d:%02d".format(seconds/3600,seconds/60%60,seconds%60)else"%d:%02d".format(seconds/60,seconds%60)
}
