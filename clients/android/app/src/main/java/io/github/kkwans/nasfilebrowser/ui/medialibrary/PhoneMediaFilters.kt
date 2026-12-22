package io.github.kkwans.nasfilebrowser.ui.medialibrary

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.FlowRowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import io.github.kkwans.nasfilebrowser.ui.FilewayAlertDialog
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import io.github.kkwans.nasfilebrowser.data.MediaCatalogFacetFilter
import io.github.kkwans.nasfilebrowser.data.MediaCatalogFilterPresets
import java.time.Year

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun PhoneMediaFilterDialog(
    filter: MediaCatalogFacetFilter,
    onDismiss: () -> Unit,
    onApply: (MediaCatalogFacetFilter) -> Unit,
) {
    var draft by remember(filter) { mutableStateOf(filter) }
    val currentYear = Year.now().value
    val decade = currentYear / 10 * 10
    val years = buildList {
        add(Triple("不限", null, null))
        add(Triple("${decade}年代", decade, currentYear))
        for (offset in 1..5) {
            val start = decade - offset * 10
            add(Triple("${start}年代", start, start + 9))
        }
        add(Triple("更早", 1800, decade - 51))
    }
    FilewayAlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("筛选影视") },
        text = {
            Column(
                Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                FilterGroup("类型") {
                    MediaCatalogFilterPresets.genres.forEach { option ->
                        FilterChip(
                            selected = draft.genre == option.value,
                            onClick = { draft = draft.copy(genre = option.value.takeUnless { it == draft.genre }) },
                            label = { Text(option.label) },
                            modifier = Modifier.heightIn(min = 48.dp),
                        )
                    }
                }
                FilterGroup("地区") {
                    MediaCatalogFilterPresets.countries.forEach { option ->
                        FilterChip(
                            selected = draft.country == option.value,
                            onClick = { draft = draft.copy(country = option.value.takeUnless { it == draft.country }) },
                            label = { Text(option.label) },
                            modifier = Modifier.heightIn(min = 48.dp),
                        )
                    }
                }
                FilterGroup("年份") {
                    years.forEach { (label, from, to) ->
                        FilterChip(
                            selected = draft.yearFrom == from && draft.yearTo == to,
                            onClick = { draft = draft.copy(yearFrom = from, yearTo = to) },
                            label = { Text(label) },
                            modifier = Modifier.heightIn(min = 48.dp),
                        )
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { onApply(draft) }) { Text("应用") }
        },
        dismissButton = {
            TextButton(onClick = { onApply(MediaCatalogFacetFilter()) }) { Text("重置") }
        },
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun FilterGroup(title: String, content: @Composable FlowRowScope.() -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(title, style = MaterialTheme.typography.titleSmall)
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
            content = content,
        )
    }
}

internal fun phoneMediaFacetSummary(filter: MediaCatalogFacetFilter): String? {
    if (!filter.active) return null
    return buildList {
        filter.genre?.let { add("类型：$it") }
        filter.country?.let { value ->
            val label = MediaCatalogFilterPresets.countries.firstOrNull { it.value == value }?.label ?: value
            add("地区：$label")
        }
        if (filter.yearFrom != null || filter.yearTo != null) {
            add("年份：${filter.yearFrom ?: "不限"}–${filter.yearTo ?: "不限"}")
        }
    }.joinToString(" · ")
}
