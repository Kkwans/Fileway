package io.github.kkwans.nasfilebrowser.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.text
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp

private const val number = """(?:[0-9]{1,3}|[零〇一二三四五六七八九]|[二三四五六七八九]?十[一二三四五六七八九]?)"""
private val episodeMarker = Regex(
    """(?:第\s*($number)\s*季[\s._·-]*)?第\s*($number)\s*[集話话]""" +
        """|(?<![a-z0-9])S([0-9]{1,3})[ ._-]*E([0-9]{1,3})(?![a-z0-9])""" +
        """|(?<![a-z0-9])(?:Season[ ._-]+([0-9]{1,3})[ ._-]+)?Episode[ ._-]+([0-9]{1,3})(?![a-z0-9])""",
    RegexOption.IGNORE_CASE,
)
private val rangeTail = Regex("""^\s*(?:[-–~至到]\s*(?:[Ee]|第)?\s*(?:[0-9]{1,3}(?![0-9])|[一二三四五六七八九十])|[Ee][0-9])""")

private fun String.episodeDigits(): String {
    if (first().isDigit()) return this
    fun digit(value: String, default: Int) = if (value.isEmpty()) default else "零一二三四五六七八九".indexOf(value.single())
    if (this == "〇") return "0"
    if ('十' !in this) return digit(this, 0).toString()
    return (digit(substringBefore('十'), 1) * 10 + digit(substringAfter('十'), 0)).toString()
}

internal data class TvEpisodeTitle(val title: String, val marker: String, val compact: String, val episode: String) {
    fun markerFor(width: Int, gap: Int, pixels: (String) -> Int): String = when {
        pixels(title) + gap + pixels(marker) <= width -> marker
        pixels(compact) <= width -> compact
        else -> episode
    }
}

internal fun tvEpisodeTitle(name: String): TvEpisodeTitle? {
    val match = episodeMarker.findAll(name).singleOrNull() ?: return null
    val tail = name.substring(match.range.last + 1)
    if (rangeTail.containsMatchIn(tail)) return null
    val groups = match.groupValues
    val season = listOf(groups[1], groups[3], groups[5]).firstOrNull { it.isNotEmpty() }
    val episode = listOf(groups[2], groups[4], groups[6]).first { it.isNotEmpty() }
    val short = "E" + episode.episodeDigits()
    val prefix = name.substring(0, match.range.first).trimEnd(' ', '.', '_', '-', '·', '[', '(')
    val title = prefix.ifBlank { tail.trimStart(' ', '.', '_', '-', '·', ']', ')') }
    return TvEpisodeTitle(title, match.value, season?.let { "S" + it.episodeDigits() + short } ?: short, short)
}

@Composable
internal fun TvRemoteNowPlayingTitle(name: String, style: TextStyle, maxLines: Int = 1) {
    val parts = remember(name) { tvEpisodeTitle(name) }
    if (parts == null) {
        Text(name, style = style, maxLines = maxLines, overflow = TextOverflow.Ellipsis)
        return
    }
    val measurer = rememberTextMeasurer()
    BoxWithConstraints(Modifier.fillMaxWidth().clearAndSetSemantics { text = AnnotatedString(name) }) {
        val width = constraints.maxWidth
        val gap = with(LocalDensity.current) { 6.dp.roundToPx() }
        val marker = remember(name, width, style, maxLines, measurer, gap) {
            val original = measurer.measure(name, style = style, maxLines = maxLines, constraints = Constraints(maxWidth = width))
            if (!original.didOverflowWidth && !original.didOverflowHeight) null
            else parts.markerFor(width, gap) {
                measurer.measure(it, style = style, softWrap = false).size.width
            }
        }
        if (marker == null) {
            Text(name, style = style, maxLines = maxLines, overflow = TextOverflow.Ellipsis)
        } else {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                if (parts.title.isNotBlank()) Text(parts.title, Modifier.weight(1f, fill = false),
                    style = style, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(marker, style = style, maxLines = 1, softWrap = false)
            }
        }
    }
}
