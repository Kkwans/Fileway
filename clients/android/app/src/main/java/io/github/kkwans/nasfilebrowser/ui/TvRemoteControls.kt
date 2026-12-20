package io.github.kkwans.nasfilebrowser.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp

internal object TvRemoteStyle {
    val panelWidth = 560.dp
    val pageInset = 16.dp
    val gap = 12.dp
    val shape = RoundedCornerShape(12.dp)
}

internal data class TvRemoteGeometry(val height: Int, val diameter: Int, val dialTop: Int, val buttonsTop: Int)

/** All distances are pixels. The viewport includes both outer gaps, the returned layout excludes them. */
internal fun tvRemoteGeometry(
    viewport: Int, dialWidth: Int, top: Int, bottom: Int, gap: Int, minimum: Int, split: Boolean,
): TvRemoteGeometry {
    val inner = (viewport - 2 * gap).coerceAtLeast(0)
    val reserve = if (split) 0 else top + bottom + 2 * gap
    val diameter = minOf(dialWidth, (inner - reserve).coerceAtLeast(minimum))
    val height = maxOf(inner, reserve + diameter, top + gap + bottom)
    val dialTop = if (split) (height - diameter) / 2 else top + (height - top - bottom - diameter) / 2
    return TvRemoteGeometry(height, diameter, dialTop, height - bottom)
}

@Composable
internal fun TvRemotePanel(
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit,
) {
    Surface(modifier.fillMaxWidth(), shape = TvRemoteStyle.shape, color = MaterialTheme.colorScheme.surface) {
        Column(
            Modifier.padding(TvRemoteStyle.gap),
            verticalArrangement = Arrangement.spacedBy(TvRemoteStyle.gap),
            content = content,
        )
    }
}

@Composable
internal fun TvRemoteAction(
    label: String,
    icon: Int,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    standalone: Boolean = false,
    onClick: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val foreground = when {
        !enabled -> colors.onSurface.copy(alpha = .38f)
        pressed -> colors.onPrimaryContainer
        standalone -> colors.onSurface
        else -> colors.onSurfaceVariant
    }
    val background = when {
        pressed && enabled -> colors.primaryContainer
        standalone -> colors.surface
        else -> Color.Transparent
    }
    Column(
        modifier.heightIn(min = if (standalone) 64.dp else 56.dp).clip(TvRemoteStyle.shape)
            .background(background)
            .clickable(interactionSource = interaction, enabled = enabled, role = Role.Button, onClick = onClick)
            .padding(vertical = 6.dp, horizontal = 4.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(4.dp, Alignment.CenterVertically),
    ) {
        FilewayIcon(icon, null, Modifier.size(if (standalone) 24.dp else 22.dp), tint = foreground)
        Text(label, style = MaterialTheme.typography.labelMedium, color = foreground, textAlign = TextAlign.Center)
    }
}
