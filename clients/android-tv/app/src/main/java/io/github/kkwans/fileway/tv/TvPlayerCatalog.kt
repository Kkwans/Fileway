package io.github.kkwans.fileway.tv

import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.kkwans.fileway.tv.medialibrary.TvCatalogArtworkRequests
import io.github.kkwans.nasfilebrowser.app.SessionContext
import io.github.kkwans.nasfilebrowser.data.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first

internal enum class TvCatalogSheet { STORY, SOURCES, EPISODES }

internal val LocalTvPlayerCatalog = compositionLocalOf<TvPlayerCatalog?> { null }
internal val LocalTvCatalogSheet = compositionLocalOf<(TvCatalogSheet) -> Unit> { {} }

// Match the library's 50-page episode lookup budget. Opaque cursors cannot be compared by value here.
private const val MaxCatalogPages = 50

/** Owned by one playback epoch. Browsing a season never changes the active episode. */
internal class TvPlayerCatalog(
    private val model: TvModel, private val owner: SessionContext, private val repository: MediaLibraryRepository,
    val variant: MediaCatalogVariant, private val epoch: Long, private val scope: CoroutineScope,
    val art: TvCatalogArtworkRequests,
) {
    var detail by mutableStateOf<MediaCatalogDetail.Complete?>(null)
        private set
    var episodeContext by mutableStateOf<MediaCatalogEpisodeContext?>(null)
        private set
    var seasons by mutableStateOf<List<MediaCatalogSeason>>(emptyList())
        private set
    var activeEpisodes by mutableStateOf<List<MediaCatalogEpisode>>(emptyList())
        private set
    var preview by mutableStateOf<MediaCatalogSeason?>(null)
        private set
    var episodes by mutableStateOf<List<MediaCatalogEpisode>>(emptyList())
        private set
    var sources by mutableStateOf<List<MediaCatalogVariant>>(emptyList())
        private set
    var loading by mutableStateOf(false)
        private set
    var switching by mutableStateOf(false)
        private set
    private var detailError by mutableStateOf<String?>(null)
    private var seasonError by mutableStateOf<String?>(null)
    private var switchError by mutableStateOf<String?>(null)
    private var sourceFailure by mutableStateOf<String?>(null)
    var sourcesLoading by mutableStateOf(false)
        private set
    var sourcesLoaded by mutableStateOf(false)
        private set
    private var sourceJob: Job? = null
    private var retrySwitch: (() -> Unit)? = null
    private var switchTarget: String? = null
    // Ephemeral per-playback focus anchors. Do not persist private refs or hold artwork here.
    private val episodeAnchors = mutableMapOf<String, String>()
    fun episodeAnchor(seasonId: String): String? = episodeAnchors[seasonId]
    fun rememberEpisode(episode: MediaCatalogEpisode) {
        if (!revoked && current()) episodeAnchors[episode.seasonId] = episode.ref.itemId
    }
    private var readJob: Job? = null
    private var switchJob: Job? = null
    private var revoked by mutableStateOf(false)
    private val accessError get() = if (revoked && !loading) "作品已不可访问，请重新读取" else null
    val error get() = accessError ?: switchError ?: detailError
    val episodeError get() = accessError ?: switchError ?: seasonError
    val storyError get() = error ?: seasonError.takeIf { preview == null }
    val sourceError get() = accessError ?: sourceFailure
    val activeIndex by derivedStateOf { activeEpisodes.indexOfFirst { it.ref == variant.ref } }
    val activeEpisode get() = activeEpisodes.getOrNull(activeIndex)
    val activeSeason get() = seasons.firstOrNull { it.ref == episodeContext?.season }
    val series get() = episodeContext != null
    val accessible get() = !revoked
    val quality get() = variant.resolution?.takeIf { !revoked && it.isNotBlank() }
    val title get() = if (revoked) "影视作品" else detail?.card?.title ?: detail?.detail?.item?.title ?: variant.displayName
    val overview get() = activeEpisode?.overview?.takeIf { it.isNotBlank() }
        ?: detail?.detail?.fields?.get("plot")?.values?.firstOrNull()
    val chapter get() = activeEpisode?.let {
        val label = "第 ${it.episodeNumber} 集"
        listOfNotNull(activeSeason?.label, label, it.card.title.takeIf { name ->
            name.isNotBlank() && name.replace(" ", "") != label.replace(" ", "") }).joinToString(" · ")
    }

    private fun current() = model.context === owner && epoch == model.media.controlEpoch &&
        model.media.catalogVariant() === variant && repository.scope.matchesTvSession(owner)

    private suspend fun <T> read(result: MediaReadResult<T>): T {
        currentCoroutineContext().ensureActive()
        if (!current() || result.scope != repository.scope) throw CancellationException("播放来源已变化")
        return when (result) {
            is MediaReadResult.Success -> result.value
            is MediaReadResult.Failure -> {
                if (result.error.kind in setOf(MediaFailureKind.AUTHENTICATION, MediaFailureKind.FORBIDDEN,
                        MediaFailureKind.NOT_FOUND, MediaFailureKind.CURSOR_STALE,
                        MediaFailureKind.CURSOR_EXPIRED, MediaFailureKind.CONFLICT)) {
                    revoked = true
                    readJob?.cancel()
                    sourceJob?.cancel()
                    loading = false
                    sourcesLoading = false
                    sourcesLoaded = false
                    sourceFailure = null
                    detailError = null
                    seasonError = null
                    switchError = null
                    retrySwitch = null
                    detail = null
                    episodeContext = null
                    activeEpisodes = emptyList()
                    episodes = emptyList()
                    seasons = emptyList()
                    preview = null
                    episodeAnchors.clear()
                    sources = emptyList()
                    switching = false
                    switchJob?.cancel()
                    throw CancellationException("影视资料授权或版本已失效")
                }
                error("影视资料暂不可用")
            }
        }
    }

    private suspend fun loadDetail(ref: MediaCatalogRef): MediaCatalogDetail.Complete {
        var cursor: MediaCatalogCursor? = null
        repeat(MaxCatalogPages) {
            when (val part = read(repository.catalogDetail(ref, cursor))) {
                is MediaCatalogDetail.Complete -> return part
                is MediaCatalogDetail.Partial -> cursor = part.nextCursor
            }
        }
        error("作品资料分页超出限制")
    }

    private suspend fun <T> pages(request: suspend (MediaCatalogCursor?) -> MediaCatalogPage<T>): List<T> {
        val rows = mutableListOf<T>()
        var cursor: MediaCatalogCursor? = null
        repeat(MaxCatalogPages) {
            val page = request(cursor)
            check(page.state == MediaCatalogPageState.READY ||
                (page.state == MediaCatalogPageState.PARTIAL && page.nextCursor != null))
            rows.addAll(page.items)
            cursor = page.nextCursor
            if (cursor == null) return rows
            check(page.items.isNotEmpty())
        }
        error("季集分页超出限制")
    }

    private suspend fun seasonItems(season: MediaCatalogSeason) =
        pages { read(repository.episodes(season.series, season, 100, it)) }.distinctBy { it.ref }

    private fun request(failure: () -> Unit, block: suspend () -> Unit) {
        readJob?.cancel()
        loading = true
        readJob = scope.launch {
            try {
                block()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                if (isActive && current()) failure()
            } finally {
                if (isActive) loading = false
            }
        }
    }

    fun reload() {
        if (loading || !current()) return
        detailError = null
        seasonError = null
        switchError = null
        retrySwitch = null
        request(failure = {
            detailError = "未能读取影视资料，请重试"
            if (series) seasonError = detailError
        }) {
            val context = read(repository.episodeContext(variant.ref))
            if (!revoked) episodeContext = context
            try {
                detail = loadDetail(context?.series ?: variant.ref)
                episodeContext = context
                revoked = false
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                currentCoroutineContext().ensureActive()
                if (revoked || context == null) throw failure
                detailError = "未能读取作品详情，请重试"
            }
            if (context != null) loadActiveSeason(context)
            else {
                preview = null
                seasons = emptyList()
                activeEpisodes = emptyList()
                episodes = emptyList()
            }
        }
    }

    private suspend fun loadActiveSeason(context: MediaCatalogEpisodeContext) {
        preview = null
        seasons = emptyList()
        activeEpisodes = emptyList()
        episodes = emptyList()
        try {
            val available = pages { read(repository.seasons(context.series, 100, it)) }.distinctBy { it.ref }
            val season = available.first { it.ref == context.season }
            val items = seasonItems(season)
            check(items.any { it.ref == variant.ref })
            seasons = available
            activeEpisodes = items
            preview = season
            episodes = items
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            currentCoroutineContext().ensureActive()
            seasonError = "未能读取季集，请重试"
        }
    }

    fun retryEpisodes() {
        if (loading || switching || !current()) return
        val context = episodeContext
        val season = preview
        val retry = retrySwitch
        when {
            revoked || context == null -> reload()
            retry != null -> retry()
            season != null -> previewSeason(season)
            else -> {
                seasonError = null
                request(failure = { seasonError = "未能读取季集，请重试" }) { loadActiveSeason(context) }
            }
        }
    }

    fun retryStory() {
        if (switchError != null || (detailError == null && seasonError != null)) retryEpisodes()
        else reload()
    }

    fun previewSeason(season: MediaCatalogSeason) {
        if (season !in seasons || !current() || revoked || (loading && (preview == null || season == preview))) return
        seasonError = null
        switchError = null
        retrySwitch = null
        request(failure = { seasonError = "未能读取本季分集，请重试" }) {
            preview = season
            episodes = emptyList()
            episodes = if (season == activeSeason) activeEpisodes else seasonItems(season)
        }
    }

    fun loadSources(refresh: Boolean = false) {
        if (revoked || !current() || sourcesLoading || (!refresh && (sourcesLoaded || sourceFailure != null))) return
        sourcesLoading = true
        sourcesLoaded = false
        sources = emptyList()
        sourceFailure = null
        sourceJob = scope.launch {
            var cursor: MediaCatalogCursor? = null
            val choices = mutableListOf<MediaCatalogVariant>()
            try {
                repeat(MaxCatalogPages) {
                    val page = read(repository.playbackVariants(variant.ref, limit = 100, cursor = cursor))
                    check(page.items.all { it.ref == variant.ref })
                    choices.addAll(page.items)
                    cursor = page.nextCursor
                    if (cursor == null) {
                        sources = choices
                        sourcesLoaded = true
                        return@launch
                    }
                    check(page.items.isNotEmpty())
                }
                error("片源分页超出限制")
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                if (isActive && current()) sourceFailure = "未能读取片源，请重试"
            } finally {
                if (isActive) sourcesLoading = false
            }
        }
    }

    fun isCurrent(source: MediaCatalogVariant) = variant.ref == source.ref && variant.editionId == source.editionId &&
        variant.variantId == source.variantId && variant.bindingId == source.bindingId &&
        variant.identityEpoch == source.identityEpoch && variant.fileRevision == source.fileRevision &&
        variant.mappingRevision == source.mappingRevision

    fun selectSource(source: MediaCatalogVariant) {
        if (!current() || revoked || !sourcesLoaded || source !in sources || !source.available || isCurrent(source)) return
        switchJob?.cancel()
        model.media.selectCatalogSource(source, epoch)
    }

    private fun adjacentSeason(delta: Int) = activeSeason?.let { seasons.getOrNull(seasons.indexOf(it) + delta) }
    fun canMove(delta: Int): Boolean = !revoked && activeIndex >= 0 &&
        (activeEpisodes.getOrNull(activeIndex + delta)?.card?.actions?.can(MediaCatalogAction.PLAY)
            ?: (adjacentSeason(delta) != null))

    private fun switchTo(key: String, find: suspend () -> MediaCatalogEpisode?) {
        if (!current() || revoked || (switching && switchTarget == key)) return
        switchJob?.cancel()
        switchTarget = key
        switching = true
        switchJob = scope.launch {
            switchError = null
            retrySwitch = null
            try {
                val target = checkNotNull(find())
                check(target.card.actions.can(MediaCatalogAction.PLAY))
                model.media.selectCatalogEpisode(target.ref.itemId) { isActive && current() && !revoked }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                if (isActive && current() && !revoked) {
                    retrySwitch = { switchTo(key, find) }
                    switchError = "未能切换分集，请检查片源和播放权限后重试"
                }
            } finally {
                if (isActive) switching = false
            }
        }
    }

    fun selectEpisode(target: MediaCatalogEpisode) {
        if (target.ref != variant.ref && target.card.actions.can(MediaCatalogAction.PLAY) &&
            (target in episodes || target in activeEpisodes)) {
            switchTo("episode/${target.ref.itemId}") { target }
        }
    }

    fun move(delta: Int) {
        if (!canMove(delta)) return
        switchTo("move/$delta") {
            activeEpisodes.getOrNull(activeIndex + delta) ?: adjacentSeason(delta)?.let { season ->
                val items = seasonItems(season)
                if (delta < 0) items.lastOrNull() else items.firstOrNull()
            }
        }
    }

    fun cancel() {
        readJob?.cancel()
        sourceJob?.cancel()
        switchJob?.cancel()
        loading = false
        sourcesLoading = false
        switching = false
    }
}

@Composable
internal fun rememberTvPlayerCatalog(model: TvModel, epoch: Long, ready: Boolean): TvPlayerCatalog? {
    val owner = model.context ?: return null
    val repository = model.media.playbackRepository() ?: return null
    val variant = model.media.catalogVariant() ?: return null
    val health by owner.api.sessionHealth.collectAsStateWithLifecycle()
    if (health?.code == SessionHealthCode.EXPIRED || health?.code == SessionHealthCode.ACCOUNT_CHANGED ||
        !repository.scope.matchesTvSession(owner)) return null
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val catalog = remember(epoch, owner, repository, variant) {
        TvPlayerCatalog(model, owner, repository, variant, epoch, scope,
            TvCatalogArtworkRequests(owner, repository, context))
    }
    // A temporary busy state (seek or subtitle operation) does not change the catalog's owner.
    val readyState = rememberUpdatedState(ready)
    LaunchedEffect(catalog) {
        snapshotFlow { readyState.value }.first { it }
        catalog.reload()
    }
    DisposableEffect(catalog) { onDispose { catalog.cancel() } }
    return catalog
}
