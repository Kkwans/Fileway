package io.github.kkwans.nasfilebrowser.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.size
import androidx.compose.material3.LocalContentColor
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import io.github.kkwans.nasfilebrowser.R
import io.github.kkwans.nasfilebrowser.player.ActiveVideoOutput

/** A format wordmark, not a chip. Ordinary SDR and unknown output have no HUD badge. */
@Composable internal fun PlayerRangeBadge(output: ActiveVideoOutput, modifier: Modifier = Modifier) {
    if (output == ActiveVideoOutput.UNKNOWN || output == ActiveVideoOutput.SDR) return
    val vision = output == ActiveVideoOutput.DOLBY_VISION
    Image(painterResource(if (vision) R.drawable.fileway_dolby_vision_mark else R.drawable.fileway_hdr_mark),
        contentDescription = "当前输出：${output.label}",
        contentScale = androidx.compose.ui.layout.ContentScale.Fit,
        modifier = modifier.size(if (vision) 48.dp else 50.dp, if (vision) 18.dp else 14.dp),
        colorFilter = if (LocalContentColor.current.luminance() < .2f) ColorFilter.tint(Color(0xFF97672E)) else null)
}
