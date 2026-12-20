package io.github.kkwans.nasfilebrowser.player

import androidx.media3.common.C
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.HttpDataSource
import java.io.EOFException
import java.io.IOException

/**
 * The read-only Media3 cache can bypass a hole using an open-ended upstream.
 * Keep each such HTTP request bounded so switching to the next cached span
 * cannot leave an entire movie queued in the transport. The extractor still
 * sees one continuous source with its actual length.
 */
@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
internal class PlaybackRangeSource(
    private val upstream: DataSource.Factory,
    private val maxBytes: Long,
    private val committed: ((DataSpec) -> Committed?)? = null,
    private val untilNextSpan: (Long) -> Long,
) : DataSource.Factory {
    class Committed(val source: DataSource, val count: Long, val size: Long)
    @Volatile private var canRange = true

    override fun createDataSource(): DataSource {
        val http = upstream.createDataSource() as HttpDataSource
        return object : DataSource by http {
            private var original: DataSpec? = null
            private var total = 0L
            private var consumed = 0L
            private var available = 0L
            private var local: DataSource? = null

            override fun open(dataSpec: DataSpec): Long {
                original = null
                consumed = 0L
                if (!canRange || dataSpec.httpMethod != DataSpec.HTTP_METHOD_GET) return http.open(dataSpec)
                val short = dataSpec.length in 1..maxBytes
                if (short && committed == null) return http.open(dataSpec)
                val length = if (short) dataSpec.length else maxBytes
                if (openCommitted(dataSpec, length)) {
                    original = dataSpec
                    return total
                }
                val count = minOf(length, untilNextSpan(dataSpec.position))
                if (short && count == length) return http.open(dataSpec)
                if (!openRange(dataSpec, count)) {
                    // No reliable Content-Range. Restore ordinary HTTP behavior
                    // instead of mistaking the first bounded request for EOF.
                    http.close()
                    canRange = false
                    return http.open(dataSpec)
                }
                original = dataSpec
                return total
            }

            // CacheDataSource periodically checks for a span while bypassing a
            // hole. A bounded HTTP connection can end between two such checks.
            private fun openCommitted(spec: DataSpec, length: Long): Boolean {
                val hit = committed?.invoke(spec.subrange(consumed, length)) ?: return false
                local = hit.source
                val requested = if (spec.length == C.LENGTH_UNSET.toLong()) Long.MAX_VALUE else spec.length
                val actual = minOf(requested, hit.size - spec.position)
                if (consumed > 0 && total != actual) throw IOException("Video length changed")
                total = actual
                available = hit.count
                return true
            }

            private fun openRange(spec: DataSpec, count: Long): Boolean {
                val part = spec.subrange(consumed, count)
                http.open(part)
                val header = http.responseHeaders.entries.firstOrNull {
                    it.key.equals("Content-Range", ignoreCase = true)
                }?.value?.firstOrNull() ?: return false
                val range = CONTENT_RANGE.matchEntire(header.trim()) ?: return false
                val from = range.groupValues[1].toLongOrNull() ?: return false
                val to = range.groupValues[2].toLongOrNull() ?: return false
                val size = range.groupValues[3].toLongOrNull() ?: return false
                if (http.responseCode != 206 || from != part.position || to < from ||
                    to >= size || to - from >= count) throw IOException("Invalid video range")
                val requested = if (spec.length == C.LENGTH_UNSET.toLong()) Long.MAX_VALUE else spec.length
                val actual = minOf(requested, size - spec.position)
                if (consumed > 0 && total != actual) throw IOException("Video length changed")
                total = actual
                available = to - from + 1
                return true
            }

            override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
                val spec = original ?: return http.read(buffer, offset, length)
                if (length == 0) return 0
                if (consumed >= total) return C.RESULT_END_OF_INPUT
                if (available == 0L) {
                    closePart()
                    val next = minOf(maxBytes, total - consumed)
                    if (!openCommitted(spec, next) && !openRange(spec, minOf(next, untilNextSpan(spec.position + consumed)))) {
                        throw IOException("Video range no longer available")
                    }
                }
                val count = (local ?: http).read(buffer, offset, minOf(length.toLong(), available).toInt())
                if (count == C.RESULT_END_OF_INPUT) throw EOFException("Incomplete video range")
                consumed += count
                available -= count
                return count
            }

            override fun getUri() = local?.uri ?: http.uri
            override fun getResponseHeaders() = local?.responseHeaders ?: http.responseHeaders

            private fun closePart() {
                val source = local ?: http
                local = null
                source.close()
            }

            override fun close() {
                original = null
                closePart()
            }
        }
    }

    private companion object {
        val CONTENT_RANGE = Regex("""bytes (\d+)-(\d+)/(\d+)""", RegexOption.IGNORE_CASE)
    }
}
