package io.github.kkwans.fileway.tv

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.tv.material3.Text
import io.github.kkwans.nasfilebrowser.player.SubtitleReadProgress
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.sample

/** Percent belongs to the read phase. An index has no byte-based completion signal. */
internal fun SubtitleReadProgress.readPercent(): Int? {
    val length = total?.takeIf { it > 0 } ?: return null
    return if (bytes in 0L until length) (bytes.toDouble() / length * 100).toInt().coerceIn(0, 99) else null
}

@OptIn(FlowPreview::class)
@Composable internal fun TvSubtitleStatus(
    detail: String?, source: StateFlow<SubtitleReadProgress>?, modifier: Modifier = Modifier, compact: Boolean = false,
) {
    // Observe only the small feedback surface, sampling large files at most six times per second.
    val initialProgress = remember(source) { source?.value }
    val progress = if (source != null && initialProgress != null) remember(source) { source.sample(180L) }
        .collectAsStateWithLifecycle(initialValue = initialProgress).value else null
    val percent = progress?.readPercent()
    val stage = when {
        progress == null || (progress.total == null && progress.bytes == 0L) -> "正在加载字幕"
        else -> progress.phase
    }
    val note = detail?.takeUnless { it.isBlank() || it == stage || it == "正在加载字幕" }
    val counter = remember(progress, note) {
        val read = progress?.bytes ?: 0L
        val size = progress?.total
        when {
            note != null -> note
            size != null && size > 0 && read < size -> tvSize(read) + " / " + tvSize(size)
            read > 0 && size == null -> "已读取 " + tvSize(read)
            else -> null
        }
    }
    val frame = if (compact) modifier.fillMaxWidth() else modifier.widthIn(max = 340.dp)
        .background(TvPlayerDesign.feedback, TvShape).border(.75.dp, Color.White.copy(alpha = .14f), TvShape)
        .padding(horizontal = 18.dp, vertical = 12.dp)
    Row(frame, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        TvWaitArc(Modifier.size(if (compact) 16.dp else 20.dp))
        Column(Modifier.weight(1f, fill = false), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(stage, style = tvTextStyle(if (compact) 15 else 17, 23, FontWeight.Medium),
                color = TvPlayerDesign.text, maxLines = 2, overflow = TextOverflow.Ellipsis)
            if (counter != null) Text(counter, Modifier.then(if (compact) Modifier else Modifier.widthIn(min = 160.dp)),
                style = tvTextStyle(14, 20), color = TvPlayerDesign.secondary, maxLines = 2,
                overflow = TextOverflow.Ellipsis)
        }
        if (percent != null) Text("$percent%", Modifier.width(46.dp),
            style = tvTextStyle(16, 22, FontWeight.Medium), textAlign = TextAlign.End,
            color = TvPlayerDesign.accent, maxLines = 1)
    }
}
