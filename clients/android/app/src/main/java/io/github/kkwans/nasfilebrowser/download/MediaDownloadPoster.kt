package io.github.kkwans.nasfilebrowser.download

import android.content.Context
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.DefaultHttpDataSource
import io.github.kkwans.nasfilebrowser.app.SessionContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.security.MessageDigest

@androidx.annotation.OptIn(UnstableApi::class)
internal object MediaDownloadPoster {
    private const val maxBytes = 4L * 1024 * 1024

    suspend fun cache(context: Context, session: SessionContext, endpoint: String, key: String): String? = withContext(Dispatchers.IO) {
        val directory = File(context.cacheDir, "media-posters").apply { mkdirs() }
        val name = MessageDigest.getInstance("SHA-256").digest(key.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }
        val target = File(directory, "$name.img")
        if (target.isFile && target.length() in 1..maxBytes) return@withContext target.absolutePath
        var lease: io.github.kkwans.nasfilebrowser.data.PreviewLease? = null
        var input: DefaultHttpDataSource? = null
        val temporary = File(directory, "$name.tmp")
        try {
            lease = session.api.assetLease(endpoint)
            input = DefaultHttpDataSource.Factory().setConnectTimeoutMs(10_000).setReadTimeoutMs(15_000).createDataSource()
            val length = input.open(DataSpec.Builder().setUri(lease.url).build())
            if (length != C.LENGTH_UNSET.toLong() && length > maxBytes) return@withContext null
            var total = 0L
            temporary.outputStream().use { output ->
                val buffer = ByteArray(32 * 1024)
                while (true) {
                    val count = input.read(buffer, 0, buffer.size)
                    if (count == C.RESULT_END_OF_INPUT) break
                    if (count <= 0 || total + count > maxBytes) return@withContext null
                    output.write(buffer, 0, count); total += count
                }
            }
            if (total <= 0 || !temporary.renameTo(target)) return@withContext null
            target.absolutePath
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            null
        } finally {
            runCatching { input?.close() }
            runCatching { lease?.release() }
            temporary.delete()
        }
    }
}
