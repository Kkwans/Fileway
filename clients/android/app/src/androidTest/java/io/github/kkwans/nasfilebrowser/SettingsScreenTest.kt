package io.github.kkwans.nasfilebrowser

import android.app.Activity
import android.app.Instrumentation
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Color
import androidx.lifecycle.ViewModelProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.*
import io.github.kkwans.nasfilebrowser.app.ClientModel
import io.github.kkwans.nasfilebrowser.app.ClientDestination
import io.github.kkwans.nasfilebrowser.data.*
import io.github.kkwans.nasfilebrowser.update.UpdatePolicy
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.io.ByteArrayOutputStream
import java.util.concurrent.atomic.AtomicReference

/** Installed settings and navigation with real login/preview/cache, no static settings model. */
@RunWith(AndroidJUnit4::class)
internal class SettingsScreenTest : LibraryUiHarness() {
    private fun row(label: String, pane: String = "设置内容"): UiObject2 {
        // Each category restores its own position. Search in both directions
        // and scope the query so a tablet detail title cannot match a tab.
        for (direction in listOf(Direction.DOWN, Direction.UP)) {
            for (step in 0..8) {
                val content = action(pane)
                content.findObject(By.text(label))?.let { return it }
                if (!content.scroll(direction, .6f)) {
                    action(pane).findObject(By.text(label))?.let { return it }
                    break
                }
            }
        }
        error("Settings action missing: $label")
    }

    private fun openSettings() {
        device.waitForIdle()
        when {
            device.hasObject(By.desc("设置")) -> action("设置").click()
            device.hasObject(By.desc("收起侧边栏")) -> enabledTextAction("one").click()
            else -> {
                action("打开导航菜单").click()
                enabledTextAction("我的").click()
            }
        }
        action("设置分类")
        text("设置")
    }

    private fun category(label: String) {
        if (device.hasObject(By.desc("返回设置")) || device.hasObject(By.desc("返回本机设置"))) {
            device.pressBack()
        }
        row(label, "设置分类").click()
        action("设置内容")
    }

    private fun leaveSettings() {
        if (device.hasObject(By.desc("返回设置")) || device.hasObject(By.desc("返回本机设置"))) {
            device.pressBack()
            action("设置分类")
        }
        action("返回来源页面").click()
    }

    private fun nav(label: String) = device.findObject(By.desc("${label}导航")) ?: enabledTextAction(label)

    private fun captureVariant(name: String) {
        instrumentation.waitForIdleSync()
        val variant = InstrumentationRegistry.getArguments().getString("nfbVisualVariant").orEmpty()
        require(variant.matches(Regex("[a-z0-9-]{0,32}")))
        val suffix = if (variant.isEmpty()) "" else "-$variant"
        capture("$name$suffix")
    }
    @Test fun actualAccountProfileCacheNavigationAndServerSwitch(): Unit = runBlocking {
        val bitmap = Bitmap.createBitmap(40, 30, Bitmap.Config.ARGB_8888)
        val bytes = try {
            bitmap.eraseColor(Color.CYAN)
            ByteArrayOutputStream().also { assertTrue(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)) }.toByteArray()
        } finally { bitmap.recycle() }
        val source = ClientSearchTest.Fixture(listOf("A.mkv"), bytes)
        val database = ClientDatabase.get(instrumentation.targetContext)
        val previous = database.profiles().activeSession()
        val store = ProfileStore(database, CredentialVault(instrumentation.targetContext))
        val profile = store.save(ServerProfile(name = "我的媒体库", address = source.url))
        activity.scenario.onActivity { model = ViewModelProvider(it)[ClientModel::class.java] }
        InstrumentationRegistry.getArguments().getString("nfbFontScale")?.toFloat()?.let { expected ->
            assertEquals(expected, instrumentation.targetContext.resources.configuration.fontScale, .01f)
        }
        try {
            withContext(Dispatchers.Main) { model.selectProfile(profile); model.connectDraft(profile.name, source.url, BackendKind.NAS, "one", "fixture-only", "direct") }
            withTimeout(10_000) { model.state.first { it.connected && !it.busy } }
            withTimeout(10_000) { while (model.previewImageLoader.memoryCache?.keys.isNullOrEmpty()) delay(50) }
            assertEquals("one", model.state.value.accountName)
            openSettings()
            captureVariant("settings-overview")
            category("账号与连接")
            row("one")
            row("连接 Tailscale")
            captureVariant("settings-network")
            row("服务器档案").click()
            assertTrue(device.wait(Until.hasObject(By.text(source.url)), 5000))
            assertTrue(device.wait(Until.hasObject(By.text("账号：one")), 5000))
            action("关闭服务器档案").click()
            category("缓存与存储")
            row("清理缩略图缓存")
            enabledTextAction("清理缩略图缓存").click()
            assertTrue(device.wait(Until.hasObject(By.text("清理缓存？")), 5000))
            (device.wait(Until.findObject(By.text("清理")), 5000) ?: error("Cache confirmation missing")).click()
            assertTrue(device.wait(Until.hasObject(By.text("缓存已清理")), 5000))
            assertEquals(0L, model.previewImageLoader.diskCache?.size)
            assertEquals(0L, model.previewImageLoader.memoryCache?.size)
            assertTrue(model.previewImageLoader.memoryCache?.keys.isNullOrEmpty())
            captureVariant("settings-cache")
            category("关于栖卷")
            row("栖卷 · Fileway ${BuildConfig.VERSION_NAME}")
            val repositoryIntent = AtomicReference<Intent>()
            val monitor = object : Instrumentation.ActivityMonitor() {
                override fun onStartActivity(intent: Intent): Instrumentation.ActivityResult? {
                    if (intent.action != Intent.ACTION_VIEW) return null
                    repositoryIntent.set(Intent(intent))
                    return Instrumentation.ActivityResult(Activity.RESULT_CANCELED, null)
                }
            }
            instrumentation.addMonitor(monitor)
            try {
                row("GitHub 开源仓库")
                clickOwnedText(instrumentation, device, "GitHub 开源仓库")
                withTimeout(5000) { while (repositoryIntent.get() == null) delay(25) }
                val launched = checkNotNull(repositoryIntent.get())
                assertEquals(UpdatePolicy.REPOSITORY, launched.dataString)
                assertTrue(launched.hasCategory(Intent.CATEGORY_BROWSABLE))
                assertFalse(launched.hasExtra("com.android.browser.headers"))
                assertNull(launched.clipData)
                assertEquals(0, launched.flags and Intent.FLAG_GRANT_READ_URI_PERMISSION)
            } finally { instrumentation.removeMonitor(monitor) }
            leaveSettings()
            text("A.mkv")
            nav("最近").click()
            text("最近播放")
            nav("文件").click()
            assertTrue(device.wait(Until.hasObject(By.desc("文件网格")), 5000))
            openSettings(); device.pressBack()
            assertTrue(device.wait(Until.hasObject(By.desc("文件网格")), 5000))
            assertTrue(model.state.value.connected)
            openSettings()
            category("账号与连接")
            row("切换登录").click()
            withTimeout(5000) { model.state.first { !it.connected } }
            action("本机设置").click()
            text("本机设置")
            category("文件与安全")
            row("文件夹着色")
            leaveSettings()
            enabledTextAction("缓存设置").click()
            row("图片缓存容量")
            assertEquals(ClientDestination.CACHE_SETTINGS.route, model.state.value.tab)
            device.pressBack()
            action("本机设置")
            assertEquals("files", model.state.value.tab)
        } catch (error: Throwable) { captureVariant("settings-failure"); throw error }
        finally { withContext(NonCancellable) {
            main { model.disconnect() }
            store.remove(profile)
            source.close()
            previous?.let { if (database.profiles().account(it.accountKey) != null) database.profiles().saveActiveSession(it) }
        } }
    }
}
