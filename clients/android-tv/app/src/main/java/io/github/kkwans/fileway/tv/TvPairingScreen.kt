package io.github.kkwans.fileway.tv

import android.graphics.Bitmap
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import io.github.kkwans.fileway.remote.TvHostPhase
import androidx.tv.material3.Icon
import androidx.compose.ui.res.painterResource
import io.github.kkwans.fileway.design.R as Art
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.QRCodeWriter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private data class TvPairingImage(val invitationId: String? = null, val bitmap: Bitmap? = null, val error: String? = null)

@Composable fun TvPairingScreen(model:TvModel) {
    val host by model.remote.state.collectAsStateWithLifecycle()
    host.approval?.let { request->
        val reject={model.remote.resolveApproval(false)}
        BackHandler(enabled=!request.busy,onBack=reject)
        Dialog(onDismissRequest={if(!request.busy)reject()},properties=DialogProperties(usePlatformDefaultWidth=false)) {
            TvRemoteDialogKeys { if(!request.busy)reject() }
            val deny=remember(request.id){FocusRequester()}
            LaunchedEffect(request.id,request.allowed){withFrameNanos{};deny.requestFocus()}
            Column(Modifier.widthIn(max=480.dp).background(MaterialTheme.colorScheme.surface,TvShape).verticalScroll(rememberScrollState()).padding(28.dp),verticalArrangement=Arrangement.spacedBy(16.dp)) {
                Text(if(request.allowed)"已允许连接"else"允许手机连接？",style=MaterialTheme.typography.titleLarge)
                Text(request.controller.name,style=MaterialTheme.typography.titleMedium)
                if (request.code.isNotEmpty()) Text(request.code.chunked(3).joinToString(" "), style = MaterialTheme.typography.displayMedium)
                val description = when {
                    request.allowed -> "在手机上确认核对码。"
                    request.code.isNotEmpty() -> "核对手机上的号码，连接后可控制栖卷。"
                    else -> "允许后，这部手机可控制栖卷。"
                }
                Text(description, style = MaterialTheme.typography.bodyMedium, color = LocalTvSurfaces.current.secondaryText)
                request.error?.let{Text(it,color=MaterialTheme.colorScheme.error,style=MaterialTheme.typography.bodyMedium)}
                Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(12.dp,Alignment.End)) {
                    TvButton(if(request.allowed)"关闭"else"拒绝",reject,Modifier.focusRequester(deny),enabled=!request.busy)
                    if(!request.allowed)TvButton(if(request.busy)"正在连接…"else"允许",{model.remote.resolveApproval(true)},enabled=!request.busy)
                }
            }
        }
        return
    }
    if(!host.pairingOpen && host.invitation==null)return
    val invitation=host.invitation
    BackHandler { model.remote.dismissPairing() }
    val image by produceState(TvPairingImage(),invitation?.id) {
        value=if(invitation==null)TvPairingImage() else withContext(Dispatchers.Default) {
            runCatching {
                val matrix=QRCodeWriter().encode(invitation.uri(),BarcodeFormat.QR_CODE,600,600,mapOf(EncodeHintType.MARGIN to 3))
                val pixels=IntArray(matrix.width*matrix.height) { i -> if(matrix[i%matrix.width,i/matrix.width])android.graphics.Color.BLACK else android.graphics.Color.WHITE }
                TvPairingImage(invitation.id, Bitmap.createBitmap(pixels,matrix.width,matrix.height,Bitmap.Config.ARGB_8888))
            }.getOrElse { TvPairingImage(invitation.id, error="二维码未能生成，请重试") }
        }
    }
    Dialog(onDismissRequest=model.remote::dismissPairing,properties=DialogProperties(usePlatformDefaultWidth=false,decorFitsSystemWindows=false)) {
        TvRemoteDialogKeys(model.remote::dismissPairing)
        val close=remember { FocusRequester() }
        LaunchedEffect(Unit) { withFrameNanos {};close.requestFocus() }
        val layout = LocalTvLayout.current
        Box(Modifier.fillMaxSize().tvRibbonBackdrop(LocalTvRibbonDark.current)
            .padding(layout.horizontal, layout.vertical), contentAlignment = Alignment.Center) {
            Box(Modifier.align(Alignment.TopStart).height(43.dp), contentAlignment = Alignment.CenterStart) { TvUtilityBrand() }
            TvToolbarAction("返回", Art.drawable.fileway_ic_arrow_back, model.remote::dismissPairing,
                Modifier.align(Alignment.TopEnd))
            Row(Modifier.padding(top = 48.dp).widthIn(max=800.dp).fillMaxWidth(),
                horizontalArrangement=Arrangement.spacedBy(44.dp),verticalAlignment=Alignment.CenterVertically) {
                val bitmap = image.bitmap.takeIf { !host.pairingBusy && host.pairingError == null && invitation != null && image.invitationId == invitation.id }
                Column(Modifier.weight(1f).verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(16.dp)) {
                    Text("手机遥控",style=MaterialTheme.typography.displaySmall.copy(fontSize = 37.sp, lineHeight = 48.sp))
                    Text(if (bitmap != null) "在手机栖卷中打开「连接 TV」，扫描二维码。" else "配对后，用手机为电视输入文字或控制播放。",style=MaterialTheme.typography.bodyLarge)
                    host.device?.name?.takeIf { it.isNotBlank() }?.let { Text(it,style=MaterialTheme.typography.bodyMedium,color=LocalTvSurfaces.current.secondaryText) }
                    (host.pairingError?:image.error.takeIf { invitation != null && image.invitationId == invitation.id }?:host.error?.takeIf { host.phase==TvHostPhase.FAILED })?.let { Text(it,style=MaterialTheme.typography.bodyLarge,color=MaterialTheme.colorScheme.error) }
                    if(host.invitation!=null && host.pairingError==null)host.error?.let { Text(it,style=MaterialTheme.typography.bodySmall,color=LocalTvSurfaces.current.secondaryText) }
                    FlowRow(horizontalArrangement=Arrangement.spacedBy(12.dp)) {
                        TvButton(if(host.pairingBusy)"正在准备…" else if(invitation!=null)"刷新二维码" else "重试",model.remote::requestPairing,enabled=!host.pairingBusy)
                        TvButton("关闭",model.remote::dismissPairing,Modifier.focusRequester(close))
                    }
                }
                Box(Modifier.weight(.85f).aspectRatio(1f).sizeIn(maxWidth = 320.dp, maxHeight = 320.dp).background(if(bitmap!=null)Color.White else MaterialTheme.colorScheme.surface,TvShape),contentAlignment=Alignment.Center) {
                    if(bitmap!=null)Image(bitmap.asImageBitmap(),"手机配对二维码",Modifier.fillMaxSize())
                    else if(host.pairingBusy)Text("正在准备连接…",style=MaterialTheme.typography.bodyLarge)
                    else Icon(painterResource(Art.drawable.fileway_ic_phone),null,Modifier.size(56.dp),tint=LocalTvSurfaces.current.secondaryText)
                }
            }
        }
    }
}
