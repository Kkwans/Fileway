package io.github.kkwans.nasfilebrowser.data

import android.content.Context
import io.github.kkwans.fileway.design.R as Art
import io.github.kkwans.nasfilebrowser.R
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** User-selectable bottom/rail navigation icon style for the Media Center tab. Ordered A >= D > B > C. */
enum class MediaTabIconStyle(
    val id: String,
    val label: String,
    val drawableRes: Int,
) {
    CLAPPERBOARD("clapperboard", "场记板", Art.drawable.fileway_ic_movie),
    THEATER_SCREEN("theater", "影院宽屏", R.drawable.ic_nav_media_cinema),
    FILM_REEL("film_reel", "胶片卷盘", R.drawable.media_ic_film_reel),
    FILM_PLAY("film_play", "胶片播放", R.drawable.ic_nav_media_film_play);

    companion object {
        val DEFAULT = CLAPPERBOARD

        fun fromId(raw: String?): MediaTabIconStyle =
            entries.firstOrNull { it.id == raw } ?: DEFAULT
    }
}

object MediaTabIconPreference {
    private const val PREFS_NAME = "fileway-appearance"
    private const val KEY_MEDIA_TAB_ICON = "pref_media_tab_icon"

    @Volatile
    private var loaded = false
    private val _style = MutableStateFlow(MediaTabIconStyle.DEFAULT)

    fun observe(context: Context): StateFlow<MediaTabIconStyle> {
        ensureLoaded(context)
        return _style.asStateFlow()
    }

    fun current(context: Context): MediaTabIconStyle {
        ensureLoaded(context)
        return _style.value
    }

    fun set(context: Context, style: MediaTabIconStyle) {
        ensureLoaded(context)
        if (_style.value == style) return
        _style.value = style
        context.applicationContext
            .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_MEDIA_TAB_ICON, style.id)
            .apply()
    }

    private fun ensureLoaded(context: Context) {
        if (loaded) return
        synchronized(this) {
            if (loaded) return
            val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            _style.value = MediaTabIconStyle.fromId(prefs.getString(KEY_MEDIA_TAB_ICON, null))
            loaded = true
        }
    }
}
