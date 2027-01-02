package io.github.kkwans.nasfilebrowser.data

import android.content.Context
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import dev.chrisbanes.haze.blur.HazeBlurStyle
import dev.chrisbanes.haze.blur.HazeColorEffect
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

internal enum class FilewayNavBarStyle(
    val id: String,
    val label: String,
    val subtitle: String,
) {
    FLOATING_PILL("floating_pill", "独立悬浮条", "悬浮磨砂胶囊"),
    CLASSIC_BAR("classic_bar", "传统底部一体", "贴底全宽导航");

    companion object {
        fun fromId(id: String?): FilewayNavBarStyle =
            entries.firstOrNull { it.id == id } ?: FLOATING_PILL
    }
}

internal enum class FilewayGlassStyle(
    val id: String,
    val label: String,
) {
    LIQUID("liquid", "液态磨砂"),
    SOFT("soft", "柔和雾面"),
    SOLID("solid", "纯色");

    companion object {
        fun fromId(id: String?): FilewayGlassStyle =
            entries.firstOrNull { it.id == id } ?: LIQUID
    }
}

internal data class NavBarAppearanceState(
    val navBarStyle: FilewayNavBarStyle = FilewayNavBarStyle.FLOATING_PILL,
    val glassStyle: FilewayGlassStyle = FilewayGlassStyle.LIQUID,
    val customOpacity: Int = -1,
    val customBlur: Int = -1,
)

internal data class FilewayGlassSpec(
    val blurEnabled: Boolean,
    val blurRadius: Dp,
    val noiseFactor: Float,
    val tintColor: Color,
    val fallbackColor: Color,
    val borderColor: Color,
    val borderWidth: Dp = 0.75.dp,
)

internal object FilewayGlassConfig {
    const val MIN_OPACITY = 25
    const val MAX_OPACITY = 95
    const val MIN_BLUR_DP = 4
    const val MAX_BLUR_DP = 36

    fun defaultOpacityPercent(style: FilewayGlassStyle, isDark: Boolean): Int = when (style) {
        FilewayGlassStyle.LIQUID -> if (isDark) 48 else 56
        FilewayGlassStyle.SOFT -> if (isDark) 68 else 74
        FilewayGlassStyle.SOLID -> 100
    }

    fun defaultBlurDp(style: FilewayGlassStyle): Int = when (style) {
        FilewayGlassStyle.LIQUID -> 28
        FilewayGlassStyle.SOFT -> 14
        FilewayGlassStyle.SOLID -> 0
    }

    fun effectiveOpacityPercent(style: FilewayGlassStyle, isDark: Boolean, customOpacity: Int): Int {
        if (style == FilewayGlassStyle.SOLID) return 100
        return if (customOpacity in MIN_OPACITY..MAX_OPACITY) customOpacity else defaultOpacityPercent(style, isDark)
    }

    fun effectiveBlurDp(style: FilewayGlassStyle, customBlur: Int): Int {
        if (style == FilewayGlassStyle.SOLID) return 0
        return if (customBlur in MIN_BLUR_DP..MAX_BLUR_DP) customBlur else defaultBlurDp(style)
    }

    fun specFor(
        style: FilewayGlassStyle,
        surfaceColor: Color,
        outlineColor: Color,
        isDark: Boolean,
        customOpacity: Int = -1,
        customBlur: Int = -1,
    ): FilewayGlassSpec {
        if (style == FilewayGlassStyle.SOLID) {
            return FilewayGlassSpec(
                blurEnabled = false,
                blurRadius = 0.dp,
                noiseFactor = 0f,
                tintColor = surfaceColor,
                fallbackColor = surfaceColor,
                borderColor = outlineColor.copy(alpha = if (isDark) 0.42f else 0.35f),
                borderWidth = 0.75.dp,
            )
        }
        val isLiquid = style == FilewayGlassStyle.LIQUID
        val tintAlpha = (effectiveOpacityPercent(style, isDark, customOpacity) / 100f)
            .coerceIn(MIN_OPACITY / 100f, MAX_OPACITY / 100f)
        val blurRadius = effectiveBlurDp(style, customBlur).dp
        val borderColor = if (isDark) {
            Color.White.copy(alpha = 0.16f)
        } else {
            Color(0xFF0F172A).copy(alpha = 0.09f)
        }
        return FilewayGlassSpec(
            blurEnabled = true,
            blurRadius = blurRadius,
            noiseFactor = if (isLiquid) 0.032f else 0f,
            tintColor = surfaceColor.copy(alpha = tintAlpha),
            fallbackColor = surfaceColor.copy(alpha = (tintAlpha + 0.22f).coerceAtMost(0.94f)),
            borderColor = borderColor,
            borderWidth = 0.75.dp,
        )
    }

    fun toHazeBlurStyle(spec: FilewayGlassSpec): HazeBlurStyle = HazeBlurStyle {
        blurRadius(spec.blurRadius)
        noiseFactor(spec.noiseFactor)
        backgroundColor(if (spec.blurEnabled) Color.Transparent else spec.fallbackColor)
        colorEffects(listOf(HazeColorEffect.tint(spec.tintColor)))
        fallbackColorEffect(HazeColorEffect.tint(spec.fallbackColor))
    }
}

internal object NavBarAppearancePreference {
    private const val PREFS_NAME = "fileway-nav-appearance"
    private const val KEY_NAV_STYLE = "nav_bar_style"
    private const val KEY_GLASS_STYLE = "glass_style"
    private const val KEY_CUSTOM_OPACITY = "glass_custom_opacity"
    private const val KEY_CUSTOM_BLUR = "glass_custom_blur"

    @Volatile private var loaded = false
    private val stateFlow = MutableStateFlow(NavBarAppearanceState())

    fun observe(context: Context): StateFlow<NavBarAppearanceState> {
        ensureLoaded(context)
        return stateFlow.asStateFlow()
    }

    fun setNavBarStyle(context: Context, style: FilewayNavBarStyle) {
        update(context) { it.copy(navBarStyle = style) }
    }

    fun setGlassStyle(context: Context, style: FilewayGlassStyle) {
        update(context) { it.copy(glassStyle = style) }
    }

    fun setCustomOpacity(context: Context, opacityPercent: Int) {
        val clamped = opacityPercent.coerceIn(FilewayGlassConfig.MIN_OPACITY, FilewayGlassConfig.MAX_OPACITY)
        update(context) { it.copy(customOpacity = clamped) }
    }

    fun setCustomBlur(context: Context, blurDp: Int) {
        val clamped = blurDp.coerceIn(FilewayGlassConfig.MIN_BLUR_DP, FilewayGlassConfig.MAX_BLUR_DP)
        update(context) { it.copy(customBlur = clamped) }
    }

    fun resetCustomParams(context: Context) {
        update(context) { it.copy(customOpacity = -1, customBlur = -1) }
    }

    private fun update(context: Context, transform: (NavBarAppearanceState) -> NavBarAppearanceState) {
        ensureLoaded(context)
        val next = transform(stateFlow.value)
        stateFlow.value = next
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_NAV_STYLE, next.navBarStyle.id)
            .putString(KEY_GLASS_STYLE, next.glassStyle.id)
            .putInt(KEY_CUSTOM_OPACITY, next.customOpacity)
            .putInt(KEY_CUSTOM_BLUR, next.customBlur)
            .apply()
    }

    private fun ensureLoaded(context: Context) {
        if (loaded) return
        synchronized(this) {
            if (loaded) return
            val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            stateFlow.value = NavBarAppearanceState(
                navBarStyle = FilewayNavBarStyle.fromId(prefs.getString(KEY_NAV_STYLE, null)),
                glassStyle = FilewayGlassStyle.fromId(prefs.getString(KEY_GLASS_STYLE, null)),
                customOpacity = prefs.getInt(KEY_CUSTOM_OPACITY, -1),
                customBlur = prefs.getInt(KEY_CUSTOM_BLUR, -1),
            )
            loaded = true
        }
    }
}
