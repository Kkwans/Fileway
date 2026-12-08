package io.github.kkwans.nasfilebrowser.ui.medialibrary

import androidx.compose.foundation.border
import androidx.compose.foundation.background
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import io.github.kkwans.nasfilebrowser.data.*
import io.github.kkwans.nasfilebrowser.ui.FileOperationSheet
import io.github.kkwans.nasfilebrowser.ui.medialibrary.PhoneMediaIcon as FilewayIcon
import io.github.kkwans.fileway.design.R as Art
import java.time.Year

@Composable
internal fun PhoneMediaInlineFilters(
    value: PhoneMediaBrowseSelection,
    capabilities: MediaCatalogQueryCapabilities?,
    facets: MediaCatalogFacets?,
    loading: Boolean,
    problem: MediaProblem?,
    onRetry: () -> Unit,
    onChange: (PhoneMediaBrowseSelection) -> Unit,
) {
    val extended = capabilities?.filters.orEmpty()
    val horizontalInset = if (io.github.kkwans.nasfilebrowser.ui.adaptive.LocalFilewayWindowLayout.current.useNavigationRail) {
        PhoneMediaSpace.gutterTablet
    } else {
        PhoneMediaSpace.gutterPhone
    }
    Column(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surfaceContainerLow.copy(alpha = 0.55f))
        .heightIn(max = 320.dp).verticalScroll(rememberScrollState())
        .padding(horizontal = horizontalInset, vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        if ("identificationSource" in extended) MediaFilterRow("状态", listOf(
            null to "全部", "nfo" to "NFO 识别", "tmdb" to "TMDB 识别", "unmatched" to "未识别"),
            when (value.identificationSource) { MediaCatalogIdentificationSource.NFO -> "nfo"; MediaCatalogIdentificationSource.TMDB -> "tmdb"
                MediaCatalogIdentificationSource.UNMATCHED -> "unmatched"; null -> null }) { id ->
            onChange(value.copy(identificationSource = when (id) { "nfo" -> MediaCatalogIdentificationSource.NFO
                "tmdb" -> MediaCatalogIdentificationSource.TMDB; "unmatched" -> MediaCatalogIdentificationSource.UNMATCHED; else -> null }))
        }
        if ("watchState" in extended) MediaFilterRow("进度", listOf(null to "全部", "unwatched" to "未观看",
            "in_progress" to "观看中", "watched" to "已观看"), value.watchState?.name) { id ->
            onChange(value.copy(watchState = when (id) { "unwatched" -> MediaCatalogWatchState.UNWATCHED
                "in_progress" -> MediaCatalogWatchState.IN_PROGRESS; "watched" -> MediaCatalogWatchState.WATCHED; else -> null }))
        }
        MediaFilterRow("风格", listOf(null to "全部") + facets?.genres.orEmpty().map { it.id to localizeMediaGenreLabel(it.label) }.distinctBy { it.second }, value.facets.genre) {
            onChange(value.copy(facets = value.facets.copy(genre = it)))
        }
        val countryOptions = facets?.countries.orEmpty()
            .map { it.id to localizeMediaCountryLabel(it.label) }
            .distinctBy { it.second }
            .ifEmpty {
                listOf("CN" to "中国大陆", "HK" to "中国香港", "TW" to "中国台湾", "US" to "美国", "JP" to "日本", "KR" to "韩国", "GB" to "英国", "FR" to "法国")
            }
        MediaFilterRow("地区", listOf(null to "全部") + countryOptions, value.facets.country) {
            onChange(value.copy(facets = value.facets.copy(country = it)))
        }
        val year = Year.now().value.coerceIn(1800, 2199)
        val years = listOf(null to "全部") + (year downTo (year - 10).coerceAtLeast(1800)).map { it.toString() to it.toString() } + listOf("earlier" to "更早")
        MediaFilterRow("上映日期", years, if (value.facets.yearFrom == 1800) "earlier" else value.facets.yearFrom?.toString()) { id ->
            onChange(value.copy(facets = value.facets.copy(
                yearFrom = if (id == "earlier") 1800 else id?.toInt(),
                yearTo = if (id == "earlier") year - 11 else id?.toInt())))
        }
        MediaFilterRow("类型", listOf(null to "全部", "movie" to "电影", "series" to "剧集"),
            value.kind.takeUnless { it == "all" }) { id ->
            onChange(value.copy(kind = id ?: "all", sort = value.sort.takeUnless { it == MediaCatalogSort.UPDATED && id != "series" } ?: MediaCatalogSort.NEWEST))
        }
        if (loading) PhoneDetailLoading("正在读取可见筛选选项")
        problem?.let { MediaProblemCard(it, onRetry) }
        if (facets?.hasMore == true && !loading) TextButton(onRetry) { Text("继续准备筛选选项") }
        if (value.filtered) TextButton({ onChange(value.clearFilters()) }, Modifier.heightIn(min = 48.dp)) { Text("清除筛选") }
    }
}

@Composable private fun MediaFilterRow(label: String, options: List<Pair<String?, String>>, selectedId: String?, onSelect: (String?) -> Unit) {
    Row(Modifier.fillMaxWidth().heightIn(min = 40.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.width(60.dp), style = PhoneMediaType.badge, color = MaterialTheme.colorScheme.onSurfaceVariant)
        LazyRow(Modifier.weight(1f).selectableGroup(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            items(options, key = { it.first ?: "all" }) { (id, text) ->
                val checked = id == selectedId || id != null && id.uppercase() == selectedId
                Surface(
                    color = if (checked) MaterialTheme.colorScheme.primaryContainer else androidx.compose.ui.graphics.Color.Transparent,
                    shape = RoundedCornerShape(PhoneMediaRadius.chip),
                ) {
                    Box(Modifier.heightIn(min = 34.dp).selectable(checked, role = Role.RadioButton, onClick = { onSelect(id) })
                        .padding(horizontal = 11.dp, vertical = 6.dp), contentAlignment = Alignment.Center) {
                        Text(text, style = PhoneMediaType.secondary.copy(fontWeight = if (checked) androidx.compose.ui.text.font.FontWeight.Medium else androidx.compose.ui.text.font.FontWeight.Normal),
                            color = if (checked) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
        }
    }
}

@Composable internal fun PhoneMediaViewSortSheet(state: PhoneMediaHomeState, onDismiss: () -> Unit, onAction: (PhoneMediaAction) -> Unit) {
    val supported = phoneMediaCatalogSortOptions(state.selectedCategory ?: "all", state.queryCapabilities)
    FileOperationSheet("视图与排序", onDismiss) {
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            Text("视图", style = PhoneMediaType.secondary, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                MediaSortOption("标准", Art.drawable.fileway_ic_layout_cover, state.view == PhoneMediaView.POSTERS,
                    Modifier.weight(1f)) { onAction(PhoneMediaAction.SetView(PhoneMediaView.POSTERS)) }
                MediaSortOption("图文", Art.drawable.fileway_ic_layout_list, state.view == PhoneMediaView.DETAILS,
                    Modifier.weight(1f)) { onAction(PhoneMediaAction.SetView(PhoneMediaView.DETAILS)) }
            }
            Text("排序", style = PhoneMediaType.secondary, color = MaterialTheme.colorScheme.onSurfaceVariant)
            val choices = listOf(MediaCatalogSort.TITLE, MediaCatalogSort.RELEASED, MediaCatalogSort.NEWEST, MediaCatalogSort.RATING) +
                listOf(MediaCatalogSort.ID, MediaCatalogSort.UPDATED).filter { it in supported }
            choices.chunked(2).forEach { row ->
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    row.forEach { sort ->
                        MediaSortOption(phoneMediaCatalogSortLabel(sort), Art.drawable.fileway_ic_sort, state.catalogSort == sort,
                            Modifier.weight(1f), enabled = sort in supported) { onAction(PhoneMediaAction.Sort(sort)) }
                    }
                    if (row.size == 1) Spacer(Modifier.weight(1f))
                }
            }
            if (state.queryCapabilities == null) Text("灰色排序项需要服务器支持全库查询。当前条件会继续保留。",
                style = PhoneMediaType.secondary, color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (state.selection.sort in setOf(MediaCatalogSort.TITLE, MediaCatalogSort.RELEASED, MediaCatalogSort.RATING)) {
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    MediaCatalogDirection.entries.forEach { direction ->
                        MediaSortOption(if (direction == MediaCatalogDirection.ASC) "升序" else "降序", Art.drawable.fileway_ic_sort,
                            state.selection.direction == direction, Modifier.weight(1f)) {
                            onAction(PhoneMediaAction.BrowseSelection(state.selection.copy(direction = direction)))
                        }
                    }
                }
            }
            Spacer(Modifier.height(8.dp))
        }
    }
}

@Composable private fun MediaSortOption(label: String, icon: Int, checked: Boolean, modifier: Modifier, enabled: Boolean = true, onClick: () -> Unit) {
    val color = if (checked) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface
    val shape = RoundedCornerShape(PhoneMediaRadius.card)
    Surface(onClick, modifier.heightIn(min = 58.dp).semantics { selected = checked }
        .border(if (checked) 1.dp else 0.5.dp, if (checked) color else MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f), shape),
        enabled = enabled, shape = shape, color = if (checked) MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.24f) else MaterialTheme.colorScheme.surfaceContainerLow) {
          Box(contentAlignment = Alignment.Center) {
           Row(Modifier.padding(horizontal = 12.dp, vertical = 14.dp), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally)) {
            FilewayIcon(icon, null, Modifier.size(19.dp), tint = color.copy(alpha = if (enabled) 1f else .38f))
            Text(label, style = PhoneMediaType.action, color = color.copy(alpha = if (enabled) 1f else .38f))
           }
           if (checked) Box(Modifier.align(Alignment.TopEnd).size(width = 18.dp, height = 15.dp)
               .background(color, RoundedCornerShape(topEnd = PhoneMediaRadius.card, bottomStart = PhoneMediaRadius.chip)), contentAlignment = Alignment.Center) {
               FilewayIcon(Art.drawable.fileway_ic_check, null, Modifier.size(11.dp), tint = MaterialTheme.colorScheme.onPrimary)
           }
        }
    }
}


private fun localizeMediaGenreLabel(raw: String): String {
    val trimmed = raw.trim()
    if (trimmed.isEmpty()) return trimmed
    return when (trimmed.lowercase(java.util.Locale.ROOT)) {
        "action" -> "动作"
        "adventure" -> "冒险"
        "animation", "anime" -> "动画"
        "comedy" -> "喜剧"
        "crime" -> "犯罪"
        "documentary" -> "纪录片"
        "drama" -> "剧情"
        "family" -> "家庭"
        "fantasy" -> "奇幻"
        "history" -> "历史"
        "horror" -> "恐怖"
        "music" -> "音乐"
        "mystery" -> "悬疑"
        "romance" -> "爱情"
        "science fiction", "sci-fi", "scifi" -> "科幻"
        "tv movie" -> "电视电影"
        "thriller" -> "惊悚"
        "war" -> "战争"
        "western" -> "西部"
        "action & adventure" -> "动作冒险"
        "sci-fi & fantasy" -> "科幻奇幻"
        "war & politics" -> "战争政治"
        "kids" -> "儿童"
        "news" -> "新闻"
        "reality" -> "真人秀"
        "soap" -> "肥皂剧"
        "talk" -> "脱口秀"
        else -> trimmed
    }
}

private fun localizeMediaCountryLabel(raw: String): String {
    val trimmed = raw.trim()
    if (trimmed.isEmpty()) return trimmed
    return when (trimmed.uppercase(java.util.Locale.ROOT)) {
        "CN", "CHN", "CHINA" -> "中国大陆"
        "HK", "HKG", "HONG KONG" -> "中国香港"
        "TW", "TWN", "TAIWAN" -> "中国台湾"
        "US", "USA", "UNITED STATES", "UNITED STATES OF AMERICA" -> "美国"
        "JP", "JPN", "JAPAN" -> "日本"
        "KR", "KOR", "SOUTH KOREA", "KOREA" -> "韩国"
        "GB", "UK", "GBR", "UNITED KINGDOM" -> "英国"
        "FR", "FRA", "FRANCE" -> "法国"
        "DE", "DEU", "GERMANY" -> "德国"
        "IN", "IND", "INDIA" -> "印度"
        "TH", "THA", "THAILAND" -> "泰国"
        "CA", "CAN", "CANADA" -> "加拿大"
        "AU", "AUS", "AUSTRALIA" -> "澳大利亚"
        "ES", "ESP", "SPAIN" -> "西班牙"
        "IT", "ITA", "ITALY" -> "意大利"
        "RU", "RUS", "RUSSIA" -> "俄罗斯"
        else -> trimmed
    }
}
