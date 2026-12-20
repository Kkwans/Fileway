package io.github.kkwans.nasfilebrowser.ui.medialibrary

import io.github.kkwans.nasfilebrowser.ui.FilewayPhoneTabs
import io.github.kkwans.nasfilebrowser.ui.FilewayRefresh

import android.content.Context
import android.view.accessibility.AccessibilityManager
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.grid.*
import androidx.compose.foundation.lazy.grid.items as gridItems
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.BiasAlignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import coil3.ImageLoader
import dev.chrisbanes.haze.HazeInput
import dev.chrisbanes.haze.blur.HazeBlurStyle
import dev.chrisbanes.haze.blur.HazeColorEffect
import dev.chrisbanes.haze.blur.hazeBlur
import dev.chrisbanes.haze.hazeSource
import dev.chrisbanes.haze.rememberHazeState
import io.github.kkwans.nasfilebrowser.R
import io.github.kkwans.nasfilebrowser.data.MediaCatalogSort
import io.github.kkwans.nasfilebrowser.data.MediaCatalogQueryCapabilities
import io.github.kkwans.nasfilebrowser.data.MediaLibraryKind
import io.github.kkwans.nasfilebrowser.data.MediaLibrarySummary
import io.github.kkwans.nasfilebrowser.ui.LocalFilewayLightStatusIconsOwner
import io.github.kkwans.nasfilebrowser.ui.medialibrary.PhoneMediaIcon as FilewayIcon
import io.github.kkwans.nasfilebrowser.ui.medialibrary.PhoneMediaEmptyState as FilewayEmptyState
import io.github.kkwans.nasfilebrowser.ui.medialibrary.PhoneMediaMenuItem as FilewayMenuItem
import io.github.kkwans.fileway.design.R as Art
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal enum class PhoneMediaPage { HOME, LIBRARIES, CATEGORIES }

private const val PHONE_HOME_PREVIEW_ROWS = 3

internal fun phoneMediaShowsBack(page: PhoneMediaPage): Boolean = page != PhoneMediaPage.HOME

internal fun phoneMediaHomeUsesCompactHeader(page: PhoneMediaPage): Boolean = page == PhoneMediaPage.HOME

internal fun phoneMediaPageForTab(tab: String): PhoneMediaPage = when (tab) {
    "libraries" -> PhoneMediaPage.LIBRARIES
    "categories" -> PhoneMediaPage.CATEGORIES
    else -> PhoneMediaPage.HOME
}

internal fun phoneMediaLibraryCatalogTitle(
    page: PhoneMediaPage,
    selectedLibraryId: String?,
    libraries: List<MediaLibrarySummary>,
    fallback: String,
): String = if (page == PhoneMediaPage.LIBRARIES) {
    libraries.firstOrNull { it.id == selectedLibraryId }?.name ?: "全部媒体库"
} else fallback

internal fun phoneMediaCatalogForPage(entries: List<MediaPoster>, page: PhoneMediaPage, columns: Int = 2): List<MediaPoster> =
    if (page == PhoneMediaPage.HOME) entries.take(columns * PHONE_HOME_PREVIEW_ROWS) else entries

internal fun phoneMediaCatalogColumns(base: Int, density: PhoneMediaDensity): Int =
    if (density == PhoneMediaDensity.COMPACT) (base + 1).coerceAtMost(6) else base

internal fun phoneMediaHomeShowsFeatured(showFeatured: Boolean, hasEntries: Boolean, loading: Boolean = false): Boolean =
    showFeatured && (hasEntries || loading)

internal fun phoneMediaHomeSectionOrder(): List<String> = listOf("continue", "catalog", "updated", "featured")

internal fun phoneMediaCatalogSortOptions(filter: String, capabilities: MediaCatalogQueryCapabilities? = null): List<MediaCatalogSort> =
    (listOf(MediaCatalogSort.NEWEST, MediaCatalogSort.ID) +
        (if (filter == "series") listOf(MediaCatalogSort.UPDATED) else emptyList()) +
        capabilities?.sorts.orEmpty().filter { it in setOf(MediaCatalogSort.TITLE, MediaCatalogSort.RELEASED, MediaCatalogSort.RATING) }).distinct()

internal fun phoneMediaCatalogSortLabel(sort: MediaCatalogSort): String = when (sort) {
    MediaCatalogSort.NEWEST -> "最新加入"
    MediaCatalogSort.ID -> "目录顺序"
    MediaCatalogSort.UPDATED -> "最近更新"
    MediaCatalogSort.TITLE -> "名称"
    MediaCatalogSort.RELEASED -> "上映时间"
    MediaCatalogSort.RATING -> "评分"
}

internal fun phoneMediaCatalogGridKey(page: String, libraryId: String?, category: String, sort: MediaCatalogSort): String =
    listOf(page, libraryId.orEmpty(), category, sort.name).joinToString("\u0000")

internal fun phoneMediaCatalogHeading(sort: MediaCatalogSort): String = when (sort) {
    MediaCatalogSort.NEWEST -> "最近加入"
    MediaCatalogSort.ID -> "全部影视"
    MediaCatalogSort.UPDATED -> "最近更新"
    else -> "全部影视"
}

/** The route owns insets and the actual query. Every visible filter changes that query. */
@Composable internal fun PhoneMediaHome(state: PhoneMediaHomeState, imageLoader: ImageLoader,
    onAction: (PhoneMediaAction) -> Unit, modifier: Modifier = Modifier,
    gridState: LazyGridState = rememberLazyGridState(), page: PhoneMediaPage = PhoneMediaPage.HOME,
    libraries: List<MediaLibrarySummary> = emptyList(),
    selectedLibrary: String? = null, onLibrary: (String?) -> Unit = {}, onBack: () -> Unit = {},
    onExit: (() -> Unit)? = null, navigationPreferences: PhoneMediaDisplayPreferences = PhoneMediaDisplayPreferences(),
    showSourceSwitcher: Boolean = false,
    activeSource: PhoneMediaServiceSource = PhoneMediaServiceSource.FILEWAY,
    onSelectSource: (PhoneMediaServiceSource) -> Unit = {},
    refreshing: Boolean = false, onRefresh: (() -> Unit)? = null) {
    key(state.scopeKey) {
        var sortOpen by remember { mutableStateOf(false) }
        var continueMenuOpen by remember { mutableStateOf(false) }
        val refreshEnabled = onRefresh != null && !state.interactionBlocked && !sortOpen && !continueMenuOpen
        val refreshLabel = when {
            page == PhoneMediaPage.HOME -> "刷新影视首页"
            state.collectionsSelected -> "刷新系列合集"
            page == PhoneMediaPage.LIBRARIES -> "刷新媒体库"
            else -> "刷新分类"
        }
        val refreshKey = listOf(page, state.selection, selectedLibrary, state.selectedCategory, state.collectionsSelected)
        val refreshButton: @Composable (Color) -> Unit = { tint ->
            if (onRefresh != null && LocalConfiguration.current.touchscreen == android.content.res.Configuration.TOUCHSCREEN_NOTOUCH) {
                MediaIconAction(Art.drawable.fileway_ic_refresh, refreshLabel, onRefresh,
                    enabled = refreshEnabled && !refreshing, tint = tint)
            }
        }
        val awaitingContent = when {
            state.collectionsSelected -> state.collectionsSection.loading && state.collectionsSection.entries.isEmpty()
            page != PhoneMediaPage.HOME -> state.catalog.loading && state.catalog.entries.isEmpty()
            else -> state.featured.loading && state.featured.entries.isEmpty() ||
                state.continuing.loading && state.continuing.entries.isEmpty() ||
                state.catalog.loading && state.catalog.entries.isEmpty() ||
                state.updatedSeries.loading && state.updatedSeries.entries.isEmpty()
        }
        var showSkeleton by remember(refreshKey, awaitingContent) { mutableStateOf(false) }
        LaunchedEffect(refreshKey, awaitingContent) {
            if (awaitingContent) {
                kotlinx.coroutines.delay(150)
                showSkeleton = true
            }
        }
        val heroTones = remember(state.scopeKey) { mutableStateMapOf<String, Color>() }
        var activeHeroId by remember(state.scopeKey) { mutableStateOf<String?>(null) }
        val toneScope = rememberCoroutineScope()
        var userScrolledHome by androidx.compose.runtime.saveable.rememberSaveable(state.scopeKey, page) { mutableStateOf(false) }
        LaunchedEffect(gridState, page) {
            if (page == PhoneMediaPage.HOME) {
                snapshotFlow { gridState.isScrollInProgress }.collect { scrolling ->
                    if (scrolling) userScrolledHome = true
                }
            }
        }
        LaunchedEffect(state.featured.entries.firstOrNull()?.id, state.continuing.entries.firstOrNull()?.id, page) {
            if (page == PhoneMediaPage.HOME && !userScrolledHome &&
                (state.featured.entries.isNotEmpty() || state.continuing.entries.isNotEmpty())) {
                gridState.scrollToItem(0)
            }
        }
        if (page != PhoneMediaPage.HOME && !state.collectionsSelected) PhoneMediaGridLoadMore(gridState, state.catalog.hasMore,
            state.catalog.loading, state.catalog.problem != null, enabled = !state.interactionBlocked && !refreshing) {
            onAction(PhoneMediaAction.LoadMore("catalog"))
        }
        val isLightTheme = MaterialTheme.colorScheme.background.luminance() > 0.5f
        val homeCanvas = if (isLightTheme) Color(0xFFF4F6FA) else Color(0xFF0B101B)
        BoxWithConstraints(modifier.fillMaxSize().background(homeCanvas)) {
            val density = LocalDensity.current
            val fontScale = density.fontScale
            val spec = phoneMediaGridSpec(maxWidth, fontScale)
            val columns = if (state.view == PhoneMediaView.DETAILS && page != PhoneMediaPage.HOME) 1
                else phoneMediaCatalogColumns(spec.columns, state.density).coerceAtMost(if (maxWidth < 360.dp || fontScale > 1.2f) spec.columns else 7)
            val catalog = phoneMediaCatalogForPage(state.catalog.entries, page, columns)
            val hasHeroSection = page == PhoneMediaPage.HOME && state.showFeatured &&
                state.display.isHomeSectionVisible(PhoneMediaHomeSection.FEATURED) &&
                (state.featured.entries.isNotEmpty() || (showSkeleton && state.featured.loading))
            val resolvedHeroId = activeHeroId ?: state.featured.entries.firstOrNull()?.id
            val targetTone = resolvedHeroId?.let { heroTones[it] } ?: PhoneMediaInk.defaultHeroTone
            val animatedHeroTone by animateColorAsState(
                targetValue = targetTone,
                animationSpec = tween(durationMillis = 380, easing = FastOutSlowInEasing),
                label = "heroTone",
            )
            val heroFadePx = with(density) { 180.dp.toPx() }.coerceAtLeast(1f)
            val scrollCollapse by remember(gridState, hasHeroSection, heroFadePx) {
                derivedStateOf {
                    if (!hasHeroSection) 1f
                    else if (gridState.firstVisibleItemIndex > 0) 1f
                    else (gridState.firstVisibleItemScrollOffset / heroFadePx).coerceIn(0f, 1f)
                }
            }
            val navigation = LocalMediaLandscapeNavigation.current
            val featuredFirst = state.display.homeSectionOrder.firstOrNull(state.display::isHomeSectionVisible) == PhoneMediaHomeSection.FEATURED
            val immersive = !isLightTheme && navigation != null && hasHeroSection && state.problem == null && featuredFirst
            val isPhoneImmersive = !isLightTheme && navigation == null && page == PhoneMediaPage.HOME && hasHeroSection && featuredFirst
            val overDarkHero = (immersive || isPhoneImmersive) && scrollCollapse < 0.52f
            val statusIcons = LocalFilewayLightStatusIconsOwner.current
            val statusOwner = remember { Any() }
            SideEffect {
                if (navigation == null) {
                    statusIcons(statusOwner, if (overDarkHero || !isLightTheme) true else false)
                } else {
                    statusIcons(statusOwner, null)
                }
            }
            DisposableEffect(statusIcons, statusOwner) { onDispose { statusIcons(statusOwner, null) } }

            val canvas = homeCanvas
            val lightInk = Color(0xFF14181F)
            val headerForeground = if (immersive || isPhoneImmersive) {
                lerp(Color.White, if (isLightTheme) lightInk else MaterialTheme.colorScheme.onBackground, scrollCollapse)
            } else {
                MaterialTheme.colorScheme.onBackground
            }
            val statusTop = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
            val navBottom = if (io.github.kkwans.nasfilebrowser.ui.adaptive.LocalFilewayWindowLayout.current.isCompact) 0.dp
                else WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
            val canvasWidth = maxWidth
            val shortLandscape = maxHeight < 480.dp
            val lightGalleryHero = isLightTheme && page == PhoneMediaPage.HOME && hasHeroSection && featuredFirst && !shortLandscape
            val compactHero = maxWidth < 600.dp || shortLandscape ||
                io.github.kkwans.nasfilebrowser.ui.adaptive.LocalFilewayWindowLayout.current.isCompact
            val heroHeight = when {
                shortLandscape -> (maxHeight * 0.62f).coerceIn(172.dp, 248.dp)
                compactHero -> {
                    val width = maxWidth - if (isPhoneImmersive) 0.dp else 32.dp
                    val header = if (isPhoneImmersive) statusTop + 48.dp else 0.dp
                    val minimum = if (density.fontScale > 1.25f) 208.dp else 186.dp
                    (width * .68f).coerceIn(minimum, (maxHeight * .40f).coerceIn(minimum, 326.dp)) + header
                }
                immersive -> (maxHeight * 0.61f).coerceIn(336.dp, 560.dp)
                isPhoneImmersive -> (maxHeight * 0.56f).coerceIn(350.dp, 500.dp)
                lightGalleryHero -> (maxHeight * 0.54f).coerceIn(if (maxWidth >= 600.dp) 320.dp else 280.dp, if (maxWidth >= 600.dp) 520.dp else 460.dp)
                maxWidth >= 840.dp -> (maxHeight * 0.44f).coerceIn(260.dp, 380.dp)
                maxWidth >= 600.dp -> (maxHeight * 0.36f).coerceIn(220.dp, 310.dp)
                else -> ((maxWidth - spec.pageInset * 2) * 9f / 16f).coerceIn(192.dp, 268.dp)
            }
            val prefetchBinding = LocalMediaArtworkBinding.current
            val prefetchContext = LocalContext.current
            LaunchedEffect(state.catalog.entries, state.featured.entries, prefetchBinding) {
                val owner = prefetchBinding ?: return@LaunchedEffect
                val targets = buildList {
                    state.featured.entries.take(3).forEach { add(it.backdrop ?: it.poster) }
                    state.catalog.entries.take(12).forEach { add(it.poster) }
                }
                if (targets.isNotEmpty()) {
                    prefetchMediaArtworks(prefetchContext, targets, imageLoader, owner, maxCount = 12)
                }
            }

            val homeHazeState = rememberHazeState()
            val phoneBarAlphaFactor = if (!isPhoneImmersive) 1f else scrollCollapse
            val phoneBarStyle = remember(phoneBarAlphaFactor, isLightTheme, canvas) {
                val targetAlpha = if (isLightTheme) 0.84f else 0.78f
                val tint = canvas.copy(alpha = (targetAlpha * phoneBarAlphaFactor).coerceIn(0f, targetAlpha))
                val fallback = canvas.copy(alpha = (0.94f * phoneBarAlphaFactor).coerceIn(0f, 0.96f))
                HazeBlurStyle {
                    blurRadius(26.dp)
                    noiseFactor(if (isLightTheme) 0.02f else 0.03f)
                    backgroundColor(fallback)
                    colorEffects(listOf(HazeColorEffect.tint(tint)))
                    fallbackColorEffect(HazeColorEffect.tint(fallback))
                }
            }
            var topBarHeightPx by remember { mutableIntStateOf(0) }
            val topBarHeight = with(density) { topBarHeightPx.toDp() }
            val phoneTopBar: @Composable (Modifier) -> Unit = { barModifier ->
                val isPhone = !io.github.kkwans.nasfilebrowser.ui.adaptive.LocalFilewayWindowLayout.current.useNavigationRail
                val showTopSourceCapsule = showSourceSwitcher && isPhone && (page == PhoneMediaPage.HOME || page == PhoneMediaPage.LIBRARIES)
                val showSearchField = page == PhoneMediaPage.HOME && (state.canSearch || state.capabilitiesLoading) &&
                    canvasWidth >= (if (showTopSourceCapsule) 408.dp else 356.dp) * density.fontScale.coerceAtLeast(1f)
                val topBarModifier = when {
                    !isPhoneImmersive -> Modifier.fillMaxWidth().hazeBlur(HazeInput.Sources(homeHazeState), phoneBarStyle)
                    scrollCollapse > 0.08f -> Modifier.fillMaxWidth().hazeBlur(HazeInput.Sources(homeHazeState), phoneBarStyle)
                    else -> Modifier.fillMaxWidth().background(
                        Brush.verticalGradient(
                            0f to Color.Black.copy(alpha = 0.42f * (1f - scrollCollapse)),
                            1f to Color.Transparent,
                        )
                    )
                }
                Column(barModifier.then(topBarModifier)) {
                    Row(
                        Modifier.fillMaxWidth()
                            .statusBarsPadding()
                            .padding(start = spec.pageInset, end = 6.dp)
                            .heightIn(min = 48.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        if (showTopSourceCapsule) {
                            PhoneMediaServiceSourceCapsule(
                                active = activeSource,
                                onSelect = onSelectSource,
                                onDarkBackdrop = overDarkHero,
                            )
                            if (!showSearchField) {
                                Spacer(Modifier.weight(1f))
                            }
                        } else {
                            Text(
                                when (page) {
                                    PhoneMediaPage.HOME -> "影视中心"
                                    PhoneMediaPage.LIBRARIES -> "媒体库"
                                    PhoneMediaPage.CATEGORIES -> "分类"
                                },
                                Modifier.then(if (showSearchField) Modifier else Modifier.weight(1f))
                                    .semantics { heading() },
                                style = PhoneMediaType.pageTitle,
                                color = headerForeground,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        if (showSearchField) {
                            PhoneMediaGlassPill(
                                onClick = if (state.canSearch) ({ onAction(PhoneMediaAction.Search) }) else null,
                                onDarkBackdrop = overDarkHero,
                                modifier = Modifier.weight(1f).height(34.dp).padding(horizontal = 4.dp),
                            ) {
                                Spacer(Modifier.width(12.dp))
                                FilewayIcon(
                                    Art.drawable.fileway_ic_search,
                                    null,
                                    Modifier.size(16.dp),
                                    tint = if (overDarkHero) Color.White.copy(alpha = 0.78f) else MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                                Spacer(Modifier.width(6.dp))
                                Text(
                                    "搜索影视、人物",
                                    style = PhoneMediaType.secondary,
                                    color = if (overDarkHero) Color.White.copy(alpha = 0.78f) else MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        } else if (state.canSearch || state.capabilitiesLoading) {
                            MediaIconAction(Art.drawable.fileway_ic_search, "搜索影视",
                                { onAction(PhoneMediaAction.Search) }, enabled = state.canSearch, tint = headerForeground)
                        }
                        refreshButton(headerForeground)
                        if (page != PhoneMediaPage.HOME) MediaIconAction(Art.drawable.fileway_ic_sort, "视图与排序",
                            { sortOpen = true }, tint = headerForeground)
                        if (page == PhoneMediaPage.HOME) MediaIconAction(Art.drawable.fileway_ic_download, "我的下载",
                            { onAction(PhoneMediaAction.Downloads) }, tint = headerForeground)
                        onExit?.let { MediaRingExitButton(it, tint = headerForeground, overDarkBackdrop = overDarkHero) }
                    }
                    if (!isPhoneImmersive || scrollCollapse > 0.12f) {
                        val dividerAlpha = if (!isPhoneImmersive) 0.45f else (scrollCollapse * 0.55f).coerceIn(0f, 0.55f)
                        HorizontalDivider(
                            thickness = 0.5.dp,
                            color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = dividerAlpha),
                        )
                    }
                }
            }

            Box(Modifier.fillMaxSize()) {
                val actions: @Composable RowScope.(Color) -> Unit = { tint ->
                    refreshButton(tint)
                    if (state.canSearch) MediaIconAction(Art.drawable.fileway_ic_search, "搜索影视",
                        { onAction(PhoneMediaAction.Search) }, tint = tint)
                    if (page == PhoneMediaPage.HOME) MediaIconAction(Art.drawable.fileway_ic_download, "我的下载",
                        { onAction(PhoneMediaAction.Downloads) }, tint = tint)
                    else MediaIconAction(Art.drawable.fileway_ic_sort, "视图与排序", { sortOpen = true }, tint = tint)
                }
                val dedupedContinue = remember(state.continuing.entries) {
                    val seenKeys = LinkedHashSet<String>()
                    state.continuing.entries.filter { entry ->
                        val workKey = entry.item.title.trim().lowercase().ifBlank { entry.item.id }
                        seenKeys.add(workKey)
                    }
                }
                var tabSlideDirection by remember { mutableIntStateOf(1) }
                val activeTabKey = when (page) {
                    PhoneMediaPage.LIBRARIES -> "lib:${selectedLibrary ?: "all"}"
                    PhoneMediaPage.CATEGORIES -> "cat:${state.selectedCategory ?: "all"}"
                    else -> "home"
                }
                var displayedTabKey by remember { mutableStateOf(activeTabKey) }
                val tabOffset = remember { Animatable(0f) }
                LaunchedEffect(activeTabKey) {
                    if (displayedTabKey != activeTabKey) {
                        displayedTabKey = activeTabKey
                        tabOffset.snapTo(0.06f * tabSlideDirection)
                        tabOffset.animateTo(0f, tween(200))
                    }
                }
                val swipeTabsModifier = if (page == PhoneMediaPage.LIBRARIES || page == PhoneMediaPage.CATEGORIES) {
                    Modifier.pointerInput(page, libraries, selectedLibrary, state.categories, state.selectedCategory) {
                        var totalDragX = 0f
                        detectHorizontalDragGestures(
                            onDragStart = { totalDragX = 0f },
                            onHorizontalDrag = { _, dragAmount -> totalDragX += dragAmount },
                            onDragEnd = {
                                val threshold = 72.dp.toPx()
                                if (kotlin.math.abs(totalDragX) >= threshold) {
                                    val delta = if (totalDragX < 0f) 1 else -1
                                    tabSlideDirection = delta
                                    if (page == PhoneMediaPage.LIBRARIES) {
                                        val tabIds: List<String?> = listOf(null) + libraries.map { it.id }
                                        val cur = tabIds.indexOf(selectedLibrary).coerceAtLeast(0)
                                        val next = (cur + delta).coerceIn(0, tabIds.lastIndex)
                                        if (next != cur) onLibrary(tabIds[next])
                                    } else if (page == PhoneMediaPage.CATEGORIES && state.categories.isNotEmpty()) {
                                        val catIds = state.categories.map { it.id }
                                        val cur = catIds.indexOf(state.selectedCategory).coerceAtLeast(0)
                                        val next = (cur + delta).coerceIn(0, catIds.lastIndex)
                                        if (next != cur) onAction(PhoneMediaAction.Category(catIds[next]))
                                    }
                                }
                            },
                        )
                    }
                } else Modifier
                val hubGrid = key(page, selectedLibrary) { rememberLazyGridState() }
                if (page != PhoneMediaPage.HOME && state.collectionsSelected) {
                    Column(Modifier.fillMaxSize().hazeSource(homeHazeState).padding(top = topBarHeight)) {
                        MediaBrowseToolbar(state, page, libraries, selectedLibrary, onLibrary, onAction, navigationPreferences)
                        FilewayRefresh(refreshing, { onRefresh?.invoke() }, Modifier.weight(1f).fillMaxWidth(),
                            refreshLabel = refreshLabel, enabled = refreshEnabled, refreshKey = refreshKey) {
                            if (!awaitingContent || showSkeleton) PhoneMediaCollectionGrid(
                                collections = state.collectionsSection.entries,
                                gridState = hubGrid,
                                loading = state.collectionsSection.loading && (!refreshing || state.collectionsSection.entries.isEmpty()),
                                problem = state.collectionsSection.problem,
                                hasMore = state.collectionsSection.hasMore && !refreshing && !state.interactionBlocked,
                                imageLoader = imageLoader,
                                onAction = onAction,
                                modifier = Modifier.fillMaxSize(),
                            )
                        }
                    }
                } else {
                val edgeToEdgeHero = immersive || isPhoneImmersive
                val horizontalInset = if (page == PhoneMediaPage.HOME && isLightTheme) {
                    if (canvasWidth >= 600.dp) 24.dp else 16.dp
                } else {
                    spec.pageInset
                }
                FilewayRefresh(refreshing, { onRefresh?.invoke() }, Modifier.fillMaxSize().clipToBounds().then(swipeTabsModifier),
                    indicatorTopInset = topBarHeight, refreshLabel = refreshLabel,
                    enabled = refreshEnabled, refreshKey = refreshKey) {
                LazyVerticalGrid(columns = GridCells.Fixed(columns), state = gridState,
                    modifier = Modifier.fillMaxSize().hazeSource(homeHazeState).graphicsLayer { translationX = size.width * tabOffset.value },
                    contentPadding = PaddingValues(start = horizontalInset, end = horizontalInset,
                        top = if (edgeToEdgeHero) 0.dp else topBarHeight + (if (page == PhoneMediaPage.HOME) 10.dp else 4.dp), bottom = 24.dp + navBottom),
                    horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(if (compactHero && page == PhoneMediaPage.HOME) 10.dp else 14.dp)) {
                    if (page != PhoneMediaPage.HOME) {
                        item(key = "browse-toolbar", span = { GridItemSpan(maxLineSpan) }) {
                            Column(Modifier.requiredWidth(canvasWidth)) {
                                MediaBrowseToolbar(state, page, libraries, selectedLibrary, onLibrary, onAction, navigationPreferences)
                                androidx.compose.animation.AnimatedVisibility(state.filtersExpanded && !state.collectionsSelected) {
                                    PhoneMediaInlineFilters(state.selection, state.queryCapabilities, state.facets,
                                        state.facetsLoading, state.facetsProblem,
                                        onRetry = { onAction(PhoneMediaAction.Retry("facets")) },
                                        onChange = { onAction(PhoneMediaAction.BrowseSelection(it)) })
                                }
                            }
                        }
                    }
                    state.problem?.let { issue -> item(key = "problem", span = { GridItemSpan(maxLineSpan) }) {
                        MediaProblemCard(issue, { onAction(PhoneMediaAction.Retry("home")) })
                    } }
                    if (!state.libraryExists && state.problem == null && state.catalog.problem == null && !state.catalog.loading) item(key = "first-library", span = { GridItemSpan(maxLineSpan) }) {
                        FilewayEmptyState(R.drawable.ic_library, "还没有媒体库", "创建媒体库后，就能在这里浏览和观看。",
                            if (state.canManage) "创建媒体库" else null,
                            if (state.canManage) ({ onAction(PhoneMediaAction.CreateLibrary) }) else null)
                    }
                    if (page == PhoneMediaPage.HOME) {
                        state.display.homeSectionOrder.filter(state.display::isHomeSectionVisible).forEach { section ->
                            when (section) {
                                PhoneMediaHomeSection.FEATURED -> if (state.showFeatured &&
                                    (state.featured.entries.isNotEmpty() || showSkeleton && state.featured.loading || state.featured.problem != null)) {
                                    item(key = "featured", span = { GridItemSpan(maxLineSpan) }) {
                                        Box(if (edgeToEdgeHero) Modifier.requiredWidth(canvasWidth) else Modifier) {
                                            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                                if (state.featured.entries.isEmpty() && state.featured.loading) PhoneFeaturedSkeleton(heroHeight, edgeToEdgeHero, compactHero)
                                                else if (state.featured.entries.isNotEmpty()) FeaturedCarousel(
                                                    state = state,
                                                    loader = imageLoader,
                                                    heroHeight = heroHeight,
                                                    compact = compactHero,
                                                    immersive = immersive,
                                                    phoneImmersive = isPhoneImmersive,
                                                    tone = animatedHeroTone,
                                                    parentScrolling = gridState.isScrollInProgress || continueMenuOpen || refreshing,
                                                    onActiveId = { activeHeroId = it },
                                                    onArtworkBitmap = { id, bitmap ->
                                                        if (id !in heroTones) {
                                                            toneScope.launch {
                                                                val extracted = withContext(Dispatchers.Default) { extractDominantHeroTone(bitmap) }
                                                                heroTones[id] = extracted
                                                            }
                                                        }
                                                    },
                                                    onAction = onAction,
                                                )
                                                state.featured.problem?.let { MediaProblemCard(it, { onAction(PhoneMediaAction.Retry("featured")) }) }
                                            }
                                        }
                                    }
                                }
                                PhoneMediaHomeSection.CONTINUE -> {
                                    if (dedupedContinue.isNotEmpty() || showSkeleton && state.continuing.loading ||
                                        state.continuing.problem != null || state.continuing.hasMore) {
                                        item(key = "continue", span = { GridItemSpan(maxLineSpan) }) {
                                            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                                MediaHeading("继续观看")
                                                state.continuing.problem?.let { MediaProblemCard(it, { onAction(PhoneMediaAction.Retry("continue")) }) }
                                                if (state.continuing.loading && dedupedContinue.isEmpty()) PhoneContinueSkeleton()
                                                else LazyRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                                    items(dedupedContinue, key = { it.id }) { entry ->
                                                        ContinueCard(entry, imageLoader, onAction) { continueMenuOpen = it }
                                                    }
                                                }
                                                if (dedupedContinue.isNotEmpty() && state.continuing.hasMore) {
                                                    MediaPaging("continue", state.continuing.loading, state.continuing.hasMore, onAction)
                                                }
                                            }
                                        }
                                    }
                                }
                                PhoneMediaHomeSection.RECENTLY_ADDED -> {
                                    if (state.catalog.entries.isNotEmpty() || showSkeleton && state.catalog.loading || state.catalog.problem != null) {
                                        item(key = "recent-title", span = { GridItemSpan(maxLineSpan) }) {
                                            Row(
                                                modifier = Modifier.fillMaxWidth(),
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                            ) {
                                                Text(
                                                    "最近添加",
                                                    modifier = Modifier.weight(1f),
                                                    style = PhoneMediaType.sectionTitle,
                                                    color = MaterialTheme.colorScheme.onBackground,
                                                )
                                                TextButton(
                                                    onClick = { onAction(PhoneMediaAction.ViewAllCatalog) },
                                                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                                                ) {
                                                    Text("全部", style = PhoneMediaType.secondary)
                                                }
                                            }
                                        }
                                        state.catalog.problem?.let { issue -> item(key = "catalog-error", span = { GridItemSpan(maxLineSpan) }) {
                                            MediaProblemCard(issue, { onAction(PhoneMediaAction.Retry("catalog")) })
                                        } }
                                        if (state.catalog.loading && catalog.isEmpty()) gridItems(List(columns * 2) { it }, key = { "skeleton/$it" }) {
                                            PhonePosterSkeleton()
                                        }
                                        gridItems(catalog, key = { "poster/${it.gridAnchor ?: it.id}" }) { entry ->
                                            MediaPosterCard(entry, imageLoader, state.display.showCardRatings) { onAction(PhoneMediaAction.OpenItem(entry.id)) }
                                        }
                                    }
                                }
                                PhoneMediaHomeSection.RECENTLY_UPDATED_SERIES -> if (state.updatedSeries.entries.isNotEmpty() ||
                                    showSkeleton && state.updatedSeries.loading || state.updatedSeries.problem != null) {
                                    item(key = "updated", span = { GridItemSpan(maxLineSpan) }) {
                                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                            MediaHeading("最近更新剧集", actionLabel = "全部") { onAction(PhoneMediaAction.ViewAllSeries) }
                                            state.updatedSeries.problem?.let { MediaProblemCard(it, { onAction(PhoneMediaAction.Retry("updated")) }) }
                                            if (state.updatedSeries.entries.isEmpty() && state.updatedSeries.loading) PhoneLandscapeSkeletonRow()
                                            else if (state.updatedSeries.entries.isNotEmpty()) LazyRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                                items(state.updatedSeries.entries, key = { it.id }) { entry ->
                                                    Card(onClick = { onAction(PhoneMediaAction.OpenItem(entry.id)) },
                                                        modifier = Modifier.width(264.dp), shape = MaterialTheme.shapes.medium) {
                                                        MediaBackdrop(entry, imageLoader)
                                                    }
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    } else {
                        val details = state.view == PhoneMediaView.DETAILS
                        if (showSkeleton && state.catalog.loading && catalog.isEmpty()) gridItems(List(if (details) 6 else columns * 2) { it }, key = { "skeleton/$it" }) {
                            if (details) PhonePosterRowSkeleton() else PhonePosterSkeleton()
                        }
                        gridItems(catalog, key = { "poster/${it.gridAnchor ?: it.id}" }, contentType = { if (details) "detail-row" else "poster" }) { entry ->
                            if (state.view == PhoneMediaView.DETAILS) MediaPosterListRow(entry, imageLoader, state.display.showCardRatings) {
                                onAction(PhoneMediaAction.OpenItem(entry.id))
                            } else MediaPosterCard(entry, imageLoader, state.display.showCardRatings) { onAction(PhoneMediaAction.OpenItem(entry.id)) }
                        }
                        if (state.problem == null && state.libraryExists && catalog.isEmpty() && !state.catalog.loading && !state.catalog.hasMore && state.catalog.problem == null) {
                            item(key = "empty", span = { GridItemSpan(maxLineSpan) }) {
                                FilewayEmptyState(R.drawable.ic_video, "没有符合条件的影视",
                                    if (state.selection.filtered) "可以调整或清除筛选条件。" else "扫描完成后，已收录的作品会出现在这里。",
                                    if (state.selection.filtered) "清除筛选" else null,
                                    if (state.selection.filtered) ({ onAction(PhoneMediaAction.BrowseSelection(state.selection.clearFilters())) }) else null)
                            }
                        }
                        state.catalog.problem?.let { issue ->
                            item(key = "catalog-error", span = { GridItemSpan(maxLineSpan) }) {
                                MediaProblemCard(issue, { onAction(PhoneMediaAction.Retry("catalog")) })
                            }
                        }
                        if (state.catalog.problem == null && (catalog.isNotEmpty() || state.catalog.hasMore)) item(key = "catalog-paging", span = { GridItemSpan(maxLineSpan) }) {
                            MediaPaging("catalog", state.catalog.loading, state.catalog.hasMore, onAction)
                        }
                    }
                }
                }
                }
                if (navigation != null) {
                    LandscapeMediaBar(
                        nav = navigation,
                        overlay = immersive,
                        collapse = scrollCollapse,
                        hazeState = homeHazeState,
                        actions = actions,
                        frostedAlways = !immersive,
                        modifier = Modifier.align(Alignment.TopCenter).onSizeChanged { topBarHeightPx = it.height },
                    )
                } else {
                    phoneTopBar(Modifier.align(Alignment.TopCenter).onSizeChanged { topBarHeightPx = it.height })
                }
            }
            if (sortOpen) PhoneMediaViewSortSheet(state, { sortOpen = false }, onAction)
        }
    }
}

internal fun mediaLibraryFilterLabels(name: String, kind: MediaLibraryKind): List<String> {
    val title = name.trim().ifBlank { "媒体库" }
    val type = mediaLibraryKindLabel(kind)
    return if (title == type) listOf(title) else listOf(title, type)
}

private data class BrowseChoice(val key: String, val label: String, val active: Boolean, val open: () -> Unit)

@Composable private fun MediaBrowseToolbar(state: PhoneMediaHomeState, page: PhoneMediaPage,
    libraries: List<MediaLibrarySummary>, selectedLibrary: String?, onLibrary: (String?) -> Unit,
    onAction: (PhoneMediaAction) -> Unit, preferences: PhoneMediaDisplayPreferences) {
    val byId = libraries.associateBy { it.id }
    val shortcuts = preferences.visibleLibraryIds(libraries.map { it.id }).mapNotNull(byId::get)
    val phone = io.github.kkwans.nasfilebrowser.ui.adaptive.LocalFilewayWindowLayout.current.isCompact
    val choices = buildList {
        if (page == PhoneMediaPage.LIBRARIES) {
            add(BrowseChoice("all", "全部", !state.collectionsSelected && selectedLibrary == null) { onLibrary(null) })
            if (selectedLibrary != null && shortcuts.none { it.id == selectedLibrary }) {
                add(BrowseChoice("selected-library", "${byId[selectedLibrary]?.name ?: "当前媒体库"} · 清除",
                    !state.collectionsSelected) { onLibrary(null) })
            }
            shortcuts.forEach { library ->
                add(BrowseChoice("lib/${library.id}", library.name, !state.collectionsSelected && selectedLibrary == library.id) {
                    onLibrary(library.id)
                })
            }
        } else {
            state.categories.forEach { category ->
                add(BrowseChoice("category/${category.id}", category.label, !state.collectionsSelected && state.selectedCategory == category.id) {
                    onAction(PhoneMediaAction.Category(category.id))
                })
            }
        }
        if (state.canSearchCollections) {
            add(BrowseChoice("collections", "系列合集", state.collectionsSelected) { onAction(PhoneMediaAction.Collections) })
        }
    }
    val count = state.collectionsSection.entries.size
    val countLabel = when {
        !state.collectionsSelected || count == 0 -> null
        state.collectionsSection.hasMore || state.collectionsSection.loading || state.collectionsSection.problem != null -> "已加载 $count 个"
        else -> "共 $count 个合集"
    }
    Column {
        Row(Modifier.fillMaxWidth().padding(start = if (phone) 6.dp else PhoneMediaSpace.gutterTablet, end = 6.dp),
            verticalAlignment = Alignment.CenterVertically) {
            if (phone) {
                FilewayPhoneTabs(choices.map { it.label }, choices.indexOfFirst { it.active }, Modifier.weight(1f),
                    pinned = choices.indexOfFirst { it.key == "collections" }) { choices[it].open() }
            } else {
                LazyRow(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                    items(choices, key = { it.key }) { MediaBrowseTab(it.label, it.active, it.open) }
                }
            }
            if (!state.collectionsSelected) {
                IconToggleButton(checked = state.filtersExpanded, onCheckedChange = { onAction(PhoneMediaAction.Filters) },
                    modifier = Modifier.size(48.dp).semantics { contentDescription = if (state.filtersExpanded) "收起影片筛选" else "展开影片筛选" }) {
                    FilewayIcon(Art.drawable.fileway_ic_filter, null, Modifier.size(24.dp),
                        tint = if (state.filtersExpanded || state.selection.filtered) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant)
                }
            } else if (!phone && countLabel != null) {
                Text(countLabel, Modifier.padding(end = 12.dp), style = PhoneMediaType.secondary, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        if (phone && countLabel != null) {
            Text(countLabel, Modifier.padding(start = 16.dp, top = 4.dp), style = PhoneMediaType.secondary,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable private fun MediaBrowseTab(label: String, selected: Boolean, onClick: () -> Unit) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        TextButton(onClick, Modifier.heightIn(min = 48.dp), contentPadding = PaddingValues(horizontal = 4.dp)) {
            Text(label, color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                style = PhoneMediaType.action, maxLines = 1)
        }
        Box(Modifier.width(20.dp).height(3.dp).background(if (selected) MaterialTheme.colorScheme.primary else Color.Transparent,
            MaterialTheme.shapes.small))
    }
}

@Composable internal fun rememberMediaShimmerBrush(): Brush {
    val base = MaterialTheme.colorScheme.surfaceContainerHighest
    val highlight = MaterialTheme.colorScheme.surfaceContainerLow
    val transition = rememberInfiniteTransition(label = "mediaShimmer")
    val offset by transition.animateFloat(
        initialValue = -320f,
        targetValue = 960f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 1250, easing = LinearEasing),
            repeatMode = RepeatMode.Restart,
        ),
        label = "shimmerOffset",
    )
    return Brush.linearGradient(
        colors = listOf(base.copy(alpha = 0.72f), highlight.copy(alpha = 0.92f), base.copy(alpha = 0.72f)),
        start = androidx.compose.ui.geometry.Offset(offset, 0f),
        end = androidx.compose.ui.geometry.Offset(offset + 340f, 180f),
    )
}

@Composable private fun PhonePosterRowSkeleton() {
    val shimmer = rememberMediaShimmerBrush()
    Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(16.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.width(82.dp).aspectRatio(2f / 3f).clip(MaterialTheme.shapes.medium).background(shimmer))
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Box(Modifier.fillMaxWidth(.64f).height(16.dp).clip(RoundedCornerShape(6.dp)).background(shimmer))
            Box(Modifier.fillMaxWidth(.42f).height(12.dp).clip(RoundedCornerShape(5.dp)).background(shimmer))
        }
    }
}

@Composable private fun PosterCaptionSkeleton(shimmer: Brush, titlePadding: androidx.compose.ui.unit.Dp, gap: androidx.compose.ui.unit.Dp) {
    val density = LocalDensity.current
    val titleHeight = with(density) { PhoneMediaType.action.lineHeight.toDp() }
    val subtitleHeight = with(density) { PhoneMediaType.badge.lineHeight.toDp() }
    Column(Modifier.fillMaxWidth().padding(top = titlePadding), verticalArrangement = Arrangement.spacedBy(gap)) {
        Box(Modifier.fillMaxWidth(.82f).height(titleHeight).padding(vertical = titleHeight * .16f)
            .clip(RoundedCornerShape(6.dp)).background(shimmer))
        Box(Modifier.fillMaxWidth(.56f).height(titleHeight).padding(vertical = titleHeight * .16f)
            .clip(RoundedCornerShape(6.dp)).background(shimmer))
        Box(Modifier.fillMaxWidth(.46f).height(subtitleHeight).padding(vertical = subtitleHeight * .16f)
            .clip(RoundedCornerShape(5.dp)).background(shimmer))
    }
}

@Composable internal fun PhonePosterSkeleton() {
    val shimmer = rememberMediaShimmerBrush()
    Column {
        Box(Modifier.fillMaxWidth().aspectRatio(2f / 3f).clip(RoundedCornerShape(PhoneMediaRadius.poster)).background(shimmer))
        PosterCaptionSkeleton(shimmer, 7.dp, 1.dp)
    }
}

@Composable private fun PhoneContinueSkeleton() {
    val shimmer = rememberMediaShimmerBrush()
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val spacing = 12.dp
        val cardWidth = 216.dp
        val count = ((maxWidth + spacing) / (cardWidth + spacing)).toInt().coerceAtLeast(2) + 1
        LazyRow(horizontalArrangement = Arrangement.spacedBy(spacing), contentPadding = PaddingValues(end = 8.dp)) {
            repeat(count) {
                item {
                    Column(Modifier.width(cardWidth)) {
                        Box(Modifier.fillMaxWidth().aspectRatio(16f / 9f).clip(RoundedCornerShape(PhoneMediaRadius.card)).background(shimmer))
                        PosterCaptionSkeleton(shimmer, 6.dp, 2.dp)
                    }
                }
            }
        }
    }
}

@Composable private fun PhoneLandscapeSkeletonRow() {
    val shimmer = rememberMediaShimmerBrush()
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val spacing = 12.dp
        val cardWidth = 264.dp
        val count = ((maxWidth + spacing) / (cardWidth + spacing)).toInt().coerceAtLeast(2) + 1
        LazyRow(horizontalArrangement = Arrangement.spacedBy(spacing), contentPadding = PaddingValues(end = 8.dp)) {
            repeat(count) {
                item {
                    Box(Modifier.width(cardWidth).aspectRatio(16f / 9f).clip(MaterialTheme.shapes.medium).background(shimmer))
                }
            }
        }
    }
}

@Composable private fun PhoneFeaturedSkeleton(heroHeight: androidx.compose.ui.unit.Dp, edgeToEdge: Boolean, compact: Boolean) {
    val shimmer = rememberMediaShimmerBrush()
    val shape = RoundedCornerShape(if (edgeToEdge) 0.dp else 18.dp)
    Box(Modifier.fillMaxWidth().height(heroHeight).clip(shape).background(shimmer)) {
        Column(
            Modifier.align(Alignment.BottomStart).padding(horizontal = if (edgeToEdge) 20.dp else 16.dp, vertical = 20.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Box(Modifier.width(168.dp).height(22.dp).clip(RoundedCornerShape(8.dp)).background(Color.White.copy(alpha = 0.18f)))
            if (!compact) Box(Modifier.width(112.dp).height(13.dp).clip(RoundedCornerShape(6.dp)).background(Color.White.copy(alpha = 0.12f)))
        }
    }
}

@Composable private fun FeaturedCarousel(
    state: PhoneMediaHomeState,
    loader: ImageLoader,
    heroHeight: androidx.compose.ui.unit.Dp,
    compact: Boolean,
    immersive: Boolean,
    phoneImmersive: Boolean = false,
    tone: Color,
    parentScrolling: Boolean,
    onActiveId: (String?) -> Unit,
    onArtworkBitmap: (String, android.graphics.Bitmap) -> Unit,
    onAction: (PhoneMediaAction) -> Unit,
) {
    val entries = remember(state.featured.entries) { state.featured.entries.distinctBy { it.id }.take(5) }
    if (entries.isEmpty()) return
    val compactHeight = compact && heroHeight < 250.dp
    val largeText = LocalDensity.current.fontScale > 1.25f
    val pager = rememberPagerState { entries.size }
    var focused by remember { mutableStateOf(false) }
    var pressed by remember { mutableStateOf(false) }
    var hovered by remember { mutableStateOf(false) }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    var resumed by remember(lifecycle) { mutableStateOf(lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) }
    val accessibility = LocalContext.current.getSystemService(Context.ACCESSIBILITY_SERVICE) as AccessibilityManager
    var touchExploration by remember(accessibility) { mutableStateOf(accessibility.isTouchExplorationEnabled) }
    LaunchedEffect(pager.currentPage, entries) {
        onActiveId(entries.getOrNull(pager.currentPage)?.id)
    }
    DisposableEffect(accessibility) {
        val listener = AccessibilityManager.TouchExplorationStateChangeListener { touchExploration = it }
        accessibility.addTouchExplorationStateChangeListener(listener)
        onDispose { accessibility.removeTouchExplorationStateChangeListener(listener) }
    }
    DisposableEffect(lifecycle) {
        val observer = LifecycleEventObserver { _, _ -> resumed = lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED) }
        lifecycle.addObserver(observer)
        onDispose { lifecycle.removeObserver(observer) }
    }
    val canAdvance = state.carouselAutoAdvance && resumed && !touchExploration && !focused && !pressed && !hovered &&
        !parentScrolling && !state.interactionBlocked && !pager.isScrollInProgress && entries.size > 1
    LaunchedEffect(canAdvance, pager.currentPage, entries.size) {
        if (canAdvance) {
            kotlinx.coroutines.delay(5_000)
            pager.animateScrollToPage((pager.currentPage + 1) % entries.size)
        }
    }
    val edgeToEdge = immersive || phoneImmersive
    val isLightTheme = MaterialTheme.colorScheme.background.luminance() > 0.5f
    val heroShape = RoundedCornerShape(if (edgeToEdge) 0.dp else if (compact) 18.dp else 24.dp)
    val deepCinemaBlue = Color(0xFF0B1220)
    val blendedTone = lerp(deepCinemaBlue, tone, 0.52f)
    val darkNightCanvas = Color(0xFF0B101B)
    val lightGalleryCanvas = Color(0xFFF4F6FA)
    val bottomCanvas = if (isLightTheme) lightGalleryCanvas else darkNightCanvas
    val midMelt = lerp(blendedTone, bottomCanvas, 0.42f)
    val lateMelt = lerp(blendedTone, bottomCanvas, 0.80f)
    val cardShadowModifier = if (edgeToEdge) {
        Modifier
    } else {
        Modifier.shadow(
            elevation = if (isLightTheme) 5.dp else 4.dp,
            shape = heroShape,
            ambientColor = tone.copy(alpha = if (isLightTheme) 0.28f else 0.16f),
            spotColor = tone.copy(alpha = if (isLightTheme) 0.36f else 0.20f),
        )
    }
    Box(Modifier.fillMaxWidth().then(cardShadowModifier).clip(heroShape)) {
        HorizontalPager(pager, key = { entries[it].id }, pageSpacing = if (edgeToEdge) 0.dp else 12.dp, modifier = Modifier.fillMaxWidth()
            .onFocusChanged { focused = it.hasFocus }.focusGroup().pointerInput(Unit) {
                try { awaitPointerEventScope { while (true) {
                    val event = awaitPointerEvent()
                    pressed = event.changes.any { it.pressed }
                    if (event.type == PointerEventType.Enter) hovered = true
                    if (event.type == PointerEventType.Exit) hovered = false
                } } } finally { pressed = false; hovered = false }
            }) { index ->
            val entry = entries[index]
            Card(onClick = { onAction(PhoneMediaAction.OpenItem(entry.id)) }, shape = heroShape,
                border = if (edgeToEdge) null else BorderStroke(0.5.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f)),
                colors = CardDefaults.cardColors(containerColor = deepCinemaBlue)) {
                Box(Modifier.fillMaxWidth().height(heroHeight).clip(heroShape)) {
                    if (compact) {
                        val ground = lerp(deepCinemaBlue, blendedTone, 0.58f)
                        Box(Modifier.fillMaxSize().background(ground))
                        MediaImage(
                            entry.backdrop ?: entry.poster, loader,
                            Modifier.fillMaxSize(),
                            framed = false, alignment = BiasAlignment(0f, -0.30f),
                            maxDecodePx = 1080, showPlaceholder = false,
                            onBitmapLoaded = { onArtworkBitmap(entry.id, it) },
                        )
                        Box(Modifier.fillMaxSize().background(Brush.verticalGradient(
                            0f to Color.Black.copy(alpha = if (edgeToEdge) 0.55f else 0.10f),
                            0.13f to Color.Black.copy(alpha = if (edgeToEdge) 0.36f else 0.03f),
                            0.23f to Color.Transparent,
                            0.46f to Color.Transparent,
                            0.68f to ground.copy(alpha = 0.35f),
                            0.87f to ground.copy(alpha = 0.83f),
                            1f to if (edgeToEdge) bottomCanvas else ground,
                        )))
                    } else if (entry.backdrop != null) {
                        if (edgeToEdge) Box(Modifier.fillMaxSize().background(blendedTone))
                        MediaImage(
                            entry.backdrop,
                            loader,
                            Modifier.align(Alignment.CenterEnd).fillMaxHeight().fillMaxWidth(if (immersive) .79f else 1f),
                            framed = false,
                            alignment = BiasAlignment(0f, -0.22f),
                            maxDecodePx = 1440,
                            showPlaceholder = false,
                            onBitmapLoaded = { onArtworkBitmap(entry.id, it) },
                        )
                        if (edgeToEdge) Box(Modifier.fillMaxSize().background(Brush.horizontalGradient(
                            0f to blendedTone, .24f to blendedTone.copy(alpha = 0.92f), .58f to Color.Transparent)))
                        if (edgeToEdge) {
                            Box(Modifier.fillMaxSize().background(
                                Brush.verticalGradient(
                                    0.00f to Color.Black.copy(alpha = 0.56f),
                                    0.12f to Color.Black.copy(alpha = 0.42f),
                                    0.30f to Color.Transparent,
                                    0.48f to Color.Transparent,
                                    0.66f to blendedTone.copy(alpha = 0.42f),
                                    0.80f to midMelt.copy(alpha = 0.78f),
                                    0.92f to lateMelt.copy(alpha = 0.94f),
                                    1.00f to bottomCanvas,
                                ),
                            ))
                        } else {
                            val scrimAnchor = Color(0xFF090D16)
                            Box(Modifier.fillMaxSize().background(
                                Brush.horizontalGradient(
                                    0.00f to scrimAnchor.copy(alpha = 0.86f),
                                    0.34f to scrimAnchor.copy(alpha = 0.58f),
                                    0.66f to Color.Transparent,
                                ),
                            ))
                            Box(Modifier.fillMaxSize().background(
                                Brush.verticalGradient(
                                    0.00f to Color.Transparent,
                                    0.52f to Color.Transparent,
                                    0.80f to scrimAnchor.copy(alpha = 0.42f),
                                    1.00f to scrimAnchor.copy(alpha = 0.72f),
                                ),
                            ))
                        }
                    } else if (entry.poster != null) {
                        Box(Modifier.fillMaxSize().background(blendedTone))
                        MediaImage(
                            entry.poster,
                            loader,
                            Modifier.align(Alignment.CenterEnd).fillMaxHeight().aspectRatio(2f / 3f).padding(12.dp),
                            alignment = BiasAlignment(0f, -0.22f),
                            maxDecodePx = 960,
                            framed = false, showPlaceholder = false,
                            onBitmapLoaded = { onArtworkBitmap(entry.id, it) },
                        )
                        Box(Modifier.fillMaxSize().background(Brush.horizontalGradient(listOf(
                            blendedTone, blendedTone.copy(alpha = 0.88f), Color.Transparent))))
                        Box(Modifier.fillMaxSize().background(
                            if (edgeToEdge) {
                                Brush.verticalGradient(
                                    0.00f to Color.Black.copy(alpha = 0.52f),
                                    0.14f to Color.Black.copy(alpha = 0.36f),
                                    0.36f to Color.Transparent,
                                    0.72f to midMelt.copy(alpha = 0.72f),
                                    0.90f to lateMelt.copy(alpha = 0.94f),
                                    1.00f to bottomCanvas,
                                )
                            } else {
                                Brush.verticalGradient(
                                    0.00f to Color.Black.copy(alpha = 0.04f),
                                    0.45f to Color.Transparent,
                                    0.78f to blendedTone.copy(alpha = 0.80f),
                                    1.00f to blendedTone.copy(alpha = 0.96f),
                                )
                            }
                        ))
                    } else {
                        Box(Modifier.fillMaxSize().background(Brush.linearGradient(listOf(
                            deepCinemaBlue, Color(0xFF162238)))))
                        FilewayIcon(R.drawable.ic_video, null, Modifier.align(Alignment.CenterEnd)
                            .padding(24.dp).size(56.dp), tint = Color.White.copy(alpha = 0.24f))
                        if (edgeToEdge) {
                            Box(Modifier.fillMaxSize().background(Brush.verticalGradient(
                                0.55f to Color.Transparent,
                                0.85f to midMelt.copy(alpha = 0.72f),
                                1.00f to bottomCanvas,
                            )))
                        }
                    }
                    if (compact) {
                        // The entire slide opens details. The phone has no action row
                        // or metadata competing with the title and artwork.
                        Text(
                            entry.title,
                            modifier = Modifier.align(Alignment.BottomStart)
                                .padding(horizontal = 18.dp, vertical = if (edgeToEdge) 22.dp else 16.dp)
                                .padding(end = if (entries.size > 1) (entries.size * 11 + 7).dp else 0.dp),
                            color = Color.White,
                            style = if (largeText) phoneMediaTextStyle(19, 25, androidx.compose.ui.text.font.FontWeight.Bold)
                                else phoneMediaTextStyle(if (compactHeight) 22 else 24, 30, androidx.compose.ui.text.font.FontWeight.Bold),
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                    } else {
                        val metaText = entry.metaLine?.takeIf(String::isNotBlank) ?: mediaPosterSubtitle(entry)
                        val isLargeFloatingHero = !edgeToEdge && heroHeight >= 300.dp
                        Column(
                            Modifier.align(Alignment.BottomStart)
                                .widthIn(max = 540.dp)
                                .padding(
                                    start = if (immersive) 36.dp else 28.dp,
                                    end = if (entries.size > 1) 100.dp else 18.dp,
                                    bottom = 28.dp,
                                ),
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Text(
                                entry.title,
                                color = Color.White,
                                style = if (immersive) phoneMediaTextStyle(36, 44, androidx.compose.ui.text.font.FontWeight.Bold)
                                    else if (isLargeFloatingHero) phoneMediaTextStyle(32, 40, androidx.compose.ui.text.font.FontWeight.Bold)
                                    else phoneMediaTextStyle(24, 30, androidx.compose.ui.text.font.FontWeight.Bold),
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                            if (entry.primaryRating != null || !metaText.isNullOrBlank()) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    entry.primaryRating?.let { rating ->
                                        Surface(
                                            shape = CircleShape,
                                            color = Color.Black.copy(alpha = 0.42f),
                                            border = BorderStroke(0.5.dp, Color.White.copy(alpha = 0.24f)),
                                        ) {
                                            Row(
                                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.spacedBy(4.dp),
                                            ) {
                                                Text(
                                                    "${rating.source} ${mediaPosterRatingLabel(rating)}",
                                                    color = PhoneMediaInk.ratingAmber,
                                                    style = PhoneMediaType.badge.copy(
                                                        fontWeight = androidx.compose.ui.text.font.FontWeight.SemiBold,
                                                        fontFeatureSettings = "tnum",
                                                    ),
                                                    maxLines = 1,
                                                )
                                            }
                                        }
                                    }
                                    if (!metaText.isNullOrBlank()) {
                                        Text(
                                            metaText,
                                            color = Color.White.copy(alpha = 0.88f),
                                            style = PhoneMediaType.secondary,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    }
                                }
                            }
                            entry.summaryLine?.takeIf(String::isNotBlank)?.let { summary ->
                                Text(
                                    summary,
                                    color = Color.White.copy(alpha = 0.76f),
                                    style = PhoneMediaType.secondary,
                                    maxLines = if (immersive) 2 else 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            val direct = entry.canPlay && !entry.series
                            val label = if (entry.series) "查看剧集" else if (direct) "立即播放" else "查看详情"
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                Surface(
                                    onClick = {
                                        onAction(if (direct) PhoneMediaAction.Play(entry.id, kind = MediaTargetKind.ITEM)
                                            else PhoneMediaAction.OpenItem(entry.id))
                                    },
                                    shape = RoundedCornerShape(12.dp),
                                    color = Color.White.copy(alpha = 0.96f),
                                    contentColor = Color(0xFF101928),
                                    modifier = Modifier.widthIn(max = 220.dp),
                                ) {
                                    Row(Modifier.heightIn(min = 48.dp).padding(horizontal = 16.dp, vertical = 6.dp),
                                        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                        if (direct) FilewayIcon(R.drawable.media_ic_play_fill, null, Modifier.size(16.dp))
                                        Text(label, style = PhoneMediaType.action, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    }
                                }
                                if (direct) {
                                    TextButton(onClick = { onAction(PhoneMediaAction.OpenItem(entry.id)) }) {
                                        Text("查看详情", style = PhoneMediaType.action, color = Color.White)
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
        if (entries.size > 1) {
            // Reserve this same strip at the end of the title, including during swipes.
            val bottom = if (!compact) 28.dp else if (edgeToEdge) 22.dp else 16.dp
            val line = if (largeText) 25.sp else 30.sp
            val stripHeight = if (compact) with(LocalDensity.current) { line.toDp() } else 48.dp
            Box(Modifier.align(Alignment.BottomEnd).padding(end = if (compact) 18.dp else 28.dp, bottom = bottom)
                .height(stripHeight), contentAlignment = Alignment.Center) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    repeat(entries.size) { index ->
                        val active = index == pager.currentPage
                        if (compact) {
                            val color by animateColorAsState(
                                if (active) Color.White else Color.White.copy(alpha = 0.42f),
                                tween(160), label = "phoneHeroDot",
                            )
                            Box(Modifier.size(6.dp).background(color, CircleShape))
                        } else {
                            val dotWidth by animateDpAsState(if (active) 16.dp else 5.dp, tween(220), label = "heroDot")
                            Box(Modifier.width(dotWidth).height(5.dp).clip(CircleShape)
                                .background(if (active) Color.White else Color.White.copy(alpha = 0.42f)))
                        }
                    }
                }
            }
        }
    }
}

@Composable private fun ContinueCard(entry: MediaContinue, loader: ImageLoader, onAction: (PhoneMediaAction) -> Unit,
    onMenuChanged: (Boolean) -> Unit) {
    var menu by remember(entry.id) { mutableStateOf(false) }
    val updateMenu by rememberUpdatedState(onMenuChanged)
    DisposableEffect(entry.id) { onDispose { if (menu) updateMenu(false) } }
    val setMenu: (Boolean) -> Unit = { menu = it; updateMenu(it) }
    val cardShape = RoundedCornerShape(PhoneMediaRadius.card)
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (pressed) 0.97f else 1f,
        animationSpec = spring(stiffness = Spring.StiffnessMediumLow),
        label = "continuePress",
    )
    Column(Modifier.width(216.dp)) {
        Card(
            onClick = { onAction(if (entry.playable) PhoneMediaAction.Play(entry.id, kind = MediaTargetKind.CONTINUE) else PhoneMediaAction.OpenItem(entry.item.id)) },
            enabled = !entry.removing,
            interactionSource = interaction,
            modifier = Modifier
                .graphicsLayer { scaleX = scale; scaleY = scale }
                .semantics { contentDescription = "继续观看 ${entry.item.title}，${entry.progressLabel}" },
            shape = cardShape,
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
        ) {
            Box(Modifier.fillMaxWidth().aspectRatio(16f / 9f).clip(cardShape)) {
                val art = entry.item.backdrop ?: entry.item.poster
                var artLoaded by remember(entry.id, art) { mutableStateOf(false) }
                MediaImage(
                    art,
                    loader,
                    Modifier.fillMaxSize(),
                    framed = false,
                    alignment = BiasAlignment(0f, -0.15f),
                    placeholderTitle = entry.item.title,
                    placeholderSubtitle = mediaPosterSubtitle(entry.item),
                    placeholderStyle = EditorialArtworkStyle.LANDSCAPE,
                    onLoadedChange = { artLoaded = it },
                )
                if (artLoaded) {
                    Box(Modifier.matchParentSize().background(Brush.verticalGradient(
                        0.50f to Color.Transparent, 1.0f to Color.Black.copy(alpha = 0.68f))))
                }
                Box(
                    Modifier
                        .align(Alignment.Center)
                        .size(42.dp)
                        .background(Color.Black.copy(alpha = 0.44f), CircleShape)
                        .border(0.5.dp, Color.White.copy(alpha = 0.28f), CircleShape),
                    contentAlignment = Alignment.Center,
                ) {
                    FilewayIcon(
                        R.drawable.media_ic_play_fill,
                        null,
                        Modifier.size(18.dp).offset(x = 1.5.dp),
                        tint = Color.White,
                    )
                }
                val remaining = if (entry.removing) "正在移出…" else entry.progressLabel.takeIf(String::isNotBlank)
                if (remaining != null) {
                    Surface(
                        modifier = Modifier.align(Alignment.BottomEnd).padding(end = 8.dp, bottom = 9.dp),
                        shape = RoundedCornerShape(6.dp),
                        color = Color.Black.copy(alpha = 0.64f),
                        border = BorderStroke(0.5.dp, Color.White.copy(alpha = 0.14f)),
                    ) {
                        Text(
                            remaining,
                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                            style = PhoneMediaType.badge.copy(fontFeatureSettings = "tnum"),
                            color = Color.White,
                            maxLines = 1,
                        )
                    }
                }
                entry.progress?.takeIf { it.isFinite() }?.let { fraction ->
                    Box(Modifier.align(Alignment.BottomStart).fillMaxWidth().height(3.dp)
                        .background(Color.White.copy(alpha = 0.28f))) {
                        Box(Modifier.fillMaxHeight().fillMaxWidth(fraction.coerceIn(0f, 1f))
                            .background(MaterialTheme.colorScheme.primary))
                    }
                }
            }
        }
        Row(Modifier.fillMaxWidth().padding(top = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(entry.item.title, style = PhoneMediaType.action, color = MaterialTheme.colorScheme.onBackground,
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
                val sub = mediaPosterSubtitle(entry.item)
                if (!sub.isNullOrBlank()) Text(sub, style = PhoneMediaType.badge.copy(fontWeight = androidx.compose.ui.text.font.FontWeight.Normal),
                    color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                entry.item.availability?.let { Text(it, style = PhoneMediaType.badge,
                    color = MaterialTheme.colorScheme.error, maxLines = 1, overflow = TextOverflow.Ellipsis) }
            }
            Box {
                IconButton(onClick = { setMenu(true) }, modifier = Modifier.size(36.dp)) {
                    FilewayIcon(R.drawable.ic_more_vert, "${entry.item.title}的更多操作", Modifier.size(18.dp),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                DropdownMenu(menu, { setMenu(false) }) {
                    FilewayMenuItem("查看详情", { setMenu(false); onAction(PhoneMediaAction.OpenItem(entry.item.id)) })
                    if (entry.canStartOver) FilewayMenuItem("从头播放", {
                        setMenu(false); onAction(PhoneMediaAction.Play(entry.id, true, MediaTargetKind.CONTINUE))
                    }, enabled = entry.playable && !entry.removing)
                    if (entry.canRemove) FilewayMenuItem("移出继续观看", {
                        setMenu(false); onAction(PhoneMediaAction.RemoveContinue(entry.id))
                    }, enabled = !entry.removing)
                }
            }
        }
    }
}
