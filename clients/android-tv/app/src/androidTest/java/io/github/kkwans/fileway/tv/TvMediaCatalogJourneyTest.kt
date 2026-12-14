package io.github.kkwans.fileway.tv

import android.os.Build
import android.os.SystemClock
import androidx.lifecycle.ViewModelProvider
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.Configurator
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.UiObject2
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/** Uses a task-owned emulator and a loopback fixture; it is not projector acceptance. */
@RunWith(AndroidJUnit4::class)
class TvMediaCatalogJourneyTest {
    @Test fun browseDetailBackRestoresAUsableFocus() {
        val args = InstrumentationRegistry.getArguments()
        assumeTrue("Requires a task-owned emulator and loopback fixture", Build.FINGERPRINT.contains("generic") &&
            args.getString("fixture_url") != null && args.getString("fixture_username") != null && args.getString("fixture_password") != null)
        val url = requireNotNull(args.getString("fixture_url"))
        require(url.startsWith("http://127.0.0.1:"))
        val username = requireNotNull(args.getString("fixture_username"))
        val password = requireNotNull(args.getString("fixture_password"))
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
                scenario.onActivity { model.login(url, username, password) }
                await("fixture login", 40_000) { model.state.value.connected && !model.state.value.busy }
                activate(device, "影视", 30_000)
                await("media home", 45_000) { device.findObject(By.text("查看影片")) != null }
                capture(device, "catalog-home.png")
                activate(device, "查看影片", 15_000)
                await("media detail", 45_000) { device.findObject(By.text("查看片源")) != null }
                capture(device, "catalog-detail.png")
                device.pressBack()
                await("return to media home", 30_000) { device.findObject(By.text("查看影片")) != null }
                await("original action regains focus", 10_000) { focusedAction(device, "查看影片") }
                capture(device, "catalog-return.png")
                device.pressDPadRight()
                await("remote moves to play", 10_000) { focusedAction(device, "播放") }
                capture(device, "catalog-remote-focus.png")
                scenario.onActivity { model.media.close() }
            }
        } finally { config.waitForIdleTimeout = previousIdle }
    }

    private fun focusedAction(device: UiDevice, text: String): Boolean {
        var node = device.findObject(By.text(text)) ?: return false
        while (!node.isClickable) node = node.parent ?: return false
        return node.isFocused || node.findObject(By.focused(true)) != null
    }

    private fun activate(device: UiDevice, text: String, timeout: Long) {
        var target: UiObject2? = null
        await(text, timeout) {
            var node = device.findObject(By.text(text))
            while (node != null && !node.isClickable) node = node.parent
            target = node
            node != null && node.isEnabled
        }
        requireNotNull(target).click()
    }

    private fun await(label: String, timeout: Long, condition: () -> Boolean) {
        val deadline = SystemClock.uptimeMillis() + timeout
        while (SystemClock.uptimeMillis() < deadline) {
            if (condition()) return
            SystemClock.sleep(100)
        }
        throw AssertionError("Timed out: $label")
    }

    private fun capture(device: UiDevice, name: String) {
        // Semantics can update before the frame and its focus transition render.
        device.waitForIdle(1_500)
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val directory = File(context.getExternalFilesDir(null), "media-catalog-acceptance").apply { mkdirs() }
        assertTrue(device.takeScreenshot(File(directory, name)))
    }
}
