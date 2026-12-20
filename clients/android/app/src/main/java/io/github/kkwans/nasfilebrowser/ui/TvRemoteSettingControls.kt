package io.github.kkwans.nasfilebrowser.ui

import android.view.HapticFeedbackConstants
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.HorizontalDivider
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.kkwans.fileway.design.R as Art
import io.github.kkwans.nasfilebrowser.R
import io.github.kkwans.nasfilebrowser.app.TvControlModel
import io.github.kkwans.nasfilebrowser.ui.designsystem.FilewayGroupedOptionRow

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
                TvRemoteChoices("触感", strength, TvRemoteStrength.entries.map { it to it.label }, false,
                    previewSelected = true, icon = Art.drawable.fileway_ic_sliders) {
                    strength = it
                    feedback.strength = it
                    view.tvRemoteHaptic(HapticFeedbackConstants.VIRTUAL_KEY)
                }
            }
            TvSettingDivider(Modifier.padding(start = 48.dp, end = 16.dp))
            TvRemoteChoices("后台自动重连", grace,
                listOf(10 to "10 分钟", 30 to "30 分钟", 60 to "60 分钟", -1 to "始终"),
                false, icon = Art.drawable.fileway_ic_link) { model.setBackgroundGraceMinutes(it) }
        }
    }
}

@Composable
internal fun TvSettingDivider(modifier: Modifier = Modifier) {
    HorizontalDivider(modifier, thickness = 0.5.dp, color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f))
}

internal class TvSettingsPane {
    var page by mutableStateOf<Page?>(null)

    class Page(val title: String, val back: () -> Unit, val canDismiss: Boolean,
        val body: @Composable ColumnScope.() -> Unit)
}

internal val LocalTvSettingsPane = staticCompositionLocalOf<TvSettingsPane?> { null }

// A standalone phone preference opens its own sheet. Inside a TV group the same
// editor replaces that sheet's body, keeping the live preference bindings in scope.
@Composable
internal fun TvSettingDetail(title: String, back: () -> Unit, canDismiss: Boolean = true,
    body: @Composable ColumnScope.() -> Unit) {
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
    label: String, value: String, enabled: Boolean, icon: Int? = null,
    expanded: Boolean? = null, open: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    Row(Modifier.fillMaxWidth().clip(MaterialTheme.shapes.small)
        .clickable(enabled = enabled, role = Role.Button, onClick = open)
        .semantics { if (expanded != null) stateDescription = if (expanded) "已展开" else "已收起" }
        .heightIn(min = if (icon != null) 56.dp else 52.dp)
        .padding(horizontal = if (icon != null) 16.dp else 0.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically) {
        if (icon != null) {
            FilewayIcon(icon, null, Modifier.size(20.dp), tint = colors.primary)
            Spacer(Modifier.width(12.dp))
        }
        Text(label, Modifier.weight(if (icon != null) 1.35f else 1f), style = MaterialTheme.typography.bodyMedium)
        Spacer(Modifier.width(8.dp))
        Text(value, Modifier.weight(1f), textAlign = TextAlign.End, style = MaterialTheme.typography.bodyMedium,
            color = if (enabled) colors.onSurfaceVariant else colors.outline)
        Spacer(Modifier.width(8.dp))
        FilewayIcon(if (expanded == true) Art.drawable.fileway_ic_expand_less else Art.drawable.fileway_ic_expand_more,
            null, Modifier.size(18.dp), tint = colors.onSurfaceVariant)
    }
}

@Composable
internal fun <T> TvRemoteChoices(
    label: String, value: T, options: List<Pair<T, String>>, busy: Boolean,
    previewSelected: Boolean = false, icon: Int? = null, change: (T) -> Unit,
) {
    if (options.isEmpty()) return
    var open by rememberSaveable { mutableStateOf(false) }
    TvSettingValue(label, options.firstOrNull { it.first == value }?.second ?: "未选择", !busy, icon) { open = true }
    if (open) TvSettingDetail(label, { open = false }) {
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(bottom = 12.dp)
            .clip(MaterialTheme.shapes.medium).selectableGroup()) {
            options.forEachIndexed { index, (key, title) ->
                FilewayGroupedOptionRow(title, selected = key == value, enabled = !busy,
                    showDivider = index < options.lastIndex) {
                    if (key != value || previewSelected) change(key)
                    open = false
                }
            }
        }
    }
}

@Composable
internal fun TvSettingField(
    label: String, value: String, change: (String) -> Unit, enabled: Boolean,
    valid: Boolean, numeric: Boolean, submit: () -> Unit,
) {
    var focused by remember { mutableStateOf(false) }
    val colors = MaterialTheme.colorScheme
    val border = when {
        !valid && value.isNotEmpty() -> colors.error
        focused -> colors.primary
        else -> colors.outlineVariant
    }
    FilewaySearchField(value, change, label, modifier = Modifier.fillMaxWidth()
        .border(1.dp, border, MaterialTheme.shapes.medium).onFocusChanged { focused = it.hasFocus }
        .semantics { contentDescription = label },
        enabled = enabled, actionIcon = R.drawable.ic_check, actionLabel = "保存$label",
        submitEnabled = enabled && valid, keyboardOptions = KeyboardOptions(
            keyboardType = if (numeric) KeyboardType.Number else KeyboardType.Text, imeAction = ImeAction.Go,
        ), submit = submit)
}
