package io.github.kkwans.nasfilebrowser.player

import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.HttpDataSource
import java.io.IOException
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

/**
 * One validator for the foreground reader and prefetcher of a single raw file.
 * Check the returned header before Media3 can write a byte into an older span.
 * A server without validators still uses the session's resource identity.
 */
@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
internal class PlaybackSourceVersion {
    private data class Validator(val response: String, val request: String, val value: String)
    private val pinned = AtomicReference<Validator?>()
    private val changed = AtomicBoolean()
    val invalid: Boolean get() = changed.get()

    fun guard(factory: DataSource.Factory) = DataSource.Factory {
        val http = factory.createDataSource() as HttpDataSource
        object : HttpDataSource by http {
            override fun open(dataSpec: DataSpec): Long {
                if (invalid) throw IOException("Playback source changed")
                val expected = pinned.get()
                val request = if (expected == null) dataSpec else
                    dataSpec.withAdditionalHeaders(mapOf(expected.request to expected.value))
                val length = try {
                    http.open(request)
                } catch (failure: HttpDataSource.InvalidResponseCodeException) {
                    if (failure.responseCode == 412) changed.set(true)
                    throw failure
                }
                fun header(name: String) = http.responseHeaders.entries
                    .firstOrNull { it.key.equals(name, ignoreCase = true) }?.value?.firstOrNull()
                    ?.trim()?.takeIf { it.length in 1..256 && it.all { c -> c.code in 32..126 } }
                if (expected == null) {
                    val observed = header("X-Fileway-Source-Version")?.let {
                        Validator("X-Fileway-Source-Version", "X-Fileway-Source-Version", it)
                    } ?: header("ETag")?.takeIf { it.startsWith('"') && it.endsWith('"') }
                        ?.let { Validator("ETag", "If-Match", it) }
                        ?: header("Last-Modified")?.let { Validator("Last-Modified", "If-Range", it) }
                    if (observed != null) pinned.compareAndSet(null, observed)
                }
                val current = pinned.get()
                if (invalid || (current != null && header(current.response) != current.value)) {
                    changed.set(true)
                    throw IOException("Playback source changed")
                }
                return length
            }
        }
    }
}
