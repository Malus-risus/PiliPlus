package com.example.piliplus.feature.download

import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.offline.Download
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json

import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import org.junit.Assert.*
import org.junit.Test

@androidx.annotation.OptIn(UnstableApi::class)
class DownloadLogicTest {
    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    @Test fun dismissalLetsTheActiveBatchFinishButDoesNotStartTheNext() = runTest {
        val firstBatch = (1..10).toSet()
        val started = mutableSetOf<Int>()
        val finished = mutableSetOf<Int>()
        val release = CompletableDeferred<Unit>()
        var dismissed = false
        val update = async {
            updateDownloadBatches((1..11).toList(), { dismissed }) { item ->
                started += item
                release.await()
                finished += item
                true
            }
        }

        runCurrent()
        assertEquals(firstBatch, started)
        dismissed = true
        release.complete(Unit)
        update.await()
        assertEquals(firstBatch, started)
        assertEquals(firstBatch, finished)
    }

    @Test fun failureInOneBatchDoesNotStopAnUndismissedUpdate() = runTest {
        val finished = mutableSetOf<Int>()
        val success = updateDownloadBatches((1..11).toList(), { false }) { item ->
            finished += item
            item != 1
        }
        assertEquals((1..11).toSet(), finished)
        assertFalse(success)
    }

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

    @Test fun selectionPruningDropsStaleIdsAndExitsWhenAllSelectedItemsVanish() {
        val state = DownloadUiState(
            selectionMode = true,
            selectedIds = setOf("gone", "stale"),
        ).pruneSelection()
        assertFalse(state.selectionMode)
        assertTrue(state.selectedIds.isEmpty())

        val emptyMode = DownloadUiState(
            selectionMode = true,
            selectedIds = emptySet(),
        ).pruneSelection()
        assertTrue(emptyMode.selectionMode)

        val kept = DownloadUiState(
            selectionMode = true,
            selectedIds = setOf("kept"),
            groups = listOf(DownloadGroup(listOf(fakeDownload(id = "kept", state = Download.STATE_COMPLETED)))),
        ).pruneSelection()
        assertTrue(kept.selectionMode)
        assertEquals(setOf("kept"), kept.selectedIds)

        val exited = DownloadUiState(selectionMode = false, selectedIds = setOf("kept")).pruneSelection()
        assertFalse(exited.selectionMode)
    }

    @Test fun queueAndCompletedRowsAreSeparatedAndDeletingRowsAreHidden() {
        val waiting = DownloadGroup(listOf(fakeDownload(id = "waiting", state = Download.STATE_DOWNLOADING)))
        val completed = DownloadGroup(listOf(fakeDownload(id = "done", state = Download.STATE_COMPLETED)))
        val removing = DownloadGroup(listOf(fakeDownload(id = "removing", state = Download.STATE_REMOVING)))
        val state = DownloadUiState(groups = listOf(completed, waiting, removing))
        assertEquals(listOf("waiting"), state.waiting.map { it.id })
        assertEquals("waiting", state.active?.id)
        assertEquals(listOf("done"), state.completedRows.flatMap { it.ids })
        assertEquals(listOf("done"), state.rows.flatMap { it.ids })
        assertTrue(state.selectable.none { "removing" in it.ids })

        val busy = state.copy(busyIds = setOf("done"))
        assertTrue(busy.selectable.none { "done" in it.ids })
        assertTrue(busy.pruneSelection().selectedIds.isEmpty())
    }

    @Test fun searchModeUsesSubmittedQueryAndCloseSearchRestoresHomeRows() {
        val done = DownloadGroup(listOf(fakeDownload(id = "done", state = Download.STATE_COMPLETED, title = "PiliPlus 教程")))
        val opened = DownloadUiState(groups = listOf(done), query = "", searchText = "")
        assertFalse(opened.home)
        assertTrue(opened.rows.isEmpty())

        val typed = opened.copy(searchText = "pili")
        assertEquals("", typed.query)
        assertTrue(typed.rows.isEmpty())

        val submitted = typed.copy(query = typed.searchText)
        assertEquals(listOf("done"), submitted.rows.flatMap { it.ids })
        val closed = submitted.copy(query = null, searchText = "")
        assertTrue(closed.home)
        assertEquals(listOf("done"), closed.rows.flatMap { it.ids })
    }

    @Test fun seasonChangesPersistSeasonInfoOnlyWhenTheBvidBelongsToASeason() {
        val detail = Json.parseToJsonElement(
            """{
              "aid": 12345,
              "owner": {"mid": 77, "name": "UP主"},
              "ugc_season": {
                "id": 99,
                "title": "合集标题",
                "cover": "https://i0.hdslb.com/cover.jpg",
                "sections": [
                  {"episodes": [{"bvid": "BV1aaa"}, {"bvid": "BV1bbb"}]},
                  {"episodes": [{"bvid": "BV1ccc"}]}
                ]
              }
            }""",
        ).jsonObject
        val changes = seasonChanges(detail, "BV1bbb")
        val season = changes.getValue("season_info").jsonObject
        assertEquals(1, season.getValue("index").jsonPrimitive.int)
        assertEquals(99L, season.getValue("id").jsonPrimitive.long)
        assertEquals("合集标题", season.getValue("title").jsonPrimitive.content)
        assertEquals("https://i0.hdslb.com/cover.jpg", season.getValue("cover").jsonPrimitive.content)
        assertEquals(77L, season.getValue("mid").jsonPrimitive.long)
        assertEquals("UP主", season.getValue("uname").jsonPrimitive.content)
        assertEquals(12345L, changes.getValue("avid").jsonPrimitive.long)
        assertEquals(77L, changes.getValue("owner_id").jsonPrimitive.long)

        assertEquals("合集标题", seasonChanges(detail, "BV1ccc").getValue("season_info").jsonObject.getValue("title").jsonPrimitive.content)
        assertEquals(2, seasonChanges(detail, "BV1ccc").getValue("season_info").jsonObject.getValue("index").jsonPrimitive.int)
        assertTrue(seasonChanges(detail, "BVmissing").isEmpty())
        assertTrue(seasonChanges(Json.parseToJsonElement("{}").jsonObject, "BV1aaa").isEmpty())
    }

    @Test fun segmentChangesMatchFlutterSponsorSegmentJsonAndKeepEmptyResult() {
        val segment = com.example.piliplus.feature.tools.SponsorSegment(
            uuid = "uuid-1", startMs = 12_000, endMs = 34_000,
            category = "sponsor", actionType = "skip", votes = 9, cid = "42", videoDurationMs = 120_000.0,
        )
        val changes = segmentChanges(listOf(segment))
        val row = changes.getValue("segments").jsonArray.single().jsonObject
        assertEquals("sponsor", row.getValue("category").jsonPrimitive.content)
        assertEquals("skip", row.getValue("actionType").jsonPrimitive.content)
        assertEquals(listOf(12_000L, 34_000L), row.getValue("segment").jsonArray.map { it.jsonPrimitive.long })
        assertEquals("uuid-1", row.getValue("UUID").jsonPrimitive.content)
        assertEquals(9, row.getValue("votes").jsonPrimitive.int)
        assertEquals("42", row.getValue("cid").jsonPrimitive.content)
        assertEquals(120_000.0, row.getValue("videoDuration").jsonPrimitive.content.toDouble(), 0.0)
        assertTrue(segmentChanges(emptyList()).isEmpty())

        val minimal = segmentChanges(listOf(segment.copy(cid = null, videoDurationMs = null)))
        val minimalRow = minimal.getValue("segments").jsonArray.single().jsonObject
        assertFalse("cid" in minimalRow)
        assertFalse("videoDuration" in minimalRow)
        assertTrue(segmentChanges(emptyList()).isEmpty())
    }

    private fun fakeDownload(
        id: String,
        state: Int,
        title: String = "视频",
        pageTitle: String = "P1",
        videoTitle: String = title,
        groupId: String = id,
        bvid: String = "BV1$id",
        cid: Long = id.hashCode().toLong().let { if (it > 0) it else -it },
        partCount: Int = 1,
        partIndex: Int = 0,
        totalBytes: Long = 1024,
    ) = com.example.piliplus.feature.player.OfflineDownload(
        id = id, title = title, bvid = bvid, cid = cid, state = state, percent = 50f,
        bytes = totalBytes / 2, totalBytes = totalBytes, failureReason = 0,
        uri = null, mimeType = null, groupId = groupId,
        partIndex = partIndex, partCount = partCount, groupTitle = title,
        videoTitle = videoTitle, pageTitle = pageTitle,
    )

}
