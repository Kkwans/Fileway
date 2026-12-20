package io.github.kkwans.nasfilebrowser.ui

import android.graphics.Bitmap
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.findRootCoordinates
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.*
import androidx.compose.ui.zIndex
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.kkwans.fileway.remote.RemoteSnapshot
import io.github.kkwans.nasfilebrowser.app.ClientModel
import io.github.kkwans.nasfilebrowser.app.ResourceRef
import io.github.kkwans.nasfilebrowser.app.mediaKey
import io.github.kkwans.nasfilebrowser.data.SearchResult
import io.github.kkwans.nasfilebrowser.data.VideoSprite
import io.github.kkwans.nasfilebrowser.data.resourceWireBytes
import kotlinx.coroutines.*
import java.security.MessageDigest
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.roundToLong

@Stable
internal class RemoteSeekState {
    private class Pending(val target: Long, val revision: Long)
    private var pending by mutableStateOf<Pending?>(null)
    var drag by mutableStateOf<Long?>(null)
        private set
    var start by mutableLongStateOf(0L)
        private set

    fun shown(position: Long) = drag ?: pending?.target ?: position

    fun move(position: Long, target: Long) {
        if (drag == null) start = shown(position)
        drag = target
    }

    fun cancel() { drag = null }

    fun finish(revision: Long, send: (Long) -> Unit) {
        val target = drag ?: return
        drag = null
        pending = Pending(target, revision)
        send(target)
    }

    @Composable
    fun Observe(revision: Long, position: Long, busy: Boolean, error: String?) {
        val request = pending ?: return
        val updated = revision > request.revision
        val settled = updated && !busy && abs(position - request.target) <= 2000
        // An old acknowledgement must never clear a subsequent gesture.
        LaunchedEffect(request, settled, updated && error != null, busy) {
            if (!settled && !(updated && error != null)) delay(if (busy) 125_000L else 6000L)
            if (pending === request) pending = null
        }
    }
}

internal class RemoteSeekViewport {
    var host: LayoutCoordinates? = null
}

@Composable
internal fun RemoteSeekTimeline(
    phone: ClientModel, snapshot: RemoteSnapshot, seek: RemoteSeekState, position: Long, duration: Long,
    seekable: Boolean, buffered: Long?, cached: List<Pair<Float, Float>>, modifier: Modifier,
    viewport: RemoteSeekViewport? = null, send: (Long) -> Unit,
) {
    val enabled = seekable && duration > 0
    val shown = seek.shown(position)
    val maximum = duration.coerceAtLeast(1)
    val target = seek.drag
    val asset = if (snapshot.scene == "VIDEO" && !snapshot.content.has("catalog"))
        rememberRemoteSprite(phone, snapshot, enabled && target != null) else null
    key(seek, enabled) {
        DisposableEffect(Unit) { onDispose { seek.cancel() } }
        Layout(modifier = modifier.zIndex(1f), content = {
            PlayerSlider(if (duration > 0) shown.toFloat() else 0f, maximum.toFloat(), "TV 播放进度", enabled,
                change = { if (enabled) seek.move(position, it.roundToLong().coerceIn(0, duration)) },
                finish = { if (enabled) seek.finish(snapshot.revision, send) },
                bufferedValue = buffered?.toFloat(), cachedRanges = cached, bufferedStartValue = position.toFloat(),
                mediaSurface = false, description = "${tvRemoteTime(shown)} / ${if (duration > 0) tvRemoteTime(duration) else "时长未知"}")
            if (enabled && target != null) RemoteSeekBubble(target, seek.start, asset)
        }) { children, constraints ->
            // Only the slider owns layout size and pointer input. The bubble and thumb
            // use the same captured value, track width and frame, even during fast moves.
            val slider = children.first().measure(constraints)
            val bubble = children.getOrNull(1)?.measure(Constraints(maxWidth = slider.width))
            val thumb = 10.dp.roundToPx()
            val gap = 4.dp.roundToPx()
            val direction = layoutDirection
            layout(slider.width, slider.height) {
                slider.place(0, 0)
                if (bubble != null) {
                    val anchor = coordinates ?: return@layout
                    val host = viewport?.host?.takeIf { it.isAttached } ?: anchor.findRootCoordinates()
                    val visible = host.boundsInRoot()
                    val top = anchor.positionInRoot().y.roundToInt()
                    val offset = remoteSeekOffset(shown.toFloat() / maximum, direction, slider.width,
                        thumb, slider.height, gap, IntSize(bubble.width, bubble.height),
                        visible.top.roundToInt() - top, visible.bottom.roundToInt() - top)
                    bubble.place(offset.x, offset.y)
                }
            }
        }
    }
}

internal fun remoteSeekOffset(fraction: Float, direction: LayoutDirection, width: Int, thumb: Int,
    height: Int, gap: Int, bubble: IntSize, visibleTop: Int, visibleBottom: Int): IntOffset {
    val travel = (width - thumb).coerceAtLeast(0)
    val progress = (fraction * travel).roundToInt()
    val center = (if (direction == LayoutDirection.Rtl) travel - progress else progress) + thumb / 2
    val x = (center - bubble.width / 2).coerceIn(0, (width - bubble.width).coerceAtLeast(0))
    val above = -gap - bubble.height
    val below = height + gap
    val preferred = if (above >= visibleTop || -visibleTop >= visibleBottom - height) above else below
    return IntOffset(x, preferred.coerceIn(visibleTop, maxOf(visibleTop, visibleBottom - bubble.height)))
}

@Composable
private fun RemoteSeekBubble(target: Long, start: Long, asset: Pair<VideoSprite, Bitmap>?) {
    val colors = MaterialTheme.colorScheme
    Column(Modifier.shadow(5.dp, RoundedCornerShape(14.dp)).background(colors.inverseSurface)
        .padding(horizontal = 12.dp, vertical = 6.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        if (asset != null) SeekThumbnail(asset, target, 112.dp, Modifier.padding(bottom = 4.dp))
        Text(tvRemoteTime(target), color = colors.inverseOnSurface,
            style = MaterialTheme.typography.titleMedium, fontFamily = FontFamily.Monospace)
        Text((if (target < start) "−" else "+") + tvRemoteTime(abs(target - start)),
            color = colors.inverseOnSurface, style = MaterialTheme.typography.labelMedium, fontFamily = FontFamily.Monospace)
    }
}

// A remote preview is a versioned NAS file, never a cover, a title search or a TV playback surface.
internal data class RemoteSpriteSource(val id: String, val size: Long, val modified: String) {
    fun resolve(files: Sequence<ResourceRef>, directory: String, name: String): ResourceRef? {
        if (id.length != 64 || size <= 0 || modified.isBlank() || modified == "null") return null
        // A directory hint is usable only when its full wire identity matches the TV digest.
        val candidates = sequence {
            yieldAll(files)
            if (directory.startsWith('/') && name.isNotBlank() && '/' !in name && name !in setOf(".", "..")) {
                val path = directory.trimEnd('/') + "/" + name
                yield(ResourceRef(path, SearchResult.encodePath(path), name, false, "", size, modified))
            }
        }
        val digest = MessageDigest.getInstance("SHA-256")
        return candidates.firstOrNull { file ->
            if (file.directory || file.downloadId.isNotEmpty() || file.size != size || file.modified != modified ||
                !file.path.startsWith('/') || file.wirePath.isEmpty()) return@firstOrNull false
            val hash = digest.digest(file.mediaKey.toByteArray()).joinToString("") { "%02x".format(it) }
            hash == id && resourceWireBytes(file.wirePath).contentEquals(file.path.toByteArray())
        }
    }
}

@Composable
private fun rememberRemoteSprite(phone: ClientModel, snapshot: RemoteSnapshot, dragging: Boolean): Pair<VideoSprite, Bitmap>? {
    val session = snapshot.content.optJSONObject("session") ?: return null
    val media = snapshot.content.optJSONObject("media") ?: return null
    val state by phone.state.collectAsStateWithLifecycle()
    if (!state.connected) return null
    val account = phone.tvAuthorizationContext() ?: return null
    if (!tvWorkSessionMatches(session.opt("origin") as? String, session.opt("username") as? String,
            account.profile.address, account.api.identity.username)) return null
    val source = RemoteSpriteSource(media.optString("id"), media.optLong("size"), media.optString("modified"))
    return key(snapshot.connectionId, snapshot.sessionEpoch, snapshot.mediaEpoch, source,
        account.owner, account.generation, state.permissions) {
        var asset by remember { mutableStateOf<Pair<VideoSprite, Bitmap>?>(null) }
        LaunchedEffect(dragging) {
            if (!dragging || asset != null) return@LaunchedEffect
            delay(180)
            try {
                val current = phone.state.value
                val directory = snapshot.content.optString("directory")
                val name = media.optString("name")
                val file = withContext(Dispatchers.Default) {
                    source.resolve(listOfNotNull(current.selected).asSequence() + current.mediaQueue?.items.orEmpty().asSequence() +
                        current.files.asSequence(), directory, name)
                } ?: return@LaunchedEffect
                val result = phone.tvVideoSprite(account, file)
                ensureActive()
                if (phone.tvAuthorizationContext() === account) asset = result
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                // Preview is optional. The clock and seek gesture remain available.
            }
        }
        asset
    }
}
