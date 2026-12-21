package com.example.piliplus.feature.download

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DownloadDisplayTest {
    @Test fun searchKeepsBothOriginalTitleFieldsAndIgnoresCase() {
        assertTrue(downloadMatchesQuery("PILIPLUS", "PiliPlus 教程", listOf("第二部分")))
        assertTrue(downloadMatchesQuery("第二部分", "PiliPlus 教程", listOf("第二部分 · 分段1/2", "第二部分 · 分段2/2")))
        assertFalse(downloadMatchesQuery("另一视频", "PiliPlus 教程", listOf("第二部分")))
    }

    @Test fun savedZeroHasAWatchIndicatorWhileAnUnwatchedDownloadOnlyShowsDuration() {
        assertEquals(DownloadWatchProgress("00:20", null), downloadWatchProgress(null, 20_000))
        assertEquals(DownloadWatchProgress("00:00/00:20", 0f), downloadWatchProgress(0, 20_000))
    }

    @Test fun completionBadgeUsesTheOriginalFourHundredMillisecondBoundary() {
        assertEquals("00:19/00:20", downloadWatchProgress(19_599, 20_000)?.label)
        assertEquals("已看完", downloadWatchProgress(19_600, 20_000)?.label)
        assertEquals(1f, downloadWatchProgress(25_000, 20_000)?.fraction)
    }

    @Test fun unknownDurationNeverInventsAPercentage() {
        assertNull(downloadWatchProgress(null, 0))
        assertNull(downloadWatchProgress(-1, 0))
        assertEquals(DownloadWatchProgress("已观看 01:05", null), downloadWatchProgress(65_000, 0))
    }

    @Test fun hourLongDownloadsKeepTheOriginalPaddedTimeFormat() {
        assertEquals(DownloadWatchProgress("01:01:05", null), downloadWatchProgress(null, 3_665_000))
    }
}
