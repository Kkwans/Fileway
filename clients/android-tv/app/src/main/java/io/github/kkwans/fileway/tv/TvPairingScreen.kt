package io.github.kkwans.fileway.tv

import android.graphics.Bitmap
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.tv.material3.Icon
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.QRCodeWriter
import io.github.kkwans.fileway.design.R as Art
import io.github.kkwans.fileway.remote.TvHostPhase
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private data class TvPairingImage(val invitationId: String? = null, val bitmap: Bitmap? = null, val error: String? = null)

@Composable
fun TvPairingScreen(model: TvModel) {
    val host by model.remote.state.collectAsStateWithLifecycle()
    val overlaySpec = LocalTvDisplay.current.resolvedOverlaySpec()
    val palette = LocalTvPalette.current
    host.approval?.let { request ->
        val reject = { model.remote.resolveApproval(false) }
        BackHandler(enabled = !request.busy, onBack = reject)
        Dialog(
            onDismissRequest = { if (!request.busy) reject() },
            properties = DialogProperties(usePlatformDefaultWidth = false),
        ) {
            TvApplyDialogBlur(overlaySpec.blurDp)
            TvRemoteDialogKeys { if (!request.busy) reject() }
            val deny = remember(request.id) { FocusRequester() }
            LaunchedEffect(request.id, request.allowed) { withFrameNanos {}; deny.requestFocus() }
            Box(
                Modifier.fillMaxSize().background(Color(0xFF03090C).copy(alpha = overlaySpec.scrimAlpha)),
                contentAlignment = Alignment.Center,
            ) {
                Column(
                    Modifier.widthIn(max = 460.dp).fillMaxWidth(0.88f)
                        .tvOverlayGlassSurface(MaterialTheme.colorScheme.surface, RoundedCornerShape(22.dp), overlaySpec)
                        .verticalScroll(rememberScrollState())
                        .padding(28.dp),
                    verticalArrangement = Arrangement.spacedBy(16.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Text(
                        if (request.allowed) "已允许连接" else "允许手机连接？",
                        style = tvTextStyle(22, 28, FontWeight.SemiBold),
                    )
                    Text(
                        request.controller.name,
                        style = tvTextStyle(16, 22, FontWeight.Medium),
                        color = palette.accent,
                    )
                    if (request.code.isNotEmpty()) {
                        Box(
                            Modifier.clip(RoundedCornerShape(14.dp))
                                .background(Color.White.copy(alpha = 0.08f))
                                .border(1.dp, Color.White.copy(alpha = 0.14f), RoundedCornerShape(14.dp))
                                .padding(horizontal = 24.dp, vertical = 14.dp),
                        ) {
                            Text(
                                request.code.chunked(3).joinToString("  "),
                                style = tvTextStyle(34, 40, FontWeight.Bold).copy(
                                    fontFeatureSettings = "tnum",
                                    letterSpacing = 2.sp,
                                ),
                                color = palette.text,
                            )
                        }
                    }
                    val description = when {
                        request.allowed -> "请在手机端确认核对码。"
                        request.code.isNotEmpty() -> "核对一致后允许连接。"
                        else -> "允许后可用这部手机控制栖卷。"
                    }
                    Text(description, style = tvTextStyle(14, 20), color = LocalTvSurfaces.current.secondaryText)
                    request.error?.let {
                        Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium)
                    }
                    Row(
                        Modifier.fillMaxWidth().padding(top = 4.dp),
                        horizontalArrangement = Arrangement.spacedBy(12.dp, Alignment.End),
                    ) {
                        TvButton(if (request.allowed) "关闭" else "拒绝", reject, Modifier.focusRequester(deny), enabled = !request.busy)
                        if (!request.allowed) {
                            TvRibbonAction(
                                onClick = { model.remote.resolveApproval(true) },
                                enabled = !request.busy,
                                primary = true,
                            ) {
                                Text(if (request.busy) "正在连接…" else "允许", style = tvTextStyle(14.5f, 20f, FontWeight.Medium))
                            }
                        }
                    }
                }
            }
        }
        return
    }
    if (!host.pairingOpen && host.invitation == null) return
    val invitation = host.invitation
    BackHandler { model.remote.dismissPairing() }
    val image by produceState(TvPairingImage(), invitation?.id) {
        value = if (invitation == null) TvPairingImage() else withContext(Dispatchers.Default) {
            runCatching {
                val matrix = QRCodeWriter().encode(invitation.uri(), BarcodeFormat.QR_CODE, 600, 600, mapOf(EncodeHintType.MARGIN to 2))
                val pixels = IntArray(matrix.width * matrix.height) { i ->
                    if (matrix[i % matrix.width, i / matrix.width]) android.graphics.Color.BLACK else android.graphics.Color.WHITE
                }
                TvPairingImage(invitation.id, Bitmap.createBitmap(pixels, matrix.width, matrix.height, Bitmap.Config.ARGB_8888))
            }.getOrElse { TvPairingImage(invitation.id, error = "二维码未能生成，请重试") }
        }
    }
    Dialog(
        onDismissRequest = model.remote::dismissPairing,
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
    ) {
        TvApplyDialogBlur(overlaySpec.blurDp)
        TvRemoteDialogKeys(model.remote::dismissPairing)
        val close = remember { FocusRequester() }
        LaunchedEffect(Unit) { withFrameNanos {}; close.requestFocus() }
        val layout = LocalTvLayout.current
        Box(
            Modifier.fillMaxSize().tvRibbonBackdrop(LocalTvRibbonDark.current)
                .padding(layout.horizontal, layout.vertical),
            contentAlignment = Alignment.Center,
        ) {
            Box(Modifier.align(Alignment.TopStart).height(43.dp), contentAlignment = Alignment.CenterStart) {
                TvUtilityBrand()
            }
            val bitmap = image.bitmap.takeIf { !host.pairingBusy && host.pairingError == null && invitation != null && image.invitationId == invitation.id }
            Row(
                Modifier.widthIn(max = 780.dp).fillMaxWidth()
                    .tvOverlayGlassSurface(MaterialTheme.colorScheme.surface, RoundedCornerShape(24.dp), overlaySpec)
                    .padding(horizontal = 40.dp, vertical = 34.dp),
                horizontalArrangement = Arrangement.spacedBy(38.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(
                    Modifier.weight(1f).verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    Text("配对手机", style = tvTextStyle(28, 34, FontWeight.SemiBold), color = palette.text)
                    Text(
                        if (bitmap != null) "打开手机栖卷「连接 TV」，扫描右侧二维码。" else "配对后可用手机输入文字或控制播放。",
                        style = tvTextStyle(15.5f, 22f),
                        color = LocalTvSurfaces.current.secondaryText,
                    )
                    host.device?.name?.takeIf { it.isNotBlank() }?.let { deviceName ->
                        Box(
                            Modifier.clip(RoundedCornerShape(8.dp))
                                .background(Color.White.copy(alpha = 0.06f))
                                .border(0.75.dp, Color.White.copy(alpha = 0.12f), RoundedCornerShape(8.dp))
                                .padding(horizontal = 12.dp, vertical = 6.dp),
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Box(Modifier.size(7.dp).clip(RoundedCornerShape(4.dp)).background(palette.accent))
                                Text(deviceName, style = tvTextStyle(13.5f, 18f, FontWeight.Medium), color = palette.text)
                            }
                        }
                    }
                    val errorMsg = host.pairingError
                        ?: image.error.takeIf { invitation != null && image.invitationId == invitation.id }
                        ?: host.error?.takeIf { host.phase == TvHostPhase.FAILED }
                    errorMsg?.let {
                        Text(it, style = tvTextStyle(14, 20), color = MaterialTheme.colorScheme.error)
                    }
                    if (host.invitation != null && host.pairingError == null) {
                        host.error?.let {
                            Text(it, style = tvTextStyle(13, 18), color = LocalTvSurfaces.current.secondaryText)
                        }
                    }
                    Spacer(Modifier.height(4.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        TvRibbonAction(
                            onClick = model.remote::requestPairing,
                            enabled = !host.pairingBusy,
                            primary = true,
                        ) {
                            Icon(painterResource(Art.drawable.fileway_ic_refresh), null, Modifier.size(16.dp))
                            Spacer(Modifier.width(6.dp))
                            Text(
                                if (host.pairingBusy) "正在准备…" else if (invitation != null) "刷新二维码" else "重试",
                                style = tvTextStyle(14.5f, 20f, FontWeight.Medium),
                            )
                        }
                        TvButton("关闭", model.remote::dismissPairing, Modifier.focusRequester(close))
                    }
                }
                Box(
                    Modifier.size(268.dp)
                        .clip(RoundedCornerShape(20.dp))
                        .background(Color.White.copy(alpha = 0.06f))
                        .border(1.dp, Color.White.copy(alpha = 0.14f), RoundedCornerShape(20.dp))
                        .padding(12.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    if (bitmap != null) {
                        Box(
                            Modifier.fillMaxSize()
                                .clip(RoundedCornerShape(14.dp))
                                .background(Color.White)
                                .padding(8.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            Image(bitmap.asImageBitmap(), "手机配对二维码", Modifier.fillMaxSize())
                        }
                    } else if (host.pairingBusy) {
                        TvLoadingLabel("正在准备连接")
                    } else {
                        Icon(
                            painterResource(Art.drawable.fileway_ic_phone),
                            null,
                            Modifier.size(56.dp),
                            tint = LocalTvSurfaces.current.secondaryText,
                        )
                    }
                }
            }
        }
    }
}
