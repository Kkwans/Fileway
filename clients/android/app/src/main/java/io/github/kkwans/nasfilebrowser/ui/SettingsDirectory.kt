package io.github.kkwans.nasfilebrowser.ui

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.kkwans.nasfilebrowser.BuildConfig
import io.github.kkwans.nasfilebrowser.R
import io.github.kkwans.nasfilebrowser.app.ClientModel
import io.github.kkwans.nasfilebrowser.app.ClientState
import io.github.kkwans.nasfilebrowser.data.AppFontScalePreference
import io.github.kkwans.nasfilebrowser.data.ConnectionMode
import io.github.kkwans.nasfilebrowser.data.ReducedMotionPreference
import io.github.kkwans.nasfilebrowser.ui.designsystem.FilewayRadius
import io.github.kkwans.nasfilebrowser.ui.designsystem.FilewayTheme
import io.github.kkwans.nasfilebrowser.ui.medialibrary.MediaThemePreference

@Composable
internal fun SettingsDirectory(
    model: ClientModel,
    state: ClientState,
    catalog: SettingsCatalog,
    selected: SettingsCategory?,
    scroll: ScrollState,
    restoreFocus: String?,
    onSelect: (String) -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val sidebar = selected != null
    val keyboard = LocalInputModeManager.current.inputMode == InputMode.Keyboard
    val target = remember { FocusRequester() }
    val focus = if (keyboard) catalog.resolve(restoreFocus) else null
    LaunchedEffect(focus) {
        if (focus != null) target.requestFocus()
    }
    val gutter = if (sidebar) 12.dp else 16.dp
    Column(
        Modifier.fillMaxSize().semantics { contentDescription = "设置分类" }
            .verticalScroll(scroll).padding(start = gutter, end = gutter, top = 12.dp, bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(if (sidebar) 4.dp else 20.dp),
    ) {
        if (sidebar) {
            Column(Modifier.selectableGroup(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                catalog.categories.forEach { category ->
                    val active = category == selected
                    val shape = MaterialTheme.shapes.small
                    DirectoryRow(
                        title = category.title, icon = category.icon, selected = active, arrow = false,
                        modifier = Modifier.clip(shape)
                            .background(if (active) colors.primaryContainer else Color.Transparent)
                            .selectable(active, role = Role.Tab) { onSelect(category.key) },
                    )
                }
            }
            HorizontalDivider(Modifier.padding(horizontal = 12.dp, vertical = 8.dp), color = colors.outlineVariant)
            DirectoryRow(
                title = "检查更新", icon = R.drawable.ic_update,
                modifier = Modifier.clip(RoundedCornerShape(FilewayRadius.medium))
                    .clickable(role = Role.Button, onClick = model::openUpdates),
            )
        } else {
            catalog.categories.groupBy { it.group }.forEach { (group, entries) ->
                SettingsGroup(if (entries == listOf(SettingsCategory.ABOUT)) "应用" else group) {
                    entries.forEachIndexed { index, category ->
                        if (index > 0) {
                            HorizontalDivider(
                                Modifier.padding(start = 52.dp), thickness = .5.dp,
                                color = colors.outlineVariant.copy(alpha = .65f),
                            )
                        }
                        DirectoryRow(
                            title = category.title,
                            icon = category.icon,
                            summary = categorySummary(category, model, state, catalog.managementInAccount),
                            modifier = (if (focus == category) Modifier.focusRequester(target) else Modifier)
                                .clickable(role = Role.Button) { onSelect(category.key) },
                        )
                    }
                }
            }
        }
        if (!sidebar) state.error?.let { Text(it, color = colors.error) }
    }
}

@Composable
private fun DirectoryRow(
    title: String,
    icon: Int,
    modifier: Modifier,
    selected: Boolean = false,
    arrow: Boolean = true,
    summary: String? = null,
) {
    val colors = MaterialTheme.colorScheme
    Row(
        modifier.fillMaxWidth().heightIn(min = if (summary != null) 68.dp else 52.dp)
            .padding(horizontal = if (summary != null) 16.dp else 12.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        FilewayIcon(icon, null, Modifier.size(24.dp), tint = colors.primary)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(
                title, style = MaterialTheme.typography.titleMedium,
                fontWeight = if (summary != null || selected) FontWeight.SemiBold else FontWeight.Medium,
                color = if (selected) colors.onPrimaryContainer else colors.onSurface,
            )
            if (summary != null) Text(summary, style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
        }
        if (arrow) FilewayIcon(R.drawable.ic_chevron_right, null, Modifier.size(18.dp), tint = colors.onSurfaceVariant.copy(alpha = 0.55f))
    }
}

@Composable
private fun categorySummary(
    category: SettingsCategory,
    model: ClientModel,
    state: ClientState,
    managementInAccount: Boolean,
): String {
    val context = LocalContext.current
    return when (category) {
        SettingsCategory.ACCOUNT -> {
            val network by model.networkState.collectAsStateWithLifecycle()
            val connection = when {
                !state.connected -> "未连接服务器"
                (state.activeTransport ?: state.profile?.network) == ConnectionMode.TAILNET -> "Tailscale 连接"
                else -> "内网直连"
            }
            if (managementInAccount) "$connection · 服务器命令" else "$connection · Tailscale ${network.label}"
        }
        SettingsCategory.APPEARANCE -> {
            val appearance by model.appearance.state.collectAsStateWithLifecycle()
            val media by remember(context) { MediaThemePreference.observe(context) }.collectAsStateWithLifecycle()
            val fontScale by remember(context) { AppFontScalePreference.observe(context) }.collectAsStateWithLifecycle()
            val reducedMotion by remember(context) { ReducedMotionPreference.observe(context) }.collectAsStateWithLifecycle()
            if (appearance.loaded) {
                buildString {
                    append("${FilewayTheme.skin.label} · ${appearance.theme.label()} · 影视${media.label}")
                    val normalized = AppFontScalePreference.normalize(fontScale)
                    if (normalized != AppFontScalePreference.DEFAULT) {
                        append(" · 字号 ${AppFontScalePreference.label(normalized)}")
                    }
                    if (reducedMotion) append(" · 减少动效")
                }
            } else "皮肤、布局与返回手势"
        }
        SettingsCategory.FILES -> {
            val mode by remember(context) { FileVisibilityRules.mode(context) }.collectAsStateWithLifecycle()
            val risk by remember(context) { FileVisibilityRules.riskDisplayMode(context) }.collectAsStateWithLifecycle()
            "隐藏文件${mode.shortTitle} · 风险${risk.shortTitle}"
        }
        SettingsCategory.PLAYBACK -> {
            val hud by model.playbackPreferences.hudSettings.collectAsStateWithLifecycle()
            "网速${hud.speedMode.label} · 时间${hud.clockMode.label}"
        }
        SettingsCategory.CACHE -> {
            val cache by model.cache.state.collectAsStateWithLifecycle()
            if (cache.loading || cache.error != null) "图片、缩略图与播放缓存"
            else "图片、缩略图与播放 · 已用 ${readableSize(cache.images + cache.thumbnails + cache.playback)}"
        }
        SettingsCategory.ADMIN -> if (state.permissions.execute) "用户、全局设置与服务器命令" else "用户管理与全局设置"
        SettingsCategory.ABOUT -> "${BuildConfig.VERSION_NAME} · 开源许可与项目主页"
    }
}
