package io.github.kkwans.nasfilebrowser.data

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Keys survive label changes and do not depend on the order of the options. */
internal enum class AppSkin(val key: String, val label: String) {
    BLUE("blue", "栖卷蓝"),
    TUNDRA("tundra", "苔原"),
    TERRACOTTA("terracotta", "赤陶"),
    DUSK("dusk", "暮紫");

    companion object {
        fun fromKey(key: String?): AppSkin = entries.firstOrNull { it.key == key } ?: BLUE
    }
}

/** Device-wide presentation only, independent of Room's AppTheme and per-feature settings. */
internal object AppSkinPreference {
    private const val KEY = "skin"
    private var active: MutableStateFlow<AppSkin>? = null

    private fun preferences(context: Context) =
        context.applicationContext.getSharedPreferences("fileway_appearance", Context.MODE_PRIVATE)

    @Synchronized
    fun observe(context: Context): StateFlow<AppSkin> {
        val state = active ?: MutableStateFlow(AppSkin.fromKey(preferences(context).all[KEY] as? String))
            .also { active = it }
        return state.asStateFlow()
    }

    @Synchronized
    fun set(context: Context, skin: AppSkin) {
        val editor = preferences(context).edit()
        if (skin == AppSkin.BLUE) editor.remove(KEY) else editor.putString(KEY, skin.key)
        editor.apply()
        active?.value = skin
    }
}
