package com.example.piliplus.feature.download

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DownloadDisplayTest {
    @Test fun searchKeepsBothOriginalTitleFieldsAndIgnoresCase() {
        assertTrue(downloadMatchesQuery("PILIPLUS", "PiliPlus 教程", listOf("第二部分")))
        assertTrue(downloadMatchesQuery("第二部分", "PiliPlus 教程", listOf("第二部分 · 分段1/2", "第二部分 · 分段2/2")))
        assertTrue(downloadMatchesQuery("UP主", "PiliPlus 教程", listOf("第二部分"), "up主"))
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

    @Test fun sizeTextMatchesFlutterFormatSizeUnits() {
        assertEquals("0.00B", downloadSizeText(0))
        assertEquals("1.00K", downloadSizeText(1024))
        assertEquals("1.50M", downloadSizeText(1024L * 1024 + 512L * 1024))
        assertEquals("1.00G", downloadSizeText(1024L * 1024 * 1024))
        assertEquals("0.00B", downloadSizeText(-10))
    }

    @Test fun adaptiveGridUsesFlutterDoubleCardWidthCeiling() {
        assertEquals(1, downloadGridColumnCount(480f, 240f))
        assertEquals(2, downloadGridColumnCount(481f, 240f))
        assertEquals(2, downloadGridColumnCount(720f, 240f))
        assertEquals(3, downloadGridColumnCount(1201f, 240f))
        assertEquals(1, downloadGridColumnCount(0f, 240f))
        assertEquals(2, downloadGridColumnCount(720f, Float.NaN))
    }

    @Test fun collectionRowsUseCollectionTitleCoverAndOwnerAndVideosUseSizeAndOwner() {
        assertEquals("合集", downloadRowTitle(true, "合集", "视频", "分组"))
        assertEquals("视频", downloadRowTitle(true, "", "视频", "分组"))
        assertEquals("视频", downloadRowTitle(false, "合集", "视频", "分组"))
        assertEquals("分组", downloadRowTitle(false, "合集", "", "分组"))
        assertEquals("合集封面", downloadRowCover(true, "合集封面", "视频封面"))
        assertEquals("视频封面", downloadRowCover(true, "", "视频封面"))
        assertEquals("视频封面", downloadRowCover(false, "合集封面", "视频封面"))
        assertEquals("UP主", downloadRowSubtitle(true, "UP主", "ignored", 100))
        assertEquals("1.00K  UP主", downloadRowSubtitle(false, "ignored", "UP主", 1024))
        assertEquals("1.00K", downloadRowSubtitle(false, "ignored", "", 1024))
    }

    @Test fun selectionHelpersOperateOnWholeRowsAndRemovalTitlesMatchFlutterCopy() {
        val rows = listOf(setOf("a", "b"), setOf("c"))
        assertEquals(listOf(setOf("a", "b")), selectedDownloadRows(rows, setOf("a", "b")))
        assertTrue(selectedDownloadRows(rows, setOf("a")).isEmpty())
        assertEquals(setOf("a", "b", "c"), toggleDownloadRow(setOf("a", "b"), setOf("c")))
        assertEquals(emptySet<String>(), toggleDownloadRow(setOf("a", "b"), setOf("a", "b")))
        assertEquals("确定删除该视频？", removalTitle(batch = false, size = 1))
        assertEquals("确定删除？", removalTitle(batch = false, size = 2))
        assertEquals("确定删除选中视频？", removalTitle(batch = true, size = 1))
    }

    @Test fun segmentRowsUseFlutterCategoryLabelsAndPaddedTimeRanges() {
        val sidecar = Json.parseToJsonElement(
            """{"segments":[{"category":"sponsor","segment":[0,5000]},{"category":"intro","segment":[5000,125000]},{"category":"unknown","segment":[1]}]}""",
        ).jsonObject
        assertEquals(
            listOf(
                DownloadSegmentInfo("赞助/恰饭", "00:00 至 00:05"),
                DownloadSegmentInfo("过场/开场动画", "00:05 至 02:05"),
            ),
            downloadSegmentRows(sidecar),
        )
        assertTrue(downloadSegmentRows(Json.parseToJsonElement("{}").jsonObject).isEmpty())
        assertEquals("赞助/恰饭", downloadSegmentCategoryLabel("sponsor"))
        assertEquals("音乐:非音乐部分", downloadSegmentCategoryLabel("music_offtopic"))
        assertEquals("自定义", downloadSegmentCategoryLabel("自定义"))
    }
}
