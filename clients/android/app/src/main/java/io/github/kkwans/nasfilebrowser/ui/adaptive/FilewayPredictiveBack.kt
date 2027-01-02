package io.github.kkwans.nasfilebrowser.ui.adaptive

import android.content.Context
import androidx.activity.BackEventCompat
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.rememberUpdatedState
import io.github.kkwans.nasfilebrowser.ui.LocalFilewayPageActive
import io.github.kkwans.nasfilebrowser.ui.designsystem.LocalFilewayReducedMotion
import androidx.activity.compose.PredictiveBackHandler
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/**
 * CompositionLocal indicating whether predictive-back gesture animations are enabled.
 */
val LocalPredictiveBackEnabled = staticCompositionLocalOf { true }

/**
 * Persisted user preference for predictive-back gesture animations (enabled by default).
 */
internal object PredictiveBackPreferences {
    private const val PREFS_NAME = "fileway-predictive-back"
    private const val KEY_ENABLED = "pref_predictive_back_enabled"

    @Volatile
    private var loaded = false
    private val _enabled = MutableStateFlow(true)

    fun observe(context: Context): StateFlow<Boolean> {
        ensureLoaded(context)
        return _enabled.asStateFlow()
    }

    fun current(context: Context): Boolean {
        ensureLoaded(context)
        return _enabled.value
    }

    fun setEnabled(context: Context, enabled: Boolean) {
        ensureLoaded(context)
        if (_enabled.value == enabled) return
        _enabled.value = enabled
        context.applicationContext
            .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putBoolean(KEY_ENABLED, enabled)
            .apply()
    }

    private fun ensureLoaded(context: Context) {
        if (loaded) return
        synchronized(this) {
            if (loaded) return
            val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            _enabled.value = prefs.getBoolean(KEY_ENABLED, true)
            loaded = true
        }
    }
}

/** One motion owner per screen or window. Descendant actions share the visible
 * surface, but only the most recently enabled dispatcher callback consumes back. */
internal class FilewayBackMotion {
    val progress = Animatable(0f)
    var edge by mutableIntStateOf(BackEventCompat.EDGE_LEFT)
    var owner by androidx.compose.runtime.mutableStateOf<Any?>(null)
    var committed by androidx.compose.runtime.mutableStateOf(false)
}

private val LocalMotion = staticCompositionLocalOf<FilewayBackMotion?> { null }

internal fun Modifier.filewayBackMotion(
    motion: FilewayBackMotion,
    panel: Boolean = false,
    bottom: Boolean = false,
): Modifier = graphicsLayer {
    val fraction = motion.progress.value.coerceIn(0f, 1f)
    val scale = 1f - (if (panel) 0.05f else 0.07f) * fraction
    scaleX = scale
    scaleY = scale
    translationX = if (panel) 0f else (if (motion.edge == BackEventCompat.EDGE_RIGHT) -1 else 1) * fraction * 36.dp.toPx()
    translationY = if (bottom) 40.dp.toPx() * fraction else 0f
    alpha = if (panel) 1f - 0.18f * fraction else 1f
    clip = !panel && fraction > 0f
    if (clip) shape = RoundedCornerShape((24f * fraction).dp)
    if (!panel && fraction > 0f) shadowElevation = (16f * fraction).dp.toPx()
}

@Composable
internal fun FilewayBackHandler(
    enabled: Boolean = true,
    motion: FilewayBackMotion? = LocalMotion.current,
    animate: Boolean = true,
    onBack: () -> Unit,
) {
    val active = enabled && LocalFilewayPageActive.current
    val stillActive by rememberUpdatedState(active)
    val callback by rememberUpdatedState(onBack)
    val useMotion = LocalPredictiveBackEnabled.current && !LocalFilewayReducedMotion.current && animate && motion != null
    val token = remember { Any() }
    val scope = rememberCoroutineScope()
    PredictiveBackHandler(enabled = active) { events ->
        val target = motion?.takeIf { useMotion && android.animation.ValueAnimator.areAnimatorsEnabled() }
        var started = false
        var completed = false
        try {
            events.collect { event ->
                if (target != null && stillActive) {
                    started = true
                    target.committed = false
                    target.owner = token
                    target.edge = event.swipeEdge
                    target.progress.snapTo(event.progress.coerceIn(0f, 1f))
                }
            }
            if (stillActive) {
                completed = true
                if (target != null && started) target.committed = true
                callback()
            }
        } finally {
            // Only spring back to 0 when the gesture was cancelled; never snap back on a committed exit.
            if (target != null && started && !completed && target.owner === token) {
                scope.launch {
                    if (target.owner === token && !target.committed) target.progress.animateTo(0f, spring(
                        dampingRatio = Spring.DampingRatioNoBouncy, stiffness = Spring.StiffnessMedium,
                    ))
                }
            }
        }
    }
    // A child can disappear on completion while its parent remains composed.
    androidx.compose.runtime.DisposableEffect(motion, token) {
        onDispose {
            if (motion != null && motion.owner === token) {
                motion.owner = null
            }
        }
    }
}

@Composable
internal fun FilewayBackHost(
    modifier: Modifier = Modifier,
    active: Boolean = true,
    content: @Composable () -> Unit,
) {
    val motion = remember { FilewayBackMotion() }
    LaunchedEffect(active) {
        if (active && motion.committed) {
            motion.committed = false
            motion.progress.snapTo(0f)
        }
    }
    LaunchedEffect(active, motion.owner) {
        if (!motion.committed && (!active || motion.owner == null)) {
            motion.progress.snapTo(0f)
        }
    }
    CompositionLocalProvider(LocalMotion provides motion, LocalFilewayPageActive provides active) {
        Box(modifier.fillMaxSize().filewayBackMotion(motion)) { content() }
    }
}

@Composable
fun FilewayPredictiveBackContainer(
    enabled: Boolean = LocalPredictiveBackEnabled.current,
    active: Boolean = true,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    // A background alone is not a hit target. Occupy otherwise empty overlay
    // space without consuming events from child controls or gestures.
    val surface = modifier.pointerInput(Unit) {
        awaitPointerEventScope { while (true) awaitPointerEvent() }
    }.then(if (active) Modifier else Modifier.clearAndSetSemantics {})
    FilewayBackHost(surface, active) {
        FilewayBackHandler(animate = enabled, onBack = onBack)
        content()
    }
}
