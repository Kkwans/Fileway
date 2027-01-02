package io.github.kkwans.fileway.tv

import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.*
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.input.key.*
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.tv.material3.Icon
import androidx.tv.material3.Text
import io.github.kkwans.fileway.design.R as Art
import kotlinx.coroutines.delay

internal class TvRibbonBridge(
    val up: FocusRequester = FocusRequester.Default,
    val enterRevision: Long = 0L,
    val bodyActive: Boolean = true,
    val requestTop: () -> Unit = {},
    val requestTopAt: (Float) -> Unit = { requestTop() },
    val showLibrary: () -> Unit = {},
    private val onHide: () -> Unit = {},
    private val onShow: () -> Unit = {},
    val longPressMillis: () -> Int = { 1_000 },
) {
    @Composable
    fun Hide() {
        DisposableEffect(onHide, onShow) {
            onHide()
            onDispose(onShow)
        }
    }
}

internal val LocalTvRibbon = compositionLocalOf { TvRibbonBridge() }

@Composable
internal fun TvRibbon(
    shell: TvShellState,
    targets: Map<TvDestination, FocusRequester>,
    select: (TvDestination) -> Unit,
) {
    val layout = LocalTvLayout.current
    val dark = LocalTvRibbonDark.current
    val motion = LocalTvMotion.current
    val location = shell.selected ?: TvDestination.FILES
    val primary = TvDestination.entries.take(5)
    val tools = TvDestination.entries.drop(5)
    LaunchedEffect(shell.topRevision) {
        if (shell.ribbonFocused) {
            val target = shell.topTarget ?: location
            shell.topTarget = null
            targets.getValue(target).requestFocus()
        }
    }
    BoxWithConstraints(Modifier.fillMaxWidth().padding(horizontal = layout.horizontal)
        .padding(top = layout.vertical).height(43.dp)) {
        val tabWidth = ((maxWidth - 282.dp) / 5).coerceIn(46.dp, 63.dp)
        val palette = LocalTvPalette.current
        val surfaces = LocalTvSurfaces.current
        val tint = if (dark) Color.White else TvRibbonColors.lightText
        val pill = if (dark) Brush.linearGradient(listOf(surfaces.raised.copy(alpha = .72f), palette.canvas.copy(alpha = .74f)))
            else Brush.linearGradient(listOf(Color(0xDDFFFFFF), Color(0xBBDCEBE8)))
        val narrow = maxWidth < tabWidth * 5 + 265.dp
        if (!narrow) {
            Row(Modifier.align(Alignment.CenterStart), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Box(Modifier.size(25.5.dp), contentAlignment = Alignment.Center) {
                    Image(painterResource(Art.drawable.fileway_ic_launcher_foreground), null,
                        Modifier.requiredSize(25.5.dp * (108f / 56f)))
                }
                Text("栖卷", color = palette.text, style = tvTextStyle(21.5f, 29f, FontWeight.Medium), maxLines = 1)
            }
        }
        Box(Modifier.align(if (narrow) Alignment.CenterStart else Alignment.Center)
            .requiredHeight(44.5.dp).background(pill, CircleShape)
            .border(.75.dp, tint.copy(alpha = .18f), CircleShape).padding(horizontal = 3.dp),
            contentAlignment = Alignment.CenterStart) {
            val offset by animateDpAsState(tabWidth * primary.indexOf(location).coerceAtLeast(0),
                tween(motion.duration(180), easing = TvRibbonEasing), label = "selected-tab")
            if (shell.selected != null && location in primary) {
                Box(Modifier.offset(x = offset).size(tabWidth, 38.5.dp)
                    .background(tint.copy(alpha = .16f), CircleShape))
            }
            Row {
                primary.forEach { destination ->
                    RibbonItem(destination, shell, targets, select, Modifier.size(tabWidth, 38.5.dp))
                }
            }
        }
        Row(Modifier.align(Alignment.CenterEnd), horizontalArrangement = Arrangement.spacedBy(6.5.dp)) {
            tools.forEach { destination ->
                RibbonItem(destination, shell, targets, select, Modifier.size(38.5.dp))
            }
        }
    }
}

@Composable
private fun RibbonItem(
    destination: TvDestination,
    shell: TvShellState,
    targets: Map<TvDestination, FocusRequester>,
    select: (TvDestination) -> Unit,
    modifier: Modifier,
) {
    val dark = LocalTvRibbonDark.current
    val palette = LocalTvPalette.current
    val icon = when (destination) {
        TvDestination.SEARCH -> Art.drawable.fileway_ic_search
        TvDestination.HISTORY -> Art.drawable.fileway_ic_history
        TvDestination.SETTINGS -> Art.drawable.fileway_ic_settings
        else -> null
    }
    val interaction = remember { MutableInteractionSource() }
    var focused by remember { mutableStateOf(false) }
    val hovered by interaction.collectIsHoveredAsState()
    val pressed by interaction.collectIsPressedAsState()
    val current = destination == shell.selected
    val bright = focused && shell.ribbonFocused || pressed
    val active = icon != null && current
    val tint = if (dark) Color.White else TvRibbonColors.lightText
    val background = when {
        bright -> palette.play
        hovered -> tint.copy(alpha = .23f)
        active -> tint.copy(alpha = .14f)
        else -> Color.Transparent
    }
    val foreground = when {
        bright -> palette.onPlay
        active -> palette.accent
        else -> palette.text
    }
    val index = destination.ordinal
    val input = LocalInputModeManager.current
    Box(modifier.focusRequester(targets.getValue(destination))
        .onFocusChanged {
            focused = it.isFocused
            if (focused) shell.onRibbonFocus(destination)
        }
        .focusProperties {
            val all = TvDestination.entries
            left = targets.getValue(all[(index - 1 + all.size) % all.size])
            right = targets.getValue(all[(index + 1) % all.size])
            up = FocusRequester.Cancel
        }
        .onPreviewKeyEvent { event ->
            when (event.key) {
                Key.DirectionDown -> {
                    if (event.type == KeyEventType.KeyDown && event.nativeKeyEvent.repeatCount == 0) shell.enterBody()
                    true
                }
                Key.DirectionLeft, Key.DirectionRight -> {
                    if (event.type == KeyEventType.KeyDown) {
                        shell.onRibbonFocus(destination, manual = true)
                        val next = index + if (event.key == Key.DirectionLeft) -1 else 1
                        TvDestination.entries.getOrNull(next)?.let { targets.getValue(it).requestFocus() }
                    }
                    true
                }
                Key.DirectionUp -> true
                else -> false
            }
        }
        .background(background, CircleShape).semantics { selected = current }
        .clickable(interactionSource = interaction, indication = null, role = Role.Tab) {
            // Android 9 otherwise consumes the first D-pad event after a tap to
            // leave touch mode and picks the first tab, not the one just selected.
            if (input.inputMode == InputMode.Touch) input.requestInputMode(InputMode.Keyboard)
            select(destination)
        },
        contentAlignment = Alignment.Center) {
        if (icon == null) {
            Text(destination.title, Modifier.offset(y = (-.75).dp), color = foreground,
                style = tvTextStyle(17.5f, 24f, FontWeight.Medium), maxLines = 1)
        } else {
            Icon(painterResource(icon), destination.title, tint = foreground, modifier = Modifier.size(21.dp))
            var hint by remember { mutableStateOf(false) }
            val show = hovered || bright
            LaunchedEffect(show) {
                hint = false
                if (show) { delay(280); hint = true }
            }
            if (hint && show) {
                // Fit the label inside the 24 dp gutter above the page's first row.
                Text(destination.title, style = tvTextStyle(13f, 17f, FontWeight.Medium), maxLines = 1,
                    color = palette.text, modifier = Modifier.offset(y = 29.5.dp)
                        .wrapContentWidth(if (destination == TvDestination.SETTINGS) Alignment.End
                            else Alignment.CenterHorizontally, unbounded = true)
                        .background(palette.surface, CircleShape).padding(horizontal = 8.dp, vertical = 2.5.dp))
            }
        }
    }
}
