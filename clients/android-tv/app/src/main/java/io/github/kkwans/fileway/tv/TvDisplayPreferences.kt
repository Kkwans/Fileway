package io.github.kkwans.fileway.tv

import android.content.SharedPreferences

/** Stable storage values are independent of translated labels and enum ordering. */
enum class TvMotionMode(internal val key: String) {
    AUTO("auto"), FULL("full"), SMOOTH("smooth"), REDUCED("reduced"),
}

/** Local presentation overrides. These never select a decoder, stream or subtitle style. */
data class TvDisplayPreferences(
    val fontPercent: Int = 100,
    val motionMode: TvMotionMode = TvMotionMode.AUTO,
    val speedPercent: Int = 100,
    val focusPercent: Int = 103,
    val fadeBackground: Boolean = true,
    val rotateHome: Boolean = false,
    val transparency: Boolean = true,
    val playerQueueListMode: Boolean = false,
    val playerEpisodeNumberMode: Boolean = false,
    val castAvatarCircle: Boolean = false,
) {
    internal fun normalized() = copy(
        fontPercent = fontPercent.roundStep(90, 115, 5),
        speedPercent = speedPercent.roundStep(60, 160, 10),
        focusPercent = focusPercent.coerceIn(100, 105),
    )

    internal fun resetMotion(): TvDisplayPreferences =
        TvDisplayPreferences(
            fontPercent = fontPercent,
            playerQueueListMode = playerQueueListMode,
            playerEpisodeNumberMode = playerEpisodeNumberMode,
            castAvatarCircle = castAvatarCircle,
        )

    internal fun saveTo(store: SharedPreferences) {
        store.edit()
            .putInt(FONT, fontPercent)
            .putString(MOTION, motionMode.key)
            .putInt(SPEED, speedPercent)
            .putInt(FOCUS, focusPercent)
            .putBoolean(FADE, fadeBackground)
            .putBoolean(ROTATE, rotateHome)
            .putBoolean(TRANSPARENCY, transparency)
            .putBoolean(PLAYER_QUEUE_LIST, playerQueueListMode)
            .putBoolean(PLAYER_EPISODE_NUMBERS, playerEpisodeNumberMode)
            .putBoolean(CAST_AVATAR_CIRCLE, castAvatarCircle)
            .apply()
    }

    internal companion object {
        private const val FONT = "ui_font_percent"
        private const val MOTION = "ui_motion_mode"
        private const val SPEED = "ui_motion_speed"
        private const val FOCUS = "ui_focus_scale"
        private const val FADE = "ui_background_fade"
        private const val ROTATE = "ui_home_rotate"
        private const val TRANSPARENCY = "ui_transparency"
        private const val PLAYER_QUEUE_LIST = "ui_player_queue_list_mode"
        private const val PLAYER_EPISODE_NUMBERS = "ui_player_episode_number_mode"
        private const val CAST_AVATAR_CIRCLE = "ui_cast_avatar_circle"

        fun restore(values: Map<String, *>): TvDisplayPreferences {
            val defaults = TvDisplayPreferences()
            return TvDisplayPreferences(
                fontPercent = values[FONT] as? Int ?: defaults.fontPercent,
                motionMode = TvMotionMode.entries.find { it.key == values[MOTION] } ?: defaults.motionMode,
                speedPercent = values[SPEED] as? Int ?: defaults.speedPercent,
                focusPercent = values[FOCUS] as? Int ?: defaults.focusPercent,
                fadeBackground = values[FADE] as? Boolean ?: defaults.fadeBackground,
                rotateHome = values[ROTATE] as? Boolean ?: defaults.rotateHome,
                transparency = values[TRANSPARENCY] as? Boolean ?: defaults.transparency,
                playerQueueListMode = values[PLAYER_QUEUE_LIST] as? Boolean ?: defaults.playerQueueListMode,
                playerEpisodeNumberMode = values[PLAYER_EPISODE_NUMBERS] as? Boolean ?: defaults.playerEpisodeNumberMode,
                castAvatarCircle = values[CAST_AVATAR_CIRCLE] as? Boolean ?: defaults.castAvatarCircle,
            ).normalized()
        }
    }
}

private fun Int.roundStep(min: Int, max: Int, step: Int): Int =
    min + (coerceIn(min, max) - min + step / 2) / step * step
