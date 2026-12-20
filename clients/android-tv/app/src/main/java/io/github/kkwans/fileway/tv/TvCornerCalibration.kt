package io.github.kkwans.fileway.tv

import android.view.KeyEvent
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import androidx.tv.material3.*
import io.github.kkwans.fileway.design.R as Art

@Composable
internal fun TvCornerCalibration(model: TvModel, state: TvState, rate: Long, close: () -> Unit) {
    val layout = LocalTvLayout.current
    val enabled = LocalTvInteractive.current
    val corners = state.readoutCorners
    val focus = remember { FocusRequester() }
    var left by remember { mutableStateOf(state.clockDisplay != TvReadoutMode.TOP_RIGHT) }
    var adjusting by remember { mutableStateOf(true) }
    fun move(dx: Int, dy: Int) {
        if (enabled) model.setReadoutCorners(model.state.value.readoutCorners.move(left, dx, dy))
    }
    BackHandler(enabled) { if (adjusting) adjusting = false else close() }
    LaunchedEffect(enabled, adjusting, left) { if (enabled) focus.requestFocus() }
    Box(Modifier.fillMaxSize().tvRibbonBackdrop(LocalTvRibbonDark.current)) {
        for (side in listOf(true, false)) {
            val x = tvReadoutInset(layout.width, if (side) corners.leftX else corners.rightX)
            val y = tvReadoutInset(layout.height, if (side) corners.leftY else corners.rightY)
            Box(Modifier.align(if (side) Alignment.TopStart else Alignment.TopEnd)
                .padding(horizontal = x, vertical = y)) {
                if (state.clockDisplay.placed(side, false, true) || state.speedDisplay.placed(side, false, false)) {
                    TvPlayerReadout(side, state.clockDisplay, state.speedDisplay, state.hudTextSize,
                        false, rate, null, overVideo = true)
                } else if (side == left) {
                    Text(if (side) "左上" else "右上", style = tvTextStyle(state.hudTextSize, state.hudTextSize + 6))
                }
            }
        }
        Column(Modifier.align(Alignment.Center).padding(horizontal = 16.dp)
            .widthIn(max = 480.dp).fillMaxWidth().heightIn(max = layout.height * .58f)
            .preferencePanel().verticalScroll(rememberScrollState()).padding(16.dp),
            horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("常驻位置", style = MaterialTheme.typography.titleLarge)
            Text(if (adjusting) "方向键微调，按确定结束调整" else "选择角落，按确定开始调整",
                style = MaterialTheme.typography.bodyMedium)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                for (side in listOf(true, false)) {
                    val label = if (side) "距左 ${corners.leftX}%  距顶 ${corners.leftY}%"
                        else "距右 ${corners.rightX}%  距顶 ${corners.rightY}%"
                    TvButton(label, {
                        adjusting = side != left || !adjusting
                        left = side
                    }, Modifier.weight(1f).then(if (left == side) Modifier.focusRequester(focus) else Modifier)
                        .tvRemoteKeys { event ->
                            if (!adjusting || side != left) return@tvRemoteKeys false
                            when (event.nativeKeyEvent.keyCode) {
                                KeyEvent.KEYCODE_DPAD_LEFT -> move(-1, 0)
                                KeyEvent.KEYCODE_DPAD_RIGHT -> move(1, 0)
                                KeyEvent.KEYCODE_DPAD_UP -> move(0, -1)
                                KeyEvent.KEYCODE_DPAD_DOWN -> move(0, 1)
                                else -> return@tvRemoteKeys false
                            }
                            true
                        }, selected = left == side)
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                @Composable fun arrow(label: String, icon: Int, dx: Int, dy: Int) {
                    TvRibbonAction({ move(dx, dy) }, enabled = corners.move(left, dx, dy) != corners,
                        iconLabel = label) { Icon(painterResource(icon), null, Modifier.size(24.dp)) }
                }
                arrow("左移", Art.drawable.fileway_ic_arrow_back, -1, 0)
                arrow("右移", Art.drawable.fileway_ic_arrow_forward, 1, 0)
                arrow("上移", Art.drawable.fileway_ic_expand_less, 0, -1)
                arrow("下移", Art.drawable.fileway_ic_expand_more, 0, 1)
            }
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                TvButton("恢复当前角落", {
                    model.setReadoutCorners(model.state.value.readoutCorners.withSide(left, TvReadoutCorners()))
                })
                TvButton("完成", close)
            }
        }
    }
}
