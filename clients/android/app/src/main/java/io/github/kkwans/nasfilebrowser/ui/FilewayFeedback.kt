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
import androidx.compose.foundation.layout.*
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Snackbar
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalAccessibilityManager
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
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

@Composable
internal fun FilewayFeedbackHost() {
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
    Box(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing.union(WindowInsets.ime))
        .padding(horizontal = 16.dp, vertical = 12.dp), contentAlignment = Alignment.TopCenter) {
        AnimatedVisibility(
            visible = text != null,
            enter = if (reducedMotion) fadeIn(snap()) else fadeIn(tween(180)) + slideInVertically(tween(200)) { -it / 3 },
            exit = if (reducedMotion) fadeOut(snap()) else fadeOut(tween(150)) + slideOutVertically(tween(160)) { -it / 3 },
        ) {
            Snackbar(
                modifier = Modifier.widthIn(max = 480.dp).semantics { liveRegion = LiveRegionMode.Polite },
                shape = MaterialTheme.shapes.small,
                dismissAction = {
                    FilewayTextButton(onClick = feedback::dismiss) {
                        Text("关闭", color = MaterialTheme.colorScheme.inversePrimary)
                    }
                },
            ) { Text(lastText) }
        }
    }
}
