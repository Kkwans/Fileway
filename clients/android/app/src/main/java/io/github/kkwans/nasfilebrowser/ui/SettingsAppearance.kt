package io.github.kkwans.nasfilebrowser.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.kkwans.nasfilebrowser.R
import io.github.kkwans.nasfilebrowser.app.ClientModel
import io.github.kkwans.nasfilebrowser.data.AppFontScalePreference
import io.github.kkwans.nasfilebrowser.data.AppSkin
import io.github.kkwans.nasfilebrowser.data.AppSkinPreference
import io.github.kkwans.nasfilebrowser.data.AppTheme
import io.github.kkwans.nasfilebrowser.data.MediaTabIconPreference
import io.github.kkwans.nasfilebrowser.data.MediaTabIconStyle
import io.github.kkwans.nasfilebrowser.ui.adaptive.LocalTabletLayoutConfig
import io.github.kkwans.nasfilebrowser.ui.adaptive.TabletContentDensity
import io.github.kkwans.nasfilebrowser.ui.adaptive.TabletLayoutPreferences
import io.github.kkwans.nasfilebrowser.ui.designsystem.FilewayTheme
import io.github.kkwans.nasfilebrowser.ui.designsystem.colors
import io.github.kkwans.nasfilebrowser.ui.designsystem.shapes
import io.github.kkwans.nasfilebrowser.ui.medialibrary.MediaCenterThemeMode
import io.github.kkwans.nasfilebrowser.ui.medialibrary.MediaThemePreference

@Composable
internal fun AppearanceThemeSettingsGroup(model: ClientModel) {
    val context = LocalContext.current
    val appearance by model.appearance.state.collectAsStateWithLifecycle()
    val media by remember(context) { MediaThemePreference.observe(context) }.collectAsStateWithLifecycle()
    val colors = MaterialTheme.colorScheme
    SettingsGroup("主题与皮肤") {
        Column(
            Modifier.fillMaxWidth().padding(horizontal = 16.dp).padding(top = 4.dp, bottom = 16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            SkinPicker()
            HorizontalDivider(color = colors.outlineVariant)
            ModePicker(
                title = "界面模式",
                options = AppTheme.entries,
                current = appearance.theme,
                enabled = appearance.loaded && !appearance.saving,
                label = {
                    when (it) {
                        AppTheme.SYSTEM -> "跟随系统"
                        AppTheme.LIGHT -> "浅色"
                        AppTheme.DARK -> "深色"
                    }
                },
                change = model.appearance::save,
            )
            appearance.error?.let { message ->
                Text(message, color = colors.error, style = MaterialTheme.typography.bodySmall)
                if (!appearance.loaded) FilewayTextButton(onClick = model.appearance::reload) { Text("重试读取") }
            }
            ModePicker(
                title = "影视中心主题",
                options = MediaCenterThemeMode.entries,
                current = media,
                label = { it.label },
                change = { MediaThemePreference.set(context, it) },
            )
            HorizontalDivider(color = colors.outlineVariant)
            MediaTabIconPicker()
        }
    }
}

@Composable
private fun MediaTabIconPicker() {
    val context = LocalContext.current
    val current by remember(context) { MediaTabIconPreference.observe(context) }.collectAsStateWithLifecycle()
    val colors = MaterialTheme.colorScheme
    val light = colors.surface.luminance() > 0.5f
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text("影视导航图标", style = MaterialTheme.typography.titleMedium)
        Row(
            Modifier.fillMaxWidth().selectableGroup(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            MediaTabIconStyle.entries.forEach { style ->
                val selected = style == current
                Surface(
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 66.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .selectable(selected = selected, role = Role.RadioButton) {
                            MediaTabIconPreference.set(context, style)
                        },
                    shape = RoundedCornerShape(12.dp),
                    color = if (selected) colors.primary.copy(alpha = if (light) 0.09f else 0.16f)
                    else colors.surfaceContainerHighest.copy(alpha = if (light) 0.45f else 0.35f),
                    border = BorderStroke(
                        if (selected) 1.dp else 0.5.dp,
                        if (selected) colors.primary.copy(alpha = 0.65f) else colors.outlineVariant.copy(alpha = 0.45f),
                    ),
                ) {
                    Column(
                        Modifier.fillMaxWidth().padding(vertical = 10.dp, horizontal = 4.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(5.dp, Alignment.CenterVertically),
                    ) {
                        FilewayIcon(
                            style.drawableRes,
                            null,
                            Modifier.size(22.dp),
                            tint = if (selected) colors.primary else colors.onSurfaceVariant,
                        )
                        Text(
                            style.label,
                            style = MaterialTheme.typography.labelSmall.copy(
                                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                            ),
                            color = if (selected) colors.primary else colors.onSurfaceVariant,
                            maxLines = 1,
                        )
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun AppearanceReadingAndDensityGroup(showDensityControl: Boolean) {
    val context = LocalContext.current
    val fontScale by remember(context) { AppFontScalePreference.observe(context) }.collectAsStateWithLifecycle()
    val layoutConfig = LocalTabletLayoutConfig.current
    val colors = MaterialTheme.colorScheme
    val normalizedScale = AppFontScalePreference.normalize(fontScale)

    SettingsGroup("文字与布局") {
        Column(
            Modifier.fillMaxWidth().padding(horizontal = 16.dp).padding(top = 8.dp, bottom = 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                itemVerticalAlignment = Alignment.CenterVertically,
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text("界面字号", style = MaterialTheme.typography.titleMedium)
                    Surface(
                        color = colors.primaryContainer,
                        shape = MaterialTheme.shapes.extraSmall,
                    ) {
                        Text(
                            AppFontScalePreference.label(normalizedScale),
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
                            style = FilewayTheme.text.numeric,
                            color = colors.onPrimaryContainer,
                        )
                    }
                }
                FilewayTextButton(
                    enabled = normalizedScale != AppFontScalePreference.DEFAULT,
                    onClick = { AppFontScalePreference.set(context, AppFontScalePreference.DEFAULT) },
                ) { Text("恢复默认") }
            }

            Surface(
                modifier = Modifier.fillMaxWidth(),
                color = colors.surfaceContainerLow,
                shape = MaterialTheme.shapes.small,
                border = BorderStroke(1.dp, colors.outlineVariant.copy(alpha = 0.65f)),
            ) {
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Box(
                        Modifier.size(36.dp).background(colors.primaryContainer, MaterialTheme.shapes.extraSmall),
                        contentAlignment = Alignment.Center,
                    ) {
                        FilewayIcon(R.drawable.ic_file_video_clean, null, Modifier.size(20.dp), tint = colors.primary)
                    }
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text("年度旅行影像合集.mp4", style = FilewayTheme.text.fileName, color = colors.onSurface)
                        Text("2.4 GB · 刚刚更新", style = FilewayTheme.text.metadata, color = colors.onSurfaceVariant)
                    }
                }
            }

            Column {
                io.github.kkwans.nasfilebrowser.ui.designsystem.FilewaySlider(
                    value = normalizedScale,
                    onValueChange = { AppFontScalePreference.set(context, it) },
                    valueRange = AppFontScalePreference.MIN..AppFontScalePreference.MAX,
                    steps = 7,
                    modifier = Modifier.fillMaxWidth(),
                )
                Box(Modifier.fillMaxWidth()) {
                    Text(
                        "90%",
                        modifier = Modifier.align(Alignment.CenterStart),
                        style = MaterialTheme.typography.labelSmall,
                        color = colors.onSurfaceVariant,
                    )
                    Text(
                        "100% 标准",
                        modifier = Modifier.align(androidx.compose.ui.BiasAlignment(-0.5f, 0f)),
                        style = MaterialTheme.typography.labelSmall.copy(
                            fontWeight = if (normalizedScale == AppFontScalePreference.DEFAULT) FontWeight.SemiBold else FontWeight.Normal,
                        ),
                        color = if (normalizedScale == AppFontScalePreference.DEFAULT) colors.primary else colors.onSurfaceVariant,
                    )
                    Text(
                        "130%",
                        modifier = Modifier.align(Alignment.CenterEnd),
                        style = MaterialTheme.typography.labelSmall,
                        color = colors.onSurfaceVariant,
                    )
                }
            }

            if (showDensityControl) {
                HorizontalDivider(color = colors.outlineVariant)
                ModePicker(
                    title = "文件列表与网格密度",
                    options = TabletContentDensity.entries,
                    current = layoutConfig.density,
                    label = { it.label },
                    change = { chosen -> TabletLayoutPreferences.update(context) { it.copy(density = chosen) } },
                )
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SkinPicker() {
    val context = LocalContext.current
    val current = FilewayTheme.skin
    val dark = MaterialTheme.colorScheme.background.luminance() <= .5f
    var undo by rememberSaveable { mutableStateOf<AppSkin?>(null) }
    fun choose(skin: AppSkin) {
        if (current == skin) return
        undo = current
        AppSkinPreference.set(context, skin)
    }

    Column {
        FlowRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            itemVerticalAlignment = Alignment.CenterVertically,
        ) {
            Text("应用皮肤", style = MaterialTheme.typography.titleMedium)
            FlowRow {
                FilewayTextButton(
                    enabled = undo != null,
                    onClick = {
                        undo?.let { AppSkinPreference.set(context, it) }
                        undo = null
                    },
                ) { Text("撤销") }
                FilewayTextButton(enabled = current != AppSkin.BLUE, onClick = { choose(AppSkin.BLUE) }) {
                    Text("恢复默认")
                }
            }
        }
        BoxWithConstraints(Modifier.fillMaxWidth().selectableGroup()) {
            val minTile = 76.dp + 44.dp * LocalDensity.current.fontScale
            val columns = when {
                maxWidth >= minTile * 4 + 24.dp -> 4
                maxWidth >= minTile * 2 + 8.dp -> 2
                else -> 1
            }
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                AppSkin.entries.chunked(columns).forEach { row ->
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        row.forEach { skin ->
                            SkinPreview(skin, dark, current == skin, Modifier.weight(1f)) { choose(skin) }
                        }
                    }
                }
            }
        }
    }
}

/** The miniature uses the same surfaces, selection, shape and ink as the applied skin. */
@Composable
private fun SkinPreview(skin: AppSkin, dark: Boolean, selected: Boolean, modifier: Modifier, onClick: () -> Unit) {
    val colors = skin.colors(dark)
    val shape = skin.shapes.small
    Surface(
        modifier = modifier.clip(shape).selectable(selected, role = Role.RadioButton, onClick = onClick),
        color = colors.background,
        shape = shape,
        border = if (selected) BorderStroke(2.dp, colors.primary) else BorderStroke(1.dp, colors.outlineVariant),
    ) {
        Column(Modifier.padding(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(
                Modifier.fillMaxWidth().background(colors.surface, skin.shapes.extraSmall).padding(8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Box(
                    Modifier.size(32.dp).background(colors.primaryContainer, RoundedCornerShape(8.dp)),
                    contentAlignment = Alignment.Center,
                ) {
                    FilewayIcon(R.drawable.ic_folder, null, Modifier.size(20.dp), tint = colors.primary)
                }
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Box(Modifier.fillMaxWidth(.88f).height(5.dp).background(colors.primary, CircleShape))
                    Box(Modifier.fillMaxWidth(.6f).height(4.dp).background(colors.outlineVariant, CircleShape))
                }
            }
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    skin.label, Modifier.weight(1f), style = MaterialTheme.typography.labelLarge,
                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                    color = if (selected) colors.primary else colors.onBackground,
                )
                if (selected) FilewayIcon(
                    R.drawable.ic_check, null, Modifier.size(20.dp).background(colors.primary, CircleShape).padding(2.dp),
                    tint = colors.onPrimary,
                )
            }
        }
    }
}

@Composable
private fun <T> ModePicker(
    title: String,
    options: List<T>,
    current: T,
    enabled: Boolean = true,
    label: (T) -> String,
    change: (T) -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val shape = MaterialTheme.shapes.small
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(title, style = MaterialTheme.typography.titleMedium)
        BoxWithConstraints(Modifier.fillMaxWidth().selectableGroup()) {
            val stacked = maxWidth < (24.dp + 56.dp * LocalDensity.current.fontScale) * options.size + 16.dp
            val option: @Composable (T, Modifier) -> Unit = { value, modifier ->
                val selected = value == current
                val ink = if (selected) colors.onPrimaryContainer else colors.onSurface
                Row(
                    modifier.clip(shape).background(if (selected) colors.primaryContainer else colors.surfaceContainerLow)
                        .then(if (selected) Modifier.border(1.dp, colors.primary, shape) else Modifier)
                        .selectable(selected, enabled, role = Role.RadioButton) { change(value) }
                        .heightIn(min = 48.dp).padding(horizontal = 8.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = if (stacked) Arrangement.SpaceBetween else Arrangement.Center,
                ) {
                    Text(
                        label(value), modifier = if (stacked) Modifier.weight(1f) else Modifier,
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium, color = ink,
                    )
                    if (stacked && selected) FilewayIcon(R.drawable.ic_check, null, Modifier.size(20.dp), tint = ink)
                }
            }
            if (stacked) {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    options.forEach { option(it, Modifier.fillMaxWidth()) }
                }
            } else {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    options.forEach { option(it, Modifier.weight(1f)) }
                }
            }
        }
    }
}
