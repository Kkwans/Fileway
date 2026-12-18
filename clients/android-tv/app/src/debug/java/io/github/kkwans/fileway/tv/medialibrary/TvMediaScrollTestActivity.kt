package io.github.kkwans.fileway.tv.medialibrary

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTagsAsResourceId
import androidx.tv.material3.Text
import coil3.ImageLoader
import io.github.kkwans.fileway.tv.TvDisplayEnvironment
import io.github.kkwans.fileway.tv.TvDisplayPreferences

class TvMediaScrollTestActivity : ComponentActivity() {
    private var screen by mutableStateOf<String?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        screen = intent.getStringExtra("screen")
        val loader = ImageLoader(this)
        val firstPage = List(30) { index -> TvMediaCard("item_$index", "测试影片 $index", yearLabel = "2024") }
        setContent {
            TvDisplayEnvironment(TvDisplayPreferences(), safePercent = 5, playing = false) {
                Box(Modifier.fillMaxSize().semantics { testTagsAsResourceId = true }) {
                    var mode by remember { mutableStateOf(TvMediaSearchMode.WORKS) }
                    var more by remember { mutableStateOf(false) }
                    val cards = if (more) firstPage + TvMediaCard("item_30", "测试影片 30") else firstPage
                    var category by remember { mutableStateOf("movie") }
                    var target by remember {
                        mutableStateOf<TvMediaFocusTarget?>(when (screen) {
                            "library" -> TvMediaFocusTarget(category, "category")
                            "detail-busy" -> null
                            else -> TvMediaFocusTarget(firstPage.first().id, "poster")
                        })
                    }
                    val binding = TvMediaFocusBinding(target?.id, target?.origin, { _, _ -> }, { target = null })
                    CompositionLocalProvider(LocalTvMediaFocusBinding provides binding) {
                        TvMediaTheme {
                            when (screen) {
                                "library" -> {
                                    TvMediaHome(
                                        state = TvMediaHomeState(
                                            scopeKey = "empty-category-fixture",
                                            shelves = listOf(TvMediaShelf("catalog", "我的片库",
                                                items = if (category == "movie") cards.take(6) else emptyList())),
                                            categories = listOf(TvMediaCategory("movie", "电影"), TvMediaCategory("series", "剧集")),
                                            selectedCategory = category,
                                        ),
                                        imageLoader = loader,
                                        onItem = {},
                                        onContinue = {},
                                        onCategory = { category = it; target = TvMediaFocusTarget(it, "category") },
                                        libraryOnly = true,
                                    )
                                }
                                "home" -> TvMediaHome(
                                    state = TvMediaHomeState(
                                        scopeKey = "home-bands-fixture",
                                        featured = firstPage.take(4),
                                        shelves = listOf(TvMediaShelf("private", "私人片库", firstPage.take(6))),
                                    ),
                                    imageLoader = loader,
                                    onItem = {},
                                    onContinue = {},
                                )
                                "detail-busy" -> {
                                    TvMediaDetail(
                                        state = TvMediaDetailState(
                                            scopeKey = "busy-detail-fixture",
                                            item = TvMediaCard("lib_1/item_1", "测试影视"),
                                            userStateBusy = true,
                                            episodes = listOf(TvMediaEpisode("episode_1", "测试分集", "第 1 集")),
                                            episodesLoading = true,
                                        ),
                                        imageLoader = loader,
                                        onBack = {},
                                        onToggleFavorite = {},
                                        onToggleWatched = {},
                                        onMoreEpisodes = {},
                                    )
                                }
                                "works" -> {
                                    TvMediaWorksPage(
                                        header = { Text("测试作品页") },
                                        cards = cards,
                                        imageLoader = loader,
                                        loading = false,
                                        error = null,
                                        emptyMessage = "暂无作品",
                                        hasMore = !more,
                                        onItem = {},
                                        onRetry = {},
                                        onMore = { more = true },
                                    )
                                }
                                else -> {
                                    TvMediaSearchScreen("测试", true, mode,
                                        entries = cards, loading = false, error = null, hasMore = !more,
                                        people = emptyList(), peopleLoading = false, peopleError = null, peopleHasMore = false,
                                        files = emptyList(), filesLoading = false, filesError = null, filesHasMore = false,
                                        collections = emptyList(), collectionsLoading = false, collectionsError = null, collectionsHasMore = false,
                                        canSearchFiles = false, canSearchCollections = false, imageLoader = loader, personPortrait = { null },
                                        onQuery = {}, onSubmit = {}, onMode = { mode = it }, onBack = {}, onItem = {},
                                        onPerson = { _, _ -> }, onCollection = { _, _ -> }, onRetry = {}, onMore = { more = true })
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
