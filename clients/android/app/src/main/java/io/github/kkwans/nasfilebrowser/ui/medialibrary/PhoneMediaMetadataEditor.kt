package io.github.kkwans.nasfilebrowser.ui.medialibrary

import io.github.kkwans.nasfilebrowser.ui.adaptive.FilewayBackHandler as BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import coil3.ImageLoader
import io.github.kkwans.nasfilebrowser.data.*
import io.github.kkwans.nasfilebrowser.ui.FileOperationDialog
import io.github.kkwans.nasfilebrowser.ui.adaptive.LocalFilewayWindowLayout
import io.github.kkwans.nasfilebrowser.ui.medialibrary.PhoneMediaTopAppBar as FilewayTopAppBar
import io.github.kkwans.fileway.design.R as Art
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

internal enum class PhoneMetadataEditMode { VALUE, CLEAR, RESET }
internal data class PhoneMetadataFieldDraft(val text: String, val locked: Boolean, val mode: PhoneMetadataEditMode = PhoneMetadataEditMode.VALUE)
private data class MetadataFieldSpec(val key: String, val label: String, val multiple: Boolean = false, val limit: Int = 1024)
private val metadataEditorFields = listOf(
    MetadataFieldSpec("title", "片名"), MetadataFieldSpec("originaltitle", "原名"),
    MetadataFieldSpec("year", "年份"), MetadataFieldSpec("premiered", "首映日期"),
    MetadataFieldSpec("plot", "简介", limit = 65536), MetadataFieldSpec("genre", "风格", multiple = true),
    MetadataFieldSpec("country", "地区", multiple = true), MetadataFieldSpec("tagline", "标语", limit = 4096),
    MetadataFieldSpec("studio", "制作公司", multiple = true), MetadataFieldSpec("runtime", "时长（分钟）"),
)

internal fun phoneMetadataDraftPatches(fields: Map<String, MediaMetadataField>, drafts: Map<String, PhoneMetadataFieldDraft>): Map<String, MediaMetadataFieldPatch> =
    buildMap {
        drafts.forEach { (name, draft) ->
            val spec = requireNotNull(metadataEditorFields.firstOrNull { it.key == name })
            val original = fields[name]
            when (draft.mode) {
                PhoneMetadataEditMode.CLEAR -> { require(name != "title"); put(name, MediaMetadataFieldPatch(clear = true, locked = true)) }
                PhoneMetadataEditMode.RESET -> {
                    require(original?.explicitClear == true) { "只有已明确清空的字段才能撤销清空。" }
                    put(name, MediaMetadataFieldPatch(reset = true))
                }
                PhoneMetadataEditMode.VALUE -> {
                    val values = if (spec.multiple) draft.text.lines().map(String::trim).filter(String::isNotEmpty).distinct() else listOf(draft.text.trim())
                    val changed = values != original?.values.orEmpty()
                    val lock = draft.locked.takeIf { it != (original?.locked == true) }
                    if (changed) {
                        require(values.isNotEmpty() && values.size <= 128 && values.all {
                            it.isNotBlank() && it.codePointCount(0, it.length) <= spec.limit && it.none { char -> char.isISOControl() && char !in "\n\r\t" }
                        }) { "${spec.label}为空或超过长度限制，请使用明确的清空操作。" }
                        if (name == "year") require(values.single().toIntOrNull()?.let { it in 1800..2199 } == true) { "年份应为 1800–2199。" }
                        if (name == "premiered") require(runCatching { java.time.LocalDate.parse(values.single()) }.isSuccess) { "首映日期应为 YYYY-MM-DD。" }
                        put(name, MediaMetadataFieldPatch(values = values, locked = draft.locked))
                    } else if (lock != null) put(name, MediaMetadataFieldPatch(locked = lock))
                }
            }
        }
    }

private val metadataDraftSaver = listSaver<Map<String, PhoneMetadataFieldDraft>, String>(
    save = { map -> map.flatMap { (name, field) -> listOf(name, field.text, field.locked.toString(), field.mode.name) } },
    restore = { values -> if (values.size % 4 != 0) emptyMap() else runCatching {
        values.chunked(4).associate { row ->
            require(metadataEditorFields.any { it.key == row[0] })
            row[0] to PhoneMetadataFieldDraft(row[1], row[2].toBooleanStrict(), PhoneMetadataEditMode.valueOf(row[3]))
        }
    }.getOrDefault(emptyMap()) },
)

/** Drafts and conditional writes are independent from identification and provider refresh. */
@Composable internal fun PhoneMediaMetadataEditor(
    repository: MediaLibraryRepository, ref: MediaCatalogRef, imageLoader: ImageLoader,
    onBack: () -> Unit, onSaved: () -> Unit, modifier: Modifier = Modifier,
) {
    key(repository.scope.account, ref.libraryId, ref.itemId) {
        val scope = rememberCoroutineScope()
        var item by remember { mutableStateOf<MediaItemDetail?>(null) }
        var drafts by rememberSaveable(stateSaver = metadataDraftSaver) { mutableStateOf(emptyMap<String, PhoneMetadataFieldDraft>()) }
        var loading by remember { mutableStateOf(true) }
        var saving by remember { mutableStateOf(false) }
        var allowed by remember { mutableStateOf(false) }
        var problem by remember { mutableStateOf<MediaProblem?>(null) }
        var conflict by rememberSaveable { mutableStateOf(false) }
        var reviewed by rememberSaveable { mutableStateOf(false) }
        var loadedConflict by remember { mutableStateOf(false) }
        var pending by remember { mutableStateOf<MediaOperation?>(null) }
        var discard by remember { mutableStateOf(false) }
        var confirm by remember { mutableStateOf(false) }
        val patches = runCatching { phoneMetadataDraftPatches(item?.fields.orEmpty(), drafts) }
        val changed = patches.getOrNull()?.isNotEmpty() == true
        fun leave() { if (!saving) { if (drafts.isNotEmpty()) discard = true else onBack() } }
        fun load() {
            loading = true; problem = null
            scope.launch {
                try {
                    when (val library = repository.getLibrary(ref.libraryId)) {
                        is MediaReadResult.Success -> allowed = library.value.role in setOf(MediaLibraryRole.OWNER, MediaLibraryRole.EDITOR)
                        is MediaReadResult.Failure -> { allowed = false; problem = problem(library.error, "无法读取编辑权限"); return@launch }
                    }
                    if (!allowed) { item = null; problem = MediaProblem("无法编辑资料", "当前账号没有此媒体库的资料编辑权限。"); return@launch }
                    when (val result = repository.getItem(ref.libraryId, ref.itemId)) {
                        is MediaReadResult.Success -> { item = result.value; loadedConflict = conflict; reviewed = false }
                        is MediaReadResult.Failure -> {
                            if (result.error.invalidatesVisibleData()) item = null
                            problem = problem(result.error, "无法读取影视资料")
                        }
                    }
                    pending = repository.pendingItemMetadataOperation(ref)
                } catch (cancelled: CancellationException) { throw cancelled }
                catch (_: Exception) { problem = MediaProblem("无法读取影视资料", "请检查连接和本机操作记录后重试。草稿已保留。", "重试") }
                finally { loading = false }
            }
        }
        fun submit(retry: Boolean = false) {
            val current = item ?: return
            if (saving || !allowed || conflict && (!loadedConflict || !reviewed)) return
            val changes = patches.getOrElse { problem = MediaProblem("请检查输入", it.message.orEmpty()); return }
            val operation = if (retry) pending ?: return else {
                if (pending != null || changes.isEmpty()) return
                repository.newOperation()
            }
            saving = true; problem = null; confirm = false
            scope.launch {
                try {
                    val result = if (retry) repository.retryOperation(operation)
                        else repository.patchMetadata(operation, ref.libraryId, ref.itemId, current.item.revision, changes)
                    when (result) {
                        is MediaWriteResult.Success -> {
                            repository.forgetResolvedOperation(operation)
                            pending = null; drafts = emptyMap(); onSaved()
                        }
                        is MediaWriteResult.Failure -> {
                            if (result.error.mutationMayHaveCommitted || result.journalStorageFailed) pending = operation
                            else {
                                repository.forgetResolvedOperation(operation)
                                if (result.error.kind == MediaFailureKind.CONFLICT) { conflict = true; loadedConflict = false; reviewed = false }
                            }
                            problem = if (pending != null) MediaProblem("保存结果待确认", "使用原操作确认结果，避免重复保存。", "确认结果")
                                else problem(result.error, "资料未能保存")
                        }
                    }
                } catch (cancelled: CancellationException) { throw cancelled }
                catch (_: Exception) {
                    pending = try { repository.pendingItemMetadataOperation(ref) }
                        catch (cancelled: CancellationException) { throw cancelled }
                        catch (_: Exception) { operation }
                    problem = MediaProblem("资料未能保存", if (pending != null) "请使用原操作确认结果。" else "请检查连接后重试。", "重试")
                } finally { saving = false }
            }
        }
        LaunchedEffect(repository, ref) { load() }
        BackHandler { leave() }
        val split = LocalFilewayWindowLayout.current.useDualPane
        Column(modifier.fillMaxSize().imePadding()) {
            FilewayTopAppBar("信息编辑", leadingIcon = Art.drawable.fileway_ic_arrow_back, leadingDescription = "返回",
                onLeadingClick = ::leave)
            Row(Modifier.weight(1f).fillMaxWidth()) {
                if (split) Column(Modifier.width(280.dp).padding(24.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text(item?.item?.title ?: "影视资料", style = PhoneMediaType.pageTitle)
                    Text("修改作品资料，不影响源文件、播放记录或下载。", style = PhoneMediaType.secondary,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                LazyColumn(Modifier.weight(1f), contentPadding = PaddingValues(horizontal = 20.dp, vertical = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(20.dp)) {
                    if (loading) item { PhoneDetailLoading("正在读取影视资料") }
                    problem?.let { issue -> item { MediaProblemCard(issue, { if (pending != null) submit(true) else load() }) } }
                    if (pending != null) item { TextButton({ submit(true) }, enabled = !saving) { Text("确认上次保存结果") } }
                    if (conflict) item {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text("服务器资料已变化。草稿已保留，请重新读取并逐项核对。", style = PhoneMediaType.body)
                            TextButton(::load, enabled = !saving && !loading) { Text("重新读取服务器资料") }
                            if (loadedConflict) Row(verticalAlignment = Alignment.CenterVertically) {
                                Checkbox(reviewed, { reviewed = it }); Text("已核对更新后的资料", style = PhoneMediaType.body)
                            }
                        }
                    }
                    if (item != null && allowed) items(metadataEditorFields, key = { it.key }) { spec ->
                        val original = item?.fields?.get(spec.key)
                        val draft = drafts[spec.key] ?: PhoneMetadataFieldDraft(original?.values.orEmpty().joinToString(if (spec.multiple) "\n" else ""), original?.locked == true)
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            OutlinedTextField(draft.text, { value -> drafts = drafts + (spec.key to draft.copy(text = value, mode = PhoneMetadataEditMode.VALUE)) },
                                modifier = Modifier.fillMaxWidth(), label = { Text(spec.label) }, minLines = if (spec.key == "plot") 3 else 1,
                                maxLines = if (spec.key == "plot") 12 else if (spec.multiple) 6 else 3,
                                enabled = !saving && pending == null, shape = MaterialTheme.shapes.medium,
                                supportingText = { Text(when (draft.mode) {
                                    PhoneMetadataEditMode.CLEAR -> "保存时清空并锁定此字段"
                                    PhoneMetadataEditMode.RESET -> "保存时撤销清空标记；来源资料将在后续读取或扫描时重新参与"
                                    else -> if (spec.multiple) "每行一个值" else if (original?.locked == true) "当前字段已锁定" else ""
                                }) })
                            if (loadedConflict && drafts.containsKey(spec.key)) Text("服务器：${original?.values.orEmpty().joinToString(" / ").ifBlank { "未填写" }}",
                                style = PhoneMediaType.secondary, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Checkbox(draft.locked, { drafts = drafts + (spec.key to draft.copy(locked = it, mode = PhoneMetadataEditMode.VALUE)) },
                                        enabled = !saving && pending == null && draft.mode == PhoneMetadataEditMode.VALUE,
                                        modifier = Modifier.semantics { contentDescription = "锁定${spec.label}" })
                                    Text("锁定", style = PhoneMediaType.action)
                                }
                                if (spec.key != "title") TextButton({ drafts = drafts + (spec.key to draft.copy(mode = PhoneMetadataEditMode.CLEAR, locked = true)) }, enabled = !saving && pending == null) { Text("清空") }
                                if (original?.explicitClear == true) TextButton({ drafts = drafts + (spec.key to draft.copy(mode = PhoneMetadataEditMode.RESET, locked = false)) }, enabled = !saving && pending == null) { Text("撤销清空") }
                            }
                        }
                    }
                }
            }
            if (drafts.isNotEmpty()) patches.exceptionOrNull()?.message?.let { validation ->
                Text(validation, Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 8.dp),
                    style = PhoneMediaType.secondary, color = MaterialTheme.colorScheme.error)
            }
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            Button({ confirm = true }, Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 12.dp).heightIn(min = 52.dp),
                enabled = allowed && changed && !saving && !loading && pending == null && (!conflict || loadedConflict && reviewed), shape = MaterialTheme.shapes.medium) {
                Text(if (saving) "正在保存…" else "保存")
            }
        }
        if (discard) FileOperationDialog("放弃未保存的修改？", { discard = false }, footer = {
            TextButton({ discard = false }) { Text("继续编辑") }; TextButton(onBack) { Text("放弃修改") }
        }) { Text("这次输入尚未保存到影视资料。") }
        if (confirm) FileOperationDialog("确认更新资料", { confirm = false }, footer = {
            TextButton({ confirm = false }) { Text("返回核对") }; TextButton({ submit() }) { Text("保存资料") }
        }) {
          Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("仅更新当前作品的以下字段：")
            patches.getOrDefault(emptyMap()).forEach { (name, patch) ->
                Text("${metadataEditorFields.first { it.key == name }.label} · ${if (patch.clear) "清空并锁定" else if (patch.reset) "撤销清空" else "修改"}", style = PhoneMediaType.body)
            }
          }
        }
    }
}
