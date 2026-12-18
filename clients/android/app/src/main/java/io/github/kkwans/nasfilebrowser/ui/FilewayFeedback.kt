package io.github.kkwans.nasfilebrowser.ui

import android.content.Context
import android.content.ContextWrapper
import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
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

@Composable
internal fun FilewayFeedbackHost() {
    val feedback = (LocalActivity.current as? MainActivity)?.transientFeedback ?: return
    val text = feedback.current ?: return
    val timeout = LocalAccessibilityManager.current?.calculateRecommendedTimeoutMillis(
        originalTimeoutMillis = 3500L, containsText = true, containsIcons = false, containsControls = true,
    ) ?: 3500L
    LaunchedEffect(text, timeout) {
        delay(timeout)
        feedback.dismiss()
    }
    Box(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing.union(WindowInsets.ime))
        .padding(horizontal = 16.dp, vertical = 12.dp), contentAlignment = Alignment.TopCenter) {
        Snackbar(
            modifier = Modifier.widthIn(max = 480.dp).semantics { liveRegion = LiveRegionMode.Polite },
            shape = RoundedCornerShape(12.dp),
            dismissAction = {
                FilewayTextButton(onClick = feedback::dismiss) {
                    Text("关闭", color = MaterialTheme.colorScheme.inversePrimary)
                }
            },
        ) { Text(text) }
    }
}
