package io.github.kkwans.fileway.tv

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle

internal sealed interface TvMarkdownBlock {
    data class Heading(val level: Int, val text: String) : TvMarkdownBlock
    data class Bullet(val marker: String, val text: String) : TvMarkdownBlock
    data class Paragraph(val text: String) : TvMarkdownBlock
    data object Divider : TvMarkdownBlock
}

private val mdHeading = Regex("""^(#{1,6})\s+(.+?)\s*#*\s*$""")
private val mdUnordered = Regex("""^[-*+]\s+(.+)$""")
private val mdOrdered = Regex("""^(\d+\.)\s+(.+)$""")
private val mdDivider = Regex("""^[-*_]{3,}$""")
private val mdInline = Regex("""\*\*(.+?)\*\*|__(.+?)__|`([^`]+)`|\[([^\]]+)]\([^)]+\)""")

internal fun parseTvMarkdown(raw: String): List<TvMarkdownBlock> {
    val blocks = mutableListOf<TvMarkdownBlock>()
    val paragraph = mutableListOf<String>()
    fun flushParagraph() {
        if (paragraph.isNotEmpty()) {
            blocks += TvMarkdownBlock.Paragraph(paragraph.joinToString(" "))
            paragraph.clear()
        }
    }
    for (original in raw.replace("\r\n", "\n").replace('\r', '\n').lineSequence()) {
        val line = original.trim()
        if (line.isEmpty()) {
            flushParagraph()
            continue
        }
        val heading = mdHeading.matchEntire(line)
        if (heading != null) {
            flushParagraph()
            blocks += TvMarkdownBlock.Heading(heading.groupValues[1].length, heading.groupValues[2].trim())
            continue
        }
        if (mdDivider.matches(line)) {
            flushParagraph()
            blocks += TvMarkdownBlock.Divider
            continue
        }
        val unordered = mdUnordered.matchEntire(line)
        if (unordered != null) {
            flushParagraph()
            blocks += TvMarkdownBlock.Bullet("•", unordered.groupValues[1].trim())
            continue
        }
        val ordered = mdOrdered.matchEntire(line)
        if (ordered != null) {
            flushParagraph()
            blocks += TvMarkdownBlock.Bullet(ordered.groupValues[1], ordered.groupValues[2].trim())
            continue
        }
        paragraph += line
    }
    flushParagraph()
    return blocks
}

internal fun tvMarkdownPlainText(text: String): String =
    mdInline.replace(text) { match ->
        match.groupValues[1].ifEmpty {
            match.groupValues[2].ifEmpty {
                match.groupValues[3].ifEmpty { match.groupValues[4] }
            }
        }
    }

internal fun tvMarkdownInline(text: String, codeBg: Color, accent: Color): AnnotatedString = buildAnnotatedString {
    var cursor = 0
    for (match in mdInline.findAll(text)) {
        if (match.range.first > cursor) append(text.substring(cursor, match.range.first))
        when {
            match.groupValues[1].isNotEmpty() -> withStyle(SpanStyle(fontWeight = FontWeight.SemiBold)) {
                append(match.groupValues[1])
            }
            match.groupValues[2].isNotEmpty() -> withStyle(SpanStyle(fontWeight = FontWeight.SemiBold)) {
                append(match.groupValues[2])
            }
            match.groupValues[3].isNotEmpty() -> withStyle(
                SpanStyle(fontFamily = FontFamily.Monospace, background = codeBg, color = accent),
            ) { append(match.groupValues[3]) }
            match.groupValues[4].isNotEmpty() -> withStyle(SpanStyle(color = accent, fontWeight = FontWeight.Medium)) {
                append(match.groupValues[4])
            }
        }
        cursor = match.range.last + 1
    }
    if (cursor < text.length) append(text.substring(cursor))
}
