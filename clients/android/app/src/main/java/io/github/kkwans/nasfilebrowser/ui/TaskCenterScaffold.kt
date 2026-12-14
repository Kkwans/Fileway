package io.github.kkwans.nasfilebrowser.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.kkwans.nasfilebrowser.R
import io.github.kkwans.nasfilebrowser.app.ClientModel
import io.github.kkwans.nasfilebrowser.app.TaskCenterSection
import io.github.kkwans.nasfilebrowser.ui.adaptive.LocalFilewayWindowLayout
import io.github.kkwans.nasfilebrowser.ui.designsystem.FilewayCompactPagerTabs
import io.github.kkwans.nasfilebrowser.ui.designsystem.FilewaySettingsCard
import io.github.kkwans.nasfilebrowser.ui.designsystem.filewaySelectionColors
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZoneOffset

internal class FilewayPageActionRegistry {
    val actions = mutableStateMapOf<Any, @Composable RowScope.() -> Unit>()
}
internal val LocalTaskHeaders = staticCompositionLocalOf<FilewayPageActionRegistry?> { null }
internal val LocalTaskHeaderSection = staticCompositionLocalOf<Any> { TaskCenterSection.DOWNLOADS }

/** The pager keeps neighbouring pages composed; only the visible page owns header actions. */
@Composable internal fun TaskCenterHeaderActions(content: @Composable RowScope.() -> Unit) = FilewayPageHeaderActions(content)

@Composable internal fun FilewayPageHeaderActions(content: @Composable RowScope.() -> Unit) {
    val registry = LocalTaskHeaders.current
    val section = LocalTaskHeaderSection.current
    val current by rememberUpdatedState(content)
    if (registry == null) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End, content = content)
    } else DisposableEffect(registry, section) {
        val action: @Composable RowScope.() -> Unit = { current() }
        registry.actions[section] = action
        onDispose { if (registry.actions[section] === action) registry.actions.remove(section) }
    }
}

/** Owns global insets and navigation once; each group supplies content only. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable internal fun TaskCenterScaffold(model: ClientModel, section: TaskCenterSection, content: @Composable ColumnScope.(TaskCenterSection) -> Unit) {
    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        contentWindowInsets = WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal),
        bottomBar = { ClientNavigation(model, "taskcenter") },
    ) { insets ->
        val pager = rememberFilewayPager(section.ordinal, TaskCenterSection.entries.size) { model.taskCenterSection(TaskCenterSection.entries[it]) }
        val headers = remember { FilewayPageActionRegistry() }
        val parentActive = LocalFilewayPageActive.current
        CompositionLocalProvider(LocalTaskHeaders provides headers) {
        Column(Modifier.fillMaxSize().padding(insets).consumeWindowInsets(insets)) {
            val tabLabels = TaskCenterSection.entries.map { it.label }
            if (LocalFilewayWindowLayout.current.useNavigationRail) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 56.dp)
                        .padding(horizontal = 20.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(16.dp),
                ) {
                    FilewayCompactPagerTabs(pager, tabLabels)
                    Spacer(Modifier.weight(1f))
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        headers.actions[TaskCenterSection.entries[pager.currentPage]]?.invoke(this)
                    }
                }
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f))
            } else {
                FilewayPageHeader("任务中心", actions = { headers.actions[TaskCenterSection.entries[pager.currentPage]]?.invoke(this) })
                FilewayPagerTabs(pager, tabLabels)
            }
            androidx.compose.foundation.pager.HorizontalPager(pager, Modifier.weight(1f).fillMaxWidth(), beyondViewportPageCount = 1) { page ->
                CompositionLocalProvider(LocalTaskHeaderSection provides TaskCenterSection.entries[page],
                    LocalFilewayPageActive provides (parentActive && pager.currentPage == page)) {
                    Column(Modifier.fillMaxSize()) { content(TaskCenterSection.entries[page]) }
                }
            }
        }
        }
    }
}

/** Offline downloads reuse the same header action ownership as the connected task pager. */
@Composable internal fun LocalDownloadsScaffold(onBack: () -> Unit, content: @Composable () -> Unit) {
    val headers = remember { FilewayPageActionRegistry() }
    CompositionLocalProvider(LocalTaskHeaders provides headers, LocalTaskHeaderSection provides TaskCenterSection.DOWNLOADS) {
        Scaffold(containerColor = MaterialTheme.colorScheme.background, topBar = {
            Box(Modifier.statusBarsPadding()) {
                io.github.kkwans.nasfilebrowser.ui.designsystem.FilewayTopAppBar("下载文件", leadingIcon = R.drawable.ic_arrow_back,
                    leadingDescription = "返回连接页面", onLeadingClick = onBack,
                    actions = { headers.actions[TaskCenterSection.DOWNLOADS]?.invoke(this) })
            }
        }) { insets -> Box(Modifier.fillMaxSize().padding(insets).consumeWindowInsets(insets)) { content() } }
    }
}

/** Material dates use UTC midnight; task/history ranges use the device's local calendar. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable internal fun TaskCenterDatePicker(value: Long, onDay: (LocalDate) -> Unit, onDismiss: () -> Unit) {
    val day = if (value > 0) Instant.ofEpochMilli(value).atZone(ZoneId.systemDefault()).toLocalDate() else LocalDate.now()
    val state = rememberDatePickerState(initialSelectedDateMillis = day.atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli())
    FilewayDatePickerDialog(onDismissRequest = onDismiss, shape = MaterialTheme.shapes.medium,
        colors = DatePickerDefaults.colors(containerColor = MaterialTheme.colorScheme.surface), confirmButton = {
        FilewayTextButton({
            state.selectedDateMillis?.let { onDay(Instant.ofEpochMilli(it).atZone(ZoneOffset.UTC).toLocalDate()) }
            onDismiss()
        }, enabled = state.selectedDateMillis != null) { Text("确定") }
    }, dismissButton = { FilewayTextButton(onDismiss) { Text("取消") } }) {
        DatePicker(state = state, colors = DatePickerDefaults.colors(containerColor = androidx.compose.ui.graphics.Color.Transparent))
    }
}

@Composable internal fun TaskConnectionGuide(onConnect: () -> Unit) {
    Column(Modifier.fillMaxSize().padding(32.dp), horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterVertically)) {
        FilewayIcon(R.drawable.ic_network, null, Modifier.size(32.dp), tint = MaterialTheme.colorScheme.primary)
        Text("连接服务器后查看后台任务", style = MaterialTheme.typography.titleMedium)
        Text("后台任务属于当前服务器和账号。连接后可查看进度、详情与处理结果。", color = MaterialTheme.colorScheme.onSurfaceVariant)
        FilewayButton(onConnect) { Text("连接服务器") }
    }
}

internal enum class TaskStatusTone { ACTIVE, SUCCESS, WARNING, ERROR, NEUTRAL }

@Composable
internal fun taskStatusToneColor(tone: TaskStatusTone): Color = when (tone) {
    TaskStatusTone.ACTIVE -> MaterialTheme.colorScheme.primary
    TaskStatusTone.SUCCESS -> if (MaterialTheme.colorScheme.background.luminance() > 0.5f) Color(0xFF15803D) else Color(0xFF4ADE80)
    TaskStatusTone.WARNING -> if (MaterialTheme.colorScheme.background.luminance() > 0.5f) Color(0xFFB45309) else Color(0xFFFBBF24)
    TaskStatusTone.ERROR -> MaterialTheme.colorScheme.error
    TaskStatusTone.NEUTRAL -> MaterialTheme.colorScheme.onSurfaceVariant
}

@Composable
internal fun TaskStatusPill(label: String, tone: TaskStatusTone, modifier: Modifier = Modifier) {
    val ink = taskStatusToneColor(tone)
    val bgAlpha = if (MaterialTheme.colorScheme.background.luminance() > 0.5f) 0.11f else 0.18f
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(999.dp),
        color = ink.copy(alpha = bgAlpha),
    ) {
        Text(
            text = label,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
            style = MaterialTheme.typography.labelSmall.copy(
                fontWeight = FontWeight.Medium,
                fontFeatureSettings = "tnum",
            ),
            color = ink,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
internal fun TaskFilterPillBar(
    options: List<String>,
    selected: String,
    onSelect: (String) -> Unit,
    modifier: Modifier = Modifier,
    trailing: @Composable RowScope.() -> Unit = {},
) {
    val colors = MaterialTheme.colorScheme
    Row(
        modifier = modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(
            modifier = Modifier.weight(1f).horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            options.forEach { option ->
                val active = option == selected
                Surface(
                    onClick = { onSelect(option) },
                    shape = RoundedCornerShape(999.dp),
                    color = if (active) colors.primaryContainer else colors.surfaceContainerLow,
                    border = if (active) BorderStroke(1.dp, colors.primary.copy(alpha = 0.35f))
                    else BorderStroke(0.5.dp, colors.outlineVariant.copy(alpha = 0.5f)),
                ) {
                    Text(
                        text = option,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                        style = MaterialTheme.typography.labelLarge.copy(
                            fontWeight = if (active) FontWeight.SemiBold else FontWeight.Medium,
                        ),
                        color = if (active) colors.onPrimaryContainer else colors.onSurfaceVariant,
                        maxLines = 1,
                    )
                }
            }
        }
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            content = trailing,
        )
    }
}

@Composable
internal fun TaskListEntryCard(
    title: String,
    statusLabel: String,
    statusTone: TaskStatusTone,
    metaText: String,
    leading: @Composable () -> Unit,
    modifier: Modifier = Modifier,
    selected: Boolean = false,
    focused: Boolean = false,
    progressFraction: Float? = null,
    progressIndeterminate: Boolean = false,
    progressLabel: String? = null,
    errorText: String? = null,
    subtitle: String? = null,
    trailing: @Composable () -> Unit = {},
    onClick: (() -> Unit)? = null,
    onLongClick: (() -> Unit)? = null,
    onDoubleClick: (() -> Unit)? = null,
    longClickLabel: String = "多选任务",
) {
    val colors = MaterialTheme.colorScheme
    val shape = RoundedCornerShape(14.dp)
    val selectionColors = filewaySelectionColors(
        selected = selected,
        focused = focused,
        unselectedColor = colors.surfaceContainerLow,
    )
    val border = selectionColors.border ?: if (!selected && !focused) {
        BorderStroke(0.5.dp, colors.outlineVariant.copy(alpha = if (colors.background.luminance() > 0.5f) 0.55f else 0.32f))
    } else null

    Surface(
        modifier = modifier
            .fillMaxWidth()
            .clip(shape)
            .then(
                if (onClick != null || onLongClick != null) {
                    Modifier.combinedClickable(
                        onClick = { onClick?.invoke() },
                        onLongClick = onLongClick,
                        onDoubleClick = onDoubleClick,
                        onLongClickLabel = if (onLongClick != null) longClickLabel else null,
                    )
                } else Modifier,
            )
            .semantics {
                this.selected = selected || focused
                if (onDoubleClick != null) {
                    customActions = listOf(CustomAccessibilityAction("打开") { onDoubleClick(); true })
                }
            },
        shape = shape,
        color = selectionColors.containerColor,
        border = border,
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Box(Modifier.size(44.dp), contentAlignment = Alignment.Center) { leading() }
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Text(
                        text = title,
                        style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (!subtitle.isNullOrBlank()) {
                        Text(
                            text = subtitle,
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        TaskStatusPill(statusLabel, statusTone)
                        Text(
                            text = metaText,
                            style = MaterialTheme.typography.bodySmall.copy(fontFeatureSettings = "tnum"),
                            color = colors.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                Box(Modifier.wrapContentSize(), contentAlignment = Alignment.Center) { trailing() }
            }
            if (progressIndeterminate || progressFraction != null) {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    if (!progressLabel.isNullOrBlank()) {
                        Text(
                            text = progressLabel,
                            style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                            color = colors.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    if (progressIndeterminate) {
                        LinearProgressIndicator(
                            modifier = Modifier.fillMaxWidth().height(4.dp).clip(RoundedCornerShape(999.dp)),
                        )
                    } else if (progressFraction != null) {
                        LinearProgressIndicator(
                            progress = { progressFraction.coerceIn(0f, 1f) },
                            modifier = Modifier.fillMaxWidth().height(4.dp).clip(RoundedCornerShape(999.dp)),
                            gapSize = 0.dp,
                            drawStopIndicator = {},
                        )
                    }
                }
            }
            if (!errorText.isNullOrBlank()) {
                Text(
                    text = errorText,
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.error,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
internal fun TaskIconTray(
    icon: Int,
    tint: Color = MaterialTheme.colorScheme.primary,
    size: androidx.compose.ui.unit.Dp = 44.dp,
    iconSize: androidx.compose.ui.unit.Dp = 22.dp,
) {
    val bgAlpha = if (MaterialTheme.colorScheme.background.luminance() > 0.5f) 0.10f else 0.16f
    Surface(
        modifier = Modifier.size(size),
        shape = RoundedCornerShape(12.dp),
        color = tint.copy(alpha = bgAlpha),
    ) {
        Box(contentAlignment = Alignment.Center) {
            FilewayIcon(icon, null, Modifier.size(iconSize), tint = tint)
        }
    }
}

internal data class TaskDetailMetric(val label: String, val value: String)

@Composable
internal fun TaskDetailStage(
    headerTitle: String,
    itemTitle: String,
    statusLabel: String,
    statusTone: TaskStatusTone,
    icon: Int,
    onClose: () -> Unit,
    metrics: List<TaskDetailMetric>,
    modifier: Modifier = Modifier,
    progressFraction: Float? = null,
    progressIndeterminate: Boolean = false,
    progressHeadline: String? = null,
    errorText: String? = null,
    iconTint: Color? = null,
    leadingContent: (@Composable () -> Unit)? = null,
    extraContent: @Composable ColumnScope.() -> Unit = {},
    footerActions: List<FilewayMenuEntry> = emptyList(),
    onAction: (String) -> Unit = {},
) {
    val colors = MaterialTheme.colorScheme
    val toneColor = taskStatusToneColor(statusTone)
    val navBottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    Box(
        modifier.fillMaxSize().padding(start = 20.dp, top = 12.dp, end = 20.dp, bottom = 12.dp + navBottom),
        contentAlignment = Alignment.TopCenter,
    ) {
        Column(
            modifier = Modifier.widthIn(max = 640.dp).fillMaxSize(),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(headerTitle, Modifier.weight(1f), style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.SemiBold))
                FilewayIconButton(onClose) { FilewayIcon(R.drawable.ic_close, "关闭详情") }
            }
            Column(
                modifier = Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                FilewaySettingsCard(
                    modifier = Modifier.fillMaxWidth(),
                    contentPadding = PaddingValues(18.dp),
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(14.dp),
                        ) {
                            if (leadingContent != null) {
                                leadingContent()
                            } else {
                                TaskIconTray(icon = icon, tint = iconTint ?: toneColor, size = 56.dp, iconSize = 28.dp)
                            }
                            Column(
                                modifier = Modifier.weight(1f),
                                verticalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                SelectionContainer {
                                    Text(
                                        text = itemTitle,
                                        style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
                                        maxLines = 3,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    TaskStatusPill(statusLabel, statusTone)
                                    if (!progressHeadline.isNullOrBlank()) {
                                        Text(
                                            text = progressHeadline,
                                            style = MaterialTheme.typography.labelMedium.copy(fontFeatureSettings = "tnum"),
                                            color = colors.onSurfaceVariant,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    }
                                }
                            }
                        }
                        if (progressIndeterminate) {
                            LinearProgressIndicator(
                                modifier = Modifier.fillMaxWidth().height(6.dp).clip(RoundedCornerShape(999.dp)),
                            )
                        } else if (progressFraction != null) {
                            LinearProgressIndicator(
                                progress = { progressFraction.coerceIn(0f, 1f) },
                                modifier = Modifier.fillMaxWidth().height(6.dp).clip(RoundedCornerShape(999.dp)),
                                gapSize = 0.dp,
                                drawStopIndicator = {},
                            )
                        }
                    }
                }

                if (metrics.isNotEmpty()) {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        metrics.chunked(2).forEach { pair ->
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                pair.forEach { metric ->
                                    FilewaySettingsCard(
                                        modifier = Modifier.weight(1f),
                                        shape = RoundedCornerShape(14.dp),
                                        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 12.dp),
                                    ) {
                                        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                            Text(
                                                text = metric.label,
                                                style = MaterialTheme.typography.labelMedium,
                                                color = colors.onSurfaceVariant,
                                                maxLines = 1,
                                            )
                                            Text(
                                                text = metric.value,
                                                style = MaterialTheme.typography.titleSmall.copy(
                                                    fontWeight = FontWeight.SemiBold,
                                                    fontFeatureSettings = "tnum",
                                                ),
                                                color = colors.onSurface,
                                                maxLines = 2,
                                                overflow = TextOverflow.Ellipsis,
                                            )
                                        }
                                    }
                                }
                                if (pair.size == 1) {
                                    Spacer(Modifier.weight(1f))
                                }
                            }
                        }
                    }
                }

                if (!errorText.isNullOrBlank()) {
                    Surface(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(14.dp),
                        color = colors.error.copy(alpha = if (colors.background.luminance() > 0.5f) 0.08f else 0.14f),
                        border = BorderStroke(0.5.dp, colors.error.copy(alpha = 0.35f)),
                    ) {
                        Text(
                            text = errorText,
                            modifier = Modifier.padding(14.dp),
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.error,
                        )
                    }
                }

                extraContent()
            }

            if (footerActions.isNotEmpty()) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    FilewaySheetActions(footerActions, onAction = onAction)
                }
            }
        }
    }
}

@Composable
internal fun TaskOverviewMetricTile(label: String, value: String, modifier: Modifier = Modifier) {
    FilewaySettingsCard(
        modifier = modifier,
        shape = RoundedCornerShape(14.dp),
        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 12.dp),
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(
                text = value,
                style = MaterialTheme.typography.titleLarge.copy(
                    fontWeight = FontWeight.SemiBold,
                    fontFeatureSettings = "tnum",
                ),
                color = MaterialTheme.colorScheme.onSurface,
            )
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}
