package io.github.kkwans.fileway.tv

import android.content.Intent
import android.os.SystemClock
import android.view.KeyEvent
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.UiObject2
import io.github.kkwans.fileway.tv.medialibrary.TvMediaScrollTestActivity
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class TvMediaEmptyCategoryTest {
    @Test
    fun emptyCategoryKeepsOtherCategoriesReachable() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val intent = Intent(context, TvMediaScrollTestActivity::class.java).putExtra("screen", "library")
        ActivityScenario.launch<TvMediaScrollTestActivity>(intent).use {
            val device = UiDevice.getInstance(InstrumentationRegistry.getInstrumentation())
            await("category navigation", 10_000) {
                action(device, "电影")?.let { it.isFocused && it.isChecked } == true &&
                    action(device, "剧集")?.isEnabled == true && device.hasObject(By.text("测试影片 0"))
            }
            requireNotNull(action(device, "剧集")).click()
            await("empty category message", 10_000) {
                device.hasObject(By.text("这个分类还没有内容。")) &&
                    !device.hasObject(By.text("测试影片 0")) &&
                    action(device, "剧集")?.let { it.isChecked && it.isFocused } == true
            }
            assertTrue("电影分类必须仍然可见", action(device, "电影")?.isEnabled == true)
            assertTrue(device.pressDPadLeft())
            await("focus moves independently of selection", 10_000) {
                action(device, "电影")?.isFocused == true && action(device, "剧集")?.isChecked == true
            }
            assertTrue(device.pressDPadCenter())
            await("movie catalog restored", 10_000) {
                action(device, "电影")?.isChecked == true && device.hasObject(By.text("测试影片 0")) &&
                    !device.hasObject(By.text("这个分类还没有内容。"))
            }
            assertTrue(device.pressDPadDown())
            await("movie grid receives focus", 10_000) { focusedPoster(device, 0) }
        }
    }

    @Test
    fun homeBandsRememberSeparateFocusForRepeatedTitles() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val intent = Intent(context, TvMediaScrollTestActivity::class.java).putExtra("screen", "home")
        ActivityScenario.launch<TvMediaScrollTestActivity>(intent).use {
            val device = UiDevice.getInstance(InstrumentationRegistry.getInstrumentation())
            fun band(title: String, index: Int) = await("$title / $index", 10_000) {
                device.hasObject(By.text(title)) && focusedPoster(device, index)
            }
            band("新入库", 0)
            assertTrue(device.pressDPadRight())
            band("新入库", 1)
            assertTrue(device.pressDPadDown())
            band("私人片库", 0)
            assertTrue(device.pressDPadRight())
            band("私人片库", 1)
            assertTrue(device.pressDPadRight())
            band("私人片库", 2)
            // pressBack() waits for a window-content event even when only focus
            // moved. Check one real key injection, then the resulting band and tile.
            assertTrue(device.pressKeyCode(KeyEvent.KEYCODE_BACK))
            band("新入库", 1)
            assertTrue(device.pressDPadDown())
            band("私人片库", 2)
        }
    }

    private fun focusedPoster(device: UiDevice, index: Int): Boolean =
        device.findObjects(By.descStartsWith("测试影片 $index ")).any { tile ->
            generateSequence(tile) { it.parent }.take(8).any { it.isClickable && it.isFocused }
        }

    private fun action(device: UiDevice, text: String): UiObject2? {
        var node = device.findObject(By.text(text))
        while (node != null && !node.isClickable) node = node.parent
        return node
    }

    private fun await(label: String, timeout: Long, condition: () -> Boolean) {
        val deadline = SystemClock.uptimeMillis() + timeout
        while (SystemClock.uptimeMillis() < deadline) {
            if (condition()) return
            SystemClock.sleep(100)
        }
        throw AssertionError("Timed out: $label")
    }
}
