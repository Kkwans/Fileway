package io.github.kkwans.fileway.tv.medialibrary

import androidx.compose.foundation.background
import androidx.compose.foundation.shape.RoundedCornerShape
import io.github.kkwans.fileway.tv.LocalTvLayout
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.FlowRowScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.tv.material3.Text
import io.github.kkwans.fileway.tv.*
import io.github.kkwans.fileway.tv.TvRemoteDialogKeys
import io.github.kkwans.nasfilebrowser.data.MediaCatalogFacetFilter
import io.github.kkwans.nasfilebrowser.data.MediaCatalogFilterPresets
import java.time.Year

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun TvMediaFilterDialog(
    filter: MediaCatalogFacetFilter,
    onDismiss: () -> Unit,
    onApply: (MediaCatalogFacetFilter) -> Unit,
) {
    val colors = LocalMediaColors.current
    val interactive = LocalTvInteractive.current
    var draft by remember(filter) { mutableStateOf(filter) }
    val firstFocus = remember { FocusRequester() }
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
    val layout = LocalTvLayout.current
    val overlaySpec = LocalTvDisplay.current.resolvedOverlaySpec()
    Dialog(onDismissRequest = { if (interactive) onDismiss() }, properties = DialogProperties(
        usePlatformDefaultWidth = false, dismissOnClickOutside = false)) {
        TvApplyDialogBlur(overlaySpec.blurDp)
        if (interactive) TvRemoteDialogKeys(onDismiss)
        LaunchedEffect(interactive) { if (interactive) withFrameNanos { firstFocus.requestFocus() } }
        Box(Modifier.fillMaxSize().background(Color(0xFF03090C).copy(alpha = overlaySpec.scrimAlpha)).padding(horizontal = layout.horizontal, vertical = layout.vertical), contentAlignment = Alignment.Center) {
            Column(
                Modifier.widthIn(max = 760.dp).heightIn(max = 620.dp)
                    .tvOverlayGlassSurface(colors.surface, RoundedCornerShape(19.dp), overlaySpec).padding(22.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                Text("筛选影视", style = MediaType.sectionTitle, color = colors.text)
                Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    FilterGroup("类型") {
                        MediaCatalogFilterPresets.genres.forEachIndexed { index, option ->
                            CinemaChip(
                                option.label,
                                { draft = draft.copy(genre = option.value.takeUnless { it == draft.genre }) },
                                if (index == 0) Modifier.focusRequester(firstFocus) else Modifier,
                                selected = draft.genre == option.value,
                            )
                        }
                    }
                    FilterGroup("地区") {
                        MediaCatalogFilterPresets.countries.forEach { option ->
                            CinemaChip(
                                option.label,
                                { draft = draft.copy(country = option.value.takeUnless { it == draft.country }) },
                                selected = draft.country == option.value,
                            )
                        }
                    }
                    FilterGroup("年份") {
                        years.forEach { (label, from, to) ->
                            CinemaChip(
                                label,
                                { draft = draft.copy(yearFrom = from, yearTo = to) },
                                selected = draft.yearFrom == from && draft.yearTo == to,
                            )
                        }
                    }
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    MediaQuietAction("取消", onDismiss, Modifier.weight(1f))
                    MediaQuietAction("重置", { onApply(MediaCatalogFacetFilter()) }, Modifier.weight(1f))
                    MediaAction("应用", { onApply(draft) }, Modifier.weight(1f), primary = true)
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun FilterGroup(title: String, content: @Composable FlowRowScope.() -> Unit) {
    val colors = LocalMediaColors.current
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(title, style = MediaType.secondary, color = colors.secondary)
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
            content = content,
        )
    }
}
