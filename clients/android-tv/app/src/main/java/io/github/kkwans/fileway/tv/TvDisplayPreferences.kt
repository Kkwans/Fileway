package io.github.kkwans.fileway.tv

import android.content.SharedPreferences

/** Stable storage values are independent of translated labels and enum ordering. */
enum class TvMotionMode(internal val key: String) {
    AUTO("auto"), FULL("full"), SMOOTH("smooth"), REDUCED("reduced"),
}

enum class TvThemeMode(internal val key: String, val label: String) {
    DARK("dark", "深色"),
    LIGHT("light", "浅色"),
    SYSTEM("system", "跟随系统"),
}

enum class TvFocusAccent(
    internal val key: String,
    val label: String,
    val focusColorHex: Long,
    val accentColorHex: Long,
    val selectedBgHex: Long,
) {
    MINT("mint", "霜青", 0xFFE6FFF5, 0xFF7AD6BE, 0xFF28423F),
    MOON("moon", "月白", 0xFFF2F6F8, 0xFFB8CDD4, 0xFF2B3A40),
    MIST("mist", "雾蓝", 0xFFCDE6FF, 0xFF78B4DC, 0xFF223B4D),
    JADE("jade", "松翠", 0xFFC8F3DC, 0xFF68C59B, 0xFF214236),
    WISTERIA("wisteria", "雾紫", 0xFFF1ECFF, 0xFFCBBFFF, 0xFF282B3E),
}

enum class TvMediaSource(internal val key: String, val label: String) {
    FILEWAY("fileway", "栖卷影视"),
    UGREEN("ugreen", "绿联影视"),
}

enum class TvButtonStyle(internal val key: String, val label: String) {
    SOFT("soft", "轻雅通透"),
    SOLID("solid", "深邃质感"),
    MINIMAL("minimal", "极简轻盈"),
}

enum class TvBackdropTheme(
    internal val key: String,
    val label: String,
    val swatchHex: Long,
) {
    OBSIDIAN("obsidian", "星夜深蓝", 0xFF141E30),
    PINE("pine", "松烟墨绿", 0xFF1C3A40),
    AMETHYST("amethyst", "暮夜暗紫", 0xFF221C35),
    CARBON("carbon", "纯黑影院", 0xFF14161A),
}

enum class TvOverlayStyle(internal val key: String, val label: String) {
    SOLID("solid", "深邃不透明"),
    TRANSLUCENT("translucent", "轻盈透光"),
    FROSTED("frosted", "高级质感"),
    CUSTOM("custom", "自定义"),
}

enum class TvBackdropScrimMode(internal val key: String, val label: String, val alpha: Float) {
    OFF("off", "关闭", 0f),
    SOFT("soft", "柔和", 0.42f),
    DEEP("deep", "深邃", 0.66f),
}

enum class TvBackdropBlurMode(internal val key: String, val label: String, val blurDp: Int) {
    OFF("off", "关闭", 0),
    LIGHT("light", "轻柔", 8),
    MEDIUM("medium", "标准", 16),
    STRONG("strong", "浓厚", 24),
}

enum class TvPhotoViewMode(internal val key: String, val label: String) {
    GRID("grid", "网格"),
    GALLERY("gallery", "画廊"),
    LIST("list", "列表"),
}

data class TvOverlaySurfaceSpec(
    val alpha: Float,
    val blurDp: Int,
    val scrimAlpha: Float,
    val borderAlpha: Float,
    val sheenAlpha: Float,
)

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
    val overlayStyle: TvOverlayStyle = TvOverlayStyle.SOLID,
    val overlayOpacityPercent: Int = 85,
    val overlayBlurDp: Int = 14,
    val themeMode: TvThemeMode = TvThemeMode.DARK,
    val focusAccent: TvFocusAccent = TvFocusAccent.MINT,
    val backdropScrimMode: TvBackdropScrimMode = TvBackdropScrimMode.SOFT,
    val backdropBlurMode: TvBackdropBlurMode = TvBackdropBlurMode.OFF,
    val photoColumns: Int = 4,
    val photoViewMode: TvPhotoViewMode = TvPhotoViewMode.GRID,
    val buttonStyle: TvButtonStyle = TvButtonStyle.SOFT,
    val homeMediaSource: TvMediaSource = TvMediaSource.FILEWAY,
    val libraryMediaSource: TvMediaSource = TvMediaSource.FILEWAY,
    val backdropTheme: TvBackdropTheme = TvBackdropTheme.OBSIDIAN,
) {
    internal fun resolvedOverlaySpec(): TvOverlaySurfaceSpec {
        val scrim = backdropScrimMode.alpha
        val blur = backdropBlurMode.blurDp
        return when (overlayStyle) {
            TvOverlayStyle.SOLID -> TvOverlaySurfaceSpec(
                alpha = 0.97f, blurDp = blur, scrimAlpha = scrim, borderAlpha = 0.13f, sheenAlpha = 0f,
            )
            TvOverlayStyle.TRANSLUCENT -> TvOverlaySurfaceSpec(
                alpha = 0.85f, blurDp = blur, scrimAlpha = scrim, borderAlpha = 0.22f, sheenAlpha = 0.08f,
            )
            TvOverlayStyle.FROSTED -> TvOverlaySurfaceSpec(
                alpha = 0.78f, blurDp = blur, scrimAlpha = scrim, borderAlpha = 0.28f, sheenAlpha = 0.13f,
            )
            TvOverlayStyle.CUSTOM -> {
                val a = overlayOpacityPercent.coerceIn(55, 100) / 100f
                TvOverlaySurfaceSpec(
                    alpha = a,
                    blurDp = blur,
                    scrimAlpha = scrim,
                    borderAlpha = if (a < 0.94f) 0.24f else 0.13f,
                    sheenAlpha = if (a < 0.94f) 0.10f else 0f,
                )
            }
        }
    }

    internal fun normalized() = copy(
        fontPercent = fontPercent.roundStep(90, 115, 5),
        speedPercent = speedPercent.roundStep(60, 160, 10),
        focusPercent = focusPercent.coerceIn(100, 105),
        homeRotateSeconds = homeRotateSeconds.roundStep(5, 30, 5),
        libraryColumns = if (libraryColumns == 0) 0 else libraryColumns.coerceIn(4, 8),
        homeColumns = if (homeColumns == 0) 0 else homeColumns.coerceIn(5, 9),
        overlayOpacityPercent = overlayOpacityPercent.roundStep(55, 100, 5),
        overlayBlurDp = overlayBlurDp.roundStep(0, 24, 2),
        photoColumns = photoColumns.coerceIn(2, 6),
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
            themeMode = themeMode,
            focusAccent = focusAccent,
            photoColumns = photoColumns,
            photoViewMode = photoViewMode,
            buttonStyle = buttonStyle,
            homeMediaSource = homeMediaSource,
            libraryMediaSource = libraryMediaSource,
            backdropTheme = backdropTheme,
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
            .putString(OVERLAY_STYLE, overlayStyle.key)
            .putInt(OVERLAY_OPACITY, overlayOpacityPercent)
            .putInt(OVERLAY_BLUR_DP, overlayBlurDp)
            .putString(THEME_MODE, themeMode.key)
            .putString(FOCUS_ACCENT, focusAccent.key)
            .putString(BACKDROP_SCRIM_MODE, backdropScrimMode.key)
            .putString(BACKDROP_BLUR_MODE, backdropBlurMode.key)
            .putInt(PHOTO_COLUMNS, photoColumns)
            .putString(PHOTO_VIEW_MODE, photoViewMode.key)
            .putString(BUTTON_STYLE, buttonStyle.key)
            .putString(HOME_MEDIA_SOURCE, homeMediaSource.key)
            .putString(LIBRARY_MEDIA_SOURCE, libraryMediaSource.key)
            .putString(BACKDROP_THEME, backdropTheme.key)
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
        private const val OVERLAY_STYLE = "ui_overlay_style"
        private const val OVERLAY_OPACITY = "ui_overlay_opacity"
        private const val OVERLAY_BLUR_DP = "ui_overlay_blur_dp"
        private const val THEME_MODE = "ui_theme_mode"
        private const val FOCUS_ACCENT = "ui_focus_accent"
        private const val BACKDROP_SCRIM_MODE = "ui_backdrop_scrim_mode"
        private const val BACKDROP_BLUR_MODE = "ui_backdrop_blur_mode"
        private const val PHOTO_COLUMNS = "ui_photo_columns"
        private const val PHOTO_VIEW_MODE = "ui_photo_view_mode"
        private const val BUTTON_STYLE = "ui_button_style"
        private const val HOME_MEDIA_SOURCE = "ui_home_media_source"
        private const val LIBRARY_MEDIA_SOURCE = "ui_library_media_source"
        private const val BACKDROP_THEME = "ui_backdrop_theme"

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
                overlayStyle = TvOverlayStyle.entries.find { it.key == values[OVERLAY_STYLE] }
                    ?: defaults.overlayStyle,
                overlayOpacityPercent = values[OVERLAY_OPACITY] as? Int ?: defaults.overlayOpacityPercent,
                overlayBlurDp = values[OVERLAY_BLUR_DP] as? Int ?: defaults.overlayBlurDp,
                themeMode = TvThemeMode.entries.find { it.key == values[THEME_MODE] }
                    ?: defaults.themeMode,
                focusAccent = when (values[FOCUS_ACCENT] as? String) {
                    "mint", "coral" -> TvFocusAccent.MINT
                    "moon", "pure" -> TvFocusAccent.MOON
                    "mist", "ice" -> TvFocusAccent.MIST
                    "jade" -> TvFocusAccent.JADE
                    "wisteria", "champagne", "amber" -> TvFocusAccent.WISTERIA
                    else -> defaults.focusAccent
                },
                backdropScrimMode = TvBackdropScrimMode.entries.find { it.key == values[BACKDROP_SCRIM_MODE] }
                    ?: defaults.backdropScrimMode,
                backdropBlurMode = TvBackdropBlurMode.entries.find { it.key == values[BACKDROP_BLUR_MODE] }
                    ?: defaults.backdropBlurMode,
                photoColumns = values[PHOTO_COLUMNS] as? Int ?: defaults.photoColumns,
                photoViewMode = TvPhotoViewMode.entries.find { it.key == values[PHOTO_VIEW_MODE] }
                    ?: defaults.photoViewMode,
                buttonStyle = TvButtonStyle.entries.find { it.key == values[BUTTON_STYLE] }
                    ?: defaults.buttonStyle,
                homeMediaSource = TvMediaSource.entries.find { it.key == values[HOME_MEDIA_SOURCE] }
                    ?: defaults.homeMediaSource,
                libraryMediaSource = TvMediaSource.entries.find { it.key == values[LIBRARY_MEDIA_SOURCE] }
                    ?: defaults.libraryMediaSource,
                backdropTheme = TvBackdropTheme.entries.find { it.key == values[BACKDROP_THEME] }
                    ?: defaults.backdropTheme,
            ).normalized()
        }
    }
}

private fun Int.roundStep(min: Int, max: Int, step: Int): Int =
    min + (coerceIn(min, max) - min + step / 2) / step * step
