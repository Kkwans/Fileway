package io.github.kkwans.nasfilebrowser.ui

import androidx.compose.runtime.*
import coil3.ImageLoader
import io.github.kkwans.nasfilebrowser.data.*
import io.github.kkwans.nasfilebrowser.ui.medialibrary.*
import io.github.kkwans.nasfilebrowser.ui.medialibrary.MediaArtwork
import kotlinx.coroutines.launch

@Composable
internal fun TvCatalogEpisodePicker(info: TvMatchedMediaInfo, context: TvCatalogEpisodeContext, loader: ImageLoader,
    onSelect: (String) -> Unit, onDismiss: () -> Unit) {
    val repository = info.binding.repository
    val series = context.parents.series
    var seasons by remember(series) { mutableStateOf(MediaSection<MediaCatalogSeason>()) }
    var seasonCursor by remember(series) { mutableStateOf<MediaCatalogCursor?>(null) }
    var selectedSeason by remember(context) { mutableStateOf(context.parents.season.itemId) }
    var grid by remember(series) { mutableStateOf(false) }
    val scope = rememberCoroutineScope()

    suspend fun readSeasons(cursor: MediaCatalogCursor? = null) {
        if (seasons.loading) return
        seasons = seasons.copy(loading = true, problem = null)
        try {
            when (val result = repository.seasons(series, cursor = cursor)) {
                is MediaReadResult.Success -> {
                    val page = result.value
                    val rows = if (cursor == null) page.items else (seasons.entries + page.items).distinctBy { it.ref }
                    seasonCursor = page.nextCursor
                    seasons = MediaSection(rows, hasMore = page.nextCursor != null)
                }
                is MediaReadResult.Failure -> seasons = seasons.copy(problem = MediaProblem("无法读取季信息", "请检查影视库连接后重试", "重试"))
            }
        } finally { seasons = seasons.copy(loading = false) }
    }
    LaunchedEffect(repository, series) { readSeasons() }

    key(selectedSeason) {
        val seasonId = selectedSeason
        var episodes by remember { mutableStateOf(MediaSection<MediaEpisode>()) }
        var episodeCursor by remember { mutableStateOf<MediaCatalogCursor?>(null) }
        var anchor by remember { mutableStateOf(context.playing.itemId) }
        val seasonScope = rememberCoroutineScope()
        suspend fun readEpisodes(cursor: MediaCatalogCursor? = null) {
            if (episodes.loading) return
            episodes = episodes.copy(loading = true, problem = null)
            try {
                when (val result = repository.episodesById(series, seasonId, cursor = cursor)) {
                    is MediaReadResult.Success -> {
                        val page = result.value
                        val rows = page.items.map { episode ->
                            val card = episode.card
                            val playing = context.playing == episode.ref
                            val playable = card.actions.can(MediaCatalogAction.PLAY)
                            MediaEpisode(episode.ref.itemId, "第 ${episode.episodeNumber} 集", card.title,
                                if (playing) "正在 TV 播放" else episode.playback?.label.orEmpty(),
                                image = phoneMediaEpisodeImage(card.artwork?.let { MediaArtwork(catalog = it) },
                                    card.backdrop?.let { MediaArtwork(catalog = it) }),
                                progress = episode.progress, playable = playable, overview = episode.overview,
                                unavailableReason = "当前没有可播放片源".takeUnless { playable })
                        }
                        episodeCursor = page.nextCursor
                        episodes = MediaSection(if (cursor == null) rows else (episodes.entries + rows).distinctBy { it.id },
                            hasMore = page.nextCursor != null)
                    }
                    is MediaReadResult.Failure -> episodes = episodes.copy(problem = MediaProblem("无法读取此季剧集", "请检查影视库连接后重试", "重试"))
                }
            } finally { episodes = episodes.copy(loading = false) }
        }
        LaunchedEffect(repository, series, seasonId) { readEpisodes() }

        val state = PhoneMediaDetailState(scopeKey = "tv-catalog", id = series.itemId, revision = "", title = info.title,
            isSeries = true, seasons = seasons.entries.map { MediaSeason(it.ref.itemId, it.label) },
            seasonsLoading = seasons.loading, seasonsHasMore = seasons.hasMore, seasonsProblem = seasons.problem,
            selectedSeason = seasonId, episodes = episodes, canOpenEpisodeDetails = false, canSelectEpisodeSources = false)
        CompositionLocalProvider(LocalMediaArtworkBinding provides info.binding) {
            PhoneMediaEpisodePicker(state, loader, action = { action ->
                when (action) {
                    is PhoneMediaAction.SelectSeason -> selectedSeason = action.id
                    is PhoneMediaAction.Play -> if (action.id != context.playing.itemId) onSelect(action.id)
                    is PhoneMediaAction.LoadMore -> when (action.section) {
                        "seasons" -> seasonCursor?.let { scope.launch { readSeasons(it) } }
                        "episodes" -> episodeCursor?.let { seasonScope.launch { readEpisodes(it) } }
                        else -> Unit
                    }
                    is PhoneMediaAction.Retry -> when (action.section) {
                        "seasons" -> scope.launch { readSeasons() }
                        "episodes" -> seasonScope.launch { readEpisodes() }
                        else -> Unit
                    }
                    else -> Unit
                }
            }, grid = grid, onGrid = { grid = it }, anchor = anchor, onAnchor = { anchor = it }, onDismiss = onDismiss)
        }
    }
}
