package io.github.kkwans.nasfilebrowser.ui

import android.content.Context
import android.content.ContextWrapper
import androidx.activity.compose.LocalActivity
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalAccessibilityManager
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import dev.chrisbanes.haze.HazeInput
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.blur.HazeBlurStyle
import dev.chrisbanes.haze.blur.HazeColorEffect
import dev.chrisbanes.haze.blur.hazeBlur
import io.github.kkwans.nasfilebrowser.MainActivity
import io.github.kkwans.nasfilebrowser.ui.designsystem.LocalFilewayReducedMotion
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.receiveAsFlow

/** Only transient messages replace one another. Actionable retry prompts use
 * the host directly and keep ownership until dismissed or answered. */
internal class FilewayNotices(private val host: SnackbarHostState) {
    private val messages = Channel<String>(Channel.CONFLATED)

    fun show(message: String) {
        val text = message.trim()
        if (text.isNotEmpty()) messages.trySend(text)
    }

    suspend fun display() {
        // Compare after conflation. While A is visible, a burst B → A must
        // never discard the final A just because B has not been drawn yet.
        messages.receiveAsFlow()
            .filter { it != host.currentSnackbarData?.visuals?.message }
            .collectLatest { message ->
                host.showSnackbar(message, withDismissAction = true)
            }
    }
}

@Composable
internal fun rememberFilewayNotices(host: SnackbarHostState): FilewayNotices {
    val notices = remember(host) { FilewayNotices(host) }
    LaunchedEffect(notices) { notices.display() }
    return notices
}

/** Per activity. Replacing a notice cancels its old timeout instead of queuing
 * stale messages behind a user who has already moved on. */
internal class FilewayFeedback {
    var current by mutableStateOf<String?>(null)
        private set

    fun show(message: String) {
        val text = message.trim()
        if (text.isNotEmpty() && text != current) current = text
    }

    fun dismiss() { current = null }
}

internal tailrec fun Context.showFilewayFeedback(message: String) {
    when (this) {
        is MainActivity -> transientFeedback.show(message)
        is ContextWrapper -> baseContext.showFilewayFeedback(message)
    }
}

internal tailrec fun Context.dismissFilewayFeedback() {
    when (this) {
        is MainActivity -> transientFeedback.dismiss()
        is ContextWrapper -> baseContext.dismissFilewayFeedback()
    }
}

/** Unified light/dark translucent frosted-glass toast pill shared across the entire app. */
@Composable
internal fun FilewayGlassToastCard(
    message: String,
    modifier: Modifier = Modifier,
    actionLabel: String? = null,
    onAction: (() -> Unit)? = null,
    onDismiss: (() -> Unit)? = null,
    hazeState: HazeState? = LocalFilewayHazeState.current,
    darkOverride: Boolean? = null,
) {
    val scheme = MaterialTheme.colorScheme
    val isDark = darkOverride ?: (scheme.surface.luminance() < 0.5f)
    val shape = RoundedCornerShape(16.dp)
    val tint = if (isDark) Color(0xFF1A2130).copy(alpha = 0.78f) else Color(0xFFF7FAFF).copy(alpha = 0.80f)
    val fallback = if (isDark) Color(0xFF1A2130).copy(alpha = 0.92f) else Color(0xFFFAFCFF).copy(alpha = 0.94f)
    val borderColor = if (isDark) Color.White.copy(alpha = 0.14f) else Color(0xFF7B8DA3).copy(alpha = 0.24f)
    val textColor = if (isDark) Color(0xFFF3F6FA) else Color(0xFF1A2230)
    val actionColor = if (isDark) Color(0xFF93C1FF) else scheme.primary
    val dismissColor = if (isDark) Color.White.copy(alpha = 0.72f) else Color(0xFF4A586E)
    val style = remember(isDark) {
        HazeBlurStyle {
            blurRadius(28.dp)
            noiseFactor(0.025f)
            backgroundColor(fallback)
            colorEffects(listOf(HazeColorEffect.tint(tint)))
            fallbackColorEffect(HazeColorEffect.tint(fallback))
        }
    }
    Row(
        modifier = modifier
            .widthIn(max = 460.dp)
            .shadow(
                elevation = if (isDark) 12.dp else 10.dp,
                shape = shape,
                ambientColor = Color.Black.copy(alpha = if (isDark) 0.28f else 0.08f),
                spotColor = Color.Black.copy(alpha = if (isDark) 0.34f else 0.12f),
            )
            .clip(shape)
            .then(
                if (hazeState != null) {
                    Modifier.hazeBlur(HazeInput.Sources(hazeState), style)
                } else {
                    Modifier.background(fallback, shape)
                },
            )
            .border(BorderStroke(0.75.dp, borderColor), shape)
            .padding(start = 16.dp, end = if (actionLabel != null || onDismiss != null) 6.dp else 16.dp, top = 10.dp, bottom = 10.dp)
            .semantics { liveRegion = LiveRegionMode.Polite },
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Text(
            text = message,
            modifier = Modifier.weight(1f, fill = false),
            style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Medium),
            color = textColor,
            maxLines = 3,
            overflow = TextOverflow.Ellipsis,
        )
        if (!actionLabel.isNullOrBlank() && onAction != null) {
            FilewayTextButton(onClick = onAction) {
                Text(actionLabel, color = actionColor, style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold))
            }
        }
        if (onDismiss != null) {
            FilewayTextButton(onClick = onDismiss) {
                Text("关闭", color = dismissColor, style = MaterialTheme.typography.labelLarge)
            }
        }
    }
}

@Composable
internal fun FilewayGlassSnackbarHost(
    hostState: SnackbarHostState,
    modifier: Modifier = Modifier,
    hazeState: HazeState? = LocalFilewayHazeState.current,
    darkOverride: Boolean? = null,
) {
    SnackbarHost(hostState, modifier) { data ->
        FilewayGlassToastCard(
            message = data.visuals.message,
            actionLabel = data.visuals.actionLabel,
            onAction = if (data.visuals.actionLabel != null) ({ data.performAction() }) else null,
            onDismiss = if (data.visuals.withDismissAction) ({ data.dismiss() }) else null,
            hazeState = hazeState,
            darkOverride = darkOverride,
        )
    }
}

@Composable
internal fun FilewayFeedbackHost(
    hazeState: HazeState? = LocalFilewayHazeState.current,
    bottomClearance: Dp = 16.dp,
) {
    val feedback = (LocalActivity.current as? MainActivity)?.transientFeedback ?: return
    val text = feedback.current
    var lastText by remember { mutableStateOf("") }
    if (text != null) lastText = text
    val reducedMotion = LocalFilewayReducedMotion.current
    val timeout = LocalAccessibilityManager.current?.calculateRecommendedTimeoutMillis(
        originalTimeoutMillis = 3500L, containsText = true, containsIcons = false, containsControls = true,
    ) ?: 3500L
    LaunchedEffect(text, timeout) {
        if (text != null) {
            delay(timeout)
            feedback.dismiss()
        }
    }
    Box(
        Modifier
            .fillMaxSize()
            .windowInsetsPadding(WindowInsets.navigationBars.union(WindowInsets.ime))
            .padding(start = 16.dp, end = 16.dp, bottom = bottomClearance),
        contentAlignment = Alignment.BottomCenter,
    ) {
        AnimatedVisibility(
            visible = text != null,
            enter = if (reducedMotion) fadeIn(snap()) else fadeIn(tween(180)) + slideInVertically(tween(220)) { it / 3 },
            exit = if (reducedMotion) fadeOut(snap()) else fadeOut(tween(150)) + slideOutVertically(tween(170)) { it / 3 },
        ) {
            FilewayGlassToastCard(
                message = lastText,
                onDismiss = feedback::dismiss,
                hazeState = hazeState,
            )
        }
    }
}
