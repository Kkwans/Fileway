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
    filewayTextStyle(size, height, if (weight >= FontWeight.Medium) FontWeight.Medium else FontWeight.Normal)
        .copy(fontFamily = TvUiFont, fontSynthesis = FontSynthesis.None, fontFeatureSettings = "tnum")

internal fun tvTextStyle(size: Float, height: Float, weight: FontWeight = FontWeight.Normal) =
    tvTextStyle(size.toInt(), height.toInt(), weight).copy(fontSize = size.sp, lineHeight = height.sp)
