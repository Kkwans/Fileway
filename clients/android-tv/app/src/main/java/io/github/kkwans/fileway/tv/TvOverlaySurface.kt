package io.github.kkwans.fileway.tv

import android.os.Build
import android.view.WindowManager
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogWindowProvider

/**
 * Safely applies native behind-window blur for Dialog windows on Android 12+ (API 31+).
 * On Android 9–11 this is a guaranteed no-op with zero crash or performance overhead.
 */
@Composable
internal fun TvApplyDialogBlur(blurDp: Int) {
    val view = LocalView.current
    val density = LocalDensity.current
    val blurPx = with(density) { blurDp.coerceIn(0, 24).dp.roundToPx() }
    DisposableEffect(view, blurPx) {
        val window = (view.parent as? DialogWindowProvider)?.window
        if (window != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            runCatching {
                val attrs = window.attributes
                if (blurPx > 0) {
                    window.addFlags(WindowManager.LayoutParams.FLAG_BLUR_BEHIND)
                    attrs.blurBehindRadius = blurPx
                    window.attributes = attrs
                    window.setBackgroundBlurRadius(blurPx)
                } else {
                    window.clearFlags(WindowManager.LayoutParams.FLAG_BLUR_BEHIND)
                    attrs.blurBehindRadius = 0
                    window.attributes = attrs
                    window.setBackgroundBlurRadius(0)
                }
            }
        }
        onDispose {
            if (window != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && blurPx > 0) {
                runCatching {
                    window.clearFlags(WindowManager.LayoutParams.FLAG_BLUR_BEHIND)
                    val attrs = window.attributes
                    attrs.blurBehindRadius = 0
                    window.attributes = attrs
                    window.setBackgroundBlurRadius(0)
                }
            }
        }
    }
}

/**
 * Applies the unified TV overlay material surface (solid opaque, lightweight translucent,
 * frosted glass, or custom opacity + blur) with subtle specular edge lighting when translucent.
 */
internal fun Modifier.tvOverlayGlassSurface(
    baseColor: Color,
    shape: Shape,
    spec: TvOverlaySurfaceSpec,
    tintBrush: Brush? = null,
): Modifier {
    val translucent = spec.alpha < 0.94f
    val borderWidth = if (translucent) 1.dp else 0.75.dp
    return this
        .clip(shape)
        .background(baseColor.copy(alpha = spec.alpha))
        .then(if (tintBrush != null) Modifier.background(tintBrush) else Modifier)
        .then(
            if (spec.sheenAlpha > 0f) {
                Modifier.background(
                    Brush.verticalGradient(
                        0f to Color.White.copy(alpha = spec.sheenAlpha),
                        0.28f to Color.Transparent,
                    ),
                )
            } else Modifier,
        )
        .border(borderWidth, Color.White.copy(alpha = spec.borderAlpha), shape)
}
