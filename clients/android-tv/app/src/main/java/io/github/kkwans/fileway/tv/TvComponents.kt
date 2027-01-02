package io.github.kkwans.fileway.tv

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.PressInteraction
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.composed
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.res.painterResource
import io.github.kkwans.fileway.design.R as Art
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import androidx.compose.ui.platform.LocalView
import android.os.SystemClock
import android.view.KeyEvent
import android.view.Window
import androidx.tv.material3.*
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.interaction.collectIsFocusedAsState

internal val LocalTvInteractive = staticCompositionLocalOf { true }
internal val LocalTvCompact = staticCompositionLocalOf { false }
internal val LocalTvConfirmKeyGuard = staticCompositionLocalOf<TvConfirmKeyGuard?> { null }

internal fun TvConfirmKeyGuard.intercept(event: KeyEvent): Boolean = consume(
    TvConfirmPress(event.keyCode, event.downTime, event.deviceId),
    release = event.action == KeyEvent.ACTION_UP,
    repeat = event.action == KeyEvent.ACTION_DOWN && event.repeatCount > 0,
)

val LocalTvRemoteGateway=staticCompositionLocalOf<TvRemoteGateway?>{null}

@Immutable internal data class TvSurfaceRoles(
    val chrome: Color, val raised: Color, val secondaryText: Color, val outline: Color,
)
internal val LocalTvSurfaces = staticCompositionLocalOf { TvRibbonColors.darkSurfaces }
internal val TvShape = RoundedCornerShape(12.dp)
internal val TvOptionIconSize = 24.dp

private val TvTypography = Typography(
    displayLarge = tvTextStyle(36, 44, FontWeight.Medium),
    displayMedium = tvTextStyle(32, 40, FontWeight.Medium),
    displaySmall = tvTextStyle(28, 36, FontWeight.Medium),
    headlineLarge = tvTextStyle(28, 36, FontWeight.Medium),
    headlineMedium = tvTextStyle(24, 32, FontWeight.Medium),
    headlineSmall = tvTextStyle(22, 30, FontWeight.Medium),
    titleLarge = tvTextStyle(23, 32, FontWeight.Medium),
    titleMedium = tvTextStyle(20, 28, FontWeight.Medium),
    titleSmall = tvTextStyle(18, 26, FontWeight.Medium),
    bodyLarge = tvTextStyle(16, 24),
    bodyMedium = tvTextStyle(15, 23),
    bodySmall = tvTextStyle(14, 21),
    labelLarge = tvTextStyle(15.5f, 22f, FontWeight.Medium),
    labelMedium = tvTextStyle(15, 21, FontWeight.Medium),
    labelSmall = tvTextStyle(14, 20, FontWeight.Medium),
)

@Composable fun TvTheme(dark: Boolean, media: Boolean = false, content: @Composable () -> Unit) {
    val immersive = dark || media
    val display = LocalTvDisplay.current
    val focusAccent = display.focusAccent
    val backdrop = display.backdropTheme
    val palette = TvRibbonColors.palette(immersive, focusAccent, backdrop)
    val surfaces = TvRibbonColors.surfaces(immersive, backdrop)
    val base = if (immersive) darkColorScheme() else lightColorScheme()
    val colors = base.copy(
        primary = palette.focus, onPrimary = palette.onAccent,
        primaryContainer = palette.selected, onPrimaryContainer = palette.text,
        surfaceTint = palette.accent, border = palette.secondary, borderVariant = surfaces.outline,
        secondary = palette.accent, onSecondary = palette.onAccent,
        secondaryContainer = palette.selected, onSecondaryContainer = palette.text,
        background = palette.canvas, onBackground = palette.text,
        surface = palette.surface, onSurface = palette.text,
        surfaceVariant = palette.raised, onSurfaceVariant = palette.secondary,
    )
    MaterialTheme(colorScheme = colors, typography = TvTypography) {
        CompositionLocalProvider(
            LocalContentColor provides palette.text,
            LocalTvSurfaces provides surfaces,
            LocalTvPalette provides palette,
            io.github.kkwans.fileway.tv.medialibrary.LocalMediaColors provides palette,
            LocalTvRibbonDark provides immersive,
            content = content,
        )
    }
}

@Composable fun TvButton(label: String, onClick: () -> Unit, modifier: Modifier = Modifier, selected: Boolean = false, enabled: Boolean = true,
    icon: Int? = null, content: (@Composable RowScope.() -> Unit)? = null) {
    TvRibbonAction(onClick, modifier, enabled, selected) {
        if (content != null) content() else {
            if (icon != null) {
                Icon(painterResource(icon), null, Modifier.size(21.dp))
                Spacer(Modifier.width(6.dp))
            }
            Text(label, style = MaterialTheme.typography.labelLarge)
        }
    }
}

/** Active focused TV input state synced with the mobile remote control. */
data class TvActiveInput(
    val fieldId: String,
    val label: String,
    val value: String,
    val password: Boolean,
    val editing: Boolean,
    val onSetText: (String) -> Unit,
    val onExitEdit: () -> Unit,
)

@Composable fun TvField(label: String, value: String, onValueChange: (String) -> Unit, modifier: Modifier = Modifier,
    password: Boolean = false, options: KeyboardOptions = KeyboardOptions.Default,
    focusedBorderColor: Color = MaterialTheme.colorScheme.primary,
    keyboardActions: KeyboardActions = KeyboardActions.Default, showLabel: Boolean = true,
    placeholder: String? = null) {
    val fieldId = remember(label) { java.util.UUID.randomUUID().toString() }
    var wrapperFocused by remember { mutableStateOf(false) }
    var editing by remember { mutableStateOf(false) }
    var editorEverFocused by remember(editing) { mutableStateOf(false) }
    val wrapperFocus = remember { FocusRequester() }
    val editorFocus = remember { FocusRequester() }
    val keyboard = androidx.compose.ui.platform.LocalSoftwareKeyboardController.current
    val view = LocalView.current
    val gateway = LocalTvRemoteGateway.current
    val interactive = LocalTvInteractive.current
    val latest by rememberUpdatedState(onValueChange)
    val latestValue by rememberUpdatedState(value)
    val receiver = remember { { text: String -> latest(text) } }
    fun exitEdit(restoreWrapper: Boolean = true) {
        editing = false
        keyboard?.hide()
        view.context.getSystemService(android.view.inputmethod.InputMethodManager::class.java)
            ?.hideSoftInputFromWindow(view.windowToken, 0)
        if (restoreWrapper) runCatching { wrapperFocus.requestFocus() }
    }
    val active = wrapperFocused || editing
    LaunchedEffect(editing) {
        if (editing) {
            androidx.compose.runtime.withFrameNanos {}
            runCatching { editorFocus.requestFocus() }
            keyboard?.show()
        }
    }
    SideEffect {
        if (active && gateway != null) {
            gateway.input = receiver
            gateway.setActiveInput(TvActiveInput(
                fieldId = fieldId,
                label = label,
                value = value,
                password = password,
                editing = editing,
                onSetText = { text -> latest(text) },
                onExitEdit = { exitEdit(restoreWrapper = true) },
            ))
        }
    }
    DisposableEffect(gateway, fieldId) {
        onDispose {
            if (gateway?.input === receiver) gateway.input = null
            gateway?.clearActiveInput(fieldId)
        }
    }
    LaunchedEffect(active, gateway, fieldId) {
        if (!active && gateway != null) {
            if (gateway.input === receiver) gateway.input = null
            gateway.clearActiveInput(fieldId)
        }
    }
    val shape = RoundedCornerShape(12.dp)
    val borderColor = if (editing || wrapperFocused) focusedBorderColor else LocalTvSurfaces.current.outline
    Column(modifier, verticalArrangement = Arrangement.spacedBy(6.dp)) {
        if (showLabel) Text(label, style = MaterialTheme.typography.bodySmall, color = LocalTvSurfaces.current.secondaryText)
        if (editing && interactive) {
            BasicTextField(
                value = value,
                onValueChange = onValueChange,
                enabled = interactive,
                singleLine = true,
                textStyle = MaterialTheme.typography.bodyLarge.copy(color = MaterialTheme.colorScheme.onSurface),
                visualTransformation = if (password) PasswordVisualTransformation() else VisualTransformation.None,
                cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                keyboardOptions = options,
                keyboardActions = KeyboardActions(
                    onDone = { exitEdit(); keyboardActions.onDone?.invoke(this) },
                    onSearch = { exitEdit(); keyboardActions.onSearch?.invoke(this) },
                    onGo = { exitEdit(); keyboardActions.onGo?.invoke(this) },
                    onNext = { exitEdit(restoreWrapper = false); keyboardActions.onNext?.invoke(this) },
                    onSend = { exitEdit(); keyboardActions.onSend?.invoke(this) },
                ),
                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
                    .focusRequester(editorFocus)
                    .semantics { contentDescription = label }
                    .onFocusChanged {
                        if (it.isFocused) {
                            editorEverFocused = true
                        } else if (editorEverFocused && editing) {
                            exitEdit(restoreWrapper = false)
                        }
                    }
                    .onPreviewKeyEvent { event ->
                        val code = event.nativeKeyEvent.keyCode
                        if (event.type == KeyEventType.KeyDown &&
                            (code == KeyEvent.KEYCODE_BACK || code == KeyEvent.KEYCODE_ESCAPE)) {
                            exitEdit()
                            true
                        } else false
                    }
                    .background(MaterialTheme.colorScheme.surface, shape)
                    .border(2.dp, borderColor, shape)
                    .padding(12.dp),
            )
        } else {
            val shown = when {
                password && value.isNotEmpty() -> "•".repeat(value.length.coerceAtMost(24))
                value.isNotEmpty() -> value
                else -> placeholder.orEmpty()
            }
            val muted = value.isEmpty()
            Row(
                Modifier.fillMaxWidth().heightIn(min = 48.dp)
                    .focusRequester(wrapperFocus)
                    .semantics { contentDescription = label }
                    .onFocusChanged { wrapperFocused = it.isFocused }
                    .onPreviewKeyEvent { event ->
                        if (event.type == KeyEventType.KeyDown && event.nativeKeyEvent.repeatCount == 0 &&
                            interactive && event.nativeKeyEvent.keyCode in setOf(
                                KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER)) {
                            editing = true
                            true
                        } else false
                    }
                    .clickable(enabled = interactive) { editing = true }
                    .background(MaterialTheme.colorScheme.surface, shape)
                    .border(if (wrapperFocused) 2.dp else 1.dp, borderColor, shape)
                    .padding(horizontal = 12.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    shown,
                    modifier = Modifier.weight(1f),
                    style = MaterialTheme.typography.bodyLarge,
                    color = if (muted) LocalTvSurfaces.current.secondaryText.copy(alpha = .7f) else MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                )
                if (wrapperFocused && interactive) {
                    Text(
                        "按确定输入",
                        style = tvTextStyle(11.5f, 15f),
                        color = focusedBorderColor.copy(alpha = .85f),
                        maxLines = 1,
                    )
                }
            }
        }
    }
}

@Composable fun TvPanel(title: String, onDismiss: () -> Unit, onBack: () -> Unit = onDismiss, content: @Composable ColumnScope.() -> Unit) {
    val overlaySpec = LocalTvDisplay.current.resolvedOverlaySpec()
    Dialog(onDismissRequest = onBack, properties = DialogProperties(usePlatformDefaultWidth = false, dismissOnClickOutside = false)) {
        TvApplyDialogBlur(overlaySpec.blurDp)
        TvRemoteDialogKeys(onBack)
        val body = remember { FocusRequester() }
        val closeFocus = remember { FocusRequester() }
        LaunchedEffect(title) {
            androidx.compose.runtime.withFrameNanos {}
            if (!runCatching { body.requestFocus() }.getOrDefault(false)) {
                runCatching { closeFocus.requestFocus() }
            }
        }
        BoxWithConstraints(Modifier.fillMaxSize().background(Color(0xFF03090C).copy(alpha = overlaySpec.scrimAlpha))) {
            Column(Modifier.align(Alignment.CenterEnd).width((maxWidth * .46f).coerceIn(320.dp, 460.dp)).fillMaxHeight()
                .tvOverlayGlassSurface(MaterialTheme.colorScheme.surface, RoundedCornerShape(topStart = 19.dp, bottomStart = 19.dp), overlaySpec)
                .padding(start = 20.dp, end = LocalTvLayout.current.horizontal, top = LocalTvLayout.current.vertical,
                    bottom = LocalTvLayout.current.vertical), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text(title, Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
                    TvToolbarAction("关闭", Art.drawable.fileway_ic_close, onDismiss, Modifier.focusRequester(closeFocus))
                }
                Column(Modifier.weight(1f).fillMaxWidth().focusRequester(body).focusGroup(),verticalArrangement=Arrangement.spacedBy(12.dp),content=content)
            }
        }
    }
}

/** Dialogs own a separate Android Window; dispatch to that actual focus tree. */
@Composable fun TvRemoteDialogKeys(onBack:()->Unit){
    val gateway=LocalTvRemoteGateway.current;val view=LocalView.current;val confirmGuard=LocalTvConfirmKeyGuard.current
    val latestBack by rememberUpdatedState(onBack)
    DisposableEffect(gateway,view,confirmGuard){
        val previousKey=gateway?.key;val previousBack=gateway?.back
        val window=(view.parent as? DialogWindowProvider)?.window
        val previousCallback=window?.callback
        val goBack:()->Unit={
            val active = gateway?.activeInput
            val imm = view.context.getSystemService(android.view.inputmethod.InputMethodManager::class.java)
            val imeVisible = androidx.core.view.ViewCompat.getRootWindowInsets(view)?.isVisible(androidx.core.view.WindowInsetsCompat.Type.ime()) == true
            when {
                active?.editing == true -> {
                    active.onExitEdit()
                    window?.let { androidx.core.view.WindowInsetsControllerCompat(it, view).hide(androidx.core.view.WindowInsetsCompat.Type.ime()) }
                    imm?.hideSoftInputFromWindow(view.windowToken, 0)
                }
                imeVisible -> {
                    window?.let { androidx.core.view.WindowInsetsControllerCompat(it, view).hide(androidx.core.view.WindowInsetsCompat.Type.ime()) }
                    imm?.hideSoftInputFromWindow(view.windowToken, 0)
                }
                else -> latestBack()
            }
        }
        val guardedCallback = if (window != null && previousCallback != null) object : Window.Callback by previousCallback {
            override fun dispatchKeyEvent(event: KeyEvent): Boolean {
                if (confirmGuard?.intercept(event) == true) return true
                if (event.keyCode == KeyEvent.KEYCODE_ESCAPE) {
                    if (event.action == KeyEvent.ACTION_UP && !event.isCanceled) goBack()
                    return true
                }
                return previousCallback.dispatchKeyEvent(event)
            }
        } else null
        if (window != null && guardedCallback != null) window.callback = guardedCallback
        val receiver:(Int)->Unit={code->val time=SystemClock.uptimeMillis();view.rootView.dispatchKeyEvent(KeyEvent(time,time,KeyEvent.ACTION_DOWN,code,0));view.rootView.dispatchKeyEvent(KeyEvent(time,time,KeyEvent.ACTION_UP,code,0));Unit}
        gateway?.key=receiver;gateway?.back=goBack
        onDispose{
            if (window != null && guardedCallback != null && window.callback === guardedCallback) window.callback = previousCallback
            if(gateway?.key===receiver)gateway.key=previousKey;if(gateway?.back===goBack)gateway.back=previousBack
        }
    }
}

fun tvTime(milliseconds: Long): String {
    val seconds = milliseconds.coerceAtLeast(0) / 1000
    return if (seconds >= 3600) "%d:%02d:%02d".format(seconds/3600, seconds/60%60, seconds%60) else "%d:%02d".format(seconds/60, seconds%60)
}
fun tvSize(bytes: Long): String = when { bytes >= 1073741824 -> "%.1f GB".format(bytes / 1073741824.0); bytes >= 1048576 -> "%.1f MB".format(bytes/1048576.0); bytes >= 1024 -> "%.0f KB".format(bytes/1024.0); else -> "$bytes B" }

/** Keep repeats of one physical press together even when focus changes. */
internal class TvRemoteKeyLatch {
    private val consumed = mutableMapOf<Int, Long>()

    fun down(key: Int, downTime: Long, repeat: Int, handle: () -> Boolean): Boolean {
        // A dialog can receive the old key-up after focus leaves this tree.
        // A new physical press must never inherit that abandoned latch.
        if (repeat == 0 || consumed[key] != downTime) consumed.remove(key)
        val handled = handle()
        if (handled) consumed[key] = downTime
        return handled || consumed[key] == downTime
    }

    fun up(key: Int, downTime: Long): Boolean {
        if (consumed[key] != downTime) return false
        consumed.remove(key)
        return true
    }
}

/** Consume a handled remote press through release, including repeats after focus moves. */
fun Modifier.tvRemoteKeys(onDown: (androidx.compose.ui.input.key.KeyEvent) -> Boolean): Modifier = this.composed {
    val consumed = remember { TvRemoteKeyLatch() }
    this.onPreviewKeyEvent { event ->
        val key = event.nativeKeyEvent.keyCode
        val downTime = event.nativeKeyEvent.downTime
        when (event.type) {
            androidx.compose.ui.input.key.KeyEventType.KeyDown -> {
                var handled = false
                val result = consumed.down(key, downTime, event.nativeKeyEvent.repeatCount) {
                    onDown(event).also { handled = it }
                }
                if (BuildConfig.DEBUG && key == KeyEvent.KEYCODE_DPAD_DOWN && result) {
                    android.util.Log.d("FilewayTvInput", "remote-down handled=$handled consumed=$result repeat=${event.nativeKeyEvent.repeatCount}")
                }
                result
            }
            androidx.compose.ui.input.key.KeyEventType.KeyUp -> consumed.up(key, downTime).also {
                if (BuildConfig.DEBUG && key == KeyEvent.KEYCODE_DPAD_DOWN && it) android.util.Log.d("FilewayTvInput", "remote-down released")
            }
            else -> false
        }
    }
}

/** TV Material 1.1.0 provides D-pad/semantics actions without pointer clicks.
 * Add pointer handling only, keeping its existing focus and key semantics.
 * A scroll cancels the press; lifting after a scroll never opens a card. */
fun Modifier.tvTouch(onClick: () -> Unit, enabled: Boolean = true, interaction: MutableInteractionSource? = null,
    onLongClick: (() -> Unit)? = null, requestFocusOnTouch: Boolean = true): Modifier = composed {
    val click by rememberUpdatedState(onClick)
    val longClick by rememberUpdatedState(onLongClick)
    val focus = remember { FocusRequester() }
    this.focusRequester(focus).pointerInput(enabled, interaction, onLongClick != null, requestFocusOnTouch) {
        if (enabled) detectTapGestures(
            onPress = { point ->
                if (requestFocusOnTouch) focus.requestFocus()
                val press = PressInteraction.Press(point)
                interaction?.emit(press)
                val released=tryAwaitRelease()
                if (released) interaction?.emit(PressInteraction.Release(press))
                else interaction?.emit(PressInteraction.Cancel(press))
            },
            onTap = { click() },
            onLongPress = if (onLongClick != null) ({ longClick?.invoke() }) else null,
        )
    }
}

@Composable fun delayedBusy(busy: Boolean): Boolean {
    var visible by remember { mutableStateOf(false) }
    LaunchedEffect(busy) { if (busy) { kotlinx.coroutines.delay(300); visible = true } else visible = false }
    return busy && visible
}


internal fun tvDate(value:String):String=runCatching {
    java.time.OffsetDateTime.parse(value).format(java.time.format.DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm"))
}.getOrDefault(value)


@Composable internal fun TvToolbarAction(label:String,icon:Int,onClick:()->Unit,modifier:Modifier=Modifier,enabled:Boolean=true,quiet:Boolean=false) {
    TvRibbonAction(onClick, modifier, enabled, quiet = quiet, iconLabel = label) {
        Icon(painterResource(icon), null, Modifier.size(21.dp))
    }
}

/** A current value and keyboard focus are different states. The fixed check
 * slot keeps labels aligned when a different row receives focus. */
@Composable internal fun TvOptionRow(
    title:String, onClick:()->Unit, modifier:Modifier=Modifier, supporting:String?=null,
    selected:Boolean=false, enabled:Boolean=true, icon:Int?=null, value:String?=null, destination:Boolean=false,
    showSelection:Boolean=true, leading:(@Composable ()->Unit)?=null, dense:Boolean=false,
) {
    val interactive=LocalTvInteractive.current
    val colors=MaterialTheme.colorScheme
    val interaction=remember { MutableInteractionSource() }
    val active = enabled && interactive
    val focused by interaction.collectIsFocusedAsState()
    val hovered by interaction.collectIsHoveredAsState()
    val dark = LocalTvRibbonDark.current
    val palette = LocalTvPalette.current
    val focusFill = if (dark) palette.focus else Color.White
    val focusText = if (dark) Color(0xFF101D20) else palette.text
    val pressFill = if (dark) palette.accent else palette.selected
    val rowModifier = modifier.fillMaxWidth().heightIn(min = if (dense) 48.dp else 52.dp)
        .tvTouch(onClick, active, interaction).hoverable(interaction, enabled = active)
        .focusProperties { canFocus = active }
        .border(2.dp, if (focused && active) palette.focus else Color.Transparent, TvShape)
    val shape = ListItemDefaults.shape(TvShape)
    val scale = ListItemDefaults.scale(focusedScale = 1f, pressedScale = 1f,
        focusedSelectedScale = 1f, pressedSelectedScale = 1f)
    val rowColors = ListItemDefaults.colors(
        containerColor = if (hovered) palette.raised else Color.Transparent, contentColor = colors.onSurface,
        selectedContainerColor = palette.selected, selectedContentColor = palette.accent,
        focusedContainerColor = focusFill, focusedContentColor = focusText,
        focusedSelectedContainerColor = focusFill, focusedSelectedContentColor = focusText,
        pressedContainerColor = pressFill, pressedContentColor = focusText,
        pressedSelectedContainerColor = pressFill, pressedSelectedContentColor = focusText,
        disabledContainerColor = Color.Transparent, disabledContentColor = palette.secondary.copy(alpha = .65f))
    val headlineContent: @Composable () -> Unit = {
        Text(title, style = MaterialTheme.typography.bodyLarge, maxLines = 2, overflow = TextOverflow.Ellipsis)
    }
    val supportingContent: (@Composable () -> Unit)? = supporting?.takeIf { it.isNotBlank() }?.let { subtitle ->
        { Text(subtitle, style = MaterialTheme.typography.bodySmall, color = LocalContentColor.current.copy(alpha = .75f),
            maxLines = 2, overflow = TextOverflow.Ellipsis) }
    }
    val leadingContent: (@Composable BoxScope.() -> Unit)? = when {
        leading != null -> { { leading() } }
        icon != null -> { { Icon(painterResource(icon), null, Modifier.size(TvOptionIconSize)) } }
        else -> null
    }
    val trailingContent: @Composable () -> Unit = {
        Row(horizontalArrangement=Arrangement.spacedBy(10.dp),verticalAlignment=Alignment.CenterVertically){
            value?.let{Text(it,style=MaterialTheme.typography.labelMedium)}
            if(destination)Icon(painterResource(Art.drawable.fileway_ic_expand_more),null,Modifier.size(20.dp).rotate(-90f))
            else if(showSelection)Box(Modifier.size(24.dp),contentAlignment=Alignment.Center){if(selected)Icon(painterResource(Art.drawable.fileway_ic_check),null,Modifier.size(22.dp))}
        }
    }
    if (dense) {
        DenseListItem(selected, onClick, headlineContent, rowModifier, enabled = active, supportingContent = supportingContent,
            leadingContent = leadingContent, trailingContent = trailingContent, shape = shape, colors = rowColors,
            scale = scale, interactionSource = interaction)
    } else {
        ListItem(selected, onClick, headlineContent, rowModifier, enabled = active, supportingContent = supportingContent,
            leadingContent = leadingContent, trailingContent = trailingContent, shape = shape, colors = rowColors,
            scale = scale, interactionSource = interaction)
    }
}

@Composable internal fun TvQuietAction(label:String,onClick:()->Unit) {
    TvRibbonAction(onClick, quiet = true) {
        Text(label, style = MaterialTheme.typography.labelMedium)
    }
}
