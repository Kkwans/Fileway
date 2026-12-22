package io.github.kkwans.fileway.tv

import android.content.Context
import android.content.Intent
import androidx.room.withTransaction
import io.github.kkwans.nasfilebrowser.app.SessionContext
import io.github.kkwans.nasfilebrowser.download.DownloadRecord
import io.github.kkwans.nasfilebrowser.download.MediaDownloadPoster
import io.github.kkwans.nasfilebrowser.download.MediaDownloadRequest
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import org.json.JSONObject
import java.io.File
import java.util.UUID

data class TvDownloadPrompt(
    val id: Long,
    val title: String,
    val message: String,
    val error: Boolean = false,
)

data class TvDownloadsState(
    val items: List<DownloadRecord> = emptyList(),
    val busy: Boolean = false,
    val error: String? = null,
    val notice: String? = null,
    val prompt: TvDownloadPrompt? = null,
)

class TvDownloadController(private val context: Context, private val scope: CoroutineScope) {
    private val database = TvDatabase.get(context)
    private val dao = database.downloads()
    private val runtime = TvDownloadRuntime.get(context)
    private val mutable = MutableStateFlow(TvDownloadsState())
    val state = mutable.asStateFlow()
    private var actionJob: Job? = null
    private var promptSequence = 0L

    fun dismissPrompt() {
        mutable.update { it.copy(prompt = null) }
    }

    init {
        scope.launch {
            dao.observe().collect { items -> mutable.update { it.copy(items = items) } }
        }
        scope.launch {
            runtime.resumeAll()
            if (runtime.active.value > 0) context.startForegroundService(Intent(context, TvDownloadService::class.java))
        }
    }

    fun enqueueMedia(binding: SessionContext, requests: List<MediaDownloadRequest>, current: () -> Boolean = { true }) {
        if (mutable.value.busy) return
        mutable.update { it.copy(busy = true, error = null, notice = null) }
        actionJob = scope.launch {
            var created = 0
            var existing = 0
            try {
                check(requests.isNotEmpty()) { "请选择要下载的影视内容" }
                check(binding.api.permissions().download) { "当前账号没有下载权限" }
                val posters = mutableMapOf<String, String?>()
                for (request in requests.distinctBy { "${it.libraryId}/${it.itemId}/${it.editionId}/${it.variantId}/${it.bindingId}" }) {
                    currentCoroutineContext().ensureActive()
                    check(current()) { "下载来源已切换，已建立的任务保留" }
                    if (dao.mediaVariant(binding.account.key, request.libraryId, request.editionId, request.variantId,
                            request.bindingId, request.fileRevision, request.identityEpoch) != null) {
                        existing++
                        continue
                    }
                    val resolution = binding.api.request("POST",
                        "/api/media-library/v1/libraries/${request.libraryId}/items/${request.itemId}/download-resolutions",
                        JSONObject().put("editionId", request.editionId).put("variantId", request.variantId).put("bindingId", request.bindingId))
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
                    val posterKey = "${binding.account.key}/${request.libraryId}/${request.workId}"
                    val poster = posters.getOrPut(posterKey) {
                        request.posterEndpoint?.let { MediaDownloadPoster.cache(context, binding, it, posterKey) }
                    }
                    val now = System.currentTimeMillis()
                    val record = DownloadRecord(UUID.randomUUID().toString(), 0, binding.account.key, binding.profile.id,
                        binding.profile.sourceRevision, "", "", name, contentType.substringBefore('/').ifBlank { "video" },
                        size, modified, "$size/$modified", binding.profile.name + " · " + binding.account.username,
                        "", createdAt = now, updatedAt = now,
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
                    runtime.launch(saved.id)
                    created++
                    mutable.update { it.copy(notice = "已建立 $created 项影视下载${if (existing > 0) "，跳过 $existing 项已有任务" else ""}") }
                }
                if (created > 0) context.startForegroundService(Intent(context, TvDownloadService::class.java))
                check(created > 0 || existing > 0) { "所选影视已有下载任务" }
                val workName = requests.firstOrNull()?.workTitle?.takeIf { it.isNotBlank() }?.let { "《$it》" } ?: "所选影视"
                val message = if (created == 0) "${workName}已在下载队列中或已完成离线下载。"
                else "${workName}（共 $created 项）已开始后台下载，完成后将自动优先本地播放。${if (existing > 0) "（已跳过 $existing 项重复任务）" else ""}"
                val promptTitle = if (created == 0) "下载任务已存在" else "已加入下载队列"
                val promptId = ++promptSequence
                mutable.update { it.copy(notice = message, prompt = TvDownloadPrompt(promptId, promptTitle, message, error = false)) }
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (failure: Exception) {
                val summary = if (created > 0) "已建立 $created / ${requests.size} 项影视下载；" else ""
                val message = summary + (failure.message ?: "下载操作失败，请重试")
                val promptId = ++promptSequence
                mutable.update { it.copy(error = message, prompt = TvDownloadPrompt(promptId, "无法加入下载", message, error = true)) }
            }
            finally { mutable.update { it.copy(busy = false) } }
        }
    }

    fun pause(record: DownloadRecord) = action { runtime.pause(record.id); "下载已暂停" }
    fun resume(record: DownloadRecord) = action {
        check(!record.complete && !record.active) { "下载已完成或正在进行" }
        check(dao.command(record.id, "queued", System.currentTimeMillis()) == 1)
        runtime.launch(record.id)
        context.startForegroundService(Intent(context, TvDownloadService::class.java))
        "正在继续下载"
    }
    fun remove(record: DownloadRecord, deleteFile: Boolean) = action {
        if (record.active) { check(deleteFile); runtime.pause(record.id) }
        runtime.awaitStopped(record.id)
        if (deleteFile && record.localUri.isNotEmpty()) {
            val file = File(record.localUri)
            check(!file.exists() || file.delete()) { "无法删除本机文件，请检查存储权限" }
        }
        check(dao.removeRecord(record.id) == 1)
        if (deleteFile) "文件与记录已删除" else "记录已移除，本机文件保留"
    }

    private fun action(block: suspend () -> String) {
        if (mutable.value.busy) return
        mutable.update { it.copy(busy = true, error = null, notice = null) }
        actionJob = scope.launch {
            try { mutable.update { it.copy(notice = block()) } }
            catch (cancelled: CancellationException) { throw cancelled }
            catch (failure: Exception) { mutable.update { it.copy(error = failure.message ?: "下载操作失败，请重试") } }
            finally { mutable.update { it.copy(busy = false) } }
        }
    }
}
