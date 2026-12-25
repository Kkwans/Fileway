package io.github.kkwans.nasfilebrowser.ui

import android.view.HapticFeedbackConstants
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.kkwans.fileway.design.R as Art
import io.github.kkwans.nasfilebrowser.R
import io.github.kkwans.nasfilebrowser.app.TvControlModel

@Composable
internal fun TvRemoteLocalSettings(model: TvControlModel) {
    val view = LocalView.current
    val feedback = remember(view) { TvRemoteHaptics.get(view.context) }
    var enabled by remember(feedback) { mutableStateOf(feedback.enabled) }
    var strength by remember(feedback) { mutableStateOf(feedback.strength) }
    val grace by model.backgroundGraceMinutes.collectAsStateWithLifecycle()
    SettingsGroup("本机遥控") {
        Column(Modifier.fillMaxWidth()) {
            TvSettingSwitch("按键震动", enabled, true, icon = Art.drawable.fileway_ic_phone) {
                enabled = it
                feedback.enabled = it
                if (it) view.tvRemoteHaptic(HapticFeedbackConstants.VIRTUAL_KEY)
            }
            if (enabled && feedback.adjustable) {
                TvSettingDivider(Modifier.padding(start = 48.dp, end = 16.dp))
                TvRemoteChoices(
                    label = "触感",
                    value = strength,
                    options = TvRemoteStrength.entries.map { it to it.label },
                    busy = false,
                    previewSelected = true,
                    icon = Art.drawable.fileway_ic_sliders,
                    inlineSegmented = true,
                ) {
                    strength = it
                    feedback.strength = it
                    view.tvRemoteHaptic(HapticFeedbackConstants.VIRTUAL_KEY)
                }
            }
            TvSettingDivider(Modifier.padding(start = 48.dp, end = 16.dp))
            TvRemoteChoices(
                label = "后台自动重连",
                value = grace,
                options = listOf(10 to "10 分钟", 30 to "30 分钟", 60 to "60 分钟", -1 to "始终"),
                busy = false,
                icon = Art.drawable.fileway_ic_link,
            ) { model.setBackgroundGraceMinutes(it) }
        }
    }
}

@Composable
internal fun TvSettingDivider(modifier: Modifier = Modifier) {
    HorizontalDivider(modifier, thickness = 0.5.dp, color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f))
}

internal class TvSettingsPane {
    var page by mutableStateOf<Page?>(null)

    class Page(
        val title: String,
        val back: () -> Unit,
        val canDismiss: Boolean,
        val body: @Composable ColumnScope.() -> Unit,
    )
}

internal val LocalTvSettingsPane = staticCompositionLocalOf<TvSettingsPane?> { null }

// Used only as fallback for standalone secondary editors.
@Composable
internal fun TvSettingDetail(
    title: String,
    back: () -> Unit,
    canDismiss: Boolean = true,
    body: @Composable ColumnScope.() -> Unit,
) {
    val pane = LocalTvSettingsPane.current
    if (pane == null) {
        FileOperationSheet(title, back, canDismiss = canDismiss, content = body)
        return
    }
    val currentBack by rememberUpdatedState(back)
    val currentBody by rememberUpdatedState(body)
    DisposableEffect(pane, title, canDismiss) {
        val page = TvSettingsPane.Page(title, { currentBack() }, canDismiss) { currentBody() }
        pane.page = page
        onDispose { if (pane.page === page) pane.page = null }
    }
}

@Composable
internal fun TvSettingValue(
    label: String,
    value: String,
    enabled: Boolean,
    icon: Int? = null,
    expanded: Boolean? = null,
    open: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    Row(
        Modifier.fillMaxWidth().clip(MaterialTheme.shapes.small)
            .clickable(enabled = enabled, role = Role.Button, onClick = open)
            .semantics { if (expanded != null) stateDescription = if (expanded) "已展开" else "已收起" }
            .heightIn(min = if (icon != null) 56.dp else 52.dp)
            .padding(horizontal = if (icon != null) 16.dp else 0.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (icon != null) {
            FilewayIcon(icon, null, Modifier.size(20.dp), tint = colors.primary)
            Spacer(Modifier.width(12.dp))
        }
        Text(label, Modifier.weight(1.25f), style = MaterialTheme.typography.bodyMedium)
        Spacer(Modifier.width(8.dp))
        Surface(
            shape = RoundedCornerShape(8.dp),
            color = colors.surfaceContainerHighest.copy(alpha = 0.55f),
        ) {
            Row(
                Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Text(
                    value,
                    textAlign = TextAlign.End,
                    style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.Medium),
                    color = if (enabled) colors.onSurface else colors.outline,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                FilewayIcon(
                    if (expanded == true) Art.drawable.fileway_ic_expand_less else Art.drawable.fileway_ic_expand_more,
                    null,
                    Modifier.size(16.dp),
                    tint = colors.onSurfaceVariant,
                )
            }
        }
    }
}

/** Inline segmented pill selector — zero modal sheets, instant feedback. */
@Composable
internal fun <T> TvInlineSegmentedChoices(
    label: String,
    value: T,
    options: List<Pair<T, String>>,
    enabled: Boolean,
    previewSelected: Boolean = false,
    icon: Int? = null,
    change: (T) -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    Column(
        Modifier.fillMaxWidth()
            .padding(horizontal = if (icon != null) 16.dp else 0.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            if (icon != null) {
                FilewayIcon(icon, null, Modifier.size(20.dp), tint = colors.primary)
            }
            Text(label, style = MaterialTheme.typography.bodyMedium, color = colors.onSurface)
        }
        Row(
            modifier = Modifier.fillMaxWidth()
                .clip(RoundedCornerShape(10.dp))
                .background(colors.surfaceContainerHighest.copy(alpha = 0.6f))
                .padding(3.dp),
            horizontalArrangement = Arrangement.spacedBy(3.dp),
        ) {
            options.forEach { (key, title) ->
                val selected = key == value
                Box(
                    modifier = Modifier.weight(1f)
                        .clip(RoundedCornerShape(8.dp))
                        .background(if (selected) colors.surface else Color.Transparent)
                        .then(
                            if (selected) Modifier.border(0.5.dp, colors.outlineVariant.copy(alpha = 0.45f), RoundedCornerShape(8.dp))
                            else Modifier,
                        )
                        .clickable(enabled = enabled, role = Role.RadioButton) {
                            if (key != value || previewSelected) change(key)
                        }
                        .padding(horizontal = 6.dp, vertical = 8.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = title,
                        style = MaterialTheme.typography.labelMedium.copy(
                            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                        ),
                        color = when {
                            !enabled -> colors.outline
                            selected -> colors.primary
                            else -> colors.onSurfaceVariant
                        },
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

/** Zero nested modal sheets: inline segmented pills for 2–3 short options, anchored DropdownMenu otherwise. */
@Composable
internal fun <T> TvRemoteChoices(
    label: String,
    value: T,
    options: List<Pair<T, String>>,
    busy: Boolean,
    previewSelected: Boolean = false,
    icon: Int? = null,
    inlineSegmented: Boolean = false,
    change: (T) -> Unit,
) {
    if (options.isEmpty()) return
    val useSegmented = inlineSegmented || (options.size in 2..3 && options.all { it.second.length <= 4 })
    if (useSegmented) {
        TvInlineSegmentedChoices(label, value, options, enabled = !busy, previewSelected = previewSelected, icon = icon, change = change)
        return
    }
    var expanded by remember { mutableStateOf(false) }
    val colors = MaterialTheme.colorScheme
    Box(Modifier.fillMaxWidth()) {
        TvSettingValue(
            label = label,
            value = options.firstOrNull { it.first == value }?.second ?: "未选择",
            enabled = !busy,
            icon = icon,
            expanded = expanded,
        ) { expanded = true }
        DropdownMenu(
            expanded = expanded,
            onDismissRequest = { expanded = false },
            shape = RoundedCornerShape(12.dp),
            containerColor = colors.surfaceContainerLow,
        ) {
            options.forEach { (key, title) ->
                val selected = key == value
                DropdownMenuItem(
                    text = {
                        Row(
                            Modifier.fillMaxWidth().widthIn(min = 140.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Text(
                                text = title,
                                style = MaterialTheme.typography.bodyMedium.copy(
                                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                                ),
                                color = if (selected) colors.primary else colors.onSurface,
                            )
                            if (selected) {
                                Spacer(Modifier.width(12.dp))
                                FilewayIcon(R.drawable.ic_check, null, Modifier.size(16.dp), tint = colors.primary)
                            }
                        }
                    },
                    onClick = {
                        expanded = false
                        if (key != value || previewSelected) change(key)
                    },
                )
            }
        }
    }
}

@Composable
internal fun TvSettingField(
    label: String,
    value: String,
    change: (String) -> Unit,
    enabled: Boolean,
    valid: Boolean,
    numeric: Boolean,
    submit: () -> Unit,
) {
    var focused by remember { mutableStateOf(false) }
    val colors = MaterialTheme.colorScheme
    val border = when {
        !valid && value.isNotEmpty() -> colors.error
        focused -> colors.primary
        else -> colors.outlineVariant
    }
    FilewaySearchField(
        value,
        change,
        label,
        modifier = Modifier.fillMaxWidth()
            .border(1.dp, border, MaterialTheme.shapes.medium)
            .onFocusChanged { focused = it.hasFocus }
            .semantics { contentDescription = label },
        enabled = enabled,
        actionIcon = R.drawable.ic_check,
        actionLabel = "保存$label",
        submitEnabled = enabled && valid,
        keyboardOptions = KeyboardOptions(
            keyboardType = if (numeric) KeyboardType.Number else KeyboardType.Text,
            imeAction = ImeAction.Go,
        ),
        submit = submit,
    )
}
