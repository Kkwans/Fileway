package io.github.kkwans.nasfilebrowser.ui

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import io.github.kkwans.fileway.design.R as Art
import io.github.kkwans.fileway.remote.RemoteReadoutCorners
import io.github.kkwans.fileway.remote.RemoteSnapshot
import io.github.kkwans.nasfilebrowser.app.TvControlModel
import io.github.kkwans.nasfilebrowser.app.tvOperationFeedback
import io.github.kkwans.nasfilebrowser.ui.designsystem.FilewayPlayerColors
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import org.json.JSONObject

@Composable
internal fun TvRemoteCornerSettings(model: TvControlModel, snapshot: RemoteSnapshot, busy: Boolean) {
    val actual = RemoteReadoutCorners.from(snapshot.content.optJSONObject("preferences")?.opt("readoutCorners"))
        ?: return
    val edits = remember(model, snapshot.connectionId, snapshot.sessionEpoch) {
        listOf(TvHudEdit<RemoteReadoutCorners>(), TvHudEdit<RemoteReadoutCorners>())
    }
    var left by remember(edits) { mutableStateOf(true) }
    var expanded by remember(edits) { mutableStateOf(false) }
    var problem by remember(edits) { mutableStateOf<String?>(null) }
    LaunchedEffect(problem) {
        if (problem != null) {
            delay(4000)
            problem = null
        }
    }
    fun shown() = actual.withSide(true, edits[0].shown(actual, snapshot.revision))
        .withSide(false, edits[1].shown(actual, snapshot.revision))
    fun change(next: RemoteReadoutCorners) {
        val side = if (left) "left" else "right"
        val edit = edits[if (left) 0 else 1]
        if (busy || next == shown() || !edit.offer(next)) return
        model.work {
            problem = null
            try {
                edit.flush { value ->
                    val payload = JSONObject().put("key", "readoutCorners").put("side", side).put("value", value.json())
                    model.remoteRequest(snapshot, "app.setPreference", payload)
                    model.connection.value.snapshot?.revision ?: snapshot.revision
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                problem = tvOperationFeedback(failure, "常驻位置未更新")
            }
        }
    }
    val corners = shown()
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        TvSettingValue("常驻位置", if (expanded) "收起" else "调整两角", enabled = true, expanded = expanded) {
            expanded = !expanded
        }
        problem?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error) }
        if (expanded) {
            TvRemoteChoices("调整角落", left, listOf(true to "左上角", false to "右上角"), busy) { left = it }
            Surface(shape = TvRemoteStyle.shape, color = FilewayPlayerColors.surface,
                contentColor = FilewayPlayerColors.onSurface) {
                BoxWithConstraints(Modifier.fillMaxWidth().heightIn(min = 96.dp)) {
                    for (side in listOf(true, false)) {
                        val x = if (side) corners.leftX else corners.rightX
                        val y = if (side) corners.leftY else corners.rightY
                        Text(if (side) "左上角" else "右上角",
                            Modifier.align(if (side) Alignment.TopStart else Alignment.TopEnd)
                                .padding(horizontal = maxOf(4.dp, maxWidth * (x / 100f)),
                                    vertical = maxOf(4.dp, maxWidth * (9f / 16f) * (y / 100f))),
                            style = MaterialTheme.typography.labelMedium,
                            color = if (side == left) FilewayPlayerColors.onSurface else FilewayPlayerColors.onSurfaceVariant)
                    }
                    Text("控件隐藏后的常驻位置", Modifier.align(Alignment.BottomCenter).padding(8.dp),
                        style = MaterialTheme.typography.labelMedium, color = FilewayPlayerColors.onSurfaceVariant)
                }
            }
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(if (left) "距左 ${corners.leftX}% · 距顶 ${corners.leftY}%"
                    else "距右 ${corners.rightX}% · 距顶 ${corners.rightY}%",
                    Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                FilewayTextButton(onClick = { change(shown().withSide(left, RemoteReadoutCorners())) }, enabled = !busy) {
                    Text("恢复当前角落")
                }
            }
            Row(Modifier.fillMaxWidth()) {
                @Composable fun arrow(label: String, icon: Int, dx: Int, dy: Int) {
                    TvRemoteAction(label, icon, Modifier.weight(1f), !busy && corners.move(left, dx, dy) != corners) {
                        change(shown().move(left, dx, dy))
                    }
                }
                arrow("左移", Art.drawable.fileway_ic_arrow_back, -1, 0)
                arrow("右移", Art.drawable.fileway_ic_arrow_forward, 1, 0)
                arrow("上移", Art.drawable.fileway_ic_expand_less, 0, -1)
                arrow("下移", Art.drawable.fileway_ic_expand_more, 0, 1)
            }
        }
    }
}
