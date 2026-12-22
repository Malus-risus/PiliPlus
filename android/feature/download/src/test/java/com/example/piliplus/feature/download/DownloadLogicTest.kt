package com.example.piliplus.feature.download

import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.offline.Download
import org.junit.Assert.*
import org.junit.Test

@androidx.annotation.OptIn(UnstableApi::class)
class DownloadLogicTest {
    @Test fun completedSegmentsDoNotPreventResumingThePausedRestOfAPage() {
        assertTrue(downloadPartsPaused(listOf(Download.STATE_COMPLETED, Download.STATE_STOPPED), false))
        assertFalse(downloadPartsPaused(listOf(Download.STATE_COMPLETED), false))
        assertFalse(downloadPartsPaused(listOf(Download.STATE_STOPPED, Download.STATE_FAILED), false))
        assertTrue(downloadPartsPaused(listOf(Download.STATE_COMPLETED, Download.STATE_QUEUED), true))
        assertFalse(downloadPartsPaused(listOf(Download.STATE_QUEUED), false))
    }

    @Test fun statusesUseTheOriginalLabelsAndKeepDeletionPriority() {
        assertEquals("下载完成", downloadStatus(listOf(Download.STATE_COMPLETED), true, false))
        assertEquals("下载失败", downloadStatus(listOf(Download.STATE_COMPLETED, Download.STATE_FAILED), false, false))
        assertEquals("暂停中", downloadStatus(listOf(Download.STATE_COMPLETED, Download.STATE_STOPPED), false, false))
        assertEquals("等待中", downloadStatus(listOf(Download.STATE_COMPLETED, Download.STATE_QUEUED), false, false))
        assertEquals("正在下载", downloadStatus(listOf(Download.STATE_DOWNLOADING), false, false))
        assertEquals("正在删除", downloadStatus(listOf(Download.STATE_REMOVING), false, false, busy = true))
        assertEquals("正在删除", downloadStatus(listOf(Download.STATE_COMPLETED), true, false, deleting = true))
    }

    @Test fun progressUsesBytesWhenKnownAndCountsMissingSegmentsWithoutNaN() {
        assertEquals(25f, downloadPercent(500, 2000, listOf(100f), 2), 0f)
        assertEquals(75f, downloadPercent(500, -1, listOf(100f, 50f), 2), 0f)
        assertEquals(100f / 3, downloadPercent(500, -1, listOf(100f), 3), 0.001f)
        assertEquals(0f, downloadPercent(-1, 100, emptyList(), 1), 0f)
        assertEquals(100f, downloadPercent(500, 100, emptyList(), 1), 0f)
        assertEquals(0f, downloadPercent(0, -1, listOf(Float.NaN, Float.POSITIVE_INFINITY), 2), 0f)
    }

    @Test fun deletingTheLastPageClearsBothSavedNavigationLevels() {
        val state = DownloadUiState(mediaId = "removed-media", pageId = "removed-page").pruneNavigation()
        assertNull(state.mediaId)
        assertNull(state.pageId)
    }

    @Test fun qualityBadgesKeepTheSelectedVideoQualityAndUnknownServerLabel() {
        assertEquals("1080P", downloadQualityLabel(80, "server"))
        assertEquals("HDR", downloadQualityLabel(125, "server"))
        assertEquals("server", downloadQualityLabel(999, "server"))
    }
}
