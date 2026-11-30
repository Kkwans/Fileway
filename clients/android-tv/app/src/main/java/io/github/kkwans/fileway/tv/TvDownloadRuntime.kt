package io.github.kkwans.fileway.tv

import android.content.Context
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.room.withTransaction
import io.github.kkwans.nasfilebrowser.core.NativeTransport
import io.github.kkwans.nasfilebrowser.data.*
import io.github.kkwans.nasfilebrowser.download.DownloadRecord
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import org.json.JSONObject
import java.io.File
import java.io.RandomAccessFile
import java.util.concurrent.ConcurrentHashMap

private class TvDownloadSource(
    val api: NasSession,
    val url: String,
    private val closeSession: suspend () -> Unit,
) {
    suspend fun close() {
        try { closeSession() }
        finally {
            try { NativeTransport.call(JSONObject().put("op", "revoke").put("url", url)) }
            finally {
                runCatching { api.token() }
                api.close()
            }
        }
    }
}

internal object TvDownloadStorage {
    internal fun segment(value: String): String {
        val cleaned = value.map { if (it == '/' || it == '\\' || it.code < 32) '_' else it }.joinToString("").trim()
        return cleaned.takeUnless { it == "." || it == ".." || it.all { character -> character == '_' } } ?: "影视下载"
    }

    fun file(context: Context, record: DownloadRecord): File {
        val root = File(context.getExternalFilesDir(android.os.Environment.DIRECTORY_DOWNLOADS), "Fileway")
        val directory = record.relativeDirectory.split('/').filter(String::isNotBlank).fold(root) { current, value -> File(current, segment(value)) }
        directory.mkdirs()
        return File(directory, segment(record.name))
    }
}

@androidx.annotation.OptIn(UnstableApi::class)
class TvDownloadRuntime private constructor(private val context: Context) {
    private val database = TvDatabase.get(context)
    private val dao = database.downloads()
    private val store = ProfileStore(database, CredentialVault(context))
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val running = ConcurrentHashMap<String, Job>()
    private val streams = Semaphore(2)
    private val mutableActive = MutableStateFlow(0)
    val active = mutableActive.asStateFlow()

    fun launch(id: String): Boolean = synchronized(running) {
        if (running[id]?.isCompleted == false) return@synchronized false
        val work = scope.launch(start = CoroutineStart.LAZY) {
            try { streams.withPermit { write(id) } }
            catch (cancelled: CancellationException) { throw cancelled }
            catch (_: Exception) { runCatching { dao.command(id, "failed", System.currentTimeMillis()) } }
            finally {
                val own = currentCoroutineContext()[Job]
                synchronized(running) { if (running[id] === own) running.remove(id) }
                mutableActive.value = running.size
            }
        }
        running[id] = work
        mutableActive.value = running.size
        work.start()
        true
    }

    fun pause(id: String) { running[id]?.cancel() }
    suspend fun awaitStopped(id: String) { running[id]?.join() }

    suspend fun resumeAll() {
        for (record in dao.observe().first()) {
            if (record.status in setOf("queued", "interrupted")) launch(record.id)
        }
    }

    private suspend fun write(id: String) {
        val record = database.withTransaction {
            if (dao.claim(id, System.currentTimeMillis()) != 1) return@withTransaction null
            dao.get(id)
        } ?: return
        var target = record
        var source: TvDownloadSource? = null
        var input: DefaultHttpDataSource? = null
        try {
            val file = if (record.localUri.isNotEmpty()) File(record.localUri) else TvDownloadStorage.file(context, record)
            if (record.localUri.isEmpty()) {
                if (dao.allocated(id, record.generation, file.absolutePath, System.currentTimeMillis()) != 1) throw CancellationException()
                target = target.copy(localUri = file.absolutePath)
            }
            if (file.isFile && file.length() == record.expectedSize) {
                dao.finish(id, record.generation, "completed", "", System.currentTimeMillis())
                return
            }
            source = openSource(record)
            RandomAccessFile(file, "rw").use { output ->
                val available = output.length()
                val start = minOf(record.downloaded, available)
                output.setLength(start)
                output.seek(start)
                check(dao.progress(id, record.generation, start, System.currentTimeMillis()) == 1)
                if (start < record.expectedSize) {
                    input = DefaultHttpDataSource.Factory().setConnectTimeoutMs(15_000).setReadTimeoutMs(30_000).createDataSource()
                    val length = input.open(DataSpec.Builder().setUri(source.url).setPosition(start).build())
                    if (length != C.LENGTH_UNSET.toLong()) check(start + length == record.expectedSize) { "文件长度已变化，不能追加" }
                    val buffer = ByteArray(128 * 1024)
                    var bytes = start
                    var checkpoint = 0L
                    while (bytes < record.expectedSize) {
                        currentCoroutineContext().ensureActive()
                        val count = input.read(buffer, 0, buffer.size)
                        if (count == C.RESULT_END_OF_INPUT) break
                        check(count > 0 && bytes <= record.expectedSize - count) { "接收的数据超过源文件长度" }
                        output.write(buffer, 0, count)
                        bytes += count
                        val now = System.currentTimeMillis()
                        if (now - checkpoint >= 1000) {
                            output.fd.sync()
                            check(dao.progress(id, record.generation, bytes, now) == 1)
                            source.api.token()
                            checkpoint = now
                        }
                    }
                    check(bytes == record.expectedSize) { "文件未完整接收，已保存的部分可以继续下载" }
                    output.fd.sync()
                    check(dao.progress(id, record.generation, bytes, System.currentTimeMillis()) == 1)
                }
            }
            source.api.token()
            dao.finish(id, record.generation, "completed", "", System.currentTimeMillis())
        } catch (cancelled: CancellationException) {
            withContext(NonCancellable) { dao.finish(id, record.generation, "interrupted", "任务已暂停，已保存的部分保留", System.currentTimeMillis()) }
            throw cancelled
        } catch (failure: Exception) {
            val cancelled = !currentCoroutineContext().isActive
            withContext(NonCancellable) { dao.finish(id, record.generation, if (cancelled) "interrupted" else "failed", failure.message ?: "下载失败，已保存的部分保留", System.currentTimeMillis()) }
        } finally {
            runCatching { input?.close() }
            withContext(NonCancellable) { runCatching { source?.close() } }
        }
    }

    private suspend fun openSource(record: DownloadRecord): TvDownloadSource {
        val profile = store.profile(record.profileId) ?: error("原服务器档案已移除，已下载文件仍保留")
        check(profile.sourceRevision == record.sourceRevision) { "下载来源已修改，不能追加旧文件，请创建新的下载" }
        val account = store.account(record.accountKey) ?: error("原账号已移除，已下载文件仍保留")
        check(store.token(profile, account) != null) { "原账号登录已失效，请重新登录后恢复下载" }
        val api = restoreSavedSession(store, profile, account, "/api/media-library/v1/libraries/${record.mediaLibraryId}").api
        try {
            api.persistTokens { renewed -> store.refreshToken(profile, account, renewed); Unit }
            check(api.permissions().download) { "原账号没有下载权限" }
            val resolution = api.request("POST",
                "/api/media-library/v1/libraries/${record.mediaLibraryId}/items/${record.mediaItemId}/download-resolutions",
                JSONObject().put("editionId", record.mediaEditionId).put("variantId", record.mediaVariantId).put("bindingId", record.mediaBindingId))
            check(resolution.getLong("size") == record.expectedSize &&
                resolution.getLong("fileRevision") == record.mediaFileRevision &&
                resolution.getLong("identityEpoch") == record.mediaIdentityEpoch &&
                resolution.optString("modified") == record.modified &&
                resolution.getString("identity") == record.progressIdentity) { "影视源文件已变化，已下载部分保留，请从影视中心重新下载" }
            val sessionId = resolution.getString("sessionId")
            val lease = try { api.assetLease(resolution.getString("endpoint")) }
            catch (failure: Exception) {
                runCatching { api.action("DELETE", "/api/media-library/v1/playback-sessions/$sessionId") }
                throw failure
            }
            return TvDownloadSource(api, lease.url) {
                try { api.action("DELETE", "/api/media-library/v1/playback-sessions/$sessionId") }
                finally { lease.release() }
            }
        } catch (failure: Throwable) {
            withContext(NonCancellable) { api.close() }
            throw failure
        }
    }

    companion object {
        @Volatile private var instance: TvDownloadRuntime? = null
        fun get(context: Context): TvDownloadRuntime = instance ?: synchronized(this) { instance ?: TvDownloadRuntime(context.applicationContext).also { instance = it } }
    }
}
