package io.github.kkwans.fileway.tv.medialibrary

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.BiasAlignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.tv.material3.Icon
import androidx.tv.material3.Text
import coil3.ImageLoader
import io.github.kkwans.fileway.design.R as Art
import io.github.kkwans.fileway.tv.*
import io.github.kkwans.nasfilebrowser.app.SessionContext
import io.github.kkwans.nasfilebrowser.data.*
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import java.util.Locale

private fun ugreenScoreLabel(score: Double): String? =
    score.takeIf { it > 0.0 && it.isFinite() }?.let {
        if (it % 1.0 == 0.0) String.format(Locale.US, "%.0f", it)
        else String.format(Locale.US, "%.1f", it)
    }

private fun ugreenDurationLabel(durationMs: Long): String? =
    (durationMs / 60_000L).takeIf { it > 0L }?.let { "$it 分钟" }

private fun ugreenVideoToCard(
    video: UGreenVideo,
    art: TvCatalogArtworkRequests,
): TvMediaCard {
    val score = ugreenScoreLabel(video.score)
    val ratings = if (score != null) {
        listOf(TvMediaRating(TvMediaRatingSource.UGREEN, score))
    } else emptyList()
    val clarity = ugreenClarityLabel(video.clarity).takeIf { it.isNotBlank() }
    val kindLabel = if (video.type == 2) "剧集" else "电影"
    return TvMediaCard(
        id = "${video.libraryId}/${video.id}",
        title = video.name,
        poster = video.poster?.let { art.forEndpoint(it.url) },
        backdrop = video.backdrop?.let { art.forEndpoint(it.url) },
        yearLabel = video.year.takeIf { it > 0 }?.toString(),
        kindLabel = kindLabel,
        extentLabel = listOfNotNull(ugreenDurationLabel(video.durationMs), clarity).joinToString(" · ").ifBlank { null },
        overview = video.introduction.trim().takeIf(String::isNotBlank) ?: video.tagline.trim().takeIf(String::isNotBlank),
        ratings = ratings,
        canPlay = true,
        canFavorite = false,
    )
}

private fun ugreenRolePriority(department: String): Int = when {
    department.contains("Direct", ignoreCase = true) || department.contains("导演") -> 0
    department.contains("Act", ignoreCase = true) || department.contains("演") -> 1
    department.contains("Writ", ignoreCase = true) || department.contains("编剧") -> 2
    else -> 3
}

private fun formatUGreenRole(actor: UGreenActor): String {
    val dept = actor.department.trim()
    val role = actor.role.trim().removePrefix("饰").trim()
    return when (ugreenRolePriority(dept)) {
        0 -> "导演"
        2 -> "编剧"
        1 -> role.ifBlank { "演员" }
        else -> when {
            dept.equals("Production", ignoreCase = true) -> "制片"
            dept.equals("Producer", ignoreCase = true) -> "制片"
            dept.equals("Camera", ignoreCase = true) -> "摄影"
            dept.equals("Sound", ignoreCase = true) -> "音效"
            dept.equals("Editing", ignoreCase = true) -> "剪辑"
            dept.isNotBlank() -> dept
            role.isNotBlank() -> role
            else -> ""
        }
    }
}

/** Deduplicates people across multiple jobs (e.g. director + writer) and keeps director-first ordering. */
private fun ugreenMergedPeople(
    actors: List<UGreenActor>,
    art: TvCatalogArtworkRequests,
): List<TvMediaPerson> {
    data class Acc(
        val id: String,
        val name: String,
        val priority: Int,
        val jobs: LinkedHashSet<String>,
        val portrait: TvMediaArtwork?,
    )
    val grouped = linkedMapOf<String, Acc>()
    actors.forEach { actor ->
        val name = actor.name.trim()
        if (name.isBlank()) return@forEach
        val key = if (actor.id > 0L) "p:${actor.id}" else "n:${name.lowercase(Locale.ROOT)}"
        val prio = ugreenRolePriority(actor.department)
        val job = formatUGreenRole(actor)
        val portrait = actor.avatar?.let { art.forEndpoint(it.url) }
        val existing = grouped[key]
        if (existing == null) {
            val jobs = LinkedHashSet<String>()
            if (job.isNotBlank()) jobs.add(job)
            grouped[key] = Acc(key, name, prio, jobs, portrait)
        } else {
            if (job.isNotBlank()) existing.jobs.add(job)
            grouped[key] = existing.copy(
                priority = minOf(existing.priority, prio),
                portrait = existing.portrait ?: portrait,
            )
        }
    }
    return grouped.values
        .sortedBy { it.priority }
        .map { acc ->
            val kind = when (acc.priority) {
                0 -> "director"
                1 -> "actor"
                2 -> "writer"
                else -> if (acc.jobs.any { it.isNotBlank() }) "actor" else ""
            }
            TvMediaPerson(
                id = acc.id,
                name = acc.name,
                roleLabel = acc.jobs.joinToString(" · "),
                portrait = acc.portrait,
                kind = kind,
            )
        }
}

private data class UGreenLibraryCache(
    val videos: List<UGreenVideo>,
    val page: Int,
    val hasMore: Boolean,
)

private data class UGreenHomeShelfState(
    val library: UGreenLibrary,
    val videos: List<UGreenVideo> = emptyList(),
    val page: Int = 1,
    val hasMore: Boolean = false,
    val loading: Boolean = false,
    val error: String? = null,
)

@Composable
internal fun TvMediaUGreenScreen(
    session: SessionContext,
    repository: MediaLibraryRepository,
    imageLoader: ImageLoader,
    artworkRequests: TvCatalogArtworkRequests,
    onBack: () -> Unit,
    onPlayback: (UGreenVideo, UGreenDetail, UGreenFile, Long) -> Unit,
    homeMode: Boolean = false,
    onSwitchToFileway: (() -> Unit)? = null,
    onHomeReady: (() -> Unit)? = null,
    onLibraryColumns: ((Int) -> Unit)? = null,
    onConfigureUGreen: (() -> Unit)? = null,
) {
    val scope = rememberCoroutineScope()
    val interactive = LocalTvInteractive.current
    val ribbon = LocalTvRibbon.current
    val display = LocalTvDisplay.current
    val layout = LocalTvLayout.current
    val libraryScroll = rememberLazyListState()
    val homeScroll = rememberLazyListState()
    var read by remember { mutableStateOf<Job?>(null) }

    var connection by remember { mutableStateOf<UGreenConnection?>(null) }
    var editing by remember { mutableStateOf(false) }
    var libraries by remember { mutableStateOf<List<UGreenLibrary>>(emptyList()) }
    var homeShelves by remember { mutableStateOf<List<UGreenHomeShelfState>>(emptyList()) }
    var selectedLibId by remember { mutableStateOf<Long?>(null) }
    var videos by remember { mutableStateOf<List<UGreenVideo>>(emptyList()) }
    var videoPage by remember { mutableStateOf(0) }
    var hasNext by remember { mutableStateOf(false) }
    var detail by remember { mutableStateOf<UGreenDetail?>(null) }
    var selectedSeason by remember { mutableStateOf(1) }
    var creditsOpen by remember { mutableStateOf(false) }
    var selectedPerson by remember { mutableStateOf<TvMediaPerson?>(null) }
    var personWorks by remember { mutableStateOf<List<UGreenVideo>>(emptyList()) }
    var personLoading by remember { mutableStateOf(false) }
    var personError by remember { mutableStateOf<String?>(null) }
    var sourcePickerOpen by remember { mutableStateOf(false) }
    var pendingVideo by remember { mutableStateOf<UGreenVideo?>(null) }
    var detailError by remember { mutableStateOf<String?>(null) }
    var searching by remember { mutableStateOf(false) }
    var query by remember { mutableStateOf("") }
    var searchedOnce by remember { mutableStateOf(false) }
    var searchFilter by remember { mutableStateOf(0) } // 0=all, 1=movie, 2=tv
    var searchResults by remember { mutableStateOf<List<UGreenVideo>>(emptyList()) }
    var libraryCache by remember(repository) { mutableStateOf<Map<Long, UGreenLibraryCache>>(emptyMap()) }
    var loading by remember { mutableStateOf(true) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val formFocus = remember { FocusRequester() }

    fun readPage(block: suspend () -> Unit) {
        read?.cancel()
        read = scope.launch { block() }
    }

    fun loadVideos(library: UGreenLibrary, append: Boolean = false, forceRefresh: Boolean = false) {
        if (!append && !forceRefresh) {
            val cached = libraryCache[library.id]
            if (cached != null && cached.videos.isNotEmpty()) {
                read?.cancel()
                selectedLibId = library.id
                videos = cached.videos
                videoPage = cached.page
                hasNext = cached.hasMore
                error = null
                loading = false
                return
            }
        }
        val next = if (append) videoPage + 1 else 1
        if (!append) {
            selectedLibId = library.id
            videos = emptyList()
            hasNext = false
        }
        loading = true
        error = null
        readPage {
            val result = repository.ugreenVideos(library.id, page = next)
            currentCoroutineContext().ensureActive()
            when (result) {
                is MediaReadResult.Success -> {
                    val previous = if (append) videos else emptyList()
                    val merged = (previous + result.value.items).distinctBy { it.libraryId to it.id }
                    val more = result.value.hasMore && merged.size > previous.size
                    videos = merged
                    videoPage = next
                    hasNext = more
                    libraryCache = libraryCache + (library.id to UGreenLibraryCache(merged, next, more))
                    error = null
                }
                is MediaReadResult.Failure -> error = "无法读取绿联媒体库，请重试。"
            }
            loading = false
        }
    }

    fun loadHomeShelves() {
        loading = true
        error = null
        readPage {
            when (val result = repository.ugreenLibraries()) {
                is MediaReadResult.Success -> {
                    currentCoroutineContext().ensureActive()
                    libraries = result.value
                    val targets = result.value.filter { it.videoCount > 0 }.take(6)
                        .ifEmpty { result.value.take(6) }
                    val loaded = coroutineScope {
                        targets.map { lib ->
                            async {
                                when (val page = repository.ugreenVideos(lib.id, page = 1, limit = 24)) {
                                    is MediaReadResult.Success -> UGreenHomeShelfState(
                                        library = lib,
                                        videos = page.value.items,
                                        page = 1,
                                        hasMore = page.value.hasMore && page.value.items.isNotEmpty(),
                                    )
                                    is MediaReadResult.Failure -> UGreenHomeShelfState(
                                        library = lib,
                                        error = "无法读取「${lib.name}」",
                                    )
                                }
                            }
                        }.awaitAll()
                    }
                    currentCoroutineContext().ensureActive()
                    homeShelves = loaded
                    error = if (loaded.all { it.videos.isEmpty() } && loaded.any { it.error != null }) {
                        "无法读取绿联媒体库，请重试。"
                    } else null
                    loading = false
                    onHomeReady?.invoke()
                }
                is MediaReadResult.Failure -> {
                    currentCoroutineContext().ensureActive()
                    error = "无法读取绿联媒体库，请重试。"
                    loading = false
                    onHomeReady?.invoke()
                }
            }
        }
    }

    fun loadMoreHomeShelf(libraryId: Long) {
        val index = homeShelves.indexOfFirst { it.library.id == libraryId }
        if (index < 0) return
        val current = homeShelves[index]
        if (current.loading || !current.hasMore) return
        val nextPage = current.page + 1
        homeShelves = homeShelves.toMutableList().also { it[index] = current.copy(loading = true, error = null) }
        scope.launch {
            val result = repository.ugreenVideos(libraryId, page = nextPage, limit = 24)
            currentCoroutineContext().ensureActive()
            val idx = homeShelves.indexOfFirst { it.library.id == libraryId }
            if (idx < 0) return@launch
            val latest = homeShelves[idx]
            val updated = when (result) {
                is MediaReadResult.Success -> {
                    val merged = (latest.videos + result.value.items).distinctBy { it.libraryId to it.id }
                    latest.copy(
                        videos = merged,
                        page = nextPage,
                        hasMore = result.value.hasMore && merged.size > latest.videos.size,
                        loading = false,
                        error = null,
                    )
                }
                is MediaReadResult.Failure -> latest.copy(loading = false, error = "加载失败，请重试")
            }
            homeShelves = homeShelves.toMutableList().also { it[idx] = updated }
        }
    }

    fun playVideoDirectly(video: UGreenVideo) {
        pendingVideo = video
        detailError = null
        loading = true
        scope.launch {
            when (val result = repository.ugreenDetail(video.libraryId, video.id)) {
                is MediaReadResult.Success -> {
                    currentCoroutineContext().ensureActive()
                    val loaded = result.value
                    val primary = loaded.files.firstOrNull { it.id == loaded.progressFileId }
                        ?: loaded.files.firstOrNull()
                    if (primary != null) {
                        onPlayback(loaded.video, loaded, primary, ugreenResumeMs(loaded, primary))
                    } else {
                        detail = loaded
                    }
                }
                is MediaReadResult.Failure -> detailError = "无法读取影片播放信息，请重试。"
            }
            loading = false
        }
    }

    fun loadLibraries() {
        if (homeMode) {
            loadHomeShelves()
            return
        }
        loading = true
        error = null
        readPage {
            val result = repository.ugreenLibraries()
            currentCoroutineContext().ensureActive()
            when (result) {
                is MediaReadResult.Success -> {
                    libraries = result.value
                    val initial = result.value.firstOrNull { it.videoCount > 0 } ?: result.value.firstOrNull()
                    if (initial != null) {
                        loadVideos(initial, append = false)
                    } else {
                        loading = false
                    }
                }
                is MediaReadResult.Failure -> {
                    error = "无法读取绿联媒体库，请重试。"
                    loading = false
                }
            }
        }
    }

    fun openVideo(video: UGreenVideo) {
        pendingVideo = video
        detail = null
        detailError = null
        creditsOpen = false
        sourcePickerOpen = false
        loading = true
        error = null
        readPage {
            val result = repository.ugreenDetail(video.libraryId, video.id)
            currentCoroutineContext().ensureActive()
            when (result) {
                is MediaReadResult.Success -> {
                    val loaded = result.value
                    detail = loaded
                    val firstSeason = loaded.files.mapNotNull { it.season.takeIf { s -> s > 0 } }.minOrNull() ?: 1
                    selectedSeason = firstSeason
                    detailError = null
                }
                is MediaReadResult.Failure -> detailError = "无法读取影视详情，请重试。"
            }
            loading = false
        }
    }

    fun runSearch() {
        val keyword = query.trim()
        if (keyword.isBlank()) return
        searchedOnce = true
        loading = true
        error = null
        readPage {
            val result = repository.ugreenSearch(keyword)
            currentCoroutineContext().ensureActive()
            when (result) {
                is MediaReadResult.Success -> {
                    searchResults = (result.value.movies + result.value.tv).distinctBy { it.libraryId to it.id }
                    error = null
                }
                is MediaReadResult.Failure -> error = "搜索失败，请稍后重试。"
            }
            loading = false
        }
    }

    LaunchedEffect(repository, homeMode) {
        loading = true
        var readOnlySession = false
        when (val result = repository.ugreenConnection()) {
            is MediaReadResult.Success -> connection = result.value
            is MediaReadResult.Failure -> {
                if (result.error.status == 403) {
                    readOnlySession = true
                } else {
                    error = "无法读取绿联连接配置。"
                }
            }
        }
        if (connection?.configured == true || readOnlySession) loadLibraries() else {
            loading = false
            if (homeMode) onHomeReady?.invoke()
        }
    }

    LaunchedEffect(interactive, editing, searching, connection?.configured) {
        if (interactive && (editing || searching || connection?.configured == false)) {
            withFrameNanos { }
            runCatching { formFocus.requestFocus() }
        }
    }

    fun openPerson(person: TvMediaPerson) {
        selectedPerson = person
        personWorks = emptyList()
        personLoading = true
        personError = null
        val fallback = (listOfNotNull(detail?.video) + videos).distinctBy { it.libraryId to it.id }
        readPage {
            when (val result = repository.ugreenSearch(person.name)) {
                is MediaReadResult.Success -> {
                    val found = (result.value.movies + result.value.tv).distinctBy { it.libraryId to it.id }
                    personWorks = found.ifEmpty { fallback.take(1) }
                    personError = null
                }
                is MediaReadResult.Failure -> {
                    personWorks = fallback.take(1)
                    personError = if (personWorks.isEmpty()) "无法加载相关作品" else null
                }
            }
            personLoading = false
        }
    }

    fun goBack() {
        read?.cancel()
        loading = false
        when {
            sourcePickerOpen -> sourcePickerOpen = false
            selectedPerson != null -> { selectedPerson = null; personWorks = emptyList(); personError = null }
            creditsOpen -> creditsOpen = false
            editing -> { editing = false; error = null }
            detail != null -> { detail = null; pendingVideo = null; detailError = null }
            pendingVideo != null && detailError != null -> { pendingVideo = null; detailError = null }
            searching -> { searching = false; searchResults = emptyList(); searchedOnce = false; searchFilter = 0; error = null }
            else -> onBack()
        }
    }

    val activeDetail = detail
    val subPageOpen = selectedPerson != null || activeDetail != null || editing || searching || sourcePickerOpen
    if (subPageOpen) LocalTvRibbon.current.Hide()

    BackHandler(enabled = interactive && (subPageOpen || !homeMode)) { goBack() }

    val visibleVideos = if (searching) searchResults else videos
    val videoMap = remember(visibleVideos, homeShelves) {
        (visibleVideos + homeShelves.flatMap { it.videos }).associateBy { "${it.libraryId}/${it.id}" }
    }

    TvMediaTheme {
        when {
            selectedPerson != null -> {
                val person = selectedPerson!!
                val colors = LocalMediaColors.current
                val cards = remember(personWorks, artworkRequests) {
                    personWorks.map { ugreenVideoToCard(it, artworkRequests) }
                }
                val workMap = remember(personWorks) {
                    personWorks.associateBy { "${it.libraryId}/${it.id}" }
                }
                TvMediaWorksPage(
                    header = {
                        Row(
                            Modifier.fillMaxWidth().padding(
                                start = MediaLayout.pageInset,
                                end = MediaLayout.pageInset,
                                top = layout.vertical,
                                bottom = 16.dp,
                            ).heightIn(min = 72.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(16.dp),
                        ) {
                            person.portrait?.let { portrait ->
                                MediaArtwork(
                                    portrait,
                                    imageLoader,
                                    Modifier.size(72.dp).clip(RoundedCornerShape(10.dp)),
                                    Art.drawable.fileway_ic_person,
                                    imageAlignment = BiasAlignment(0f, -0.45f),
                                )
                            }
                            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Text(
                                    person.name,
                                    style = MediaType.pageTitle,
                                    color = colors.text,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                if (person.roleLabel.isNotBlank()) {
                                    Text(
                                        person.roleLabel,
                                        style = MediaType.itemTitle,
                                        color = colors.secondary,
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                            }
                            Text(
                                if (cards.isNotEmpty()) "相关作品 ${cards.size} 部" else "绿联片库",
                                style = MediaType.itemTitle,
                                color = colors.accent,
                            )
                        }
                    },
                    cards = cards,
                    imageLoader = imageLoader,
                    loading = personLoading,
                    error = personError,
                    emptyMessage = "暂未找到相关作品",
                    hasMore = false,
                    onItem = { key ->
                        val target = workMap[key] ?: return@TvMediaWorksPage
                        selectedPerson = null
                        openVideo(target)
                    },
                    onRetry = { openPerson(person) },
                    onMore = { },
                )
            }
            activeDetail != null && creditsOpen -> {
                val merged = remember(activeDetail.actors, artworkRequests) {
                    ugreenMergedPeople(activeDetail.actors, artworkRequests)
                }
                val creditBackdrop = remember(activeDetail.video, artworkRequests) {
                    (activeDetail.video.backdrop ?: activeDetail.video.poster)?.let { artworkRequests.forEndpoint(it.url) }
                }
                TvMediaCredits(
                    title = activeDetail.video.name,
                    people = merged,
                    loading = false,
                    error = null,
                    hasMore = false,
                    imageLoader = imageLoader,
                    onBack = { creditsOpen = false },
                    onPerson = { personId -> merged.firstOrNull { it.id == personId }?.let(::openPerson) },
                    onRetry = { },
                    onMore = { },
                    backdrop = creditBackdrop,
                )
            }
            activeDetail != null -> {
                val video = activeDetail.video
                val card = remember(video, artworkRequests) { ugreenVideoToCard(video, artworkRequests) }
                val mergedPeople = remember(activeDetail.actors, artworkRequests) {
                    ugreenMergedPeople(activeDetail.actors, artworkRequests)
                }
                val isSeries = video.type == 2 && activeDetail.files.any { it.episode > 0 }
                val seasonNumbers = remember(activeDetail.files, isSeries) {
                    if (!isSeries) emptyList()
                    else activeDetail.files.map { it.season.coerceAtLeast(1) }.distinct().sorted()
                }
                val seasons = remember(seasonNumbers) {
                    seasonNumbers.map { s -> TvMediaSeason("s:$s", "第 $s 季") }
                }
                val episodes = remember(activeDetail, isSeries, selectedSeason, artworkRequests) {
                    if (!isSeries) emptyList()
                    else activeDetail.files
                        .filter { it.season.coerceAtLeast(1) == selectedSeason }
                        .sortedWith(compareBy({ it.episode }, { it.id }))
                        .mapIndexed { idx, file ->
                            val epNum = if (file.episode > 0) file.episode else idx + 1
                            val title = file.episodeName.trim().ifBlank { "第 $epNum 集" }
                            val progress = if (activeDetail.progressFileId == file.id && activeDetail.progressMs > 0 && file.durationMs > 0) {
                                (activeDetail.progressMs.toFloat() / file.durationMs.toFloat()).coerceIn(0f, 1f)
                            } else null
                            val epMeta = listOfNotNull(
                                ugreenClarityLabel(file.clarity).takeIf { it.isNotBlank() },
                                ugreenDurationLabel(file.durationMs),
                                file.size.takeIf { it > 0L }?.let(::tvSize),
                            ).joinToString(" · ").takeIf { it.isNotBlank() }
                            TvMediaEpisode(
                                id = file.id.toString(),
                                title = title,
                                numberLabel = "第 $epNum 集",
                                still = card.backdrop ?: card.poster,
                                extentLabel = epMeta,
                                progress = progress,
                                canPlay = true,
                                number = epNum,
                            )
                        }
                }
                val primaryFile = remember(activeDetail) {
                    activeDetail.files.firstOrNull { it.id == activeDetail.progressFileId }
                        ?: activeDetail.files.firstOrNull()
                }
                val overallProgress = remember(activeDetail, primaryFile) {
                    val dur = primaryFile?.durationMs ?: video.durationMs
                    if (activeDetail.progressMs > 0L && dur > 0L) {
                        (activeDetail.progressMs.toFloat() / dur.toFloat()).coerceIn(0f, 1f)
                    } else null
                }
                val techSpec = remember(primaryFile) {
                    primaryFile?.let { file ->
                        val clarity = ugreenClarityLabel(file.clarity).ifBlank { file.clarityShow }
                        val sizeText = file.size.takeIf { it > 0L }?.let(::tvSize)
                        val durText = ugreenDurationLabel(file.durationMs)
                        TvUnmatchedFileInfo(
                            fileName = file.name,
                            specTags = listOfNotNull(clarity.takeIf { it.isNotBlank() }),
                            sizeLabel = sizeText,
                            durationLabel = durText,
                            sourceLabel = "绿联影视",
                        )
                    }
                }
                val detailState = TvMediaDetailState(
                    scopeKey = "ugreen:${video.libraryId}",
                    item = card,
                    seasons = seasons,
                    selectedSeasonId = "s:$selectedSeason",
                    episodes = episodes,
                    people = mergedPeople,
                    progress = overallProgress,
                    playLabel = if (overallProgress != null) "继续播放" else "播放",
                    sourceCount = if (!isSeries) activeDetail.files.size else 0,
                    fileInfoSummary = techSpec,
                )
                TvMediaDetail(
                    state = detailState,
                    imageLoader = imageLoader,
                    onBack = ::goBack,
                    onPlay = {
                        primaryFile?.let { onPlayback(video, activeDetail, it, ugreenResumeMs(activeDetail, it)) }
                    },
                    onPlayFromStart = if (overallProgress != null && primaryFile != null) {
                        { onPlayback(video, activeDetail, primaryFile, 0L) }
                    } else null,
                    onSources = if (!isSeries && activeDetail.files.size > 1) {
                        { sourcePickerOpen = true }
                    } else null,
                    onSeason = { seasonId ->
                        seasonId.removePrefix("s:").toIntOrNull()?.let { selectedSeason = it }
                    },
                    onEpisode = { epId ->
                        activeDetail.files.firstOrNull { it.id.toString() == epId }?.let { file ->
                            onPlayback(video, activeDetail, file, ugreenResumeMs(activeDetail, file))
                        }
                    },
                    onPerson = { personId -> mergedPeople.firstOrNull { it.id == personId }?.let(::openPerson) },
                    onAllPeople = if (mergedPeople.isNotEmpty()) ({ creditsOpen = true }) else null,
                )
                if (sourcePickerOpen && activeDetail.files.size > 1) {
                    val options = activeDetail.files.map { file ->
                        TvMediaSource(
                            id = file.id.toString(),
                            locationLabel = "绿联影视",
                            qualityLabel = ugreenClarityLabel(file.clarity).takeIf { it.isNotBlank() },
                            detailLabel = listOfNotNull(
                                file.size.takeIf { it > 0L }?.let(::tvSize),
                                ugreenDurationLabel(file.durationMs),
                            ).joinToString(" · ").takeIf { it.isNotBlank() },
                            fileName = ugreenFileSubtitle(video.type, file).ifBlank { file.name },
                            available = true,
                        )
                    }
                    TvMediaSourcePicker(
                        state = TvMediaSourcePickerState(
                            scopeKey = "ugreen:${video.libraryId}",
                            itemId = video.id.toString(),
                            title = video.name,
                            intent = TvMediaSourceIntent.PLAY,
                            editions = listOf(
                                TvMediaEdition("default", "绿联片源", ugreenDurationLabel(video.durationMs), options),
                            ),
                            currentSourceId = primaryFile?.id?.toString(),
                        ),
                        onDismiss = { sourcePickerOpen = false },
                        onConfirm = { _, sourceId ->
                            sourcePickerOpen = false
                            activeDetail.files.firstOrNull { it.id.toString() == sourceId }?.let { file ->
                                onPlayback(video, activeDetail, file, ugreenResumeMs(activeDetail, file))
                            }
                        },
                        artwork = card.backdrop ?: card.poster,
                        imageLoader = imageLoader,
                    )
                }
            }
            pendingVideo != null && activeDetail == null && detailError != null -> {
                val colors = LocalMediaColors.current
                val target = pendingVideo!!
                Box(Modifier.fillMaxSize().padding(horizontal = layout.horizontal, vertical = layout.vertical), contentAlignment = Alignment.Center) {
                    Column(
                        Modifier.widthIn(max = 440.dp)
                            .clip(RoundedCornerShape(16.dp))
                            .background(colors.surface.copy(alpha = 0.84f))
                            .border(.75.dp, Color.White.copy(alpha = .12f), RoundedCornerShape(16.dp))
                            .padding(horizontal = 28.dp, vertical = 24.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Text(target.name, style = MediaType.pageTitle, color = colors.text, textAlign = TextAlign.Center)
                        Text(detailError!!, style = MediaType.body, color = colors.secondary, textAlign = TextAlign.Center)
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                            MediaAction("重试", { openVideo(target) }, icon = Art.drawable.fileway_ic_refresh, primary = true)
                            MediaAction("返回", ::goBack)
                        }
                    }
                }
            }
            connection != null && (connection?.configured != true || editing) -> {
                Column(
                    Modifier.fillMaxSize().padding(horizontal = layout.horizontal, vertical = layout.vertical),
                    verticalArrangement = Arrangement.spacedBy(18.dp),
                ) {
                    Text("绿联影视", style = MediaType.pageTitle)
                    TvUGreenConnectionForm(connection, busy, error, Modifier.weight(1f), formFocus,
                        onSave = { host, port, username, password, insecure ->
                            busy = true; error = null
                            scope.launch {
                                when (val result = repository.saveUGreenConnection(host, port, username, password, connection?.revision ?: 0, insecure)) {
                                    is MediaReadResult.Success -> {
                                        connection = result.value
                                        when (val checked = repository.checkUGreenConnection()) {
                                            is MediaReadResult.Success -> if (checked.value) { editing = false; loadLibraries() }
                                                else error = "连接已保存，但绿联检查失败，请确认 NAS 服务已启动。"
                                            is MediaReadResult.Failure -> error = "连接已保存，但暂时无法检查绿联服务，请稍后重试。"
                                        }
                                    }
                                    is MediaReadResult.Failure -> error = "无法保存绿联连接，请检查地址、账号和密码。"
                                }
                                busy = false
                            }
                        },
                        onCancel = { if (editing) { editing = false; error = null } else onBack() })
                }
            }
            searching -> {
                val colors = LocalMediaColors.current
                val movieCount = remember(searchResults) { searchResults.count { it.type != 2 } }
                val tvCount = remember(searchResults) { searchResults.count { it.type == 2 } }
                val filteredResults = remember(searchResults, searchFilter) {
                    when (searchFilter) {
                        1 -> searchResults.filter { it.type != 2 }
                        2 -> searchResults.filter { it.type == 2 }
                        else -> searchResults
                    }
                }
                val resultCards = remember(filteredResults, artworkRequests) {
                    filteredResults.map { ugreenVideoToCard(it, artworkRequests) }
                }
                val quickTitles = remember(videos, libraryCache) {
                    (videos + libraryCache.values.flatMap { it.videos })
                        .map { it.name.trim() }
                        .filter(String::isNotBlank)
                        .distinct()
                        .take(12)
                }
                val columns = (layout.contentWidth / 136.dp).toInt().coerceIn(2, 6)
                val posterWidth = (layout.contentWidth - 28.dp - 14.dp * (columns - 1)) / columns
                val grid = key(query, searchFilter) { rememberLazyGridState() }
                Column(
                    Modifier.fillMaxSize().padding(
                        start = layout.horizontal,
                        end = layout.horizontal,
                        top = layout.vertical + 8.dp,
                        bottom = layout.vertical,
                    ),
                    verticalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    Row(
                        Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        TvSearchInput(
                            prompt = "搜索绿联影视片名、演员或导演",
                            query = query,
                            edit = { value ->
                                query = value
                                if (value.isBlank()) {
                                    searchResults = emptyList()
                                    searchedOnce = false
                                    searchFilter = 0
                                    error = null
                                }
                            },
                            submit = ::runSearch,
                            modifier = Modifier.weight(1f).focusRequester(formFocus),
                        )
                        if (query.isNotBlank()) {
                            MediaAction(
                                "清空",
                                {
                                    query = ""
                                    searchResults = emptyList()
                                    searchedOnce = false
                                    searchFilter = 0
                                    error = null
                                },
                                icon = Art.drawable.fileway_ic_close,
                            )
                            MediaAction(
                                "搜索",
                                ::runSearch,
                                primary = true,
                                enabled = !loading,
                                icon = Art.drawable.fileway_ic_search,
                            )
                        }
                    }
                    if (searchedOnce || searchResults.isNotEmpty()) {
                        Row(
                            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            listOf(
                                0 to "全部" + if (searchResults.isNotEmpty()) " ${searchResults.size}" else "",
                                1 to "电影" + if (movieCount > 0) " $movieCount" else "",
                                2 to "剧集" + if (tvCount > 0) " $tvCount" else "",
                            ).forEach { (id, label) ->
                                MediaAction(label, { searchFilter = id }, selected = searchFilter == id)
                            }
                        }
                    }
                    when {
                        loading -> TvLoadingSkeleton(TvSkeleton.SEARCH, Modifier.weight(1f), "正在搜索")
                        error != null -> Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                            Column(
                                Modifier.widthIn(max = 420.dp)
                                    .clip(RoundedCornerShape(16.dp))
                                    .background(colors.surface.copy(alpha = 0.82f))
                                    .border(.75.dp, Color.White.copy(alpha = .12f), RoundedCornerShape(16.dp))
                                    .padding(horizontal = 28.dp, vertical = 24.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(12.dp),
                            ) {
                                Text(error!!, style = MediaType.body, color = colors.text, textAlign = TextAlign.Center)
                                MediaAction("重试", ::runSearch, icon = Art.drawable.fileway_ic_refresh, primary = true)
                            }
                        }
                        !searchedOnce && searchResults.isEmpty() -> {
                            if (quickTitles.isNotEmpty()) {
                                Column(
                                    Modifier.weight(1f).fillMaxWidth().padding(top = 6.dp),
                                    verticalArrangement = Arrangement.spacedBy(12.dp),
                                ) {
                                    Text("快速查找", style = tvTextStyle(15, 20, FontWeight.Medium), color = colors.secondary)
                                    FlowRow(
                                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                                        verticalArrangement = Arrangement.spacedBy(10.dp),
                                    ) {
                                        quickTitles.forEach { chip ->
                                            MediaAction(chip, { query = chip; runSearch() })
                                        }
                                    }
                                }
                            } else {
                                Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                                    Column(
                                        horizontalAlignment = Alignment.CenterHorizontally,
                                        verticalArrangement = Arrangement.spacedBy(10.dp),
                                    ) {
                                        Icon(
                                            painterResource(Art.drawable.fileway_ic_search),
                                            null,
                                            Modifier.size(34.dp),
                                            tint = colors.secondary.copy(alpha = .65f),
                                        )
                                        Text(
                                            "输入片名、演员或导演搜索绿联媒体库",
                                            style = MediaType.body,
                                            color = colors.secondary,
                                        )
                                    }
                                }
                            }
                        }
                        resultCards.isEmpty() -> Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                            Column(
                                Modifier.widthIn(max = 420.dp)
                                    .clip(RoundedCornerShape(16.dp))
                                    .background(colors.surface.copy(alpha = 0.78f))
                                    .border(.75.dp, Color.White.copy(alpha = .12f), RoundedCornerShape(16.dp))
                                    .padding(horizontal = 28.dp, vertical = 24.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Text("未找到相关影视", style = MediaType.pageTitle, color = colors.text)
                                Text(
                                    "当前关键词「${query.trim()}」没有匹配结果",
                                    style = MediaType.body,
                                    color = colors.secondary,
                                    textAlign = TextAlign.Center,
                                )
                            }
                        }
                        else -> LazyVerticalGrid(
                            columns = GridCells.Fixed(columns),
                            state = grid,
                            modifier = Modifier.weight(1f).fillMaxWidth().focusGroup(),
                            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 14.dp),
                            horizontalArrangement = Arrangement.spacedBy(14.dp),
                            verticalArrangement = Arrangement.spacedBy(18.dp),
                        ) {
                            items(resultCards.size, key = { "ugreen-search:" + resultCards[it].id }) { i ->
                                val card = resultCards[i]
                                MediaPoster(card, imageLoader, { videoMap[card.id]?.let(::openVideo) }, width = posterWidth)
                            }
                        }
                    }
                }
            }
            homeMode -> {
                val shelves = remember(homeShelves, artworkRequests) {
                    homeShelves.map { shelf ->
                        TvMediaShelf(
                            id = "ugreen:${shelf.library.id}",
                            title = shelf.library.name,
                            items = shelf.videos.map { ugreenVideoToCard(it, artworkRequests) },
                            loading = shelf.loading,
                            error = shelf.error,
                            hasMore = shelf.hasMore,
                        )
                    }
                }
                val featured = remember(shelves) {
                    shelves.firstOrNull { it.items.isNotEmpty() }?.items.orEmpty()
                }
                val homeState = TvMediaHomeState(
                    scopeKey = "${session.owner}:ugreen-home",
                    featured = featured,
                    shelves = shelves,
                    loading = loading && shelves.all { it.items.isEmpty() },
                    error = if (shelves.all { it.items.isEmpty() }) error ?: detailError else null,
                    emptyTitle = "绿联影视暂无内容",
                    emptyMessage = "请确认绿联云媒体库已完成扫描。",
                )
                TvMediaHome(
                    state = homeState,
                    imageLoader = imageLoader,
                    onItem = { key -> videoMap[key]?.let(::openVideo) },
                    onContinue = { },
                    onPlay = { key -> videoMap[key]?.let(::playVideoDirectly) },
                    onRetry = ::loadHomeShelves,
                    onRetryShelf = { shelfId ->
                        shelfId.removePrefix("ugreen:").toLongOrNull()?.let { id ->
                            libraries.firstOrNull { it.id == id }?.let { loadHomeShelves() }
                        }
                    },
                    onMoreShelf = { shelfId ->
                        shelfId.removePrefix("ugreen:").toLongOrNull()?.let(::loadMoreHomeShelf)
                    },
                    autoRotate = display.rotateHome,
                    interactionPaused = !interactive,
                    scrollState = homeScroll,
                    libraryOnly = false,
                )
            }
            else -> {
                // Full cinema-center library reuse for UGreen!
                val cards = remember(videos, artworkRequests) {
                    videos.map { ugreenVideoToCard(it, artworkRequests) }
                }
                val categories = remember(libraries) {
                    libraries.map { TvMediaCategory(it.id.toString(), it.name) }
                }
                val activeLib = libraries.firstOrNull { it.id == selectedLibId }
                val homeState = TvMediaHomeState(
                    scopeKey = "${session.owner}:ugreen",
                    shelves = listOf(
                        TvMediaShelf(
                            id = "catalog",
                            title = activeLib?.name ?: "绿联影视",
                            items = cards,
                            loading = loading,
                            error = error ?: detailError,
                            hasMore = hasNext,
                        ),
                    ),
                    categories = categories,
                    selectedCategory = selectedLibId?.toString().orEmpty(),
                    loading = loading && libraries.isEmpty(),
                    error = if (videos.isEmpty()) error ?: detailError else null,
                    emptyTitle = "绿联媒体库暂无内容",
                    emptyMessage = "当前媒体库没有可浏览的影片。",
                )
                TvMediaHome(
                    state = homeState,
                    imageLoader = imageLoader,
                    onItem = { key -> videoMap[key]?.let(::openVideo) },
                    onContinue = { },
                    onPlay = { key -> videoMap[key]?.let(::openVideo) },
                    onRetry = {
                        if (activeLib != null) loadVideos(activeLib, append = false) else loadLibraries()
                    },
                    onRetryShelf = {
                        if (activeLib != null) loadVideos(activeLib, append = false) else loadLibraries()
                    },
                    onMoreShelf = if (hasNext && activeLib != null) ({ loadVideos(activeLib, append = true) }) else null,
                    onCategory = { libId ->
                        libraries.firstOrNull { it.id.toString() == libId }?.let { loadVideos(it, append = false) }
                    },
                    scrollState = libraryScroll,
                    libraryOnly = true,
                    totalCount = activeLib?.videoCount?.toInt() ?: cards.size,
                    libraryColumns = display.libraryColumns,
                    onLibraryColumns = onLibraryColumns,
                    rightActions = {
                        fun topAt(fraction: Float) = Modifier.onPreviewKeyEvent { ev ->
                            if (ev.type == KeyEventType.KeyDown && ev.key == Key.DirectionUp) {
                                ribbon.requestTopAt(fraction); true
                            } else false
                        }
                        TvRibbonAction({ onSwitchToFileway?.invoke() ?: onBack() }, topAt(0.68f), quiet = true) {
                            Icon(painterResource(Art.drawable.fileway_ic_movie), null, Modifier.size(16.dp))
                            Spacer(Modifier.width(5.dp))
                            Text("栖卷影视", style = tvTextStyle(13.5f, 18f, FontWeight.Medium))
                        }
                        TvRibbonAction({ searching = true; searchResults = emptyList(); searchedOnce = false; searchFilter = 0; error = null }, topAt(0.76f), quiet = true) {
                            Icon(painterResource(Art.drawable.fileway_ic_search), null, Modifier.size(16.dp))
                            Spacer(Modifier.width(5.dp))
                            Text("搜索", style = tvTextStyle(13.5f, 18f, FontWeight.Medium))
                        }
                        TvRibbonAction({ if (activeLib != null) loadVideos(activeLib, append = false, forceRefresh = true) else loadLibraries() }, topAt(0.83f), quiet = true) {
                            Icon(painterResource(Art.drawable.fileway_ic_refresh), null, Modifier.size(16.dp))
                            Spacer(Modifier.width(5.dp))
                            Text("刷新", style = tvTextStyle(13.5f, 18f, FontWeight.Medium))
                        }
                        TvRibbonAction({ onConfigureUGreen?.invoke() ?: run { editing = true; error = null } }, topAt(0.90f), quiet = true) {
                            Icon(painterResource(Art.drawable.fileway_ic_settings), null, Modifier.size(16.dp))
                            Spacer(Modifier.width(5.dp))
                            Text("配置", style = tvTextStyle(13.5f, 18f, FontWeight.Medium))
                        }
                    },
                )
            }
        }
    }
}

@Composable
private fun TvUGreenConnectionForm(
    connection: UGreenConnection?,
    busy: Boolean,
    error: String?,
    modifier: Modifier,
    focus: FocusRequester,
    onSave: (String, Int, String, String, Boolean) -> Unit,
    onCancel: () -> Unit,
) {
    var host by remember(connection) { mutableStateOf(connection?.host.orEmpty()) }
    var port by remember(connection) { mutableStateOf((connection?.port ?: 9443).toString()) }
    var username by remember(connection) { mutableStateOf(connection?.username.orEmpty()) }
    var password by remember { mutableStateOf("") }
    var insecure by remember(connection) { mutableStateOf(connection?.insecureSkipVerify ?: true) }
    val valid = host.isNotBlank() && username.isNotBlank() &&
        (password.isNotBlank() || connection?.configured == true) && port.toIntOrNull() in 1..65535
    Column(
        modifier.widthIn(max = 760.dp).fillMaxWidth().verticalScroll(rememberScrollState()).imePadding(),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text("连接绿联影视源", style = MediaType.sectionTitle)
        Text("密码只保存在 Fileway 服务端的加密凭据中。", style = MediaType.secondary)
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            TvField("绿联云 IP 地址", host, { host = it }, Modifier.weight(2f).focusRequester(focus))
            TvField("端口", port, { port = it }, Modifier.weight(1f))
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            TvField("账号", username, { username = it }, Modifier.weight(1f))
            TvField("密码", password, { password = it }, Modifier.weight(1f), password = true)
        }
        TvOptionRow("允许自签名 HTTPS 证书", { insecure = !insecure }, selected = insecure)
        error?.let { MediaStatus(it) }
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            MediaAction("保存并测试", { onSave(host.trim(), port.toInt(), username.trim(), password, insecure) }, enabled = !busy && valid, primary = true)
            MediaAction("取消", onCancel, enabled = !busy)
        }
        if (busy) io.github.kkwans.fileway.tv.TvLoadingLabel("正在连接绿联", inline = true)
    }
}
