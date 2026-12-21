package io.github.kkwans.nasfilebrowser

import android.app.Instrumentation
import android.graphics.Rect
import android.os.SystemClock
import android.view.InputDevice
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.inspector.WindowInspector
import androidx.compose.ui.node.RootForTest
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import io.github.kkwans.fileway.remote.RemoteSnapshot
import io.github.kkwans.nasfilebrowser.ui.RemoteSeekState
import io.github.kkwans.nasfilebrowser.ui.tvRemoteTime
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeout
import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.abs
import kotlin.math.roundToInt

// No session, media ID or connected file browser. Nothing here can resolve a real resource.
internal fun RemoteSnapshot.withCurrentTvSettings(forever: Boolean): RemoteSnapshot {
    val next = JSONObject(content.toString())
    next.getJSONObject("preferences")
        .put("dark", false).put("fontPercent", 100).put("gridColumns", 5).put("safePercent", 4)
        .put("hideHashFolders", true).put("motionMode", "smooth").put("speedPercent", 100)
        .put("focusPercent", 103).put("fadeBackground", true).put("rotateHome", false).put("transparency", true)
        .put("clockAlways", true).put("speedAlways", true)
        .put("clockDisplay", "TOP_LEFT").put("speedDisplay", "TOP_RIGHT").put("hudTextSize", 18)
        .put("pauseInfoMode", "FULL").put("controlsTimeoutSeconds", 6).put("detailsHoldMillis", 750)
        .put("seekStepSeconds", 10).put("decoder", "AUTO")
    next.put("updates", JSONObject().put("phase", "IDLE").put("directory", "/synthetic/updates"))
    next.put("cache", JSONObject().put("limitBytes", 2_147_483_648L).put("usedBytes", 536_870_912L)
        .put("minMiB", 500).put("maxMiB", 20480).put("bytesPerSecond", 3_200_000)
        .put("clearing", false).put("prefetchPaused", false).put("error", JSONObject.NULL)
        .put("rewindMinutes", 2).put("rewindForever", forever).put("exitMinutes", 15)
        .put("ranges", JSONArray().put(JSONObject().put("startMs", 0).put("endMs", 24_000))))
    next.getJSONObject("playback").put("subtitleCount", 1).put("firstFrameRendered", true)
    val features = JSONObject(capabilities.toString()).put("navigation", true).put("input", true)
        .put("deviceAuth", true).put("media", true).put("volumeMax", 150)
    for (key in listOf("nativeHandoff", "mediaPanels", "fileDetailsKey", "recentAccessPage",
        "fileBrowse", "mediaPreview", "cacheControl", "settingsControl", "catalogEpisodeControl",
        "preferenceReset", "subtitleBrowseServer")) features.put(key, 1)
    return copy(revision = revision + 1, capabilities = features, content = next)
}

private fun SemanticsNode.tree(): Sequence<SemanticsNode> = sequence {
    yield(this@tree)
    for (child in children) yieldAll(child.tree())
}

private fun SemanticsNode.hasText(label: String) =
    config.getOrNull(SemanticsProperties.Text)?.any { it.text == label } == true

// Inspect only this process's attached views, with no retained nodes across frames.
private fun composeRoots(): List<SemanticsNode> = buildList {
    fun visit(view: View) {
        if (!view.isAttachedToWindow || !view.isShown) return
        if (view is RootForTest) add(view.semanticsOwner.unmergedRootSemanticsNode)
        else if (view is ViewGroup) for (index in 0 until view.childCount) visit(view.getChildAt(index))
    }
    WindowInspector.getGlobalWindowViews().forEach(::visit)
}

internal suspend fun Instrumentation.showSetting(label: String, selected: String? = null) {
    var lastRangeValue: Float? = null
    var lastScrollAtMs = 0L
    var ready = false
    withTimeout(8_000) {
        while (!ready) {
            runOnMainSync {
                val panel = composeRoots().asSequence().flatMap { it.tree() }.firstOrNull { node ->
                    node.config.getOrNull(SemanticsProperties.VerticalScrollAxisRange) != null &&
                        node.tree().any { it.hasText("界面与显示") }
                } ?: return@runOnMainSync
                if (panel.boundsInRoot.width <= 0f || panel.boundsInRoot.left < -2f) return@runOnMainSync
                val target = panel.tree().firstOrNull { it.hasText(label) } ?: return@runOnMainSync
                if (selected != null && panel.tree().none {
                        it.config.getOrNull(SemanticsProperties.Selected) == true &&
                            it.config.getOrNull(SemanticsProperties.ContentDescription)?.contains("$label，$selected") == true
                    }) return@runOnMainSync
                val range = panel.config[SemanticsProperties.VerticalScrollAxisRange]
                val current = range.value()
                val delta = target.positionInRoot.y - panel.positionInRoot.y - panel.size.height * .08f
                val remaining = (current + delta).coerceIn(0f, range.maxValue()) - current
                if (abs(remaining) < 2f && !target.boundsInRoot.isEmpty) {
                    ready = true
                } else {
                    val now = SystemClock.uptimeMillis()
                    val settled = lastRangeValue == null || (now - lastScrollAtMs >= 150L && abs(current - lastRangeValue!!) < 0.5f)
                    if (settled && panel.config[SemanticsActions.ScrollBy].action?.invoke(0f, remaining) == true) {
                        lastRangeValue = current
                        lastScrollAtMs = now
                    }
                }
            }
            if (!ready) delay(50)
        }
    }
    waitForIdleSync()
}

internal suspend fun Instrumentation.revealPlaybackQueue(label: String) {
    var lastRangeValue: Float? = null
    var lastScrollAtMs = 0L
    var visible = false
    withTimeout(8_000) {
        while (!visible) {
            runOnMainSync {
                val list = composeRoots().asSequence().flatMap { it.tree() }.firstOrNull { node ->
                    node.config.getOrNull(SemanticsProperties.VerticalScrollAxisRange) != null &&
                        node.tree().any { it.hasText(label) }
                } ?: return@runOnMainSync
                if (list.boundsInRoot.width <= 0f || list.boundsInRoot.left < -2f) return@runOnMainSync
                val button = list.tree().firstOrNull { node ->
                    node.config.getOrNull(SemanticsActions.OnClick) != null && node.tree().any { it.hasText(label) }
                } ?: return@runOnMainSync
                val top = button.positionInRoot.y - list.positionInRoot.y
                if (top >= 0 && top + button.size.height <= list.size.height) {
                    visible = true
                } else {
                    val range = list.config[SemanticsProperties.VerticalScrollAxisRange]
                    val current = range.value()
                    val now = SystemClock.uptimeMillis()
                    val settled = lastRangeValue == null || (now - lastScrollAtMs >= 150L && abs(current - lastRangeValue!!) < 0.5f)
                    val shift = top - (list.size.height - button.size.height) / 2f
                    if (settled && list.config[SemanticsActions.ScrollBy].action?.invoke(0f, shift) == true) {
                        lastRangeValue = current
                        lastScrollAtMs = now
                    }
                }
            }
            if (!visible) delay(50)
        }
    }
    waitForIdleSync()
}

private fun Instrumentation.seekObservation(bounds: Rect, target: Long): String? {
    val time = tvRemoteTime(target)
    val delta = "+" + tvRemoteTime(target - 12_000L)
    val thumb = (10 * targetContext.resources.displayMetrics.density).roundToInt()
    val offset = thumb / 2 + ((bounds.width() - thumb) * (target / 120_000f)).roundToInt()
    for (root in composeRoots()) {
        val slider = root.tree().firstOrNull {
            it.config.getOrNull(SemanticsProperties.ContentDescription)?.contains("TV 播放进度") == true &&
                it.config.getOrNull(SemanticsProperties.ProgressBarRangeInfo)?.current == target.toFloat() &&
                it.config.getOrNull(SemanticsProperties.StateDescription) == "$time / 2:00"
        }?.boundsInRoot ?: continue
        if (abs(slider.width - bounds.width()) > 1f) continue
        val clock = root.tree().firstOrNull { it.hasText(time) }?.boundsInRoot ?: continue
        val change = root.tree().firstOrNull { it.hasText(delta) }?.boundsInRoot ?: continue
        if (clock.isEmpty || change.isEmpty || clock.bottom > change.top || change.bottom >= slider.top) continue
        val center = slider.left + offset
        if (abs(clock.center.x - center) > 2f || abs(change.center.x - center) > 2f) continue
        return "held targetMs=$target time=$time delta=$delta slider=$bounds thumbX=${bounds.left + offset} " +
            "timeX=${bounds.left + clock.center.x - slider.left} deltaX=${bounds.left + change.center.x - slider.left}"
    }
    return null
}

private suspend fun Instrumentation.awaitCommittedFrame() {
    val committed = CompletableDeferred<Unit>()
    runOnMainSync {
        val window = WindowInspector.getGlobalWindowViews().single { it.isAttachedToWindow && it.hasWindowFocus() }
        check(window.isHardwareAccelerated) { "Frame commit requires a hardware-accelerated window" }
        window.viewTreeObserver.registerFrameCommitCallback { committed.complete(Unit) }
        window.postInvalidateOnAnimation()
    }
    withTimeout(3_000) { committed.await() }
}

internal suspend fun Instrumentation.holdRemoteSeek(
    bounds: Rect, seek: RemoteSeekState, sent: List<Long>, capture: (String) -> Unit,
) {
    val down = SystemClock.uptimeMillis()
    fun touch(action: Int, fraction: Float) {
        val event = MotionEvent.obtain(down, SystemClock.uptimeMillis(), action,
            bounds.left + fraction * bounds.width(), bounds.exactCenterY(), 0)
        try {
            event.source = InputDevice.SOURCE_TOUCHSCREEN
            check(uiAutomation.injectInputEvent(event, true)) { "Could not inject seek event $action" }
        } finally { event.recycle() }
    }
    var released = false
    var observed: Long? = null
    var observation: String? = null
    try {
        touch(MotionEvent.ACTION_DOWN, .1f)
        for (i in 2..7) touch(MotionEvent.ACTION_MOVE, i / 10f)
        withTimeout(5_000) {
            while (observed == null) {
                runOnMainSync {
                    val target = seek.drag ?: return@runOnMainSync
                    check(seek.start == 12_000L && sent.isEmpty())
                    if (target in 76_000L..90_000L) {
                        observation = seekObservation(bounds, target)
                        if (observation != null) observed = target
                    }
                }
                if (observed == null) delay(50)
            }
        }
        awaitCommittedFrame()
        runOnMainSync {
            check(seek.drag == observed && sent.isEmpty() && seekObservation(bounds, requireNotNull(observed)) == observation) {
                "Seek changed before the held frame was captured: $observation"
            }
        }
        capture(requireNotNull(observation))
        touch(MotionEvent.ACTION_UP, .7f)
        released = true
        waitForIdleSync()
        runOnMainSync { check(seek.drag == null && sent == listOf(observed)) { "Expected one seek to $observed, got $sent" } }
    } finally {
        if (!released) touch(MotionEvent.ACTION_CANCEL, .7f)
    }
}
