package io.github.kkwans.nasfilebrowser.player

import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.HttpDataSource
import androidx.media3.datasource.cache.Cache
import java.util.concurrent.atomic.AtomicInteger

/** One pool per authorized raw Reading. HTTP never waits for disk or the writer. */
@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
internal class PlaybackForegroundStore(
    private val key: String,
    private val url: String,
    private val size: Long,
    private val epoch: () -> Long,
    private val active: () -> Boolean,
) {
    private class Block {
        val state = AtomicInteger(FREE)
        val bytes by lazy(LazyThreadSafetyMode.NONE) { ByteArray(256 * 1024) }
        var at = 0L
        var count = 0
        var generation = 0L
    }

    private val blocks = Array(8) { Block() }
    @Volatile private var turn = ForegroundTurn()

    fun yieldNetwork(openSequential: Boolean = false) = turn.busy(System.nanoTime(), openSequential)

    fun resetTurn() {
        turn = ForegroundTurn()
    }

    private inline fun <T> networkCall(call: () -> T): T {
        val current = turn
        current.begin()
        return try { call() } finally { current.end(System.nanoTime()) }
    }

    // A transfer can end between draining and reserving the next network
    // request. Its queued tail still owns that interval.
    fun overlaps(start: Long, length: Long) = blocks.any {
        it.state.get() == READY && it.generation == epoch() && it.at < start + length && it.at + it.count > start
    }

    internal inner class Capture(private val generation: Long, private var at: Long, private val end: Long) {
        private var partial: Block? = null

        fun append(data: ByteArray, offset: Int, length: Int) {
            if (length <= 0) return
            if (length > end - at || !active() || generation != epoch()) {
                partial?.state?.set(FREE)
                partial = null
                at = end
                return
            }
            var copied = 0
            while (copied < length) {
                val block = partial ?: blocks.firstOrNull { it.state.compareAndSet(FREE, FILLING) }?.also {
                    it.at = at
                    it.generation = generation
                    it.count = 0
                    partial = it
                } ?: run {
                    at += length - copied
                    return
                }
                val n = minOf(length - copied, block.bytes.size - block.count)
                data.copyInto(block.bytes, block.count, offset + copied, offset + copied + n)
                block.count += n
                copied += n
                at += n
                if (block.count == block.bytes.size || at == end) finish()
            }
        }

        fun finish() {
            val block = partial ?: return
            partial = null
            block.state.set(if (generation == epoch() && active()) READY else FREE)
        }
    }

    /** Downstream of version validation, upstream of range splitting and cache hits. */
    fun wrap(upstream: DataSource.Factory) = DataSource.Factory {
        val http = upstream.createDataSource() as HttpDataSource
        object : HttpDataSource by http {
            private var capture: Capture? = null

            override fun open(dataSpec: DataSpec): Long {
                val generation = epoch()
                val length = networkCall { http.open(dataSpec) }
                if (generation == epoch() && active() && dataSpec.key == key &&
                    dataSpec.httpMethod == DataSpec.HTTP_METHOD_GET && dataSpec.uriPositionOffset == 0L &&
                    dataSpec.uri.toString() == url && http.uri?.toString() == url) {
                    val end = verifiedEnd(http.responseCode, http.responseHeaders, dataSpec.position, length)
                    if (end != null) capture = Capture(generation, dataSpec.position, end)
                }
                return length
            }

            override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
                val n = networkCall { http.read(buffer, offset, length) }
                if (n > 0) capture?.append(buffer, offset, n)
                else if (n < 0) capture?.finish()
                return n
            }

            override fun close() {
                capture?.finish()
                capture = null
                http.close()
            }
        }
    }

    internal fun verifiedEnd(code: Int, headers: Map<String, List<String>>, at: Long, length: Long): Long? {
        if (at < 0 || at >= size || length <= 0 || length > size - at) return null
        fun header(name: String) = headers.entries.firstOrNull { name.equals(it.key, true) }?.value?.singleOrNull()?.trim()
        val type = header("Content-Type")?.substringBefore(';')?.trim()?.lowercase() ?: return null
        if (!type.startsWith("video/") && type != "application/octet-stream" && type != "application/mp4") return null
        if (header("Content-Encoding")?.equals("identity", true) == false) return null
        if (code == 200) return size.takeIf { at == 0L && length == size &&
            header("Content-Length")?.toLongOrNull() == size && header("Content-Range") == null }
        if (code != 206) return null
        val parts = RANGE.matchEntire(header("Content-Range") ?: return null)?.groupValues ?: return null
        return (at + length).takeIf { parts[1].toLongOrNull() == at && parts[2].toLongOrNull() == it - 1 &&
            parts[3].toLongOrNull() == size }
    }

    /** Bounded pass, even if the producer continuously fills released slots. */
    fun drain(cache: Cache, evictor: PlaybackCacheEvictor) {
        for (block in blocks) {
            if (!block.state.compareAndSet(READY, WRITING)) continue
            try {
                writeMissing(block, cache, evictor)
            } finally {
                block.state.set(FREE)
            }
        }
    }

    private fun writeMissing(block: Block, cache: Cache, evictor: PlaybackCacheEvictor) {
        var at = block.at
        val end = at + block.count
        while (at < end && active() && block.generation == epoch()) {
            val run = cache.getCachedLength(key, at, end - at)
            if (run > 0) {
                at += run
                continue
            }
            if (run == 0L) return
            val hole = cache.startReadWriteNonBlocking(key, at, -run) ?: return
            if (hole.isCached) continue
            try {
                val count = evictor.beginWrite(cache, key, at, minOf(-run, hole.length), allowEviction = false) {
                    active() && block.generation == epoch()
                }
                if (count == 0L) return
                try {
                    val file = cache.startFile(key, at, count)
                    var committed = false
                    try {
                        file.outputStream().use { it.write(block.bytes, (at - block.at).toInt(), count.toInt()) }
                        if (!active() || block.generation != epoch()) return
                        cache.commitFile(file, count)
                        committed = true
                    } finally {
                        if (!committed) file.delete()
                    }
                } finally {
                    evictor.endWrite(cache)
                }
                at += count
            } finally {
                cache.releaseHoleSpan(hole)
            }
        }
    }

    private companion object {
        const val FREE = 0
        const val FILLING = 1
        const val READY = 2
        const val WRITING = 3
        val RANGE = Regex("""bytes (\d+)-(\d+)/(\d+)""", RegexOption.IGNORE_CASE)
    }
}
