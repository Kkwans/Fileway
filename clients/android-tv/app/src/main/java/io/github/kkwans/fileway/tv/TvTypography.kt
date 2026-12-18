package io.github.kkwans.fileway.tv

import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontSynthesis
import androidx.compose.ui.unit.sp
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import io.github.kkwans.nasfilebrowser.ui.designsystem.filewayTextStyle

/** Fixed-weight UI outlines avoid vendor/theme substitutions and variable-axis defaults. */
private val TvUiFont = FontFamily(
    Font(R.font.fileway_ui_regular,weight=FontWeight.Normal),
    Font(R.font.fileway_ui_medium,weight=FontWeight.Medium),
)
internal fun tvTextStyle(size: Int, height: Int, weight: FontWeight = FontWeight.Normal) =
    tvTextStyle(size.toFloat(), height.toFloat(), weight)

internal fun tvTextStyle(size: Float, height: Float, weight: FontWeight = FontWeight.Normal): androidx.compose.ui.text.TextStyle {
    // Keep small strokes legible on a projected image. For captions use the
    // real Medium face, without changing the user's chosen system font scale.
    val opticalSize = when {
        size < 14f -> 14f
        size < 16f -> size + .5f
        else -> size
    }
    val face = if (weight >= FontWeight.Medium || size <= 16f) FontWeight.Medium else FontWeight.Normal
    return filewayTextStyle(opticalSize.toInt(), height.toInt(), face).copy(
        fontFamily = TvUiFont, fontSynthesis = FontSynthesis.None, fontFeatureSettings = "tnum",
        fontSize = opticalSize.sp, lineHeight = maxOf(height, opticalSize * 1.25f).sp,
    )
}
