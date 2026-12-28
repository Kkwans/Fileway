package io.github.kkwans.fileway.tv

import android.content.SharedPreferences

/** Stable storage values are independent of translated labels and enum ordering. */
enum class TvMotionMode(internal val key: String) {
    AUTO("auto"), FULL("full"), SMOOTH("smooth"), REDUCED("reduced"),
}

enum class TvPosterSubtitleMode(internal val key: String) {
    YEAR_GENRE("year_genre"),
    YEAR_COUNTRY("year_country"),
    YEAR_ONLY("year_only"),
}

/** Local presentation overrides. These never select a decoder, stream or subtitle style. */
data class TvDisplayPreferences(
    val fontPercent: Int = 100,
    val motionMode: TvMotionMode = TvMotionMode.AUTO,
    val speedPercent: Int = 100,
    val focusPercent: Int = 103,
    val fadeBackground: Boolean = true,
    val rotateHome: Boolean = true,
    val homeRotateSeconds: Int = 10,
    val transparency: Boolean = true,
    val playerQueueListMode: Boolean = false,
    val playerEpisodeNumberMode: Boolean = false,
    val castAvatarCircle: Boolean = false,
    val autoPlayNext: Boolean = false,
    val libraryColumns: Int = 0, // 0 = auto, or 4..8
    val homeColumns: Int = 0, // 0 = auto, or 5..9
    val fileGridTitleCenter: Boolean = true,
    val fileShowInspector: Boolean = true,
    val posterSubtitleMode: TvPosterSubtitleMode = TvPosterSubtitleMode.YEAR_GENRE,
) {
    internal fun normalized() = copy(
        fontPercent = fontPercent.roundStep(90, 115, 5),
        speedPercent = speedPercent.roundStep(60, 160, 10),
        focusPercent = focusPercent.coerceIn(100, 105),
        homeRotateSeconds = homeRotateSeconds.roundStep(5, 30, 5),
        libraryColumns = if (libraryColumns == 0) 0 else libraryColumns.coerceIn(4, 8),
        homeColumns = if (homeColumns == 0) 0 else homeColumns.coerceIn(5, 9),
    )

    internal fun resetMotion(): TvDisplayPreferences =
        TvDisplayPreferences(
            fontPercent = fontPercent,
            playerQueueListMode = playerQueueListMode,
            playerEpisodeNumberMode = playerEpisodeNumberMode,
            castAvatarCircle = castAvatarCircle,
            autoPlayNext = autoPlayNext,
            libraryColumns = libraryColumns,
            homeColumns = homeColumns,
            fileGridTitleCenter = fileGridTitleCenter,
            fileShowInspector = fileShowInspector,
            posterSubtitleMode = posterSubtitleMode,
        )

    internal fun saveTo(store: SharedPreferences) {
        store.edit()
            .putInt(FONT, fontPercent)
            .putString(MOTION, motionMode.key)
            .putInt(SPEED, speedPercent)
            .putInt(FOCUS, focusPercent)
            .putBoolean(FADE, fadeBackground)
            .putBoolean(ROTATE, rotateHome)
            .putBoolean(ROTATE_V2, true)
            .putInt(HOME_ROTATE_SECONDS, homeRotateSeconds)
            .putBoolean(TRANSPARENCY, transparency)
            .putBoolean(PLAYER_QUEUE_LIST, playerQueueListMode)
            .putBoolean(PLAYER_EPISODE_NUMBERS, playerEpisodeNumberMode)
            .putBoolean(CAST_AVATAR_CIRCLE, castAvatarCircle)
            .putBoolean(AUTO_PLAY_NEXT, autoPlayNext)
            .putInt(LIBRARY_COLUMNS, libraryColumns)
            .putInt(HOME_COLUMNS, homeColumns)
            .putBoolean(FILE_GRID_TITLE_CENTER, fileGridTitleCenter)
            .putBoolean(FILE_SHOW_INSPECTOR, fileShowInspector)
            .putString(POSTER_SUBTITLE_MODE, posterSubtitleMode.key)
            .apply()
    }

    internal companion object {
        private const val FONT = "ui_font_percent"
        private const val MOTION = "ui_motion_mode"
        private const val SPEED = "ui_motion_speed"
        private const val FOCUS = "ui_focus_scale"
        private const val FADE = "ui_background_fade"
        private const val ROTATE = "ui_home_rotate"
        private const val ROTATE_V2 = "ui_home_rotate_v2"
        private const val HOME_ROTATE_SECONDS = "ui_home_rotate_seconds"
        private const val TRANSPARENCY = "ui_transparency"
        private const val PLAYER_QUEUE_LIST = "ui_player_queue_list_mode"
        private const val PLAYER_EPISODE_NUMBERS = "ui_player_episode_number_mode"
        private const val CAST_AVATAR_CIRCLE = "ui_cast_avatar_circle"
        private const val AUTO_PLAY_NEXT = "ui_auto_play_next"
        private const val LIBRARY_COLUMNS = "ui_library_columns"
        private const val HOME_COLUMNS = "ui_home_columns"
        private const val FILE_GRID_TITLE_CENTER = "ui_file_grid_title_center"
        private const val FILE_SHOW_INSPECTOR = "ui_file_show_inspector"
        private const val POSTER_SUBTITLE_MODE = "ui_poster_subtitle_mode"

        fun restore(values: Map<String, *>): TvDisplayPreferences {
            val defaults = TvDisplayPreferences()
            return TvDisplayPreferences(
                fontPercent = values[FONT] as? Int ?: defaults.fontPercent,
                motionMode = TvMotionMode.entries.find { it.key == values[MOTION] } ?: defaults.motionMode,
                speedPercent = values[SPEED] as? Int ?: defaults.speedPercent,
                focusPercent = values[FOCUS] as? Int ?: defaults.focusPercent,
                fadeBackground = values[FADE] as? Boolean ?: defaults.fadeBackground,
                rotateHome = if (values[ROTATE_V2] == true) values[ROTATE] as? Boolean ?: defaults.rotateHome
                    else defaults.rotateHome,
                homeRotateSeconds = values[HOME_ROTATE_SECONDS] as? Int ?: defaults.homeRotateSeconds,
                transparency = values[TRANSPARENCY] as? Boolean ?: defaults.transparency,
                playerQueueListMode = values[PLAYER_QUEUE_LIST] as? Boolean ?: defaults.playerQueueListMode,
                playerEpisodeNumberMode = values[PLAYER_EPISODE_NUMBERS] as? Boolean ?: defaults.playerEpisodeNumberMode,
                castAvatarCircle = values[CAST_AVATAR_CIRCLE] as? Boolean ?: defaults.castAvatarCircle,
                autoPlayNext = values[AUTO_PLAY_NEXT] as? Boolean ?: defaults.autoPlayNext,
                libraryColumns = values[LIBRARY_COLUMNS] as? Int ?: defaults.libraryColumns,
                homeColumns = values[HOME_COLUMNS] as? Int ?: defaults.homeColumns,
                fileGridTitleCenter = values[FILE_GRID_TITLE_CENTER] as? Boolean ?: defaults.fileGridTitleCenter,
                fileShowInspector = values[FILE_SHOW_INSPECTOR] as? Boolean ?: defaults.fileShowInspector,
                posterSubtitleMode = TvPosterSubtitleMode.entries.find { it.key == values[POSTER_SUBTITLE_MODE] }
                    ?: defaults.posterSubtitleMode,
            ).normalized()
        }
    }
}

private fun Int.roundStep(min: Int, max: Int, step: Int): Int =
    min + (coerceIn(min, max) - min + step / 2) / step * step
