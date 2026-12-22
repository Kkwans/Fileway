package io.github.kkwans.nasfilebrowser.ui

import io.github.kkwans.nasfilebrowser.ui.adaptive.FilewayBackHandler as BackHandler
import io.github.kkwans.nasfilebrowser.ui.adaptive.FilewayBackMotion
import io.github.kkwans.nasfilebrowser.ui.adaptive.filewayBackMotion
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AlertDialogDefaults
import androidx.compose.material3.DatePickerColors
import androidx.compose.material3.DatePickerDefaults
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ProvideTextStyle
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupPositionProvider
import androidx.compose.ui.window.PopupProperties
import dev.chrisbanes.haze.HazeInput
import dev.chrisbanes.haze.blur.hazeBlur
import io.github.kkwans.nasfilebrowser.ui.designsystem.LocalFilewayReducedMotion

private val FullWindowPopupPosition = object : PopupPositionProvider {
    override fun calculatePosition(
        anchorBounds: IntRect,
        windowSize: IntSize,
        layoutDirection: LayoutDirection,
        popupContentSize: IntSize,
    ): IntOffset = IntOffset.Zero
}

/** Shared alert dialog surface: prefers same-window Haze glass when available, with calibrated fallback. */
@Suppress("UNUSED_PARAMETER")
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun FilewayAlertDialog(
    onDismissRequest: () -> Unit,
    confirmButton: @Composable () -> Unit,
    modifier: Modifier = Modifier,
    dismissButton: (@Composable () -> Unit)? = null,
    icon: (@Composable () -> Unit)? = null,
    title: (@Composable () -> Unit)? = null,
    text: (@Composable () -> Unit)? = null,
    shape: Shape = MaterialTheme.shapes.large,
    containerColor: Color = Color.Unspecified,
    iconContentColor: Color = Color.Unspecified,
    titleContentColor: Color = Color.Unspecified,
    textContentColor: Color = Color.Unspecified,
    tonalElevation: Dp = 0.dp,
    properties: DialogProperties = DialogProperties(),
) {
    val dialogShape = shape
    val resolvedIconColor = if (iconContentColor == Color.Unspecified) AlertDialogDefaults.iconContentColor else iconContentColor
    val resolvedTitleColor = if (titleContentColor == Color.Unspecified) AlertDialogDefaults.titleContentColor else titleContentColor
    val resolvedTextColor = if (textContentColor == Color.Unspecified) AlertDialogDefaults.textContentColor else textContentColor

    val hazeState = LocalFilewayHazeState.current
    val inSeparateDialog = (LocalView.current.parent as? DialogWindowProvider) != null
    if (hazeState != null && !inSeparateDialog) {
        val tablet = io.github.kkwans.nasfilebrowser.ui.adaptive.LocalFilewayWindowLayout.current.useLargeDialogs
        val reducedMotion = LocalFilewayReducedMotion.current
        var entered by remember { mutableStateOf(reducedMotion) }
        LaunchedEffect(reducedMotion) { entered = true }
        val progress by if (reducedMotion) {
            remember { mutableFloatStateOf(1f) }
        } else {
            animateFloatAsState(
                targetValue = if (entered) 1f else 0f,
                animationSpec = spring(dampingRatio = 0.86f, stiffness = 480f),
                label = "fileway_dialog_enter",
            )
        }
        val scrimColor = filewayOverlayScrimColor(isDialog = true)
        val glassStyle = filewayOverlayGlassStyle()
        val scrimInteraction = remember { MutableInteractionSource() }
        val cardInteraction = remember { MutableInteractionSource() }

        Popup(
            popupPositionProvider = FullWindowPopupPosition,
            onDismissRequest = { if (properties.dismissOnBackPress) onDismissRequest() },
            properties = PopupProperties(
                focusable = true,
                dismissOnBackPress = properties.dismissOnBackPress,
                dismissOnClickOutside = false,
                clippingEnabled = false,
                usePlatformDefaultWidth = false,
            ),
        ) {
            val backMotion = remember { FilewayBackMotion() }
            BackHandler(motion = backMotion, animate = properties.dismissOnBackPress) {
                if (properties.dismissOnBackPress) onDismissRequest()
            }
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(scrimColor.copy(alpha = scrimColor.alpha * progress.coerceIn(0f, 1f)))
                    .clickable(interactionSource = scrimInteraction, indication = null) {
                        if (properties.dismissOnClickOutside) onDismissRequest()
                    }
                    .windowInsetsPadding(WindowInsets.safeDrawing.union(WindowInsets.ime))
                    .padding(24.dp),
                contentAlignment = Alignment.Center,
            ) {
                Surface(
                    modifier = modifier
                        .widthIn(min = 280.dp, max = if (tablet) 460.dp else 380.dp)
                        .filewayBackMotion(backMotion, panel = true)
                        .graphicsLayer {
                            val scale = 0.94f + 0.06f * progress
                            scaleX = scale
                            scaleY = scale
                            alpha = progress.coerceIn(0f, 1f)
                        }
                        .shadow(
                            elevation = 24.dp,
                            shape = dialogShape,
                            ambientColor = Color.Black.copy(alpha = 0.24f),
                            spotColor = Color.Black.copy(alpha = 0.28f),
                        )
                        .clip(dialogShape)
                        .hazeBlur(HazeInput.Sources(hazeState), glassStyle)
                        .filewayGlassFrame(dialogShape)
                        .clickable(interactionSource = cardInteraction, indication = null) {},
                    shape = dialogShape,
                    color = Color.Transparent,
                    tonalElevation = 0.dp,
                ) {
                    Column(Modifier.padding(24.dp)) {
                        if (icon != null) {
                            Box(
                                Modifier.fillMaxWidth().padding(bottom = 16.dp),
                                contentAlignment = Alignment.Center,
                            ) {
                                CompositionLocalProvider(LocalContentColor provides resolvedIconColor) {
                                    icon()
                                }
                            }
                        }
                        if (title != null) {
                            Box(
                                Modifier
                                    .fillMaxWidth()
                                    .padding(bottom = 16.dp),
                                contentAlignment = if (icon != null) Alignment.Center else Alignment.CenterStart,
                            ) {
                                CompositionLocalProvider(LocalContentColor provides resolvedTitleColor) {
                                    ProvideTextStyle(MaterialTheme.typography.headlineSmall) {
                                        title()
                                    }
                                }
                            }
                        }
                        if (text != null) {
                            Box(
                                Modifier
                                    .weight(1f, fill = false)
                                    .padding(bottom = 24.dp),
                            ) {
                                CompositionLocalProvider(LocalContentColor provides resolvedTextColor) {
                                    ProvideTextStyle(MaterialTheme.typography.bodyMedium) {
                                        text()
                                    }
                                }
                            }
                        } else {
                            Spacer(Modifier.height(8.dp))
                        }
                        FlowRow(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            dismissButton?.invoke()
                            confirmButton()
                        }
                    }
                }
            }
        }
        return
    }

    var blurred by remember { mutableStateOf(false) }
    AlertDialog(
        onDismissRequest = onDismissRequest,
        modifier = modifier.filewayGlassFrame(dialogShape),
        dismissButton = dismissButton,
        icon = icon,
        title = title,
        text = text,
        shape = dialogShape,
        containerColor = filewayGlassColor(blurred),
        iconContentColor = resolvedIconColor,
        titleContentColor = resolvedTitleColor,
        textContentColor = resolvedTextColor,
        tonalElevation = 0.dp,
        properties = properties,
        confirmButton = {
            FilewayDialogGlass(bottomAttached = false, dimAmount = .36f) { blurred = it }
            FilewayDialogKeyboardFit()
            confirmButton()
        },
    )
}

/** Shared date picker dialog surface with calibrated backdrop dim and frosted surface. */
@Suppress("UNUSED_PARAMETER")
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun FilewayDatePickerDialog(
    onDismissRequest: () -> Unit,
    confirmButton: @Composable () -> Unit,
    modifier: Modifier = Modifier,
    dismissButton: (@Composable () -> Unit)? = null,
    shape: Shape = RoundedCornerShape(20.dp),
    colors: DatePickerColors = DatePickerDefaults.colors(),
    tonalElevation: Dp = 0.dp,
    properties: DialogProperties = DialogProperties(usePlatformDefaultWidth = false),
    content: @Composable ColumnScope.() -> Unit,
) {
    var blurred by remember { mutableStateOf(false) }
    val dialogShape = RoundedCornerShape(20.dp)
    DatePickerDialog(
        onDismissRequest = onDismissRequest,
        modifier = modifier.filewayGlassFrame(dialogShape),
        dismissButton = dismissButton,
        shape = dialogShape,
        colors = colors.copy(containerColor = filewayGlassColor(blurred)),
        tonalElevation = 0.dp,
        properties = properties,
        confirmButton = {
            FilewayDialogGlass(dimAmount = .36f) { blurred = it }
            FilewayDialogKeyboardFit()
            confirmButton()
        },
        content = content,
    )
}
