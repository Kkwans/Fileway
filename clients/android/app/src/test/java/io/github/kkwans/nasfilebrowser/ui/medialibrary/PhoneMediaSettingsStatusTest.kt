package io.github.kkwans.nasfilebrowser.ui.medialibrary

import io.github.kkwans.nasfilebrowser.data.MediaCatalogHomeState
import io.github.kkwans.nasfilebrowser.data.MediaFailure
import io.github.kkwans.nasfilebrowser.data.MediaFailureKind
import io.github.kkwans.nasfilebrowser.data.MediaProviderConnectionState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PhoneMediaSettingsStatusTest {
    @Test
    fun transientScanFailuresBackOffWithoutRetryingLostAccess() {
        assertEquals(2_000L, scanRefreshDelay(MediaFailureKind.NETWORK, 0))
        assertEquals(16_000L, scanRefreshDelay(MediaFailureKind.SERVER, 3))
        assertEquals(15_000L, scanRefreshDelay(MediaFailureKind.RATE_LIMITED, 0))
        assertEquals(null, scanRefreshDelay(MediaFailureKind.UNAVAILABLE, 4))
        assertEquals(null, scanRefreshDelay(MediaFailureKind.FORBIDDEN, 0))
        assertEquals(null, scanRefreshDelay(MediaFailureKind.AUTHENTICATION, 0))
    }

    @Test
    fun noLibrariesShowsEmptyState() {
        val status = mediaSettingsStatus(0, MediaCatalogHomeState.NO_LIBRARIES)
        assertEquals(MediaSettingsStatusKind.EMPTY, status.kind)
        assertEquals("尚未创建媒体库", status.title)
    }

    @Test
    fun scanningShowsBusyState() {
        val status = mediaSettingsStatus(2, MediaCatalogHomeState.SCANNING)
        assertEquals(MediaSettingsStatusKind.BUSY, status.kind)
        assertEquals("正在扫描", status.title)
    }

    @Test
    fun readyStateUsesRealLibraryCount() {
        val status = mediaSettingsStatus(2, MediaCatalogHomeState.READY)
        assertEquals(MediaSettingsStatusKind.READY, status.kind)
        assertEquals("2 个媒体库可浏览。", status.message)
    }

    @Test
    fun offlineStateKeepsCachedContentDiscoverable() {
        val status = mediaSettingsStatus(2, MediaCatalogHomeState.SOURCE_OFFLINE)
        assertEquals(MediaSettingsStatusKind.WARNING, status.kind)
        assertEquals("已收录资料仍可浏览。", status.message)
    }

    @Test
    fun policySaveLabelDistinguishesUnchangedPendingAndDirtyStates() {
        assertEquals("已保存", mediaPolicySaveLabel(dirty = false, pending = false))
        assertEquals("保存设置", mediaPolicySaveLabel(dirty = true, pending = false))
        assertEquals("确认上次保存", mediaPolicySaveLabel(dirty = false, pending = true))
    }

    @Test
    fun completedPreviewHidesObsoleteFailedRefreshJob() {
        assertFalse(mediaRefreshShowsJob(languageMismatchItems = 0, status = "failed"))
        assertTrue(mediaRefreshShowsJob(languageMismatchItems = 1, status = "failed"))
        assertTrue(mediaRefreshShowsJob(languageMismatchItems = null, status = "failed"))
        assertTrue(mediaRefreshShowsJob(languageMismatchItems = 0, status = "running"))
    }

    @Test
    fun refreshFailureReasonsUseActionableUserLanguage() {
        assertEquals("媒体目录暂时不可用，请重试。", refreshJobFailureReason("catalog_unavailable"))
        assertEquals("TMDB 暂时不可用，请重试。", refreshJobFailureReason("provider_unavailable"))
        assertEquals("片源已变化，请重新扫描。", refreshJobFailureReason("source_changed"))
        assertEquals("刷新失败，请重试。", refreshJobFailureReason(""))
    }

    @Test
    fun uncertainMetadataRefreshUsesPlainRetryMessage() {
        val failure = MediaFailure(MediaFailureKind.NETWORK, mutationMayHaveCommitted = true)
        assertEquals("暂未确认资料刷新结果，请重试。", mediaRefreshFailureMessage(failure))
    }

    @Test
    fun configuredProviderDistinguishesSavedFromVerified() {
        assertEquals("已保存，尚需检测", providerConnectionState(MediaProviderConnectionState.CONFIGURED))
        assertEquals("已保存，连接正常", providerConnectionState(MediaProviderConnectionState.CONFIGURED, checked = true))
        assertEquals("尚未保存密钥", providerConnectionState(MediaProviderConnectionState.MISSING, checked = true))
        assertEquals("状态未知", providerConnectionState(MediaProviderConnectionState.UNKNOWN, checked = true))
    }

    @Test
    fun unknownStateDoesNotClaimReadiness() {
        val status = mediaSettingsStatus(2, null)
        assertEquals(MediaSettingsStatusKind.BUSY, status.kind)
        assertEquals("正在读取影视状态", status.title)
    }
}
