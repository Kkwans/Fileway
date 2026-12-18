package io.github.kkwans.fileway.tv

import android.os.SystemClock
import androidx.lifecycle.ViewModelProvider
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.Configurator
import androidx.test.uiautomator.UiDevice
import io.github.kkwans.nasfilebrowser.app.mediaKey
import io.github.kkwans.nasfilebrowser.data.VideoDecodePolicy
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/** Uses a task-owned emulator and loopback fixture; it is not projector acceptance. */
@RunWith(AndroidJUnit4::class)
class TvFileDetailsJourneyTest {
    @Test fun fileDetailsRemainReachableAfterPlaybackReturn() {
        val args = InstrumentationRegistry.getArguments()
        assumeTrue("Requires a task-owned emulator and loopback fixture",
            args.getString("fixture_url") != null && args.getString("fixture_username") != null && args.getString("fixture_password") != null)
        val url = requireNotNull(args.getString("fixture_url"))
        val username = requireNotNull(args.getString("fixture_username"))
        val password = requireNotNull(args.getString("fixture_password"))
        checkOwnedTvFixture(url, username)
        val movie = args.getString("fixture_movie")?.takeIf(String::isNotBlank) ?: "Owned Catalog Film.mp4"
        val device = UiDevice.getInstance(InstrumentationRegistry.getInstrumentation())
        val config = Configurator.getInstance()
        val previousIdle = config.waitForIdleTimeout
        config.waitForIdleTimeout = 0
        try {
            ActivityScenario.launch(TvActivity::class.java).use { scenario ->
                lateinit var model: TvModel
                scenario.onActivity { model = ViewModelProvider(it)[TvModel::class.java] }
                await("login screen", 30_000) { !model.state.value.restoring }
                if (model.state.value.connected) {
                    scenario.onActivity { model.disconnect() }
                    await("fixture session closed", 15_000) { !model.state.value.connected }
                }
                scenario.onActivity {
                    model.media.setVideoDecodePolicy(VideoDecodePolicy.SOFTWARE)
                    model.login(url, username, password)
                }
                await("fixture login", 40_000) { model.state.value.connected && !model.state.value.busy }
                scenario.onActivity { model.navigate(TvRoute.FILES); model.browse("/Cinema", "/Cinema", false) }
                await("owned folder", 30_000) {
                    model.shell.selected == TvDestination.FILES && model.state.value.route == TvRoute.FILES &&
                        model.state.value.path == "/Cinema" && !model.state.value.busy
                }
                val file = model.state.value.files.single { it.name == movie }
                await("file focus", 20_000) { focusedAction(device, movie) }
                assertTrue(device.pressDPadCenter())
                await("decoded video frame", 45_000) {
                    model.media.state.value.file?.mediaKey == file.mediaKey && model.media.player.state.value.firstFrameRendered
                }
                repeat(3) {
                    if (model.media.state.value.file != null) { device.pressBack(); SystemClock.sleep(250) }
                }
                await("return to owned folder", 20_000) {
                    model.media.state.value.file == null && model.state.value.path == "/Cinema"
                }
                await("original file focus", 20_000) { focusedAction(device, movie) && model.anchor().key == file.mediaKey }
                // The preview is to the right of the last column. In a multi-file grid,
                // switching to the list keeps our movie selected while entering that pane.
                val split = device.hasObject(By.text("播放视频"))
                val switchToList = split && model.state.value.grid && model.state.value.files.size > 1
                try {
                    if (switchToList) {
                        scenario.onActivity { model.toggleLayout() }
                        await("same movie after layout change", 15_000) {
                            device.hasObject(By.desc("切换网格")) && focusedAction(device, movie) && model.anchor().key == file.mediaKey
                        }
                    }
                    if (split) {
                        assertTrue(device.pressDPadRight())
                        await("preview play button", 10_000) { focusedAction(device, "播放视频") }
                        assertTrue(device.pressDPadRight())
                        await("preview details button", 10_000) { focusedAction(device, "详情") }
                        assertTrue(device.pressDPadCenter())
                    } else activateRemote(device, "详情", 20_000)
                    await("details actions for the played file", 15_000) {
                        device.hasObject(By.text(file.path)) && device.hasObject(By.text("加入收藏"))
                    }
                    capture(device, "file-details-after-playback.png")
                    assertTrue(device.pressKeyCode(android.view.KeyEvent.KEYCODE_BACK))
                    try {
                        await("restore details control", 15_000) { focusedAction(device, "详情") }
                    } catch (failure: AssertionError) {
                        capture(device, "file-details-return-failed.png")
                        val selected = device.findObject(By.focused(true))
                        throw AssertionError("Detail trigger lost focus, split=$split, bounds=${selected?.visibleBounds}", failure)
                    }
                    if (split) {
                        assertTrue(device.pressDPadLeft())
                        await("return through the preview play button", 10_000) { focusedAction(device, "播放视频") }
                        assertTrue(device.pressDPadLeft())
                    } else assertTrue(device.pressDPadDown())
                    try {
                        await("return to file", 15_000) {
                            focusedAction(device, movie) && model.anchor().key == file.mediaKey
                        }
                    } catch (failure: AssertionError) {
                        capture(device, "file-row-return-failed.png")
                        val focused = device.findObject(By.focused(true))
                        throw AssertionError("File focus missing, bounds=${focused?.visibleBounds}, " +
                            "anchorMatches=${model.anchor().key == file.mediaKey}", failure)
                    }
                } finally {
                    if (switchToList && !model.state.value.grid) scenario.onActivity { model.toggleLayout() }
                }
            }
        } finally { config.waitForIdleTimeout = previousIdle }
    }

    private fun focusedAction(device: UiDevice, text: String): Boolean {
        return (device.findObjects(By.desc(text)) + device.findObjects(By.text(text))).any { node ->
            generateSequence(node) { it.parent }.take(8).any { it.isClickable && it.isEnabled && it.isFocused }
        }
    }

    private fun activateRemote(device: UiDevice, text: String, timeout: Long) {
        val end = SystemClock.uptimeMillis() + timeout
        while (SystemClock.uptimeMillis() < end) {
            var target = device.findObject(By.desc(text)) ?: device.findObject(By.text(text))
            while (target != null && !target.isFocusable) target = target.parent
            if (target?.isFocused == true) { device.pressDPadCenter(); return }
            val current = device.findObject(By.focused(true))
            if (target == null || current == null) device.pressDPadUp()
            else {
                val from = current.visibleBounds
                val to = target.visibleBounds
                val dx = to.centerX() - from.centerX()
                val dy = to.centerY() - from.centerY()
                if (kotlin.math.abs(dx) > kotlin.math.abs(dy)) {
                    if (dx < 0) device.pressDPadLeft() else device.pressDPadRight()
                } else if (dy < 0) device.pressDPadUp() else device.pressDPadDown()
            }
            SystemClock.sleep(100)
        }
        throw AssertionError("Remote target not reachable: $text")
    }

    private fun await(label: String, timeout: Long, condition: () -> Boolean) {
        val deadline = SystemClock.uptimeMillis() + timeout
        while (SystemClock.uptimeMillis() < deadline) {
            try {
                if (condition()) return
            } catch (_: androidx.test.uiautomator.StaleObjectException) {
                // A network result can replace the accessibility subtree while it is being read.
            }
            SystemClock.sleep(100)
        }
        throw AssertionError("Timed out: $label")
    }

    private fun capture(device: UiDevice, name: String) {
        device.waitForIdle(1_500)
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val directory = File(context.getExternalFilesDir(null), "media-catalog-acceptance").apply { mkdirs() }
        assertTrue(device.takeScreenshot(File(directory, name)))
    }
}
