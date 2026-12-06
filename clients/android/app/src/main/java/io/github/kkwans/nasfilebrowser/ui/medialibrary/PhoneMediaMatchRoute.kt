package io.github.kkwans.nasfilebrowser.ui.medialibrary

import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import coil3.ImageLoader
import io.github.kkwans.nasfilebrowser.data.*
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

internal data class PhoneMediaFailedSearch(val query: String, val page: Int)

internal fun phoneMediaMatchRetrySearch(error: MediaProblem?, failed: PhoneMediaFailedSearch?): PhoneMediaFailedSearch? =
    failed?.takeIf { error?.title == "查询失败" }

private fun matchFieldLabel(field: String): String = when (field) {
    "title" -> "片名"; "originaltitle" -> "原名"; "year" -> "年份"; "plot" -> "简介"
    "genre" -> "类型"; "country" -> "地区"; "rating" -> "评分"; else -> field
}

@Composable
internal fun PhoneMediaMatchRoute(repository: MediaLibraryRepository, ref: MediaCatalogRef, imageLoader: ImageLoader,
    onBack: () -> Unit, onMatched: () -> Unit, initialRefresh: Boolean = false) {
    key(repository, ref, initialRefresh) {
        val scope = rememberCoroutineScope()
        var identification by remember { mutableStateOf<MediaProviderIdentification?>(null) }
        var policy by remember { mutableStateOf<MediaProviderPolicy?>(null) }
        var query by rememberSaveable { mutableStateOf("") }
        var searchedQuery by remember { mutableStateOf("") }
        var searchedKind by remember { mutableStateOf<MediaProviderMatchKind?>(null) }
        var searchedSeason by remember { mutableStateOf<Int?>(null) }
        var resultsValid by remember { mutableStateOf(false) }
        var candidates by remember { mutableStateOf<List<MediaProviderCandidate>>(emptyList()) }
        var selected by remember { mutableStateOf<MediaProviderCandidate?>(null) }
        var seriesMode by rememberSaveable { mutableStateOf(false) }
        var seasonNumber by rememberSaveable { mutableStateOf("1") }
        var episodeNumbers by rememberSaveable { mutableStateOf("1") }
        var seriesPreview by remember { mutableStateOf<MediaSeriesMappingPreview?>(null) }
        var refreshPreview by remember { mutableStateOf<MediaMetadataRefreshPreview?>(null) }
        var nextPage by remember { mutableStateOf<Int?>(null) }
        var failedSearch by remember { mutableStateOf<PhoneMediaFailedSearch?>(null) }
        var error by remember { mutableStateOf<MediaProblem?>(null) }
        var conflict by remember { mutableStateOf<MediaProblem?>(null) }
        var busy by remember { mutableStateOf(false) }
        var loading by remember { mutableStateOf(false) }
        var pending by remember { mutableStateOf<MediaOperation?>(null) }
        var searchJob by remember { mutableStateOf<Job?>(null) }
        var debounceJob by remember { mutableStateOf<Job?>(null) }
        var searchGeneration by remember { mutableIntStateOf(0) }
        var refresh by remember { mutableIntStateOf(0) }
        var initialized by remember { mutableStateOf(false) }
        var initializationSerial by remember { mutableIntStateOf(0) }
        var prefilled by rememberSaveable { mutableStateOf(false) }
        var presentationAvailable by remember { mutableStateOf(false) }
        var presentationKnown by remember { mutableStateOf(false) }
        var composing by remember { mutableStateOf(false) }
        fun currentKind(): MediaProviderMatchKind =
            if (identification?.structureKind == MediaItemKind.SERIES || seriesMode) MediaProviderMatchKind.SERIES else MediaProviderMatchKind.MOVIE
        fun currentSeason(): Int? = if (currentKind() == MediaProviderMatchKind.SERIES)
            identification?.requestedSeason ?: if (seriesMode) seasonNumber.toIntOrNull()?.takeIf { it in 0..999 } else null else null
        fun currentResults(): Boolean = initialized && resultsValid && searchedQuery == query.trim() &&
            searchedKind == currentKind() && searchedSeason == currentSeason() && !loading
        fun currentSelection(): Boolean = currentResults() && selected != null && candidates.any { it === selected }
        fun search(value: String, page: Int) {
            val item = identification ?: return
            val clean = value.trim()
            if (clean.isEmpty()) return
            if (value.toByteArray(Charsets.UTF_8).size > 512 || value.any { it.isISOControl() || it == '/' || it == '\\' }) {
                error = MediaProblem("请输入有效的片名", "可使用中文或原名，不要包含目录路径。", "刷新资料")
                return
            }
            if (policy?.mode !in setOf(MediaProviderPolicyMode.LOCAL_FIRST_ONLINE, MediaProviderPolicyMode.ONLINE_FIRST)) {
                error = MediaProblem("此库未启用 TMDB", "在影视设置中为此媒体库选择 TMDB 连接和资料优先级。", "重新读取设置")
                return
            }
            searchJob?.cancel()
            val requestGeneration = ++searchGeneration
            failedSearch = null
            if (page == 1) { resultsValid = false; seriesPreview = null }
            val kind = currentKind()
            val season = currentSeason()
            val preserveSelection = searchedQuery == clean && searchedKind == kind
            searchJob = scope.launch {
                loading = true; error = null
                try {
                    when (val result = repository.searchMatchCandidates(item, kind, page = page, title = clean,
                        connectionId = policy?.connectionId, includePresentation = presentationAvailable,
                        requestedSeason = season.takeIf { presentationAvailable && kind == MediaProviderMatchKind.SERIES })) {
                        is MediaReadResult.Success -> {
                            if (requestGeneration == searchGeneration) {
                                val previous = selected.takeIf { preserveSelection }
                                candidates = (if (page == 1) result.value.items else candidates + result.value.items).distinctBy { it.externalId }
                                selected = previous?.let { old -> candidates.firstOrNull { it.externalId == old.externalId && it.kind == old.kind } ?: old }
                                searchedQuery = clean; searchedKind = kind; searchedSeason = season; resultsValid = true
                                nextPage = if (result.value.hasMore) result.value.page + 1 else null
                                conflict = null
                            }
                        }
                        is MediaReadResult.Failure -> if (requestGeneration == searchGeneration) {
                            if (result.error.kind in setOf(MediaFailureKind.AUTHENTICATION, MediaFailureKind.FORBIDDEN, MediaFailureKind.NOT_FOUND)) {
                                candidates = emptyList(); selected = null; resultsValid = false
                            }
                            if (result.error.kind == MediaFailureKind.CONFLICT) {
                                resultsValid = false; conflict = MediaProblem("识别资料已变化", providerProblem(result.error), "重新载入资料")
                            } else {
                                failedSearch = PhoneMediaFailedSearch(value, page)
                                error = MediaProblem("查询失败", providerProblem(result.error), "重试")
                            }
                        }
                    }
                } finally { if (requestGeneration == searchGeneration) loading = false }
            }
        }
        LaunchedEffect(refresh) {
            searchGeneration++; searchJob?.cancel(); debounceJob?.cancel()
            initialized = false; resultsValid = false; loading = true; error = null; failedSearch = null
            seriesPreview = null; refreshPreview = null
            var haveItem = false
            var havePolicy = false
            try {
                pending = repository.pendingMatchConfirmation(ref)
                when (val result = repository.identification(ref)) {
                    is MediaReadResult.Success -> {
                        identification = result.value; haveItem = true
                        if (!prefilled) {
                            if (query.isBlank()) query = result.value.file?.parsedTitle?.takeIf { it.isNotBlank() } ?: result.value.title
                            result.value.file?.seasonEpisodes?.takeIf { it.isNotEmpty() && it.map { position -> position.season }.distinct().size == 1 }?.let { positions ->
                                seasonNumber = positions.first().season.toString()
                                episodeNumbers = positions.map { it.episode }.distinct().sorted().joinToString(",")
                                if (result.value.structureKind == MediaItemKind.VIDEO && result.value.file?.typeHint == "episode") seriesMode = true
                            }
                            prefilled = true
                        }
                    }
                    is MediaReadResult.Failure -> error = MediaProblem("无法读取当前识别", providerProblem(result.error), "重试")
                }
                when (val result = repository.metadataPolicy(ref.libraryId)) {
                    is MediaReadResult.Success -> { policy = result.value; havePolicy = true }
                    is MediaReadResult.Failure -> if (error == null) error = MediaProblem("无法读取资料设置", providerProblem(result.error), "重试")
                }
                presentationAvailable = when (val result = repository.providerStatus()) {
                    is MediaReadResult.Success -> { presentationKnown = true; result.value.candidatePresentationAvailable }
                    is MediaReadResult.Failure -> { presentationKnown = false; false }
                }
            } finally { loading = false }
            initialized = haveItem && havePolicy
            if (initialized) initializationSerial++
        }
        fun scheduleSearch() {
            debounceJob?.cancel()
            if (!initialized || busy || pending != null || query.isBlank()) return
            val value = query
            debounceJob = scope.launch { delay(300); if (query == value) search(value, 1) }
        }
        fun previewSeries() {
            val item = identification ?: return
            if (busy || pending != null || conflict != null || !initialized || item.structureKind != MediaItemKind.VIDEO) return
            if (selected != null && !currentSelection()) {
                error = MediaProblem("请重新查询候选", "当前选择来自旧查询，请重新查询并选择候选。", "重试")
                return
            }
            val season = seasonNumber.toIntOrNull()
            val episodes = episodeNumbers.split(',').map { it.trim().toIntOrNull() }
            if (season == null || season !in 0..999 || episodes.isEmpty() || episodes.size > 100 ||
                episodes.any { it == null || it !in 0..9999 } || query.isBlank() ||
                query.codePointCount(0, query.length) > 1024 || query.toByteArray(Charsets.UTF_8).size > 4096 ||
                query.any(Char::isISOControl) || !Charsets.UTF_8.newEncoder().canEncode(query)) {
                error = MediaProblem("请填写季集", "季号为 0–999，集号为 0–9999；多个集号用英文逗号分隔。")
                return
            }
            val numbers = episodes.filterNotNull().distinct().sorted()
            busy = true; error = null; seriesPreview = null
            scope.launch {
                try {
                    when (val result = repository.previewSeriesMapping(repository.newOperation(), item, query.trim(), season, numbers, selected)) {
                        is MediaReadResult.Success -> seriesPreview = result.value
                        is MediaReadResult.Failure -> if (result.error.kind == MediaFailureKind.CONFLICT) {
                            conflict = MediaProblem("识别资料已变化", providerProblem(result.error), "重新载入资料")
                        } else error = MediaProblem("无法预览关联", providerProblem(result.error), "刷新资料")
                    }
                } finally { busy = false }
            }
        }
        fun previewRefresh() {
            val item = identification ?: return
            if (busy || pending != null || item.matchState != MediaCatalogMatchState.PROVIDER_CONFIRMED) return
            busy = true; error = null
            scope.launch {
                try {
                    when (val result = repository.previewMetadataRefresh(item.ref)) {
                        is MediaReadResult.Success -> { refreshPreview = result.value; conflict = null }
                        is MediaReadResult.Failure -> if (result.error.kind == MediaFailureKind.CONFLICT) {
                            conflict = MediaProblem("识别资料已变化", providerProblem(result.error), "重新载入资料")
                        } else error = MediaProblem("无法预览资料刷新", providerProblem(result.error), "重试")
                    }
                } finally { busy = false }
            }
        }
        LaunchedEffect(initializationSerial) {
            if (initializationSerial > 0 && initialized && pending == null) {
                if (initialRefresh) {
                    if (identification?.matchState == MediaCatalogMatchState.PROVIDER_CONFIRMED) previewRefresh()
                    else error = MediaProblem("暂无可刷新资料", "当前条目尚未关联在线资料。")
                } else if (query.isNotBlank() && !composing) search(query, 1)
            }
        }
        fun submit(candidate: MediaProviderCandidate? = null, undo: MediaProviderIdentification? = null, undoMapping: Boolean = false) {
            val previous = pending
            val mapping = seriesPreview
            if (previous == null && conflict != null) return
            if (previous == null && candidate != null && (!currentSelection() || selected !== candidate)) return
            if (previous == null && mapping != null && (!initialized || selected != null && !currentSelection())) return
            if (busy || previous == null && candidate?.canConfirm != true && mapping == null &&
                undo?.undoMatchRevision == null && !(undoMapping && undo?.undoMappingRevision != null)) return
            val operation = previous ?: repository.newOperation()
            busy = true; error = null
            scope.launch {
                try {
                    val result = when {
                        previous != null -> repository.retryOperation(previous)
                        undoMapping && undo != null -> repository.undoSeriesMapping(operation, undo)
                        undo != null -> repository.undoMatch(operation, undo)
                        mapping != null -> repository.confirmSeriesMapping(operation, mapping)
                        else -> repository.confirmMatch(operation, requireNotNull(candidate))
                    }
                    when (result) {
                        is MediaWriteResult.Success -> { repository.forgetResolvedOperation(operation); onMatched() }
                        is MediaWriteResult.Failure -> {
                            pending = operation.takeIf { result.error.mutationMayHaveCommitted }
                            if (pending == null && result.error.kind == MediaFailureKind.CONFLICT) {
                                seriesPreview = null; resultsValid = false
                                conflict = MediaProblem("识别资料已变化", providerProblem(result.error), "重新载入资料")
                            } else error = MediaProblem(if (pending != null) "结果待确认" else "无法保存匹配", providerProblem(result.error),
                                if (pending != null) "确认上次操作" else "刷新资料")
                        }
                    }
                } finally { busy = false }
            }
        }
        fun applyRefresh() {
            val item = identification ?: return
            if (pending != null) { submit(); return }
            if (busy || refreshPreview?.canRefresh != true) return
            val operation = repository.newOperation()
            busy = true; error = null
            scope.launch {
                try {
                    when (val result = repository.refreshMetadata(operation, item)) {
                        is MediaWriteResult.Success -> { repository.forgetResolvedOperation(operation); onMatched() }
                        is MediaWriteResult.Failure -> {
                            pending = operation.takeIf { result.error.mutationMayHaveCommitted }
                            if (pending == null && result.error.kind == MediaFailureKind.CONFLICT) {
                                refreshPreview = null
                                conflict = MediaProblem("识别资料已变化", providerProblem(result.error), "重新载入资料")
                            } else error = MediaProblem(if (pending != null) "结果待确认" else "无法刷新资料", providerProblem(result.error),
                                if (pending != null) "确认上次操作" else "重试")
                        }
                    }
                } finally { busy = false }
            }
        }
        val item = identification
        val revision = item?.itemRevision?.toString().orEmpty()
        PhoneMediaMatchReview(PhoneMediaMatchState(key(ref), revision, item?.title.orEmpty(),
            listOfNotNull(item?.file?.filename,
                item?.file?.year?.let { "文件年份 $it" }, item?.file?.directoryTitle?.let { "目录：$it" },
                item?.file?.directoryYear?.let { "目录年份 $it" },
                item?.requestedSeason?.let { "第 $it 季" + (item.seasonYear?.let { year -> " · $year" } ?: "") },
                item?.year?.takeIf { item.yearScope == "work" }?.let { "整剧年份 $it" },
                if (initialized && presentationKnown && !presentationAvailable) "升级服务端后可查看候选海报、主演与季资料。" else null), query,
            MediaSection(candidates.map { row ->
                val yearText = row.year?.let { if (row.kind == MediaProviderMatchKind.SERIES) "首播 $it" else "$it" }
                val seasonText = row.season?.let { "第 ${it.number} 季" + (it.year?.let { year -> " · $year" } ?: "") }
                val castText = row.cast.takeIf { it.isNotEmpty() }?.joinToString(" / ")
                val providerText = row.provider.uppercase()
                val kindText = if (row.kind == MediaProviderMatchKind.SERIES) "剧集" else "电影"
                MediaMatchCandidate(
                    id = row.externalId,
                    title = row.title,
                    metadata = listOfNotNull(yearText, seasonText, castText?.let { "主演 $it" }, providerText).joinToString("\n"),
                    externalIds = listOfNotNull("$providerText ${row.externalId}", row.originalTitle?.takeIf { it != row.title }).joinToString(" · "),
                    evidence = row.evidence.mapNotNull { hint -> when (hint) {
                        "title_match" -> "片名相符"; "year_match" -> "年份相符"; "year_difference" -> "年份不同"
                        "explicit_id_match" -> "编号相符"; "explicit_id_difference", "explicit_id_conflict" -> "编号有冲突"
                        else -> null
                    } }.joinToString(" · ").ifBlank { null },
                    poster = row.posterEndpoint?.let { MediaArtwork(endpoint = it) },
                    available = currentResults(),
                    originalTitle = row.originalTitle?.takeIf { it.isNotBlank() && it != row.title },
                    yearLabel = yearText,
                    seasonLabel = seasonText,
                    castLabel = castText,
                    providerLabel = providerText,
                    kindLabel = kindText,
                )
            }, loading = loading, hasMore = nextPage != null && currentResults()), selected?.externalId ?: if (seriesPreview != null) "local-series" else null,
            if (seriesMode) seriesPreview?.let { preview ->
                MediaMatchImpact(selected?.externalId ?: "local-series", revision,
                    "将此视频关联到《${preview.title}》第 ${preview.season} 季第 ${preview.episodes.joinToString("、")} 集。",
                    listOf("原视频和观看记录保留。") +
                        (if (preview.combined) listOf("这是多集合并文件，不会虚构单集起点。") else emptyList()) +
                        (if (preview.preservedFields.isNotEmpty()) listOf("保留资料：${preview.preservedFields.map(::matchFieldLabel).joinToString("、")}。") else emptyList()), true)
            } else selected?.let { candidate ->
                MediaMatchImpact(candidate.externalId, revision,
                    "为${if (item?.structureKind == MediaItemKind.SERIES) "整个剧集" else "此文件"}使用《${candidate.title}》的 ${candidate.provider.uppercase()} 资料。",
                    listOf("原视频和观看记录保留。") +
                        (item?.protectedFields?.takeIf { it.isNotEmpty() }?.let { listOf("保留锁定或清空字段：${it.map(::matchFieldLabel).joinToString("、")}。") }
                            ?: listOf("已锁定或清空的字段会保留。")), candidate.canConfirm)
            },
            busy = busy, canApply = pending == null && initialized && conflict == null &&
                (if (seriesMode) seriesPreview != null && (selected == null || currentSelection()) else currentSelection()),
            conflict = conflict, problem = error ?: pending?.let { MediaProblem("结果待确认", "可以确认上一次操作的结果。", "确认上次操作") },
            canUndo = pending == null && !loading && item?.undoMatchRevision != null,
            canChooseSeries = item?.structureKind == MediaItemKind.VIDEO, seriesMode = seriesMode,
            seasonNumber = seasonNumber, episodeNumbers = episodeNumbers,
            canUndoMapping = pending == null && !loading && item?.undoMappingRevision != null,
            searched = searchedQuery.isNotBlank(), refreshPreview = refreshPreview,
            canRefresh = initialized && !loading && pending == null && item?.matchState == MediaCatalogMatchState.PROVIDER_CONFIRMED),
            imageLoader, refreshOnly = initialRefresh, onAction = { action ->
                when (action) {
                    PhoneMediaAction.Back -> if (!busy) onBack()
                    is PhoneMediaAction.MatchQuery -> {
                        val changed = query != action.query
                        val completed = composing && !action.composing
                        composing = action.composing
                        if (changed || completed || composing) {
                            searchGeneration++; searchJob?.cancel(); debounceJob?.cancel(); loading = false
                            failedSearch = null; query = action.query; resultsValid = false; seriesPreview = null
                            if (!composing) scheduleSearch()
                        }
                    }
                    is PhoneMediaAction.MatchSeriesMode -> if (seriesMode != action.series) {
                        searchGeneration++; searchJob?.cancel(); debounceJob?.cancel(); loading = false
                        failedSearch = null; seriesMode = action.series; resultsValid = false; seriesPreview = null; error = null
                        scheduleSearch()
                    }
                    is PhoneMediaAction.MatchSeason -> {
                        seasonNumber = action.value; seriesPreview = null
                        if (seriesMode) { searchGeneration++; searchJob?.cancel(); loading = false; resultsValid = false; scheduleSearch() }
                    }
                    is PhoneMediaAction.MatchEpisodes -> { episodeNumbers = action.value; seriesPreview = null }
                    PhoneMediaAction.PreviewSeriesMapping -> previewSeries()
                    PhoneMediaAction.UndoSeriesMapping -> submit(undo = identification, undoMapping = true)
                    is PhoneMediaAction.SearchMatches -> if (!busy && pending == null) { debounceJob?.cancel(); query = action.query; search(action.query, 1) }
                    is PhoneMediaAction.PreviewMatch -> if (currentResults() && action.expectedRevision == revision) { selected = candidates.firstOrNull { it.externalId == action.candidateId }; seriesPreview = null }
                    is PhoneMediaAction.ApplyMatch -> if (action.expectedRevision == revision) {
                        if (seriesMode) submit() else submit(selected?.takeIf { it.externalId == action.candidateId })
                    }
                    PhoneMediaAction.UndoMatch -> submit(undo = identification)
                    PhoneMediaAction.PreviewMetadataRefresh -> previewRefresh()
                    PhoneMediaAction.ApplyMetadataRefresh -> applyRefresh()
                    is PhoneMediaAction.LoadMore -> if (currentResults()) nextPage?.let { search(searchedQuery, it) }
                    is PhoneMediaAction.Retry -> when {
                        pending != null -> submit()
                        phoneMediaMatchRetrySearch(error, failedSearch) != null -> phoneMediaMatchRetrySearch(error, failedSearch)?.let { search(it.query, it.page) }
                        else -> refresh++
                    }
                    is PhoneMediaAction.ReloadMatch -> refresh++
                    else -> Unit
                }
            })
    }
}
