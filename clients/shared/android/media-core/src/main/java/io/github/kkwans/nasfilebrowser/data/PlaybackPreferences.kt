package io.github.kkwans.nasfilebrowser.data

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

enum class TextSubtitleArea { PICTURE, STAGE }
enum class PlayerLevelLayout { VERTICAL, HORIZONTAL }
enum class HdrDisplayPolicy { SYSTEM, STABLE_HDR, SDR }
data class HdrDisplaySettings(val policy: HdrDisplayPolicy, val headroom: Float, val brightnessLock: Boolean)

data class TextSubtitleAppearance(val scale: Float = 1f, val bottomPadding: Float = .08f,
    val area: TextSubtitleArea = TextSubtitleArea.PICTURE, val backgroundOpacity: Float = 0f,
    val fontKey: String = "subtitle-default", val verticalOffset: Float = 0f) {
    init {
        require(scale.isFinite() && scale in .5f..2f && bottomPadding.isFinite() && bottomPadding in 0f.. .4f)
        require(backgroundOpacity.isFinite() && backgroundOpacity in 0f..1f && fontKey.isNotBlank())
        require(verticalOffset.isFinite() && verticalOffset in -1f..1f)
    }
}

enum class VideoDecodePolicy(val label: String) {
    AUTO("自动：硬件优先"), HARDWARE("仅硬件"), SOFTWARE("软件")
}

enum class PlayerHudMode(val label: String) {
    OFF("关闭"), WITH_CONTROLS("跟随控件"), ALWAYS("常驻画面")
}

enum class PlayerHudCorner(val label: String) {
    TOP_START("左上角"), TOP_END("右上角")
}

enum class PlayerTimeReadoutKind(val label: String) {
    SYSTEM_TIME("系统时间"), PLAYBACK_PROGRESS("播放进度")
}

data class PlayerHudSettings(
    val speedMode: PlayerHudMode = PlayerHudMode.WITH_CONTROLS,
    val speedCorner: PlayerHudCorner = PlayerHudCorner.TOP_END,
    val clockMode: PlayerHudMode = PlayerHudMode.OFF,
    val clockCorner: PlayerHudCorner = PlayerHudCorner.TOP_START,
    val timeKind: PlayerTimeReadoutKind = PlayerTimeReadoutKind.SYSTEM_TIME,
    val bottomProgressBar: Boolean = false,
)

fun formatPlaybackProgressReadout(positionMs: Long, durationMs: Long): String? {
    if (durationMs <= 0L) return null
    val posSec = positionMs.coerceIn(0L, durationMs) / 1000L
    val durSec = durationMs / 1000L
    val useHours = durSec >= 3600L
    fun fmt(sec: Long): String {
        val h = sec / 3600L
        val m = (sec % 3600L) / 60L
        val s = sec % 60L
        val mm = m.toString().padStart(2, '0')
        val ss = s.toString().padStart(2, '0')
        return if (useHours) "$h:$mm:$ss" else "$mm:$ss"
    }
    return "${fmt(posSec)} / ${fmt(durSec)}"
}

/** Device preference; no account, token or playback snapshot is stored here. */
class PlaybackPreferences(context: Context, defaultVideoDecodePolicy: VideoDecodePolicy = VideoDecodePolicy.AUTO) {
    private val prefs = context.getSharedPreferences("playback_preferences", Context.MODE_PRIVATE)
    private val layoutWrites = Mutex()
    private val layoutMutable = MutableStateFlow(PlayerLevelLayout.entries.firstOrNull { it.name == prefs.getString("level_layout", "VERTICAL") } ?: PlayerLevelLayout.VERTICAL)
    val levelLayout = layoutMutable.asStateFlow()
    suspend fun saveLevelLayout(value: PlayerLevelLayout) = layoutWrites.withLock {
        withContext(kotlinx.coroutines.NonCancellable + Dispatchers.IO) {
            check(prefs.edit().putString("level_layout", value.name).commit()) { "无法保存提示框位置" }
            layoutMutable.value = value
        }
    }
    private val hdrWrites = Mutex()
    private val hdrMutable = MutableStateFlow(HdrDisplayPolicy.entries.firstOrNull { it.name == prefs.getString("hdr_display", "SYSTEM") } ?: HdrDisplayPolicy.SYSTEM)
    val hdrDisplayPolicy = hdrMutable.asStateFlow()
    private val hdrHeadroomMutable = MutableStateFlow(prefs.getFloat("hdr_headroom", 2f).takeIf { it.isFinite() && it in 1.2f..6.0f } ?: 2f)
    val hdrHeadroom = hdrHeadroomMutable.asStateFlow()
    private var hdrBrightnessLockExplicit = prefs.getBoolean("hdr_brightness_lock_explicit", false)
    private val hdrBrightnessLockMutable = MutableStateFlow(if (hdrBrightnessLockExplicit)
        prefs.getBoolean("hdr_brightness_lock", false) else false)
    val hdrBrightnessLock = hdrBrightnessLockMutable.asStateFlow()
    private val hdrSettingsMutable = MutableStateFlow(HdrDisplaySettings(hdrMutable.value, hdrHeadroomMutable.value, hdrBrightnessLockMutable.value))
    val hdrDisplaySettings = hdrSettingsMutable.asStateFlow()

    // All HDR writes share one mutex and publish the composite state only
    // after the corresponding preferences commit has been acknowledged.
    private fun publishHdrSettings(value: HdrDisplaySettings) {
        hdrSettingsMutable.value = value
        hdrMutable.value = value.policy
        hdrHeadroomMutable.value = value.headroom
        hdrBrightnessLockMutable.value = value.brightnessLock
    }

    suspend fun saveHdrDisplayPolicy(value: HdrDisplayPolicy) = hdrWrites.withLock {
        withContext(kotlinx.coroutines.NonCancellable + Dispatchers.IO) {
            val current = hdrSettingsMutable.value
            // Never implicitly lock screen brightness when adjusting HDR policy/headroom.
            check(prefs.edit().putString("hdr_display", value.name).commit()) { "无法保存画面显示设置" }
            publishHdrSettings(current.copy(policy = value))
        }
    }
    suspend fun saveHdrHeadroom(value: Float) = hdrWrites.withLock {
        val clamped = value.coerceIn(1.2f, 6.0f)
        require(clamped.isFinite())
        withContext(kotlinx.coroutines.NonCancellable + Dispatchers.IO) {
            check(prefs.edit().putFloat("hdr_headroom", clamped).commit()) { "无法保存 HDR 显示余量" }
            publishHdrSettings(hdrSettingsMutable.value.copy(headroom = clamped))
        }
    }
    suspend fun saveHdrPolicyAndHeadroom(policy: HdrDisplayPolicy, headroom: Float) = hdrWrites.withLock {
        val clamped = headroom.coerceIn(1.2f, 6.0f)
        require(clamped.isFinite())
        withContext(kotlinx.coroutines.NonCancellable + Dispatchers.IO) {
            check(
                prefs.edit()
                    .putString("hdr_display", policy.name)
                    .putFloat("hdr_headroom", clamped)
                    .commit(),
            ) { "无法保存画面显示设置" }
            publishHdrSettings(hdrSettingsMutable.value.copy(policy = policy, headroom = clamped))
        }
    }
    suspend fun saveHdrBrightnessLock(value: Boolean) = hdrWrites.withLock {
        withContext(kotlinx.coroutines.NonCancellable + Dispatchers.IO) {
            check(prefs.edit().putBoolean("hdr_brightness_lock", value).putBoolean("hdr_brightness_lock_explicit", true).commit()) { "无法保存 HDR 亮度锁" }
            hdrBrightnessLockExplicit = true
            publishHdrSettings(hdrSettingsMutable.value.copy(brightnessLock = value))
        }
    }
    private val mutable = MutableStateFlow(prefs.getFloat("hold_rate", 3f).takeIf { it.isFinite() && it in .1f..5f } ?: 3f)
    val holdRate = mutable.asStateFlow()
    private val autoPipMutable = MutableStateFlow(prefs.getBoolean("auto_picture_in_picture", false))
    val autoPictureInPicture = autoPipMutable.asStateFlow()
    suspend fun saveAutoPictureInPicture(value: Boolean) = withContext(Dispatchers.IO) {
        check(prefs.edit().putBoolean("auto_picture_in_picture", value).commit()) { "无法保存画中画设置" }
        autoPipMutable.value = value
    }
    private val hudWrites = Mutex()
    private val hudMutable = MutableStateFlow(
        PlayerHudSettings(
            speedMode = PlayerHudMode.entries.firstOrNull { it.name == prefs.getString("hud_speed_mode", null) } ?: PlayerHudMode.WITH_CONTROLS,
            speedCorner = PlayerHudCorner.entries.firstOrNull { it.name == prefs.getString("hud_speed_corner", null) } ?: PlayerHudCorner.TOP_END,
            clockMode = PlayerHudMode.entries.firstOrNull { it.name == prefs.getString("hud_clock_mode", null) } ?: PlayerHudMode.OFF,
            clockCorner = PlayerHudCorner.entries.firstOrNull { it.name == prefs.getString("hud_clock_corner", null) } ?: PlayerHudCorner.TOP_START,
            timeKind = PlayerTimeReadoutKind.entries.firstOrNull { it.name == prefs.getString("hud_time_kind", null) } ?: PlayerTimeReadoutKind.SYSTEM_TIME,
            bottomProgressBar = prefs.getBoolean("hud_bottom_progress_bar", false),
        ),
    )
    val hudSettings = hudMutable.asStateFlow()
    suspend fun saveHudSettings(value: PlayerHudSettings) = hudWrites.withLock {
        withContext(kotlinx.coroutines.NonCancellable + Dispatchers.IO) {
            check(
                prefs.edit()
                    .putString("hud_speed_mode", value.speedMode.name)
                    .putString("hud_speed_corner", value.speedCorner.name)
                    .putString("hud_clock_mode", value.clockMode.name)
                    .putString("hud_clock_corner", value.clockCorner.name)
                    .putString("hud_time_kind", value.timeKind.name)
                    .putBoolean("hud_bottom_progress_bar", value.bottomProgressBar)
                    .commit(),
            ) { "无法保存画面信息显示设置" }
            hudMutable.value = value
        }
    }
    private val presetWrites = Mutex()
    private val presetMutable = MutableStateFlow(readPlaybackRatePresets(prefs.getString("rate_presets", null)))
    val ratePresets = presetMutable.asStateFlow()
    suspend fun saveRatePresets(values: List<Float>) = presetWrites.withLock {
        val normalized = normalizePlaybackRatePresets(values)
        withContext(kotlinx.coroutines.NonCancellable + Dispatchers.IO) {
            check(prefs.edit().putString("rate_presets", normalized.joinToString(",")).commit()) { "无法保存倍速预设" }
            presetMutable.value = normalized
        }
    }
    private val decoderWrites = Mutex()
    private val decoderMutable = MutableStateFlow(VideoDecodePolicy.entries.firstOrNull { it.name == prefs.getString("video_decoder", defaultVideoDecodePolicy.name) } ?: defaultVideoDecodePolicy)
    val videoDecodePolicy = decoderMutable.asStateFlow()
    suspend fun saveVideoDecodePolicy(value: VideoDecodePolicy) = decoderWrites.withLock {
        withContext(kotlinx.coroutines.NonCancellable + Dispatchers.IO) {
            check(prefs.edit().putString("video_decoder", value.name).commit()) { "无法保存解码策略" }
            decoderMutable.value = value
        }
    }
    private val subtitleWrites = Mutex()
    private val subtitleMutable = MutableStateFlow(TextSubtitleAppearance(
        prefs.getFloat("subtitle_scale", 1f).takeIf { it.isFinite() && it in .5f..2f } ?: 1f,
        prefs.getFloat("subtitle_bottom", .08f).takeIf { it.isFinite() && it in 0f.. .4f } ?: .08f,
        TextSubtitleArea.entries.firstOrNull { it.name == prefs.getString("subtitle_area", "PICTURE") } ?: TextSubtitleArea.PICTURE,
        prefs.getFloat("subtitle_background", 0f).takeIf { it.isFinite() && it in 0f..1f } ?: 0f,
        prefs.getString("subtitle_font", "subtitle-default")?.takeIf { it.isNotBlank() } ?: "subtitle-default",
        prefs.getFloat("subtitle_vertical_offset", 0f).takeIf { it.isFinite() && it in -1f..1f } ?: 0f,
    ))
    val textSubtitleAppearance = subtitleMutable.asStateFlow()
    suspend fun saveTextSubtitleAppearance(value: TextSubtitleAppearance) = subtitleWrites.withLock {
        withContext(kotlinx.coroutines.NonCancellable + Dispatchers.IO) {
            check(prefs.edit().putFloat("subtitle_scale", value.scale).putFloat("subtitle_bottom", value.bottomPadding)
                .putString("subtitle_area", value.area.name).putFloat("subtitle_background", value.backgroundOpacity)
                .putString("subtitle_font", value.fontKey).putFloat("subtitle_vertical_offset", value.verticalOffset).commit()) { "无法保存字幕外观" }
            // Publish the acknowledged value even if the UI owner leaves during commit.
            subtitleMutable.value = value
        }
    }
    /** Set only the default font. Other defaults must not inherit this video's unsaved edits. */
    suspend fun saveDefaultSubtitleFont(fontKey: String) = subtitleWrites.withLock {
        require(fontKey.isNotBlank())
        withContext(kotlinx.coroutines.NonCancellable + Dispatchers.IO) {
            check(prefs.edit().putString("subtitle_font", fontKey).commit()) { "无法保存默认字幕字体" }
            subtitleMutable.value = subtitleMutable.value.copy(fontKey = fontKey)
        }
    }
    private val holdWrites = Mutex()
    suspend fun saveHoldRate(value: Float) = holdWrites.withLock {
        require(value.isFinite() && value in .1f..5f)
        withContext(kotlinx.coroutines.NonCancellable + Dispatchers.IO) {
            check(prefs.edit().putFloat("hold_rate", value).commit()) { "无法保存长按倍速" }
            mutable.value = value
        }
    }
}

/** Restore the rate that was active before holding, including a custom rate. */
class HeldPlaybackRate(private val read: () -> Float, private val apply: (Float) -> Unit) {
    private var previous: Float? = null
    fun start(rate: Float) {
        if (previous != null || !rate.isFinite() || rate !in .1f..5f) return
        previous = read()
        apply(rate)
    }
    fun release() { val value = previous ?: return; previous = null; apply(value) }
}

fun parsePlaybackRate(text: String): Float? = text.trim().replace(',', '.').toFloatOrNull()?.takeIf { it.isFinite() && it in .1f..5f }

val DefaultPlaybackRatePresets: List<Float> = listOf(.5f, .75f, 1f, 1.25f, 1.5f, 2f, 3f, 4f, 5f)

fun normalizePlaybackRatePresets(values: List<Float>): List<Float> {
    require(values.isNotEmpty() && values.all { it.isFinite() && it in .1f..5f })
    return values.distinct().sorted()
}

fun readPlaybackRatePresets(saved: String?): List<Float> {
    if (saved == null) return DefaultPlaybackRatePresets
    val values = saved.split(',').map { it.toFloatOrNull() ?: return DefaultPlaybackRatePresets }
    return if (values.isNotEmpty() && values.all { it.isFinite() && it in .1f..5f })
        normalizePlaybackRatePresets(values) else DefaultPlaybackRatePresets
}

/** Accept signed seconds from IMEs that emit full-width punctuation. */
fun parseSubtitleDelayMillis(text: String): Long? {
    val normalized = java.text.Normalizer.normalize(text, java.text.Normalizer.Form.NFKC)
        .replace('\u2212', '-').replace('\u3002', '.').trim()
    val seconds = normalized.toDoubleOrNull()?.takeIf { it.isFinite() && it in -600.0..600.0 } ?: return null
    return (seconds * 1000).toLong()
}
