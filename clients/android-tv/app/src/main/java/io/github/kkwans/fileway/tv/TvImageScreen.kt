package io.github.kkwans.fileway.tv

import android.os.SystemClock
import android.view.KeyEvent as AndroidKey
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.*
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.*
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.*
import androidx.compose.ui.input.pointer.*
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.tv.material3.*
import coil3.compose.AsyncImage
import coil3.request.ImageRequest
import coil3.size.Scale
import io.github.kkwans.fileway.design.R as Art
import io.github.kkwans.fileway.remote.TvHostState
import io.github.kkwans.nasfilebrowser.app.MediaKind
import io.github.kkwans.nasfilebrowser.app.mediaKey
import kotlinx.coroutines.delay

private const val SlideDurationMs = 4_500L
private class ImageSlide(val epoch: Long, val transformRevision: Long)
private val TvHostState.coversImage get() = pairingOpen || invitation != null || approval != null
private val TvMediaState.canSlide get() = error == null && queue?.kind == MediaKind.IMAGE && queue.hasNext

// navigateQueue opens a new media epoch and queue snapshot even for the same directory.
// Only our own synchronous advance may carry the user's play intent to that new epoch.
private fun TvModel.imageSlide(epoch: Long): ImageSlide? {
    val image = media.state.value
    if (media.controlEpoch != epoch || image.mediaEpoch != epoch || !image.canSlide || image.queue?.owner != context?.owner) return null
    // Account for the gateway's automatic reset before watching for phone gestures.
    remoteGateway.reportImageView(epoch, 1f, 0f, 0f)
    return ImageSlide(epoch, remoteGateway.imageTransform.value.optLong("revision"))
}

@Composable internal fun TvImageScreen(model:TvModel) {
    val state by model.media.state.collectAsStateWithLifecycle();val file=state.file?:return
    val mediaEpoch=state.mediaEpoch
    val layout = LocalTvLayout.current
    val window = LocalWindowInfo.current
    val retry = remember { FocusRequester() }
    val pause = remember { FocusRequester() }
    var slide by remember { mutableStateOf<ImageSlide?>(null) }
    val currentSlide = slide?.takeIf { it.epoch == mediaEpoch && state.canSlide }
    var imageInfo by remember(mediaEpoch){mutableStateOf(false)}
    var controls by remember(file.mediaKey, mediaEpoch){mutableStateOf(false)};var zoom by remember(file.mediaKey, mediaEpoch){mutableFloatStateOf(1f)};var x by remember(file.mediaKey, mediaEpoch){mutableFloatStateOf(0f)};var y by remember(file.mediaKey, mediaEpoch){mutableFloatStateOf(0f)}
    val focus=remember{FocusRequester()}
    val imageAction=remember{FocusRequester()}
    fun fitImage() { zoom = 1f; x = 0f; y = 0f }
    fun playSlides() {
        slide = model.imageSlide(mediaEpoch) ?: return
        fitImage()
        controls = false
    }
    fun showTools() { slide = null; controls = true }
    BackHandler {
        when {
            currentSlide != null -> slide = null
            state.error != null -> model.media.close()
            controls -> controls = false
            zoom > 1f -> fitImage()
            else -> model.media.close()
        }
    }
    val target = when {
        imageInfo || !window.isWindowFocused -> null
        state.error != null -> retry
        currentSlide != null -> pause
        controls -> imageAction
        else -> focus
    }
    LaunchedEffect(mediaEpoch, target) {
        withFrameNanos {}
        target?.requestFocus()
    }
    var aspect by remember(file.mediaKey, mediaEpoch){mutableFloatStateOf(16f/9f)}
    val context=LocalContext.current
    val imageUrl = state.imageUrl
    val request = remember(mediaEpoch, imageUrl, zoom) {
        imageUrl?.let {
            ImageRequest.Builder(context).data(it).scale(Scale.FIT)
                .size((1920 * zoom).toInt().coerceAtMost(3072), (1080 * zoom).toInt().coerceAtMost(1728)).build()
        }
    }
    var decoded by remember(mediaEpoch, request) { mutableStateOf(false) }
    val remoteTransform by model.remoteGateway.imageTransform.collectAsStateWithLifecycle()
    val progress = remember(currentSlide, request) { mutableFloatStateOf(0f) }
    val reduced = LocalTvMotion.current.reduced
    if (currentSlide != null) {
        val lifecycle = LocalLifecycleOwner.current.lifecycle
        val view = LocalView.current
        val host by model.remote.state.collectAsStateWithLifecycle()
        DisposableEffect(lifecycle, view) {
            val keptOn = view.keepScreenOn
            view.keepScreenOn = true
            val observer = LifecycleEventObserver { _, event ->
                if (event == Lifecycle.Event.ON_PAUSE) slide = null
            }
            lifecycle.addObserver(observer)
            onDispose { lifecycle.removeObserver(observer); view.keepScreenOn = keptOn }
        }
        val ready = decoded && state.imageReady && !state.busy
        val blocked = controls || imageInfo || zoom != 1f || !window.isWindowFocused || host.coversImage
        LaunchedEffect(currentSlide, request, ready, blocked, remoteTransform) {
            fun stillActive() = slide === currentSlide && !blocked && window.isWindowFocused &&
                lifecycle.currentState == Lifecycle.State.RESUMED && !model.remote.state.value.coversImage &&
                model.remoteGateway.imageTransform.value.optLong("revision") == currentSlide.transformRevision
            if (!stillActive()) {
                if (slide === currentSlide) slide = null
                return@LaunchedEffect
            }
            if (!ready) return@LaunchedEffect
            val start = SystemClock.uptimeMillis()
            do {
                val elapsed = SystemClock.uptimeMillis() - start
                progress.floatValue = (elapsed.toFloat() / SlideDurationMs).coerceAtMost(1f)
                if (elapsed >= SlideDurationMs) break
                delay(minOf(if (reduced) SlideDurationMs else 50L, SlideDurationMs - elapsed))
            } while (true)
            val live = model.media.state.value
            if (!stillActive() || model.media.controlEpoch != mediaEpoch || live.mediaEpoch != mediaEpoch ||
                !live.canSlide || !live.imageReady || live.busy || live.imageUrl != imageUrl ||
                live.queue?.owner != model.context?.owner) {
                if (slide === currentSlide) slide = null
                return@LaunchedEffect
            }
            model.media.navigateQueue(1)
            val next = model.media.state.value.mediaEpoch
            slide = if (next != mediaEpoch) model.imageSlide(next) else null
        }
    }
    BoxWithConstraints(Modifier.fillMaxSize().background(Color.Black)) {
        val viewportWidth=constraints.maxWidth.toFloat();val viewportHeight=constraints.maxHeight.toFloat()
        val baseWidth=minOf(viewportWidth,viewportHeight*aspect);val baseHeight=minOf(viewportHeight,viewportWidth/aspect)
        val maxPanX=((baseWidth*zoom-viewportWidth)/2).coerceAtLeast(0f);val maxPanY=((baseHeight*zoom-viewportHeight)/2).coerceAtLeast(0f)
        LaunchedEffect(mediaEpoch,zoom,x,y,maxPanX,maxPanY) {
            model.remoteGateway.reportImageView(mediaEpoch,zoom,if(maxPanX>0)(x/maxPanX).coerceIn(-1f,1f)else 0f,if(maxPanY>0)(y/maxPanY).coerceIn(-1f,1f)else 0f)
        }
        LaunchedEffect(remoteTransform, mediaEpoch) {
            if (remoteTransform !== model.remoteGateway.imageTransform.value || !remoteTransform.has("scale")) return@LaunchedEffect
            zoom = remoteTransform.getDouble("scale").toFloat()
            x = remoteTransform.optDouble("x").toFloat() * ((baseWidth * zoom - viewportWidth) / 2).coerceAtLeast(0f)
            y = remoteTransform.optDouble("y").toFloat() * ((baseHeight * zoom - viewportHeight) / 2).coerceAtLeast(0f)
        }
        val stepX=viewportWidth*.05f;val stepY=viewportHeight*.05f
        Box(Modifier.fillMaxSize().focusRequester(focus).tvRemoteKeys{event->
        if (state.error != null || imageInfo) return@tvRemoteKeys false
        when(event.nativeKeyEvent.keyCode){
            AndroidKey.KEYCODE_MEDIA_PLAY, AndroidKey.KEYCODE_MEDIA_PLAY_PAUSE,
            AndroidKey.KEYCODE_MEDIA_PAUSE, AndroidKey.KEYCODE_MEDIA_STOP -> {
                if (event.nativeKeyEvent.repeatCount == 0) {
                    val code = event.nativeKeyEvent.keyCode
                    if (currentSlide != null && code != AndroidKey.KEYCODE_MEDIA_PLAY) showTools()
                    else if (currentSlide == null && (code == AndroidKey.KEYCODE_MEDIA_PLAY || code == AndroidKey.KEYCODE_MEDIA_PLAY_PAUSE)) playSlides()
                }
                true
            }
            AndroidKey.KEYCODE_DPAD_LEFT, AndroidKey.KEYCODE_DPAD_RIGHT -> {
                if (controls) return@tvRemoteKeys false
                slide = null
                val direction = if (event.nativeKeyEvent.keyCode == AndroidKey.KEYCODE_DPAD_LEFT) -1 else 1
                if (zoom > 1f) x = (x - stepX * direction).coerceIn(-maxPanX, maxPanX)
                else model.media.navigateQueue(direction)
                true
            }
            AndroidKey.KEYCODE_DPAD_UP, AndroidKey.KEYCODE_DPAD_DOWN -> {
                if (controls) return@tvRemoteKeys false
                val direction = if (event.nativeKeyEvent.keyCode == AndroidKey.KEYCODE_DPAD_UP) -1 else 1
                if (zoom > 1f) y = (y - stepY * direction).coerceIn(-maxPanY, maxPanY)
                else showTools()
                true
            }
            AndroidKey.KEYCODE_DPAD_CENTER, AndroidKey.KEYCODE_ENTER, AndroidKey.KEYCODE_NUMPAD_ENTER, AndroidKey.KEYCODE_BUTTON_A -> {
                if (controls) return@tvRemoteKeys false
                if (event.nativeKeyEvent.repeatCount == 0) showTools()
                true
            }
            else->false
        }
    } .focusable()) {
        key(mediaEpoch) {
            request?.let { imageRequest ->
                AsyncImage(model = imageRequest, imageLoader = model.imageLoader, onSuccess = {
                    val image = it.result.image
                    if (image.height > 0) aspect = image.width.toFloat() / image.height
                    decoded = true
                    model.media.imageReady(file.mediaKey, mediaEpoch)
                }, onError = { model.media.imageFailed(file.mediaKey, mediaEpoch) },
                    contentDescription = file.name, contentScale = ContentScale.Fit,
                    modifier = Modifier.fillMaxSize().graphicsLayer {
                        scaleX = zoom; scaleY = zoom
                        translationX = x.coerceIn(-maxPanX, maxPanX); translationY = y.coerceIn(-maxPanY, maxPanY)
                    })
            }
        }
        Box(Modifier.matchParentSize()
            .pointerInput(file.mediaKey, mediaEpoch) {
                detectTapGestures(onTap={controls=!controls},onDoubleTap={
                    if(zoom==1f){model.media.requestOriginalImage();zoom=2f}else{zoom=1f;x=0f;y=0f}
                    controls=false
                })
            }
            .pointerInput(file.mediaKey,mediaEpoch,viewportWidth,viewportHeight,aspect) {
                awaitEachGesture {
                    awaitFirstDown(requireUnconsumed=false)
                    slide = null
                    var pan=Offset.Zero
                    var multiple=false
                    var moved=false
                    do {
                        val event=awaitPointerEvent()
                        multiple=multiple||event.changes.count{it.pressed}>1
                        val delta=event.calculatePan();pan+=delta
                        val scale=event.calculateZoom()
                        if(moved||(multiple&&scale!=1f)||pan.getDistance()>viewConfiguration.touchSlop) {
                            moved=true
                            if(multiple||zoom>1f) {
                                if(zoom==1f&&scale>1f)model.media.requestOriginalImage()
                                zoom=(zoom*scale).coerceIn(1f,3f)
                                val boundX=((baseWidth*zoom-viewportWidth)/2).coerceAtLeast(0f)
                                val boundY=((baseHeight*zoom-viewportHeight)/2).coerceAtLeast(0f)
                                x=(x+delta.x).coerceIn(-boundX,boundX);y=(y+delta.y).coerceIn(-boundY,boundY)
                            }
                            event.changes.forEach{it.consume()}
                        }
                    }while(event.changes.any{it.pressed})
                    if(moved) {
                        controls=false
                        if(!multiple&&zoom==1f&&kotlin.math.abs(pan.x)>maxOf(viewConfiguration.touchSlop*3,viewportWidth*.12f)&&kotlin.math.abs(pan.x)>kotlin.math.abs(pan.y))model.media.navigateQueue(if(pan.x<0)1 else -1)
                    }
                }
            })
        if (delayedBusy((state.busy || !state.imageReady || (currentSlide != null && !decoded)) && state.error == null)) {
            Row(
                Modifier.align(Alignment.Center)
                    .background(Color.Black.copy(alpha = .78f), TvShape)
                    .padding(horizontal = 18.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                TvWaitArc(Modifier.size(18.dp), tint = Color.White)
                Text("正在读取图片…", color = Color.White, style = tvTextStyle(14.5f, 20f))
            }
        }
        state.error?.let { error ->
            Column(Modifier.align(Alignment.Center).padding(horizontal = layout.playerHorizontal)
                .background(MaterialTheme.colorScheme.surface, TvShape).padding(16.dp),
                horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(error, color = MaterialTheme.colorScheme.onSurface)
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    TvButton("重试", model.media::retry, Modifier.focusRequester(retry))
                    TvButton("返回", model.media::close)
                }
            }
        }
        if (currentSlide != null) {
            Column(Modifier.align(Alignment.BottomCenter).fillMaxWidth()
                .padding(horizontal = layout.playerHorizontal, vertical = layout.playerVertical),
                horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                TvHudAction("暂停幻灯片", Art.drawable.fileway_ic_pause_filled, ::showTools,
                    Modifier.focusRequester(pause).width(152.dp).pointerInput(mediaEpoch) {
                        // Stop at press-down so a held touch cannot advance underneath the pointer.
                        awaitPointerEventScope {
                            awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                            showTools()
                        }
                    }, glass = true, label = "暂停幻灯片")
                if (!reduced && decoded) {
                    Box(Modifier.fillMaxWidth().height(3.dp).background(TvPlayerDesign.feedback, TvShape)) {
                        Box(Modifier.fillMaxSize().graphicsLayer {
                            transformOrigin = androidx.compose.ui.graphics.TransformOrigin(0f, .5f)
                            scaleX = progress.floatValue
                        }.background(TvPlayerDesign.accent, TvShape))
                    }
                }
            }
        }
        if(controls && state.error == null)Column(Modifier.align(Alignment.BottomCenter).fillMaxWidth()
            .background(Brush.verticalGradient(listOf(Color.Transparent,Color.Black.copy(alpha=.65f))))
            .padding(start=layout.playerHorizontal,end=layout.playerHorizontal,top=36.dp,bottom=layout.playerVertical),verticalArrangement=Arrangement.spacedBy(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(file.name, Modifier.weight(1f), color = Color.White, style = MaterialTheme.typography.titleMedium,
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
                state.queue?.let { Text("${it.index + 1} / ${it.items.size}", color = Color.White, style = tvTextStyle(15, 21)) }
                Text("${(zoom * 100).toInt()}%", color = Color.White, style = tvTextStyle(15, 21))
            }
            Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),horizontalArrangement=Arrangement.Center,verticalAlignment=Alignment.CenterVertically) {
                TvImageAction("返回",Art.drawable.fileway_ic_arrow_back,model.media::close)
                Spacer(Modifier.width(12.dp))
                TvImageAction("上一张",Art.drawable.fileway_ic_skip_previous,{model.media.navigateQueue(-1)},if(!state.canSlide && state.queue?.hasPrevious==true)Modifier.focusRequester(imageAction)else Modifier,enabled=state.queue?.hasPrevious==true)
                Spacer(Modifier.width(12.dp))
                if (state.canSlide) {
                    TvImageAction("播放幻灯片", Art.drawable.fileway_ic_play_filled, ::playSlides, Modifier.focusRequester(imageAction))
                    Spacer(Modifier.width(12.dp))
                }
                TvImageAction("下一张",Art.drawable.fileway_ic_skip_next,{model.media.navigateQueue(1)},enabled=state.queue?.hasNext==true)
                Spacer(Modifier.width(24.dp))
                TvImageAction("放大",Art.drawable.fileway_ic_zoom_in,{if(zoom==1f)model.media.requestOriginalImage();zoom=(zoom+.5f).coerceAtMost(3f);controls=false},if(state.queue?.hasPrevious!=true&&state.queue?.hasNext!=true)Modifier.focusRequester(imageAction)else Modifier)
                Spacer(Modifier.width(12.dp))
                TvImageAction("缩小",Art.drawable.fileway_ic_zoom_out,{zoom=(zoom-.5f).coerceAtLeast(1f);if(zoom==1f){x=0f;y=0f}},enabled=zoom>1f)
                Spacer(Modifier.width(12.dp))
                TvImageAction("适合屏幕",Art.drawable.fileway_ic_fit_screen,::fitImage)
                Spacer(Modifier.width(24.dp))
                TvImageAction("图片信息",Art.drawable.fileway_ic_info,{imageInfo=true})
                Spacer(Modifier.width(12.dp))
                TvImageAction("关闭操作栏",Art.drawable.fileway_ic_close,{controls=false})
            }
        }

    }
    }
    if (imageInfo) TvPanel("图片信息", { imageInfo = false }) {
        TvReadableInfo {
            Text(file.name, style = MaterialTheme.typography.titleMedium)
            Spacer(Modifier.height(10.dp))
            Text(file.path, style = MaterialTheme.typography.bodyMedium, color = LocalTvSurfaces.current.secondaryText)
            Spacer(Modifier.height(8.dp))
            Text(tvSize(file.size), style = MaterialTheme.typography.bodySmall, color = LocalTvSurfaces.current.secondaryText)
        }
    }
}

/** Keep the existing compact image toolbar and its focused-label slot. */
@Composable internal fun TvImageAction(
    label: String, icon: Int, onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true,
) {
    var focused by remember { mutableStateOf(false) }
    Column(
        modifier.width(if (LocalTvCompact.current) 48.dp else 56.dp).onFocusChanged { focused = it.hasFocus },
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        TvPlaybackAction(label, icon, onClick, enabled = enabled, showLabel = false)
        Text(
            if (focused) label else "", Modifier.requiredWidth(104.dp), style = tvTextStyle(14, 20),
            maxLines = 1, color = Color.White, textAlign = TextAlign.Center,
        )
    }
}
