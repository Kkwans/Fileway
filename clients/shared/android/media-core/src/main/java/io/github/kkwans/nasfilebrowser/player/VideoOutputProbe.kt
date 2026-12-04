package io.github.kkwans.nasfilebrowser.player

import android.media.MediaFormat
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MimeTypes
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.mediacodec.MediaCodecAdapter
import androidx.media3.exoplayer.video.VideoFrameMetadataListener
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

/** Observe actual renderer output; an explicit SDR request asks the decoder to tone-map pixels. */
@androidx.annotation.OptIn(UnstableApi::class)
class VideoOutputProbe(private val requestSdr: Boolean = false, private val changed: (RenderedVideoOutput) -> Unit) : VideoFrameMetadataListener {
    private data class Codec(val sequence: Long, val name: String, val mime: String, val configuredMime: String)
    private val sequence = AtomicLong()
    private val codec = AtomicReference<Codec?>()
    private val glGraphConfigured = AtomicBoolean(false)
    // Renderer callbacks are serialized on ExoPlayer's playback thread.
    private var lastOutput: RenderedVideoOutput? = null

    fun observe(factory: MediaCodecAdapter.Factory): MediaCodecAdapter.Factory = MediaCodecAdapter.Factory { configuration ->
        if (requestSdr && android.os.Build.VERSION.SDK_INT >= 31 && MimeTypes.isVideo(configuration.codecInfo.mimeType)) {
            configuration.mediaFormat.setInteger(MediaFormat.KEY_COLOR_TRANSFER_REQUEST, MediaFormat.COLOR_TRANSFER_SDR_VIDEO)
        }
        val adapter = factory.createAdapter(configuration)
        if (MimeTypes.isVideo(configuration.codecInfo.mimeType)) {
            codec.set(Codec(sequence.incrementAndGet(), configuration.codecInfo.name, configuration.codecInfo.mimeType,
                configuration.mediaFormat.getString(MediaFormat.KEY_MIME) ?: configuration.codecInfo.codecMimeType))
        }
        adapter
    }

    fun isCurrent(value: RenderedVideoOutput) = codec.get()?.sequence == value.codecSession

    fun glToneMappingGraphConfigured() { glGraphConfigured.set(true) }

    override fun onVideoFrameAboutToBeRendered(presentationTimeUs: Long, releaseTimeNs: Long,
        format: Format, mediaFormat: MediaFormat?) {
        val selected = codec.get() ?: return
        fun integer(key: String) = mediaFormat?.takeIf { it.containsKey(key) }?.getInteger(key)?.takeIf { it != Format.NO_VALUE }
        // The pinned 1.11.1 graph omits colorInfo from its frame callback. Its forced
        // output format is SDR_BT709_LIMITED; only a frame from the configured
        // graph (mediaFormat == null) establishes that this output path is active.
        val graphOutput = glGraphConfigured.get() && mediaFormat == null
        val output = RenderedVideoOutput(selected.sequence, selected.name, selected.mime, selected.configuredMime,
            mediaFormat?.getString(MediaFormat.KEY_MIME),
            if (graphOutput) C.COLOR_SPACE_BT709 else integer(MediaFormat.KEY_COLOR_STANDARD),
            if (graphOutput) C.COLOR_TRANSFER_SDR else integer(MediaFormat.KEY_COLOR_TRANSFER),
            if (graphOutput) C.COLOR_RANGE_LIMITED else integer(MediaFormat.KEY_COLOR_RANGE),
            !graphOutput && (mediaFormat?.getByteBuffer(MediaFormat.KEY_HDR_STATIC_INFO)?.remaining() ?: 0) > 0,
            glToneMapped = graphOutput)
        if (output != lastOutput) {
            lastOutput = output
            changed(output)
        }
    }
}
