package io.github.kkwans.nasfilebrowser.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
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
    highlighted: Boolean = false,
    onClick: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val foreground = when {
        !enabled -> colors.onSurface.copy(alpha = .38f)
        highlighted -> colors.onPrimaryContainer
        else -> colors.onSurfaceVariant
    }
    Column(
        modifier.heightIn(min = 56.dp).clip(TvRemoteStyle.shape)
            .background(if (highlighted && enabled) colors.primaryContainer else Color.Transparent)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .padding(vertical = 6.dp, horizontal = 4.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(4.dp, Alignment.CenterVertically),
    ) {
        FilewayIcon(icon, null, Modifier.size(22.dp), tint = foreground)
        Text(label, style = MaterialTheme.typography.labelMedium, color = foreground, textAlign = TextAlign.Center)
    }
}
