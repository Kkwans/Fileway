package io.github.kkwans.nasfilebrowser.ui

import android.content.Context
import android.content.ContextWrapper
import androidx.activity.compose.LocalActivity
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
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
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalAccessibilityManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.chrisbanes.haze.HazeInput
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.blur.HazeBlurStyle
import dev.chrisbanes.haze.blur.HazeColorEffect
import dev.chrisbanes.haze.blur.hazeBlur
import io.github.kkwans.nasfilebrowser.MainActivity
import io.github.kkwans.nasfilebrowser.R
import io.github.kkwans.nasfilebrowser.data.ToastPosition
import io.github.kkwans.nasfilebrowser.data.ToastPreferences
import io.github.kkwans.nasfilebrowser.ui.designsystem.LocalFilewayReducedMotion
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.roundToInt

enum class FilewayToastKind {
    INFO,
    SUCCESS,
    WARNING,
    ERROR,
}

data class FilewayToastMessage(
    val id: Long,
    val message: String,
    val kind: FilewayToastKind = FilewayToastKind.INFO,
    val actionLabel: String? = null,
    val onAction: (() -> Unit)? = null,
    val durationOverrideMs: Long? = null,
    val showCountdown: Boolean = false,
)

internal fun inferToastKind(message: String): FilewayToastKind {
    val text = message.trim()
    return when {
        text.contains("失败") || text.contains("错误") || text.contains("无法") ||
            text.contains("异常") || text.contains("未能") || text.contains("超时") -> FilewayToastKind.ERROR
        text.contains("即将执行") || text.contains("警告") || text.contains("风险") ||
            text.contains("暂不") || text.contains("拦截") || text.contains("冲突") -> FilewayToastKind.WARNING
        text.contains("已") || text.contains("成功") || text.contains("完成") ||
            text.contains("保存") || text.contains("撤回") -> FilewayToastKind.SUCCESS
        else -> FilewayToastKind.INFO
    }
}

/** Only transient messages replace one another. Actionable retry prompts use
 * the host directly and keep ownership until dismissed or answered. */
internal class FilewayNotices(private val host: SnackbarHostState) {
    private val messages = Channel<String>(Channel.CONFLATED)

    fun show(message: String) {
        val text = message.trim()
        if (text.isNotEmpty()) messages.trySend(text)
    }

    suspend fun display() {
        messages.receiveAsFlow()
            .filter { it != host.currentSnackbarData?.visuals?.message }
            .collectLatest { message ->
                host.showSnackbar(message, withDismissAction = false)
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
    private var nextId = 1L
    var current by mutableStateOf<FilewayToastMessage?>(null)
        private set

    fun show(
        message: String,
        kind: FilewayToastKind = inferToastKind(message),
        actionLabel: String? = null,
        onAction: (() -> Unit)? = null,
        durationOverrideMs: Long? = null,
        showCountdown: Boolean = !actionLabel.isNullOrBlank(),
    ) {
        val text = message.trim()
        if (text.isEmpty()) return
        val existing = current
        if (existing != null && existing.message == text && existing.actionLabel == actionLabel && existing.kind == kind) {
            return
        }
        current = FilewayToastMessage(
            id = nextId++,
            message = text,
            kind = kind,
            actionLabel = actionLabel?.takeIf { it.isNotBlank() },
            onAction = onAction,
            durationOverrideMs = durationOverrideMs,
            showCountdown = showCountdown,
        )
    }

    fun dismiss() { current = null }
}

internal tailrec fun Context.showFilewayFeedback(
    message: String,
    kind: FilewayToastKind = inferToastKind(message),
    actionLabel: String? = null,
    onAction: (() -> Unit)? = null,
    durationOverrideMs: Long? = null,
    showCountdown: Boolean = !actionLabel.isNullOrBlank(),
) {
    when (this) {
        is MainActivity -> transientFeedback.show(
            message = message,
            kind = kind,
            actionLabel = actionLabel,
            onAction = onAction,
            durationOverrideMs = durationOverrideMs,
            showCountdown = showCountdown,
        )
        is ContextWrapper -> baseContext.showFilewayFeedback(
            message = message,
            kind = kind,
            actionLabel = actionLabel,
            onAction = onAction,
            durationOverrideMs = durationOverrideMs,
            showCountdown = showCountdown,
        )
    }
}

internal tailrec fun Context.dismissFilewayFeedback() {
    when (this) {
        is MainActivity -> transientFeedback.dismiss()
        is ContextWrapper -> baseContext.dismissFilewayFeedback()
    }
}

private data class ToastPalette(
    val tint: Color,
    val fallback: Color,
    val border: Color,
    val accent: Color,
    val text: Color,
    val iconRes: Int,
)

@Composable
private fun rememberToastPalette(kind: FilewayToastKind, isDark: Boolean): ToastPalette {
    val scheme = MaterialTheme.colorScheme
    return remember(kind, isDark, scheme.primary) {
        val baseText = if (isDark) Color(0xFFF2F5F9) else Color(0xFF1B2433)
        when (kind) {
            FilewayToastKind.ERROR -> ToastPalette(
                tint = if (isDark) Color(0xFF331F23).copy(alpha = 0.80f) else Color(0xFFFFF5F5).copy(alpha = 0.84f),
                fallback = if (isDark) Color(0xFF2D1C20).copy(alpha = 0.94f) else Color(0xFFFDF3F3).copy(alpha = 0.96f),
                border = if (isDark) Color(0xFFEF8C8C).copy(alpha = 0.28f) else Color(0xFFC96A6A).copy(alpha = 0.28f),
                accent = if (isDark) Color(0xFFF09A9A) else Color(0xFFB84A4A),
                text = baseText,
                iconRes = R.drawable.ic_info,
            )
            FilewayToastKind.WARNING -> ToastPalette(
                tint = if (isDark) Color(0xFF2F281A).copy(alpha = 0.80f) else Color(0xFFFFFAF0).copy(alpha = 0.84f),
                fallback = if (isDark) Color(0xFF2B2418).copy(alpha = 0.94f) else Color(0xFFFCF7EC).copy(alpha = 0.96f),
                border = if (isDark) Color(0xFFE6C174).copy(alpha = 0.28f) else Color(0xFFC49A42).copy(alpha = 0.28f),
                accent = if (isDark) Color(0xFFE7C479) else Color(0xFF9F711A),
                text = baseText,
                iconRes = R.drawable.ic_info,
            )
            FilewayToastKind.SUCCESS -> ToastPalette(
                tint = if (isDark) Color(0xFF1B2C26).copy(alpha = 0.80f) else Color(0xFFF3FBF7).copy(alpha = 0.84f),
                fallback = if (isDark) Color(0xFF182722).copy(alpha = 0.94f) else Color(0xFFF1FAF5).copy(alpha = 0.96f),
                border = if (isDark) Color(0xFF7FD1A7).copy(alpha = 0.26f) else Color(0xFF4A9B74).copy(alpha = 0.24f),
                accent = if (isDark) Color(0xFF7CD0A5) else Color(0xFF2A7D56),
                text = baseText,
                iconRes = R.drawable.ic_check,
            )
            FilewayToastKind.INFO -> ToastPalette(
                tint = if (isDark) Color(0xFF1B2230).copy(alpha = 0.80f) else Color(0xFFF7FAFF).copy(alpha = 0.82f),
                fallback = if (isDark) Color(0xFF1A2130).copy(alpha = 0.94f) else Color(0xFFFAFCFF).copy(alpha = 0.96f),
                border = if (isDark) Color.White.copy(alpha = 0.14f) else Color(0xFF7B8DA3).copy(alpha = 0.22f),
                accent = if (isDark) Color(0xFF8FB8F0) else scheme.primary,
                text = baseText,
                iconRes = R.drawable.ic_info,
            )
        }
    }
}

/**
 * Refined low-saturation frosted-glass toast pill.
 * - Normal notices carry NO redundant "关闭" button (swipe to dismiss naturally).
 * - Important notices expose a clean action pill + optional countdown progress line.
 */
@Composable
internal fun FilewayGlassToastCard(
    message: String,
    modifier: Modifier = Modifier,
    kind: FilewayToastKind = inferToastKind(message),
    actionLabel: String? = null,
    onAction: (() -> Unit)? = null,
    countdownKey: Any? = null,
    countdownDurationMs: Long = 0L,
    hazeState: HazeState? = LocalFilewayHazeState.current,
    darkOverride: Boolean? = null,
) {
    val scheme = MaterialTheme.colorScheme
    val isDark = darkOverride ?: (scheme.surface.luminance() < 0.5f)
    val palette = rememberToastPalette(kind, isDark)
    val shape = RoundedCornerShape(15.dp)
    val style = remember(palette.tint, palette.fallback) {
        HazeBlurStyle {
            blurRadius(26.dp)
            noiseFactor(0.025f)
            backgroundColor(palette.fallback)
            colorEffects(listOf(HazeColorEffect.tint(palette.tint)))
            fallbackColorEffect(HazeColorEffect.tint(palette.fallback))
        }
    }
    val hasAction = !actionLabel.isNullOrBlank() && onAction != null
    val progress = remember(countdownKey, countdownDurationMs) { Animatable(1f) }
    LaunchedEffect(countdownKey, countdownDurationMs) {
        if (countdownDurationMs > 0L) {
            progress.snapTo(1f)
            progress.animateTo(
                targetValue = 0f,
                animationSpec = tween(durationMillis = countdownDurationMs.toInt(), easing = LinearEasing),
            )
        }
    }

    Box(
        modifier = modifier
            .widthIn(max = 460.dp)
            .shadow(
                elevation = if (isDark) 12.dp else 9.dp,
                shape = shape,
                ambientColor = Color.Black.copy(alpha = if (isDark) 0.26f else 0.07f),
                spotColor = Color.Black.copy(alpha = if (isDark) 0.30f else 0.11f),
            )
            .clip(shape)
            .then(
                if (hazeState != null) {
                    Modifier.hazeBlur(HazeInput.Sources(hazeState), style)
                } else {
                    Modifier.background(palette.fallback, shape)
                },
            )
            .border(BorderStroke(0.75.dp, palette.border), shape)
            .semantics { liveRegion = LiveRegionMode.Polite },
    ) {
        Row(
            modifier = Modifier
                .padding(
                    start = 13.dp,
                    end = if (hasAction) 8.dp else 15.dp,
                    top = 10.dp,
                    bottom = if (countdownDurationMs > 0L) 12.dp else 10.dp,
                ),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(9.dp),
        ) {
            Box(
                modifier = Modifier
                    .size(22.dp)
                    .clip(CircleShape)
                    .background(palette.accent.copy(alpha = if (isDark) 0.18f else 0.12f)),
                contentAlignment = Alignment.Center,
            ) {
                FilewayIcon(
                    palette.iconRes,
                    null,
                    Modifier.size(13.dp),
                    tint = palette.accent,
                )
            }
            Text(
                text = message,
                modifier = Modifier.weight(1f, fill = false),
                style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Medium),
                color = palette.text,
                maxLines = 3,
                overflow = TextOverflow.Ellipsis,
            )
            if (hasAction) {
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(9.dp))
                        .background(palette.accent.copy(alpha = if (isDark) 0.20f else 0.13f))
                        .clickable(role = Role.Button, onClick = onAction)
                        .padding(horizontal = 11.dp, vertical = 6.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = actionLabel,
                        color = palette.accent,
                        style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                        maxLines = 1,
                    )
                }
            }
        }
        if (countdownDurationMs > 0L) {
            Box(
                modifier = Modifier
                    .align(Alignment.BottomStart)
                    .fillMaxWidth(progress.value.coerceIn(0f, 1f))
                    .height(2.dp)
                    .background(palette.accent.copy(alpha = 0.65f)),
            )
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
            kind = inferToastKind(data.visuals.message),
            actionLabel = data.visuals.actionLabel,
            onAction = if (data.visuals.actionLabel != null) ({ data.performAction() }) else null,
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
    val context = LocalContext.current
    val feedback = (LocalActivity.current as? MainActivity)?.transientFeedback ?: return
    val prefs by remember(context) { ToastPreferences.observe(context) }.collectAsStateWithLifecycle()
    val msg = feedback.current
    var lastMsg by remember { mutableStateOf<FilewayToastMessage?>(null) }
    if (msg != null) lastMsg = msg
    val display = msg ?: lastMsg
    val reducedMotion = LocalFilewayReducedMotion.current
    val isTop = prefs.position == ToastPosition.TOP

    val baseDurationMs = remember(msg, prefs) {
        when {
            msg == null -> prefs.normalDurationMs
            msg.durationOverrideMs != null -> msg.durationOverrideMs
            msg.actionLabel != null -> prefs.importantDurationMs
            msg.kind == FilewayToastKind.WARNING || msg.kind == FilewayToastKind.ERROR -> prefs.alertDurationMs
            else -> prefs.normalDurationMs
        }
    }
    val timeout = LocalAccessibilityManager.current?.calculateRecommendedTimeoutMillis(
        originalTimeoutMillis = baseDurationMs,
        containsText = true,
        containsIcons = true,
        containsControls = msg?.actionLabel != null,
    ) ?: baseDurationMs

    LaunchedEffect(msg?.id, timeout) {
        if (msg != null) {
            delay(timeout)
            if (feedback.current?.id == msg.id) feedback.dismiss()
        }
    }

    val scope = rememberCoroutineScope()
    val dragX = remember(msg?.id) { Animatable(0f) }
    val dragY = remember(msg?.id) { Animatable(0f) }

    Box(
        Modifier
            .fillMaxSize()
            .then(
                if (isTop) {
                    Modifier.windowInsetsPadding(WindowInsets.statusBars).padding(start = 16.dp, end = 16.dp, top = 12.dp)
                } else {
                    Modifier.windowInsetsPadding(WindowInsets.navigationBars.union(WindowInsets.ime))
                        .padding(start = 16.dp, end = 16.dp, bottom = bottomClearance)
                },
            ),
        contentAlignment = if (isTop) Alignment.TopCenter else Alignment.BottomCenter,
    ) {
        AnimatedVisibility(
            visible = msg != null,
            enter = if (reducedMotion) {
                fadeIn(snap())
            } else {
                fadeIn(tween(180)) + slideInVertically(tween(220)) { if (isTop) -it / 2 else it / 2 }
            },
            exit = if (reducedMotion) {
                fadeOut(snap())
            } else {
                fadeOut(tween(150)) + slideOutVertically(tween(170)) { if (isTop) -it / 2 else it / 2 }
            },
        ) {
            display?.let { item ->
                FilewayGlassToastCard(
                    message = item.message,
                    kind = item.kind,
                    actionLabel = item.actionLabel,
                    onAction = if (item.onAction != null) {
                        {
                            val action = item.onAction
                            feedback.dismiss()
                            action()
                        }
                    } else null,
                    countdownKey = item.id,
                    countdownDurationMs = if (item.showCountdown) timeout else 0L,
                    hazeState = hazeState,
                    modifier = Modifier
                        .offset { IntOffset(dragX.value.roundToInt(), dragY.value.roundToInt()) }
                        .pointerInput(item.id, isTop) {
                            detectHorizontalDragGestures(
                                onDragEnd = {
                                    if (abs(dragX.value) > 120f) {
                                        feedback.dismiss()
                                    } else {
                                        scope.launch { dragX.animateTo(0f, tween(160)) }
                                    }
                                },
                                onHorizontalDrag = { change, delta ->
                                    change.consume()
                                    scope.launch { dragX.snapTo(dragX.value + delta) }
                                },
                            )
                        }
                        .pointerInput(item.id, isTop) {
                            detectVerticalDragGestures(
                                onDragEnd = {
                                    val dismiss = if (isTop) dragY.value < -50f else dragY.value > 50f
                                    if (dismiss) feedback.dismiss()
                                    else scope.launch { dragY.animateTo(0f, tween(160)) }
                                },
                                onVerticalDrag = { change, delta ->
                                    change.consume()
                                    val next = if (isTop) (dragY.value + delta).coerceAtMost(24f)
                                    else (dragY.value + delta).coerceAtLeast(-24f)
                                    scope.launch { dragY.snapTo(next) }
                                },
                            )
                        },
                )
            }
        }
    }
}
