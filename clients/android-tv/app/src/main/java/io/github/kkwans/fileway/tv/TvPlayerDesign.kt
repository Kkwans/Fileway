package io.github.kkwans.fileway.tv

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.dismiss
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.tv.material3.*
import io.github.kkwans.fileway.design.R as Art
import kotlinx.coroutines.delay

/** Media surfaces are independent of the ordinary page theme and the video pixels. */
internal object TvPlayerDesign {
    val surface = Color(0xF00B171A)
    val raised = Color(0xFF26383B)
    val selected: Color
        @Composable @ReadOnlyComposable get() = TvRibbonColors.palette(true, LocalTvDisplay.current.focusAccent).selected
    val text = Color(0xFFF7F9F8)
    val secondary = Color(0xFFBCC9C9)
    val muted = Color(0xFFA3B6B5)
    val accent: Color
        @Composable @ReadOnlyComposable get() = TvRibbonColors.palette(true, LocalTvDisplay.current.focusAccent).accent
    val feedback = Color(0xE8071516)
    val divider = Color(0xFF33474A)
    val outline = Color(0xFF9CB4B2)
    val focus: Color
        @Composable @ReadOnlyComposable get() = TvRibbonColors.palette(true, LocalTvDisplay.current.focusAccent).focus
    val onAccent: Color
        @Composable @ReadOnlyComposable get() = TvRibbonColors.palette(true, LocalTvDisplay.current.focusAccent).onAccent
}

@Composable internal fun playerFocusColor(focused: Boolean): Color = animateColorAsState(
    if (focused) TvPlayerDesign.focus else Color.Transparent, tween(LocalTvMotion.current.duration(100)), label = "player-focus",
).value

/** A new media/seek operation and lifecycle stop both invalidate the pending delay. */
@Composable internal fun delayedPlayerFeedback(busy: Boolean, mediaGeneration: Long, operation: Int): Boolean {
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    var started by remember(lifecycle) { mutableStateOf(lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) }
    var visible by remember(mediaGeneration, operation) { mutableStateOf(false) }
    DisposableEffect(lifecycle, mediaGeneration, operation) {
        val observer = LifecycleEventObserver { _, _ ->
            started = lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)
            if (!started) visible = false
        }
        lifecycle.addObserver(observer)
        onDispose { lifecycle.removeObserver(observer) }
    }
    LaunchedEffect(busy, started, mediaGeneration, operation) {
        visible = false
        if (busy && started) { delay(400); visible = true }
    }
    return busy && started && visible
}

/** Animate only while a confirmed wait is visible and the activity is started. */
@Composable internal fun TvPlaybackWaiting(title: String, modifier: Modifier = Modifier) {
    Row(modifier.background(TvPlayerDesign.feedback, CircleShape)
        .padding(horizontal = 16.dp, vertical = 10.5.dp)
        .semantics { liveRegion = LiveRegionMode.Polite },
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        TvWaitArc(Modifier.size(19.dp))
        Text(title, color = TvPlayerDesign.text, style = tvTextStyle(14.5f, 21f, FontWeight.Medium))
    }
}

@Composable internal fun TvPlaybackFeedback(title: String, modifier: Modifier = Modifier, icon: Int? = null, detail: String? = null) {
    Row(modifier.widthIn(max = 480.dp).background(TvPlayerDesign.feedback, TvShape)
        .border(1.dp, Color.White.copy(alpha = .12f), TvShape).padding(horizontal = 20.dp, vertical = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
        if (icon != null) Icon(painterResource(icon), null, Modifier.size(24.dp), tint = TvPlayerDesign.text)
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(title, style = tvTextStyle(18, 28, FontWeight.Medium), color = TvPlayerDesign.text)
            if (!detail.isNullOrBlank()) Text(detail, style = tvTextStyle(16, 24).copy(fontFeatureSettings = "tnum"),
                color = TvPlayerDesign.secondary)
        }
    }
}

@Composable internal fun TvPlaybackNotice(message: String, onDismiss: () -> Unit, modifier: Modifier = Modifier) {
    val dismissLatest by rememberUpdatedState(onDismiss)
    TvPlaybackFeedback(message, modifier.pointerInput(message) { detectTapGestures { dismissLatest() } }
        .semantics { dismiss { dismissLatest(); true } })
}

/** Material Symbols' play_arrow triangle already carries most of its optical shift;
 * its area centroid sits ~2.1% left of center inside the square viewport. */
internal fun tvPlayOpticalOffset(iconSize: Dp): Dp = iconSize * 0.021f

@Composable internal fun TvPausedPlayback(
    onResume: () -> Unit, pending: Boolean, modifier: Modifier = Modifier, pauseIcon: Boolean = false,
) {
    val interaction = remember { MutableInteractionSource() }
    val focused by interaction.collectIsFocusedAsState()
    val resume = { if (!pending) onResume() }
    // A paused state always presents a play button so the user knows pressing OK resumes playback.
    @Suppress("UNUSED_PARAMETER") val unused = pauseIcon
    Button(onClick = resume, interactionSource = interaction,
        modifier = modifier.size(72.dp).border(if (focused) 2.dp else 1.25.dp,
            if (focused) TvPlayerDesign.focus else Color.White.copy(alpha = .32f), CircleShape)
            .tvTouch(resume, interaction = interaction)
            .semantics { contentDescription = if (pending) "正在恢复播放" else "继续播放" },
        contentPadding = PaddingValues(0.dp), shape = ButtonDefaults.shape(CircleShape),
        scale = ButtonDefaults.scale(focusedScale = 1f), border = ButtonDefaults.border(focusedBorder = Border.None),
        colors = ButtonDefaults.colors(containerColor = Color(0xB8091214),
            focusedContainerColor = TvPlayerDesign.raised.copy(alpha = .86f),
            contentColor = TvPlayerDesign.text, focusedContentColor = TvPlayerDesign.text)) {
        Box(Modifier.fillMaxWidth().height(72.dp), contentAlignment = Alignment.Center) {
            if (pending) Text("恢复中", style = tvTextStyle(16, 24), color = TvPlayerDesign.text)
            else Icon(painterResource(Art.drawable.fileway_ic_play_filled),
                null, Modifier.size(36.dp).offset(x = tvPlayOpticalOffset(36.dp)))
        }
    }
}
