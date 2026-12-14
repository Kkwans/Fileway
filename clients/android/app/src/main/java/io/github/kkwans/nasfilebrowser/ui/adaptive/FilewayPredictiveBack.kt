package io.github.kkwans.nasfilebrowser.ui.adaptive

import android.content.Context
import androidx.activity.BackEventCompat
import androidx.activity.compose.BackHandler
import androidx.activity.compose.PredictiveBackHandler
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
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

/**
 * Container that intercepts system back gestures with Android predictive-back animations when
 * [enabled] is true, and falls back to standard immediate back handling when [enabled] is false.
 *
 * When idle (`progress == 0f`), no `graphicsLayer` scaling or clipping is applied so hardware
 * `SurfaceView` playback surfaces remain completely undisturbed.
 */
@Composable
fun FilewayPredictiveBackContainer(
    enabled: Boolean = LocalPredictiveBackEnabled.current,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    val progressAnim = remember { Animatable(0f) }
    var swipeEdge by remember { mutableIntStateOf(BackEventCompat.EDGE_LEFT) }
    val scope = rememberCoroutineScope()

    LaunchedEffect(enabled) {
        if (!enabled && progressAnim.value != 0f) {
            progressAnim.snapTo(0f)
        }
    }

    PredictiveBackHandler(enabled = enabled) { progressFlow ->
        try {
            progressFlow.collect { backEvent ->
                swipeEdge = backEvent.swipeEdge
                progressAnim.snapTo(backEvent.progress.coerceIn(0f, 1f))
            }
            onBack()
            scope.launch {
                progressAnim.animateTo(
                    targetValue = 0f,
                    animationSpec = spring(
                        dampingRatio = Spring.DampingRatioNoBouncy,
                        stiffness = Spring.StiffnessMediumLow,
                    ),
                )
            }
        } catch (_: CancellationException) {
            scope.launch {
                progressAnim.animateTo(
                    targetValue = 0f,
                    animationSpec = spring(
                        dampingRatio = Spring.DampingRatioNoBouncy,
                        stiffness = Spring.StiffnessMediumLow,
                    ),
                )
            }
        }
    }

    BackHandler(enabled = !enabled) {
        onBack()
    }

    val progress = progressAnim.value.coerceIn(0f, 1f)
    Box(modifier = modifier.fillMaxSize()) {
        if (progress > 0.001f) {
            Box(
                Modifier
                    .fillMaxSize()
                    .background(Color.Black.copy(alpha = (0.32f * (1f - progress * 0.55f)).coerceIn(0f, 0.32f))),
            )
        }
        val contentModifier = if (progress > 0.001f) {
            val direction = when (swipeEdge) {
                BackEventCompat.EDGE_LEFT -> 1f
                BackEventCompat.EDGE_RIGHT -> -1f
                else -> 0f
            }
            Modifier
                .fillMaxSize()
                .graphicsLayer {
                    val scale = 1f - 0.10f * progress
                    scaleX = scale
                    scaleY = scale
                    translationX = direction * progress * 32.dp.toPx()
                    shape = RoundedCornerShape((24f * progress).dp)
                    clip = true
                }
        } else {
            Modifier.fillMaxSize()
        }
        Box(modifier = contentModifier) {
            content()
        }
    }
}
