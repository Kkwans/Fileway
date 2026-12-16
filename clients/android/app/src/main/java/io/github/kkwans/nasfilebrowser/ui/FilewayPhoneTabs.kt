package io.github.kkwans.nasfilebrowser.ui

import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.kkwans.nasfilebrowser.R

/** Keep the active page and a peer shortcut reachable without horizontal scrolling. */
internal fun phoneTabIndices(
    widths: List<Int>, available: Int, overflowWidth: Int, selected: Int, pinned: Int = -1,
): List<Int> {
    if (widths.isEmpty()) return emptyList()
    if (widths.sumOf { it.toLong() } <= available) return widths.indices.toList()
    var remaining = (available - overflowWidth).coerceAtLeast(0)
    val visible = mutableListOf<Int>()
    for (index in listOf(selected, pinned) + widths.indices) {
        if (index !in widths.indices || index in visible) continue
        if (widths[index] <= remaining || visible.isEmpty() && remaining >= overflowWidth) {
            visible += index
            remaining -= widths[index]
        }
    }
    return visible.sorted()
}

@Composable
internal fun FilewayPhoneTabs(
    labels: List<String>,
    selected: Int,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    pinned: Int = -1,
    filters: Boolean = false,
    dots: List<Color?> = emptyList(),
    onSelect: (Int) -> Unit,
) {
    if (labels.isEmpty()) return
    val density = LocalDensity.current
    val measurer = rememberTextMeasurer()
    val colors = MaterialTheme.colorScheme
    val type = (if (filters) MaterialTheme.typography.labelLarge else MaterialTheme.typography.titleSmall)
        .copy(fontWeight = FontWeight.SemiBold, fontFeatureSettings = "tnum")
    val target = with(density) { 48.dp.roundToPx() }
    val widths = remember(labels, dots, type, density, measurer) {
        labels.mapIndexed { i, label ->
            val padding = with(density) { (if (dots.getOrNull(i) != null) 24.dp else 8.dp).roundToPx() }
            maxOf(target, measurer.measure(label, type, softWrap = false, maxLines = 1).size.width + padding)
        }
    }
    BoxWithConstraints(modifier.fillMaxWidth()) {
        val available = constraints.maxWidth
        val visible = remember(widths, available, target, selected, pinned) {
            phoneTabIndices(widths, available, target, selected, pinned)
        }
        val overflow = visible.size < labels.size
        val extra = (available - (if (overflow) target else 0) - visible.sumOf { widths[it] })
            .coerceAtLeast(0).toFloat() / visible.size.coerceAtLeast(1)
        Row(Modifier.fillMaxWidth().selectableGroup(), verticalAlignment = Alignment.CenterVertically) {
            visible.forEach { i ->
                key(i) {
                    val active = i == selected
                    val ink by animateColorAsState(
                        when {
                            !enabled -> colors.onSurfaceVariant.copy(alpha = .38f)
                            active -> colors.primary
                            else -> colors.onSurfaceVariant
                        }, label = "phoneTabText",
                    )
                    Box(
                        Modifier.weight(widths[i] + extra).heightIn(min = 48.dp).clip(MaterialTheme.shapes.small)
                            .selectable(active, enabled = enabled, role = Role.Tab) { onSelect(i) },
                        contentAlignment = Alignment.Center,
                    ) {
                        Row(
                            Modifier.padding(horizontal = 2.dp)
                                .then(if (filters) Modifier.fillMaxWidth() else Modifier)
                                .then(if (filters && active) Modifier.background(colors.primary.copy(alpha = .11f), CircleShape) else Modifier)
                                .padding(horizontal = 2.dp, vertical = 7.dp),
                            horizontalArrangement = Arrangement.spacedBy(5.dp, Alignment.CenterHorizontally),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            dots.getOrNull(i)?.let { Box(Modifier.size(8.dp).background(it, CircleShape)) }
                            Text(labels[i], style = type, fontWeight = if (active) FontWeight.SemiBold else FontWeight.Medium,
                                color = ink, maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis)
                        }
                        if (!filters) {
                            val line by animateColorAsState(if (active) colors.primary else Color.Transparent, label = "phoneTabLine")
                            Box(Modifier.align(Alignment.BottomCenter).padding(bottom = 3.dp).width(22.dp).height(3.dp)
                                .background(line, CircleShape))
                        }
                    }
                }
            }
            if (overflow) {
                var expanded by remember(labels) { mutableStateOf(false) }
                Box {
                    FilewayIconButton({ expanded = true }, enabled = enabled) {
                        FilewayIcon(R.drawable.ic_more_actions, "更多标签页")
                    }
                    FilewayMenu(expanded, { expanded = false },
                        items = labels.mapIndexed { index, title -> FilewayMenuEntry(index.toString(), title, selected = index == selected) },
                        selection = FilewayMenuSelection.Single,
                    ) { item ->
                        expanded = false
                        onSelect(item.key.toInt())
                    }
                }
            }
        }
    }
}
