package io.github.kkwans.nasfilebrowser.ui

import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.pager.PagerState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorProducer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.kkwans.nasfilebrowser.R
import kotlin.math.abs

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

internal const val PhoneTabOverflowIndex = -1

/** Centers are physical Row coordinates, already mirrored in RTL. Ignore stale hidden anchors. */
internal fun phoneTabIndicatorCenter(
    position: Float, count: Int, visible: List<Int>, centers: Map<Int, Float>,
): Float {
    if (count <= 0 || !position.isFinite()) return Float.NaN
    fun center(index: Int) = centers[if (index in visible) index else PhoneTabOverflowIndex] ?: Float.NaN
    val page = position.coerceIn(0f, (count - 1).toFloat())
    val index = page.toInt()
    val start = center(index)
    if (page == index.toFloat()) return start
    return start + (center(index + 1) - start) * (page - index)
}

private fun Modifier.tabCenter(index: Int, centers: MutableMap<Int, Float>?): Modifier =
    if (centers == null) this else onPlaced {
        centers[index] = it.positionInParent().x + it.size.width / 2f
    }

private val PagerState.tabPosition: Float get() = currentPage + currentPageOffsetFraction

@Composable
internal fun FilewayPhoneTabs(
    labels: List<String>,
    selected: Int,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    pinned: Int = -1,
    filters: Boolean = false,
    dots: List<Color?> = emptyList(),
    pager: PagerState? = null,
    onSelect: (Int) -> Unit,
) {
    if (labels.isEmpty()) return
    val pages = if (filters) null else pager
    // Crossing the midpoint changes currentPage. Only settling may reorder tabs or announce selection.
    val settled = pages?.settledPage?.coerceIn(labels.indices) ?: selected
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
        val visible = remember(widths, available, target, settled, pinned) {
            phoneTabIndices(widths, available, target, settled, pinned)
        }
        val overflow = visible.size < labels.size
        val extra = (available - (if (overflow) target else 0) - visible.sumOf { widths[it] })
            .coerceAtLeast(0).toFloat() / visible.size.coerceAtLeast(1)
        val centers = if (pages != null) remember { mutableStateMapOf<Int, Float>() } else null
        val indicator = if (pages != null && centers != null) Modifier.drawBehind {
            val x = phoneTabIndicatorCenter(pages.tabPosition, labels.size, visible, centers)
            if (x.isFinite()) {
                val width = 22.dp.toPx()
                val height = 3.dp.toPx()
                drawRoundRect(colors.primary, Offset(x - width / 2, size.height - 2 * height),
                    Size(width, height), CornerRadius(height / 2))
            }
        } else Modifier
        Row(Modifier.fillMaxWidth().selectableGroup().then(indicator), verticalAlignment = Alignment.CenterVertically) {
            visible.forEach { i ->
                key(i) {
                    val active = i == settled
                    Box(
                        Modifier.weight(widths[i] + extra).tabCenter(i, centers)
                            .heightIn(min = 48.dp).clip(MaterialTheme.shapes.small)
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
                            val weight = if (active) FontWeight.SemiBold else FontWeight.Medium
                            val inactive = colors.onSurfaceVariant
                            if (pages != null) {
                                BasicText(labels[i], style = type.copy(fontWeight = weight), color = ColorProducer {
                                    if (!enabled) inactive.copy(alpha = .38f)
                                    else lerp(inactive, colors.primary, (1f - abs(pages.tabPosition - i)).coerceIn(0f, 1f))
                                }, maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis)
                            } else {
                                val ink by animateColorAsState(
                                    when {
                                        !enabled -> inactive.copy(alpha = .38f)
                                        active -> colors.primary
                                        else -> inactive
                                    }, label = "phoneTabText",
                                )
                                Text(labels[i], style = type, fontWeight = weight,
                                    color = ink, maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis)
                            }
                        }
                        if (!filters && pages == null) {
                            val line by animateColorAsState(if (active) colors.primary else Color.Transparent, label = "phoneTabLine")
                            Box(Modifier.align(Alignment.BottomCenter).padding(bottom = 3.dp).width(22.dp).height(3.dp)
                                .background(line, CircleShape))
                        }
                    }
                }
            }
            if (overflow) {
                var expanded by remember(labels) { mutableStateOf(false) }
                val more = if (pages != null && settled !in visible) Modifier.semantics {
                    stateDescription = "当前标签页，${labels[settled]}"
                } else Modifier
                Box(Modifier.tabCenter(PhoneTabOverflowIndex, centers)) {
                    FilewayIconButton({ expanded = true }, modifier = more, enabled = enabled) {
                        FilewayIcon(R.drawable.ic_more_actions, "更多标签页")
                    }
                    FilewayMenu(expanded, { expanded = false },
                        items = labels.mapIndexed { index, title -> FilewayMenuEntry(index.toString(), title, selected = index == settled) },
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
