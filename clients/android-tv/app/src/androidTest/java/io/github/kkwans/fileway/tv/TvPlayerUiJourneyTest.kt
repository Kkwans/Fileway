package io.github.kkwans.fileway.tv

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.Rect
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.os.Build
import android.os.SystemClock
import android.view.PixelCopy
import android.view.View
import android.view.ViewGroup
import android.view.KeyEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo
import android.view.inputmethod.EditorInfo
import androidx.media3.exoplayer.mediacodec.MediaCodecSelector
import androidx.core.view.accessibility.AccessibilityNodeInfoCompat
import androidx.lifecycle.ViewModelProvider
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.Configurator
import androidx.test.uiautomator.UiDevice
import io.github.kkwans.nasfilebrowser.app.mediaKey
import io.github.kkwans.nasfilebrowser.data.TextSubtitleAppearance
import io.github.kkwans.nasfilebrowser.data.SearchScope
import io.github.kkwans.nasfilebrowser.data.VideoDecodePolicy
import io.github.kkwans.nasfilebrowser.player.NativePlayer
import io.github.kkwans.nasfilebrowser.player.PlayerViewport
import java.io.File
import java.net.URI
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.math.abs
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

/** Owned fixture, actual TV Activity, input and software-decoded SDR frames.
 * Captures are for human visual review; this does not establish HDR, Q1, audio,
 * long-track, empty-state or visual-design acceptance. */
@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
@RunWith(AndroidJUnit4::class)
class TvPlayerUiJourneyTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val device = UiDevice.getInstance(instrumentation)
    private val movieName = InstrumentationRegistry.getArguments().getString("fixture_movie")
        ?.takeIf { it == "FilewayVisual.mp4" } ?: "Fileway owned 150s +%# fixture.mp4"
    private val subtitleName = "Fileway owned timeline.srt"
    private lateinit var evidence: File
    private var stage = "arguments"
    private val checks = mutableListOf<String>()
    private val screenshots = mutableListOf<String>()
    private val backWindows = mutableListOf<JSONObject>()
    private var backLogStatus = "not captured"
    private var model: TvModel? = null
    private var fixtureUrl = ""
    private var fixturePassword = ""

    @Test fun systemSubtitleFolderGrantSupportsRemoteImport() = verifyOwnedLocalSubtitle(legacy = false)

    @Test fun androidNineSharedStorageGrantSupportsSubtitleImport() = verifyOwnedLocalSubtitle(legacy = true)

    @Test fun seekingAfterPlaybackEndsKeepsTheVideoPausedUntilPlay() = runBlocking {
        val movie = File(instrumentation.targetContext.cacheDir, "owned-eof-${System.nanoTime()}.mp4")
        instrumentation.context.assets.open("media/tv-owned-source.mp4").use { input ->
            movie.outputStream().use { input.copyTo(it) }
        }
        val scenario = ActivityScenario.launch(TvActivity::class.java)
        var ownedPlayer: NativePlayer? = null
        var ownedViewport: PlayerViewport? = null
        try {
            scenario.onActivity { activity ->
                val viewport = PlayerViewport(activity).also { ownedViewport = it }
                (activity.window.decorView as ViewGroup).addView(viewport, ViewGroup.LayoutParams(640, 360))
                ownedPlayer = NativePlayer(activity).also {
                    it.attach(viewport)
                    it.open(Uri.fromFile(movie).toString(), videoDecodePolicy = VideoDecodePolicy.SOFTWARE)
                }
            }
            val player = requireNotNull(ownedPlayer)
            val ready = withTimeout(20_000) {
                player.state.first { it.firstFrameRendered && it.playing && it.seekable && it.durationMs > 2_000 }
            }
            suspend fun finishPlayback() {
                scenario.onActivity { player.seek(ready.durationMs - 500) }
                withTimeout(15_000) { player.state.first { it.ended } }
            }
            finishPlayback()
            scenario.onActivity { player.seek(1_000) }
            val afterSeek = withTimeout(15_000) {
                player.state.first { !it.ended && !it.seeking && it.positionMs in 750L..2_500L }
            }
            assertFalse("Seek from EOF restarted playback", afterSeek.playing)
            scenario.onActivity {
                assertFalse(player.wantsPlay)
                player.toggle()
            }
            withTimeout(10_000) { player.state.first { it.playing && it.positionMs > 1_150 } }
            finishPlayback()
            scenario.onActivity { player.toggle() }
            val replay = withTimeout(15_000) {
                player.state.first { it.playing && !it.seeking && it.positionMs in 1L..2_000L }
            }
            assertEquals(ready.mediaGeneration, replay.mediaGeneration)
        } finally {
            withContext(NonCancellable) {
                scenario.onActivity {
                    ownedPlayer?.release()
                    ownedViewport?.let { (it.parent as? ViewGroup)?.removeView(it) }
                }
                scenario.close()
                movie.delete()
            }
        }
    }

    @Test fun hardwareOnlyReportsMissingVideoDecoder() {
        val avcDecoders = MediaCodecSelector.DEFAULT.getDecoderInfos("video/avc", false, false)
        assumeTrue("Run on an owned TV without an AVC hardware decoder",
            avcDecoders.any { it.softwareOnly } && avcDecoders.none { it.hardwareAccelerated })
        val movie = File(instrumentation.targetContext.cacheDir, "owned-decoder-${System.nanoTime()}.mp4")
        instrumentation.context.assets.open("media/tv-owned-source.mp4").use { input ->
            movie.outputStream().use { input.copyTo(it) }
        }
        val scenario = ActivityScenario.launch(TvActivity::class.java)
        var ownedPlayer: NativePlayer? = null
        var ownedViewport: PlayerViewport? = null
        val url = Uri.fromFile(movie).toString()
        try {
            scenario.onActivity { activity ->
                val viewport = PlayerViewport(activity).also { ownedViewport = it }
                (activity.window.decorView as ViewGroup).addView(viewport, ViewGroup.LayoutParams(640, 360))
                ownedPlayer = NativePlayer(activity).also {
                    it.attach(viewport)
                    it.open(url, videoDecodePolicy = VideoDecodePolicy.HARDWARE)
                }
            }
            val player = requireNotNull(ownedPlayer)
            waitFor("hardware-only reports the missing video decoder", 20_000) { player.state.value.error != null }
            val failed = player.state.value
            assertTrue(failed.error.orEmpty().startsWith("没有可用的硬件视频解码器"))
            assertFalse(failed.firstFrameRendered)
            assertFalse(failed.canSavePosition)
        } finally {
            scenario.onActivity {
                ownedPlayer?.release()
                ownedViewport?.let { (it.parent as? ViewGroup)?.removeView(it) }
            }
            scenario.close()
            movie.delete()
        }
    }

    @Test fun ownedSearchWithAndroidNineTvKeyboard() {
        val args = InstrumentationRegistry.getArguments()
        val runId = args.getString("ownedSearchRun")
        assumeTrue("Use the owned Android 9 TV with its search fixture",
            Build.VERSION.SDK_INT == 28 && runId?.matches(Regex("[a-z0-9]+")) == true)
        fixtureUrl = requireNotNull(args.getString("fixture_url"))
        val uri = URI(fixtureUrl)
        check(uri.scheme == "http" && uri.host == "10.0.2.2" && uri.port in 1..65535 && uri.rawPath.isEmpty())
        evidence = File(requireNotNull(instrumentation.targetContext.getExternalFilesDir(null)), "tv-search-$runId")
            .apply { check(mkdir()) }
        val config = Configurator.getInstance()
        val priorIdle = config.waitForIdleTimeout
        config.waitForIdleTimeout = 0
        val scenario = ActivityScenario.launch(TvActivity::class.java)
        val keyword = "FilewayVisual"
        val movie = "$keyword.mp4"
        fun keyboardShown() = "mInputShown=true" in device.executeShellCommand("dumpsys input_method")
        fun enterQuery() {
            touch("搜索", leftmost = true)
            waitFor("TV keyboard opens", test = ::keyboardShown)
            assertFalse(node("开始搜索", actionable = true)?.isEnabled == true)
            device.executeShellCommand("input text $keyword")
            waitFor("search action is enabled") { node("开始搜索", actionable = true)?.isEnabled == true }
        }
        fun results(scope: SearchScope) {
            waitFor("search returns the owned result") {
                requireNotNull(model).state.value.let { it.search && it.searchDone && it.searchQuery == keyword &&
                    it.searchScope == scope && it.files.any { file -> file.name == movie } }
            }
            waitFor("search hides keyboard") { !keyboardShown() }
            waitVisible("搜索结果")
            waitVisible(movie, actionable = true)
        }
        fun backToCinema() {
            assertTrue(device.pressBack())
            waitFor("return to the same directory") {
                requireNotNull(model).state.value.let { it.path == "/Cinema" && !it.search && !it.busy }
            }
        }
        try {
            scenario.onActivity { model = ViewModelProvider(it)[TvModel::class.java] }
            val tv = requireNotNull(model)
            waitFor("saved fixture login", 35_000) { !tv.state.value.restoring && tv.state.value.connected && !tv.state.value.busy }
            val owner = requireNotNull(tv.context)
            check(owner.profile.address.trimEnd('/') == fixtureUrl && owner.account.username == "tv-fixture")
            touch("文件", leftmost = true)
            waitFor("root ready") { tv.state.value.route == TvRoute.FILES && tv.state.value.path == "/" && !tv.state.value.busy }
            touch("Cinema")
            waitFor("Cinema ready") { tv.state.value.path == "/Cinema" && !tv.state.value.busy }

            enterQuery()
            val submit = bounds("开始搜索")
            val windowDump = device.executeShellCommand("dumpsys window windows")
            val window = Regex("mCurrentFocus=Window\\{([^ ]+)").find(windowDump)!!.groupValues[1]
            val windowBlock = windowDump.substringAfter("Window{$window ").substringBefore("Window #")
            val bottom = Regex("visible=\\[0,0]\\[\\d+,(\\d+)]").find(windowBlock)!!.groupValues[1].toInt()
            val density = instrumentation.targetContext.resources.displayMetrics.density
            assertTrue("Submit must fit entirely above the keyboard: $submit / $bottom", submit.bottom <= bottom)
            assertTrue("Submit retains its full target height", submit.height() >= (48 * density).toInt())
            capture("01-search-keyboard.png")
            touch("开始搜索")
            results(SearchScope.CURRENT)
            capture("02-search-results.png")
            backToCinema()

            enterQuery()
            assertTrue(device.pressBack())
            waitFor("Back only closes the keyboard") { !keyboardShown() && node("开始搜索", actionable = true)?.isEnabled == true }
            moveUntil("包含子目录", "down", 3)
            assertTrue(device.pressDPadCenter())
            capture("03-search-scope.png")
            moveUntil("开始搜索", "up", 3)
            assertTrue(device.pressDPadCenter())
            results(SearchScope.RECURSIVE)
            backToCinema()

            val scopeBeforeImeSearch = tv.state.value.searchScope
            enterQuery()
            val options = Regex("imeOptions=0x([0-9a-f]+)").findAll(device.executeShellCommand("dumpsys input_method"))
                .last().groupValues[1].toInt(16)
            assertEquals(EditorInfo.IME_ACTION_SEARCH, options and EditorInfo.IME_MASK_ACTION)
            assertTrue(device.pressKeyCode(KeyEvent.KEYCODE_ENTER))
            results(scopeBeforeImeSearch)
            backToCinema()
            File(evidence, "result.json").writeText(JSONObject().put("status", "PASS").put("keyboardTop", bottom)
                .put("submitBounds", submit.toShortString()).put("imeAction", options and EditorInfo.IME_MASK_ACTION)
                .put("checks", JSONArray(listOf("touch while keyboard open", "Back retains query", "D-pad changes scope and submits",
                    "IME search", "visible result", "return to Cinema"))).toString(2))
        } catch (failure: Throwable) {
            runCatching { capture("failure.png") }
            throw failure
        } finally {
            scenario.close()
            config.waitForIdleTimeout = priorIdle
        }
    }

    private fun verifyOwnedLocalSubtitle(legacy: Boolean) {
        val args = InstrumentationRegistry.getArguments()
        val runId = args.getString("ownedSafRun")
        assumeTrue("Use an isolated TV and an owned system-picker folder", runId?.matches(Regex("[a-z0-9]+")) == true)
        check(Build.VERSION.SDK_INT in setOf(28, 35))
        fixtureUrl = requireNotNull(args.getString("fixture_url"))
        val uri = URI(fixtureUrl)
        check(uri.scheme == "http" && uri.host == "10.0.2.2" && uri.port in 1..65535 && uri.rawPath.isEmpty())
        val folderName = "Fileway SAF $runId"
        val captionName = "Owned TV local caption.srt"
        val caption = "OWNED TV LOCAL CAPTION"
        val remote = args.getString("ownedSafRemote") == "true"
        check(!legacy || (Build.VERSION.SDK_INT == 28 && !remote))
        evidence = File(requireNotNull(instrumentation.targetContext.getExternalFilesDir(null)), "tv-saf-$runId")
            .apply { check(mkdir()) }
        val config = Configurator.getInstance()
        val priorIdle = config.waitForIdleTimeout
        config.waitForIdleTimeout = 0
        val scenario = ActivityScenario.launch(TvActivity::class.java)
        var grantId: String? = null
        var ownerKey: String? = null
        var originalPolicy: VideoDecodePolicy? = null
        fun press(label: String) {
            waitFor("TV action $label") {
                if (Build.VERSION.SDK_INT >= 34) instrumentation.uiAutomation.clearCache()
                node(label, actionable = true)?.performAction(AccessibilityNodeInfo.ACTION_CLICK) == true
            }
        }
        try {
            mark("owned saved TV account")
            scenario.onActivity { model = ViewModelProvider(it)[TvModel::class.java] }
            val tv = requireNotNull(model)
            waitFor("saved fixture login", 35_000) { !tv.state.value.restoring && tv.state.value.connected }
            val owner = requireNotNull(tv.context)
            check(owner.profile.address.trimEnd('/') == fixtureUrl && owner.account.username == "tv-fixture")
            ownerKey = owner.account.key
            assertTrue("The new shared folder must be unavailable before granting it", runBlocking {
                tv.media.localSubtitles.remoteRoots(owner.account.key).none { it.label == folderName }
            })
            originalPolicy = tv.media.playbackPreferences.videoDecodePolicy.value
            scenario.onActivity { tv.media.setVideoDecodePolicy(VideoDecodePolicy.SOFTWARE); tv.navigate(TvRoute.FILES); tv.browse("/Cinema", "/Cinema", false) }
            waitFor("owned Cinema", 25_000) { tv.state.value.path == "/Cinema" && !tv.state.value.busy }
            val movie = tv.state.value.files.single { it.name == movieName }
            scenario.onActivity { tv.open(movie, listOf(movie)) }
            waitFor("video ready", 30_000) { tv.media.player.state.value.firstFrameRendered && tv.media.canSeek }
            scenario.onActivity { tv.media.pause(); tv.media.seek(6_000); tv.media.subtitlesOff() }
            waitFor("paused owned frame", 20_000) {
                !tv.media.player.wantsPlay && abs(tv.media.sourcePosition() - 6_000L) < 500L &&
                    !tv.media.player.state.value.seeking && tv.media.player.state.value.selectedSubtitle == -1
            }
            val generation = tv.media.player.state.value.mediaGeneration
            val epoch = tv.media.controlEpoch
            mark("open actual TV subtitle permission UI")
            waitVisible("播放进度", actionable = true)
            waitFocus("继续播放")
            assertTrue(device.pressDPadDown())
            waitVisible("播放列表", actionable = true)
            press("字幕")
            press("添加字幕")
            press("本机字幕")
            if (legacy) {
                assertFalse(tv.media.localSubtitles.hasLegacyRead)
                press("允许读取共享存储")
                fun allow() = listOf("Allow", "允许").firstNotNullOfOrNull { label ->
                    device.findObject(By.text(label))?.takeIf {
                        it.applicationPackage in setOf("com.google.android.packageinstaller", "com.android.packageinstaller")
                    }
                }
                waitFor("Android 9 system storage permission") {
                    allow() != null
                }
                capture("system-storage-read-confirmation.png")
                requireNotNull(allow()).click()
                waitFor("shared subtitle storage available") { tv.media.localSubtitles.hasLegacyRead && node("电视共享存储") != null }
                press("电视共享存储")
                activate("Download")
            } else {
                press("授权文件夹")
                record("WAITING_FOR_GRANT")
                grantOwnedFolderWithSystemPicker(folderName)
                waitFor("system folder grant shown on TV", 60_000) { node("文件夹已授权") != null }
                val grant = runBlocking { tv.media.localSubtitles.remoteRoots(owner.account.key).single { it.label == folderName } }
                grantId = requireNotNull(grant.grantId)
                assertTrue(grant.detail.orEmpty().contains("已授权"))
                capture("tv-folder-granted.png")
            }
            if (remote) {
                press("关闭面板")
            } else {
                press(folderName)
                press(captionName)
                waitFor("local track selected") { tv.media.player.state.value.selectedSubtitle >= 0 }
            }
            mark(if (remote) "phone selects TV SAF document" else "TV selects authorized local subtitle")
            // Keep this Activity and its authenticated TV host in the foreground.
            if (remote) record("GRANTED")
            waitFor("subtitle cue reaches the TV viewport", 90_000) { containsCue(scenario, caption) }
            val player = tv.media.player.state.value
            val key = tv.media.player.importedSubtitleIdentity(player.selectedSubtitle)?.sourceKey.orEmpty()
            assertTrue(key.startsWith(if (remote) "external:remote:" else "external:local:"))
            assertEquals(generation, player.mediaGeneration)
            assertEquals(epoch, tv.media.controlEpoch)
            assertFalse(tv.media.player.wantsPlay)
            assertTrue(abs(tv.media.sourcePosition() - 6_000L) < 500L)
            capture("tv-saf-caption.png")
            if (remote) {
                record("RENDERED")
                waitFor("phone observed the rendered track", 35_000) { File(evidence, "phone-finished").isFile }
            }
            record("PASS")
        } catch (failure: Throwable) {
            runCatching { capture("failure.png") }
            record("FAIL", failure = failure)
            throw failure
        } finally {
            scenario.onActivity {
                val tv = model ?: return@onActivity
                grantId?.let { id -> check(tv.media.revokeLocalSubtitleTree(requireNotNull(ownerKey), id)) }
                tv.media.close()
                originalPolicy?.let(tv.media::setVideoDecodePolicy)
            }
            scenario.close()
            config.waitForIdleTimeout = priorIdle
        }
    }

    @Test fun ownedBrowsePlayerSubtitleAndBackJourney() {
        Configurator.getInstance().waitForIdleTimeout = 0
        evidence = File(requireNotNull(instrumentation.targetContext.getExternalFilesDir(null)),
            "tv-player-ui-journey-${System.currentTimeMillis()}").apply { check(mkdirs()) }
        var scenario: ActivityScenario<TvActivity>? = null
        var originalPolicy: VideoDecodePolicy? = null
        var originalAppearance: TextSubtitleAppearance? = null
        var failure: Throwable? = null
        var failedState: JSONObject? = null
        var environmentSafe = false
        var localFixture: File? = null
        val cleanupFailures = mutableListOf<String>()

        fun cleanup(name: String, action: () -> Unit) {
            try { action() } catch (error: Throwable) {
                cleanupFailures += "$name: ${error.javaClass.simpleName}: ${safe(error.message)}"
                if (failure == null) { stage = "cleanup/$name"; failure = error; failedState = stateSnapshot() }
            }
        }

        try {
            mark("arguments")
            val args = InstrumentationRegistry.getArguments()
            check(Build.VERSION.SDK_INT == 28) { "This journey is scoped to Android 9/API 28" }
            fixtureUrl = requireNotNull(args.getString("fixture_url")) { "fixture_url is required" }
            val username = requireNotNull(args.getString("fixture_username")) { "fixture_username is required" }
            fixturePassword = requireNotNull(args.getString("fixture_password")) { "fixture_password is required" }
            val uri = URI(fixtureUrl)
            check(username == "tv-fixture" && fixturePassword.isNotEmpty()) { "Only the owned fixture account is supported" }
            check(uri.scheme in setOf("http", "https") && !uri.host.isNullOrBlank() && uri.rawUserInfo == null &&
                uri.rawQuery == null && uri.rawFragment == null) { "Invalid fixture endpoint" }

            mark("verify isolated account storage")
            runBlocking {
                withContext(Dispatchers.IO) {
                    val database = TvDatabase.get(instrumentation.targetContext)
                    val profiles = database.profiles().profiles().first()
                    check(profiles.all { it.address.trimEnd('/') == fixtureUrl.trimEnd('/') }) {
                        "Non-fixture profile present; use a dedicated test device"
                    }
                    val otherAccounts = database.openHelper.readableDatabase
                        .query("SELECT COUNT(*) FROM accounts WHERE username <> ?", arrayOf("tv-fixture"))
                        .use { cursor -> check(cursor.moveToFirst()); cursor.getLong(0) }
                    check(otherAccounts == 0L) { "Non-fixture account present; use a dedicated test device" }
                }
            }
            environmentSafe = true
            checks += "isolated fixture account and profile checked before Activity launch"

            mark("launch and login")
            val launched = ActivityScenario.launch(TvActivity::class.java)
            scenario = launched
            lateinit var activity: TvActivity
            launched.onActivity {
                activity = it
                model = ViewModelProvider(it)[TvModel::class.java]
            }
            val tv = requireNotNull(model)
            waitFor("restore", 20_000) { !tv.state.value.restoring }
            if (tv.state.value.connected) {
                val current = requireNotNull(tv.context)
                check(current.profile.address.trimEnd('/') == fixtureUrl.trimEnd('/') && current.account.username == username) {
                    "Active session does not belong to the owned fixture"
                }
            } else {
                launched.onActivity { tv.login(fixtureUrl, username, fixturePassword) }
                waitFor("fixture login", 30_000) {
                    val login = tv.state.value
                    check(login.busy || login.connected || login.error == null) { "Fixture login failed: ${safe(login.error)}" }
                    login.connected && !login.busy
                }
            }
            check(tv.media.state.value.file == null) { "A player is already active; use a dedicated test Activity" }
            originalPolicy = tv.media.playbackPreferences.videoDecodePolicy.value
            originalAppearance = tv.media.playbackPreferences.textSubtitleAppearance.value
            launched.onActivity {
                tv.media.setVideoDecodePolicy(VideoDecodePolicy.SOFTWARE)
                // TvRoute.HOME is the legacy file dashboard. Enter Files from the
                // media ribbon just as a viewer does, without preselecting Files.
                tv.leaveFiles()
                tv.shell.showMedia(TvDestination.HOME)
            }
            waitFor("software decoder preference") { tv.media.playbackPreferences.videoDecodePolicy.value == VideoDecodePolicy.SOFTWARE }

            mark("browse fixture using touch and remote")
            touch("文件", leftmost = true)
            waitFor("file root") { tv.state.value.route == TvRoute.FILES && tv.state.value.path == "/" && !tv.state.value.busy }
            touch("Cinema")
            waitFor("owned Cinema directory") {
                tv.state.value.path == "/Cinema" && !tv.state.value.busy && tv.state.value.files.any { it.name == movieName }
            }
            waitVisible(movieName, actionable = true)
            capture("browse.png")
            activate(movieName)
            waitFor("decoded owned movie", 30_000) {
                val media = tv.media.state.value
                val player = tv.media.player.state.value
                check(media.error == null && player.error == null) { "Playback failed: ${safe(media.error ?: player.error)}" }
                media.file?.name == movieName && player.firstFrameRendered && (player.playing || player.ended)
            }
            // The isolated fixture retains its history across repeated runs.
            // Verify replay from an existing end marker before the pause journey.
            if (tv.media.player.state.value.ended) {
                mark("replay from saved end")
                waitFocus("重播")
                assertTrue(device.pressDPadCenter())
                waitFor("replay owned movie from saved end") {
                    val player = tv.media.player.state.value
                    player.playing && !player.ended && player.firstFrameRendered && tv.media.sourcePosition() < 10_000L
                }
                waitFor("replay HUD auto-hides", tv.state.value.controlsTimeoutSeconds * 1000L + 2_000L) {
                    tv.media.player.state.value.playing && node("播放进度") == null
                }
                checks += "ended playback offers replay and its HUD auto-hides after resuming"
            } else {
                assertNull("HUD must start hidden", node("播放进度"))
            }
            assertTrue("owned movie is playing", tv.media.player.state.value.playing)
            if (movieName == "FilewayVisual.mp4") {
                waitFor("visual fixture seekable") { tv.media.canSeek }
                instrumentation.runOnMainSync { tv.media.pause(); tv.media.seek(15_000) }
                waitFor("paused visual fixture frame", 30_000) {
                    val player = tv.media.player.state.value
                    !player.playing && !player.seeking && tv.media.sourcePosition() in 14_000L..16_000L
                }
            }
            waitFor("owned decoded frame has color variation") { hasDecodedColorVariation(activity) }
            waitFor("selected owned audio track") {
                val player = tv.media.player.state.value
                player.audio.any { it.id >= 0 && it.id == player.selectedAudio }
            }
            val playerWithAudio = tv.media.player.state.value
            val audioTrack = playerWithAudio.audio.single { it.id >= 0 && it.id == playerWithAudio.selectedAudio }
            assertTrue("fixture must expose a real AAC track", audioTrack.codec.equals("audio/mp4a-latm", true) ||
                audioTrack.codec.equals("aac", true))
            val audioTitle = tvTrackTitle(audioTrack.title, audioTrack.language)
            waitFor("owned external subtitle listing") { tv.media.state.value.sidecars.any { it.name == subtitleName } }
            check(tv.media.state.value.scopedSubtitlePages) { "The fixture server must advertise scoped subtitle resources" }
            val movie = requireNotNull(tv.media.state.value.file)
            val sidecar = tv.media.state.value.sidecars.single { it.name == subtitleName }
            val mediaEpoch = tv.media.controlEpoch
            val generation = tv.media.player.state.value.mediaGeneration
            val sourceIdentity = requireNotNull(tv.media.state.value.info).getString("identity")
            val localSubtitle = File.createTempFile("Fileway local subtitle ", ".srt",
                requireNotNull(instrumentation.targetContext.getExternalFilesDir(null))).also { file ->
                localFixture = file
                file.writeText("1\n00:00:00,000 --> 00:02:30,000\nFileway local subtitle fixture\n")
            }
            fun sameSource() {
                assertEquals("media epoch changed", mediaEpoch, tv.media.controlEpoch)
                assertEquals("video generation changed", generation, tv.media.player.state.value.mediaGeneration)
                assertEquals("file identity changed", movie.mediaKey, tv.media.state.value.file?.mediaKey)
                assertEquals("source identity changed", sourceIdentity, tv.media.state.value.info?.optString("identity"))
                instrumentation.runOnMainSync {
                    assertEquals("browser anchor changed behind the player", movie.mediaKey, tv.anchor().key)
                }
            }
            checks += if (movieName == "FilewayVisual.mp4")
                "actual touch navigation and D-pad file opening decoded the CC-BY visual fixture"
            else "actual touch navigation and D-pad file opening decoded owned color bars"

            mark("pause and show HUD")
            val queue = requireNotNull(tv.media.state.value.queue)
            fun queueLabel(index: Int) = if (queue.items.size == 1) queue.items.single().name
                else "${index + 1}. ${queue.items[index].name}"
            val currentQueueLabel = queueLabel(queue.index)
            if (!tv.media.player.wantsPlay) {
                waitFocus(if (tv.media.player.state.value.ended) "重播" else "继续播放")
                waitVisible("播放进度", actionable = true)
                assertTrue(device.pressBack())
                waitFor("paused or ended stage without HUD") { node("播放进度") == null }
            }
            observeWindows("before-hidden-confirm")
            // The owned clip can reach its natural end while screenshots and
            // accessibility inspection run on a slow emulator. At EOF the same
            // remote key correctly resumes playback; start it again before
            // checking the distinct playing -> paused transition.
            if (!tv.media.player.wantsPlay) {
                assertTrue(device.pressDPadCenter())
                waitFor("remote resumes playback") { tv.media.player.wantsPlay && tv.media.player.state.value.playing }
                checks += "hidden OK resumes paused or ended playback"
            }
            // Saved progress and a long emulator journey can exhaust the 150s
            // cue. Reposition only between tasks, without changing play intent.
            val sourceDuration = tv.media.state.value.sourceDurationMs
            fun keepFixtureInCue() {
                assertTrue("fixture must still be playing before positioning", tv.media.player.wantsPlay)
                val end = minOf(150_000L, sourceDuration)
                if (end > 0 && tv.media.sourcePosition() > end / 3) {
                    instrumentation.runOnMainSync { tv.media.seek(0) }
                    waitFor("playing inside fixture cue") {
                        val player = tv.media.player.state.value
                        player.playing && !player.seeking && tv.media.sourcePosition() < 10_000L
                    }
                }
            }
            keepFixtureInCue()
            waitFor("playing before remote pause") { tv.media.player.wantsPlay && tv.media.player.state.value.playing }
            if (node("播放进度") != null) {
                assertTrue(device.pressBack())
                waitFor("replay HUD hidden") { node("播放进度") == null }
            }
            assertTrue(device.pressDPadCenter())
            observeWindows("after-hidden-confirm")
            waitFor("remote pauses playback") { !tv.media.player.wantsPlay && !tv.media.player.state.value.playing }
            waitFocus("继续播放")
            assertNull("playback state must not duplicate the clock", node("已暂停"))
            waitVisible("退出播放", actionable = true)
            assertNull("directory playback has no catalog details", node("作品详情"))
            val transport = bounds("继续播放")
            val timeline = bounds("播放进度")
            val density = instrumentation.targetContext.resources.displayMetrics.density
            val tolerance = (density * 2).toInt().coerceAtLeast(2)
            val previous = if (queue.items.size > 1) "上一项" else "后退 ${tv.state.value.seekStepSeconds} 秒"
            val next = if (queue.items.size > 1) "下一项" else "快进 ${tv.state.value.seekStepSeconds} 秒"
            val hudLabels = listOf("队列", "画面", "设置", previous, "继续播放", next, "倍速，1.0×", "音轨", "字幕")
            val slots = hudLabels.map { label ->
                // First/last disabled actions keep their slots even when Android omits ACTION_CLICK.
                if (label == previous || label == next) Rect().also { waitVisible(label).getBoundsInScreen(it) }
                else bounds(label)
            }
            val axis = device.displayWidth / 2f
            assertTrue("play and progress share the screen axis",
                abs(transport.exactCenterX() - axis) <= 1f && abs(timeline.exactCenterX() - axis) <= 1f)
            assertTrue("progress stays above transport", timeline.bottom <= transport.top)
            assertTrue("all nine targets use the transport baseline",
                slots.all { !it.isEmpty && abs(it.exactCenterY() - transport.exactCenterY()) <= 1f })
            assertTrue("HUD actions do not overlap", slots.zipWithNext().all { (left, right) -> left.right <= right.left })
            for (index in 0..3) {
                val left = slots[index]
                val right = slots[8 - index]
                assertTrue("mirrored centers and equal widths at $index: $slots",
                    abs(left.exactCenterX() + right.exactCenterX() - device.displayWidth) <= 1f &&
                        abs(left.width() - right.width()) <= 1)
            }
            if (queue.items.size > 1) {
                fun checkTransport(label: String, enabled: Boolean) {
                    // Compose can expose the description on a virtual child of the
                    // button. Read availability on the control owning this slot.
                    val description = waitVisible(label)
                    val slot = Rect().also(description::getBoundsInScreen)
                    val control = generateSequence(description) { it.parent }
                        .takeWhile { Rect().also(it::getBoundsInScreen) == slot }
                        .firstOrNull { it.className == "android.widget.Button" || it.isClickable || !it.isEnabled }
                        ?: description
                    assertEquals("$label enabled state on ${control.className}, clickable=${control.isClickable}",
                        enabled, control.isEnabled)
                }
                checkTransport(previous, queue.hasPrevious)
                checkTransport(next, queue.hasNext)
            }
            fun expectedTime(ms: Long): String {
                val seconds = ms / 1_000L
                return if (seconds < 3600) "%02d:%02d".format(java.util.Locale.ROOT, seconds / 60, seconds % 60)
                else "%d:%02d:%02d".format(java.util.Locale.ROOT, seconds / 3600, seconds / 60 % 60, seconds % 60)
            }
            val bufferSuffix = Regex(
                "(?:，连续缓冲(?:不足 1 秒| (?:[1-9]|[1-5][0-9]) 秒|" +
                    " (?:0[1-9]|[1-5][0-9]|[1-9][0-9]*:[0-5][0-9]):[0-5][0-9]))?(?:，含磁盘缓存区间)?"
            )
            waitFor("paused elapsed and total times reflect the original source") {
                val progress = node("播放进度", actionable = true) ?: return@waitFor false
                val current = tv.media.sourcePosition()
                val readout = AccessibilityNodeInfoCompat.wrap(progress).stateDescription?.toString() ?: return@waitFor false
                val times = readout.substringBefore('，')
                val range = progress.rangeInfo ?: return@waitFor false
                sourceDuration > 0 && times == "${expectedTime(current)} / ${expectedTime(sourceDuration)}" &&
                    bufferSuffix.matches(readout.substring(times.length)) &&
                    abs(range.current - current.toFloat() / sourceDuration) < .01f
            }
            checks += "paused 9-slot HUD and source time range verified at ${device.displayWidth} px: $slots"
            capture("paused-hud.png")
            assertTrue(device.pressDPadUp()); waitFocus("播放进度")
            assertTrue(device.pressDPadUp()); waitFocus("播放信息")
            assertTrue(device.pressDPadLeft()); waitFocus("退出播放")
            assertTrue(device.pressDPadRight()); waitFocus("播放信息")
            assertTrue(device.pressDPadCenter()); waitVisible("片源与播放")
            val closeAnchor = bounds("关闭面板")
            fun checkSheet(task: String) {
                assertEquals("$task must keep the panel header at the same height", closeAnchor, bounds("关闭面板"))
                assertNull("$task must own the active window", node("播放进度"))
                assertNull("no catalog source tab on directory playback", node("片源", actionable = true))
                assertNull("no catalog story tab on directory playback", node("作品详情", actionable = true))
            }
            checkSheet("playback information")
            assertTrue(device.pressBack()); waitFocus("播放信息")
            assertTrue(device.pressDPadDown()); waitFocus("播放进度")
            assertTrue(device.pressDPadDown()); waitFocus("继续播放")
            assertTrue(device.pressBack())
            waitFor("Back hides the paused HUD") { node("播放进度") == null }
            waitFocus("继续播放")
            val centerPlay = bounds("继续播放")
            assertTrue("hidden HUD keeps one larger centered resume target",
                centerPlay.height() > transport.height() && abs(centerPlay.exactCenterX() - axis) <= 1f &&
                    abs(centerPlay.exactCenterY() - device.displayHeight / 2f) <= 1f)
            capture("paused-center.png")
            assertTrue(device.pressDPadDown())
            waitFocus(currentQueueLabel)
            checkSheet("queue opened from hidden HUD")
            assertTrue(device.pressBack())
            waitFor("queue closes to hidden HUD") { node("关闭面板") == null && node("播放进度") == null }
            waitFocus("继续播放")
            assertFalse("opening the queue did not resume playback", tv.media.player.wantsPlay)
            assertTrue(device.pressDPadCenter())
            waitFor("center play resumes the video") { tv.media.player.wantsPlay && tv.media.player.state.value.playing }
            assertTrue(device.pressDPadUp()); waitFocus("播放进度")
            assertTrue(device.pressDPadDown()); waitFocus("暂停播放")
            assertEquals("resuming cannot shift transport", transport, bounds("暂停播放"))
            assertEquals("elapsed time cannot move the track", timeline, bounds("播放进度"))
            capture("hud.png")
            sameSource()

            mark("full queue from HUD")
            touch("队列")
            waitVisible("播放列表", actionable = true)
            waitFocus(currentQueueLabel)
            checkSheet("queue opened from HUD")
            capture("hud-queue.png")
            assertTrue(device.pressBack()); waitFocus("队列")

            mark("quick subtitle selection")
            val subtitleTrigger = bounds("字幕")
            touch("字幕")
            waitFocus("关闭字幕")
            val subtitlePopup = Rect().also { waitVisible("字幕快捷菜单").getBoundsInScreen(it) }
            val popupGap = subtitleTrigger.top - subtitlePopup.bottom
            assertTrue("quick popup clears timeline and stays aligned to the controls", popupGap >= 0 &&
                subtitlePopup.bottom <= timeline.top + tolerance && abs(subtitlePopup.bottom - timeline.top) <= tolerance)
            assertTrue("quick popup width must not exceed half the display", subtitlePopup.width() <= device.displayWidth / 2 + 1)
            waitVisible("字幕设置", actionable = true)
            assertNull("adding subtitles belongs to full settings", node("添加字幕"))
            assertNull("appearance belongs to full settings", node("字幕调整"))
            assertNull("subtitle sources must not appear as a selectable-looking heading", node("同目录外挂"))
            capture("quick-subtitle.png")
            assertFocusFillVisible("关闭字幕", "quick-subtitle.png")
            moveUntil("字幕设置", "down", 24)
            assertTrue(device.pressDPadCenter())
            waitVisible("添加字幕", actionable = true)
            waitVisible("字幕调整", actionable = true)
            waitFocus("关闭字幕")
            checkSheet("full subtitles from quick menu")
            assertEquals("previewing settings must not change subtitle selection", -1,
                tv.media.player.state.value.selectedSubtitle)
            assertTrue(device.pressBack())
            waitVisible("字幕快捷菜单")
            waitFocus("关闭字幕")
            assertNull("Back restores the anchored quick layer", node("关闭面板"))
            moveUntil(subtitleName, "down", 20)
            assertTrue(device.pressDPadCenter()); waitFocus("字幕")
            waitFor("quick subtitle selected", 45_000) {
                val media = tv.media.state.value
                val current = tv.media.player.state.value
                check(media.subtitleError == null) { "Subtitle selection failed: ${safe(media.subtitleError)}" }
                !media.subtitleLoading && !current.subtitleLoading && current.selectedSubtitle >= 0 &&
                    tv.media.player.importedSubtitleIdentity(current.selectedSubtitle)?.sourceKey == "external:${sidecar.mediaKey}"
            }
            sameSource()
            checks += "quick subtitle choice applies to the original video and closes to its HUD trigger"
            touch("字幕")
            waitFocus(subtitleName)
            assertTrue(device.pressBack()); waitFocus("字幕")
            val selectedBeforeFailure = tv.media.player.state.value.selectedSubtitle
            val sourceKey = "external:${sidecar.mediaKey}"
            val missing = File(requireNotNull(instrumentation.targetContext.getExternalFilesDir(null)),
                "missing-subtitle-${System.currentTimeMillis()}.srt")
            assertFalse(missing.exists())
            val canImport = runBlocking { withContext(Dispatchers.Main) { tv.media.player.canAddExternalSubtitle } }
            assertTrue("fixture player must accept an external subtitle request", canImport)
            val failedImport = runBlocking {
                withTimeout(15_000) {
                    withContext(Dispatchers.Main) { tv.media.player.importSubtitle(missing.toURI().toString(), missing.name, sourceKey, true) }
                }
            }
            assertFalse("a missing replacement must fail", failedImport)
            assertEquals("failed replacement keeps the previous subtitle", selectedBeforeFailure, tv.media.player.state.value.selectedSubtitle)
            assertTrue("failed replacement keeps the previous source track", tv.media.player.state.value.subtitles.any { it.id == selectedBeforeFailure })
            tv.media.player.state.value.operationError?.let { error ->
                instrumentation.runOnMainSync { tv.media.player.clearOperationError(error) }
            }
            checks += "a failed replacement retains the previously accepted subtitle"
            mark("quick audio selection")
            touch("音轨")
            waitVisible("音轨")
            waitVisible("关闭音轨", actionable = true)
            waitVisible(audioTitle, actionable = true)
            waitFocus(audioTitle)
            capture("quick-audio.png")
            moveUntil("音轨设置", "down", 20)
            assertTrue(device.pressDPadCenter())
            waitVisible("音轨选择")
            waitFocus(audioTitle)
            checkSheet("full audio from quick menu")
            assertNull("TV volume is adjusted with system keys", node("音量", actionable = true))
            assertTrue(device.pressBack())
            waitVisible("音轨快捷菜单")
            waitFocus(audioTitle)
            assertTrue(device.pressBack()); waitFocus("音轨")
            assertEquals("audio settings preserved the original AAC track", audioTrack.id,
                tv.media.player.state.value.selectedAudio)
            sameSource()
            checks += "subtitle and audio quick layers enter full settings and return via Back to the selected track"
            mark("quick speed selection")
            keepFixtureInCue()
            touch("倍速，1.0×")
            waitVisible("播放速度")
            waitFocus("1.0×")
            assertNull("quick speed only offers presets", node("微调倍速"))
            capture("quick-speed.png")
            assertTrue(device.pressDPadDown()); waitFocus("1.25×")
            assertTrue(device.pressDPadCenter())
            waitFor("playback rate changed") { abs(tv.media.player.state.value.rate - 1.25f) < .001f }
            waitFocus("倍速，1.25×")
            touch("倍速，1.25×"); waitFocus("1.25×")
            assertTrue(device.pressDPadUp()); waitFocus("1.0×")
            assertTrue(device.pressDPadCenter())
            waitFor("playback rate restored") { abs(tv.media.player.state.value.rate - 1f) < .001f }
            waitFocus("倍速，1.0×")
            checks += "compact speed choice changes and restores the actual player rate"
            mark("speed editor")
            touch("设置")
            waitFocus("播放速度")
            assertNull("no duplicate speed presets in the settings root", node("倍速预设"))
            assertNull("application volume belongs to phone remote", node("应用音量"))
            checkSheet("settings")
            capture("settings-preview.png")
            assertFocusFillVisible("播放速度", "settings-preview.png")
            touch("播放速度")
            waitVisible("当前倍速")
            waitFocus("1.0×")
            waitVisible("返回上一页", actionable = true)
            checkSheet("speed editor child")
            assertNull("speed is a settings child", node("倍速", actionable = true))
            val presetBefore = bounds("1.0×")
            capture("full-speed-selected.png")
            moveUntil("微调倍速", "down", 12)
            waitFocus("微调倍速")
            assertTrue(device.pressDPadRight())
            waitFor("single right press applies one hundredth immediately") { abs(tv.media.player.state.value.rate - 1.01f) < .001f }
            assertTrue(device.pressDPadLeft())
            waitFor("single left press restores the rate") { abs(tv.media.player.state.value.rate - 1f) < .001f }
            waitFocus("微调倍速")
            assertEquals("focusing the slider keeps the complete preset in its original bounds", presetBefore, bounds("1.0×"))
            capture("full-speed.png")
            assertTrue(device.pressBack())
            waitFocus("播放速度")
            waitVisible("播放速度", actionable = true)
            assertNull("Back leaves the child editor", node("微调倍速"))
            checkSheet("settings restored from speed editor")
            assertTrue(device.pressBack()); waitFocus("设置")
            assertTrue(device.pressDPadLeft()); waitFocus("画面")
            assertTrue(device.pressDPadLeft()); waitFocus("队列")
            assertTrue(device.pressDPadRight()); waitFocus("画面")
            assertTrue(device.pressDPadRight()); waitFocus("设置")
            assertTrue(device.pressDPadRight())
            if (queue.items.size == 1 || queue.hasPrevious) {
                waitFocus(previous)
                assertTrue(device.pressDPadRight())
            }
            waitFocus("暂停播放")
            assertTrue(device.pressDPadRight())
            if (queue.items.size == 1 || queue.hasNext) {
                waitFocus(next)
                assertTrue(device.pressDPadRight())
            }
            waitFocus("倍速，1.0×")
            assertTrue(device.pressDPadDown()); waitVisible("播放速度", actionable = true)
            waitFocus("播放速度"); checkSheet("speed action down opens settings")
            assertTrue(device.pressBack()); waitFocus("倍速，1.0×")
            mark("return from speed to transport")
            // Observe each intermediate stop before sending another key. A
            // disabled last-item slot must be skipped in both directions.
            assertTrue(device.pressDPadLeft())
            if (queue.items.size == 1 || queue.hasNext) {
                waitFocus(next)
                assertTrue(device.pressDPadLeft())
            }
            waitFocus("暂停播放")
            sameSource()

            mark("HUD spatial navigation")
            assertTrue(device.pressDPadUp()); waitFocus("播放进度")
            assertTrue(device.pressDPadDown()); waitFocus("暂停播放")
            if (queue.items.size == 1 || queue.hasNext) {
                assertTrue(device.pressDPadRight()); waitFocus(next)
            }
            assertTrue(device.pressDPadRight()); waitFocus("倍速，1.0×")
            assertTrue(device.pressDPadRight()); waitFocus("音轨")
            assertTrue(device.pressDPadRight()); waitFocus("字幕")
            assertTrue(device.pressDPadUp()); waitFocus("播放进度")
            assertTrue(device.pressDPadDown()); waitFocus("字幕")
            checks += "HUD vertical navigation preserves transport alignment and returns from the timeline to the originating action"

            mark("subtitle track")
            keepFixtureInCue()
            assertTrue(device.pressDPadDown())
            waitVisible("关闭字幕", actionable = true)
            checkSheet("subtitle task directly from HUD")
            waitVisible("字幕调整", actionable = true)
            waitVisible("添加字幕", actionable = true)
            waitFocus(subtitleName)
            assertNull("HUD semantics must not appear in the panel window", node("播放进度"))
            val group = bounds("选择字幕")
            val firstTrack = bounds("关闭字幕")
            val selectedTrack = bounds(subtitleName)
            assertTrue("the first track and group share a baseline", abs(firstTrack.centerY() - group.centerY()) <= tolerance)
            assertTrue("track grid and subtitle groups have a 12dp gutter",
                abs(firstTrack.left - group.right - density * 12) <= tolerance)
            assertTrue("the off action and owned sidecar are distinct grid choices", !Rect.intersects(firstTrack, selectedTrack))
            assertTrue("track cells use equal widths and stay inside the panel",
                abs(firstTrack.width() - selectedTrack.width()) <= tolerance &&
                    selectedTrack.right <= closeAnchor.right && selectedTrack.left >= firstTrack.left - tolerance)
            if (abs(firstTrack.top - selectedTrack.top) <= tolerance) {
                assertTrue("choices in one row have the same height and preserve order",
                    abs(firstTrack.bottom - selectedTrack.bottom) <= tolerance && firstTrack.right < selectedTrack.left)
            } else {
                assertTrue("later grid rows preserve source order", selectedTrack.top > firstTrack.bottom)
            }
            capture("subtitle-preview.png")
            assertFocusFillVisible(subtitleName, "subtitle-preview.png")
            assertNull("subtitle source heading removed from the full panel", node("同目录外挂"))
            touch("音轨")
            waitVisible("关闭音轨", actionable = true)
            waitVisible(audioTitle, actionable = true)
            checkSheet("audio")
            val audioOff = bounds("关闭音轨")
            val activeTrack = bounds(audioTitle)
            assertEquals("short audio lists share a single content axis", audioOff.left, activeTrack.left)
            assertTrue("short audio list stays compact and ordered", audioOff.bottom <= activeTrack.top &&
                audioOff.width() <= device.displayWidth * .65f)
            capture("full-audio.png")
            touch("播放列表")
            waitVisible("播放列表")
            checkSheet("queue tab")
            assertEquals("queue snapshot must not be replaced", queue.snapshotId,
                requireNotNull(tv.media.state.value.queue).snapshotId)
            waitFocus(currentQueueLabel)
            if (queue.index > 0) {
                val previousQueueLabel = "${queue.index}. ${queue.items[queue.index - 1].name}"
                val previousBounds = bounds(previousQueueLabel)
                val currentBounds = bounds(currentQueueLabel)
                assertEquals("queue cards share one horizontal row", previousBounds.centerY(), currentBounds.centerY())
                assertTrue("queue cards follow source order", previousBounds.centerX() < currentBounds.centerX())
            }
            capture("full-queue.png")
            val firstQueueLabel = queueLabel(0)
            moveUntil(firstQueueLabel, "left", queue.items.size + 1)
            val tabTouchBounds = bounds("播放列表")
            val firstCardBounds = bounds(firstQueueLabel)
            assertTrue("queue cards are inset 10dp from the extended tab hit target",
                abs(firstCardBounds.left - tabTouchBounds.left - density * 10) <= tolerance)
            capture("full-queue-first.png")
            assertTrue(device.pressDPadUp()); waitFocus("播放列表")
            capture("full-queue-tab-focused.png")

            mark("remote focus switches each tab without confirmation")
            assertTrue(device.pressDPadRight()); waitFocus("音轨")
            waitVisible("音轨选择"); checkSheet("remote audio tab")
            assertTrue(device.pressDPadDown()); waitFocus(audioTitle)
            moveUntil("音轨", "up", 4)
            assertTrue(device.pressDPadRight()); waitFocus("字幕")
            waitVisible("选择字幕", actionable = true); checkSheet("remote subtitle tab")
            assertTrue(device.pressDPadDown()); waitFocus(subtitleName)
            moveTo("关闭字幕")
            assertTrue(device.pressDPadUp()); waitFocus("字幕")
            assertTrue(device.pressDPadRight()); waitFocus("播放设置")
            waitVisible("播放速度", actionable = true); checkSheet("remote settings tab")
            assertTrue(device.pressDPadDown()); waitFocus("播放速度")
            assertTrue(device.pressDPadUp()); waitFocus("播放设置")
            assertTrue(device.pressDPadRight()); waitFocus("播放信息")
            waitVisible("片源与播放"); checkSheet("remote information tab")
            assertTrue(device.pressDPadRight()); waitFocus("关闭面板")
            assertTrue(device.pressDPadLeft()); waitFocus("播放信息")
            assertTrue(device.pressDPadDown())
            waitFor("information body owns input focus") {
                val root = focusedTvRoot()
                val focused = root?.findFocus(AccessibilityNodeInfo.FOCUS_INPUT)
                val marker = node("片源与播放")
                val focusBounds = Rect().also { focused?.getBoundsInScreen(it) }
                val markerBounds = Rect().also { marker?.getBoundsInScreen(it) }
                focused != null && marker != null && focusBounds.contains(markerBounds.centerX(), markerBounds.centerY())
            }
            assertTrue(device.pressDPadUp()); waitFocus("播放信息")
            assertTrue(device.pressDPadLeft()); waitFocus("播放设置"); waitVisible("播放速度", actionable = true)
            assertTrue(device.pressDPadLeft()); waitFocus("字幕"); waitVisible("选择字幕", actionable = true)
            assertTrue(device.pressDPadLeft()); waitFocus("音轨"); waitVisible("关闭音轨", actionable = true)
            assertTrue(device.pressDPadLeft()); waitFocus("播放列表"); waitVisible(firstQueueLabel, actionable = true)
            checks += "remote tab focus selects each body immediately in both directions and restores body navigation"
            assertTrue(device.pressDPadDown()); waitFocus(firstQueueLabel)
            moveUntil(currentQueueLabel, "right", queue.items.size + 1)
            assertTrue(device.pressDPadCenter())
            waitFocus("字幕")
            sameSource()
            checks += "reselecting the current queue card closes the menu without reopening video"
            assertTrue(device.pressDPadDown())
            waitVisible("字幕调整", actionable = true)
            waitFocus(subtitleName)
            moveTo("关闭字幕")
            assertTrue(device.pressDPadCenter())
            waitFor("subtitle closed") { tv.media.player.state.value.selectedSubtitle == -1 }
            moveTo(subtitleName)
            assertTrue(device.pressDPadCenter())
            waitFor("owned SRT selected", 45_000) {
                val media = tv.media.state.value
                val player = tv.media.player.state.value
                check(media.subtitleError == null) { "Subtitle selection failed: ${safe(media.subtitleError)}" }
                !media.subtitleLoading && !player.subtitleLoading && player.selectedSubtitle >= 0 &&
                    tv.media.player.importedSubtitleIdentity(player.selectedSubtitle)?.sourceKey == "external:${sidecar.mediaKey}"
            }
            val sourceTracks = runBlocking { withContext(Dispatchers.Main) {
                tv.media.player.state.value.subtitles.count { tv.media.player.importedSubtitleIdentity(it.id)?.sourceKey == sourceKey }
            } }
            assertEquals("reselecting a single-track subtitle must replace its old import", 1, sourceTracks)
            sameSource()
            checks += "owned SRT selected from the visible panel without changing media identity"

            mark("subtitle appearance and slider")
            waitFocus(subtitleName)
            moveUntil("选择字幕", "left", 5)
            moveUntil("字幕调整", "down", 4)
            assertTrue(device.pressDPadCenter()); waitFocus("字幕外观")
            assertTrue(device.pressDPadCenter()); waitFocus("字号")
            val oldScale = tv.media.playbackPreferences.textSubtitleAppearance.value.scale
            val sourcePosition = tv.media.sourcePosition()
            val increase = oldScale <= 1.9f
            val desired = (oldScale + if (increase) .1f else -.1f).coerceIn(.5f, 2f)
            assertTrue(if (increase) device.pressDPadRight() else device.pressDPadLeft())
            waitFor("subtitle scale committed") { abs(tv.media.playbackPreferences.textSubtitleAppearance.value.scale - desired) < .025f }
            assertTrue("Appearance D-pad must not seek video", abs(tv.media.sourcePosition() - sourcePosition) < 1000)
            capture("subtitle-appearance.png")
            assertTrue(device.pressDPadUp()); waitFocus("返回上一页")
            assertTrue(device.pressDPadDown()); waitFocus("字号")
            sameSource()

            mark("font child and panel focus restoration")
            moveUntil("字体", "down", 12)
            assertTrue(device.pressDPadCenter())
            waitVisible("字幕字体")
            capture("subtitle-font.png")
            observeWindows("before-font-back"); assertTrue(device.pressBack()); observeWindows("after-font-back"); waitFocus("字体")
            observeWindows("before-appearance-back"); assertTrue(device.pressBack()); observeWindows("after-appearance-back"); waitFocus("字幕外观")
            assertTrue(device.pressBack()); waitFocus("字幕调整")
            moveUntil("添加字幕", "up", 4)
            assertTrue(device.pressDPadCenter()); waitFocus("当前服务器")
            waitVisible("本机字幕", actionable = true)
            capture("subtitle-source.png")
            val firstBounds = bounds("当前服务器")
            val secondBounds = bounds("本机字幕")
            assertTrue(device.pressDPadDown()); waitFocus("本机字幕")
            assertEquals("focus must not resize the first choice", firstBounds, bounds("当前服务器"))
            assertEquals("focus must not resize the second choice", secondBounds, bounds("本机字幕"))
            assertTrue(device.pressDPadUp()); waitFocus("当前服务器")
            assertTrue(device.pressDPadCenter()); waitVisible("服务器字幕")
            waitFocus(subtitleName)
            assertTrue(device.pressDPadCenter())
            waitFor("scoped server subtitle selected", 45_000) {
                val media = tv.media.state.value
                val current = tv.media.player.state.value
                check(media.subtitleError == null) { "Scoped subtitle failed: ${safe(media.subtitleError)}" }
                !media.subtitleLoading && !current.subtitleLoading && current.selectedSubtitle >= 0 &&
                    tv.media.player.importedSubtitleIdentity(current.selectedSubtitle)?.sourceKey == sourceKey
            }
            waitFocus(subtitleName)
            sameSource()
            checks += "TV server browser selected a versioned scoped subtitle without reopening video"
            assertTrue(device.pressBack()); waitFocus("当前服务器")
            mark("TV local subtitle")
            keepFixtureInCue()
            activate("本机字幕")
            waitVisible("授权文件夹")
            activate("应用专属目录")
            activate(localSubtitle.name)
            waitFor("owned local SRT selected", 45_000) {
                val media = tv.media.state.value
                val player = tv.media.player.state.value
                check(media.subtitleError == null) { "Local subtitle failed: ${safe(media.subtitleError)}" }
                !media.subtitleLoading && !player.subtitleLoading && player.selectedSubtitle >= 0 &&
                    tv.media.player.importedSubtitleIdentity(player.selectedSubtitle)?.sourceKey?.startsWith("external:local:") == true
            }
            waitFocus("本机字幕")
            waitFor("local SRT reaches the actual viewport") { containsCue(activity, "Fileway local subtitle fixture") }
            sameSource()
            checks += "owned local SRT selected with D-pad and delivered to the actual viewport without reopening video"
            assertTrue(device.pressBack()); waitFocus("添加字幕")
            observeWindows("before-panel-back"); assertTrue(device.pressBack()); observeWindows("after-panel-back"); waitFocus("字幕")
            waitVisible("播放进度", actionable = true)
            assertTrue("play intent changed during menus", tv.media.player.wantsPlay)
            sameSource()
            checks += "direct subtitle task, slider isolation, font and server-source child focus restore to the HUD"

            mark("back contract and restored browsing")
            observeWindows("before-hud-back")
            assertTrue(device.pressBack())
            observeWindows("after-hud-back")
            waitFor("HUD hidden") { node("播放进度") == null }
            assertNull("hiding HUD must not show exit prompt", node("再按一次返回退出播放"))
            capture("local-subtitle.png")
            sameSource()
            assertTrue(device.pressBack()); waitVisible("再按一次返回退出播放")
            assertTrue(device.pressBack())
            waitFor("player returns to directory", 20_000) { tv.media.state.value.file == null && tv.state.value.path == "/Cinema" }
            observeWindows("after-player-exit")
            waitFocus(movieName)
            assertEquals("browser anchor restores the same file", movie.mediaKey, tv.anchor().key)
            capture("browse-restored.png")
            checks += "HUD hides first; two hidden-state backs exit and restore the file focus"

            mark("exit from the HUD after returning from settings")
            activate(movieName)
            waitFor("reopened owned movie", 30_000) {
                tv.media.state.value.file?.mediaKey == movie.mediaKey && tv.media.player.state.value.firstFrameRendered
            }
            waitFor("reopened source is seekable") { tv.media.canSeek && tv.media.player.state.value.playing }
            assertTrue(device.pressDPadUp()); waitFocus("播放进度")
            assertTrue(device.pressDPadDown()); waitFocus("暂停播放")
            touch("设置")
            waitFocus("播放速度")
            assertNull("settings must not duplicate the HUD exit", node("退出播放", actionable = true))
            assertTrue(device.pressBack())
            waitFocus("设置")
            touch("退出播放")
            waitFor("one touch exits to the original directory", 20_000) {
                tv.media.state.value.file == null && tv.state.value.path == "/Cinema"
            }
            waitFocus(movieName)
            assertEquals("touch exit restores the same file", movie.mediaKey, tv.anchor().key)
            checks += "settings exit is reachable by D-pad and one touch returns to the same file"
        } catch (error: Throwable) {
            failure = error
            failedState = stateSnapshot()
            if (environmentSafe && scenario != null) {
                runCatching { capture("failure.png") }
                runCatching { device.dumpWindowHierarchy(File(evidence, "failure.xml")) }
            }
        } finally {
            if(environmentSafe && scenario!=null) {
                backLogStatus=runCatching {
                    val output=device.executeShellCommand("logcat -d -v threadtime -s FilewayTvBack:D FilewayTvInput:D FilewayTvFocus:D")
                    val lines=output.lineSequence().filter {
                        it.contains("FilewayTvBack") || it.contains("FilewayTvInput") || it.contains("FilewayTvFocus")
                    }.toList().takeLast(200)
                    File(evidence,"back-diagnostics.log").writeText(lines.joinToString("\n"))
                    if(lines.isEmpty())"empty" else "captured"
                }.getOrDefault("unavailable")
            }
            val tv = model
            val launched = scenario
            if (tv != null && launched != null) {
                cleanup("owned player") {
                    if (tv.media.state.value.file?.name == movieName) runBlocking {
                        withTimeout(15_000) { withContext(Dispatchers.Main) { tv.media.closeAndSave() } }
                    }
                }
                cleanup("preferences") {
                    runBlocking {
                        originalAppearance?.let { tv.media.updateSubtitleAppearanceConfirmed(it) }
                        originalPolicy?.let { tv.media.playbackPreferences.saveVideoDecodePolicy(it) }
                    }
                }
            }
            if (launched != null) cleanup("activity") { launched.close() }
            localFixture?.let { file -> cleanup("owned local subtitle") { check(!file.exists() || file.delete()) } }
        }
        record(if (failure == null) "PASS" else "FAIL", failedState, cleanupFailures, failure)
        val error = failure
        if (error != null) {
            val reported = AssertionError("TV UI stage=$stage cause=${error.javaClass.simpleName}: ${safe(error.message)}; evidence=${evidence.name}")
            reported.stackTrace = error.stackTrace
            throw reported
        }
    }

    private fun safe(value: String?): String = value.orEmpty()
        .let { if (fixtureUrl.isBlank()) it else it.replace(fixtureUrl, "<fixture-url>") }
        .let { if (fixturePassword.isBlank()) it else it.replace(fixturePassword, "<redacted>") }.take(400)

    private fun stateSnapshot(): JSONObject {
        val tv = model
        val media = tv?.media?.state?.value
        val player = tv?.media?.player?.state?.value
        return JSONObject().put("connected", tv?.state?.value?.connected).put("busy", tv?.state?.value?.busy)
            .put("loginError", safe(tv?.state?.value?.error)).put("mediaError", safe(media?.error))
            .put("subtitleError", safe(media?.subtitleError)).put("playerError", safe(player?.error))
            .put("operationError", safe(player?.operationError)).put("mediaEpoch", tv?.media?.controlEpoch)
            .put("videoGeneration", player?.mediaGeneration).put("firstFrame", player?.firstFrameRendered)
            .put("playing", player?.playing).put("wantsPlay", tv?.media?.player?.wantsPlay).put("positionMs", player?.positionMs)
            .put("subtitleLoading", (media?.subtitleLoading == true || player?.subtitleLoading == true))
            .put("selectedSubtitle", player?.selectedSubtitle)
    }

    private fun record(status: String, failedState: JSONObject? = null, cleanupFailures: List<String> = emptyList(), failure: Throwable? = null) {
        File(evidence, "result.json").writeText(JSONObject().put("status", status).put("stage", stage)
            .put("api", Build.VERSION.SDK_INT).put("deviceModel", Build.MODEL).put("deviceProduct", Build.PRODUCT)
            .put("checks", JSONArray(checks)).put("screenshots", JSONArray(screenshots))
            .put("currentState", stateSnapshot()).put("failureState", failedState)
            .put("backWindows", JSONArray(backWindows))
            .put("backLogStatus",backLogStatus)
            .put("failure", failure?.let { JSONObject().put("type", it.javaClass.simpleName).put("message", safe(it.message)) })
            .put("cleanupFailures", JSONArray(cleanupFailures))
            .put("scope", if (movieName == "FilewayVisual.mp4")
                "CC-BY Blender visual fixture and owned SRT, software-decoded TV Activity; captures require human review; no HDR or audio acceptance"
            else "owned SDR color bars and SRT, software-decoded TV Activity; captures require human review; no HDR or audio acceptance")
            .toString(2))
    }

    private fun mark(value: String) { stage = value; record("RUNNING") }

    private fun waitFor(what: String, timeoutMs: Long = 15_000, test: () -> Boolean) {
        val deadline = SystemClock.elapsedRealtime() + timeoutMs
        while (SystemClock.elapsedRealtime() < deadline) {
            if (test()) return
            SystemClock.sleep(80)
        }
        error("Timed out waiting for $what; ${stateSnapshot()}")
    }

    // A non-focusable HUD tooltip can be above the real input window.
    private fun focusedTvRoot(): AccessibilityNodeInfo? = instrumentation.uiAutomation.windows.filter {
        it.root?.packageName?.toString() == "io.github.kkwans.fileway.tv"
    }.maxWithOrNull(compareBy<AccessibilityWindowInfo> { it.isFocused }.thenBy { it.layer })?.root

    private fun node(label: String, actionable: Boolean = false, leftmost: Boolean = false): AccessibilityNodeInfo? {
        val root = focusedTvRoot() ?: return null
        val found = mutableListOf<AccessibilityNodeInfo>()
        fun visit(value: AccessibilityNodeInfo?) {
            if (value == null) return
            val description = value.contentDescription?.toString()
            // On API 28 the accessible description and the styled one-line track
            // text can belong to separate virtual children. Resolve the exact
            // title at either separator, then walk to the actual button below.
            val trackAction = description?.startsWith("$label，") == true ||
                value.text?.toString()?.startsWith("$label\u2002\u2002") == true
            if (value.isVisibleToUser && (value.text?.toString() == label || description == label || trackAction)) {
                var target: AccessibilityNodeInfo? = value
                if (actionable) while (target != null && !target.isClickable && target.rangeInfo == null) target = target.parent
                if (target != null) found += target
            }
            for (index in 0 until value.childCount) visit(value.getChild(index))
        }
        visit(root)
        if (leftmost) return found.minByOrNull { value -> Rect().also(value::getBoundsInScreen).centerX() }
        return found.firstOrNull { it.isFocused } ?: found.firstOrNull()
    }

    private fun observeWindows(event: String) {
        android.util.Log.d("FilewayTvBack","test=$event")
        val allWindows=instrumentation.uiAutomation.windows
        val windows=allWindows.filter{it.root?.packageName?.toString()=="io.github.kkwans.fileway.tv"}
        val details=windows.map { window ->
            val focused=window.root?.findFocus(AccessibilityNodeInfo.FOCUS_INPUT)
            val bounds=Rect().also{focused?.getBoundsInScreen(it)}
            JSONObject().put("layer",window.layer).put("active",window.isActive).put("focused",window.isFocused)
                .put("focusClass",focused?.className?.toString()).put("focusText",focused?.text?.toString())
                .put("focusDescription",focused?.contentDescription?.toString()).put("focusClickable",focused?.isClickable)
                .put("focusBounds",if(focused==null)"" else "${bounds.left},${bounds.top},${bounds.right},${bounds.bottom}")
        }
        val observation = JSONObject().put("event",event).put("timeMillis",System.currentTimeMillis()).put("windows",JSONArray(details))
        if (event.startsWith("custom-")) {
            val inputWindows = allWindows.filter { it.type == AccessibilityWindowInfo.TYPE_INPUT_METHOD }.map {
                JSONObject().put("active", it.isActive).put("focused", it.isFocused)
            }
            val dump = runCatching { device.executeShellCommand("dumpsys input_method") }.getOrDefault("")
            val flags = Regex("(?:mInputShown|mShowRequested|mInputStarted|mIsInputViewShown)=(?:true|false)")
                .findAll(dump).map { it.value }.distinct().toList()
            observation.put("inputWindows", JSONArray(inputWindows)).put("inputFlags", JSONArray(flags))
        }
        backWindows += observation
    }

    private fun waitVisible(label: String, actionable: Boolean = false): AccessibilityNodeInfo {
        waitFor("visible $label") { node(label, actionable) != null }
        return requireNotNull(node(label, actionable))
    }

    private fun waitFocus(label: String) = waitFor("focus $label") { node(label, actionable = true)?.isFocused == true }

    private fun bounds(label: String): Rect = Rect().also {
        waitVisible(label, actionable = true).getBoundsInScreen(it)
    }

    private fun grantOwnedFolderWithSystemPicker(folderName: String) {
        fun pickerRoots(): List<AccessibilityNodeInfo> {
            if (Build.VERSION.SDK_INT >= 34) instrumentation.uiAutomation.clearCache()
            return instrumentation.uiAutomation.windows.mapNotNull { it.root }.filter {
                it.packageName?.toString() in setOf("com.google.android.documentsui", "com.android.documentsui")
            }
        }
        fun action(vararg labels: String): AccessibilityNodeInfo? {
            fun find(node: AccessibilityNodeInfo?): AccessibilityNodeInfo? {
                if (node == null) return null
                if (node.isVisibleToUser && labels.any { label ->
                        label.equals(node.text?.toString(), ignoreCase = true) || label.equals(node.contentDescription?.toString(), ignoreCase = true)
                    }) generateSequence(node) { it.parent }.firstOrNull { it.isClickable && it.isEnabled }?.let { return it }
                for (index in 0 until node.childCount) find(node.getChild(index))?.let { return it }
                return null
            }
            return pickerRoots().firstNotNullOfOrNull(::find)
        }
        fun click(vararg labels: String) {
            waitFor("system picker action ${labels.first()}") {
                action(*labels)?.performAction(AccessibilityNodeInfo.ACTION_CLICK) == true
            }
        }
        waitFor("system DocumentsUI") { pickerRoots().isNotEmpty() }
        capture("system-folder-picker.png")
        if (action(folderName) == null) {
            if (action("Downloads", "Download", "下载") == null) click("Show roots", "Open navigation drawer", "显示根目录")
            click("Downloads", "Download", "下载")
        }
        click(folderName)
        waitFor("system folder selection") { action("Use this folder", "使用此文件夹") != null }
        capture("system-selected-folder.png")
        click("Use this folder", "使用此文件夹")
        waitFor("system grant confirmation") { action("Allow", "允许") != null }
        capture("system-grant-confirmation.png")
        click("Allow", "允许")
    }

    private fun touch(label: String, leftmost: Boolean = false) {
        waitFor("touch target $label") { node(label, actionable = true, leftmost = leftmost) != null }
        val bounds = Rect().also(requireNotNull(node(label, actionable = true, leftmost = leftmost))::getBoundsInScreen)
        assertFalse("empty touch bounds for $label", bounds.isEmpty)
        assertTrue("physical-coordinate click failed for $label", device.click(bounds.centerX(), bounds.centerY()))
        SystemClock.sleep(200)
    }

    private fun moveUntil(label: String, direction: String, max: Int) {
        repeat(max) {
            if (node(label, actionable = true)?.isFocused == true) return
            assertTrue(when (direction) {
                "up" -> device.pressDPadUp()
                "down" -> device.pressDPadDown()
                "left" -> device.pressDPadLeft()
                "right" -> device.pressDPadRight()
                else -> error("Unsupported direction")
            })
            // Accessibility focus can lag a delivered key on a busy emulator;
            // do not send the next key until the target has had time to publish.
            repeat(8) {
                if (node(label, actionable = true)?.isFocused == true) return
                SystemClock.sleep(80)
            }
        }
        waitFocus(label)
    }

    private fun activate(label: String) {
        moveTo(label)
        assertTrue(device.pressDPadCenter())
    }

    private fun moveTo(label: String) {
        val deadline = SystemClock.elapsedRealtime() + 15_000
        while (SystemClock.elapsedRealtime() < deadline) {
            val target = node(label, actionable = true)
            if (target?.isFocused == true) return
            val root = focusedTvRoot()
            val current = root?.findFocus(AccessibilityNodeInfo.FOCUS_INPUT)
            if (target == null) device.pressDPadDown()
            else if (current == null) device.pressDPadRight()
            else {
                val from = Rect().also(current::getBoundsInScreen)
                val to = Rect().also(target::getBoundsInScreen)
                val dx = to.centerX() - from.centerX(); val dy = to.centerY() - from.centerY()
                when {
                    to.bottom <= from.top -> device.pressDPadUp()
                    to.top >= from.bottom -> device.pressDPadDown()
                    abs(dx) > abs(dy) -> if (dx < 0) device.pressDPadLeft() else device.pressDPadRight()
                    dy < 0 -> device.pressDPadUp()
                    else -> device.pressDPadDown()
                }
            }
            SystemClock.sleep(150)
        }
        error("D-pad could not reach $label")
    }

    private fun capture(name: String) {
        val file = File(evidence, name)
        assertTrue("screenshot failed: $name", device.takeScreenshot(file))
        assertTrue("empty screenshot: $name", file.length() > 0)
        screenshots += name
    }

    private fun assertFocusFillVisible(label: String, screenshot: String) {
        waitFocus(label)
        val rect = bounds(label)
        val bitmap = requireNotNull(BitmapFactory.decodeFile(File(evidence, screenshot).absolutePath))
        try {
            // The ribbon uses a solid inverse pill/row. Sample inside the rounded edges,
            // away from the centered label and any selection checkmark.
            val density = instrumentation.targetContext.resources.displayMetrics.density
            val inset = (density * 4).toInt().coerceAtLeast(3)
            val band = (density * 4).toInt().coerceAtLeast(3)
            val sampleCount = 40
            fun brightAlongEdge(top: Boolean): Int = (0 until sampleCount).count { sample ->
                val x = rect.left + rect.width() / 8 + (rect.width() * 3 / 4 * sample / (sampleCount - 1))
                (inset..inset + band).count { offset ->
                    val y = if (top) rect.top + offset else rect.bottom - 1 - offset
                    if (x !in 0 until bitmap.width || y !in 0 until bitmap.height) false else {
                        val pixel = bitmap.getPixel(x, y)
                        val red = Color.red(pixel); val green = Color.green(pixel); val blue = Color.blue(pixel)
                        minOf(red, green, blue) >= 175 && green >= red && green - red < 55 && blue >= red
                    }
                } >= 2
            }
            assertTrue("focused row top fill is clipped: $label", brightAlongEdge(true) >= sampleCount * 4 / 5)
            assertTrue("focused row bottom fill is clipped: $label", brightAlongEdge(false) >= sampleCount * 4 / 5)
        } finally { bitmap.recycle() }
    }

    private fun containsCue(scenario: ActivityScenario<TvActivity>, expected: String): Boolean {
        lateinit var current: TvActivity
        scenario.onActivity { current = it }
        return containsCue(current, expected)
    }

    private fun containsCue(activity: TvActivity, expected: String): Boolean {
        var found = false
        instrumentation.runOnMainSync {
            fun viewport(view: View): PlayerViewport? {
                if (view is PlayerViewport) return view
                if (view is ViewGroup) for (index in 0 until view.childCount) viewport(view.getChildAt(index))?.let { return it }
                return null
            }
            val view = viewport(activity.window.decorView) ?: return@runOnMainSync
            val field = PlayerViewport::class.java.getDeclaredField("cues").apply { isAccessible = true }
            found = (field.get(view) as? List<*>)?.any {
                (it as? androidx.media3.common.text.Cue)?.text?.toString()?.contains(expected) == true
            } == true
        }
        return found
    }

    private fun hasDecodedColorVariation(activity: TvActivity): Boolean {
        val complete = CountDownLatch(1)
        val bitmap = Bitmap.createBitmap(160, 90, Bitmap.Config.ARGB_8888)
        var status = -1
        try {
            // ActivityScenario waits for main-queue idleness, which can remain
            // pending during continuous video on API 28. PixelCopy has its own fence.
            instrumentation.runOnMainSync {
                check(!activity.isDestroyed && !activity.isFinishing)
                fun viewport(view: View): PlayerViewport? {
                    if (view is PlayerViewport) return view
                    if (view is ViewGroup) for (index in 0 until view.childCount) viewport(view.getChildAt(index))?.let { return it }
                    return null
                }
                val surface = requireNotNull(viewport(activity.window.decorView)).video
                PixelCopy.request(surface, bitmap, { result -> status = result; complete.countDown() }, Handler(Looper.getMainLooper()))
            }
            assertTrue("PixelCopy timed out", complete.await(5, TimeUnit.SECONDS))
            assertEquals("decoded surface copy", PixelCopy.SUCCESS, status)
            val pixels = IntArray(160 * 90)
            bitmap.getPixels(pixels, 0, 160, 0, 0, 160, 90)
            return pixels.map {
                Color.rgb(Color.red(it) / 16 * 16, Color.green(it) / 16 * 16, Color.blue(it) / 16 * 16)
            }.distinct().size > 12
        } finally { bitmap.recycle() }
    }
}
