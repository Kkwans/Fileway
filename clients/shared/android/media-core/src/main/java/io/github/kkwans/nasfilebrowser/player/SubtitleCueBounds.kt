package io.github.kkwans.nasfilebrowser.player

import android.graphics.Rect
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import androidx.media3.common.text.Cue
import androidx.media3.ui.SubtitleView
import io.github.kkwans.nasfilebrowser.data.SubtitleFontCatalog
import kotlin.math.roundToInt

private val bitmapBounds = java.util.WeakHashMap<android.graphics.Bitmap, Rect>()
/** Scan only edge rows, once for each decoded subtitle bitmap; never captures video. */
internal fun subtitleBitmapVisibleRect(bitmap: android.graphics.Bitmap): Rect = bitmapBounds.getOrPut(bitmap) {
    try {
        val row = IntArray(bitmap.width)
        fun visible(y: Int): Boolean { bitmap.getPixels(row, 0, bitmap.width, 0, y, bitmap.width, 1); return row.any { it ushr 24 != 0 } }
        var top = 0; var bottom = bitmap.height
        while (top < bottom && !visible(top)) top++
        while (bottom > top && !visible(bottom - 1)) bottom--
        Rect(0, top, bitmap.width, bottom)
    } catch (_: Exception) { Rect(0, 0, bitmap.width, bitmap.height) }
}

/** Same fractional anchors and text size as our SubtitleView; no video capture. */
@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
internal fun subtitleCueBounds(
    cues: List<Cue>, view: SubtitleView, textSize: Float, fontKey: String,
    measureCenteredText: Boolean = false,
): Rect? {
    if (view.width <= 0 || view.height <= 0 || textSize <= 0) return null
    val width = view.width - view.paddingLeft - view.paddingRight
    val height = view.height - view.paddingTop - view.paddingBottom
    val paint = TextPaint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
        this.textSize = textSize
        typeface = SubtitleFontCatalog.state.value.resolve(fontKey).typeface
    }
    var result: Rect? = null
    fun add(next: Rect) { if (!next.isEmpty) { if (result == null) result = next else result!!.union(next) } }
    cues.forEach { cue ->
        if (cue.bitmap != null) {
            val bitmap = cue.bitmap!!
            val w = (width * cue.size).roundToInt()
            val h = if (cue.bitmapHeight != Cue.DIMEN_UNSET) (height * cue.bitmapHeight).roundToInt()
                else (w.toFloat() * bitmap.height / bitmap.width).roundToInt()
            val anchor = (height * cue.line).roundToInt() + view.paddingTop
            val y = anchor - when (cue.lineAnchor) { Cue.ANCHOR_TYPE_END -> h; Cue.ANCHOR_TYPE_MIDDLE -> h / 2; else -> 0 }
            val ink = subtitleBitmapVisibleRect(bitmap)
            add(Rect(0, y + (h.toFloat() * ink.top / bitmap.height).roundToInt(), width,
                y + (h.toFloat() * ink.bottom / bitmap.height).roundToInt()))
        } else cue.text?.takeIf { it.isNotEmpty() }?.let { text ->
            val padding = (textSize * .125f + .5f).toInt()
            val available = ((if (cue.size == Cue.DIMEN_UNSET) 1f else cue.size) * width).roundToInt() - 2 * padding
            val layout = StaticLayout.Builder.obtain(text, 0, text.length, paint, available.coerceAtLeast(1))
                .setAlignment(Layout.Alignment.ALIGN_CENTER).setIncludePad(true).build()
            val top = ((height * cue.line).roundToInt() + view.paddingTop - layout.height)
                .coerceIn(view.paddingTop, (view.paddingTop + height - layout.height).coerceAtLeast(view.paddingTop))
            val plain = text.toString()
            val glyph = Rect()
            for (line in 0 until layout.lineCount) {
                val start = layout.getLineStart(line); val end = layout.getLineEnd(line)
                paint.getTextBounds(plain, start, end, glyph)
                val baseline = top + layout.getLineBaseline(line)
                // Only narrow a default centered text line. Keep authored layout,
                // outline padding and multi-line spans clear of the popup.
                val inset = if (measureCenteredText) ((width - maxOf(layout.getLineWidth(line),
                    glyph.width().toFloat())) * .5f - padding * 2).toInt().coerceAtLeast(0) else 0
                add(Rect(view.paddingLeft + inset, baseline + glyph.top - 1,
                    view.paddingLeft + width - inset, baseline + glyph.bottom + 1))
            }
        }
    }
    return result
}
