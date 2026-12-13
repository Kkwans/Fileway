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
@Composable internal fun rememberFilewayWindowBlur(window: Window?, blurRadius: Dp = 24.dp, bottomAttached: Boolean = false): Boolean {
    val manager = remember(window) { window?.context?.getSystemService(WindowManager::class.java) }
    var enabled by remember(window) {
        mutableStateOf(Build.VERSION.SDK_INT >= 31 && manager?.isCrossWindowBlurEnabled == true)
    }
    val radius = with(LocalDensity.current) { blurRadius.roundToPx().coerceAtMost(120) }
    val corner = with(LocalDensity.current) { (if (bottomAttached) 12.dp else 16.dp).toPx() }
    val background = remember(window, corner, bottomAttached) {
        filewayWindowGlassBackground(corner, bottomAttached)
    }
    SideEffect {
        window?.let {
            it.clearFlags(WindowManager.LayoutParams.FLAG_BLUR_BEHIND or WindowManager.LayoutParams.FLAG_DIM_BEHIND)
            it.setDimAmount(0f)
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
@Composable internal fun FilewayDialogGlass(bottomAttached: Boolean = false, onBlurEnabled: (Boolean) -> Unit) {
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
    val enabled = rememberFilewayWindowBlur(window, if (tablet) 52.dp else if (light) 32.dp else 24.dp, bottomAttached)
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
    val surface = FilewayTheme.colors.surface
    if (androidx.compose.ui.platform.LocalConfiguration.current.smallestScreenWidthDp >= 600) {
        val tint = androidx.compose.material3.MaterialTheme.colorScheme.surface
        return tint.copy(alpha = if (!blurred) .99f else if (tint.luminance() > .5f) .91f else .87f)
    }
    return if (surface.luminance() > .5f) {
        surface.copy(alpha = if (blurred) .76f else .94f)
    } else {
        surface.copy(alpha = if (blurred) .64f else .92f)
    }
}
