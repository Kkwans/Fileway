package io.github.kkwans.nasfilebrowser.data

/** Picture adjustment values for the active SDR pixel-processing pipeline. */
data class VideoPictureAdjustments(
    val brightness: Float = 0f,
    val contrast: Float = 0f,
    val saturation: Float = 0f,
    /** Exposure compensation in stops (EV); linear gain = 2^exposure. */
    val exposure: Float = 0f,
    val warmth: Float = 0f,
    /** Midtone / shadow gamma adjustment (-1 = deeper shadows, +1 = lifted shadows). */
    val gamma: Float = 0f,
    /** Monochrome / desaturation blend (0 = original color, 1 = pure BT.709 grayscale). */
    val grayscale: Float = 0f,
    /** Smooth radial GPU vignette strength (0 = off, 1 = strong corner falloff). */
    val vignette: Float = 0f,
) {
    init {
        require(listOf(brightness, contrast, saturation, warmth, gamma).all { it.isFinite() && it in -1f..1f })
        require(exposure.isFinite() && exposure in -1.5f..1.5f)
        require(grayscale.isFinite() && grayscale in 0f..1f)
        require(vignette.isFinite() && vignette in 0f..1f)
    }
}

enum class VideoPicturePhase { ORIGINAL, REOPENING, AWAITING_FIRST_FRAME, ACTIVE, RESTORING, FAILED }

data class VideoPictureState(
    val mediaGeneration: Long = 0,
    val requestSequence: Long = 0,
    val phase: VideoPicturePhase = VideoPicturePhase.ORIGINAL,
    /** Requested values; individual frame application is asynchronous. */
    val adjustments: VideoPictureAdjustments = VideoPictureAdjustments(),
    val supported: Boolean = false,
    val reason: String? = "正在确认视频格式",
    val error: String? = null,
)
