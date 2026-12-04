package io.github.kkwans.nasfilebrowser.player

import android.annotation.SuppressLint
import android.content.Context
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.video.MediaCodecVideoRenderer
import androidx.media3.exoplayer.video.PlaybackVideoGraphWrapper
import androidx.media3.exoplayer.video.VideoFrameReleaseControl

/** Isolates the Media3 1.11.1 restricted graph API to the explicit SDR fallback. */
@SuppressLint("RestrictedApi")
@androidx.annotation.OptIn(UnstableApi::class)
internal class SdrToneMappingVideoRenderer(
    builder: MediaCodecVideoRenderer.Builder,
    private val onGraphConfigured: () -> Unit,
) : MediaCodecVideoRenderer(builder) {
    override fun createPlaybackVideoGraphWrapper(
        context: Context,
        videoFrameReleaseControl: VideoFrameReleaseControl,
    ): PlaybackVideoGraphWrapper = super.createPlaybackVideoGraphWrapper(context, videoFrameReleaseControl).also {
        it.setRequestOpenGlToneMapping(true)
        onGraphConfigured()
    }
}
