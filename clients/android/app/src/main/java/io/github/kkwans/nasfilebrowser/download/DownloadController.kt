package io.github.kkwans.nasfilebrowser.download

import android.content.Context
import androidx.room.withTransaction
import io.github.kkwans.nasfilebrowser.data.sanitizeUserErrorDetail
import io.github.kkwans.nasfilebrowser.data.sanitizeUserErrorMessage
import io.github.kkwans.nasfilebrowser.app.ResourceRef
import io.github.kkwans.nasfilebrowser.app.SessionContext
import io.github.kkwans.nasfilebrowser.data.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import java.util.UUID

data class DownloadsState(val items: List<DownloadRecord> = emptyList(), val tree: String = "", val busy: Boolean = false, val error: String? = null, val notice: String? = null,
    val speeds: Map<String, Long?> = emptyMap(), val folderRequest: Boolean = false, val preparing: Boolean = false, val scannedFiles: Int = 0, val folderPlan: FolderDownloadPlan? = null,
    val zipPlan: ZipExportPlan? = null)

private data class PreparedFolderDownloads(val binding: SessionContext, val current: () -> Boolean,
    val created: (ResourceRef) -> Unit, val tree: String, var plan: FolderDownloadPlan)

class DownloadController(private val context: Context, private val scope: CoroutineScope) {
    private val database = ClientDatabase.get(context); private val dao = database.downloads()
    val target = DownloadTarget(context)
    private val mutable = MutableStateFlow(DownloadsState(tree = target.selectedTree()))
    val state = mutable.asStateFlow()
    private var sampling: Job? = null
    private val visibleOwners = mutableSetOf<String>()
    private var actionJob: Job? = null
    private var prepared: PreparedFolderDownloads? = null
    private var zipBinding: SessionContext? = null
    private var zipCurrent: (() -> Boolean)? = null
    fun enqueueZip(binding: SessionContext, files: List<ResourceRef>, current: () -> Boolean) = perform {
        check(prepared == null && mutable.value.zipPlan == null) { "请先完成或取消当前下载计划" }
        check(current()) { "ZIP下载来源已切换" }
        check(binding.api.permissions().download) { "当前账号没有下载权限" }
        val plan = withContext(Dispatchers.Default) { zipExportPlan(files.toList()) }
        check(current()) { "ZIP下载来源已切换" }
        val row = binding.api.request("GET", "/api/resources${plan.parentWire}?metadata=1")
        check(row.getBoolean("isDir") && resourceWireBytes(row.optString("wirePath")).contentEquals(resourceWireBytes(plan.parentWire))) { "ZIP父目录已变化，请重新选择项目" }
        check(current()) { "ZIP下载来源已切换" }
        zipBinding = binding; zipCurrent = current
        mutable.value = mutable.value.copy(zipPlan = plan)
        "请确认ZIP文件名和下载目录；暂停后会从零重新打包"
    }
    fun cancelZipExport() {
        if (mutable.value.busy) return
        zipBinding = null; zipCurrent = null
        mutable.value = mutable.value.copy(zipPlan = null)
    }
    fun confirmZipExport(name: String) = perform {
        val plan = mutable.value.zipPlan ?: error("ZIP下载计划已关闭")
        val binding = zipBinding ?: error("ZIP来源已关闭"); val current = zipCurrent ?: error("ZIP来源已关闭")
        require(zipExportNameError(name) == null) { zipExportNameError(name).orEmpty() }
        check(current()) { "ZIP下载来源已切换，请取消后重新选择" }
        check(binding.api.permissions().download) { "当前账号没有下载权限" }
        check(withContext(Dispatchers.IO) { target.hasAccess(target.selectedTree()) }) { "下载目录授权已失效，请重新选择目录" }
        val now = System.currentTimeMillis()
        val record = database.withTransaction {
            check(current()) { "ZIP下载来源已切换" }
            val next = dao.lastJobId() + 1; check(next in 7300001..7900000) { "下载任务编号已用完，请整理历史记录" }
            DownloadRecord(UUID.randomUUID().toString(), next, binding.account.key, binding.profile.id, binding.profile.sourceRevision,
                plan.parentPath, plan.parentWire, name, ZIP_EXPORT_TYPE, -1, "", plan.identity(), binding.profile.name + " · " + binding.account.username,
                target.selectedTree(), createdAt = now, updatedAt = now).also { dao.insert(it) }
        }
        zipBinding = null; zipCurrent = null; mutable.value = mutable.value.copy(zipPlan = null)
        try { DownloadScheduler.start(context, record) } catch (failure: Exception) { dao.command(record.id, "failed", now); throw failure }
        "ZIP打包下载已加入任务；恢复时从零重新打包"
    }
    fun refresh() { scope.launch { val rows = dao.observe().first(); mutable.value = mutable.value.copy(items = rows) } }
    fun visible(active: Boolean, owner: String = "client") {
        if (active) visibleOwners.add(owner) else visibleOwners.remove(owner)
        val needed = visibleOwners.isNotEmpty()
        if (needed == (sampling?.isActive == true)) return
        sampling?.cancel(); sampling = null
        if (!needed) return
        sampling = scope.launch {
            val previous = mutableMapOf<String, DownloadTransfer>()
            while (isActive) {
                val samples = mutableMapOf<String, DownloadTransfer>()
                val rates = mutableMapOf<String, Long?>()
                for (item in mutable.value.items) {
                    val current = DownloadRuntime.get(context).transfers(item.id)
                    var rate = 0L; var known = current.isEmpty()
                    for (sample in current) {
                        samples[sample.key] = sample
                        val old = previous[sample.key]
                        if (old != null && sample.elapsedMillis > old.elapsedMillis) {
                            rate += ((sample.bytes - old.bytes).coerceAtLeast(0).toDouble() * 1000 / (sample.elapsedMillis - old.elapsedMillis)).toLong()
                            known = true
                        }
                    }
                    rates[item.id] = if (known) rate else null
                }
                previous.clear(); previous.putAll(samples)
                mutable.value = mutable.value.copy(speeds = rates)
                delay(1000)
            }
        }
    }
    init { scope.launch {
        // System Task Manager may kill without onStopJob. Reconcile durable
        // rows against our own live workers/jobs, leaving local files intact.
        val scheduler = context.getSystemService(android.app.job.JobScheduler::class.java)
        dao.observe().first().filter { it.active }.forEach { item ->
            if (!DownloadRuntime.get(context).isRunning(item.id) && scheduler.getPendingJob(item.jobId) == null)
                dao.command(item.id, "interrupted", System.currentTimeMillis())
        }
        dao.observe().collect { mutable.value = mutable.value.copy(items = it) }
    } }
    fun selectDirectory(uri: android.net.Uri?) = perform {
        check(prepared == null) { "请先完成或取消文件夹下载计划" }
        withContext(Dispatchers.IO) { target.selectTree(uri) }
        mutable.value = mutable.value.copy(tree = target.selectedTree())
        "下载目录已保存"
    }
    fun reauthorizeDirectory(id: String, uri: android.net.Uri) = perform {
        val record = dao.get(id) ?: error("下载记录不存在")
        check(record.treeUri.isNotEmpty()) { "默认下载目录无需重新授权" }
        withContext(Dispatchers.IO) { target.reauthorizeTree(record.treeUri, uri) }
        "原目录授权已恢复；文件和默认目录保持不变，可重新打开或继续下载"
    }
    fun enqueue(binding: SessionContext, file: ResourceRef, current: () -> Boolean) = enqueueAll(binding, listOf(file), current)
    fun enqueueAll(binding: SessionContext, files: List<ResourceRef>, current: () -> Boolean, onCreated: (ResourceRef) -> Unit = {}) = perform {
        check(prepared == null && mutable.value.zipPlan == null) { "请先完成或取消当前下载计划" }
        val snapshot = files.distinctBy { it.wirePath.ifEmpty { it.path } }
        require(snapshot.isNotEmpty() && snapshot.all { it.downloadId.isEmpty() }) { "请选择服务器上的文件或文件夹" }
        check(current()) { "下载来源已切换" }
        check(binding.api.permissions().download) { "当前账号没有下载权限" }
        if (snapshot.any { it.directory }) {
            mutable.value = mutable.value.copy(folderRequest = true, preparing = true, scannedFiles = 0)
            try {
                val plan = scanFolderDownloads(snapshot, current, { endpoint -> binding.api.request("GET", endpoint) }) { count ->
                    mutable.value = mutable.value.copy(scannedFiles = count)
                }
                check(current()) { "下载来源已切换" }
                check(plan.entries.isNotEmpty()) { "所选文件夹没有可下载的文件" }
                prepared = PreparedFolderDownloads(binding, current, onCreated, target.selectedTree(), plan)
                mutable.value = mutable.value.copy(folderPlan = plan)
            } finally { mutable.value = mutable.value.copy(preparing = false) }
            return@perform "已读取文件夹，请确认下载范围与保存位置"
        }
        var created = 0
        for (file in snapshot) {
            try {
                addDownload(binding, file, current) {
                    created++
                    if (current()) onCreated(file)
                    mutable.value = mutable.value.copy(notice = "已建立 $created / ${snapshot.size} 项下载任务")
                }
            } catch (failure: Exception) {
                if (failure is CancellationException) throw failure
                throw IllegalStateException("已建立 $created / ${snapshot.size} 项任务；${file.name}：${sanitizeUserErrorMessage(failure, "添加失败")}。已有任务可在下载页查看或继续。", failure)
            }
        }
        "已添加 $created 项下载，可在本机下载中查看"
    }
    fun confirmFolderDownloads() {
        val pending = prepared ?: return
        perform {
            check(pending.current()) { "下载来源已切换，请重新选择" }
            check(pending.binding.api.permissions().download) { "当前账号没有下载权限" }
            check(withContext(Dispatchers.IO) { target.hasAccess(pending.tree) }) { "下载目录授权已失效，请取消后重新选择" }
            val roots = pending.plan.roots
            var created = 0
            val count = pending.plan.entries.size
            for (entry in pending.plan.entries.toList()) {
                try {
                    addDownload(pending.binding, entry.file, pending.current, entry.relativeDirectory, pending.tree, verifySnapshot = true) {
                        created++
                        pending.plan = pending.plan.copy(entries = pending.plan.entries.filterNot { it === entry })
                        if (prepared === pending && pending.current()) mutable.value = mutable.value.copy(folderPlan = pending.plan, notice = "已建立 $created / $count 项下载任务")
                        val root = roots.firstOrNull { file -> resourceWireBytes(file.wirePath.ifEmpty { SearchResult.encodePath(file.path) })
                            .let { java.util.Base64.getEncoder().encodeToString(it) } == entry.rootKey }
                        if (root != null && pending.plan.entries.none { it.rootKey == entry.rootKey } && prepared === pending && pending.current()) pending.created(root)
                    }
                } catch (failure: Exception) {
                    if (failure is CancellationException) throw failure
                    throw IllegalStateException("已建立 $created / $count 项任务；${entry.file.name}：${sanitizeUserErrorMessage(failure, "添加失败")}。重试只添加剩余项目，已有任务保留。", failure)
                }
            }
            currentCoroutineContext().ensureActive()
            check(prepared === pending && pending.current()) { "下载来源已切换，已建立的任务保留" }
            prepared = null
            mutable.value = mutable.value.copy(folderRequest = false, folderPlan = null)
            "已添加 $created 项下载，保留文件夹层级，可从本机下载查看"
        }
    }
    fun cancelFolderDownloads(quiet: Boolean = false) {
        if (!mutable.value.folderRequest) return
        actionJob?.cancel(); actionJob = null; prepared = null
        mutable.value = mutable.value.copy(busy = false, folderRequest = false, preparing = false, folderPlan = null, scannedFiles = 0, error = null,
            notice = if (quiet) null else "下载计划已取消，已经建立的任务保留")
    }
    private suspend fun addDownload(binding: SessionContext, file: ResourceRef, current: () -> Boolean,
        relativeDirectory: String = "", tree: String = target.selectedTree(), verifySnapshot: Boolean = false, created: () -> Unit) {
        check(current()) { "下载来源已切换" }
        val wire = file.wirePath.ifEmpty { SearchResult.encodePath(file.path) }
        val info = binding.api.request("GET", "/api/resources$wire?metadata=1")
        check(current() && !info.getBoolean("isDir")) { "下载来源已切换或文件已变化" }
        val size = info.getLong("size"); val modified = info.optString("modified")
        check(size >= 0) { "源文件长度无法确认" }
        if (verifySnapshot) check(size == file.size && modified == file.modified && resourceWireBytes(info.optString("wirePath").ifEmpty { SearchResult.encodePath(info.getString("path")) })
            .contentEquals(resourceWireBytes(wire))) { "源文件已变化，请重新读取下载范围" }
        val now = System.currentTimeMillis()
        val record = database.withTransaction {
            check(current()) { "下载来源已切换" }
            val next = dao.lastJobId() + 1
            check(next in 7300001..7900000) { "下载任务编号已用完，请整理历史记录" }
            DownloadRecord(UUID.randomUUID().toString(), next, binding.account.key, binding.profile.id, binding.profile.sourceRevision,
                file.path, wire, file.name, file.type, size, modified, "$size/$modified", binding.profile.name + " · " + binding.account.username,
                tree, createdAt = now, updatedAt = now, relativeDirectory = relativeDirectory,
                progressIdentity = DownloadPlaybackProgress.sourceIdentity(size, modified)).also { dao.insert(it) }
        }
        try { DownloadScheduler.start(context, record) }
        catch (failure: Exception) { dao.command(record.id, "failed", now); throw failure }
        finally { created() }
    }
    fun enqueueMedia(binding: SessionContext, requests: List<MediaDownloadRequest>, current: () -> Boolean = { true }) = perform {
        check(requests.isNotEmpty()) { "请选择要下载的影视内容" }
        check(binding.api.permissions().download) { "当前账号没有下载权限" }
        val posters = mutableMapOf<String, String?>()
        var created = 0
        var existing = 0
        for (request in requests.distinctBy { "${it.libraryId}/${it.itemId}/${it.editionId}/${it.variantId}/${it.bindingId}" }) {
            currentCoroutineContext().ensureActive()
            check(current()) { "下载来源已切换，已建立的任务保留" }
            if (dao.mediaVariant(binding.account.key, request.libraryId, request.editionId, request.variantId,
                    request.bindingId, request.fileRevision, request.identityEpoch) != null) {
                existing++
                continue
            }
            try {
                val resolution = binding.api.request("POST",
                    "/api/media-library/v1/libraries/${request.libraryId}/items/${request.itemId}/download-resolutions",
                    org.json.JSONObject().put("editionId", request.editionId).put("variantId", request.variantId).put("bindingId", request.bindingId))
                val sessionId = resolution.getString("sessionId")
                val size: Long
                val modified: String
                val identity: String
                val name: String
                val contentType: String
                try {
                    size = resolution.getLong("size")
                    modified = resolution.getString("modified")
                    identity = resolution.getString("identity")
                    name = resolution.getString("displayName")
                    contentType = resolution.getString("contentType")
                    check(size > 0 && name.isNotBlank() && identity.isNotBlank()) { "影视源文件信息无效" }
                    check(resolution.getLong("fileRevision") == request.fileRevision &&
                        resolution.getLong("identityEpoch") == request.identityEpoch) { "影视源文件已变化，请刷新后重试" }
                } finally {
                    binding.api.action("DELETE", "/api/media-library/v1/playback-sessions/$sessionId")
                }
                val available = withContext(Dispatchers.IO) { target.availableBytes() }
                check(available == null || size <= available) { "本机剩余空间不足以下载此文件，请释放空间或减少下载范围" }
                val posterKey = "${binding.account.key}/${request.libraryId}/${request.workId}"
                val poster = posters.getOrPut(posterKey) {
                    request.posterEndpoint?.let { MediaDownloadPoster.cache(context, binding, it, posterKey) }
                }
                val now = System.currentTimeMillis()
                val record = DownloadRecord(UUID.randomUUID().toString(), 0, binding.account.key, binding.profile.id,
                    binding.profile.sourceRevision, "", "", name, contentType.substringBefore('/').ifBlank { "video" },
                    size, modified, "$size/$modified", binding.profile.name + " · " + binding.account.username,
                    target.selectedTree(), createdAt = now, updatedAt = now,
                    relativeDirectory = if (request.episodeNumber != null) "${request.workTitle.ifBlank { "影视下载" }}/Season ${request.seasonNumber ?: 1}" else "",
                    progressIdentity = identity,
                    mediaLibraryId = request.libraryId, mediaItemId = request.itemId, mediaEditionId = request.editionId,
                    mediaVariantId = request.variantId, mediaBindingId = request.bindingId,
                    mediaFileRevision = request.fileRevision, mediaIdentityEpoch = request.identityEpoch,
                    mediaWorkId = request.workId, mediaWorkTitle = request.workTitle,
                    mediaSeasonId = request.seasonId.orEmpty(), mediaEpisodeNumber = request.episodeNumber ?: 0,
                    mediaPosterPath = poster.orEmpty())
                val saved = database.withTransaction {
                    check(current()) { "下载来源已切换" }
                    val next = dao.lastJobId() + 1
                    check(next in 7300001..7900000) { "下载任务编号已用完，请整理历史记录" }
                    record.copy(jobId = next).also { dao.insert(it) }
                }
                try { DownloadScheduler.start(context, saved) }
                catch (failure: Exception) { dao.command(saved.id, "failed", System.currentTimeMillis()); throw failure }
                created++
                mutable.value = mutable.value.copy(notice = "已建立 $created 项影视下载${if (existing > 0) "，跳过 $existing 项已有任务" else ""}")
            } catch (failure: Exception) {
                if (failure is CancellationException) throw failure
                throw IllegalStateException("已建立 $created / ${requests.size} 项影视下载；${request.workTitle}：${sanitizeUserErrorMessage(failure, "添加失败")}。已有任务可在下载页查看或继续。", failure)
            }
        }
        if (created == 0) "所选影视已有下载任务，可在下载页查看"
        else "已添加 $created 项影视下载${if (existing > 0) "，跳过 $existing 项已有任务" else ""}"
    }
    fun resume(record: DownloadRecord) = perform { resumeOne(record) }
    private suspend fun resumeOne(record: DownloadRecord): String? {
        val current = dao.get(record.id) ?: error("下载记录不存在")
        check(!current.complete && !current.active) { "下载已经开始或完成" }
        check(withContext(Dispatchers.IO) { target.hasAccess(current.treeUri) }) { "原下载目录授权已失效，请先在更多菜单中重新授权目录" }
        awaitTransferStop { DownloadRuntime.get(context).awaitStopped(record.id) }
        check(dao.command(record.id, "queued", System.currentTimeMillis()) == 1)
        try { DownloadScheduler.start(context, dao.get(record.id) ?: error("下载记录不存在")) }
        catch (failure: Exception) { dao.command(record.id, "failed", System.currentTimeMillis()); throw failure }
        return if (current.zipExport) "ZIP 恢复时会从头打包并替换未完成的输出" else null
    }
    fun pause(record: DownloadRecord) = perform {
        DownloadScheduler.pause(context, record.id)
        if (record.zipExport) "ZIP 恢复时会从头打包并替换未完成的输出" else null
    }
    fun remove(record: DownloadRecord, file: Boolean) = perform { removeOne(record, file) }
    private suspend fun removeOne(record: DownloadRecord, file: Boolean): String {
        var current = dao.get(record.id) ?: error("下载记录不存在")
        if (current.active) {
            check(file) { "运行中的任务请使用删除文件与记录" }
            DownloadScheduler.pause(context, current.id)
        }
        awaitTransferStop { DownloadRuntime.get(context).awaitStopped(record.id) }
        current = dao.get(record.id) ?: error("下载记录不存在")
        check(!current.active) { "下载仍在运行，请稍后重试" }
        check(file || current.complete) { "未完成文件请使用删除文件与记录，避免留下无法恢复的片段" }
        if (file && current.localUri.isNotEmpty()) check(target.delete(current)) { "无法删除本机文件，请检查目录授权" }
        check(dao.removeRecord(record.id) == 1)
        withContext(Dispatchers.IO) { DownloadIndex.get(context).remove(record) }
        return if (file) "文件与记录已删除" else "记录已移除，本机文件保留"
    }
    fun batch(records: List<DownloadRecord>, command: String) = perform {
        require(command in setOf("pause", "resume", "remove", "delete"))
        val snapshot = records.distinctBy { it.id }
        var succeeded = 0
        val failures = mutableListOf<String>()
        for (record in snapshot) try {
            currentCoroutineContext().ensureActive()
            when (command) {
                "pause" -> DownloadScheduler.pause(context, record.id)
                "resume" -> resumeOne(record)
                "delete" -> removeOne(record, true)
                else -> removeOne(record, false)
            }
            succeeded++
        } catch (error: Exception) {
            if (error is CancellationException) throw error
            failures.add(sanitizeUserErrorDetail(error)?.let { "${record.name}：$it" } ?: "${record.name}：操作失败")
        }
        val summary = "已处理 $succeeded / ${snapshot.size} 项"
        check(failures.isEmpty()) { "$summary；${failures.take(3).joinToString("；")}。请核对列表后再处理。" }
        summary
    }
    private fun perform(action: suspend () -> String?) {
        if (mutable.value.busy) return
        mutable.value = mutable.value.copy(busy = true, error = null, notice = null)
        actionJob = scope.launch {
            try { val message = action(); mutable.value = mutable.value.copy(busy = false, notice = message) }
            catch (failure: Exception) { if (failure is CancellationException) throw failure; mutable.value = mutable.value.copy(busy = false, error = sanitizeUserErrorMessage(failure, "下载操作失败，请重试")) }
        }
    }
    fun reportError(message: String) { mutable.value = mutable.value.copy(error = message, notice = null) }
    fun reportNotice(message: String) { mutable.value = mutable.value.copy(notice = message, error = null) }
}
