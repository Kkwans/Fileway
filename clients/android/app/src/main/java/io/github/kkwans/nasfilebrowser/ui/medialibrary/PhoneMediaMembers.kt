package io.github.kkwans.nasfilebrowser.ui.medialibrary

import io.github.kkwans.nasfilebrowser.ui.adaptive.FilewayBackHandler as BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import io.github.kkwans.nasfilebrowser.R
import io.github.kkwans.nasfilebrowser.data.*
import io.github.kkwans.nasfilebrowser.ui.FilewayAlertDialog
import io.github.kkwans.nasfilebrowser.ui.designsystem.FilewayStatusBanner
import io.github.kkwans.nasfilebrowser.ui.designsystem.FilewayStatusKind
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlin.coroutines.coroutineContext

/** The server returns only existing grants on this owned library, never an account directory. */
@Composable
internal fun PhoneMediaMembers(repository: MediaLibraryRepository, libraryId: String, onBack: () -> Unit, onChanged: () -> Unit) {
    val scope = rememberCoroutineScope()
    var members by remember(repository, libraryId) { mutableStateOf<List<MediaLibraryMember>>(emptyList()) }
    var cursor by remember(repository, libraryId) { mutableStateOf<String?>(null) }
    var revision by remember(repository, libraryId) { mutableStateOf<Long?>(null) }
    var canGrant by remember(repository, libraryId) { mutableStateOf(false) }
    var loading by remember(repository, libraryId) { mutableStateOf(false) }
    var busy by remember(repository, libraryId) { mutableStateOf(false) }
    var loadError by remember(repository, libraryId) { mutableStateOf<String?>(null) }
    var actionError by remember(repository, libraryId) { mutableStateOf<String?>(null) }
    var notice by remember(repository, libraryId) { mutableStateOf<String?>(null) }
    var pendingId by rememberSaveable(libraryId) { mutableStateOf<String?>(null) }
    var journalChecked by remember(repository, libraryId) { mutableStateOf(false) }
    var journalRefresh by remember(repository, libraryId) { mutableIntStateOf(0) }
    var dialog by rememberSaveable(libraryId) { mutableStateOf("") }
    var draftUser by rememberSaveable(libraryId) { mutableStateOf("") }
    var draftRole by rememberSaveable(libraryId) { mutableStateOf(MediaMemberRole.VIEWER) }
    var loadJob by remember(repository, libraryId) { mutableStateOf<Job?>(null) }
    var loadGeneration by remember(repository, libraryId) { mutableLongStateOf(0) }

    fun load(reset: Boolean) {
        if (!reset && (loading || cursor == null)) return
        loadJob?.cancel()
        val generation = ++loadGeneration
        val next = if (reset) null else cursor
        loading = true; loadError = null
        loadJob = scope.launch {
            try {
                val result = repository.listLibraryMembers(libraryId, cursor = next)
                coroutineContext.ensureActive()
                if (generation != loadGeneration || result.scope != repository.scope) return@launch
                when (result) {
                    is MediaReadResult.Success -> {
                        val page = result.value
                        if (!reset && revision != page.libraryRevision) {
                            members = emptyList(); cursor = null; revision = null; canGrant = false
                            loadError = "媒体库权限已变化，请重新读取。"
                        } else {
                            members = (if (reset) page.items else members + page.items).distinctBy { it.userId }
                            cursor = page.nextCursor; revision = page.libraryRevision; canGrant = page.canGrant
                        }
                    }
                    is MediaReadResult.Failure -> {
                        if (result.error.invalidatesVisibleData()) { members = emptyList(); cursor = null; revision = null; canGrant = false }
                        loadError = when (result.error.kind) {
                            MediaFailureKind.CONFLICT -> "媒体库权限已变化，请重新读取。"
                            MediaFailureKind.FORBIDDEN, MediaFailureKind.NOT_FOUND -> "无法读取成员，请确认当前库的管理权限和服务器版本。"
                            MediaFailureKind.AUTHENTICATION -> "登录已失效，请重新登录后查看。"
                            else -> "暂时无法读取媒体库成员，请重试。"
                        }
                    }
                }
            } finally { if (generation == loadGeneration) loading = false }
        }
    }

    suspend fun accept(operation: MediaOperation, result: MediaWriteResult<*>) {
        if (result.scope != repository.scope) return
        when (result) {
            is MediaWriteResult.Success -> {
                if (result.value !is MediaMemberChange) { actionError = "成员操作回执无效，请重新读取。"; return }
                pendingId = null; dialog = ""; actionError = null
                notice = if (result.journalStorageFailed || result.sessionSyncIncomplete)
                    "权限已更新，但本机会话同步未完成，请重新登录后核对。" else "媒体库权限已更新。"
                try { repository.forgetResolvedOperation(operation) }
                catch (cancelled: CancellationException) { throw cancelled }
                catch (_: Exception) { notice = "权限已更新，但本地记录未能清理，请重新读取。" }
                onChanged(); load(reset = true)
            }
            is MediaWriteResult.Failure -> {
                if (result.error.mutationMayHaveCommitted) {
                    pendingId = operation.id
                    actionError = "结果尚未确认，请核对原操作；不会重复创建新操作。"
                } else {
                    pendingId = null
                    try { repository.forgetResolvedOperation(operation) }
                    catch (cancelled: CancellationException) { throw cancelled }
                    catch (_: Exception) { journalChecked = false; journalRefresh++ }
                    actionError = when (result.error.kind) {
                        MediaFailureKind.CONFLICT -> "媒体库已变化，已重新读取；请检查保留的输入后再保存。"
                        MediaFailureKind.FORBIDDEN -> "当前账号无权修改此媒体库成员。"
                        MediaFailureKind.NOT_FOUND -> "账号不存在或媒体库已不可访问。"
                        else -> "无法更新成员权限，请检查输入后重试。"
                    }
                    if (result.error.kind == MediaFailureKind.CONFLICT || result.error.invalidatesVisibleData()) load(reset = true)
                }
            }
        }
    }
    fun reconcile() {
        val id = pendingId ?: return
        if (busy) return
        busy = true; actionError = null
        scope.launch {
            try { accept(MediaOperation(repository.scope.account, id), repository.retryOperation(MediaOperation(repository.scope.account, id))) }
            catch (cancelled: CancellationException) { throw cancelled }
            catch (_: Exception) { actionError = "暂时无法核对原操作，请稍后重试。" }
            finally { busy = false }
        }
    }
    fun submit(userId: Long, role: MediaMemberRole?, revoke: Boolean) {
        val currentRevision = revision ?: return
        if (busy || pendingId != null || !journalChecked || loading || loadError != null) return
        // Do not silently change a grant hidden on an unconsumed page when the user asked to add one.
        if (dialog == "add" && (cursor != null || members.any { it.userId == userId })) return
        val operation = repository.newOperation()
        pendingId = operation.id; busy = true; actionError = null; notice = null
        scope.launch {
            try {
                val result = if (revoke) repository.revokeMember(operation, libraryId, currentRevision, userId)
                    else repository.grantMember(operation, libraryId, currentRevision, userId, requireNotNull(role))
                accept(operation, result)
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (_: Exception) { actionError = "结果尚未确认，请核对原操作。" }
            finally { busy = false }
        }
    }
    LaunchedEffect(repository, libraryId, journalRefresh) {
        journalChecked = false
        try { pendingId = repository.pendingLibraryMemberOperation(libraryId)?.id; journalChecked = true }
        catch (cancelled: CancellationException) { throw cancelled }
        catch (_: Exception) { actionError = "无法读取本机待确认操作，请重试。" }
    }
    LaunchedEffect(repository, libraryId) { load(reset = true) }
    LaunchedEffect(notice) { if (notice != null) { delay(5_000); notice = null } }
    DisposableEffect(repository, libraryId) { onDispose { loadJob?.cancel() } }
    BackHandler(enabled = busy) { }

    Column(Modifier.fillMaxSize()) {
        PhoneMediaTopAppBar("用户权限", leadingIcon = R.drawable.media_ic_caret_left, leadingDescription = "返回",
            onLeadingClick = { if (!busy) onBack() })
        Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.TopCenter) {
            LazyColumn(Modifier.widthIn(max = 680.dp).fillMaxSize(), contentPadding = PaddingValues(20.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)) {
                item(key = "explanation") {
                    Text("这里只显示本媒体库已授权的用户 ID。成员角色不会替代源文件、播放或下载权限。",
                        style = PhoneMediaType.secondary, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                notice?.let { message -> item(key = "notice") {
                    FilewayStatusBanner(message, FilewayStatusKind.SUCCESS, onDismiss = { notice = null })
                } }
                if (pendingId != null || !journalChecked) item(key = "pending") {
                    FilewayStatusBanner(actionError ?: if (pendingId != null) "存在待确认的成员操作。" else "正在核对本机操作记录。",
                        FilewayStatusKind.WARNING, actionLabel = if (pendingId != null) "核对结果" else "重试",
                        onAction = if (pendingId != null) ::reconcile else ({ journalRefresh++; Unit }))
                } else if (actionError != null && dialog.isEmpty()) item(key = "action-error") {
                    FilewayStatusBanner(actionError!!, FilewayStatusKind.ERROR, onDismiss = { actionError = null })
                }
                if (loading && members.isEmpty()) item(key = "loading") { PhoneDetailLoading("正在读取媒体库成员") }
                if (loadError != null) item(key = "load-error") {
                    MediaProblemCard(MediaProblem("无法读取成员", loadError!!, "重试"), { load(reset = true) })
                }
                if (!loading && loadError == null && revision != null && members.isEmpty()) item(key = "empty") {
                    Text("此媒体库尚未授权其他用户。", style = PhoneMediaType.body, modifier = Modifier.padding(vertical = 16.dp))
                }
                items(members, key = { it.userId }) { member ->
                    Surface(shape = MaterialTheme.shapes.medium, color = MaterialTheme.colorScheme.surfaceContainerLow) {
                        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text("用户 ID ${member.userId}", style = PhoneMediaType.itemTitle)
                            Text(if (member.role == MediaMemberRole.EDITOR) "编辑者" else "查看者",
                                style = PhoneMediaType.secondary, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                TextButton(onClick = { draftUser = member.userId.toString(); draftRole = member.role; dialog = "edit"; actionError = null },
                                    enabled = canGrant && !busy && !loading && loadError == null && pendingId == null && journalChecked) { Text("调整角色") }
                                TextButton(onClick = { draftUser = member.userId.toString(); dialog = "revoke"; actionError = null },
                                    enabled = !busy && !loading && loadError == null && pendingId == null && journalChecked) { Text("撤销权限") }
                            }
                        }
                    }
                }
                if (cursor != null && !loading && loadError == null) item(key = "more") {
                    TextButton(onClick = { load(reset = false) }, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) { Text("加载更多") }
                }
                item(key = "add") {
                    Button(onClick = { draftUser = ""; draftRole = MediaMemberRole.VIEWER; dialog = "add"; actionError = null },
                        enabled = canGrant && revision != null && cursor == null && !busy && !loading && loadError == null && pendingId == null && journalChecked,
                        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp), shape = MaterialTheme.shapes.medium) { Text("添加成员") }
                    if (revision != null && !canGrant) Text("当前媒体库或服务器不允许新增授权；现有授权仍可撤销。",
                        Modifier.padding(top = 8.dp), style = PhoneMediaType.secondary, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    if (cursor != null && canGrant) Text("请先加载全部成员，再添加用户。", Modifier.padding(top = 8.dp),
                        style = PhoneMediaType.secondary, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
    }
    val userId = draftUser.toLongOrNull()?.takeIf { it in 1..0xffff_ffffL && it != repository.scope.account.userId }
    if (dialog == "add" || dialog == "edit") FilewayAlertDialog(onDismissRequest = { if (!busy) dialog = "" },
        title = { Text(if (dialog == "add") "添加成员" else "调整成员角色") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(draftUser, { text -> if (text.length <= 10 && text.all(Char::isDigit)) draftUser = text },
                    label = { Text("用户 ID") }, supportingText = { Text("输入已有账号的数字 ID；不会列出服务器用户。") },
                    enabled = dialog == "add" && !busy && pendingId == null, singleLine = true,
                    isError = draftUser.isNotEmpty() && userId == null,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), shape = MaterialTheme.shapes.medium)
                listOf(MediaMemberRole.VIEWER to "查看者", MediaMemberRole.EDITOR to "编辑者").forEach { (role, label) ->
                    Row(Modifier.fillMaxWidth().selectable(draftRole == role, enabled = !busy && pendingId == null, role = Role.RadioButton) { draftRole = role }
                        .heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
                        RadioButton(draftRole == role, onClick = null); Text(label)
                    }
                }
                actionError?.let { Text(it, color = MaterialTheme.colorScheme.error, style = PhoneMediaType.secondary) }
                if (dialog == "add" && userId != null && members.any { it.userId == userId })
                    Text("该用户已是成员，请在列表中调整角色。", color = MaterialTheme.colorScheme.error, style = PhoneMediaType.secondary)
            }
        },
        confirmButton = {
            if (pendingId != null) TextButton(onClick = ::reconcile, enabled = !busy) { Text("核对结果") }
            else TextButton(onClick = { userId?.let { submit(it, draftRole, revoke = false) } },
                enabled = userId != null && canGrant && revision != null && !busy && !loading && loadError == null && journalChecked &&
                    (dialog != "add" || cursor == null && members.none { it.userId == userId })) { Text("保存") }
        }, dismissButton = { TextButton(onClick = { dialog = "" }, enabled = !busy) { Text("取消") } })
    if (dialog == "revoke") FilewayAlertDialog(onDismissRequest = { if (!busy) dialog = "" },
        title = { Text("撤销媒体库权限？") },
        text = { Column {
            Text("撤销用户 ID $draftUser 对此媒体库的授权，不删除媒体文件。")
            actionError?.let { Text(it, color = MaterialTheme.colorScheme.error, style = PhoneMediaType.secondary) }
        } }, confirmButton = {
            if (pendingId != null) TextButton(onClick = ::reconcile, enabled = !busy) { Text("核对结果") }
            else TextButton(onClick = { userId?.let { submit(it, null, revoke = true) } },
                enabled = userId != null && revision != null && !busy && !loading && loadError == null && journalChecked) { Text("撤销权限") }
        }, dismissButton = { TextButton(onClick = { dialog = "" }, enabled = !busy) { Text("取消") } })
}
