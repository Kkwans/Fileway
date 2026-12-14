package io.github.kkwans.fileway.tv

import android.os.Build
import android.os.SystemClock
import android.util.Base64
import androidx.lifecycle.ViewModelProvider
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.Configurator
import androidx.test.uiautomator.UiDevice
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/** The caller supplies an owned local fixture; screenshots are evidence, not TV acceptance. */
@RunWith(AndroidJUnit4::class)
class TvProviderDisplayJourneyTest {
    @Test fun matchedMovieAndSeriesExposeTheirRealDescriptions() {
        val args = InstrumentationRegistry.getArguments()
        assumeTrue("Requires an owned emulator and provider fixture", Build.FINGERPRINT.contains("generic") &&
            listOf("fixture_url", "fixture_username", "fixture_password", "movie_title", "movie_plot", "series_title", "series_plot")
                .all { args.getString(it) != null })
        val url = requireNotNull(args.getString("fixture_url"))
        require(url.startsWith("http://127.0.0.1:"))
        fun decoded(name: String) = String(Base64.decode(requireNotNull(args.getString(name)), Base64.NO_WRAP), Charsets.UTF_8)
        val movie = decoded("movie_title")
        val moviePlot = decoded("movie_plot")
        val series = decoded("series_title")
        val seriesPlot = decoded("series_plot")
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
                    await("old session closed", 15_000) { !model.state.value.connected }
                }
                scenario.onActivity { model.login(url, requireNotNull(args.getString("fixture_username")),
                    requireNotNull(args.getString("fixture_password"))) }
                await("fixture login", 40_000) { model.state.value.connected && !model.state.value.busy }
                activate(device, "影视", 30_000)
                await("media home", 45_000) { device.findObject(By.text("查看影片")) != null }
                capture(device, "provider-home.png")
                openFeatured(device, movie)
                await("movie synopsis", 45_000) { device.findObject(By.textStartsWith(moviePlot)) != null }
                await("movie rating source", 15_000) { device.findObject(By.text("TMDB")) != null }
                capture(device, "provider-movie-detail.png")
                device.pressBack()
                await("media home return", 30_000) { device.findObject(By.text("查看影片")) != null }
                openFeatured(device, series)
                await("series synopsis", 45_000) { device.findObject(By.textStartsWith(seriesPlot)) != null }
                await("series rating source", 15_000) { device.findObject(By.text("TMDB")) != null }
                capture(device, "provider-series-detail.png")
                scenario.onActivity { model.media.close() }
            }
        } finally { config.waitForIdleTimeout = previousIdle }
    }

    private fun openFeatured(device: UiDevice, title: String) {
        repeat(5) {
            val isCurrent = device.findObjects(By.text(title)).any { it.visibleBounds.centerY() < device.displayHeight / 2 }
            if (isCurrent) {
                activate(device, "查看影片", 15_000)
                return
            }
            activate(device, "下一部", 15_000, description = true)
            SystemClock.sleep(200)
        }
        throw AssertionError("Expected featured work unavailable")
    }

    private fun activate(device: UiDevice, label: String, timeout: Long, description: Boolean = false) {
        val end = SystemClock.uptimeMillis() + timeout
        while (SystemClock.uptimeMillis() < end) {
            for (found in device.findObjects(if (description) By.desc(label) else By.text(label))) {
                var node = found
                while (!node.isClickable) node = node.parent ?: break
                if (node.isClickable && node.isEnabled) { node.click(); return }
            }
            device.pressDPadDown()
            SystemClock.sleep(150)
        }
        throw AssertionError("Provider fixture action unavailable")
    }

    private fun await(label: String, timeout: Long, condition: () -> Boolean) {
        val end = SystemClock.uptimeMillis() + timeout
        while (SystemClock.uptimeMillis() < end) {
            if (condition()) return
            SystemClock.sleep(100)
        }
        throw AssertionError("Timed out: $label")
    }

    private fun capture(device: UiDevice, name: String) {
        device.waitForIdle(2_000)
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val directory = File(context.getExternalFilesDir(null), "media-provider-acceptance").apply { mkdirs() }
        assertTrue(device.takeScreenshot(File(directory, name)))
    }
}
