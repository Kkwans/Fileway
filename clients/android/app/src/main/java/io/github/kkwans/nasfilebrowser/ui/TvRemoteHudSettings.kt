package io.github.kkwans.nasfilebrowser.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import io.github.kkwans.nasfilebrowser.ui.designsystem.FilewayPlayerColors
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.kkwans.fileway.remote.RemoteSnapshot
import io.github.kkwans.nasfilebrowser.app.TvControlModel
import org.json.JSONObject
import io.github.kkwans.nasfilebrowser.app.tvOperationFeedback

internal enum class TvReadoutMode(val label: String) {
    OFF("关闭"), CONTROLS("跟随控件"), TOP_LEFT("常驻左上"), TOP_RIGHT("常驻右上"),
}

internal data class TvRemoteHudPreferences(
    val clock: TvReadoutMode?, val speed: TvReadoutMode?, val size: Int?,
    val clockAlways: Boolean?, val speedAlways: Boolean?,
    val timeKind: String? = null,
    val bottomProgressBar: Boolean? = null,
) {
    val modern get() = clock != null || speed != null || size != null || timeKind != null || bottomProgressBar != null

    companion object {
        fun from(preferences: JSONObject): TvRemoteHudPreferences {
            fun mode(key: String) = TvReadoutMode.entries.firstOrNull { it.name == preferences.opt(key) }
            val clock = mode("clockDisplay")
            val speed = mode("speedDisplay")
            val size = (preferences.opt("hudTextSize") as? Number)?.toDouble()
                ?.takeIf { it in 14.0..24.0 && it % 2.0 == 0.0 }?.toInt()
            val timeKind = preferences.optString("timeReadoutKind").takeIf { it == "CLOCK" || it == "PLAYBACK_PROGRESS" }
            val bottomProgressBar = (preferences.opt("bottomProgressBar") as? Boolean)
            return TvRemoteHudPreferences(clock, speed, size,
                (preferences.opt("clockAlways") as? Boolean).takeIf { clock == null },
                (preferences.opt("speedAlways") as? Boolean).takeIf { speed == null },
                timeKind = timeKind,
                bottomProgressBar = bottomProgressBar)
        }
    }
}

/** Serialize edits per setting. Old snapshots must not move a slider back while
 * the latest gesture is in flight. A rejected command restores the TV value. */
internal class TvHudEdit<T : Any> {
    private data class Draft<T>(val value: T, val confirmedAt: Long? = null)
    private var draft by mutableStateOf<Draft<T>?>(null)

    fun shown(actual: T, revision: Long): T =
        draft?.takeIf { it.confirmedAt == null || revision < it.confirmedAt }?.value ?: actual

    fun offer(next: T): Boolean {
        val start = draft?.confirmedAt != null || draft == null
        draft = Draft(next)
        return start
    }

    suspend fun flush(write: suspend (T) -> Long) {
        try {
            while (true) {
                val sent = checkNotNull(draft)
                val revision = write(sent.value)
                if (draft?.value == sent.value) {
                    draft = sent.copy(confirmedAt = revision)
                    return
                }
            }
        } finally {
            if (draft?.confirmedAt == null) draft = null
        }
    }
}

@Composable
internal fun <T : Any> rememberTvSetting(
    model: TvControlModel, snapshot: RemoteSnapshot, key: String, actual: T,
): Triple<T, (T) -> Unit, String?> {
    val edit = remember(model, snapshot.connectionId, snapshot.sessionEpoch, key) { TvHudEdit<T>() }
    var error by remember(edit) { mutableStateOf<String?>(null) }
    val change: (T) -> Unit = { next ->
        if (next != edit.shown(actual, snapshot.revision) && edit.offer(next)) model.work {
            error = null
            try {
                edit.flush { value ->
                    val payload = JSONObject().put("key", key).put("value", value)
                    model.remoteRequest(snapshot, "app.setPreference", payload)
                    model.connection.value.snapshot?.revision ?: snapshot.revision
                }
            } catch (failure: Exception) {
                error = tvOperationFeedback(failure, "电视未能应用此设置，请重试")
            }
        }
    }
    return Triple(edit.shown(actual, snapshot.revision), change, error)
}

@Composable
internal fun TvSettingError(message: String?) {
    if (message != null) Text(message, style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.error)
}

@Composable
internal fun TvRemoteHudSettings(model: TvControlModel, snapshot: RemoteSnapshot, hud: TvRemoteHudPreferences, busy: Boolean) {
    val clock = hud.clock?.let { rememberTvSetting(model, snapshot, "clockDisplay", it.name) }
    val speed = hud.speed?.let { rememberTvSetting(model, snapshot, "speedDisplay", it.name) }
    val size = hud.size?.let { rememberTvSetting(model, snapshot, "hudTextSize", it) }
    val timeKind = hud.timeKind?.let { rememberTvSetting(model, snapshot, "timeReadoutKind", it) }
    val bottomBar = hud.bottomProgressBar?.let { rememberTvSetting(model, snapshot, "bottomProgressBar", it) }
    val options = remember { TvReadoutMode.entries.map { it.name to it.label } }
    val timeKindOptions = remember { listOf("CLOCK" to "系统时间", "PLAYBACK_PROGRESS" to "播放进度") }
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        timeKind?.let { (value, change, error) ->
            TvRemoteChoices("时间内容", value, timeKindOptions, busy, inlineSegmented = true, change = change)
            TvSettingError(error)
        }
        clock?.let { (value, change, error) ->
            val other = speed?.component1()
            val clockOptions = options.filterNot { (id, _) ->
                (id == TvReadoutMode.TOP_LEFT.name || id == TvReadoutMode.TOP_RIGHT.name) && id == other
            }
            TvRemoteChoices("时间显示", value, clockOptions, busy, change = change)
            TvSettingError(error)
        }
        speed?.let { (value, change, error) ->
            val other = clock?.component1()
            val speedOptions = options.filterNot { (id, _) ->
                (id == TvReadoutMode.TOP_LEFT.name || id == TvReadoutMode.TOP_RIGHT.name) && id == other
            }
            TvRemoteChoices("实时缓冲速度", value, speedOptions, busy, change = change)
            TvSettingError(error)
        }
        bottomBar?.let { (value, change, error) ->
            TvSettingSwitch("底部常驻进度条", value, !busy, change = change)
            TvSettingError(error)
        }
    }

    if (snapshot.content.optJSONObject("preferences")?.optJSONObject("readoutCorners") != null) {
        TvRemoteCornerSettings(model, snapshot, busy)
    }

    // With controls visible the TV places the clock on the left and speed on the right by default.
    val left = TvReadoutMode.TOP_LEFT.name
    val right = TvReadoutMode.TOP_RIGHT.name
    val controls = TvReadoutMode.CONTROLS.name
    val timePosition = clock?.first ?: hud.clockAlways?.let { if (it) left else controls }
    val speedPosition = speed?.first ?: hud.speedAlways?.let { if (it) right else controls }
    val timeLeft = timePosition == left || timePosition == controls
    val speedRight = speedPosition == right || speedPosition == controls
    if (timeLeft || speedRight || timePosition == right || speedPosition == left) {
        val font = size?.first ?: 16
        val style = MaterialTheme.typography.titleSmall.copy(fontSize = font.sp,
            lineHeight = (font + 6).sp, fontFeatureSettings = "tnum")
        Surface(shape = TvRemoteStyle.shape, color = FilewayPlayerColors.surface,
            contentColor = FilewayPlayerColors.onSurface) {
            Column(Modifier.fillMaxWidth()) {
                Column(Modifier.fillMaxWidth().padding(12.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                    val time = if (timeKind?.first == "PLAYBACK_PROGRESS") "1:23:45 / 2:12:20" else "20:08"
                    val rate = "3.2 MB/s"
                val leftText = when {
                    timeLeft && speedPosition == left -> "$time   $rate"
                    timeLeft -> time
                    speedPosition == left -> rate
                    else -> ""
                }
                val rightText = when {
                    speedRight && timePosition == right -> "$rate   $time"
                    speedRight -> rate
                    timePosition == right -> time
                    else -> ""
                }
                val measurer = rememberTextMeasurer()
                val width = remember(measurer, style, leftText, rightText) {
                    measurer.measure(leftText, style).size.width + measurer.measure(rightText, style).size.width
                }
                val required = with(LocalDensity.current) { width.toDp() } + 12.dp
                BoxWithConstraints(Modifier.fillMaxWidth()) {
                    if (required <= maxWidth) {
                        if (leftText.isNotEmpty()) Text(leftText, Modifier.align(Alignment.TopStart), style = style)
                        if (rightText.isNotEmpty()) Text(rightText, Modifier.align(Alignment.TopEnd), style = style)
                    } else {
                        Column(Modifier.fillMaxWidth()) {
                            if (leftText.isNotEmpty()) Text(leftText.replace("   ", "\n"), style = style)
                            if (rightText.isNotEmpty()) Text(rightText.replace("   ", "\n"), Modifier.align(Alignment.End),
                                style = style, textAlign = TextAlign.End)
                        }
                    }
                }
                Text("控件展开时的预览", style = MaterialTheme.typography.labelMedium,
                    color = FilewayPlayerColors.onSurfaceVariant, modifier = Modifier.align(Alignment.CenterHorizontally))
                }
                if (bottomBar?.first == true) {
                    Box(Modifier.fillMaxWidth().height(2.dp).background(FilewayPlayerColors.onSurface.copy(alpha = 0.14f))) {
                        Box(Modifier.fillMaxHeight().fillMaxWidth(0.63f).background(MaterialTheme.colorScheme.primary.copy(alpha = 0.72f)))
                    }
                }
            }
        }
    }
    size?.let { (value, change, error) ->
        TvSettingSlider("信息字号", value / 2, 7..12, enabled = !busy, format = { "${it * 2} sp" }) {
            change(it * 2)
        }
        TvSettingError(error)
    }
}
