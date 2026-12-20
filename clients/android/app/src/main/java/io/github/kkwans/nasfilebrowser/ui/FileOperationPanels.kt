package io.github.kkwans.nasfilebrowser.ui

import android.os.Build
import android.view.Gravity
import android.view.WindowManager
import io.github.kkwans.nasfilebrowser.ui.adaptive.FilewayBackHandler as BackHandler
import io.github.kkwans.nasfilebrowser.ui.adaptive.FilewayBackMotion
import io.github.kkwans.nasfilebrowser.ui.adaptive.filewayBackMotion
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowCompat
import io.github.kkwans.nasfilebrowser.R
import io.github.kkwans.nasfilebrowser.ui.adaptive.LocalFilewayWindowLayout
import io.github.kkwans.nasfilebrowser.ui.adaptive.FilewayHeightClass
import io.github.kkwans.nasfilebrowser.ui.designsystem.FilewayTheme

/** One object's foreground. The details owner survives while its child window is shown. */
internal enum class FileOperationDestination { DETAILS, RENAME, TAGS, CHECKSUM, FAVORITE, TRASH }
internal class FileOperationForeground {
    var onClosed: () -> Unit = {}
    fun close() { onClosed(); onClosed = {} }
    var destination by mutableStateOf(FileOperationDestination.DETAILS)
        private set
    var revision by mutableIntStateOf(0)
        private set
    var returnAction by mutableStateOf<String?>(null)
        private set
    fun open(destination: FileOperationDestination, action: String) {
        returnAction = action
        this.destination = destination
        revision++
    }
    fun back() { destination = FileOperationDestination.DETAILS; revision++ }
}
internal val LocalFileOperationForeground = staticCompositionLocalOf<FileOperationForeground?> { null }
internal data class FileOperationWindowMotion(val attachedSheetStyle: Int, val floatingDialogStyle: Int)
internal val LocalFileOperationWindowMotion = staticCompositionLocalOf<FileOperationWindowMotion?> { null }

@Composable internal fun FileOperationSheet(
    title: String,
    onDismiss: () -> Unit,
    canDismiss: Boolean = true,
    back: Boolean = false,
    footer: (@Composable RowScope.() -> Unit)? = null,
    stableHeight: Boolean = false,
    backDescription: String = "返回文件详情",
    headerDetail: String? = null,
    headerActions: (@Composable RowScope.() -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit,
) = FileOperationSurface(title, onDismiss, canDismiss, back, sheet = true, footer, stableHeight, backDescription, headerDetail, headerActions, content)

@Composable internal fun FileOperationDialog(
    title: String,
    onDismiss: () -> Unit,
    canDismiss: Boolean = true,
    footer: (@Composable RowScope.() -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit,
) = FileOperationSurface(title, onDismiss, canDismiss, back = false, sheet = false, footer, false, "返回", null, null, content)

/** Operation windows are bounded native floating dialogs. The body owns its one scroll container. */
@OptIn(ExperimentalLayoutApi::class)
@Composable private fun FileOperationSurface(
    title: String, onDismiss: () -> Unit, canDismiss: Boolean, back: Boolean, sheet: Boolean,
    footer: (@Composable RowScope.() -> Unit)?, stableHeight: Boolean, backDescription: String,
    headerDetail: String?, headerActions: (@Composable RowScope.() -> Unit)?, content: @Composable ColumnScope.() -> Unit,
) {
    val windowLayout = LocalFilewayWindowLayout.current
    val windowMotion = LocalFileOperationWindowMotion.current
    // On tablets/foldables (>= 600dp), convert bottom-attached sheets into centered floating cards
    // so controls never stretch awkwardly across the bottom edge of a wide display.
    val bottomAttached = sheet && !windowLayout.useLargeDialogs
    val density = LocalDensity.current
    val layoutDirection = LocalLayoutDirection.current
    val configuration = LocalConfiguration.current
    val hostSize = LocalWindowInfo.current.containerSize
    // The host may be another dialog with its own IME. Only use its fixed
    // display edges here. The focused window fits the keyboard independently.
    val displayEdges = WindowInsets.systemBars.union(WindowInsets.displayCutout)
    val safeLeft = displayEdges.getLeft(density, layoutDirection)
    val safeRight = displayEdges.getRight(density, layoutDirection)
    val safeTop = displayEdges.getTop(density)
    val safeBottom = displayEdges.getBottom(density)
    val hostWidth = hostSize.width.takeIf { it > 0 } ?: with(density) { configuration.screenWidthDp.dp.roundToPx() }
    val hostHeight = hostSize.height.takeIf { it > 0 } ?: with(density) { configuration.screenHeightDp.dp.roundToPx() }
    val horizontalMargin = with(density) { if (bottomAttached) 0.dp.roundToPx() else 24.dp.roundToPx() }
    val maxWidth = with(density) { (if (bottomAttached) 640.dp else if (sheet) 620.dp else 480.dp).roundToPx() }
    val surfaceWidth = (hostWidth - safeLeft - safeRight - horizontalMargin * 2)
        .coerceAtLeast(1)
        .coerceAtMost(maxWidth)
    // Attached sheets paint the gesture area themselves; floating dialogs stay in
    // the safe rectangle. The footer owns the one navigation inset below its actions.
    val surfaceHeight = (hostHeight - safeTop - if (bottomAttached) 0 else safeBottom).coerceAtLeast(1)
    val surfaceWidthDp = with(density) { surfaceWidth.toDp() }
    val surfaceHeightDp = with(density) { surfaceHeight.toDp() }
    // Freeze the first complete framework measurement, not the eventual network result.
    // Width/inset/font changes get a fresh layout; data changes only scroll inside it.
    var firstHeight by remember(surfaceWidth, surfaceHeight, density.fontScale, density.density) { mutableStateOf<Int?>(null) }
    val heldHeight = firstHeight?.let { with(density) { it.toDp() } }
    Dialog(onDismissRequest = { if (canDismiss) onDismiss() }, properties = DialogProperties(
        usePlatformDefaultWidth = false, decorFitsSystemWindows = !bottomAttached, dismissOnBackPress = false,
        dismissOnClickOutside = canDismiss,
    )) {
        val focus = LocalFocusManager.current
        val keyboard = LocalSoftwareKeyboardController.current
        val view = LocalView.current
        val dialogWindow = (view.parent as? DialogWindowProvider)?.window
        var blurred by remember { mutableStateOf(false) }
        FilewayDialogGlass(bottomAttached = bottomAttached) { blurred = it }
        val glassColor = filewayGlassColor(blurred)
        SideEffect {
            dialogWindow?.let { window ->
                if (bottomAttached) WindowCompat.setDecorFitsSystemWindows(window, false)
                val attributes = window.attributes
                windowMotion?.let { attributes.windowAnimations = if (bottomAttached) it.attachedSheetStyle else it.floatingDialogStyle }
                if (bottomAttached) {
                    attributes.flags = attributes.flags or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                        WindowManager.LayoutParams.FLAG_DRAWS_SYSTEM_BAR_BACKGROUNDS
                }
                attributes.fitFilewayKeyboard(edgeToEdge = bottomAttached)
                if (bottomAttached && Build.VERSION.SDK_INT >= 30) {
                    // Compose Dialog(decorFitsSystemWindows = false) clears BOTH
                    // types and sides. IME in the type mask alone fits no edge.
                    // Navigation bars stay out of the mask and belong to the footer.
                    attributes.setFitInsetsSides(android.view.WindowInsets.Side.all())
                }
                attributes.gravity = if (bottomAttached) Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL else Gravity.CENTER
                attributes.x = 0
                // The parent frame is already inset by the IME. Adding imeBottom
                // here would move a floating window twice.
                attributes.y = 0
                attributes.width = surfaceWidth
                attributes.height = WindowManager.LayoutParams.WRAP_CONTENT
                attributes.flags = attributes.flags and
                    (WindowManager.LayoutParams.FLAG_BLUR_BEHIND or WindowManager.LayoutParams.FLAG_DIM_BEHIND).inv()
                attributes.dimAmount = 0f
                window.attributes = attributes
            }
        }
        val localNavigation = WindowInsets.navigationBars.getBottom(density)
        val imeVisible = WindowInsets.isImeVisible
        // A docked keyboard already moves the window off the navigation area.
        // A floating keyboard may be visible while the gesture bar still overlaps.
        val footerBottom = with(density) {
            when {
                !bottomAttached -> 0.dp
                imeVisible -> localNavigation.toDp()
                else -> maxOf(safeBottom, localNavigation).toDp()
            }
        }
        var imeDismissRequested by remember { mutableStateOf(false) }
        LaunchedEffect(imeVisible) {
            if (imeVisible && ViewCompat.getRootWindowInsets(view)?.isVisible(WindowInsetsCompat.Type.ime()) == true)
                imeDismissRequested = false
        }
        fun leave() { if (canDismiss) { focus.clearFocus(); keyboard?.hide(); onDismiss() } }
        fun requestBack() {
            val nativeIme = ViewCompat.getRootWindowInsets(view)?.isVisible(WindowInsetsCompat.Type.ime())
            if (nativeIme == true || imeVisible && !imeDismissRequested) {
                imeDismissRequested = true; focus.clearFocus(); keyboard?.hide()
            } else leave()
        }
        val backMotion = remember { FilewayBackMotion() }
        BackHandler(motion = backMotion, animate = canDismiss && !imeVisible) { requestBack() }
        val panelShape = if (bottomAttached) RoundedCornerShape(topStart = 12.dp, topEnd = 12.dp) else RoundedCornerShape(16.dp)
        Surface(
            Modifier.requiredWidth(surfaceWidthDp).filewayBackMotion(backMotion, panel = true, bottom = bottomAttached)
                .then(if (stableHeight && heldHeight != null) Modifier.height(minOf(heldHeight, surfaceHeightDp)) else Modifier.heightIn(max = surfaceHeightDp))
                .onSizeChanged { if (stableHeight && firstHeight == null && it.height > 0) firstHeight = it.height }
                .filewayGlassFrame(panelShape),
            color = glassColor,
            contentColor = FilewayTheme.colors.onSurface,
            shape = panelShape,
            shadowElevation = if (bottomAttached) 0.dp else 20.dp,
            tonalElevation = 0.dp,
        ) {
            val compact = imeVisible && windowLayout.heightClass == FilewayHeightClass.COMPACT
            Column(Modifier.fillMaxWidth().semantics { paneTitle = title }) {
                OperationPanelHeader(
                    back = back,
                    canCollapse = imeVisible && footer != null && !back && headerActions == null && headerDetail == null,
                ) {
                    if (back) FilewayIconButton(::requestBack, enabled = canDismiss, modifier = Modifier.size(48.dp)) {
                        FilewayIcon(R.drawable.ic_arrow_back, backDescription, Modifier.size(22.dp))
                    }
                    Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(title, style = MaterialTheme.typography.titleLarge,
                            maxLines = if (headerDetail == null && headerActions == null) 2 else 1,
                            overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
                        headerDetail?.let { Text(it, style = FilewayTheme.text.metadata, maxLines = 1,
                            color = FilewayTheme.colors.onSurfaceVariant, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis) }
                    }
                    headerActions?.invoke(this)
                    if (!back) FilewayIconButton(::leave, enabled = canDismiss, modifier = Modifier.size(48.dp)) {
                        FilewayIcon(R.drawable.ic_close, "关闭$title", Modifier.size(22.dp))
                    }
                }
                Column(Modifier.weight(1f, fill = stableHeight && firstHeight != null).fillMaxWidth().padding(horizontal = 20.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp), content = content)
                if (footer != null) {
                    HorizontalDivider(Modifier.padding(top = if (compact) 4.dp else 12.dp), color = FilewayTheme.colors.outlineVariant)
                    Row(Modifier.fillMaxWidth()
                        .padding(bottom = footerBottom)
                        .padding(horizontal = 20.dp, vertical = if (compact) 4.dp else 12.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End), verticalAlignment = Alignment.CenterVertically,
                        content = footer)
                } else {
                    Spacer(Modifier.height(12.dp))
                    if (sheet) Spacer(Modifier.height(footerBottom))
                }
            }
        }
    }
}

/** Only measure the header adaptively. The editor must retain its composition,
 * focus and scroll state as the focused window changes height. */
@Composable private fun OperationPanelHeader(
    back: Boolean,
    canCollapse: Boolean,
    content: @Composable RowScope.() -> Unit,
) {
    val modifier = Modifier.fillMaxWidth().padding(
        start = if (back) 4.dp else 20.dp, end = 4.dp, top = 8.dp, bottom = 4.dp,
    )
    if (!canCollapse) {
        Row(modifier, verticalAlignment = Alignment.CenterVertically, content = content)
        return
    }
    BoxWithConstraints {
        val fieldHeight = with(LocalDensity.current) {
            maxOf(56.dp, MaterialTheme.typography.bodyMedium.lineHeight.toDp() + 32.dp)
        }
        // Reserve the 48dp title and action targets with their regular padding.
        if (maxHeight >= (48.dp + 12.dp) + fieldHeight + (48.dp + 36.dp)) {
            Row(modifier, verticalAlignment = Alignment.CenterVertically, content = content)
        }
    }
}

/** Full last component first; the selectable full path never loses its target to ellipsis. */
@Composable internal fun FileOperationLocation(label: String, path: String, showBasename: Boolean = true) {
    FilewayGlassSection(Modifier.fillMaxWidth()) {
        Column(Modifier.fillMaxWidth().padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(label, style = FilewayTheme.text.metadata, color = FilewayTheme.colors.onSurfaceVariant)
            SelectionContainer {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    if (showBasename) Text(path.trimEnd('/').substringAfterLast('/').ifEmpty { "根目录" }, style = MaterialTheme.typography.titleMedium)
                    Text(path, style = FilewayTheme.text.metadata, color = FilewayTheme.colors.onSurfaceVariant)
                }
            }
        }
    }
}
