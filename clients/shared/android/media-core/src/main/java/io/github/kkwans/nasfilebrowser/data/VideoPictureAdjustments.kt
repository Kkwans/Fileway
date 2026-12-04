package io.github.kkwans.nasfilebrowser.data

/** Temporary values for the current SDR video; no account or device preference is stored. */
data class VideoPictureAdjustments(
    val brightness: Float = 0f,
    val contrast: Float = 0f,
    val saturation: Float = 0f,
) {
    init {
        require(listOf(brightness, contrast, saturation).all { it.isFinite() && it in -1f..1f })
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
