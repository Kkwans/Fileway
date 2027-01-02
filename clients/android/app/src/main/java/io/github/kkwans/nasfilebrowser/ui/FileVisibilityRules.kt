package io.github.kkwans.nasfilebrowser.ui

import android.content.Context
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import io.github.kkwans.nasfilebrowser.R
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.Locale

internal enum class FileVisibilityMode(
    val title: String,
    val subtitle: String,
    val shortTitle: String,
    val shortSummary: String,
) {
    FOLD("折叠显示（默认）", "默认收起系统/隐藏文件，可在列表内一键展开查看", "折叠显示", "收起可展开"),
    HIDE("完全隐藏", "在文件列表中不显示，需在此设置中切换后可见", "完全隐藏", "不显示隐藏"),
    SHOW_ALL("全部显示", "直接展示所有文件与目录，不做折叠或隐藏", "全部显示", "展示全部项"),
}

internal enum class RiskDisplayMode(
    val title: String,
    val subtitle: String,
    val shortTitle: String,
    val shortSummary: String,
) {
    FOLDER_OVERLAY("图标内嵌（默认）", "在文件夹图标上叠加简洁微标，无文字且不占额外空间", "图标内嵌", "内嵌微标"),
    ICON_BADGE("文字角标", "在卡片右上角显示带文字的风险角标", "文字角标", "卡片文字角标"),
    FOLDER_COLOR("文件夹颜色区分", "用黄色/红色直接着色风险目录图标（与角标二选一，不重复显示）", "文件夹着色", "着色风险目录"),
    OFF("关闭风险提示", "不在文件列表中额外显示目录风险标识", "关闭提示", "不显示标识"),
}

internal data class FilePartition<T>(val normal: List<T>, val hidden: List<T>)

internal object FileVisibilityRules {
    private const val PREFS_NAME = "fileway-file-visibility"
    private const val KEY_MODE = "system_file_mode"
    private const val KEY_FOLDER_COLOR = "folder_color_enabled"
    private const val KEY_RISK_DISPLAY_MODE = "risk_display_mode"

    private val BUILTIN_EXACT_NAMES = setOf(
        "@eadir",
        "@recycle",
        "@tmp",
        "thumbs.db",
        "desktop.ini",
        "system volume information",
        "\$recycle.bin",
        "lost+found",
        "__macosx",
    )

    private val modeFlow = MutableStateFlow(FileVisibilityMode.FOLD)
    private val folderColorFlow = MutableStateFlow(true)
    private val riskDisplayModeFlow = MutableStateFlow(RiskDisplayMode.FOLDER_OVERLAY)
    @Volatile private var loaded = false

    fun mode(context: Context): StateFlow<FileVisibilityMode> {
        ensureLoaded(context)
        return modeFlow.asStateFlow()
    }

    fun setMode(context: Context, mode: FileVisibilityMode) {
        ensureLoaded(context)
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit().putString(KEY_MODE, mode.name).apply()
        modeFlow.value = mode
    }

    fun folderColorEnabled(context: Context): StateFlow<Boolean> {
        ensureLoaded(context)
        return folderColorFlow.asStateFlow()
    }

    fun setFolderColorEnabled(context: Context, enabled: Boolean) {
        ensureLoaded(context)
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit().putBoolean(KEY_FOLDER_COLOR, enabled).apply()
        folderColorFlow.value = enabled
    }

    fun riskDisplayMode(context: Context): StateFlow<RiskDisplayMode> {
        ensureLoaded(context)
        return riskDisplayModeFlow.asStateFlow()
    }

    fun setRiskDisplayMode(context: Context, mode: RiskDisplayMode) {
        ensureLoaded(context)
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit().putString(KEY_RISK_DISPLAY_MODE, mode.name).apply()
        riskDisplayModeFlow.value = mode
    }

    fun directorySortOrder(context: Context, directoryKey: String): String? {
        return context.applicationContext
            .getSharedPreferences("fileway-dir-sort", Context.MODE_PRIVATE)
            .getString(directoryKey, null)
    }

    fun setDirectorySortOrder(context: Context, directoryKey: String, orderName: String) {
        context.applicationContext
            .getSharedPreferences("fileway-dir-sort", Context.MODE_PRIVATE)
            .edit().putString(directoryKey, orderName).apply()
    }

    private fun ensureLoaded(context: Context) {
        if (loaded) return
        synchronized(this) {
            if (loaded) return
            val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            val saved = prefs.getString(KEY_MODE, FileVisibilityMode.FOLD.name)
            modeFlow.value = FileVisibilityMode.entries.firstOrNull { it.name == saved } ?: FileVisibilityMode.FOLD
            folderColorFlow.value = prefs.getBoolean(KEY_FOLDER_COLOR, true)
            val savedRisk = prefs.getString(KEY_RISK_DISPLAY_MODE, RiskDisplayMode.FOLDER_OVERLAY.name)
            riskDisplayModeFlow.value = RiskDisplayMode.entries.firstOrNull { it.name == savedRisk } ?: RiskDisplayMode.FOLDER_OVERLAY
            loaded = true
        }
    }

    fun isSystemOrHidden(name: String): Boolean = isSystemOrHiddenName(name)

    fun isSystemOrHiddenName(name: String): Boolean {
        val trimmed = name.trim()
        if (trimmed.isEmpty()) return false
        if (trimmed.startsWith(".") || trimmed.startsWith("#")) return true
        val lower = trimmed.lowercase(Locale.ROOT)
        return lower in BUILTIN_EXACT_NAMES
    }

    fun <T> split(items: List<T>, mode: FileVisibilityMode, nameOf: (T) -> String): FilePartition<T> {
        if (mode == FileVisibilityMode.SHOW_ALL) return FilePartition(items, emptyList())
        val normal = ArrayList<T>(items.size)
        val hidden = ArrayList<T>()
        for (item in items) {
            if (isSystemOrHiddenName(nameOf(item))) hidden.add(item) else normal.add(item)
        }
        return when (mode) {
            FileVisibilityMode.HIDE -> FilePartition(normal, emptyList())
            FileVisibilityMode.FOLD -> FilePartition(normal, hidden)
            FileVisibilityMode.SHOW_ALL -> FilePartition(items, emptyList())
        }
    }

    fun <T> partition(items: List<T>, mode: FileVisibilityMode, expanded: Boolean, nameOf: (T) -> String): Pair<List<T>, Int> {
        val part = split(items, mode, nameOf)
        if (part.hidden.isEmpty()) return part.normal to 0
        return if (expanded) (part.normal + part.hidden) to part.hidden.size else part.normal to part.hidden.size
    }
}

@Composable
internal fun HiddenFilesSectionDivider(count: Int, modifier: Modifier = Modifier) {
    if (count <= 0) return
    val colors = MaterialTheme.colorScheme
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 4.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        HorizontalDivider(Modifier.weight(1f), color = colors.outlineVariant.copy(alpha = 0.65f))
        Surface(
            shape = RoundedCornerShape(999.dp),
            color = colors.surfaceContainerHigh,
            border = BorderStroke(0.5.dp, colors.outlineVariant.copy(alpha = 0.55f)),
        ) {
            Text(
                "系统与隐藏文件 · $count 项",
                modifier = Modifier.padding(horizontal = 10.dp, vertical = 3.dp),
                style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                color = colors.onSurfaceVariant,
            )
        }
        HorizontalDivider(Modifier.weight(1f), color = colors.outlineVariant.copy(alpha = 0.65f))
    }
}

@Composable
internal fun FoldedSystemFilesBar(
    foldedCount: Int,
    expanded: Boolean,
    modifier: Modifier = Modifier,
    onToggle: () -> Unit,
) {
    if (foldedCount <= 0) return
    val colors = MaterialTheme.colorScheme
    Box(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 6.dp),
        contentAlignment = Alignment.Center,
    ) {
        Surface(
            onClick = onToggle,
            shape = RoundedCornerShape(999.dp),
            color = colors.surfaceContainerLow,
            border = BorderStroke(0.5.dp, colors.outlineVariant.copy(alpha = 0.55f)),
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 14.dp, vertical = 7.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Text(
                    text = if (expanded) "收起 $foldedCount 项系统/隐藏文件" else "已折叠 $foldedCount 项系统/隐藏文件",
                    style = MaterialTheme.typography.labelMedium.copy(
                        fontWeight = FontWeight.Medium,
                        fontFeatureSettings = "tnum",
                    ),
                    color = colors.onSurfaceVariant,
                )
                FilewayIcon(
                    R.drawable.ic_expand_more,
                    null,
                    Modifier.size(16.dp).rotate(if (expanded) 180f else 0f),
                    tint = colors.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
internal fun FileVisibilitySettingsSection() {
    val context = LocalContext.current
    val mode by remember(context) { FileVisibilityRules.mode(context) }.collectAsState()
    val folderColor by remember(context) { FileVisibilityRules.folderColorEnabled(context) }.collectAsState()
    val riskMode by remember(context) { FileVisibilityRules.riskDisplayMode(context) }.collectAsState()
    val colors = MaterialTheme.colorScheme
    Column(
        modifier = Modifier.fillMaxWidth().selectableGroup(),
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        Text(
            "内置规则匹配以 . 或 # 开头的文件与常见系统目录（@eaDir、Thumbs.db 等），同时适用于远程服务器与本机文件。",
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
            style = MaterialTheme.typography.bodySmall,
            color = colors.onSurfaceVariant,
        )
        FileVisibilityMode.entries.forEach { option ->
            val selected = mode == option
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .selectable(selected = selected, role = Role.RadioButton) {
                        FileVisibilityRules.setMode(context, option)
                    }
                    .heightIn(min = 56.dp)
                    .padding(horizontal = 16.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(option.title, style = MaterialTheme.typography.bodyMedium)
                    Text(option.subtitle, style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
                }
                RadioButton(selected = selected, onClick = null)
            }
        }
        HorizontalDivider(Modifier.padding(horizontal = 16.dp, vertical = 6.dp), color = colors.outlineVariant.copy(alpha = 0.55f))
        Text(
            "目录风险标识样式（与网页端一致：中风险黄色，高风险红色）",
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp),
            style = MaterialTheme.typography.labelMedium,
            color = colors.onSurfaceVariant,
        )
        RiskDisplayMode.entries.forEach { option ->
            val selected = riskMode == option
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .selectable(selected = selected, role = Role.RadioButton) {
                        FileVisibilityRules.setRiskDisplayMode(context, option)
                    }
                    .heightIn(min = 56.dp)
                    .padding(horizontal = 16.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(option.title, style = MaterialTheme.typography.bodyMedium)
                    Text(option.subtitle, style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
                }
                RadioButton(selected = selected, onClick = null)
            }
        }
        HorizontalDivider(Modifier.padding(horizontal = 16.dp, vertical = 6.dp), color = colors.outlineVariant.copy(alpha = 0.55f))
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 56.dp)
                .padding(horizontal = 16.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text("文件夹颜色区分", style = MaterialTheme.typography.bodyMedium)
                Text("按标签颜色与目录语义类型区分普通文件夹图标颜色", style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
            }
            Switch(checked = folderColor, onCheckedChange = { FileVisibilityRules.setFolderColorEnabled(context, it) })
        }
    }
}
