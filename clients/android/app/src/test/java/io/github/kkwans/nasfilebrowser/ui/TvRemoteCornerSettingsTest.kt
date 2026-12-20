package io.github.kkwans.nasfilebrowser.ui

import io.github.kkwans.fileway.remote.RemoteReadoutCorners
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class TvRemoteCornerSettingsTest {
    @Test fun requireCompleteIntegerInsetsBeforeShowingOrApplying() {
        val corners = RemoteReadoutCorners(0, 12, 1, 9)
        assertEquals(corners, RemoteReadoutCorners.from(JSONObject(corners.json().toString())))
        assertNull(RemoteReadoutCorners.from(null))
        assertNull(RemoteReadoutCorners.from(corners.json().put("extra", 2)))
        for (key in listOf("leftX", "leftY", "rightX", "rightY")) {
            assertNull(RemoteReadoutCorners.from(corners.json().apply { remove(key) }))
            for (bad in listOf("2", true, -1, 13, 1.5, 4_294_967_298L, JSONObject.NULL)) {
                assertNull(RemoteReadoutCorners.from(corners.json().put(key, bad)))
            }
        }
    }

    @Test fun movementUsesScreenDirectionsAndPreservesTheOtherSide() {
        val original = RemoteReadoutCorners(0, 12, 1, 9)
        assertEquals(original, original.move(true, -1, 1))
        assertEquals(RemoteReadoutCorners(1, 11, 1, 9), original.move(true, 1, -1))
        assertEquals(RemoteReadoutCorners(0, 12, 0, 10), original.move(false, 1, 1))
        assertEquals(RemoteReadoutCorners(0, 12, 2, 2), original.withSide(false, RemoteReadoutCorners()))
    }
}
