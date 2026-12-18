package io.github.kkwans.fileway.tv

import android.graphics.Color
import androidx.media3.common.util.UnstableApi
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import io.github.kkwans.nasfilebrowser.player.ExternalPgs
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.io.File
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
@androidx.annotation.OptIn(UnstableApi::class)
class TvSupPaletteTest {
    @Test fun partialUpdatesPreservePublishedColorsAcrossFragmentsAndEpochs(): Unit = runBlocking {
        val cache = InstrumentationRegistry.getInstrumentation().targetContext.cacheDir
        val file = File.createTempFile("tv-palette-", ".sup", cache)
        try {
            file.outputStream().use { output ->
                ExternalPgs.IndexBuilder(file).use { builder ->
                    suspend fun append(bytes: ByteArray) {
                        var offset = 0
                        while (offset < bytes.size) {
                            val size = minOf(17, bytes.size - offset)
                            output.write(bytes, offset, size)
                            builder.advance()
                            offset += size
                        }
                    }
                    val ordered = listOf(1 to 40, 2 to 80, 200 to 120)
                    append(event(1, true, ordered))
                    append(event(2, false, ordered))
                    builder.snapshot().use { prefix ->
                        // Partial, out of order, last occurrence wins. ID 2 stays unchanged.
                        append(event(3, false, listOf(200 to 50, 1 to 90, 200 to 180)))
                        // New epoch with a PDS larger than the metadata window.
                        append(event(4, true, (1..200).map { it to (it + 20) }))
                        builder.advance(finished = true)
                        colors(prefix, 1, 40, 80, 120)
                        builder.snapshot().use { full ->
                            colors(full, 4, 21, 22, 220)
                            colors(full, 3, 90, 80, 180)
                            colors(full, 2, 40, 80, 120)
                            colors(full, 1, 40, 80, 120)
                        }
                    }
                }
            }
        } finally { check(file.delete()) }
    }

    private fun colors(timeline: ExternalPgs.Timeline, second: Int, vararg values: Int) {
        val at = second * 1_000_000L
        val frame = timeline.decode(timeline.floorIndex(at))
        val image = requireNotNull(frame.cues.single().bitmap)
        try {
            assertEquals(at, frame.startTimeUs)
            values.forEachIndexed { x, y -> assertEquals(Color.rgb(y, y, y), image.getPixel(x, 0)) }
        } finally { image.recycle() }
    }

    private fun event(second: Int, epoch: Boolean, colors: List<Pair<Int, Int>>): ByteArray {
        val buffer = ByteArrayOutputStream()
        DataOutputStream(buffer).use { out ->
            fun header(type: Int, size: Int) {
                out.writeShort(0x5047); out.writeInt(second * 90_000); out.writeInt(0)
                out.writeByte(type); out.writeShort(size)
            }
            header(0x16, 19)
            out.writeShort(640); out.writeShort(360); out.writeByte(0x10); out.writeShort(second)
            out.writeByte(if (epoch) 0x80 else 0); out.writeByte(0); out.writeByte(3); out.writeByte(1)
            out.writeShort(1); out.writeShort(0); out.writeInt(0)
            header(0x14, 2 + colors.size * 5)
            out.writeByte(3); out.writeByte(second)
            for ((id, y) in colors) {
                out.writeByte(id); out.writeByte(y); out.writeShort(0x8080); out.writeByte(255)
            }
            if (epoch) {
                header(0x15, 12)
                out.write(byteArrayOf(0, 1, 0, -128, 0, 0, 9, 0, 3, 0, 1, 1))
                header(0x15, 8)
                out.write(byteArrayOf(0, 1, 0, 64, 2, -56, 0, 0))
            }
            header(0x80, 0)
        }
        return buffer.toByteArray()
    }
}
