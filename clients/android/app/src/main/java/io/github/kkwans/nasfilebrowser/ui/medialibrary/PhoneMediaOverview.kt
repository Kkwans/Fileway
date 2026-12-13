package io.github.kkwans.nasfilebrowser.ui.medialibrary

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Constraints

/** Reserve the suffix inside the last text line, not a second action row. */
@Composable internal fun PhoneMediaOverview(text: String, expanded: Boolean, toggle: () -> Unit, modifier: Modifier = Modifier) {
    val measurer = rememberTextMeasurer()
    val style = PhoneDetailType.body
    val secondary = MaterialTheme.colorScheme.onSurfaceVariant
    val density = LocalDensity.current
    BoxWithConstraints(modifier.fillMaxWidth()) {
        val pixels = with(density) { maxWidth.roundToPx().coerceAtLeast(1) }
        val cut = remember(text, pixels, style, measurer) {
            fun fits(value: String) = !measurer.measure(AnnotatedString(value), style,
                maxLines = 2, constraints = Constraints(maxWidth = pixels)).hasVisualOverflow
            if (fits(text)) text.length else {
                var low = 0; var high = text.length; var best = 0
                while (low <= high) {
                    val middle = (low + high) / 2
                    val end = if (middle in 1 until text.length && text[middle - 1].isHighSurrogate() && text[middle].isLowSurrogate()) middle - 1 else middle
                    if (fits(text.take(end).trimEnd() + "… 更多")) { best = end; low = middle + 1 } else high = middle - 1
                }
                best
            }
        }
        val overflowing = cut < text.length
        val value = buildAnnotatedString {
            append(if (expanded || !overflowing) text else text.take(cut).trimEnd())
            if (overflowing) {
                append(if (expanded) "  " else "… ")
                withStyle(SpanStyle(color = secondary)) { append(if (expanded) "收起" else "更多") }
            }
        }
        Text(value, style = style, color = MaterialTheme.colorScheme.onBackground, modifier = Modifier.fillMaxWidth().then(
            if (overflowing) Modifier.clickable(role = Role.Button, onClickLabel = if (expanded) "收起简介" else "展开简介", onClick = toggle) else Modifier))
    }
}
