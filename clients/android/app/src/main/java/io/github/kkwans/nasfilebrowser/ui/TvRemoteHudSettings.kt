package io.github.kkwans.nasfilebrowser.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.kkwans.fileway.remote.RemoteSnapshot
import io.github.kkwans.nasfilebrowser.app.TvControlModel
import org.json.JSONObject
import kotlin.math.roundToInt

internal enum class TvReadoutMode(val label: String) {
    OFF("关闭"), CONTROLS("跟随控件"), TOP_LEFT("常驻左上"), TOP_RIGHT("常驻右上"),
}

internal data class TvRemoteHudPreferences(
    val clock: TvReadoutMode?, val speed: TvReadoutMode?, val size: Int?,
    val clockAlways: Boolean?, val speedAlways: Boolean?,
) {
    val modern get() = clock != null || speed != null || size != null

    companion object {
        fun from(preferences: JSONObject): TvRemoteHudPreferences {
            fun mode(key: String) = TvReadoutMode.entries.firstOrNull { it.name == preferences.opt(key) }
            val clock = mode("clockDisplay")
            val speed = mode("speedDisplay")
            val size = (preferences.opt("hudTextSize") as? Number)?.toDouble()
                ?.takeIf { it in 14.0..24.0 && it % 2.0 == 0.0 }?.toInt()
            return TvRemoteHudPreferences(clock, speed, size,
                (preferences.opt("clockAlways") as? Boolean).takeIf { clock == null },
                (preferences.opt("speedAlways") as? Boolean).takeIf { speed == null })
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
private fun <T : Any> rememberTvHudSetting(
    model: TvControlModel, snapshot: RemoteSnapshot, key: String, actual: T,
): Pair<T, (T) -> Unit> {
    val edit = remember(model, snapshot.connectionId, snapshot.sessionEpoch, key) { TvHudEdit<T>() }
    val change: (T) -> Unit = { next ->
        if (next != edit.shown(actual, snapshot.revision) && edit.offer(next)) model.work {
            edit.flush { value ->
                val payload = JSONObject().put("key", key).put("value", value)
                model.remoteRequest(snapshot, "app.setPreference", payload)
                model.connection.value.snapshot?.revision ?: snapshot.revision
            }
        }
    }
    return edit.shown(actual, snapshot.revision) to change
}

@Composable
internal fun TvRemoteHudSettings(model: TvControlModel, snapshot: RemoteSnapshot, hud: TvRemoteHudPreferences, busy: Boolean) {
    SettingsGroup("播放信息") {
        @Composable fun modes(label: String, key: String, mode: TvReadoutMode) {
            val (selected, change) = rememberTvHudSetting(model, snapshot, key, mode.name)
            Column(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(label, style = MaterialTheme.typography.bodyMedium)
                BoxWithConstraints(Modifier.fillMaxWidth().selectableGroup()) {
                    val columns = if (maxWidth >= 448.dp * LocalDensity.current.fontScale) 4 else 2
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        TvReadoutMode.entries.chunked(columns).forEach { row ->
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                row.forEach { choice ->
                                    FilterChip(selected = selected == choice.name, onClick = { change(choice.name) },
                                        enabled = !busy, shape = RoundedCornerShape(12.dp),
                                        modifier = Modifier.weight(1f).heightIn(min = 48.dp)
                                            .semantics { contentDescription = "$label，${choice.label}" },
                                        label = { Text(choice.label, Modifier.fillMaxWidth(), textAlign = TextAlign.Center) })
                                }
                            }
                        }
                    }
                }
            }
        }
        hud.clock?.let { modes("北京时间", "clockDisplay", it) }
        hud.speed?.let { modes("实时缓冲速度", "speedDisplay", it) }
        hud.size?.let { actual ->
            val (size, change) = rememberTvHudSetting(model, snapshot, "hudTextSize", actual)
            Column(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp)) {
                Row(Modifier.fillMaxWidth().heightIn(min = 40.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text("时钟与缓冲速度字号", Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                    Text("$size sp", style = MaterialTheme.typography.titleSmall.copy(fontSize = size.sp,
                        lineHeight = (size + 6).sp, fontFeatureSettings = "tnum"), color = MaterialTheme.colorScheme.primary)
                }
                Slider(value = size.toFloat(), valueRange = 14f..24f, steps = 4, enabled = !busy,
                    modifier = Modifier.fillMaxWidth().semantics {
                        contentDescription = "时钟与缓冲速度字号"
                        stateDescription = "$size sp"
                    },
                    onValueChange = { change((it / 2).roundToInt().coerceIn(7, 12) * 2) })
            }
        }
    }
}
