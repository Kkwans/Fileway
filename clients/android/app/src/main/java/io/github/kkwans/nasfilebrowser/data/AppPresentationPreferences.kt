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

enum class ToastPosition(val label: String) {
    BOTTOM("底部"),
    TOP("顶部"),
}

data class ToastPreferencesConfig(
    val position: ToastPosition = ToastPosition.BOTTOM,
    val normalDurationMs: Long = ToastPreferences.DEFAULT_NORMAL_MS,
    val alertDurationMs: Long = ToastPreferences.DEFAULT_ALERT_MS,
    val importantDurationMs: Long = ToastPreferences.DEFAULT_IMPORTANT_MS,
)

/** Per-category toast duration and placement preferences. */
internal object ToastPreferences {
    const val MIN_NORMAL_MS = 1_500L
    const val MAX_NORMAL_MS = 6_000L
    const val DEFAULT_NORMAL_MS = 2_500L

    const val MIN_ALERT_MS = 2_500L
    const val MAX_ALERT_MS = 10_000L
    const val DEFAULT_ALERT_MS = 4_500L

    const val MIN_IMPORTANT_MS = 3_000L
    const val MAX_IMPORTANT_MS = 12_000L
    const val DEFAULT_IMPORTANT_MS = 6_000L

    private const val KEY_POSITION = "toast_position"
    private const val KEY_NORMAL_MS = "toast_normal_ms"
    private const val KEY_ALERT_MS = "toast_alert_ms"
    private const val KEY_IMPORTANT_MS = "toast_important_ms"
    private var active: MutableStateFlow<ToastPreferencesConfig>? = null

    private fun preferences(context: Context) =
        context.applicationContext.getSharedPreferences("fileway_appearance", Context.MODE_PRIVATE)

    fun normalizeMs(value: Long, min: Long, max: Long): Long =
        ((round(value.coerceIn(min, max) / 500.0) * 500.0).toLong()).coerceIn(min, max)

    private fun read(context: Context): ToastPreferencesConfig {
        val prefs = preferences(context)
        val pos = if (prefs.getString(KEY_POSITION, null) == ToastPosition.TOP.name) {
            ToastPosition.TOP
        } else {
            ToastPosition.BOTTOM
        }
        return ToastPreferencesConfig(
            position = pos,
            normalDurationMs = normalizeMs(prefs.getLong(KEY_NORMAL_MS, DEFAULT_NORMAL_MS), MIN_NORMAL_MS, MAX_NORMAL_MS),
            alertDurationMs = normalizeMs(prefs.getLong(KEY_ALERT_MS, DEFAULT_ALERT_MS), MIN_ALERT_MS, MAX_ALERT_MS),
            importantDurationMs = normalizeMs(prefs.getLong(KEY_IMPORTANT_MS, DEFAULT_IMPORTANT_MS), MIN_IMPORTANT_MS, MAX_IMPORTANT_MS),
        )
    }

    @Synchronized
    fun observe(context: Context): StateFlow<ToastPreferencesConfig> {
        val state = active ?: MutableStateFlow(read(context)).also { active = it }
        return state.asStateFlow()
    }

    @Synchronized
    fun setPosition(context: Context, position: ToastPosition) {
        preferences(context).edit().putString(KEY_POSITION, position.name).apply()
        val current = active?.value ?: read(context)
        active?.value = current.copy(position = position)
    }

    @Synchronized
    fun setNormalDurationMs(context: Context, durationMs: Long) {
        val value = normalizeMs(durationMs, MIN_NORMAL_MS, MAX_NORMAL_MS)
        preferences(context).edit().putLong(KEY_NORMAL_MS, value).apply()
        val current = active?.value ?: read(context)
        active?.value = current.copy(normalDurationMs = value)
    }

    @Synchronized
    fun setAlertDurationMs(context: Context, durationMs: Long) {
        val value = normalizeMs(durationMs, MIN_ALERT_MS, MAX_ALERT_MS)
        preferences(context).edit().putLong(KEY_ALERT_MS, value).apply()
        val current = active?.value ?: read(context)
        active?.value = current.copy(alertDurationMs = value)
    }

    @Synchronized
    fun setImportantDurationMs(context: Context, durationMs: Long) {
        val value = normalizeMs(durationMs, MIN_IMPORTANT_MS, MAX_IMPORTANT_MS)
        preferences(context).edit().putLong(KEY_IMPORTANT_MS, value).apply()
        val current = active?.value ?: read(context)
        active?.value = current.copy(importantDurationMs = value)
    }

    @Synchronized
    fun reset(context: Context) {
        preferences(context).edit()
            .remove(KEY_POSITION)
            .remove(KEY_NORMAL_MS)
            .remove(KEY_ALERT_MS)
            .remove(KEY_IMPORTANT_MS)
            .apply()
        active?.value = ToastPreferencesConfig()
    }
}
