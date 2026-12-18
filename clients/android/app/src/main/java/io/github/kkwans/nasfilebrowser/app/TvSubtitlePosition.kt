package io.github.kkwans.nasfilebrowser.app

import io.github.kkwans.fileway.remote.RemoteSnapshot
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withTimeoutOrNull

internal fun RemoteSnapshot.subtitlePosition(): Float? {
    if (scene != "VIDEO") return null
    val appearance = content.optJSONObject("playback")?.optJSONObject("subtitleAppearance")
    val value = (appearance?.opt("verticalOffset") as? Number)?.toDouble() ?: return null
    return value.takeIf { it in -1.0..1.0 }?.toFloat()
}

private fun RemoteSnapshot.sameVideo(other: RemoteSnapshot?) =
    other != null && other.scene == "VIDEO" && connectionId == other.connectionId &&
        sessionEpoch == other.sessionEpoch && mediaEpoch == other.mediaEpoch

/** Main-thread writer owned by the remote model, so dismissing the sheet cannot
 * drop the last change. Each write consumes a retained receipt on the TV. */
internal class TvSubtitlePosition(
    private val current: () -> RemoteSnapshot?,
    private val start: (suspend () -> Unit) -> Unit,
    private val write: suspend (RemoteSnapshot, Float) -> Unit,
) {
    internal data class Preview(val snapshot: RemoteSnapshot, val value: Float, val confirmedAt: Long? = null) {
        fun shownOn(other: RemoteSnapshot): Float? = value.takeIf {
            snapshot.sameVideo(other) && (confirmedAt == null || other.revision < confirmedAt)
        }
    }
    private class Drag(val snapshot: RemoteSnapshot, var target: Float) {
        var release = CompletableDeferred<Unit>()
    }
    private var drag: Drag? = null
    private val mutable = MutableStateFlow<Preview?>(null)
    val preview = mutable.asStateFlow()

    fun onSnapshot(snapshot: RemoteSnapshot?) {
        val previous = mutable.value ?: return
        if (!previous.snapshot.sameVideo(snapshot) || snapshot?.subtitlePosition() == null) {
            val retired = drag
            drag = null
            mutable.value = null
            retired?.release?.complete(Unit)
        } else if (previous.confirmedAt != null && snapshot.revision > previous.confirmedAt) {
            mutable.value = null
        }
    }

    fun change(snapshot: RemoteSnapshot, value: Float) {
        val actual = current()
        if (value !in -1f..1f || !snapshot.sameVideo(actual)) return
        val confirmed = actual?.subtitlePosition() ?: return
        val active = drag?.takeIf { it.snapshot.sameVideo(snapshot) }
        if (active == null && value == confirmed) return
        mutable.value = Preview(snapshot, value)
        if (active != null) {
            active.target = value
            if (active.release.isCompleted) active.release = CompletableDeferred()
            return
        }
        val edit = Drag(snapshot, value)
        drag = edit
        start {
            try {
                while (drag === edit && snapshot.sameVideo(current())) {
                    val sent = edit.target
                    write(snapshot, sent)
                    if (drag !== edit) break
                    // Preview immediately, sample while dragging, and flush the latest on release.
                    withTimeoutOrNull(180L) { edit.release.await() }
                    if (drag !== edit || !snapshot.sameVideo(current())) break
                    if (edit.target == sent) {
                        // The TV publishes its new snapshot before the command result.
                        // Keep the thumb stable until Compose has received that revision.
                        mutable.value = mutable.value?.copy(confirmedAt = current()?.revision)
                        break
                    }
                }
            } catch (failure: Exception) {
                if (failure is CancellationException || drag === edit && snapshot.sameVideo(current())) throw failure
            } finally {
                if (drag === edit) {
                    drag = null
                    if (mutable.value?.confirmedAt == null) mutable.value = null
                }
            }
        }
    }

    fun finish(snapshot: RemoteSnapshot) {
        drag?.takeIf { it.snapshot.sameVideo(snapshot) }?.release?.complete(Unit)
    }
}
