package io.github.kkwans.nasfilebrowser.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.kkwans.nasfilebrowser.R
import io.github.kkwans.nasfilebrowser.player.ActiveVideoOutput
import io.github.kkwans.nasfilebrowser.ui.designsystem.FilewayTheme

@Composable internal fun PlayerRangeBadge(output: ActiveVideoOutput, source: String, modifier: Modifier = Modifier) {
    val hdr = output !in setOf(ActiveVideoOutput.SDR, ActiveVideoOutput.UNKNOWN)
    val text = when (output) {
        ActiveVideoOutput.DOLBY_VISION -> "DOLBY VISION"
        ActiveVideoOutput.HDR10 -> "HDR10"
        ActiveVideoOutput.HLG -> "HLG"
        ActiveVideoOutput.SDR -> "SDR"
        ActiveVideoOutput.UNKNOWN -> if (source == "未知") "待确认" else "片源 $source"
        else -> "HDR"
    }
    val shape = RoundedCornerShape(5.dp)
    Column(modifier.background(if (hdr) Color(0xE51B1813) else FilewayTheme.colors.surfaceContainerHigh, shape)
        .border(.5.dp, if (hdr) Color(0x667F6036) else FilewayTheme.colors.outlineVariant, shape)
        .padding(horizontal = 7.dp, vertical = 4.dp)
        .semantics { contentDescription = if (output == ActiveVideoOutput.UNKNOWN) "$text，实际输出待确认" else "当前输出：${output.label}" },
        horizontalAlignment = Alignment.CenterHorizontally) {
        if (hdr) Image(painterResource(R.drawable.fileway_hdr_mark), null, Modifier.size(35.dp, 15.dp))
        if (!hdr || output != ActiveVideoOutput.HDR) Text(text,
            color = if (hdr) Color(0xFFEAC38D) else FilewayTheme.colors.onSurface,
            fontFamily = FontFamily.SansSerif, fontWeight = FontWeight.SemiBold, fontSize = 10.sp,
            lineHeight = 12.sp, letterSpacing = .7.sp, maxLines = 1)
    }
}
