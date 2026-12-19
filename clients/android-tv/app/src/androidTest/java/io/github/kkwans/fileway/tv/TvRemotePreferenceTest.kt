package io.github.kkwans.fileway.tv

import android.app.Application
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.w3c.dom.Element
import java.io.File
import java.util.UUID
import javax.xml.parsers.DocumentBuilderFactory

/** Starts at the gateway after TvRemoteHost's controller/connection authorization.
 * Use an isolated TV installation. No activity, LAN listener or login is needed. */
@RunWith(AndroidJUnit4::class)
class TvRemotePreferenceTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val storeName = "remote-preferences-${UUID.randomUUID()}"
    private val testPreferences = context.getSharedPreferences(storeName, 0)
    private val app = object : Application() {
        init { attachBaseContext(context) }
        override fun getSharedPreferences(name: String, mode: Int) =
            if (name == "tv-interface") testPreferences else super.getSharedPreferences(name, mode)
    }

    private suspend fun withModel(block: suspend TvModel.() -> Unit) = withContext(Dispatchers.Main) {
        val store = ViewModelStore()
        try {
            val model = ViewModelProvider(store, ViewModelProvider.AndroidViewModelFactory(app))[TvModel::class.java]
            val initial = withTimeout(10_000) { model.state.first { !it.restoring } }
            check(!initial.connected && !initial.savedLogin && initial.error == null)
            model.block()
        } finally {
            store.clear()
        }
    }

    private suspend fun TvModel.send(key: String, value: Any, epoch: Long = sessionEpoch): JSONObject {
        val command = JSONObject().put("operation", "app.setPreference").put("sessionEpoch", epoch)
            .put("payload", JSONObject().put("key", key).put("value", value))
        return remoteGateway.execute(JSONObject(command.toString()))
    }

    private fun TvModel.readback() = remoteGateway.snapshot().getJSONObject("content").getJSONObject("preferences")

    @Test fun phonePreferencesSurviveModelRestartAndRejectInvalidWrites(): Unit = runBlocking {
        val profiles = TvDatabase.get(context).profiles()
        withContext(Dispatchers.IO) {
            check(profiles.profiles().first().isEmpty() && profiles.activeSession() == null) {
                "Use an isolated TV installation without saved profiles or sessions"
            }
        }
        try {
            // A pre-upgrade TV may have only the clock override and local motion tuning.
            check(testPreferences.edit().putBoolean("clock_always", false).putInt("ui_motion_speed", 140).commit())
            withModel {
                val defaults = readback()
                assertEquals("FULL", defaults.get("pauseInfoMode"))
                assertEquals(false, defaults.get("clockAlways"))
                assertEquals(true, defaults.get("speedAlways"))
                assertEquals("CONTROLS", defaults.getString("clockDisplay"))
                assertEquals("TOP_RIGHT", defaults.getString("speedDisplay"))
                assertEquals(16, defaults.getInt("hudTextSize"))
                assertEquals(100, defaults.get("fontPercent"))
                assertEquals("auto", defaults.get("motionMode"))

                suspend fun change(key: String, value: Any, expected: Any = value) {
                    assertEquals(true, send(key, value).get("applied"))
                    assertEquals(key, expected, readback().get(key))
                }
                change("clockAlways", "true", true)
                change("clockAlways", false)
                change("clockAlways", true)
                change("speedAlways", false)
                change("clockDisplay", "OFF")
                change("speedDisplay", "TOP_LEFT")
                change("clockDisplay", "TOP_RIGHT")
                change("speedDisplay", "CONTROLS")
                change("hudTextSize", 22)
                for (mode in listOf("COMPACT", "FULL", "ICON_ONLY")) change("pauseInfoMode", mode)
                change("fontPercent", "105", 105)
                for (percent in 90..115 step 5) change("fontPercent", percent)
                for (motion in listOf("full", "smooth", "auto", "reduced")) change("motionMode", motion)
                assertSavedSettings()

                val before = testPreferences.all
                suspend fun reject(key: String, value: Any, epoch: Long = sessionEpoch) {
                    val failure = runCatching { send(key, value, epoch) }.exceptionOrNull()
                    assertTrue("Expected rejection of $key=$value", failure is IllegalArgumentException ||
                        failure is IllegalStateException || failure is org.json.JSONException)
                    assertEquals(before, testPreferences.all)
                    assertSavedSettings()
                }
                reject("clockAlways", false, sessionEpoch - 1)
                reject("speedAlways", 1)
                reject("clockDisplay", "top-left")
                reject("speedDisplay", "AUTO")
                reject("hudTextSize", 20.1)
                reject("hudTextSize", 19)
                reject("hudTextSize", 26)
                reject("pauseInfoMode", "compact")
                reject("motionMode", "FULL")
                reject("ui_motion_speed", 60)
                for (invalid in listOf(85, 91, 120, 110.9, 4_294_967_406L)) reject("fontPercent", invalid)
            }
            // Wait for apply() and check the file independently of Android's in-process preference cache.
            check(testPreferences.edit().commit())
            val xml = File(context.dataDir, "shared_prefs/$storeName.xml")
            val entries = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(xml).documentElement.childNodes
            val disk = (0 until entries.length).mapNotNull { entries.item(it) as? Element }
                .associate { it.getAttribute("name") to it.getAttribute("value").ifEmpty { it.textContent } }
            assertEquals("true", disk["clock_always"])
            assertEquals("false", disk["speed_always"])
            assertEquals("ICON_ONLY", disk["pause_info_mode"])
            assertEquals("115", disk["ui_font_percent"])
            assertEquals("reduced", disk["ui_motion_mode"])
            assertEquals("140", disk["ui_motion_speed"])
            withModel { assertSavedSettings() }
        } finally {
            context.deleteSharedPreferences(storeName)
        }
    }

    private fun TvModel.assertSavedSettings() {
        val snapshot = readback()
        assertEquals(true, snapshot.get("clockAlways"))
        assertEquals(false, snapshot.get("speedAlways"))
        assertEquals("TOP_RIGHT", snapshot.getString("clockDisplay"))
        assertEquals("CONTROLS", snapshot.getString("speedDisplay"))
        assertEquals(22, snapshot.getInt("hudTextSize"))
        assertEquals("ICON_ONLY", snapshot.get("pauseInfoMode"))
        assertEquals(115, snapshot.get("fontPercent"))
        assertEquals("reduced", snapshot.get("motionMode"))
        assertEquals(140, state.value.display.speedPercent)
    }

    @Test fun remoteMotionDisplayAndResetRoundTrip(): Unit = runBlocking {
        val profiles = TvDatabase.get(context).profiles()
        withContext(Dispatchers.IO) {
            check(profiles.profiles().first().isEmpty() && profiles.activeSession() == null) {
                "Use an isolated TV installation without saved profiles or sessions"
            }
        }
        try {
            withModel {
                assertEquals(1, remoteGateway.snapshot().getJSONObject("capabilities").optInt("preferenceReset"))
                assertEquals(true, send("speedPercent", 130).get("applied"))
                assertEquals(true, send("focusPercent", 105).get("applied"))
                assertEquals(true, send("fadeBackground", false).get("applied"))
                assertEquals(true, send("rotateHome", true).get("applied"))
                assertEquals(true, send("transparency", false).get("applied"))

                val updated = readback()
                assertEquals(130, updated.getInt("speedPercent"))
                assertEquals(105, updated.getInt("focusPercent"))
                assertEquals(false, updated.getBoolean("fadeBackground"))
                assertEquals(true, updated.getBoolean("rotateHome"))
                assertEquals(false, updated.getBoolean("transparency"))

                for ((badKey, badVal) in listOf("speedPercent" to 55, "speedPercent" to 105, "focusPercent" to 106, "fadeBackground" to 1, "rotateHome" to "yes", "transparency" to 0)) {
                    val failure = runCatching { send(badKey, badVal) }.exceptionOrNull()
                    assertTrue("Expected rejection for $badKey=$badVal", failure is IllegalArgumentException ||
                        failure is IllegalStateException || failure is org.json.JSONException)
                }

                assertEquals(true, send("fontPercent", 110).get("applied"))
                suspend fun reset(section: String) = remoteGateway.execute(
                    JSONObject().put("operation", "app.resetPreferences").put("sessionEpoch", sessionEpoch)
                        .put("payload", JSONObject().put("section", section))
                )
                assertEquals(true, reset("MOTION").get("applied"))
                val afterMotionReset = readback()
                assertEquals(100, afterMotionReset.getInt("speedPercent"))
                assertEquals(103, afterMotionReset.getInt("focusPercent"))
                assertEquals(true, afterMotionReset.getBoolean("fadeBackground"))
                assertEquals(false, afterMotionReset.getBoolean("rotateHome"))
                assertEquals(true, afterMotionReset.getBoolean("transparency"))
                assertEquals(110, afterMotionReset.getInt("fontPercent"))

                assertEquals(true, send("dark", false).get("applied"))
                assertEquals(true, send("hideHashFolders", false).get("applied"))
                assertEquals(true, reset("INTERFACE").get("applied"))
                val afterInterfaceReset = readback()
                assertEquals(true, afterInterfaceReset.getBoolean("dark"))
                assertEquals(true, afterInterfaceReset.getBoolean("hideHashFolders"))
                assertEquals(100, afterInterfaceReset.getInt("fontPercent"))
            }
        } finally {
            context.deleteSharedPreferences(storeName)
        }
    }
}
