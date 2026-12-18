package io.github.kkwans.fileway.tv.medialibrary

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.*
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.tv.material3.Icon
import androidx.tv.material3.Text
import io.github.kkwans.fileway.design.R as Art
import io.github.kkwans.fileway.tv.*

private val PopupShape = RoundedCornerShape(20.dp)
private val PopupTint = Brush.linearGradient(listOf(Color(0xFF1B3032), Color(0xFF0E1B1E), Color(0xFF0A1316)))

/** One bounded surface for detail actions. The header stays still while the body scrolls. */
@Composable
internal fun TvMediaPopup(
    title: String, width: Dp, onDismiss: () -> Unit, modifier: Modifier = Modifier,
    initialFocus: FocusRequester? = null, closeLabel: String = "关闭", content: @Composable ColumnScope.() -> Unit,
) {
    val safe = LocalTvLayout.current
    val motion = LocalTvMotion.current
    val interactive = LocalTvInteractive.current
    val close = remember { FocusRequester() }
    val dismiss by rememberUpdatedState(onDismiss)
    Dialog(onDismissRequest = { if (interactive) dismiss() }, properties = DialogProperties(
        usePlatformDefaultWidth = false, dismissOnClickOutside = false)) {
        if (interactive) TvRemoteDialogKeys(onDismiss)
        LaunchedEffect(interactive) {
            if (interactive) {
                withFrameNanos { }
                if (initialFocus == null || !runCatching { initialFocus.requestFocus() }.getOrDefault(false)) {
                    close.requestFocus()
                }
            }
        }
        val appearance = remember { Animatable(if (motion.lite) 1f else 0f) }
        LaunchedEffect(motion.lite) {
            if (motion.lite) appearance.snapTo(1f)
            else appearance.animateTo(1f, tween(motion.duration(170), easing = TvRibbonEasing))
        }
        val compact = safe.contentWidth < 645.dp || safe.height - safe.vertical * 2 < 340.dp
        val colors = LocalMediaColors.current
        val fill = if (LocalTvRibbonDark.current && !motion.lite) Modifier.background(PopupTint)
            else Modifier.background(colors.surface)
        Box(Modifier.fillMaxSize().background(Color(0x4503090C)), contentAlignment = Alignment.Center) {
            Box(Modifier.matchParentSize().pointerInput(interactive) {
                if (interactive) detectTapGestures { dismiss() }
            })
            Column(Modifier.padding(horizontal = safe.horizontal, vertical = safe.vertical)
                .widthIn(max = width).fillMaxWidth().heightIn(max = 452.dp)
                .graphicsLayer {
                    alpha = appearance.value
                    translationY = (1f - appearance.value) * 10.dp.toPx()
                }
                .clip(PopupShape).then(fill).border(.75.dp, colors.secondary.copy(alpha = .2f), PopupShape)
                .pointerInput(Unit) { detectTapGestures { } }.then(modifier)
                .padding(horizontal = if (compact) 14.dp else 26.dp, vertical = if (compact) 8.dp else 17.dp)) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text(title, Modifier.weight(1f), style = MediaType.pageTitle, color = colors.text)
                    TvRibbonAction(onDismiss, Modifier.focusRequester(close), iconLabel = closeLabel) {
                        Icon(painterResource(Art.drawable.fileway_ic_close), null, Modifier.size(21.dp))
                    }
                }
                Spacer(Modifier.height(if (compact) 6.dp else 12.dp))
                content()
            }
        }
    }
}

@Composable
internal fun TvMediaTextPopup(title: String, entries: List<String>, onDismiss: () -> Unit) {
    val colors = LocalMediaColors.current
    val scroll = rememberScrollState()
    TvMediaPopup(title, 570.dp, onDismiss, Modifier.onPreviewKeyEvent { event ->
        if (event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
        val direction = when (event.key) {
            Key.DirectionDown -> 1f
            Key.DirectionUp -> -1f
            else -> return@onPreviewKeyEvent false
        }
        scroll.dispatchRawDelta(direction * scroll.viewportSize * .65f)
        true
    }) {
        Column(Modifier.fillMaxWidth().weight(1f, fill = false)
            .drawWithContent {
                drawContent()
                val range = scroll.maxValue
                if (range <= 0 || range == Int.MAX_VALUE) return@drawWithContent
                val x = size.width - 2.dp.toPx()
                val height = (size.height * size.height / (size.height + range)).coerceAtLeast(18.dp.toPx())
                val top = (size.height - height) * scroll.value / range
                drawLine(colors.secondary.copy(alpha = .2f), Offset(x, 0f), Offset(x, size.height), 1.dp.toPx())
                drawLine(colors.accent, Offset(x, top), Offset(x, top + height), 3.dp.toPx(), StrokeCap.Round)
            }.padding(end = 12.dp).verticalScroll(scroll).padding(vertical = 6.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)) {
            entries.filter(String::isNotBlank).forEachIndexed { index, entry ->
                if (index > 0) Spacer(Modifier.fillMaxWidth().height(.75.dp).background(colors.secondary.copy(alpha = .15f)))
                Text(entry, style = tvTextStyle(17, 28), color = colors.text)
            }
        }
    }
}
