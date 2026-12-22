package io.github.kkwans.nasfilebrowser.data

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlin.math.abs
import kotlin.math.round

/** Independent text scale layered on top of the system font scale. */
internal object AppFontScalePreference {
    const val MIN = 0.90f
    const val MAX = 1.30f
    const val DEFAULT = 1.00f
    const val STEP = 0.05f
    private const val KEY = "font_scale"
    private var active: MutableStateFlow<Float>? = null

    private fun preferences(context: Context) =
        context.applicationContext.getSharedPreferences("fileway_appearance", Context.MODE_PRIVATE)

    fun normalize(value: Float): Float {
        if (!value.isFinite()) return DEFAULT
        val clamped = value.coerceIn(MIN, MAX)
        val snapped = round(clamped / STEP) * STEP
        val rounded = round(snapped * 100f) / 100f
        return if (abs(rounded - DEFAULT) < 0.005f) DEFAULT else rounded.coerceIn(MIN, MAX)
    }

    fun label(scale: Float): String = "${round(normalize(scale) * 100f).toInt()}%"

    @Synchronized
    fun observe(context: Context): StateFlow<Float> {
        val state = active ?: MutableStateFlow(
            normalize((preferences(context).all[KEY] as? Number)?.toFloat() ?: DEFAULT)
        ).also { active = it }
        return state.asStateFlow()
    }

    @Synchronized
    fun set(context: Context, scale: Float) {
        val normalized = normalize(scale)
        val editor = preferences(context).edit()
        if (normalized == DEFAULT) editor.remove(KEY) else editor.putFloat(KEY, normalized)
        editor.apply()
        active?.value = normalized
    }
}

/** App-level opt-in to disable decorative transitions, spring bounces and live ambient shaders. */
internal object ReducedMotionPreference {
    private const val KEY = "reduced_motion"
    private var active: MutableStateFlow<Boolean>? = null

    private fun preferences(context: Context) =
        context.applicationContext.getSharedPreferences("fileway_appearance", Context.MODE_PRIVATE)

    @Synchronized
    fun observe(context: Context): StateFlow<Boolean> {
        val state = active ?: MutableStateFlow(preferences(context).getBoolean(KEY, false))
            .also { active = it }
        return state.asStateFlow()
    }

    @Synchronized
    fun set(context: Context, enabled: Boolean) {
        val editor = preferences(context).edit()
        if (!enabled) editor.remove(KEY) else editor.putBoolean(KEY, true)
        editor.apply()
        active?.value = enabled
    }
}
