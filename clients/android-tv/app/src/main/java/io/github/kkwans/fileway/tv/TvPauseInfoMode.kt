package io.github.kkwans.fileway.tv

/** The initial pause overlay. Clock and transfer speed have independent visibility settings. */
enum class TvPauseInfoMode {
    FULL, COMPACT, ICON_ONLY;

    companion object {
        internal const val PREFERENCE_KEY = "pause_info_mode"

        fun fromStored(value: String?): TvPauseInfoMode = entries.firstOrNull { it.name == value } ?: FULL
    }
}
