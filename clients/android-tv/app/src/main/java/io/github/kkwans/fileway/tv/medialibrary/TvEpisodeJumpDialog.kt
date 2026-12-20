package io.github.kkwans.fileway.tv.medialibrary

import android.content.ClipboardManager
import android.view.KeyEvent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.currentStateAsState
import androidx.tv.material3.Icon
import androidx.tv.material3.Text
import io.github.kkwans.fileway.design.R as Art
import io.github.kkwans.fileway.tv.LocalTvInteractive
import io.github.kkwans.fileway.tv.LocalTvRemoteGateway
import io.github.kkwans.fileway.tv.TvLoadingLabel
import io.github.kkwans.fileway.tv.delayedBusy
import io.github.kkwans.fileway.tv.tvTextStyle

internal fun TvEpisodeJumpState?.failureFor(number: Int?): TvEpisodeJumpState? =
    this?.takeIf { !it.loading && it.number == number && it.error != null }

/** The same callback can outlive several edits and receive both accessibility and remote confirmation. */
internal class EpisodeJumpSubmit(
    private val text: () -> String,
    private val edit: () -> Unit,
    private val send: (Int) -> Unit,
) : () -> Unit {
    private var current: TvEpisodeJumpState? = null
    private var interactive = false
    var sent = false
        private set

    fun update(state: TvEpisodeJumpState?, enabled: Boolean) {
        if (state !== current) sent = false
        current = state
        interactive = enabled
    }

    override fun invoke() {
        val state = current
        if (!interactive || sent || state?.loading == true || state?.resultId != null) return
        if (state?.error != null && !state.canEdit && !state.canRetry) return
        val input = text()
        if (input.length !in 1..4 || !input.all(Char::isDigit)) return
        val number = input.toIntOrNull()?.takeIf { it in 1..9999 } ?: return
        if (state.failureFor(number)?.canEdit == true) return edit()
        sent = true
        send(number)
    }
}


internal fun acceptsEpisodeRemoteInput(
    editable: Boolean, closed: Boolean, windowFocused: Boolean, lifecycle: Lifecycle.State, owner: Boolean,
) = editable && !closed && windowFocused && lifecycle == Lifecycle.State.RESUMED && owner

internal fun episodeDigit(key: Int): Int? = when (key) {
    in KeyEvent.KEYCODE_0..KeyEvent.KEYCODE_9 -> key - KeyEvent.KEYCODE_0
    in KeyEvent.KEYCODE_NUMPAD_0..KeyEvent.KEYCODE_NUMPAD_9 -> key - KeyEvent.KEYCODE_NUMPAD_0
    else -> null
}

private const val ERASE = 9
private const val ZERO = 10
private const val CONFIRM = 11
private const val FIVE = 4

internal fun episodeKeyEnabled(index: Int, text: String, busy: Boolean, blocked: Boolean): Boolean = when {
    busy -> false
    blocked -> index == CONFIRM
    index == CONFIRM -> text.toIntOrNull()?.let { it in 1..9999 } == true
    index == ERASE -> text.isNotEmpty()
    else -> true
}

/** A failed lookup belongs to the previous draft, even if the next number starts with the same digit. */
internal class EpisodeDigits(private val draft: MutableState<String>) {
    val text get() = draft.value
    var warning by mutableStateOf<String?>(null)
        private set
    private var edited by mutableStateOf<TvEpisodeJumpState?>(null, referentialEqualityPolicy())

    fun failure(jump: TvEpisodeJumpState?) =
        jump?.takeUnless { it === edited }?.failureFor(text.toIntOrNull())

    fun replace(next: String, jump: TvEpisodeJumpState?): Boolean {
        if (next.length > 4 || !next.all(Char::isDigit)) {
            warning = "请输入最多 4 位数字"
            return false
        }
        warning = null
        draft.value = next
        edited = jump
        return true
    }

    fun append(digit: Int, jump: TvEpisodeJumpState?): Boolean =
        replace((if (failure(jump) != null) "" else text) + digit, jump)

    fun erase(jump: TvEpisodeJumpState?) = replace(text.dropLast(1), jump)
    fun clearWarning() { warning = null }
}

@Composable
internal fun TvEpisodeJumpDialog(jump: TvEpisodeJumpState?, onCancelJump: (() -> Unit)?,
    close: () -> Unit, onSubmit: (Int) -> Unit) {
    val active = LocalTvInteractive.current
    val context = LocalContext.current
    val draft = rememberSaveable { mutableStateOf(jump?.number?.toString().orEmpty()) }
    val digits = remember(draft) { EpisodeDigits(draft) }
    val center = remember { FocusRequester() }
    val confirm = remember { FocusRequester() }
    val popup = remember { FocusRequester() }
    var nextFocus by remember { mutableStateOf<FocusRequester?>(null) }
    val current by rememberUpdatedState(jump)
    val send by rememberUpdatedState(onSubmit)
    val closed = remember { mutableStateOf(false) }
    val dismiss = {
        if (!closed.value) {
            closed.value = true
            close()
            onCancelJump?.invoke()
        }
    }
    if (jump?.resultId != null) {
        SideEffect { dismiss() }
        return
    }
    val failure = digits.failure(jump)
    val blocked = failure != null && !failure.canEdit && !failure.canRetry
    val busy = jump?.loading == true
    val legacyClose by rememberUpdatedState(close.takeIf { onCancelJump == null })
    val submit = remember(digits, center, confirm) {
        EpisodeJumpSubmit({ digits.text }, {
            digits.replace("", current)
            nextFocus = center
        }, { number ->
            digits.clearWarning()
            nextFocus = confirm
            legacyClose?.invoke()
            send(number)
        })
    }
    SideEffect { submit.update(jump?.takeUnless { it.error != null && failure == null }, active && !blocked) }
    val canEdit by rememberUpdatedState(active && !busy && !blocked)
    fun accepts() = canEdit && !closed.value && !submit.sent
    fun focusAfterTyping() {
        nextFocus = if (episodeKeyEnabled(CONFIRM, digits.text, false, false)) confirm else center
    }
    fun eraseDigit() {
        digits.erase(current)
        if (!episodeKeyEnabled(CONFIRM, digits.text, false, false)) nextFocus = center
    }
    val replace by rememberUpdatedState<(String) -> Boolean> { text ->
        if (accepts() && digits.replace(text, current)) {
            focusAfterTyping()
            true
        } else false
    }
    val activate by rememberUpdatedState<(Int) -> Unit> { index ->
        if (index == CONFIRM && blocked) dismiss()
        else if (accepts()) when (index) {
            CONFIRM -> submit()
            ERASE -> eraseDigit()
            else -> digits.append(if (index == ZERO) 0 else index + 1, current)
        }
    }
    // Keep all keyboard handling in this dialog window. Text entry never creates an IME session.
    val keys = Modifier.focusRequester(popup).onPreviewKeyEvent { event ->
        val native = event.nativeKeyEvent
        val code = native.keyCode
        val digit = episodeDigit(code)
        val paste = code == KeyEvent.KEYCODE_V && native.isCtrlPressed
        val erase = code == KeyEvent.KEYCODE_DEL || code == KeyEvent.KEYCODE_FORWARD_DEL
        if (code == KeyEvent.KEYCODE_NUMPAD_ENTER) {
            if (event.type == KeyEventType.KeyUp && !native.isCanceled) activate(CONFIRM)
            true
        } else if (digit != null || paste || erase) {
            if (event.type == KeyEventType.KeyDown && accepts() && (erase || native.repeatCount == 0)) {
                when {
                    digit != null -> if (digits.append(digit, current)) focusAfterTyping()
                    erase -> eraseDigit()
                    paste -> {
                        val clip = context.getSystemService(ClipboardManager::class.java)?.primaryClip
                        if (clip != null && clip.itemCount > 0) clip.getItemAt(0).text?.let { replace(it.toString()) }
                    }
                }
            }
            true
        } else false
    }

    TvMediaPopup("跳到第几集", 376.dp, dismiss, keys, initialFocus = center) {
        // The host window loses focus while this Dialog owns input.
        val gateway = LocalTvRemoteGateway.current
        val window = LocalWindowInfo.current
        val lifecycle = LocalLifecycleOwner.current.lifecycle
        val state by lifecycle.currentStateAsState()
        if (gateway != null && canEdit && !closed.value && window.isWindowFocused && state == Lifecycle.State.RESUMED) {
            DisposableEffect(gateway, window, lifecycle) {
                val receiver = object : (String) -> Unit {
                    override fun invoke(text: String) {
                        if (acceptsEpisodeRemoteInput(canEdit, closed.value, window.isWindowFocused,
                                lifecycle.currentState, gateway.input === this)) {
                            replace(text)
                        }
                    }
                }
                gateway.input = receiver
                onDispose { if (gateway.input === receiver) gateway.input = null }
            }
        }

        // The close action is the only enabled descendant during a lookup. Wait until
        // the keypad has applied its enabled flags before handing focus back to it.
        LaunchedEffect(active, busy, nextFocus) {
            if (!active || closed.value) return@LaunchedEffect
            if (busy) popup.requestFocus()
            else nextFocus?.let {
                if (!it.requestFocus()) center.requestFocus()
                nextFocus = null
            }
        }
        val colors = LocalMediaColors.current
        val scale = LocalDensity.current.fontScale
        val valid = digits.text.toIntOrNull()?.let { it in 1..9999 } == true
        val status = digits.warning ?: failure?.error ?: when {
            digits.text.isEmpty() -> "输入集数"
            !valid -> "请输入 1–9999 之间的集数"
            else -> "在当前季内查找"
        }
        val number = Modifier.semantics {
            contentDescription = "集数"
            editableText = AnnotatedString(digits.text)
            isEditable = !blocked && !busy
            if (!blocked && !busy) {
                setText { replace(it.text) }
                onImeAction(ImeAction.Done) { if (valid) activate(CONFIRM); valid }
            }
        }
        BoxWithConstraints(Modifier.fillMaxWidth().weight(1f, fill = false)) {
            val compact = maxHeight < 300.dp
            val info = if (compact) 58.dp else 86.dp
            val gap = if (compact) 5.dp else 8.dp
            val keyHeight = ((maxHeight - info - gap * 4) / 4).coerceIn(30.dp, 48.dp)
            val statusColor = if (failure != null || digits.warning != null) colors.text else colors.secondary
            val loading = delayedBusy(busy)
            @Composable fun Label() {
                if (loading) TvLoadingLabel("正在查找")
                else Text(status, Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                    style = MediaType.secondary, color = statusColor, textAlign = TextAlign.Center)
            }
            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(gap)) {
                if (compact) Row(Modifier.fillMaxWidth().height(info), verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(digits.text.ifEmpty { "—" }, number.width(80.dp * scale), style = MediaType.pageTitle,
                        textAlign = TextAlign.Center, color = colors.accent)
                    Box(Modifier.weight(1f), contentAlignment = Alignment.Center) { Label() }
                } else Column(Modifier.fillMaxWidth().height(info), horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(digits.text.ifEmpty { "—" }, number, style = tvTextStyle(27, 34), color = colors.accent)
                    Box(Modifier.weight(1f), contentAlignment = Alignment.Center) { Label() }
                }
                repeat(4) { row ->
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        repeat(3) { col ->
                            val index = row * 3 + col
                            val focus = when (index) {
                                FIVE -> Modifier.focusRequester(center)
                                CONFIRM -> Modifier.focusRequester(confirm)
                                else -> Modifier
                            }
                            JumpKey(index, Modifier.weight(1f).height(keyHeight).then(focus),
                                when {
                                    blocked -> "关闭"
                                    failure?.canEdit == true -> "重输"
                                    failure?.canRetry == true -> "重试"
                                    else -> "确认"
                                }, episodeKeyEnabled(index, digits.text, busy, blocked)) { activate(index) }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun JumpKey(index: Int, modifier: Modifier, action: String, enabled: Boolean, click: () -> Unit) {
    val colors = LocalMediaColors.current
    var focused by remember { mutableStateOf(false) }
    val submit = index == CONFIRM
    val ink = when {
        focused -> colors.onPlay
        !enabled -> colors.secondary.copy(alpha = .55f)
        submit -> colors.accent
        else -> colors.text
    }
    MediaSurface(click, modifier.onFocusChanged { focused = it.isFocused },
        enabled = enabled, container = if (submit) colors.selected else colors.text.copy(alpha = .065f)) {
        Box(Modifier.fillMaxSize().background(if (focused) colors.play else androidx.compose.ui.graphics.Color.Transparent,
            MediaLayout.shape), contentAlignment = Alignment.Center) {
            when (index) {
                ERASE -> Icon(painterResource(Art.drawable.fileway_ic_backspace), "退格", Modifier.size(22.dp), tint = ink)
                CONFIRM -> Text(action, style = MediaType.action, color = ink)
                else -> Text(if (index == ZERO) "0" else (index + 1).toString(), style = MediaType.sectionTitle, color = ink)
            }
        }
    }
}
