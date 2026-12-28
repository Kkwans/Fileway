package io.github.kkwans.nasfilebrowser.ui.designsystem

import io.github.kkwans.nasfilebrowser.ui.FilewayPhoneTabs
import io.github.kkwans.nasfilebrowser.ui.adaptive.LocalFilewayWindowLayout
import io.github.kkwans.nasfilebrowser.ui.FilewayIcon
import io.github.kkwans.nasfilebrowser.ui.FilewayIconButton

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.pager.PagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import io.github.kkwans.nasfilebrowser.R
import kotlinx.coroutines.launch

/** The route owns vertical insets; the shared bar also protects landscape cutouts.
 * Consumed insets from a parent are automatically excluded here. */
@Composable
fun FilewayTopAppBar(
    title: String,
    subtitle: String? = null,
    leadingIcon: Int?,
    leadingDescription: String = "",
    onLeadingClick: (() -> Unit)? = null,
    containerColor: Color = MaterialTheme.colorScheme.background,
    actions: @Composable RowScope.() -> Unit = {},
) {
    Row(
        Modifier.fillMaxWidth().windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal)).heightIn(min = FilewaySpace.appBar)
            .background(containerColor)
            .padding(horizontal = FilewaySpace.tiny),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (leadingIcon != null && onLeadingClick != null) {
            FilewayIconButton(onClick = onLeadingClick, modifier = Modifier.size(FilewaySpace.target)) {
                FilewayIcon(leadingIcon, leadingDescription, Modifier.size(24.dp),
                    tint = MaterialTheme.colorScheme.onBackground)
            }
        } else {
            Spacer(Modifier.width(12.dp))
        }
        Column(Modifier.weight(1f).padding(FilewaySpace.tiny)) {
            Text(
                title,
                modifier = Modifier.semantics { heading() },
                style = FilewayTheme.text.appBar,
                color = MaterialTheme.colorScheme.onBackground,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (!subtitle.isNullOrBlank()) {
                Text(
                    subtitle,
                    style = FilewayTheme.text.metadata,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        CompositionLocalProvider(LocalContentColor provides MaterialTheme.colorScheme.onBackground) {
            Row(verticalAlignment = Alignment.CenterVertically, content = actions)
        }
    }
}

/** Fixed leading and trailing slots keep short and long menu labels on one axis. */
@Composable
fun FilewayMenuItem(
    text: String,
    onClick: () -> Unit,
    icon: Int? = null,
    selected: Boolean = false,
    enabled: Boolean = true,
) {
    DropdownMenuItem(
        text = { Text(text, style = MaterialTheme.typography.bodyMedium) },
        onClick = onClick,
        enabled = enabled,
        modifier = Modifier.heightIn(min = FilewaySpace.target).semantics { this.selected = selected },
        leadingIcon = {
            Box(Modifier.size(24.dp), contentAlignment = Alignment.Center) {
                if (icon != null) FilewayIcon(icon, null, Modifier.size(22.dp))
            }
        },
        trailingIcon = {
            Box(Modifier.size(24.dp), contentAlignment = Alignment.Center) {
                if (selected) FilewayIcon(R.drawable.ic_check, null, Modifier.size(20.dp))
            }
        },
    )
}

/** The whole row is the single radio target; its visual radio adds no second node. */
@Composable
fun FilewaySelectionRow(
    title: String,
    subtitle: String? = null,
    selected: Boolean,
    enabled: Boolean = true,
    minHeight: Dp = FilewaySpace.target,
    titleStyle: TextStyle = MaterialTheme.typography.bodyMedium,
    onClick: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val emphasis = if (enabled) 1f else .38f
    val interactionSource = remember { MutableInteractionSource() }
    val pressed by interactionSource.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (pressed && enabled) 0.985f else 1f,
        animationSpec = spring(dampingRatio = 0.85f, stiffness = 600f),
        label = "selection_row_scale",
    )
    Surface(
        modifier = Modifier.fillMaxWidth().heightIn(min = minHeight).graphicsLayer { scaleX = scale; scaleY = scale },
        shape = RoundedCornerShape(FilewayRadius.medium),
        color = if (selected) colors.primary.copy(alpha = 0.09f) else colors.surfaceContainerLow,
        border = BorderStroke(
            if (selected) 1.dp else 0.5.dp,
            if (selected) colors.primary.copy(alpha = 0.45f) else colors.outlineVariant.copy(alpha = 0.55f),
        ),
    ) {
        Row(
            Modifier.fillMaxWidth()
                .selectable(
                    selected = selected,
                    interactionSource = interactionSource,
                    indication = androidx.compose.foundation.LocalIndication.current,
                    enabled = enabled,
                    role = Role.RadioButton,
                    onClick = onClick,
                )
                .padding(horizontal = FilewaySpace.page, vertical = FilewaySpace.small),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(FilewaySpace.content),
        ) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(FilewaySpace.tiny)) {
                Text(
                    title,
                    style = titleStyle,
                    color = (if (selected) colors.primary else colors.onSurface).copy(alpha = emphasis),
                )
                if (!subtitle.isNullOrBlank()) {
                    Text(subtitle, style = FilewayTheme.text.metadata, color = colors.onSurfaceVariant.copy(alpha = emphasis))
                }
            }
            if (selected) {
                FilewayIcon(
                    R.drawable.art_check,
                    null,
                    Modifier.size(20.dp).clearAndSetSemantics {},
                    tint = colors.primary.copy(alpha = emphasis),
                )
            }
        }
    }
}

/** Object values remain separate; callers retain the original identity and wire path. */
@Composable
fun FilewayObjectSummary(name: String, location: String? = null, metadata: String? = null) {
    Column(
        Modifier.fillMaxWidth().padding(horizontal = FilewaySpace.page, vertical = FilewaySpace.content),
        verticalArrangement = Arrangement.spacedBy(FilewaySpace.tiny),
    ) {
        Text(name, style = FilewayTheme.text.fileName, color = MaterialTheme.colorScheme.onSurface,
            maxLines = 2, overflow = TextOverflow.Ellipsis)
        if (!location.isNullOrBlank()) {
            Text(location, style = FilewayTheme.text.metadata, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        if (!metadata.isNullOrBlank()) {
            Text(metadata, style = FilewayTheme.text.metadata, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

/** Strictly centered single-column empty state stage for full-width or single-pane screens. */
@Composable
internal fun FilewayCenteredEmptyStage(
    icon: Int,
    title: String,
    description: String,
    modifier: Modifier = Modifier,
    actionLabel: String? = null,
    onAction: (() -> Unit)? = null,
    actionEnabled: Boolean = true,
    iconTint: Color = MaterialTheme.colorScheme.primary,
    iconContent: (@Composable () -> Unit)? = null,
) {
    Box(
        modifier = modifier
            .fillMaxSize()
            .padding(horizontal = 24.dp, vertical = 24.dp),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            modifier = Modifier.widthIn(max = 420.dp).fillMaxWidth(),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            if (iconContent != null) {
                iconContent()
            } else {
                val bgAlpha = if (MaterialTheme.colorScheme.background.luminance() > 0.5f) 0.10f else 0.16f
                Box(
                    modifier = Modifier
                        .size(56.dp)
                        .clip(RoundedCornerShape(16.dp))
                        .background(iconTint.copy(alpha = bgAlpha)),
                    contentAlignment = Alignment.Center,
                ) {
                    FilewayIcon(icon, null, Modifier.size(26.dp), tint = iconTint)
                }
            }
            Text(
                text = title,
                style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
                color = MaterialTheme.colorScheme.onSurface,
                textAlign = TextAlign.Center,
            )
            Text(
                text = description,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )
            if (onAction != null && !actionLabel.isNullOrBlank()) {
                Spacer(Modifier.height(4.dp))
                Button(
                    onClick = onAction,
                    enabled = actionEnabled,
                    modifier = Modifier.heightIn(min = FilewaySpace.target),
                    shape = RoundedCornerShape(12.dp),
                ) {
                    Text(actionLabel, textAlign = TextAlign.Center)
                }
            }
        }
    }
}

/** Content-sized empty state, suitable for an empty collection or a bounded panel. */
@Composable
fun FilewayEmptyState(
    icon: Int,
    title: String,
    description: String,
    actionLabel: String? = null,
    onAction: (() -> Unit)? = null,
) {
    Column(
        Modifier.fillMaxWidth().padding(FilewaySpace.section),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        FilewayIcon(icon, null, Modifier.size(40.dp), tint = MaterialTheme.colorScheme.primary)
        Spacer(Modifier.height(FilewaySpace.content))
        Text(title, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurface,
            textAlign = TextAlign.Center)
        Spacer(Modifier.height(FilewaySpace.tiny))
        Text(description, modifier = Modifier.widthIn(max = 360.dp), style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center)
        if (onAction != null && !actionLabel.isNullOrBlank()) {
            Spacer(Modifier.height(FilewaySpace.content))
            Button(onClick = onAction, modifier = Modifier.heightIn(min = FilewaySpace.target).widthIn(min = FilewaySpace.target)) {
                Text(actionLabel, textAlign = TextAlign.Center)
            }
        }
    }
}

enum class FilewayStatusKind { NEUTRAL, LOADING, SUCCESS, WARNING, ERROR }

/** A lightweight result surface; LOADING is reserved for a real indeterminate operation. */
@Composable
fun FilewayStatusBanner(
    message: String,
    kind: FilewayStatusKind = FilewayStatusKind.NEUTRAL,
    onAction: (() -> Unit)? = null,
    actionLabel: String? = null,
    onDismiss: (() -> Unit)? = null,
) {
    val colors = MaterialTheme.colorScheme
    val status = FilewayTheme.status
    val container = when (kind) {
        FilewayStatusKind.SUCCESS -> status.successContainer
        FilewayStatusKind.WARNING -> status.warningContainer
        FilewayStatusKind.ERROR -> colors.errorContainer
        else -> colors.surfaceContainer
    }
    val content = when (kind) {
        FilewayStatusKind.SUCCESS -> status.onSuccessContainer
        FilewayStatusKind.WARNING -> status.onWarningContainer
        FilewayStatusKind.ERROR -> colors.onErrorContainer
        else -> colors.onSurfaceVariant
    }
    Surface(color = container, contentColor = content, shape = MaterialTheme.shapes.small) {
        Column(Modifier.fillMaxWidth()) {
            Row(
                Modifier.fillMaxWidth().heightIn(min = FilewaySpace.target)
                    .padding(start = FilewaySpace.page, end = if (onDismiss == null) FilewaySpace.page else 0.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (kind == FilewayStatusKind.LOADING) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(20.dp).clearAndSetSemantics {},
                        color = content,
                        strokeWidth = 2.dp,
                    )
                    Spacer(Modifier.width(FilewaySpace.content))
                }
                Text(
                    message,
                    modifier = Modifier.weight(1f).padding(vertical = FilewaySpace.content)
                        .semantics {
                            liveRegion = LiveRegionMode.Polite
                            if (kind == FilewayStatusKind.LOADING) progressBarRangeInfo = ProgressBarRangeInfo.Indeterminate
                        },
                    style = MaterialTheme.typography.bodySmall,
                )
                if (onDismiss != null) {
                    FilewayIconButton(onClick = onDismiss, modifier = Modifier.size(FilewaySpace.target)) {
                        FilewayIcon(R.drawable.ic_close, "关闭提示", Modifier.size(20.dp), tint = content)
                    }
                }
            }
            // A separate action row keeps long messages and labels readable in narrow windows.
            if (onAction != null && !actionLabel.isNullOrBlank()) {
                TextButton(
                    onClick = onAction,
                    modifier = Modifier.align(Alignment.End).padding(horizontal = FilewaySpace.small)
                        .heightIn(min = FilewaySpace.target).widthIn(min = FilewaySpace.target),
                ) {
                    Text(actionLabel, color = content, textAlign = TextAlign.Center)
                }
            }
        }
    }
}

/**
 * Compact segmented capsule tab bar for tablet rail layouts, replacing full-width tab islands.
 * Tracks [PagerState] swipe offset and snaps with a spring pill indicator.
 */
@Composable
fun FilewayCompactPagerTabs(
    pager: PagerState,
    labels: List<String>,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    val scope = rememberCoroutineScope()
    FilewayCompactPagerTabsImpl(
        selectedIndex = pager.currentPage,
        positionFraction = { (pager.currentPage + pager.currentPageOffsetFraction).coerceIn(0f, (labels.size - 1).coerceAtLeast(0).toFloat()) },
        isScrolling = pager.isScrollInProgress,
        labels = labels,
        onSelect = { index -> scope.launch { pager.animateScrollToPage(index) } },
        modifier = modifier,
        enabled = enabled,
    )
}

/** Overload for non-pager segmented tab selections. */
@Composable
fun FilewayCompactPagerTabs(
    selectedIndex: Int,
    labels: List<String>,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    FilewayCompactPagerTabsImpl(
        selectedIndex = selectedIndex,
        positionFraction = { selectedIndex.toFloat() },
        isScrolling = false,
        labels = labels,
        onSelect = onSelect,
        modifier = modifier,
        enabled = enabled,
    )
}

@Composable
private fun FilewayCompactPagerTabsImpl(
    selectedIndex: Int,
    positionFraction: () -> Float,
    isScrolling: Boolean,
    labels: List<String>,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    if (labels.isEmpty()) return
    val colors = MaterialTheme.colorScheme
    val light = colors.surface.luminance() > .5f
    val density = LocalDensity.current
    val textMeasurer = rememberTextMeasurer()
    val selectedStyle = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold)
    val segmentWidth = remember(labels, selectedStyle, density) {
        val maxTextPx = labels.maxOf { label ->
            textMeasurer.measure(label, style = selectedStyle).size.width
        }
        val measuredDp = with(density) { maxTextPx.toDp() } + 32.dp
        measuredDp.coerceIn(84.dp, 168.dp)
    }
    val trackPadding = 3.dp
    val outerShape = RoundedCornerShape(12.dp)
    val thumbShape = RoundedCornerShape(9.dp)
    val trackColor = if (light) colors.surfaceContainerHigh else colors.surface
    val thumbColor = if (light) colors.surface else colors.surfaceContainerHighest
    val thumbBorder = if (light) {
        BorderStroke(0.5.dp, Color.Black.copy(alpha = 0.06f))
    } else {
        BorderStroke(0.5.dp, Color.White.copy(alpha = 0.12f))
    }
    val clampedIndex = selectedIndex.coerceIn(0, labels.lastIndex)

    val barHeight = (40f * density.fontScale.coerceAtLeast(1f)).dp
    BoxWithConstraints(
        modifier = modifier
            .height(barHeight)
            .wrapContentWidth(Alignment.Start)
            .clip(outerShape)
            .background(trackColor, outerShape)
            .padding(trackPadding)
            .selectableGroup(),
    ) {
        val maxSegment = if (maxWidth.value.isFinite()) {
            (maxWidth / labels.size).coerceAtMost(segmentWidth)
        } else {
            segmentWidth
        }
        val effectiveSegmentWidth = maxSegment.coerceAtLeast(64.dp)
        val totalInnerWidth = effectiveSegmentWidth * labels.size
        val animatedOffset by animateDpAsState(
            targetValue = effectiveSegmentWidth * clampedIndex.toFloat(),
            animationSpec = spring(dampingRatio = 0.84f, stiffness = 480f),
            label = "compact_tab_pill",
        )

        Box(Modifier.width(totalInnerWidth).fillMaxHeight()) {
            Box(
                Modifier
                    .offset {
                        val px = if (isScrolling) {
                            (effectiveSegmentWidth.toPx() * positionFraction()).toInt()
                        } else {
                            animatedOffset.roundToPx()
                        }
                        IntOffset(px, 0)
                    }
                    .width(effectiveSegmentWidth)
                    .fillMaxHeight()
                    .then(
                        if (light) {
                            Modifier.shadow(
                                elevation = 1.dp,
                                shape = thumbShape,
                                ambientColor = Color.Black.copy(alpha = 0.12f),
                                spotColor = Color.Black.copy(alpha = 0.16f),
                            )
                        } else {
                            Modifier
                        },
                    )
                    .background(thumbColor, thumbShape)
                    .border(thumbBorder, thumbShape),
            )
            Row(
                modifier = Modifier.width(totalInnerWidth).fillMaxHeight(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                labels.forEachIndexed { index, label ->
                    val selected = index == clampedIndex
                    val interactionSource = remember { MutableInteractionSource() }
                    val pressed by interactionSource.collectIsPressedAsState()
                    val pressScale by animateFloatAsState(
                        targetValue = if (pressed && enabled) 0.96f else 1f,
                        animationSpec = spring(dampingRatio = 0.85f, stiffness = 600f),
                        label = "compact_tab_scale",
                    )
                    val labelColor by animateColorAsState(
                        targetValue = when {
                            !enabled -> colors.onSurfaceVariant.copy(alpha = 0.38f)
                            selected -> colors.onSurface
                            else -> colors.onSurfaceVariant
                        },
                        label = "compact_tab_color",
                    )
                    Box(
                        modifier = Modifier
                            .width(effectiveSegmentWidth)
                            .fillMaxHeight()
                            .graphicsLayer { scaleX = pressScale; scaleY = pressScale }
                            .clip(thumbShape)
                            .selectable(
                                selected = selected,
                                interactionSource = interactionSource,
                                indication = null,
                                enabled = enabled,
                                role = Role.Tab,
                                onClick = { onSelect(index) },
                            )
                            .padding(horizontal = 10.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = label,
                            style = selectedStyle.copy(fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium),
                            color = labelColor,
                            textAlign = TextAlign.Center,
                            maxLines = 1,
                            softWrap = false,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
        }
    }
}

/** Smooth spring-driven capsule switch inspired by iOS/ColorOS flagship controls. */
@Composable
fun FilewaySwitch(
    checked: Boolean,
    onCheckedChange: ((Boolean) -> Unit)?,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    val colors = FilewayTheme.colors
    val interactionSource = remember { MutableInteractionSource() }
    val pressed by interactionSource.collectIsPressedAsState()
    val trackWidth = 48.dp
    val trackHeight = 28.dp
    val thumbSize = 22.dp
    val thumbPadding = 3.dp
    val thumbWidth by animateDpAsState(
        targetValue = if (pressed && enabled) 26.dp else thumbSize,
        animationSpec = spring(dampingRatio = 0.78f, stiffness = 600f),
        label = "fileway_switch_thumb_width",
    )
    val thumbOffsetX by animateDpAsState(
        targetValue = if (checked) trackWidth - thumbPadding - thumbWidth else thumbPadding,
        animationSpec = spring(dampingRatio = 0.80f, stiffness = 520f),
        label = "fileway_switch_thumb_offset",
    )
    val trackColor by animateColorAsState(
        targetValue = if (checked) colors.primary else colors.outlineVariant,
        animationSpec = spring(stiffness = 520f),
        label = "fileway_switch_track_color",
    )
    val interactiveModifier = if (onCheckedChange != null) {
        Modifier
            .minimumInteractiveComponentSize()
            .toggleable(
                value = checked,
                interactionSource = interactionSource,
                indication = null,
                enabled = enabled,
                role = Role.Switch,
                onValueChange = onCheckedChange,
            )
    } else {
        Modifier
    }

    Box(
        modifier = modifier
            .then(interactiveModifier)
            .size(width = trackWidth, height = trackHeight)
            .graphicsLayer { alpha = if (enabled) 1f else 0.42f }
            .clip(CircleShape)
            .background(trackColor, CircleShape),
        contentAlignment = Alignment.CenterStart,
    ) {
        Box(
            modifier = Modifier
                .offset { IntOffset(thumbOffsetX.roundToPx(), 0) }
                .size(width = thumbWidth, height = thumbSize)
                .shadow(
                    elevation = if (enabled) 2.dp else 0.dp,
                    shape = CircleShape,
                    ambientColor = Color.Black.copy(alpha = 0.16f),
                    spotColor = Color.Black.copy(alpha = 0.22f),
                )
                .background(if (checked) colors.onPrimary else colors.onSurfaceVariant, CircleShape),
        )
    }
}

/**
 * Custom flagship slider inspired by iOS / HyperOS controls, matching [FilewaySwitch].
 * - Sleek continuous capsule track (5dp resting -> 6.5dp dragging), zero stop-dot clutter.
 * - Floating white circular thumb with soft ambient shadow and crisp hairline rim.
 * - Tap-to-jump + smooth horizontal drag + subtle step haptics.
 */
@Composable
fun FilewaySlider(
    value: Float,
    onValueChange: (Float) -> Unit,
    modifier: Modifier = Modifier,
    valueRange: ClosedFloatingPointRange<Float> = 0f..1f,
    steps: Int = 0,
    enabled: Boolean = true,
    onValueChangeFinished: (() -> Unit)? = null,
) {
    val colors = FilewayTheme.colors
    val reducedMotion = LocalFilewayReducedMotion.current
    val haptics = androidx.compose.ui.platform.LocalHapticFeedback.current
    val isDark = colors.surface.luminance() < 0.5f
    val span = (valueRange.endInclusive - valueRange.start).takeIf { it > 0f } ?: 1f
    val clamped = value.coerceIn(valueRange.start, valueRange.endInclusive)
    val fraction = ((clamped - valueRange.start) / span).coerceIn(0f, 1f)

    var dragging by remember { mutableStateOf(false) }
    var trackWidthPx by remember { mutableFloatStateOf(0f) }
    var lastHapticStep by remember { mutableIntStateOf(-1) }
    val currentOnChange by rememberUpdatedState(onValueChange)
    val currentOnFinished by rememberUpdatedState(onValueChangeFinished)
    val density = LocalDensity.current

    val thumbPadding = 12.dp
    val thumbPaddingPx = with(density) { thumbPadding.toPx() }
    val trackHeight by animateDpAsState(
        targetValue = if (dragging && enabled) 6.5.dp else 5.dp,
        animationSpec = if (reducedMotion) snap() else spring(dampingRatio = 0.8f, stiffness = 550f),
        label = "fileway_slider_track_h",
    )
    val thumbSize by animateDpAsState(
        targetValue = if (dragging && enabled) 23.dp else 20.dp,
        animationSpec = if (reducedMotion) snap() else spring(dampingRatio = 0.78f, stiffness = 580f),
        label = "fileway_slider_thumb_size",
    )

    fun valueForX(x: Float): Float {
        val usable = (trackWidthPx - thumbPaddingPx * 2f).coerceAtLeast(1f)
        val rawFrac = ((x - thumbPaddingPx) / usable).coerceIn(0f, 1f)
        return if (steps > 0) {
            val intervals = steps + 1
            val snappedIdx = kotlin.math.round(rawFrac * intervals).toInt().coerceIn(0, intervals)
            if (snappedIdx != lastHapticStep && lastHapticStep != -1) {
                haptics.performHapticFeedback(androidx.compose.ui.hapticfeedback.HapticFeedbackType.TextHandleMove)
            }
            lastHapticStep = snappedIdx
            (valueRange.start + (snappedIdx.toFloat() / intervals) * span)
                .coerceIn(valueRange.start, valueRange.endInclusive)
        } else {
            (valueRange.start + rawFrac * span).coerceIn(valueRange.start, valueRange.endInclusive)
        }
    }

    val inactiveColor = if (isDark) Color.White.copy(alpha = 0.16f) else colors.outlineVariant.copy(alpha = 0.62f)
    val activeColor = if (enabled) colors.primary else colors.onSurface.copy(alpha = 0.28f)
    val thumbBorder = if (isDark) Color.White.copy(alpha = 0.20f) else Color.Black.copy(alpha = 0.08f)

    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(36.dp)
            .graphicsLayer { alpha = if (enabled) 1f else 0.45f }
            .semantics {
                progressBarRangeInfo = androidx.compose.ui.semantics.ProgressBarRangeInfo(
                    current = clamped,
                    range = valueRange,
                    steps = steps,
                )
                if (!enabled) disabled()
                setProgress { target ->
                    if (!enabled || !target.isFinite()) false
                    else {
                        val next = target.coerceIn(valueRange.start, valueRange.endInclusive)
                        currentOnChange(next)
                        currentOnFinished?.invoke()
                        true
                    }
                }
            }
            .onSizeChanged { trackWidthPx = it.width.toFloat() }
            .then(
                if (enabled) {
                    Modifier
                        .pointerInput(valueRange, steps, thumbPaddingPx) {
                            detectTapGestures { offset ->
                                lastHapticStep = -1
                                currentOnChange(valueForX(offset.x))
                                currentOnFinished?.invoke()
                            }
                        }
                        .pointerInput(valueRange, steps, thumbPaddingPx) {
                            detectHorizontalDragGestures(
                                onDragStart = { offset ->
                                    dragging = true
                                    lastHapticStep = -1
                                    currentOnChange(valueForX(offset.x))
                                },
                                onHorizontalDrag = { change, _ ->
                                    change.consume()
                                    currentOnChange(valueForX(change.position.x))
                                },
                                onDragEnd = {
                                    dragging = false
                                    lastHapticStep = -1
                                    currentOnFinished?.invoke()
                                },
                                onDragCancel = {
                                    dragging = false
                                    lastHapticStep = -1
                                    currentOnFinished?.invoke()
                                },
                            )
                        }
                } else Modifier,
            ),
        contentAlignment = Alignment.CenterStart,
    ) {
        val usablePx = (trackWidthPx - thumbPaddingPx * 2f).coerceAtLeast(0f)
        val thumbCenterPx = thumbPaddingPx + usablePx * fraction
        val thumbSizePx = with(density) { thumbSize.toPx() }

        // Continuous inactive track
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = thumbPadding)
                .height(trackHeight)
                .clip(CircleShape)
                .background(inactiveColor),
        ) {
            // Smooth active fill
            if (fraction > 0f) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth(fraction)
                        .fillMaxHeight()
                        .clip(CircleShape)
                        .background(activeColor),
                )
            }
        }

        // Floating white circular thumb with ambient shadow & hairline border
        if (trackWidthPx > 0f) {
            Box(
                modifier = Modifier
                    .offset { IntOffset(kotlin.math.round(thumbCenterPx - thumbSizePx / 2f).toInt(), 0) }
                    .size(thumbSize)
                    .shadow(
                        elevation = if (dragging && enabled) 6.dp else 3.5.dp,
                        shape = CircleShape,
                        ambientColor = Color.Black.copy(alpha = if (isDark) 0.30f else 0.14f),
                        spotColor = Color.Black.copy(alpha = if (isDark) 0.42f else 0.22f),
                    )
                    .background(Color.White, CircleShape)
                    .border(BorderStroke(0.6.dp, thumbBorder), CircleShape),
            )
        }
    }
}

/** Lightweight micro-bordered stepper for reordering items up and down. */
@Composable
fun FilewayOrderStepButtons(
    canMoveUp: Boolean,
    canMoveDown: Boolean,
    onMoveUp: () -> Unit,
    onMoveDown: () -> Unit,
    itemTitle: String,
    modifier: Modifier = Modifier,
) {
    val colors = FilewayTheme.colors
    val light = colors.surface.luminance() > 0.5f
    val activeContainer = colors.surfaceContainerHighest.copy(alpha = if (light) 0.72f else 0.58f)
    val disabledContainer = if (light) colors.surfaceContainerLow.copy(alpha = 0.36f) else Color.Transparent
    val activeBorder = colors.outlineVariant.copy(alpha = if (light) 0.78f else 0.52f)
    val disabledBorder = colors.outlineVariant.copy(alpha = if (light) 0.22f else 0.14f)
    val activeTint = colors.onSurface.copy(alpha = if (light) 0.88f else 0.90f)
    val disabledTint = colors.onSurfaceVariant.copy(alpha = 0.24f)

    Row(
        modifier = modifier,
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        OrderStepSegment(
            icon = R.drawable.media_ic_caret_up,
            contentDescription = "上移$itemTitle",
            enabled = canMoveUp,
            onClick = onMoveUp,
            activeTint = activeTint,
            disabledTint = disabledTint,
            containerColor = if (canMoveUp) activeContainer else disabledContainer,
            borderColor = if (canMoveUp) activeBorder else disabledBorder,
        )
        OrderStepSegment(
            icon = R.drawable.media_ic_caret_down,
            contentDescription = "下移$itemTitle",
            enabled = canMoveDown,
            onClick = onMoveDown,
            activeTint = activeTint,
            disabledTint = disabledTint,
            containerColor = if (canMoveDown) activeContainer else disabledContainer,
            borderColor = if (canMoveDown) activeBorder else disabledBorder,
        )
    }
}

@Composable
private fun OrderStepSegment(
    icon: Int,
    contentDescription: String,
    enabled: Boolean,
    onClick: () -> Unit,
    activeTint: Color,
    disabledTint: Color,
    containerColor: Color,
    borderColor: Color,
) {
    val interactionSource = remember { MutableInteractionSource() }
    val pressed by interactionSource.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (pressed && enabled) 0.86f else 1f,
        animationSpec = spring(dampingRatio = 0.82f, stiffness = 620f),
        label = "order_step_scale",
    )
    Surface(
        modifier = Modifier
            .size(28.dp)
            .graphicsLayer { scaleX = scale; scaleY = scale }
            .clip(CircleShape)
            .clickable(
                enabled = enabled,
                interactionSource = interactionSource,
                indication = LocalIndication.current,
                role = Role.Button,
                onClick = onClick,
            )
            .semantics { this.contentDescription = contentDescription },
        shape = CircleShape,
        color = containerColor,
        border = BorderStroke(0.5.dp, borderColor),
        tonalElevation = 0.dp,
    ) {
        Box(contentAlignment = Alignment.Center) {
            FilewayIcon(
                icon,
                null,
                Modifier.size(15.dp),
                tint = if (enabled) activeTint else disabledTint,
            )
        }
    }
}

/** Container and border pair for Apple Files / iPadOS style soft card selection and focus states. */
@Immutable
data class FilewaySelectionColors(
    val containerColor: Color,
    val border: BorderStroke?,
)

@Composable
fun filewaySelectionColors(
    selected: Boolean,
    focused: Boolean,
    unselectedColor: Color = FilewayTheme.colors.surface,
): FilewaySelectionColors {
    val colors = FilewayTheme.colors
    val light = colors.surface.luminance() > 0.5f
    return when {
        selected -> FilewaySelectionColors(
            containerColor = colors.primaryContainer,
            border = BorderStroke(1.dp, colors.primary.copy(alpha = if (light) 0.45f else 0.55f)),
        )
        focused -> FilewaySelectionColors(
            containerColor = colors.primary.copy(alpha = if (light) 0.10f else 0.16f),
            border = null,
        )
        else -> FilewaySelectionColors(
            containerColor = unselectedColor,
            border = null,
        )
    }
}

@Immutable
data class FilewayFilterPillItem<T>(
    val value: T,
    val label: String,
    val leadingDotColor: Color? = null,
)

/** High-craft capsule filter pill matching iPadOS/Files segmented pill aesthetics. */
@Composable
fun FilewayFilterPill(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    leadingDotColor: Color? = null,
) {
    val colors = MaterialTheme.colorScheme
    val light = colors.surface.luminance() > 0.5f
    val containerColor = when {
        selected -> colors.primary
        light -> colors.surface
        else -> colors.surfaceContainerHigh
    }
    val border = if (selected) {
        null
    } else {
        BorderStroke(
            0.5.dp,
            if (light) colors.outlineVariant.copy(alpha = 0.55f) else Color.White.copy(alpha = 0.08f),
        )
    }
    val contentColor = when {
        !enabled -> colors.onSurfaceVariant.copy(alpha = 0.38f)
        selected -> if (light) Color.White else colors.onPrimary
        else -> colors.onSurfaceVariant
    }
    Surface(
        onClick = onClick,
        enabled = enabled,
        modifier = modifier,
        shape = RoundedCornerShape(999.dp),
        color = containerColor,
        border = border,
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 7.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            if (leadingDotColor != null) {
                Box(
                    Modifier
                        .size(8.dp)
                        .clip(CircleShape)
                        .then(
                            if (selected) Modifier.border(1.dp, Color.White.copy(alpha = 0.85f), CircleShape)
                            else Modifier,
                        )
                        .background(leadingDotColor),
                )
            }
            Text(
                text = label,
                style = MaterialTheme.typography.labelLarge.copy(
                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                    fontFeatureSettings = "tnum",
                ),
                color = contentColor,
                maxLines = 1,
                softWrap = false,
            )
        }
    }
}

/** Phones reserve room for trailing controls. Wider windows use scrollable filter pills. */
@Composable
fun <T> FilewayFilterPillBar(
    items: List<FilewayFilterPillItem<T>>,
    selected: T,
    onSelect: (T) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    contentPadding: PaddingValues = PaddingValues(horizontal = 16.dp, vertical = 6.dp),
    trailing: @Composable RowScope.() -> Unit = {},
) {
    Row(
        modifier = modifier.fillMaxWidth().padding(contentPadding),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        if (LocalFilewayWindowLayout.current.isCompact) {
            FilewayPhoneTabs(items.map { it.label }, items.indexOfFirst { it.value == selected },
                Modifier.weight(1f), enabled, filters = true, dots = items.map { it.leadingDotColor }) {
                onSelect(items[it].value)
            }
        } else Row(
            modifier = Modifier.weight(1f).horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            items.forEach { item ->
                FilewayFilterPill(
                    label = item.label,
                    selected = item.value == selected,
                    onClick = { onSelect(item.value) },
                    enabled = enabled,
                    leadingDotColor = item.leadingDotColor,
                )
            }
        }
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            content = trailing,
        )
    }
}

@Immutable
data class FilewaySubTabItem<T>(
    val value: T,
    val label: String,
)

/** Clean underline sub-tab bar, visually distinct from capsule filter pills. */
@Composable
fun <T> FilewaySubTabBar(
    items: List<FilewaySubTabItem<T>>,
    selected: T,
    onSelect: (T) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    val colors = MaterialTheme.colorScheme
    Column(modifier = modifier.fillMaxWidth()) {
        if (LocalFilewayWindowLayout.current.isCompact) {
            FilewayPhoneTabs(items.map { it.label }, items.indexOfFirst { it.value == selected },
                Modifier.padding(horizontal = 8.dp), enabled) { onSelect(items[it].value) }
        } else Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp)
                .selectableGroup(),
            horizontalArrangement = Arrangement.spacedBy(24.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            items.forEach { item ->
                val active = item.value == selected
                val indicatorColor by animateColorAsState(
                    targetValue = if (active) colors.primary else Color.Transparent,
                    animationSpec = spring(stiffness = 520f),
                    label = "sub_tab_indicator",
                )
                val textColor by animateColorAsState(
                    targetValue = when {
                        !enabled -> colors.onSurfaceVariant.copy(alpha = 0.38f)
                        active -> colors.primary
                        else -> colors.onSurfaceVariant
                    },
                    label = "sub_tab_text",
                )
                Column(
                    modifier = Modifier
                        .selectable(
                            selected = active,
                            enabled = enabled,
                            role = Role.Tab,
                            onClick = { onSelect(item.value) },
                        )
                        .padding(top = 8.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Text(
                        text = item.label,
                        style = MaterialTheme.typography.titleSmall.copy(
                            fontWeight = if (active) FontWeight.SemiBold else FontWeight.Medium,
                        ),
                        color = textColor,
                        maxLines = 1,
                    )
                    Spacer(Modifier.height(7.dp))
                    Box(
                        Modifier
                            .width(24.dp)
                            .height(2.5.dp)
                            .clip(CircleShape)
                            .background(indicatorColor),
                    )
                }
            }
        }
        HorizontalDivider(
            thickness = 0.5.dp,
            color = colors.outlineVariant.copy(alpha = 0.45f),
        )
    }
}

/** Elevated grouped settings card with crisp light-mode hairline or subtle dark-mode top rim highlight. */
@Composable
fun FilewaySettingsCard(
    modifier: Modifier = Modifier,
    shape: Shape = RoundedCornerShape(FilewayRadius.large),
    contentPadding: PaddingValues = PaddingValues(0.dp),
    content: @Composable ColumnScope.() -> Unit,
) {
    val colors = FilewayTheme.colors
    val light = colors.surface.luminance() > 0.5f
    val containerColor = if (light) colors.surface else colors.surfaceContainer
    val border = if (light) {
        BorderStroke(0.5.dp, colors.outlineVariant.copy(alpha = 0.65f))
    } else {
        BorderStroke(
            0.5.dp,
            Brush.verticalGradient(
                listOf(
                    Color.White.copy(alpha = 0.14f),
                    Color.White.copy(alpha = 0.03f),
                ),
            ),
        )
    }
    Surface(
        modifier = modifier,
        shape = shape,
        color = containerColor,
        border = border,
        tonalElevation = 0.dp,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(contentPadding),
            content = content,
        )
    }
}

/** Borderless grouped option row for seamless placement inside [FilewaySettingsCard]. */
@Composable
internal fun FilewayGroupedOptionRow(
    title: String,
    subtitle: String? = null,
    selected: Boolean,
    enabled: Boolean = true,
    showDivider: Boolean = false,
    onClick: () -> Unit,
) {
    val colors = FilewayTheme.colors
    val light = colors.surface.luminance() > 0.5f
    val emphasis = if (enabled) 1f else 0.38f
    val selectedBackground = if (selected) {
        colors.primaryContainer
    } else {
        Color.Transparent
    }
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(selectedBackground)
            .selectable(
                selected = selected,
                enabled = enabled,
                role = Role.RadioButton,
                onClick = onClick,
            ),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = FilewaySpace.target)
                .padding(horizontal = FilewaySpace.page, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(FilewaySpace.content),
        ) {
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Text(
                    title,
                    style = MaterialTheme.typography.bodyMedium,
                    color = (if (selected) colors.onPrimaryContainer else colors.onSurface).copy(alpha = emphasis),
                )
                if (!subtitle.isNullOrBlank()) {
                    Text(
                        subtitle,
                        style = FilewayTheme.text.metadata,
                        color = colors.onSurfaceVariant.copy(alpha = emphasis),
                    )
                }
            }
            if (selected) {
                FilewayIcon(
                    R.drawable.art_check,
                    null,
                    Modifier.size(18.dp).clearAndSetSemantics {},
                    tint = colors.primary.copy(alpha = emphasis),
                )
            }
        }
        if (showDivider) {
            HorizontalDivider(
                modifier = Modifier.padding(start = FilewaySpace.page),
                thickness = 0.5.dp,
                color = colors.outlineVariant.copy(alpha = if (light) 0.52f else 0.36f),
            )
        }
    }
}
