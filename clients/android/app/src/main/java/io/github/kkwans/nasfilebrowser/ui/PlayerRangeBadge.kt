package io.github.kkwans.nasfilebrowser.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.kkwans.nasfilebrowser.R
import io.github.kkwans.nasfilebrowser.player.ActiveVideoOutput

/** Proportional format badge aligned to the optical height of player transport icons (~20dp). */
@Composable internal fun PlayerRangeBadge(output: ActiveVideoOutput, modifier: Modifier = Modifier) {
    if (output == ActiveVideoOutput.UNKNOWN || output == ActiveVideoOutput.SDR) return
    val onLight = LocalContentColor.current.luminance() < .2f
    val goldInk = if (onLight) Color(0xFF97672E) else Color(0xFFF4C993)
    if (output == ActiveVideoOutput.DOLBY_VISION) {
        Image(
            painter = painterResource(R.drawable.fileway_dolby_vision_mark),
            contentDescription = "当前输出：${output.label}",
            contentScale = ContentScale.Fit,
            modifier = modifier
                .height(19.dp)
                .aspectRatio(1051f / 393f),
            colorFilter = if (onLight) ColorFilter.tint(goldInk) else null,
        )
    } else {
        val tag = when (output) {
            ActiveVideoOutput.HDR10 -> "HDR10"
            ActiveVideoOutput.HLG -> "HLG"
            else -> "HDR"
        }
        Surface(
            modifier = modifier
                .height(20.dp)
                .semantics { contentDescription = "当前输出：${output.label}" },
            shape = RoundedCornerShape(5.dp),
            color = goldInk.copy(alpha = if (onLight) 0.10f else 0.14f),
            border = BorderStroke(0.9.dp, goldInk.copy(alpha = if (onLight) 0.55f else 0.65f)),
        ) {
            Box(
                modifier = Modifier.padding(horizontal = 6.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = tag,
                    color = goldInk,
                    fontSize = 11.sp,
                    lineHeight = 12.sp,
                    fontWeight = FontWeight.Bold,
                    letterSpacing = 0.5.sp,
                    maxLines = 1,
                )
            }
        }
    }
}
