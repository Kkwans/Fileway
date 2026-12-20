package io.github.kkwans.nasfilebrowser.player

import androidx.media3.datasource.cache.Cache
import androidx.media3.datasource.cache.CacheSpan
import java.lang.reflect.Proxy
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
class PlaybackForegroundStoreTest {
    @get:Rule val folder = TemporaryFolder()
    private val key = "active:file"
    private var epoch = 0L
    private var active = true
    private var invalidateDuringWrite = false
    private val size = 915496L
    private val store = PlaybackForegroundStore(key, "video", size, { epoch }, { active })
    private val spans = sortedMapOf<Long, ByteArray>()
    private val evictor = PlaybackCacheEvictor(4L * 1024 * 1024, trimForNextWriteOnly = true)
    private var holes = 0
    private var starts = 0
    private val cache = Proxy.newProxyInstance(Cache::class.java.classLoader, arrayOf(Cache::class.java)) { proxy, method, args ->
        when (method.name) {
            "getCachedLength" -> {
                val at = args[1] as Long
                val n = args[2] as Long
                val span = spans.entries.firstOrNull { it.key + it.value.size > at }
                when {
                    span == null -> -n
                    span.key > at -> -minOf(n, span.key - at)
                    else -> minOf(n, span.key + span.value.size - at)
                }
            }
            "startReadWriteNonBlocking" -> {
                holes++
                CacheSpan(key, args[1] as Long, args[2] as Long)
            }
            "startFile" -> {
                starts++
                evictor.onStartFile(proxy as Cache, key, args[1] as Long, args[2] as Long)
                if (invalidateDuringWrite) epoch++
                folder.newFile(args[1].toString())
            }
            "commitFile" -> {
                val file = args[0] as java.io.File
                spans[file.name.toLong()] = file.readBytes()
                evictor.onSpanAdded(proxy as Cache, CacheSpan(key, file.name.toLong(), args[1] as Long))
            }
            "releaseHoleSpan" -> holes--
            else -> error(method.name)
        }
    } as Cache

    init { evictor.activate(cache, "active:") }

    @Test fun firstHandoffGraceNeedsEvidenceAndDoesNotRepeatOnPausedConnection() {
        val turn = ForegroundTurn()
        val request = ForegroundRequest()
        val source = Any()
        request.started(source, 2097152, 2097152)
        turn.begin()
        turn.end(0)
        assertFalse(request.hasSequentialBytes(2097152 + 4096L, 65536))
        assertFalse(request.hasSequentialBytes(5000000, 65536))
        assertFalse(turn.busy(250_000_000L, openSequential = false))
        val sequential = request.hasSequentialBytes(3500000, 65536)
        assertTrue(turn.busy(250_000_000L, sequential))
        assertFalse(turn.busy(750_000_000L, sequential))
        turn.begin()
        turn.end(1_000_000_000L)
        assertFalse(turn.busy(1_250_000_000L, sequential))
        request.ended(source)
        assertFalse(request.hasSequentialBytes(3500000, 65536))
    }

    @Test fun alreadyCommittedOrJustPublishedSpanWinsBeforeBoundedDeadline() {
        var clock = 0L
        fun lookup(publishedAt: Long) = committedLength(
            cached = { if (clock >= publishedAt) 524288L else -524288L },
            canWait = { true }, now = { clock }, park = { clock += it },
        )
        assertEquals(524288L, lookup(0))
        assertEquals(0L, clock)
        assertEquals(524288L, lookup(8_000_000L))
        assertEquals(8_000_000L, clock)
        assertEquals(-524288L, lookup(Long.MAX_VALUE))
        assertEquals(68_000_000L, clock)
    }

    @Test fun seekFirstFrameOrInsufficientReserveCannotBlockPlayback() {
        val sample = PlayerState(firstFrameRendered = true, canSavePosition = true, positionMs = 1000, bufferedPositionMs = 3000)
        assertTrue(hasPlaybackReserve(sample))
        for (state in listOf(null, sample.copy(firstFrameRendered = false), sample.copy(waitingForBuffer = true),
            sample.copy(seeking = true), sample.copy(rate = 2f), sample.copy(bufferedPositionMs = 2999))) {
            assertEquals(-512L, committedLength({ -512L }, { hasPlaybackReserve(state) }, { 0L }, { fail("Unexpected wait") }))
        }
        var clock = 0L
        assertEquals(-1L, committedLength({ -1L }, { clock == 0L }, { clock }, { clock += it }))
        assertEquals(4_000_000L, clock)
    }

    @Test fun continuousReadOwnsNetworkThenIdleOpenRangeHandsOffAtExactEnd() {
        val turn = ForegroundTurn()
        val request = ForegroundRequest()
        val source = Any()
        val from = 2097152L
        val end = 3702739L
        request.started(source, from, end - from)
        assertFalse(turn.busy(0))
        turn.begin()
        assertTrue(turn.busy(2_000_000_000))
        repeat(10) { index ->
            val now = 2_000_000_000L + index * 200_000_000L
            turn.end(now)
            assertTrue(turn.busy(now + 199_999_999L))
            turn.begin()
        }
        turn.end(4_000_000_000L)
        assertFalse(turn.busy(4_250_000_000L))
        val start = request.nextMissing(from + 128, 42331303L)
        assertEquals(end, start)
        assertEquals(2097152L, request.beforeRequest(start, ForegroundTurn.CHUNK_BYTES))
        assertEquals(0L, request.beforeRequest(end - 1, ForegroundTurn.CHUNK_BYTES))
        turn.begin()
        assertTrue(turn.busy(4_260_000_000L))
        turn.end(4_270_000_000L)
        request.ended(source)
        assertFalse(turn.busy(4_520_000_000L))
        assertEquals(from, request.nextMissing(from, end))
    }

    @Test fun t02ShortTailIsCommittedBeforeNextWriteWithoutEvictingAtCapacity() {
        val from = 2097152L
        val end = 3702739L
        evictor.resize(cache, end)
        store.Capture(epoch, 0, from).append(ByteArray(from.toInt()), 0, from.toInt())
        store.drain(cache, evictor)
        val count = (end - from).toInt()
        store.Capture(epoch, from, end).append(ByteArray(count), 0, count)
        store.drain(cache, evictor)
        assertEquals(32723, spans[3670016L]!!.size)
        assertEquals(end, spans.values.sumOf { it.size.toLong() })
        store.Capture(epoch, end, end + 1).append(byteArrayOf(1), 0, 1)
        store.drain(cache, evictor)
        assertFalse(spans.containsKey(end))
        evictor.resize(cache, end + 1)
        store.Capture(epoch, end, end + 1).append(byteArrayOf(2), 0, 1)
        store.drain(cache, evictor)
        assertArrayEquals(byteArrayOf(2), spans[end])
    }

    @Test fun checksAbsoluteRangeAndRejectsWrongLengthOrControlPayload() {
        val video = mapOf("Content-Type" to listOf("video/mp4"))
        val partial = video + ("content-range" to listOf("bytes 300-399/915496"))
        val full = video + ("Content-Length" to listOf("915496"))
        assertEquals(400L, store.verifiedEnd(206, partial, 300, 100))
        assertEquals(size, store.verifiedEnd(200, full, 0, size))
        assertNull(store.verifiedEnd(200, full, 10, size - 10))
        assertNull(store.verifiedEnd(206, partial, 300, 99))
        assertNull(store.verifiedEnd(206, partial, 301, 100))
        assertNull(store.verifiedEnd(206, partial + ("Content-Type" to listOf("application/json")), 300, 100))
        assertNull(store.verifiedEnd(206, partial + ("Content-Encoding" to listOf("gzip")), 300, 100))
    }

    @Test fun shortVideoFlushesExactTailAndSkipsDuplicateOrCachedIsland() {
        val input = ByteArray(size.toInt()) { it.toByte() }
        spans[100] = input.copyOfRange(100, 150)
        repeat(2) {
            val capture = store.Capture(epoch, 0, size)
            for (offset in input.indices step 8191)
                capture.append(input, offset, minOf(8191, input.size - offset))
            store.drain(cache, evictor)
        }
        assertEquals(5, starts)
        assertArrayEquals(input, spans.values.fold(byteArrayOf()) { a, b -> a + b })
        assertEquals(0, holes)
    }

    @Test fun closeAndSeekDuringIoReleaseReservationsAndDiscardOldBytes() {
        val data = byteArrayOf(0, 1, 2, 3)
        store.Capture(epoch, 10, 100).apply { append(data, 1, 2); finish() }
        assertTrue(store.overlaps(10, 1))
        assertFalse(store.overlaps(12, 4))
        epoch++
        assertFalse(store.overlaps(10, 1))
        store.Capture(epoch, 20, 100).apply { append(data, 1, 2); finish() }
        invalidateDuringWrite = true
        store.drain(cache, evictor)
        assertTrue(spans.isEmpty())
        assertEquals(1, starts)
        assertEquals(0, holes)
        assertTrue(folder.root.listFiles()!!.isEmpty())
        invalidateDuringWrite = false
        store.Capture(epoch, 30, 100).apply { append(data, 1, 2); finish() }
        data.fill(9)
        store.drain(cache, evictor)
        assertArrayEquals(byteArrayOf(1, 2), spans[30])
        active = false
        store.Capture(epoch, 40, 44).append(data, 0, 4)
        active = true
        store.drain(cache, evictor)
        assertEquals(1, spans.size)
    }

    @Test fun saturatedPoolDropsExcessWithoutMovingFollowingOffsets() {
        val n = 2 * 1024 * 1024
        val capture = store.Capture(epoch, 0, n + 3L)
        capture.append(ByteArray(n + 2), 0, n + 2)
        store.drain(cache, evictor)
        assertEquals(8, starts)
        capture.append(byteArrayOf(5), 0, 1)
        store.drain(cache, evictor)
        assertArrayEquals(byteArrayOf(5), spans[n + 2L])
        assertEquals(9, starts)
    }
}
