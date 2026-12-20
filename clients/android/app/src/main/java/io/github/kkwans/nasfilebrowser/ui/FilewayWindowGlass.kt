package io.github.kkwans.nasfilebrowser.ui

import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.view.Window
import android.view.WindowManager
import androidx.compose.runtime.*
import androidx.compose.ui.graphics.Color as ComposeColor
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.window.DialogWindowProvider
import io.github.kkwans.nasfilebrowser.ui.designsystem.FilewayTheme
import java.util.function.Consumer

/** Uniform native corners must report ROUND_RECT, not a per-corner path outline.
 * DecorView reads that radius for its separate compositor blur drawable. */
internal fun filewayWindowGlassBackground(corner: Float, bottomAttached: Boolean): GradientDrawable =
    GradientDrawable().apply {
        setColor(Color.TRANSPARENT)
        if (bottomAttached) cornerRadii = floatArrayOf(corner, corner, corner, corner, 0f, 0f, 0f, 0f)
        else cornerRadius = corner
    }

/** Native compositor backdrop blur, restricted to the actual floating window.
 * Callers must size their Window to the surface, never use a fullscreen shell.
 * Includes SurfaceView; no frame capture or rendering-surface replacement.
 * https://source.android.com/docs/core/display/window-blurs
 */
@Composable internal fun rememberFilewayWindowBlur(
    window: Window?,
    blurRadius: Dp = 24.dp,
    bottomAttached: Boolean = false,
    dimAmount: Float = .36f,
    cornerRadius: Dp = if (bottomAttached) 16.dp else 20.dp,
): Boolean {
    val manager = remember(window) { window?.context?.getSystemService(WindowManager::class.java) }
    var enabled by remember(window) {
        mutableStateOf(Build.VERSION.SDK_INT >= 31 && manager?.isCrossWindowBlurEnabled == true)
    }
    val radius = with(LocalDensity.current) { blurRadius.roundToPx().coerceAtMost(120) }
    val corner = with(LocalDensity.current) { cornerRadius.toPx() }
    val background = remember(window, corner, bottomAttached) {
        filewayWindowGlassBackground(corner, bottomAttached)
    }
    SideEffect {
        window?.let {
            it.clearFlags(WindowManager.LayoutParams.FLAG_BLUR_BEHIND)
            if (dimAmount > 0f) {
                it.addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
                it.setDimAmount(dimAmount)
            } else {
                it.clearFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
                it.setDimAmount(0f)
            }
        }
    }
    DisposableEffect(window, manager, radius, background) {
        if (window == null || manager == null || Build.VERSION.SDK_INT < 31) {
            onDispose { }
        } else {
            val oldBackground = window.decorView.background
            window.setBackgroundDrawable(background)
            window.decorView.clipToOutline = true
            if (manager.isCrossWindowBlurEnabled) {
                enabled = true
                window.setBackgroundBlurRadius(radius)
            }
            var attached = true
            val listener = Consumer<Boolean> { available ->
                if (!attached) return@Consumer
                enabled = available
                window.setBackgroundBlurRadius(if (available) radius else 0)
            }
            manager.addCrossWindowBlurEnabledListener(window.context.mainExecutor, listener)
            onDispose {
                attached = false
                manager.removeCrossWindowBlurEnabledListener(listener)
                window.setBackgroundBlurRadius(0)
                window.setBackgroundDrawable(oldBackground)
            }
        }
    }
    return enabled
}

/** Compose once inside a Dialog, including inside Material's button slot. */
@Composable internal fun FilewayDialogGlass(
    bottomAttached: Boolean = false,
    dimAmount: Float = .36f,
    onBlurEnabled: (Boolean) -> Unit,
) {
    val view = LocalView.current
    val light = FilewayTheme.colors.surface.luminance() > .5f
    val window = (view.parent as? DialogWindowProvider)?.window
    val hostWindow = remember(view) {
        var context = view.context
        while (context is android.content.ContextWrapper && context !is android.app.Activity) {
            val base = context.baseContext
            if (base === context) break
            context = base
        }
        (context as? android.app.Activity)?.window
    }
    val tablet = androidx.compose.ui.platform.LocalConfiguration.current.smallestScreenWidthDp >= 600
    val enabled = rememberFilewayWindowBlur(
        window = window,
        blurRadius = if (tablet) 52.dp else if (light) 32.dp else 24.dp,
        bottomAttached = bottomAttached,
        dimAmount = dimAmount,
    )
    DisposableEffect(window, light, bottomAttached, hostWindow) {
        window?.let {
            @Suppress("DEPRECATION")
            it.navigationBarColor = Color.TRANSPARENT
            @Suppress("DEPRECATION")
            it.statusBarColor = Color.TRANSPARENT
            it.isNavigationBarContrastEnforced = false
            val bars = androidx.core.view.WindowCompat.getInsetsController(it, view)
            val hostBars = hostWindow?.let { host -> androidx.core.view.WindowCompat.getInsetsController(host, host.decorView) }
            // A floating light menu over a dark image does not paint either
            // system edge. Only attached sheets own the navigation background.
            bars.isAppearanceLightStatusBars = hostBars?.isAppearanceLightStatusBars ?: light
            bars.isAppearanceLightNavigationBars = if (bottomAttached) light else hostBars?.isAppearanceLightNavigationBars ?: light
        }
        onDispose { /* This separate dialog window is destroyed on close. */ }
    }
    val notify by rememberUpdatedState(onBlurEnabled)
    SideEffect { notify(enabled) }
}

@Composable internal fun filewayGlassColor(blurred: Boolean): ComposeColor {
    val light = FilewayTheme.colors.surface.luminance() > .5f
    val tablet = io.github.kkwans.nasfilebrowser.ui.adaptive.LocalFilewayWindowLayout.current.useLargeDialogs
    val base = filewayGlassBase(light, if (light) ComposeColor(0xFFFAFCFF) else ComposeColor(0xFF161A22))
    val alpha = when {
        !blurred -> 1f
        tablet -> if (light) .93f else .90f
        else -> if (light) .89f else .86f
    }
    return base.copy(alpha = alpha)
}
