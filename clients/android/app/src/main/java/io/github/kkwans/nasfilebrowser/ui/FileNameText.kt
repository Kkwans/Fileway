package io.github.kkwans.nasfilebrowser.ui

import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.text
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.LineBreak
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints

@Composable internal fun FileNameText(name: String, style: TextStyle, color: Color,
    maxLines: Int, centered: Boolean, modifier: Modifier = Modifier, minLines: Int = 1) {
    val nameStyle = style.copy(lineBreak = LineBreak.Paragraph)
    val alignment = if (centered) TextAlign.Center else TextAlign.Start
    val measurer = rememberTextMeasurer()
    val density = LocalDensity.current
    BoxWithConstraints(modifier) {
        val width = with(density) { maxWidth.roundToPx() }.coerceAtLeast(1)
        if (maxLines == Int.MAX_VALUE) {
            val display = remember(name, width, nameStyle, measurer, density.density, density.fontScale) {
                val dot = name.lastIndexOf('.')
                if (dot <= 0 || name.length - dot !in 2..13) name else {
                    val layout = measurer.measure(name, style = nameStyle, constraints = Constraints(maxWidth = width))
                    if (layout.lineCount < 2) name else {
                        val before = layout.getLineStart(layout.lineCount - 2)
                        val last = layout.getLineStart(layout.lineCount - 1)
                        val split = extensionOrphanBreak(name.substring(before), last - before) { part ->
                            measurer.measure(part, style = nameStyle, softWrap = false).size.width <= width
                        }
                        if (split == null) name else name.substring(0, before + split) + "\n" + name.substring(before + split)
                    }
                }
            }
            Text(display, Modifier.fillMaxWidth().clearAndSetSemantics { text = AnnotatedString(name) },
                style = nameStyle, color = color, minLines = minLines, softWrap = true,
                overflow = TextOverflow.Clip, textAlign = alignment)
            return@BoxWithConstraints
        }
        val measured = measurer.measure(name, style = nameStyle, constraints = Constraints(maxWidth = width),
            maxLines = maxLines, overflow = TextOverflow.Ellipsis)
        val split = if (maxLines == 2 && measured.lineCount == 2 && !measured.isLineEllipsized(1)) {
            extensionOrphanBreak(name, measured.getLineStart(1)) { part ->
                measurer.measure(part, style = nameStyle, softWrap = false).size.width <= width
            }
        } else null
        if (split == null) Text(name, Modifier.fillMaxWidth(), style = nameStyle, color = color,
            maxLines = maxLines, minLines = minLines, overflow = TextOverflow.Ellipsis, textAlign = alignment)
        else Column(Modifier.fillMaxWidth().clearAndSetSemantics { text = AnnotatedString(name) }) {
            Text(name.substring(0, split), Modifier.fillMaxWidth(), style = nameStyle, color = color,
                maxLines = 1, overflow = TextOverflow.Ellipsis, textAlign = alignment)
            Text(name.substring(split), Modifier.fillMaxWidth(), style = nameStyle, color = color,
                maxLines = 1, overflow = TextOverflow.Ellipsis, textAlign = alignment)
        }
    }
}

/** A file name is not a prose paragraph: fill the available line before wrapping.
 * Accessibility retains the original name without invisible display break hints. */
@Composable internal fun PlayerFileName(name: String, style: TextStyle, color: Color,
    modifier: Modifier = Modifier, maxLines: Int = 2) {
    val display = remember(name) { fileNameBreakHints(name) }
    Text(display, modifier.fillMaxWidth().clearAndSetSemantics { text = AnnotatedString(name) },
        style = style.copy(lineBreak = LineBreak.Simple), color = color,
        maxLines = maxLines, overflow = TextOverflow.Ellipsis)
}
