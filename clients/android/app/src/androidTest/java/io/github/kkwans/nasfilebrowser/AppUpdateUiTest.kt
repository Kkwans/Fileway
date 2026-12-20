package io.github.kkwans.nasfilebrowser

import androidx.activity.compose.setContent
import androidx.compose.runtime.mutableStateOf
import androidx.lifecycle.ViewModelProvider
import io.github.kkwans.nasfilebrowser.app.ClientModel
import io.github.kkwans.nasfilebrowser.data.ClientDatabase
import io.github.kkwans.nasfilebrowser.ui.AppUpdateContent
import io.github.kkwans.nasfilebrowser.ui.LibraryTheme
import io.github.kkwans.nasfilebrowser.ui.ClientTheme
import io.github.kkwans.nasfilebrowser.update.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import androidx.test.ext.junit.runners.AndroidJUnit4

@RunWith(AndroidJUnit4::class)
internal class AppUpdateUiTest : LibraryUiHarness() {
    private suspend fun focused() = withTimeout(5000) {
        while (true) {
            var focused = false
            activity.scenario.onActivity { focused = it.hasWindowFocus() }
            if (focused) break
            delay(50)
        }
    }

    private fun openUpdatesFromSettings() {
        val directory = action("设置分类")
        repeat(5) {
            if (device.hasObject(androidx.test.uiautomator.By.text("检查更新"))) return@repeat
            directory.scroll(androidx.test.uiautomator.Direction.DOWN, .7f)
        }
        enabledTextAction("检查更新").click()
        action("应用更新内容")
        text("Fileway ${BuildConfig.VERSION_NAME}")
    }

    private fun phase(label: String) {
        val channel = if (BuildConfig.VERSION_NAME.contains("preview")) "预览版" else "正式版"
        text("$channel · $label")
    }

    @Test fun connectionEntryWorksWithoutServerAndSurvivesActivityRecreation(): Unit = runBlocking {
        val database = ClientDatabase.get(instrumentation.targetContext); val previous = database.profiles().activeSession()
        activity.scenario.onActivity { model = ViewModelProvider(it)[ClientModel::class.java] }
        try {
            main { model.cancel(); model.disconnect() }
            focused()
            action("本机设置").click()
            openUpdatesFromSettings()
            withTimeout(10_000) { model.updates.state.first { it.phase != UpdatePhase.RESTORING } }
            phase("尚未检查"); capture("app-update-idle")
            activity.scenario.recreate()
            focused()
            action("应用更新内容"); phase("尚未检查")
            action("返回").click(); action("设置分类"); text("本机设置")
            action("返回来源页面").click(); text("连接服务器")
        } finally { withContext(NonCancellable) {
            previous?.let { if (database.profiles().account(it.accountKey) != null) database.profiles().saveActiveSession(it) }
        } }
    }

    @Test fun updatePageShowsNotesActualPercentageCancelAndRetryActions() {
        fun chooseVersion(version: String) {
            val candidates = device.findObjects(androidx.test.uiautomator.By.text(version))
            for (candidate in candidates) {
                var row: androidx.test.uiautomator.UiObject2? = candidate
                while (row != null && !row.isClickable) row = row.parent
                if (row != null) { row.click(); return }
            }
            error("Missing selectable version $version")
        }
        fun touchTarget(label: String) {
            var button = text(label)
            while (!button.isClickable) button = button.parent ?: error("Missing clickable parent for $label")
            assertTrue("$label must have a 48dp touch target", button.visibleBounds.height() + 1 >= 48 * instrumentation.targetContext.resources.displayMetrics.density)
        }
        val asset = UpdateAsset(1, "owned.apk", "https://owned.invalid/owned.apk", 8 * 1024 * 1024)
        val update = AppUpdate(AppRelease("android-preview-0.7.0", "0.7.0", "测试数据：上传、下载和媒体体验改进。", true, listOf(asset)), asset)
        val stableAsset = asset.copy(id = 2)
        val stable = AppUpdate(update.release.copy(tag = "android-0.6.9", version = "0.6.9", preview = false, notes = "测试数据：正式版本说明。", assets = listOf(stableAsset)), stableAsset)
        val choices = listOf(update, stable)
        val state = mutableStateOf(UpdateState(UpdatePhase.AVAILABLE, update, choices = choices))
        activity.scenario.onActivity { it.setContent {
            ClientTheme(darkTheme = false) { LibraryTheme { AppUpdateContent(state.value, back = {}, check = {}, download = {
                state.value = UpdateState(UpdatePhase.DOWNLOADING, update, 2 * 1024 * 1024, asset.size, "正在下载，离开页面后仍会继续")
            }, cancel = { state.value = UpdateState(UpdatePhase.FAILED, update, error = "测试数据：网络中断，请重试") }, install = {},
                history = ReleaseHistoryState(choices.map { it.release }),
                select = { id -> state.value = UpdateState(UpdatePhase.AVAILABLE, choices.single { it.asset.id == id }, choices = choices) }) } }
        } }
        phase("发现新版本"); text("版本 0.7.0"); capture("app-update-available-owned")
        touchTarget("重新检查更新")
        chooseVersion("0.6.9"); phase("发现新版本"); text("版本 0.6.9"); text("测试数据：正式版本说明。")
        chooseVersion("0.7.0"); phase("发现新版本"); text("版本 0.7.0")
        text("下载更新 · 8.0 MB").click(); text("25%"); text("2.0 MB / 8.0 MB"); capture("app-update-progress-owned")
        text("取消下载").click(); phase("更新未完成"); text("重新下载"); text("重新检查更新"); text("版本 0.7.0")
        touchTarget("重新下载"); touchTarget("重新检查更新")
        instrumentation.runOnMainSync { state.value = UpdateState(UpdatePhase.READY, update) }
        text("安装更新"); touchTarget("删除安装包")
        val revised = update.copy(release = update.release.copy(tag = "android-preview-0.7.5-r2", version = "0.7.5", previewRevision = 2))
        instrumentation.runOnMainSync { state.value = UpdateState(UpdatePhase.AVAILABLE, revised, choices = listOf(revised)) }
        phase("发现新版本"); text("0.7.5-preview-r2 · 预览版")
    }

    @Test fun settingsEntryReturnsToSettingsInsteadOfLosingItsLocation(): Unit = runBlocking {
        fixture(LibraryFixtureData()) {
            main { model.tab("settings") }
            openUpdatesFromSettings()
            action("返回").click()
            withTimeout(5000) { model.state.first { it.tab == "settings" } }
            action("设置分类")
        }
    }
}
