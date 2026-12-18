package io.github.kkwans.fileway.tv

import android.app.ActivityManager
import android.database.ContentObserver
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.FrameMetrics
import android.view.Window
import androidx.activity.compose.LocalActivity
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.currentStateAsState
import kotlin.math.roundToInt

internal class TvMotionPolicy(
    display: TvDisplayPreferences = TvDisplayPreferences(),
    systemEnabled: Boolean = true,
    autoLite: Boolean = false,
    val onInteraction: () -> Unit = {},
) {
    private val prefs = display.normalized()
    val reduced = !systemEnabled || prefs.motionMode == TvMotionMode.REDUCED
    val lite = reduced || prefs.motionMode == TvMotionMode.SMOOTH ||
        (prefs.motionMode == TvMotionMode.AUTO && autoLite)
    val focusScale = if (lite) 1f else prefs.focusPercent / 100f
    val fade = !lite && prefs.fadeBackground

    fun duration(ms: Int): Int = if (reduced || ms <= 0) 0 else
        (ms * (if (lite) 70f else 100f) / prefs.speedPercent).roundToInt().coerceAtLeast(1)
}

internal val LocalTvMotion = staticCompositionLocalOf { TvMotionPolicy() }

// Two busy windows to shed effects, four consistently healthy ones to bring them back.
// Windows are measured in rendered frames, so a slow remote never counts as jank.
internal class TvFrameHistory(initialLite: Boolean) {
    var lite = initialLite
        private set
    private var frames = 0
    private var slow = 0
    private var streak = 0

    fun record(durationNs: Long, budgetNs: Long) {
        if (durationNs <= 0 || budgetNs <= 0) return
        if (durationNs > budgetNs * 1.25) slow++
        if (++frames < 30) return
        val qualifies = if (lite) slow <= 2 else slow >= 9
        streak = if (qualifies) streak + 1 else 0
        if (streak >= (if (lite) 4 else 2)) {
            lite = !lite
            streak = 0
        }
        frames = 0
        slow = 0
    }
}

private class InteractionFrames(
    private val window: Window,
    initialLite: Boolean,
    private val update: (Boolean) -> Unit,
) : Window.OnFrameMetricsAvailableListener {
    private val history = TvFrameHistory(initialLite)
    private val handler = Handler(Looper.getMainLooper())
    private val timeout = Runnable { stop() }
    private var listening = false
    private var budgetNs = 0L

    fun start() {
        if (!listening) {
            val display = window.decorView.display ?: return
            if (!window.decorView.isHardwareAccelerated) return
            budgetNs = (1_000_000_000.0 / display.refreshRate.coerceIn(24f, 120f)).toLong()
            window.addOnFrameMetricsAvailableListener(this, handler)
            listening = true
        }
        handler.removeCallbacks(timeout)
        handler.postDelayed(timeout, 520L)
    }

    fun stop() {
        handler.removeCallbacks(timeout)
        if (listening) window.removeOnFrameMetricsAvailableListener(this)
        listening = false
    }

    override fun onFrameMetricsAvailable(window: Window, metrics: FrameMetrics, dropped: Int) {
        if (!listening || metrics.getMetric(FrameMetrics.FIRST_DRAW_FRAME) != 0L) return
        val previous = history.lite
        history.record(metrics.getMetric(FrameMetrics.TOTAL_DURATION), budgetNs)
        if (previous != history.lite) update(history.lite)
    }
}

@Composable
internal fun rememberTvMotion(display: TvDisplayPreferences, playing: Boolean): TvMotionPolicy {
    val context = LocalContext.current
    val resolver = context.contentResolver
    val window = LocalActivity.current?.window
    val resumed = LocalLifecycleOwner.current.lifecycle.currentStateAsState().value == Lifecycle.State.RESUMED
    val key = Settings.Global.ANIMATOR_DURATION_SCALE
    fun enabled() = Settings.Global.getFloat(resolver, key, 1f) > 0f
    var systemEnabled by remember(resolver) { mutableStateOf(enabled()) }
    DisposableEffect(resolver) {
        val observer = object : ContentObserver(Handler(Looper.getMainLooper())) {
            override fun onChange(selfChange: Boolean) { systemEnabled = enabled() }
        }
        resolver.registerContentObserver(Settings.Global.getUriFor(key), false, observer)
        systemEnabled = enabled()
        onDispose { resolver.unregisterContentObserver(observer) }
    }

    var autoLite by remember(context) {
        mutableStateOf(context.getSystemService(ActivityManager::class.java)?.isLowRamDevice == true)
    }
    val observe = resumed && !playing && systemEnabled && display.motionMode == TvMotionMode.AUTO
    val frames = remember(window, observe) {
        if (observe && window != null) InteractionFrames(window, autoLite) { autoLite = it } else null
    }
    DisposableEffect(frames) { onDispose { frames?.stop() } }
    return remember(display, systemEnabled, resumed, autoLite, frames) {
        TvMotionPolicy(display, systemEnabled && resumed, autoLite) { frames?.start() }
    }
}
