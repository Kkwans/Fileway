package io.github.kkwans.nasfilebrowser.app

import io.github.kkwans.fileway.remote.RemoteSnapshot
import io.github.kkwans.nasfilebrowser.ui.canSwitchHdrMode
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class TvSubtitlePositionTest {
    private fun video(position: Any? = 0.0, revision: Long = 1): RemoteSnapshot {
        val playback = JSONObject().put("hdrMode", "AUTO")
            .put("subtitleAppearance", JSONObject().put("verticalOffset", position))
        return RemoteSnapshot("one", 2, 3, revision, "VIDEO", JSONObject(), JSONObject().put("playback", playback))
    }

    @Test fun optionalControlsRequireTheirOwnCapabilities() {
        val legacy = video(null)
        assertNull(legacy.subtitlePosition())
        assertNull(video("0.6").subtitlePosition())
        assertNull(video(1.00000001).subtitlePosition())
        assertTrue(legacy.canSwitchHdrMode())
        legacy.content.put("catalog", JSONObject())
        assertFalse(legacy.canSwitchHdrMode())
        val other = video(-.5)
        other.content.getJSONObject("playback").put("hdrModeAvailable", false)
        assertFalse(other.canSwitchHdrMode())
        assertEquals(-.5f, other.subtitlePosition())
    }

    @Test fun dragCoalescesBehindOneWriteAndKeepsTheThumbUntilTheFinalSnapshot() = runBlocking {
        val initial = video()
        var current = initial
        val first = CompletableDeferred<Unit>()
        val sent = mutableListOf<Float>()
        lateinit var job: Job
        val position = TvSubtitlePosition({ current }, { task -> job = launch(start = CoroutineStart.UNDISPATCHED) { task() } }) { _, value ->
            sent += value
            if (sent.size == 1) first.await()
            current = video(value, current.revision + 1)
        }
        position.change(initial, .1f)
        position.change(initial, .9f)
        position.change(initial, -.4f)
        position.finish(initial)
        assertEquals(listOf(.1f), sent)
        assertEquals(-.4f, position.preview.value?.shownOn(initial))
        first.complete(Unit)
        job.join()
        assertEquals(listOf(.1f, -.4f), sent)
        assertEquals(-.4f, position.preview.value?.shownOn(video(.1, revision = 2)))
        assertNull(position.preview.value?.shownOn(current))
        assertEquals(-.4f, current.subtitlePosition())
    }

    @Test fun aRetiredGestureCannotWriteTheNewVideoOrRestoreAnOldPosition() = runBlocking {
        val initial = video()
        var current = initial
        val first = CompletableDeferred<Unit>()
        val sent = mutableListOf<Float>()
        lateinit var job: Job
        val position = TvSubtitlePosition({ current }, { task -> job = launch(start = CoroutineStart.UNDISPATCHED) { task() } }) { _, value ->
            sent += value
            first.await()
        }
        position.change(initial, -.5f)
        position.change(initial, 1f)
        current = video().copy(mediaEpoch = 4)
        position.onSnapshot(current)
        position.change(initial, .7f)
        first.complete(Unit)
        job.join()
        assertNull(position.preview.value)
        assertEquals(listOf(-.5f), sent)
    }

    @Test fun aRejectedPositionReturnsToTheReportedValueWithoutReplay() = runBlocking {
        val initial = video(.8)
        lateinit var send: suspend () -> Unit
        var writes = 0
        val position = TvSubtitlePosition({ initial }, { send = it }) { _, _ ->
            writes++
            error("rejected")
        }
        position.change(initial, 0f)
        position.finish(initial)
        assertEquals(0f, position.preview.value?.shownOn(initial))
        assertTrue(runCatching { send() }.exceptionOrNull() is IllegalStateException)
        assertNull(position.preview.value)
        assertEquals(1, writes)
    }
}
