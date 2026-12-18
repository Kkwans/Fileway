package io.github.kkwans.fileway.tv

import android.graphics.Bitmap
import android.graphics.Color
import android.os.Bundle
import android.os.Debug
import android.os.SystemClock.elapsedRealtimeNanos
import androidx.media3.common.util.UnstableApi
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import io.github.kkwans.fileway.tv.medialibrary.TvMediaScrollTestActivity
import io.github.kkwans.nasfilebrowser.player.EXTERNAL_SUP_BYTES_LIMIT
import io.github.kkwans.nasfilebrowser.player.ExternalPgs
import io.github.kkwans.nasfilebrowser.player.MediaResourcePolicy
import io.github.kkwans.nasfilebrowser.player.MediaSubtitleLayer
import io.github.kkwans.nasfilebrowser.player.copyExternalSubtitle
import java.io.DataOutputStream
import java.io.File
import java.nio.file.Files
import java.security.MessageDigest
import kotlin.random.Random
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.json.JSONObject
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * adb shell am instrument -w -r -e class io.github.kkwans.fileway.tv.TvLargeSupPerformanceTest -e largeSupPerf true -e largeSupLocalCopy true io.github.kkwans.fileway.tv.test/androidx.test.runner.AndroidJUnitRunner
 *
 * Omit largeSupLocalCopy to save a second 160 MiB of disk. The source is freshly
 * written and may be in the OS page cache. No account, network or video decoder.
 */
@RunWith(AndroidJUnit4::class)
@androidx.annotation.OptIn(UnstableApi::class)
class TvLargeSupPerformanceTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val policy = MediaResourcePolicy.LowMemoryTv

    @Test fun localIndexDecodeAndLayerCache(): Unit = runBlocking(Dispatchers.IO) {
        val args = InstrumentationRegistry.getArguments()
        assumeTrue("Explicit large SUP diagnostic only", args.getString("largeSupPerf") == "true")
        val copy = args.getString("largeSupLocalCopy") == "true"
        val cache = instrumentation.targetContext.cacheDir
        check(cache.usableSpace >= (if (copy) 400L else 240L) * MIB) { "Insufficient test cache space" }
        val dir = Files.createTempDirectory(cache.toPath(), "tv-sup-perf-").toFile()
        val source = File(dir, "source.sup")
        val spool = File(dir, "spool.sup")
        val result = JSONObject().put("source", "synthetic_local").put("networkMeasured", false)
            .put("localCopy", copy).put("pssBeforeKiB", Debug.getPss())
        try {
            withTimeout(180_000) {
                val generateStart = elapsedRealtimeNanos()
                generate(source)
                check(source.length() in 159 * MIB..161 * MIB)
                result.put("generateUs", elapsedUs(generateStart)).put("bytes", source.length())
                    .put("pssGeneratedKiB", Debug.getPss())
                if (copy) {
                    val start = elapsedRealtimeNanos()
                    val digest = MessageDigest.getInstance("SHA-256")
                    source.inputStream().use { input ->
                        spool.outputStream().use { output ->
                            val count = copyExternalSubtitle({ data, offset, size ->
                                input.read(data, offset, size).also { n -> if (n > 0) digest.update(data, offset, n) }
                            }, output, EXTERNAL_SUP_BYTES_LIMIT) { ensureActive() }
                            check(count == source.length())
                        }
                    }
                    digest.digest()
                    result.put("localCopyAndSha256Us", elapsedUs(start))
                }
                val file = if (copy) spool else source
                val start = elapsedRealtimeNanos()
                ExternalPgs.index(file, metadataLimit = policy.subtitleCacheBytes).use { timeline ->
                    val indexed = elapsedRealtimeNanos()
                    val first = decode(timeline, 0)
                    result.put("indexUs", (indexed - start) / 1000).put("firstDecodeUs", first)
                        .put("indexAndFirstUs", (indexed - start) / 1000 + first)
                        .put("events", timeline.eventCount).put("indexRetainedBytes", timeline.retainedBytes)
                        .put("pssFirstKiB", Debug.getPss())
                    check(timeline.complete && timeline.eventCount == EVENTS)
                    check(timeline.retainedBytes <= policy.subtitleCacheBytes)
                    check(timeline.floorIndex(timeUs(0) - 1) == -1)
                    val targets = listOf(EVENTS - 1, 1, EVENTS / 2) +
                        (2 until EVENTS - 1).filter { it != EVENTS / 2 }.shuffled(Random(807)).take(37)
                    result.put("randomLookupAndDecodeUs", stats(targets.map { decode(timeline, it) }))
                        .put("pssRandomKiB", Debug.getPss())
                    measureLayer(timeline, targets, result)
                }
                check(dir.listFiles()!!.all { it == source || it == spool }) { "Index sidecar leaked" }
            }
        } finally {
            check(dir.deleteRecursively()) { "Cannot remove SUP diagnostic files" }
        }
        result.put("cleaned", !dir.exists()).put("pssAfterKiB", Debug.getPss())
        instrumentation.sendStatus(0, Bundle().apply { putString("stream", "\nTV_SUP_PERF=$result\n") })
    }

    private suspend fun decode(timeline: ExternalPgs.Timeline, event: Int): Long {
        val context = currentCoroutineContext()
        context.ensureActive()
        val at = timeUs(event) + 250_000
        val start = elapsedRealtimeNanos()
        val index = timeline.floorIndex(at)
        val frame = timeline.decode(index) { !context.isActive }
        val elapsed = elapsedUs(start)
        try {
            check(index == event && frame.startTimeUs == timeUs(event))
            verify(requireNotNull(frame.cues.single().bitmap), event)
        } finally { frame.cues.forEach { it.bitmap?.recycle() } }
        return elapsed
    }

    // Only MediaSubtitleLayer caches a decoded event. Time request -> showText
    // on the UI thread, including the worker round trip, excluding test dispatch.
    private suspend fun measureLayer(timeline: ExternalPgs.Timeline, targets: List<Int>, result: JSONObject) {
        val context = currentCoroutineContext()
        ActivityScenario.launch(TvMediaScrollTestActivity::class.java).use { activity ->
            lateinit var layer: MediaSubtitleLayer
            activity.onActivity {
                layer = MediaSubtitleLayer(it, policy)
                it.setContentView(layer)
            }
            try {
                instrumentation.waitForIdleSync()
                val ready = CompletableDeferred<Boolean>()
                val track = "external:diagnostic"
                layer.externalPgsTimeline(track, timeline, { !context.isActive }, { ready.complete(false) }) {
                    ready.complete(true)
                }
                check(withTimeout(10_000) { ready.await() })
                suspend fun request(ms: Long): Pair<Bitmap, Long> {
                    val callback = CompletableDeferred<Pair<Bitmap, Long>>()
                    instrumentation.runOnMainSync {
                        var start = 0L
                        layer.failed = { callback.completeExceptionally(AssertionError("Layer failed at $ms")) }
                        layer.showText = { cues ->
                            val elapsed = elapsedUs(start)
                            // select() clears the previous selection synchronously.
                            cues.singleOrNull()?.bitmap?.let { callback.complete(it to elapsed) }
                        }
                        start = elapsedRealtimeNanos()
                        layer.select(null, track, ms)
                    }
                    return withTimeout(10_000) { callback.await() }
                }
                val misses = mutableListOf<Long>()
                val hits = mutableListOf<Long>()
                for (event in targets) {
                    val at = timeUs(event) / 1000
                    val (bitmap, miss) = request(at + 250)
                    verify(bitmap, event)
                    val (cached, hit) = request(at + 750)
                    check(cached === bitmap) { "Event $event was decoded twice" }
                    misses.add(miss)
                    hits.add(hit)
                }
                result.put("layerRandomUs", stats(misses)).put("layerSameEventUs", stats(hits))
                    .put("pssLayerKiB", Debug.getPss())
            } finally { instrumentation.runOnMainSync { layer.close() } }
        }
    }

    private fun stats(values: List<Long>): JSONObject {
        val sorted = values.sorted()
        fun percentile(p: Int) = sorted[(sorted.size * p + 99) / 100 - 1]
        return JSONObject().put("n", sorted.size).put("p50", percentile(50))
            .put("p95", percentile(95)).put("max", sorted.last())
    }

    private fun elapsedUs(start: Long) = (elapsedRealtimeNanos() - start) / 1000
    private fun timeUs(event: Int) = 2_000_000L + event * 4_000_000L

    private fun verify(bitmap: Bitmap, event: Int) {
        check(bitmap.width == WIDTH && bitmap.height == HEIGHT)
        check(Color.alpha(bitmap.getPixel(0, 0)) == 0)
        // Each end of the picture identifies the event across different ODS fragments.
        fun marker(x: Int, y: Int, value: Int) {
            val luma = 32 + 3 * value
            check(bitmap.getPixel(x, y) == Color.rgb(luma, luma, luma)) { "Wrong SUP marker at event $event" }
        }
        marker(32, 0, event % 64)
        marker(WIDTH - 33, HEIGHT - 1, event / 64)
        check(Color.alpha(bitmap.getPixel(WIDTH / 2, HEIGHT / 2)) == 128)
    }

    // Each display set is a fresh 1080p epoch. Encode transparent runs,
    // a shaded pattern, translucent color and two event-specific markers.
    private suspend fun generate(file: File) {
        val row = WIDTH - 64 + 6
        val pixels = ByteArray(row * HEIGHT)
        repeat(HEIGHT) { y ->
            val base = y * row
            pixels[base + 1] = 32
            repeat(WIDTH - 64) { x ->
                pixels[base + 2 + x] = if (y == HEIGHT / 2) 65 else (1 + (x + y) % 64).toByte()
            }
            pixels[base + row - 3] = 32
        }
        DataOutputStream(file.outputStream().buffered(128 * 1024)).use { out ->
            repeat(EVENTS) { event ->
                currentCoroutineContext().ensureActive()
                val pts = (timeUs(event) * 90_000 / 1_000_000).toInt()
                fun header(type: Int, size: Int) {
                    out.writeShort(0x5047); out.writeInt(pts); out.writeInt(0)
                    out.writeByte(type); out.writeShort(size)
                }
                header(0x16, 19)
                out.writeShort(1920); out.writeShort(1080); out.writeByte(0x10); out.writeShort(event)
                out.writeInt(0x80000001.toInt())
                out.writeShort(1); out.writeShort(0); out.writeShort(448); out.writeShort(900)
                header(0x17, 10)
                out.writeShort(0x0100); out.writeShort(448); out.writeShort(900)
                out.writeShort(WIDTH); out.writeShort(HEIGHT)
                header(0x14, 2 + 65 * 5)
                out.writeShort(0)
                repeat(64) { i ->
                    out.writeByte(i + 1); out.writeByte(32 + i * 3); out.writeShort(0x8080); out.writeByte(255)
                }
                out.writeByte(65); out.writeInt(0x70C06080)
                pixels[2] = (1 + event % 64).toByte()
                pixels[pixels.size - 5] = (1 + event / 64).toByte()
                var offset = 0
                while (offset < pixels.size) {
                    val count = minOf(48 * 1024, pixels.size - offset)
                    val first = offset == 0
                    header(0x15, count + if (first) 11 else 4)
                    out.writeShort(1); out.writeByte(0)
                    out.writeByte(when { first -> 0x80; offset + count == pixels.size -> 0x40; else -> 0 })
                    if (first) {
                        val length = pixels.size + 4
                        out.writeByte(length ushr 16); out.writeShort(length)
                        out.writeShort(WIDTH); out.writeShort(HEIGHT)
                    }
                    out.write(pixels, offset, count)
                    offset += count
                }
                header(0x80, 0)
            }
        }
    }

    private companion object {
        const val WIDTH = 1024
        const val HEIGHT = 128
        const val EVENTS = 1356
        const val MIB = 1024L * 1024
    }
}
