package io.github.kkwans.nasfilebrowser.ui

import android.content.Context
import android.os.Build
import android.os.Vibrator
import android.view.HapticFeedbackConstants
import android.view.View

internal enum class TvRemoteStrength(val label: String) {
    LIGHT("轻触"), STANDARD("标准"), STRONG("明显"),
}

internal class TvRemoteHaptics private constructor(context: Context) {
    companion object {
        @Volatile private var instance: TvRemoteHaptics? = null

        fun get(context: Context): TvRemoteHaptics = instance ?: synchronized(this) {
            instance ?: TvRemoteHaptics(context.applicationContext).also { instance = it }
        }
    }

    @Suppress("DEPRECATION")
    val adjustable by lazy {
        Build.VERSION.SDK_INT >= 30 &&
            context.getSystemService(Vibrator::class.java)?.hasAmplitudeControl() == true
    }

    private val prefs = context.getSharedPreferences("tv_remote_feedback", Context.MODE_PRIVATE)
    var enabled: Boolean
        get() = prefs.getBoolean("enabled", true)
        set(value) { prefs.edit().putBoolean("enabled", value).apply() }
    var strength: TvRemoteStrength
        get() {
            val name = prefs.getString("strength", null)
            return TvRemoteStrength.entries.find { it.name == name } ?: TvRemoteStrength.STANDARD
        }
        set(value) { prefs.edit().putString("strength", value.name).apply() }
}

internal fun View.tvRemoteHaptic(constant: Int): Boolean {
    val settings = TvRemoteHaptics.get(context)
    if (!settings.enabled) return false
    val level = settings.strength
    // Use system effects exclusively. Android retains control of feedback policy and intensity.
    val effect = when {
        level == TvRemoteStrength.STANDARD || Build.VERSION.SDK_INT < 30 -> constant
        !settings.adjustable -> constant
        level == TvRemoteStrength.LIGHT -> HapticFeedbackConstants.CLOCK_TICK
        else -> HapticFeedbackConstants.CONFIRM
    }
    return performHapticFeedback(effect)
}
