package io.github.kkwans.fileway.tv

import android.content.pm.PackageManager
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
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.net.URI
import java.util.regex.Pattern

/** Validate the installation before TvActivity can restore or disconnect a session.
 * On a modern TV emulator, fixture_avd must match the AVD named by the emulator itself.
 * fixture_peer_url is optional for a second loopback origin of the same isolated backend. */
internal fun checkOwnedTvFixture(url: String, username: String, api28Backend: Boolean = false) {
    val instrumentation = InstrumentationRegistry.getInstrumentation()
    val app = instrumentation.targetContext
    val args = InstrumentationRegistry.getArguments()
    val device = UiDevice.getInstance(instrumentation)
    fun prop(key: String) = device.executeShellCommand("getprop $key").trim()
    check(BuildConfig.DEBUG && app.packageManager.hasSystemFeature(PackageManager.FEATURE_LEANBACK))
    check(prop("ro.kernel.qemu") == "1" || prop("ro.boot.qemu") == "1") { "A dedicated emulator is required" }
    check(username.isNotBlank()) { "Missing fixture username" }
    val legacyBackend = api28Backend && Build.VERSION.SDK_INT == 28
    if (Build.VERSION.SDK_INT == 34) {
        val avd = args.getString("fixture_avd")?.trim()
        check(!avd.isNullOrBlank() && avd == prop("ro.boot.qemu.avd_name").ifBlank { prop("ro.kernel.qemu.avd_name") }) {
            "fixture_avd must identify the running task-owned emulator"
        }
    } else if (!legacyBackend) {
        check(Build.FINGERPRINT.contains("generic")) { "Unsupported fixture emulator" }
    }
    fun origin(value: String): String {
        val uri = URI(value)
        check(uri.rawUserInfo == null && uri.rawQuery == null && uri.rawFragment == null &&
            uri.rawPath.orEmpty() in setOf("", "/") && !uri.host.isNullOrBlank()) { "Invalid fixture origin" }
        if (legacyBackend) check(uri.scheme in setOf("http", "https"))
        else check(uri.scheme == "http" && uri.host == "127.0.0.1" && uri.port in 1..65535) {
            "The fixture must use a loopback HTTP endpoint"
        }
        return value.trimEnd('/')
    }
    val allowed = mutableSetOf(origin(url))
    if (Build.VERSION.SDK_INT == 34) args.getString("fixture_peer_url")?.let { allowed += origin(it) }
    runBlocking(Dispatchers.IO) {
        val db = TvDatabase.get(app)
        check(db.profiles().profiles().first().all { it.address.trimEnd('/') in allowed }) {
            "Non-fixture profile present. Use an isolated TV installation."
        }
        db.openHelper.readableDatabase.query("SELECT COUNT(*) FROM accounts WHERE username IS NULL OR username <> ?",
            arrayOf(username)).use { cursor ->
            check(cursor.moveToFirst() && cursor.getLong(0) == 0L) { "Non-fixture account present" }
        }
    }
}

/** Uses a task-owned emulator and a loopback fixture; it is not projector acceptance. */
@RunWith(AndroidJUnit4::class)
class TvMediaCatalogJourneyTest {
    @Test fun browseDetailBackRestoresAUsableFocus() {
        val args = InstrumentationRegistry.getArguments()
        assumeTrue("Requires a task-owned emulator and loopback fixture",
            args.getString("fixture_url") != null && args.getString("fixture_username") != null && args.getString("fixture_password") != null)
        val url = requireNotNull(args.getString("fixture_url"))
        val username = requireNotNull(args.getString("fixture_username"))
        val password = requireNotNull(args.getString("fixture_password"))
        checkOwnedTvFixture(url, username)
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
                await("login opens the home ribbon", 30_000) {
                    model.shell.mediaDestination == TvDestination.HOME && device.hasObject(By.text("影视"))
                }
                await("home cards receive focus", 45_000) {
                    device.hasObject(By.text("作品详情")) && focusedCard(device) != null
                }
                val hasContinueBand = device.hasObject(By.text("继续观看"))
                if (hasContinueBand) assertTrue(device.pressDPadDown())
                await("recently added movie", 15_000) {
                    device.hasObject(By.text("新入库")) && focusedCard(device) != null
                }
                val expected = args.getString("fixture_catalog_title")?.takeIf(String::isNotBlank)
                val card = selectMovie(device, expected)
                capture(device, "catalog-home.png")
                device.findObjects(By.text("作品详情")).mapNotNull(::actionNode).single { it.isEnabled }.click()
                await("same work with accessible source picker", 45_000) {
                    device.findObjects(By.text(card.title)).any { actionNode(it) == null } &&
                        !device.hasObject(By.text("新入库")) &&
                        listOf("查看片源", "切换片源").any { label ->
                            device.findObjects(By.text(label)).any { actionNode(it)?.isEnabled == true }
                        }
                }
                capture(device, "catalog-detail.png")
                assertTrue(device.pressKeyCode(android.view.KeyEvent.KEYCODE_BACK))
                await("return to media home", 30_000) {
                    model.shell.mediaDestination == TvDestination.HOME && device.hasObject(By.text("作品详情"))
                }
                await("original recently added tile regains focus", 10_000) {
                    device.hasObject(By.text("新入库")) && focusedCard(device) == card.description
                }
                capture(device, "catalog-return.png")
                assertTrue(device.pressDPadUp())
                await("newly added keeps the selected title in its action row", 10_000) {
                    device.hasObject(By.text("新入库")) && focusedAction(device, Pattern.compile("播放"))
                }
                assertTrue(device.pressDPadRight())
                await("details for this film stay reachable", 10_000) {
                    device.hasObject(By.text("新入库")) && focusedAction(device, Pattern.compile("作品详情"))
                }
                assertTrue(device.pressDPadDown())
                await("down returns to the same cover", 10_000) { focusedCard(device) == card.description }
                if (hasContinueBand) {
                    assertTrue(device.pressDPadUp())
                    await("action row before previous shelf", 10_000) { focusedAction(device, Pattern.compile("播放")) }
                    assertTrue(device.pressDPadUp())
                    await("first band before entering the action row", 10_000) {
                        device.hasObject(By.text("继续观看")) && focusedCard(device) != null
                    }
                }
                assertTrue(device.pressDPadUp())
                val play = if (hasContinueBand) Pattern.compile("继续播放|续播.+") else Pattern.compile("播放")
                await("remote moves to play", 10_000) { focusedAction(device, play) }
                assertTrue(device.pressDPadRight())
                await("neighboring details action", 10_000) { focusedAction(device, Pattern.compile("作品详情")) }
                assertTrue(device.pressDPadLeft())
                await("remote returns to play", 10_000) { focusedAction(device, play) }
                capture(device, "catalog-remote-focus.png")
                scenario.onActivity { model.media.close() }
            }
        } finally { config.waitForIdleTimeout = previousIdle }
    }

    private data class SelectedMovie(val title: String, val description: String)

    private fun focusedCard(device: UiDevice): String? {
        val tile = device.findObjects(By.focused(true)).firstOrNull { it.isClickable && it.isEnabled } ?: return null
        // CinemaTile places the title and status on a child of the focusable Surface.
        val label = tile.contentDescription?.takeIf { it.isNotBlank() }
            ?: tile.findObject(By.desc(Pattern.compile(".+ .+")))?.contentDescription
        return label?.takeIf { ' ' in it }
    }

    private fun selectMovie(device: UiDevice, expected: String?): SelectedMovie {
        val visited = mutableSetOf<String>()
        while (true) {
            val description = requireNotNull(focusedCard(device))
            check(visited.add(description)) { "The recently added fixture has no matching playable movie" }
            val title = device.findObjects(By.textStartsWith(description.take(1)))
                .mapNotNull { it.text }.filter { it.isNotBlank() && description.startsWith("$it ") }
                .maxByOrNull { it.length }
            if (title != null && (expected == null || expected == title) && device.hasObject(By.text("播放"))) {
                return SelectedMovie(title, description)
            }
            assertTrue(device.pressDPadRight())
            await("next recently added tile", 5_000) {
                focusedCard(device)?.let { it != description } == true
            }
        }
    }

    private fun focusedAction(device: UiDevice, text: Pattern): Boolean =
        device.findObjects(By.text(text)).any { actionNode(it)?.let { action -> action.isFocused && action.isEnabled } == true }

    private fun actionNode(node: UiObject2) =
        generateSequence(node) { it.parent }.firstOrNull { it.isClickable }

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
        // Semantics can update before the frame and its focus transition render.
        device.waitForIdle(1_500)
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val directory = File(context.getExternalFilesDir(null), "media-catalog-acceptance").apply { mkdirs() }
        assertTrue(device.takeScreenshot(File(directory, name)))
    }
}
