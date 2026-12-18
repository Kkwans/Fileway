package io.github.kkwans.fileway.tv

import android.view.KeyEvent as AndroidKey
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.tv.material3.*
import coil3.compose.AsyncImage
import coil3.request.ImageRequest
import coil3.size.Scale
import io.github.kkwans.fileway.design.R as Art
import io.github.kkwans.nasfilebrowser.app.mediaKey
import io.github.kkwans.nasfilebrowser.data.*

@Composable internal fun TvImageScreen(model:TvModel) {
    val state by model.media.state.collectAsStateWithLifecycle();val file=state.file?:return
    val mediaEpoch=state.mediaEpoch
    val layout = LocalTvLayout.current
    val retry = remember { FocusRequester() }
    var imageInfo by remember(mediaEpoch){mutableStateOf(false)}
    var controls by remember(file.mediaKey, mediaEpoch){mutableStateOf(false)};var zoom by remember(file.mediaKey, mediaEpoch){mutableFloatStateOf(1f)};var x by remember(file.mediaKey, mediaEpoch){mutableFloatStateOf(0f)};var y by remember(file.mediaKey, mediaEpoch){mutableFloatStateOf(0f)}
    val focus=remember{FocusRequester()}
    val imageAction=remember{FocusRequester()}
    BackHandler{when{controls->controls=false;zoom>1f->{zoom=1f;x=0f;y=0f};else->model.media.close()}}
    LaunchedEffect(controls, state.error, imageInfo, mediaEpoch) {
        if (imageInfo) return@LaunchedEffect
        withFrameNanos {}
        when {
            controls -> imageAction.requestFocus()
            state.error != null -> retry.requestFocus()
            else -> focus.requestFocus()
        }
    }
    var aspect by remember(file.mediaKey, mediaEpoch){mutableFloatStateOf(16f/9f)}
    val context=LocalContext.current
    val request=remember(mediaEpoch,state.imageUrl,zoom){state.imageUrl?.let { ImageRequest.Builder(context).data(it).scale(Scale.FIT).size((1920*zoom).toInt().coerceAtMost(3072),(1080*zoom).toInt().coerceAtMost(1728)).build() }}
    BoxWithConstraints(Modifier.fillMaxSize().background(Color.Black)) {
        val viewportWidth=constraints.maxWidth.toFloat();val viewportHeight=constraints.maxHeight.toFloat()
        val baseWidth=minOf(viewportWidth,viewportHeight*aspect);val baseHeight=minOf(viewportHeight,viewportWidth/aspect)
        val maxPanX=((baseWidth*zoom-viewportWidth)/2).coerceAtLeast(0f);val maxPanY=((baseHeight*zoom-viewportHeight)/2).coerceAtLeast(0f)
        LaunchedEffect(mediaEpoch,zoom,x,y,maxPanX,maxPanY) {
            model.remoteGateway.reportImageView(mediaEpoch,zoom,if(maxPanX>0)(x/maxPanX).coerceIn(-1f,1f)else 0f,if(maxPanY>0)(y/maxPanY).coerceIn(-1f,1f)else 0f)
        }
        val remoteTransform by model.remoteGateway.imageTransform.collectAsStateWithLifecycle()
        LaunchedEffect(remoteTransform){if(remoteTransform.has("scale")){zoom=remoteTransform.getDouble("scale").toFloat();x=remoteTransform.optDouble("x").toFloat()*((baseWidth*zoom-viewportWidth)/2).coerceAtLeast(0f);y=remoteTransform.optDouble("y").toFloat()*((baseHeight*zoom-viewportHeight)/2).coerceAtLeast(0f)}}
        val stepX=viewportWidth*.05f;val stepY=viewportHeight*.05f
        Box(Modifier.fillMaxSize().focusRequester(focus).tvRemoteKeys{event->
        if (state.error != null && !controls) return@tvRemoteKeys false
        when(event.nativeKeyEvent.keyCode){
            AndroidKey.KEYCODE_DPAD_LEFT->if(zoom>1f&&!controls){x=(x+stepX).coerceAtMost(maxPanX);true}else if(!controls){model.media.navigateQueue(-1);true}else false
            AndroidKey.KEYCODE_DPAD_RIGHT->if(zoom>1f&&!controls){x=(x-stepX).coerceAtLeast(-maxPanX);true}else if(!controls){model.media.navigateQueue(1);true}else false
            AndroidKey.KEYCODE_DPAD_UP->if(zoom>1f&&!controls){y=(y+stepY).coerceAtMost(maxPanY);true}else if(!controls){controls=true;true}else false
            AndroidKey.KEYCODE_DPAD_DOWN->if(zoom>1f&&!controls){y=(y-stepY).coerceAtLeast(-maxPanY);true}else if(!controls){controls=true;true}else false
            AndroidKey.KEYCODE_DPAD_CENTER,AndroidKey.KEYCODE_ENTER,AndroidKey.KEYCODE_NUMPAD_ENTER,AndroidKey.KEYCODE_BUTTON_A->if(!controls){controls=true;true}else false
            else->false
        }
    } .focusable()) {
        key(mediaEpoch) { request?.let{imageRequest->AsyncImage(model=imageRequest,imageLoader=model.imageLoader,onSuccess={val image=it.result.image;if(image.height>0)aspect=image.width.toFloat()/image.height;model.media.imageReady(file.mediaKey,mediaEpoch)},onError={model.media.imageFailed(file.mediaKey,mediaEpoch)},contentDescription=file.name,contentScale=ContentScale.Fit,modifier=Modifier.fillMaxSize().graphicsLayer{scaleX=zoom;scaleY=zoom;translationX=x.coerceIn(-maxPanX,maxPanX);translationY=y.coerceIn(-maxPanY,maxPanY)})} }
        Box(Modifier.matchParentSize()
            .pointerInput(file.mediaKey) {
                detectTapGestures(onTap={controls=!controls},onDoubleTap={
                    if(zoom==1f){model.media.requestOriginalImage();zoom=2f}else{zoom=1f;x=0f;y=0f}
                    controls=false
                })
            }
            .pointerInput(file.mediaKey,viewportWidth,viewportHeight,aspect) {
                awaitEachGesture {
                    awaitFirstDown(requireUnconsumed=false)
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
        if (delayedBusy((state.busy || !state.imageReady) && state.error == null)) {
            Text("正在读取图片…", Modifier.align(Alignment.Center).background(Color.Black.copy(alpha = .8f), TvShape)
                .padding(horizontal = 18.dp, vertical = 10.dp), color = Color.White)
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
        if(controls)Column(Modifier.align(Alignment.BottomCenter).fillMaxWidth()
            .background(Brush.verticalGradient(listOf(Color.Transparent,Color.Black.copy(alpha=.65f))))
            .padding(start=layout.playerHorizontal,end=layout.playerHorizontal,top=36.dp,bottom=layout.playerVertical),verticalArrangement=Arrangement.spacedBy(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(file.name, Modifier.weight(1f), color = Color.White, style = MaterialTheme.typography.titleMedium,
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
                state.queue?.let { Text("${it.index + 1} / ${it.items.size}", color = Color.White, style = tvTextStyle(15, 21)) }
                Text("${(zoom * 100).toInt()}%", color = Color.White, style = tvTextStyle(15, 21))
            }
            Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.Center,verticalAlignment=Alignment.CenterVertically) {
                TvImageAction("返回",Art.drawable.fileway_ic_arrow_back,model.media::close)
                Spacer(Modifier.width(12.dp))
                TvImageAction("上一张",Art.drawable.fileway_ic_skip_previous,{model.media.navigateQueue(-1)},if(state.queue?.hasPrevious==true)Modifier.focusRequester(imageAction)else Modifier,enabled=state.queue?.hasPrevious==true)
                Spacer(Modifier.width(12.dp))
                TvImageAction("下一张",Art.drawable.fileway_ic_skip_next,{model.media.navigateQueue(1)},if(state.queue?.hasPrevious!=true&&state.queue?.hasNext==true)Modifier.focusRequester(imageAction)else Modifier,enabled=state.queue?.hasNext==true)
                Spacer(Modifier.width(24.dp))
                TvImageAction("放大",Art.drawable.fileway_ic_zoom_in,{if(zoom==1f)model.media.requestOriginalImage();zoom=(zoom+.5f).coerceAtMost(3f);controls=false},if(state.queue?.hasPrevious!=true&&state.queue?.hasNext!=true)Modifier.focusRequester(imageAction)else Modifier)
                Spacer(Modifier.width(12.dp))
                TvImageAction("缩小",Art.drawable.fileway_ic_zoom_out,{zoom=(zoom-.5f).coerceAtLeast(1f);if(zoom==1f){x=0f;y=0f}},enabled=zoom>1f)
                Spacer(Modifier.width(12.dp))
                TvImageAction("适合屏幕",Art.drawable.fileway_ic_fit_screen,{zoom=1f;x=0f;y=0f})
                Spacer(Modifier.width(24.dp))
                TvImageAction("图片信息",Art.drawable.fileway_ic_info,{imageInfo=true})
                Spacer(Modifier.width(12.dp))
                TvImageAction("关闭操作栏",Art.drawable.fileway_ic_close,{controls=false})
            }
        }

    }
    }
    if(imageInfo)TvPanel("图片信息",{imageInfo=false}){LazyColumn(verticalArrangement=Arrangement.spacedBy(12.dp)){item{Text(file.name,style=MaterialTheme.typography.titleMedium)};item{Text(file.path,style=MaterialTheme.typography.bodyMedium)};item{Text(tvSize(file.size),style=MaterialTheme.typography.bodySmall)}}}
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
