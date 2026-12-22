package io.github.kkwans.nasfilebrowser.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.pager.PagerState
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.material3.pulltorefresh.PullToRefreshDefaults
import androidx.compose.material3.pulltorefresh.rememberPullToRefreshState
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.Dp
import io.github.kkwans.nasfilebrowser.R
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import kotlinx.coroutines.delay

@OptIn(ExperimentalMaterial3Api::class)
@Composable internal fun FilewayRefresh(
    refreshing: Boolean,
    onRefresh: () -> Unit,
    modifier: Modifier = Modifier.fillMaxSize(),
    indicatorTopInset: Dp = 0.dp,
    refreshLabel: String? = null,
    enabled: Boolean = true,
    refreshKey: Any? = Unit,
    content: @Composable BoxScope.() -> Unit,
) {
    var acknowledged by remember(refreshKey) { mutableStateOf(false) }
    val state = key(refreshKey) { rememberPullToRefreshState() }
    val scope = rememberCoroutineScope()
    // Only a user pull needs a local acknowledgement. Initial loads and
    // background updates must release the gesture as soon as their work ends.
    fun requestRefresh(): Boolean {
        if (!enabled || acknowledged || refreshing) return false
        acknowledged = true
        scope.launch { delay(500); acknowledged = false }
        onRefresh()
        return true
    }
    val busy = refreshing || acknowledged
    val accessible = if (enabled && refreshLabel != null) modifier.semantics {
        if (busy) stateDescription = "正在刷新"
        else customActions = listOf(CustomAccessibilityAction(refreshLabel, ::requestRefresh))
    } else modifier
    PullToRefreshBox(isRefreshing = busy, onRefresh = { requestRefresh() }, state = state,
        modifier = accessible, indicator = {
            if (enabled || busy) PullToRefreshDefaults.Indicator(
                state = state, isRefreshing = busy,
                modifier = Modifier.align(Alignment.TopCenter).padding(top = indicatorTopInset),
            )
        }, content = content)
}

@Composable internal fun FilewaySearchField(value: String, change: (String) -> Unit, hint: String, modifier: Modifier = Modifier, enabled: Boolean = true, status: String? = null,
    actionIcon: Int = R.drawable.ic_search, actionLabel: String = hint, submitEnabled: Boolean = enabled,
    keyboardOptions: KeyboardOptions = KeyboardOptions(imeAction = ImeAction.Search), monospace: Boolean = false, submit: () -> Unit) {
    BasicTextField(value, change, modifier.heightIn(min = 48.dp).background(MaterialTheme.colorScheme.surface, MaterialTheme.shapes.medium),
        enabled = enabled, singleLine = true, cursorBrush = androidx.compose.ui.graphics.SolidColor(MaterialTheme.colorScheme.primary), textStyle = MaterialTheme.typography.bodyMedium.copy(color = MaterialTheme.colorScheme.onSurface,
            fontFamily = if (monospace) androidx.compose.ui.text.font.FontFamily.Monospace else MaterialTheme.typography.bodyMedium.fontFamily),
        keyboardOptions = keyboardOptions, keyboardActions = KeyboardActions(onSearch = { if (submitEnabled) submit() }, onGo = { if (submitEnabled) submit() }),
        decorationBox = { inner -> Row(Modifier.padding(start = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.weight(1f)) { if (value.isEmpty()) Text(hint, style = MaterialTheme.typography.bodyMedium,
                maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                color = MaterialTheme.colorScheme.onSurfaceVariant); inner() }
            if (status != null) Text(status, Modifier.padding(start = 8.dp).widthIn(max = 72.dp), maxLines = 1,
                style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
            FilewayIconButton(submit, enabled = enabled && submitEnabled) { FilewayIcon(actionIcon, actionLabel, Modifier.size(22.dp)) }
        } })
}

@Composable internal fun rememberFilewayPager(index: Int, count: Int, select: (Int) -> Unit): PagerState {
    val pager = rememberPagerState(initialPage = index) { count }
    val choose by rememberUpdatedState(select)
    val external by rememberUpdatedState(index)
    LaunchedEffect(index) { if (!pager.isScrollInProgress && pager.currentPage != index) pager.animateScrollToPage(index) }
    LaunchedEffect(pager) { snapshotFlow { pager.settledPage }.distinctUntilChanged().collect { if (it != external) choose(it) } }
    return pager
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable internal fun FilewayPagerTabs(pager: PagerState, labels: List<String>, enabled: Boolean = true, singleLine: Boolean = false) {
    val scope = rememberCoroutineScope()
    if (labels.isEmpty()) return
    if (io.github.kkwans.nasfilebrowser.ui.adaptive.LocalFilewayWindowLayout.current.isCompact) {
        FilewayPhoneTabs(labels, pager.settledPage, Modifier.padding(horizontal = 8.dp), enabled, pager = pager) { index ->
            scope.launch { pager.animateScrollToPage(index) }
        }
        HorizontalDivider(thickness = .5.dp, color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = .5f))
        return
    }
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val cell = maxWidth / labels.size
        PrimaryTabRow(selectedTabIndex = pager.currentPage, containerColor = MaterialTheme.colorScheme.background,
            indicator = { Box(Modifier.fillMaxWidth().height(3.dp)) {
                Box(Modifier.offset {
                    androidx.compose.ui.unit.IntOffset(
                        (cell.toPx() * (pager.currentPage + pager.currentPageOffsetFraction + 0.25f)).toInt(),
                        0,
                    )
                }
                    .width(cell * .5f).height(3.dp).background(MaterialTheme.colorScheme.primary, RoundedCornerShape(2.dp)))
            } }) {
            labels.forEachIndexed { index, label ->
                val selected = pager.currentPage == index
                val onClick: () -> Unit = { scope.launch { pager.animateScrollToPage(index) } }
                val selectedColor = MaterialTheme.colorScheme.primary
                val unselectedColor = MaterialTheme.colorScheme.onSurfaceVariant
                if (singleLine) {
                    Tab(selected, onClick, enabled = enabled, selectedContentColor = selectedColor,
                        unselectedContentColor = unselectedColor) {
                        Box(Modifier.fillMaxWidth().heightIn(min = 48.dp).padding(horizontal = 4.dp),
                            contentAlignment = Alignment.Center) {
                            Text(label, style = MaterialTheme.typography.titleSmall, maxLines = 1, softWrap = false)
                        }
                    }
                } else {
                    Tab(selected, onClick, enabled = enabled, text = { Text(label) }, selectedContentColor = selectedColor,
                        unselectedContentColor = unselectedColor)
                }
            }
        }
    }
}
