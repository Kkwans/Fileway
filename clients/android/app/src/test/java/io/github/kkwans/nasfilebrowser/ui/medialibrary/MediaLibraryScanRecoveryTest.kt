package io.github.kkwans.nasfilebrowser.ui.medialibrary

import io.github.kkwans.nasfilebrowser.data.MediaScanMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MediaLibraryScanRecoveryTest {
    @Test
    fun scanButtonExplainsSubmittingState() {
        assertEquals("开始增量扫描", mediaLibraryScanActionLabel(MediaScanMode.INCREMENTAL, false))
        assertEquals("正在提交增量扫描…", mediaLibraryScanActionLabel(MediaScanMode.INCREMENTAL, true))
        assertEquals("扫描进行中", mediaLibraryScanActionLabel(MediaScanMode.INCREMENTAL, false, true))
    }

    @Test
    fun scanFailuresReturnToRetryInsteadOfConfirmationDeadEnd() {
        assertTrue(mediaLibraryScanOperation("scan"))
        assertTrue(mediaLibraryScanOperation("setup-scan"))
        assertFalse(mediaLibraryScanOperation("create"))
        assertFalse(mediaLibraryScanOperation(null))
    }

    @Test
    fun pendingOperationsExplainSafeRecovery() {
        assertEquals("启动扫描", mediaLibraryPendingLabel("scan"))
        assertEquals("系统会自动核对扫描是否已启动，不会重复提交。", mediaLibraryPendingMessage("scan"))
        assertEquals("重新核对扫描", mediaLibraryPendingActionLabel("setup-scan"))
        assertEquals("系统保留原操作，核对后会继续，不会重复创建。", mediaLibraryPendingMessage("create"))
        assertEquals("继续核对", mediaLibraryPendingActionLabel("create"))
    }

    @Test
    fun scanRecoveryKeepsTheSelectedModeVisible() {
        assertEquals("重新核对增量扫描", mediaLibraryScanRecoveryLabel(MediaScanMode.INCREMENTAL))
        assertEquals("重新核对全量覆盖", mediaLibraryScanRecoveryLabel(MediaScanMode.FULL_COVER))
    }
}
