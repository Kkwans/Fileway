package io.github.kkwans.nasfilebrowser.ui

import io.github.kkwans.fileway.remote.RemotePhase
import org.junit.Assert.assertEquals
import org.junit.Test

class TvConnectionPresentationTest {
    @Test
    fun connectedWithoutSnapshotIsStillSyncing() {
        assertEquals("正在同步", tvConnectionStatusLabel(RemotePhase.CONNECTED, snapshotAvailable = false))
        assertEquals("已连接", tvConnectionStatusLabel(RemotePhase.CONNECTED, snapshotAvailable = true))
    }

    @Test
    fun otherPhasesKeepActionableLabels() {
        assertEquals("正在连接", tvConnectionStatusLabel(RemotePhase.CONNECTING, snapshotAvailable = false))
        assertEquals("正在配对", tvConnectionStatusLabel(RemotePhase.PAIRING, snapshotAvailable = false))
        assertEquals("连接失败", tvConnectionStatusLabel(RemotePhase.FAILED, snapshotAvailable = false))
        assertEquals("连接暂不可用", tvConnectionStatusLabel(RemotePhase.BUSY, snapshotAvailable = false))
        assertEquals("未连接", tvConnectionStatusLabel(RemotePhase.OFFLINE, snapshotAvailable = false))
    }
}
