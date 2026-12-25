package io.github.kkwans.fileway.tv

typealias TvReadoutCorners = io.github.kkwans.fileway.remote.RemoteReadoutCorners

/** CONTROLS follows each readout's natural side. A legacy false meant HUD only. */
enum class TvReadoutMode {
    OFF, CONTROLS, TOP_LEFT, TOP_RIGHT;

    val persistent: Boolean get() = this == TOP_LEFT || this == TOP_RIGHT

    fun placed(left: Boolean, controls: Boolean, naturalLeft: Boolean): Boolean = when (this) {
        OFF -> false
        CONTROLS -> controls && left == naturalLeft
        TOP_LEFT -> left
        TOP_RIGHT -> !left
    }

    companion object {
        fun restore(raw: Any?, legacy: Any?, naturalLeft: Boolean): TvReadoutMode =
            entries.firstOrNull { it.name == raw } ?: when {
                legacy == false -> CONTROLS
                naturalLeft -> TOP_LEFT
                else -> TOP_RIGHT
            }
    }
}

enum class TvTimeReadoutKind {
    CLOCK, PLAYBACK_PROGRESS;

    companion object {
        fun restore(raw: Any?): TvTimeReadoutKind =
            entries.firstOrNull { it.name == raw } ?: CLOCK
    }
}

internal val tvHudSizes = 14..24 step 2
internal fun tvHudSize(raw: Any?): Int = (raw as? Int)?.takeIf { it in tvHudSizes } ?: 16
