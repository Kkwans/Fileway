package io.github.kkwans.fileway.tv.medialibrary

import android.content.Intent
import android.os.SystemClock
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.Configurator
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.UiObject2
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class TvMediaScrollJourneyTest {
    @Test
    fun searchResultsKeepPaginationReachable() {
        checkPagination("search", "media-search-results", "加载更多")
    }

    @Test
    fun personAndCollectionWorksKeepPaginationReachable() {
        checkPagination("works", "media-works-results", "加载更多作品")
    }

    private fun checkPagination(screen: String, tag: String, action: String) {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val device = UiDevice.getInstance(instrumentation)
        val intent = Intent(instrumentation.targetContext, TvMediaScrollTestActivity::class.java).putExtra("screen", screen)
        val config = Configurator.getInstance()
        val previousIdle = config.waitForIdleTimeout
        config.waitForIdleTimeout = 0
        try {
            // A second launch starts at the first item. Touch scrolling cannot
            // conceal an unreachable remote path to the pagination button.
            for (remote in listOf(false, true)) {
                ActivityScenario.launch<TvMediaScrollTestActivity>(intent).use {
                    await("$screen initial page", 30_000) {
                        (screen != "works" || device.hasObject(By.text("测试作品页"))) &&
                            device.findObject(By.res(tag))?.hasObject(By.text("测试影片 0")) == true
                    }
                    val results = device.findObject(By.res(tag))
                    assertNotNull("$screen 必须位于纵向滚动容器内", results)
                    assertTrue("$screen 必须支持纵向滚动", results!!.isScrollable)
                    if (!remote) {
                        // The keyboard now shares the screen with a compact preview.
                        // Enter the full results grid before performing the touch scroll.
                        if (screen == "search") {
                            val previewHeight = results.visibleBounds.height()
                            val expand = requireNotNull(device.findObject(By.text("展开结果")))
                            generateSequence(expand) { it.parent }.first { it.isClickable && it.isEnabled }.click()
                            await("expanded search results") {
                                val expanded = device.findObject(By.res(tag))
                                device.hasObject(By.text("继续输入")) && expanded != null && expanded.isScrollable &&
                                    expanded.visibleBounds.height() > previewHeight
                            }
                        }
                        val target = scrollTo(device, tag, action)
                        assertTrue("分页按钮必须可见", !target.visibleBounds.isEmpty)
                    } else {
                        await("$screen first poster focused") {
                            device.findObject(By.res(tag))?.hasObject(By.focused(true)) == true
                        }
                        val deadline = SystemClock.uptimeMillis() + 30_000
                        while (SystemClock.uptimeMillis() < deadline && !focusedAction(device, tag, action)) {
                            assertTrue(device.pressDPadDown())
                            SystemClock.sleep(140)
                        }
                        assertTrue("遥控焦点必须能到达分页按钮", focusedAction(device, tag, action))
                        assertTrue(device.pressDPadCenter())
                        await("$screen last page reached") { device.findObject(By.res(tag))?.hasObject(By.text(action)) == false }
                        // A poster is taller than the old button. Its caption may still
                        // be below the fold even when the new page has been appended.
                        val last = scrollTo(device, tag, "测试影片 30")
                        assertTrue("追加的第 31 项必须可见", !last.visibleBounds.isEmpty)
                    }
                }
            }
        } finally {
            config.waitForIdleTimeout = previousIdle
        }
    }

    private fun focusedAction(device: UiDevice, tag: String, label: String): Boolean {
        var target = device.findObject(By.res(tag))?.findObject(By.text(label))
        while (target != null && !target.isClickable) target = target.parent
        return target != null && target.isEnabled && target.isFocused && !target.visibleBounds.isEmpty
    }

    private fun scrollTo(device: UiDevice, tag: String, label: String): UiObject2 {
        val deadline = SystemClock.uptimeMillis() + 30_000
        var lastBounds = ""
        while (SystemClock.uptimeMillis() < deadline) {
            val container = requireNotNull(device.findObject(By.res(tag))) { "结果容器已消失: $tag" }
            container.findObject(By.text(label))?.takeUnless { it.visibleBounds.isEmpty }?.let { return it }
            val bounds = container.visibleBounds
            lastBounds = bounds.toShortString()
            val x = bounds.centerX()
            val inset = bounds.height() / 8
            assertTrue("滚动手势未送达 $tag", device.swipe(x, bounds.bottom - inset, x, bounds.top + inset, 24))
            SystemClock.sleep(180)
        }
        throw AssertionError("分页操作必须可达: $label ($tag $lastBounds)")
    }

    private fun await(label: String, timeout: Long = 10_000, condition: () -> Boolean) {
        val deadline = SystemClock.uptimeMillis() + timeout
        while (SystemClock.uptimeMillis() < deadline) {
            if (condition()) return
            SystemClock.sleep(100)
        }
        throw AssertionError("Timed out: $label")
    }
}
