package io.github.kkwans.nasfilebrowser.ui.medialibrary

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalFocusManager
import io.github.kkwans.nasfilebrowser.ui.FilewayAlertDialog
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil3.ImageLoader
import io.github.kkwans.nasfilebrowser.R
import io.github.kkwans.nasfilebrowser.data.MediaMetadataRefreshPreview
import io.github.kkwans.nasfilebrowser.ui.adaptive.FilewaySplitWorkspace
import io.github.kkwans.nasfilebrowser.ui.adaptive.LocalFilewayWindowLayout
import io.github.kkwans.nasfilebrowser.ui.adaptive.SplitPaneSpec
import io.github.kkwans.nasfilebrowser.ui.adaptive.rememberFilewaySplitWorkspaceState
import io.github.kkwans.nasfilebrowser.ui.medialibrary.PhoneMediaEmptyState as FilewayEmptyState
import io.github.kkwans.nasfilebrowser.ui.medialibrary.PhoneMediaIcon as FilewayIcon
import io.github.kkwans.nasfilebrowser.ui.designsystem.FilewaySelectionRow
import io.github.kkwans.nasfilebrowser.ui.medialibrary.PhoneMediaTopAppBar as FilewayTopAppBar
import io.github.kkwans.fileway.design.R as Art

/** Controlled search/draft: host cancels obsolete requests and retains inputs after failures.
 * Only a matching, fresh impact preview can authorize the confirmation callback. */
@Composable internal fun PhoneMediaMatchReview(state: PhoneMediaMatchState, imageLoader: ImageLoader,
    onAction: (PhoneMediaAction) -> Unit, modifier: Modifier = Modifier,
    listState: LazyListState = rememberLazyListState(), refreshOnly: Boolean = false) {
    val focus = LocalFocusManager.current
    val wide = LocalFilewayWindowLayout.current.useDualPane && !refreshOnly
    var confirmUndo by remember(state.itemId, state.revision) { mutableStateOf(false) }
    var confirmMappingUndo by remember(state.itemId, state.revision) { mutableStateOf(false) }
    var queryField by remember(state.itemId) { mutableStateOf(TextFieldValue(state.query)) }
    LaunchedEffect(state.query) {
        if (queryField.text != state.query && queryField.composition == null) {
            queryField = TextFieldValue(state.query, selection = TextRange(state.query.length))
        }
    }

    @Composable fun MatchSearchBar() {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Surface(
                modifier = Modifier.weight(1f).heightIn(min = 44.dp),
                shape = RoundedCornerShape(PhoneMediaRadius.pill),
                color = MaterialTheme.colorScheme.surfaceContainer,
            ) {
                Row(
                    Modifier.fillMaxSize().padding(horizontal = 14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    FilewayIcon(Art.drawable.fileway_ic_search, null, Modifier.size(18.dp),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant)
                    Box(Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
                        if (queryField.text.isEmpty()) {
                            Text("输入片名搜索候选", style = PhoneMediaType.body,
                                color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
                        }
                        BasicTextField(
                            value = queryField,
                            onValueChange = { value ->
                                queryField = value
                                onAction(PhoneMediaAction.MatchQuery(value.text, value.composition != null))
                            },
                            enabled = !state.busy,
                            singleLine = true,
                            textStyle = PhoneMediaType.body.copy(color = MaterialTheme.colorScheme.onSurface),
                            cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                            keyboardActions = KeyboardActions(onSearch = {
                                if (queryField.text.isNotBlank() && !state.busy) {
                                    focus.clearFocus(); onAction(PhoneMediaAction.SearchMatches(queryField.text))
                                }
                            }),
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                    if (queryField.text.isNotEmpty() && !state.busy) {
                        IconButton(
                            onClick = {
                                queryField = TextFieldValue("")
                                onAction(PhoneMediaAction.MatchQuery("", false))
                            },
                            modifier = Modifier.size(28.dp),
                        ) {
                            FilewayIcon(Art.drawable.fileway_ic_close, "清空片名", Modifier.size(16.dp),
                                tint = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
            }
            TextButton(
                onClick = { focus.clearFocus(); onAction(PhoneMediaAction.SearchMatches(state.query)) },
                enabled = state.query.isNotBlank() && !state.busy,
                modifier = Modifier.heightIn(min = 44.dp),
                contentPadding = PaddingValues(horizontal = 10.dp),
            ) {
                Text("搜索", style = PhoneMediaType.action)
            }
        }
    }

    @Composable fun MatchContextSection() {
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(if (refreshOnly) "当前资料" else "文件信息", style = PhoneMediaType.sectionTitle,
                color = MaterialTheme.colorScheme.onBackground)
            if (state.currentTitle.isNotBlank()) {
                Text(state.currentTitle, style = PhoneMediaType.itemTitle, color = MaterialTheme.colorScheme.onSurface)
            }
            state.evidence.forEach { line ->
                Text(line, style = PhoneMediaType.secondary, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (!refreshOnly && state.canUndo) TextButton(onClick = { confirmUndo = true }, enabled = !state.busy) {
                    Text("撤销 TMDB 匹配", style = PhoneMediaType.action)
                }
                if (!refreshOnly && state.canUndoMapping) TextButton(onClick = { confirmMappingUndo = true }, enabled = !state.busy) {
                    Text("撤销剧集关联", style = PhoneMediaType.action)
                }
            }
            if (refreshOnly && state.canRefresh) {
                state.refreshPreview?.let { preview ->
                    Text("资料语言：${preview.currentLanguage.ifBlank { "未记录" }} → ${preview.targetLanguage}",
                        style = PhoneMediaType.body, modifier = Modifier.padding(top = 4.dp))
                    if (preview.changedFields.isNotEmpty()) Text("将更新：${preview.changedFields.joinToString("、")}",
                        style = PhoneMediaType.secondary, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    if (preview.protectedFields.isNotEmpty()) Text("保留人工锁定：${preview.protectedFields.joinToString("、")}",
                        style = PhoneMediaType.secondary, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Button(onClick = { onAction(PhoneMediaAction.ApplyMetadataRefresh) }, enabled = !state.busy && state.conflict == null && preview.canRefresh,
                        modifier = Modifier.padding(top = 6.dp).heightIn(min = 48.dp), shape = RoundedCornerShape(PhoneMediaRadius.card)) {
                        Text("刷新资料", style = PhoneMediaType.action)
                    }
                } ?: TextButton(onClick = { onAction(PhoneMediaAction.PreviewMetadataRefresh) }, enabled = !state.busy,
                    modifier = Modifier.heightIn(min = 48.dp)) { Text("预览资料刷新", style = PhoneMediaType.action) }
            }
        }
    }

    @Composable fun MatchKindAndSeriesSection() {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            if (state.canChooseSeries) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text("类型", style = PhoneMediaType.secondary, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    FilterChip(selected = !state.seriesMode, onClick = { onAction(PhoneMediaAction.MatchSeriesMode(false)) },
                        enabled = !state.busy, label = { Text("电影", style = PhoneMediaType.action) },
                        shape = RoundedCornerShape(PhoneMediaRadius.chip))
                    FilterChip(selected = state.seriesMode, onClick = { onAction(PhoneMediaAction.MatchSeriesMode(true)) },
                        enabled = !state.busy, label = { Text("剧集", style = PhoneMediaType.action) },
                        shape = RoundedCornerShape(PhoneMediaRadius.chip))
                }
            }
            if (state.seriesMode) {
                Surface(shape = RoundedCornerShape(PhoneMediaRadius.card), color = MaterialTheme.colorScheme.surfaceContainerLow) {
                    Column(Modifier.fillMaxWidth().padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("确定季集", style = PhoneMediaType.itemTitle)
                        Text("选择 TMDB 候选，或直接使用输入的剧名创建本地剧集。多个集号用英文逗号分隔。",
                            style = PhoneMediaType.secondary, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            OutlinedTextField(state.seasonNumber, { onAction(PhoneMediaAction.MatchSeason(it)) },
                                label = { Text("季号") }, singleLine = true, enabled = !state.busy,
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), modifier = Modifier.weight(1f))
                            OutlinedTextField(state.episodeNumbers, { onAction(PhoneMediaAction.MatchEpisodes(it)) },
                                label = { Text("集号，如 1,2") }, singleLine = true, enabled = !state.busy,
                                modifier = Modifier.weight(2f))
                        }
                        TextButton(onClick = { focus.clearFocus(); onAction(PhoneMediaAction.PreviewSeriesMapping) },
                            enabled = !state.busy && !state.candidates.loading && state.query.isNotBlank(),
                            modifier = Modifier.heightIn(min = 44.dp)) { Text("预览剧集关联", style = PhoneMediaType.action) }
                    }
                }
            }
        }
    }

    fun LazyListScope.candidateItems() {
        state.conflict?.let { conflict -> item(key = "conflict") {
            // No force-overwrite button. Reload must preserve the query and candidate selection.
            MediaProblemCard(conflict.copy(recoveryLabel = "重新载入资料"), { onAction(PhoneMediaAction.ReloadMatch(state.itemId)) })
        } }
        state.problem?.let { problem -> item(key = "problem") {
            MediaProblemCard(problem, { onAction(PhoneMediaAction.Retry("match")) })
        } }
        if (!refreshOnly) {
            state.candidates.problem?.let { problem -> item(key = "candidate-problem") {
                MediaProblemCard(problem, { onAction(PhoneMediaAction.Retry("match-candidates")) })
            } }
            if (state.searched || state.candidates.entries.isNotEmpty() || state.candidates.loading) {
                item(key = "candidate-heading") {
                    val countSuffix = if (state.candidates.entries.isNotEmpty()) " (${state.candidates.entries.size})" else ""
                    Text("搜索结果$countSuffix", style = PhoneMediaType.secondary,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            if (state.searched && state.candidates.entries.isEmpty() && !state.candidates.loading && state.candidates.problem == null && state.problem == null) {
                item(key = "empty") {
                    FilewayEmptyState(R.drawable.ic_search, "未找到匹配候选", "可尝试去掉年份、画质标签或改用原名重新搜索。")
                }
            }
            items(state.candidates.entries, key = { "candidate/${it.id}" }) { candidate ->
                MatchCandidateCard(
                    itemId = state.itemId,
                    candidate = candidate,
                    selected = candidate.id == state.selectedCandidate,
                    enabled = !state.busy && candidate.available,
                    imageLoader = imageLoader,
                    onSelect = { onAction(PhoneMediaAction.PreviewMatch(candidate.id, state.revision)) },
                )
            }
            item(key = "paging") { MediaPaging("match-candidates", state.candidates.loading, state.candidates.hasMore, onAction) }
            state.impact?.takeIf { it.candidateId == state.selectedCandidate }?.let { impact -> item(key = "impact") {
                Surface(shape = RoundedCornerShape(PhoneMediaRadius.card), color = MaterialTheme.colorScheme.surfaceContainerLow,
                    border = BorderStroke(0.5.dp, MaterialTheme.colorScheme.outlineVariant)) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("变更预览", style = PhoneMediaType.sectionTitle)
                        Text(impact.summary, style = PhoneMediaType.body)
                        impact.consequences.forEach { Text(it, style = PhoneMediaType.secondary,
                            color = MaterialTheme.colorScheme.onSurfaceVariant) }
                        Button(onClick = { onAction(PhoneMediaAction.ApplyMatch(impact.candidateId, impact.expectedRevision, state.suggestionOnly)) },
                            enabled = state.canApply && impact.canApply && !state.busy && state.conflict == null && impact.expectedRevision == state.revision,
                            modifier = Modifier.padding(top = 4.dp).fillMaxWidth().heightIn(min = 48.dp),
                            shape = RoundedCornerShape(PhoneMediaRadius.card)) {
                            Text(if (state.suggestionOnly) "提交建议" else "确认更正", style = PhoneMediaType.action)
                        }
                    }
                }
            } }
        }
        if (state.busy) item(key = "busy") { PhoneDetailLoading("正在处理，请稍候") }
    }

    Column(modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).imePadding()) {
        FilewayTopAppBar(if (refreshOnly) "刷新资料" else if (state.suggestionOnly) "提交识别建议" else "手动识别",
            leadingIcon = R.drawable.ic_arrow_back, leadingDescription = "返回", onLeadingClick = { onAction(PhoneMediaAction.Back) })
        if (wide) {
            val splitState = rememberFilewaySplitWorkspaceState(
                sceneKey = "media-management",
                spec = SplitPaneSpec(defaultRatio = 0.32f, minLeftDp = 280f, minRightDp = 380f),
            )
            FilewaySplitWorkspace(
                state = splitState,
                modifier = Modifier.weight(1f).fillMaxWidth(),
                showDetailInSinglePane = true,
                listPane = {
                    Column(
                        Modifier.fillMaxSize().verticalScroll(rememberScrollState())
                            .padding(horizontal = 20.dp, vertical = 14.dp),
                        verticalArrangement = Arrangement.spacedBy(16.dp),
                    ) {
                        MatchSearchBar()
                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
                        MatchContextSection()
                        MatchKindAndSeriesSection()
                    }
                },
                detailPane = {
                    LazyColumn(
                        Modifier.fillMaxSize(),
                        state = listState,
                        contentPadding = PaddingValues(horizontal = 24.dp, vertical = 14.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        candidateItems()
                    }
                },
            )
        } else {
            LazyColumn(Modifier.weight(1f).fillMaxWidth(), state = listState,
                contentPadding = PaddingValues(horizontal = PhoneMediaSpace.gutterPhone, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp)) {
                if (!refreshOnly) item(key = "search") { MatchSearchBar() }
                item(key = "current") {
                    MatchContextSection()
                    if (!refreshOnly) HorizontalDivider(Modifier.padding(top = 12.dp),
                        color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
                }
                if (!refreshOnly && (state.canChooseSeries || state.seriesMode)) {
                    item(key = "kind") { MatchKindAndSeriesSection() }
                }
                candidateItems()
            }
        }
    }
    if (confirmUndo) FilewayAlertDialog(
        onDismissRequest = { confirmUndo = false },
        title = { Text("撤销本次匹配？") },
        text = { Text("将恢复上一次 TMDB 匹配或回到未匹配。手动修改和观看记录会保留。") },
        confirmButton = { TextButton(onClick = { confirmUndo = false; onAction(PhoneMediaAction.UndoMatch) }) { Text("撤销匹配") } },
        dismissButton = { TextButton(onClick = { confirmUndo = false }) { Text("取消") } },
    )
    if (confirmMappingUndo) FilewayAlertDialog(
        onDismissRequest = { confirmMappingUndo = false }, title = { Text("撤销剧集关联？") },
        text = { Text("将恢复原视频的未分类关联。原视频、手动资料和观看记录会保留。") },
        confirmButton = { TextButton(onClick = { confirmMappingUndo = false; onAction(PhoneMediaAction.UndoSeriesMapping) }) { Text("撤销关联") } },
        dismissButton = { TextButton(onClick = { confirmMappingUndo = false }) { Text("取消") } },
    )
}

@Composable private fun MatchCandidateCard(
    itemId: String,
    candidate: MediaMatchCandidate,
    selected: Boolean,
    enabled: Boolean,
    imageLoader: ImageLoader,
    onSelect: () -> Unit,
) {
    var showDiagnostics by remember(itemId, candidate.id) { mutableStateOf(false) }
    val colors = MaterialTheme.colorScheme
    val cardShape = RoundedCornerShape(PhoneMediaRadius.card)
    val posterShape = RoundedCornerShape(PhoneMediaRadius.poster)
    Surface(
        shape = cardShape,
        color = if (selected) colors.primaryContainer.copy(alpha = 0.28f) else colors.surface,
        border = BorderStroke(if (selected) 1.dp else 0.5.dp, if (selected) colors.primary else colors.outlineVariant.copy(alpha = 0.6f)),
    ) {
        Row(
            Modifier.fillMaxWidth()
                .selectable(selected = selected, enabled = enabled, role = Role.RadioButton, onClick = onSelect)
                .padding(12.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.Top,
        ) {
            Box(Modifier.width(72.dp).aspectRatio(2f / 3f).clip(posterShape)) {
                MediaImage(candidate.poster, imageLoader, Modifier.fillMaxSize(), framed = false)
                candidate.kindLabel?.let { kind ->
                    Box(Modifier.matchParentSize().background(Brush.verticalGradient(
                        0.62f to Color.Transparent, 1f to Color.Black.copy(alpha = 0.62f))))
                    Text(kind, Modifier.align(Alignment.BottomEnd).padding(end = 5.dp, bottom = 4.dp),
                        style = phoneMediaTextStyle(11, 14, FontWeight.Medium), color = Color.White, maxLines = 1)
                }
            }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(candidate.title, style = PhoneMediaType.itemTitle.copy(fontWeight = FontWeight.SemiBold),
                    color = colors.onSurface, maxLines = 2, overflow = TextOverflow.Ellipsis)
                candidate.originalTitle?.let { orig ->
                    Text(orig, style = PhoneMediaType.badge.copy(fontWeight = FontWeight.Normal),
                        color = colors.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                val yearSeason = listOfNotNull(candidate.yearLabel, candidate.seasonLabel).joinToString(" · ")
                if (yearSeason.isNotBlank()) {
                    Text(yearSeason, style = PhoneMediaType.badge.copy(fontWeight = FontWeight.Normal),
                        color = colors.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                } else if (candidate.metadata.isNotBlank()) {
                    Text(candidate.metadata, style = PhoneMediaType.secondary, color = colors.onSurfaceVariant,
                        maxLines = 2, overflow = TextOverflow.Ellipsis)
                }
                candidate.castLabel?.let { cast ->
                    Text(cast, style = PhoneMediaType.secondary, color = colors.onSurfaceVariant,
                        maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    candidate.providerLabel?.let { provider ->
                        Text("来源：$provider", style = PhoneMediaType.badge.copy(fontWeight = FontWeight.Normal),
                            color = colors.onSurfaceVariant)
                    }
                    Text(
                        if (showDiagnostics) "收起依据" else "识别依据",
                        style = PhoneMediaType.badge,
                        color = colors.primary,
                        modifier = Modifier.clip(RoundedCornerShape(4.dp))
                            .clickable { showDiagnostics = !showDiagnostics }
                            .padding(horizontal = 4.dp, vertical = 2.dp),
                    )
                }
                if (showDiagnostics) {
                    Column(Modifier.padding(top = 4.dp).fillMaxWidth()
                        .background(colors.surfaceContainerLow, RoundedCornerShape(PhoneMediaRadius.chip))
                        .padding(horizontal = 8.dp, vertical = 6.dp),
                        verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(candidate.externalIds, style = PhoneMediaType.badge.copy(fontWeight = FontWeight.Normal),
                            color = colors.onSurfaceVariant)
                        candidate.evidence?.let { Text(it, style = PhoneMediaType.badge.copy(fontWeight = FontWeight.Normal),
                            color = colors.onSurface) }
                    }
                }
            }
            Box(Modifier.padding(top = 34.dp)) {
                RadioButton(selected = selected, onClick = null, enabled = enabled)
            }
        }
    }
}

/** Host-provided source roots and policy choices are authoritative: do not invent local/NAS
 * paths, online-provider readiness, language defaults or permission grants in this form. */
@Composable internal fun PhoneMediaLibrarySetup(state: PhoneMediaSetupState,
    onAction: (PhoneMediaAction) -> Unit, modifier: Modifier = Modifier,
    listState: LazyListState = rememberLazyListState()) {
    val focus = LocalFocusManager.current
    val draft = state.draft
    val ready = state.canCreate && !state.busy && !state.loading && draft.name.isNotBlank() && state.nameError == null &&
        state.sourceError == null && state.roots.any { it.id == draft.sourceRootId && it.available } &&
        state.languages.any { it.id == draft.languageId && it.enabled } &&
        state.networkPolicies.any { it.id == draft.networkPolicyId && it.enabled }
    Column(modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).imePadding()) {
        FilewayTopAppBar("创建媒体库", leadingIcon = R.drawable.ic_arrow_back, leadingDescription = "返回",
            onLeadingClick = { onAction(PhoneMediaAction.Back) })
        LazyColumn(Modifier.fillMaxSize(), state = listState, contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)) {
            item(key = "intro") {
                Text("从已有目录开始", style = MaterialTheme.typography.headlineSmall)
                Text("新媒体库默认仅自己可见。扫描读取影片与本地资料，不改名、不移动原文件。",
                    Modifier.padding(top = 8.dp), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            state.problem?.let { problem -> item(key = "problem") {
                MediaProblemCard(problem, { onAction(PhoneMediaAction.Retry("library-setup")) })
            } }
            if (state.loading) item(key = "loading") { PhoneDetailLoading("正在加载可用来源") }
            item(key = "name") {
                OutlinedTextField(draft.name, { onAction(PhoneMediaAction.SetupDraft(draft.copy(name = it))) },
                    label = { Text("媒体库名称") }, enabled = !state.busy, singleLine = true, isError = state.nameError != null,
                    supportingText = state.nameError?.let { error -> { Text(error) } }, shape = MaterialTheme.shapes.medium,
                    modifier = Modifier.fillMaxWidth(), keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                    keyboardActions = KeyboardActions(onDone = { focus.clearFocus() }))
            }
            item(key = "source-heading") {
                MediaHeading("影视来源")
                Text("仅列出你有权使用的目录。", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                state.sourceError?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error) }
            }
            if (state.roots.isEmpty() && !state.loading) item(key = "no-roots") {
                FilewayEmptyState(R.drawable.ic_folder, "暂无可选择的来源", "请先连接来源，或请管理员授予目录访问权限。")
            }
            items(state.roots, key = { "root/${it.id}" }) { root ->
                FilewaySelectionRow(root.name, listOfNotNull(root.description, root.unavailableReason).joinToString("\n"),
                    selected = draft.sourceRootId == root.id, enabled = root.available && !state.busy,
                    onClick = { onAction(PhoneMediaAction.SetupDraft(draft.copy(sourceRootId = root.id))) })
            }
            item(key = "language") {
                Column(Modifier.selectableGroup(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    MediaHeading("资料语言")
                    state.languages.forEach { language ->
                        FilewaySelectionRow(language.label, language.description, draft.languageId == language.id,
                            enabled = language.enabled && !state.busy,
                            onClick = { onAction(PhoneMediaAction.SetupDraft(draft.copy(languageId = language.id))) })
                    }
                    if (state.languages.isEmpty()) Text("暂无可用语言配置", style = MaterialTheme.typography.bodySmall)
                }
            }
            item(key = "network") {
                Column(Modifier.selectableGroup(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    MediaHeading("资料获取方式")
                    state.networkPolicies.forEach { policy ->
                        FilewaySelectionRow(policy.label, policy.description, draft.networkPolicyId == policy.id,
                            enabled = policy.enabled && !state.busy,
                            onClick = { onAction(PhoneMediaAction.SetupDraft(draft.copy(networkPolicyId = policy.id))) })
                    }
                    if (state.networkPolicies.isEmpty()) Text("暂无可用资料策略", style = MaterialTheme.typography.bodySmall)
                }
            }
            item(key = "submit") {
                if (state.busy) PhoneDetailLoading("正在创建媒体库")
                Button(onClick = { focus.clearFocus(); onAction(PhoneMediaAction.SubmitLibrary(draft)) }, enabled = ready,
                    modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp), shape = MaterialTheme.shapes.medium) { Text("创建媒体库") }
            }
        }
    }
}
