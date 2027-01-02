package io.github.kkwans.nasfilebrowser.ui

import android.graphics.Bitmap
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.findRootCoordinates
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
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
    viewport: RemoteSeekViewport? = null,
    onDraggingChange: (Boolean) -> Unit = {},
    send: (Long) -> Unit,
) {
    val enabled = seekable && duration > 0
    val shown = seek.shown(position)
    val maximum = duration.coerceAtLeast(1)
    val target = seek.drag
    val latestDragCallback by rememberUpdatedState(onDraggingChange)
    val setPagerLocked = LocalTvPagerSwipeLock.current
    val asset = if (snapshot.scene == "VIDEO")
        rememberRemoteSprite(phone, snapshot, enabled && target != null) else null
    key(seek, enabled) {
        DisposableEffect(Unit) {
            onDispose {
                seek.cancel()
                latestDragCallback(false)
                setPagerLocked(false)
            }
        }
        Layout(
            modifier = modifier
                .zIndex(1f)
                .pointerInput(enabled) {
                    if (!enabled) return@pointerInput
                    awaitEachGesture {
                        awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                        latestDragCallback(true)
                        setPagerLocked(true)
                        try {
                            do {
                                val event = awaitPointerEvent(pass = PointerEventPass.Initial)
                            } while (event.changes.any { it.pressed })
                        } finally {
                            latestDragCallback(false)
                            setPagerLocked(false)
                        }
                    }
                },
            content = {
            PlayerSlider(if (duration > 0) shown.toFloat() else 0f, maximum.toFloat(), "TV 播放进度", enabled,
                change = { if (enabled) seek.move(position, it.roundToLong().coerceIn(0, duration)) },
                finish = { if (enabled) seek.finish(snapshot.revision, send) },
                bufferedValue = buffered?.toFloat(), cachedRanges = cached, bufferedStartValue = position.toFloat(),
                mediaSurface = false, description = "${tvRemoteTime(shown)} / ${if (duration > 0) tvRemoteTime(duration) else "时长未知"}")
            if (enabled && target != null) RemoteSeekBubble(target, seek.start, duration, asset)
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
internal fun RemoteSeekBubble(
    target: Long,
    start: Long,
    duration: Long,
    asset: Pair<VideoSprite, Bitmap>?,
    modifier: Modifier = Modifier,
) {
    val colors = MaterialTheme.colorScheme
    val light = colors.surface.luminance() > 0.5f
    val deltaMs = target - start
    val deltaLabel = formatSeekDeltaChinese(deltaMs)
    val forward = deltaMs >= 0L
    val fraction = if (duration > 0L) (target.toDouble() / duration.toDouble()).toFloat().coerceIn(0f, 1f) else 0f
    val percentLabel = if (duration > 0L) {
        val tenths = (fraction * 1000f).roundToInt().coerceAtMost(if (target < duration) 999 else 1000)
        if (tenths % 10 == 0) "${tenths / 10}%" else "${tenths / 10}.${tenths % 10}%"
    } else ""

    val surfaceBg = if (light) colors.surface.copy(alpha = 0.96f) else Color(0xEB0E151B)
    val borderColor = if (light) colors.outlineVariant.copy(alpha = 0.65f) else Color.White.copy(alpha = 0.14f)
    val primaryInk = if (light) colors.onSurface else Color.White
    val secondaryInk = if (light) colors.onSurfaceVariant else Color.White.copy(alpha = 0.62f)
    val accentColor = when {
        abs(deltaMs) < 1000L -> secondaryInk
        forward -> if (light) Color(0xFF0E7A5F) else Color(0xFF9BE7CE)
        else -> if (light) Color(0xFFB45309) else Color(0xFFFFC98A)
    }
    val pctBg = if (light) colors.primary.copy(alpha = 0.10f) else Color.White.copy(alpha = 0.12f)
    val pctInk = if (light) colors.primary else Color.White.copy(alpha = 0.92f)
    val trackBg = if (light) colors.outlineVariant.copy(alpha = 0.35f) else Color.White.copy(alpha = 0.16f)
    val fillTint = if (light) colors.primary else accentColor
    val shape = RoundedCornerShape(14.dp)

    Column(
        modifier
            .shadow(if (light) 10.dp else 8.dp, shape)
            .clip(shape)
            .background(surfaceBg)
            .border(0.75.dp, borderColor, shape)
            .padding(horizontal = 12.dp, vertical = 9.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        if (asset != null) {
            SeekThumbnail(
                asset = asset,
                positionMs = target,
                width = 148.dp,
                modifier = Modifier
                    .clip(RoundedCornerShape(8.dp))
                    .border(0.5.dp, borderColor, RoundedCornerShape(8.dp)),
            )
        }
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp),
        ) {
            Text(
                tvRemoteTime(target),
                color = primaryInk,
                style = MaterialTheme.typography.titleMedium.copy(fontFeatureSettings = "tnum"),
                fontWeight = FontWeight.SemiBold,
                fontFamily = FontFamily.Monospace,
                maxLines = 1,
            )
            if (duration > 0L) {
                Text("/", color = secondaryInk.copy(alpha = 0.55f), style = MaterialTheme.typography.labelMedium, maxLines = 1)
                Text(
                    tvRemoteTime(duration),
                    color = secondaryInk,
                    style = MaterialTheme.typography.labelMedium.copy(fontFeatureSettings = "tnum"),
                    fontFamily = FontFamily.Monospace,
                    maxLines = 1,
                )
            }
            if (percentLabel.isNotEmpty()) {
                Box(
                    Modifier
                        .clip(RoundedCornerShape(5.dp))
                        .background(pctBg)
                        .padding(horizontal = 5.dp, vertical = 1.dp),
                ) {
                    Text(
                        percentLabel,
                        color = pctInk,
                        style = MaterialTheme.typography.labelSmall.copy(
                            fontWeight = FontWeight.SemiBold,
                            fontFeatureSettings = "tnum",
                        ),
                        maxLines = 1,
                    )
                }
            }
        }
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            if (abs(deltaMs) >= 1000L) {
                FilewayIcon(
                    io.github.kkwans.nasfilebrowser.R.drawable.ic_fast,
                    null,
                    Modifier.size(14.dp).rotate(if (!forward) 180f else 0f),
                    tint = accentColor,
                )
            }
            Text(
                deltaLabel,
                color = accentColor,
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
            )
        }
        if (duration > 0L) {
            Box(
                Modifier
                    .width(if (asset != null) 148.dp else 132.dp)
                    .height(3.dp)
                    .clip(RoundedCornerShape(2.dp))
                    .background(trackBg),
            ) {
                Box(
                    Modifier
                        .fillMaxWidth(fraction)
                        .fillMaxHeight()
                        .background(fillTint),
                )
            }
        }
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
internal fun rememberRemoteSprite(phone: ClientModel, snapshot: RemoteSnapshot, dragging: Boolean): Pair<VideoSprite, Bitmap>? {
    val session = snapshot.content.optJSONObject("session") ?: return null
    val state by phone.state.collectAsStateWithLifecycle()
    if (!state.connected) return null
    val account = phone.tvAuthorizationContext() ?: return null
    if (!tvWorkSessionMatches(session.opt("origin") as? String, session.opt("username") as? String,
            account.profile.address, account.api.identity.username)) return null
    val catalog = snapshot.content.optJSONObject("catalog")
    if (catalog != null) {
        val libraryId = catalog.optString("libraryId").takeIf { it.isNotBlank() && it != "null" } ?: return null
        val itemId = catalog.optString("itemId").takeIf { it.isNotBlank() && it != "null" } ?: return null
        return key(snapshot.connectionId, snapshot.sessionEpoch, snapshot.mediaEpoch, libraryId, itemId,
            account.owner, account.generation, state.permissions) {
            var asset by remember { mutableStateOf<Pair<VideoSprite, Bitmap>?>(null) }
            LaunchedEffect(dragging) {
                if (!dragging || asset != null) return@LaunchedEffect
                delay(180)
                try {
                    val result = phone.tvCatalogVideoSprite(account, libraryId, itemId)
                    ensureActive()
                    if (phone.tvAuthorizationContext() === account) asset = result
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    // Preview is optional.
                }
            }
            asset
        }
    }
    val media = snapshot.content.optJSONObject("media") ?: return null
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
