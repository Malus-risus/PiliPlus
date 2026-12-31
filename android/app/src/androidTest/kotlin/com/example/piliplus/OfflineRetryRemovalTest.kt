package com.example.piliplus

import android.content.Intent
import android.net.Uri
import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.offline.Download
import androidx.media3.exoplayer.offline.DownloadManager
import androidx.media3.exoplayer.offline.DownloadRequest
import androidx.media3.exoplayer.offline.DownloadService
import androidx.media3.exoplayer.scheduler.Requirements
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.example.piliplus.core.data.OfflinePlaybackProgress
import com.example.piliplus.core.designsystem.PiliPlusTheme
import com.example.piliplus.core.network.BiliEndpoints
import com.example.piliplus.feature.player.BiliDownloadService
import com.example.piliplus.feature.player.OfflineDownloads
import java.io.File
import java.io.IOException
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import okhttp3.Call
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith

@androidx.annotation.OptIn(UnstableApi::class)
@RunWith(AndroidJUnit4::class)
class OfflineRetryRemovalTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()
    @get:Rule val files = TemporaryFolder(context.cacheDir)

    @Test fun deletingFromAnotherEntryPreventsLateRetryFromRestoringTheDownload() = exercise(readd = false)

    @Test fun identicalReaddedRequestRejectsOldUrlButAcceptsItsOwnRetry() = exercise(readd = true)

    private fun exercise(readd: Boolean) = runBlocking {
        val cid = System.currentTimeMillis()
        val bvid = "BV17x411w7KC"
        fun media(name: String) = Uri.fromFile(files.newFile(name).apply { writeBytes(ByteArray(4096)) })
        fun request(video: String, page: Long, title: String, uri: Uri): DownloadRequest {
            val id = "$video-$page"
            val data = """{"group":"$id","bvid":"$video","cid":$page,"title":"$title","parts":1,"quality":64}"""
            return DownloadRequest.Builder(id, uri).setData(data.encodeToByteArray()).build()
        }
        val a = request(bvid, cid, "重试目标", Uri.fromFile(File(files.root, "missing.mp4")))
        val b = request("BVofflineB", cid + 1, "保留缓存", media("saved.mp4"))
        val marker = request("BVmarker", cid + 2, "同步标记", media("marker.mp4"))
        val ids = setOf(a.id, b.id, marker.id)
        val stale = media("expired-owner.mp4")
        val fresh = media("current-owner.mp4")
        val release = CountDownLatch(1)
        val returned = CountDownLatch(1)
        val attempts = CopyOnWriteArrayList<Call>()
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            val url = chain.request().url
            val data = when (url.encodedPath) {
                "/x/web-interface/nav" -> """{"wbi_img":{"img_url":"https://i.invalid/7cd084941338484aae1ad9425b84077c.png",
                    "sub_url":"https://i.invalid/4932caff0ff746eab6f01bf08b70ac45.png"}}"""
                BiliEndpoints.ugcUrl -> {
                    attempts.add(chain.call())
                    val uri = if (attempts.size == 1) {
                        if (!release.await(90, TimeUnit.SECONDS)) throw IOException("Retry gate timed out")
                        returned.countDown()
                        stale
                    } else fresh
                    """{"timelength":10000,"durl":[{"length":10000,"url":"$uri"}]}"""
                }
                else -> "{}"
            }
            Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).code(200).message("fixture")
                .body("""{"code":0,"data":$data}""".toResponseBody()).build()
        }.build()
        val manager = compose.runOnUiThread { OfflineDownloads.manager(context) }
        val (requirements, paused) = compose.runOnUiThread { manager.requirements to manager.downloadsPaused }
        val changes = CopyOnWriteArrayList<Pair<Uri, Int>>()
        val removed = CountDownLatch(1)
        val listener = object : DownloadManager.Listener {
            override fun onDownloadChanged(downloadManager: DownloadManager, download: Download, finalException: Exception?) {
                if (download.request.id in ids) changes.add(download.request.uri to download.state)
            }
            override fun onDownloadRemoved(downloadManager: DownloadManager, download: Download) {
                if (download.request.id == a.id) removed.countDown()
            }
        }
        fun index(row: DownloadRequest) = manager.downloadIndex.getDownload(row.id)
        fun seed(row: DownloadRequest, state: Int): Download {
            val before = changes.size
            compose.runOnUiThread { manager.addDownload(row, Download.STOP_REASON_NONE) }
            compose.waitUntil(20_000) {
                (row.uri to state) in changes.drop(before) && OfflineDownloads.entries.value.any { it.id == row.id && it.state == state }
            }
            return checkNotNull(index(row)).also { assertEquals(state, it.state) }
        }
        fun checkB(saved: Download) {
            val current = checkNotNull(index(b))
            assertEquals(Download.STATE_COMPLETED, current.state)
            assertEquals(saved.startTimeMs, current.startTimeMs)
            assertEquals(saved.updateTimeMs, current.updateTimeMs)
            assertEquals(b.uri, current.request.uri)
            assertTrue(OfflineDownloads.cache(context).isCached(b.uri.toString(), 0, 4096))
            assertEquals(4_000L, OfflinePlaybackProgress.read(context, cid + 1))
        }
        try {
            compose.runOnUiThread {
                manager.addListener(listener)
                manager.setRequirements(Requirements(0))
                manager.resumeDownloads()
            }
            val saved = seed(b, Download.STATE_COMPLETED)
            assertTrue(File(files.root, "saved.mp4").delete())
            OfflinePlaybackProgress.save(context, cid + 1, 4_000L, OfflinePlaybackProgress.generation)
            checkB(saved)
            val original = seed(a, Download.STATE_FAILED)
            withIsolatedAppGraph(client) { graph ->
                try {
                    val first = retryThenDeleteFromSecondEntry(graph, attempts)
                    compose.waitUntil(20_000) {
                        removed.count == 0L && index(a) == null && OfflineDownloads.entries.value.none { it.id == a.id }
                    }
                    await("没有数据")
                    backTo("离线缓存")
                    backTo("正在缓存")
                    // The original HTTP call must already be cancelled while the fixture still holds its response.
                    assertTrue("Removal left the obsolete signed URL request active", first.isCanceled())
                    val replacement = if (readd) seed(a, Download.STATE_FAILED).also {
                        assertNotEquals(original.startTimeMs, it.startTimeMs)
                        await("重试目标").assertIsEnabled()
                    } else null
                    assertEquals(1, attempts.size)
                    val beforeRelease = changes.size
                    backTo("离线缓存")
                    release.countDown()
                    compose.waitUntil(15_000) { returned.count == 0L && first !in client.dispatcher.runningCalls() }

                    // A stopped request fences earlier ADD commands through the same service without starting a transfer.
                    DownloadService.sendAddDownload(context, BiliDownloadService::class.java, marker, 2, false)
                    compose.waitUntil(15_000) { (marker.uri to Download.STATE_STOPPED) in changes }
                    assertTrue("Unexpected download changes: $changes", changes.drop(beforeRelease).all { it.first == marker.uri })
                    compose.runOnUiThread { manager.removeDownload(marker.id) }
                    compose.waitUntil(15_000) { index(marker) == null && OfflineDownloads.entries.value.none { it.id == marker.id } }
                    if (replacement == null) {
                        assertNull(index(a))
                        compose.onNodeWithText("重试目标").assertDoesNotExist()
                    } else {
                        val current = checkNotNull(index(a))
                        assertEquals(replacement.startTimeMs, current.startTimeMs)
                        assertEquals(Download.STATE_FAILED, current.state)
                        assertEquals(a.uri, current.request.uri)
                        openQueue()
                        await("重试目标").performClick()
                        compose.waitUntil(20_000) { (fresh to Download.STATE_COMPLETED) in changes }
                        assertEquals(Download.STATE_COMPLETED, index(a)?.state)
                        assertEquals(fresh, index(a)?.request?.uri)
                        assertTrue(OfflineDownloads.cache(context).isCached(fresh.toString(), 0, 4096))
                    }
                    assertEquals(if (readd) 2 else 1, attempts.size)
                    for (call in attempts) {
                        val url = call.request().url
                        assertEquals(listOf(bvid, cid.toString(), "64"), listOf("bvid", "cid", "qn").map { url.queryParameter(it) })
                        assertTrue(!url.queryParameter("w_rid").isNullOrEmpty())
                    }
                    assertTrue("Stale retry was submitted: $changes", changes.none { it.first == stale })
                    checkB(saved)
                } finally {
                    release.countDown()
                    compose.activityRule.scenario.close()
                }
            }
        } finally {
            InstrumentationRegistry.getInstrumentation().runOnMainSync {
                manager.removeListener(listener)
                ids.forEach(manager::removeDownload)
                manager.setRequirements(requirements)
                if (paused) manager.pauseDownloads() else manager.resumeDownloads()
            }
            OfflinePlaybackProgress.delete(context, cid + 1)
            compose.waitUntil(20_000) {
                ids.all { manager.downloadIndex.getDownload(it) == null } && OfflineDownloads.entries.value.none { it.id in ids }
            }
        }
    }

    private suspend fun retryThenDeleteFromSecondEntry(graph: AppGraph, attempts: List<Call>): Call {
        graph.settings.setAll(mapOf("navBarSort" to JsonArray(listOf(JsonPrimitive(2))), "mineTabs" to JsonArray(emptyList())))
        val shortcut = checkNotNull(routeFromIntent(Intent("com.example.piliplus.SHORTCUT", Uri.parse("bilibili://download"))))
        val link = checkNotNull(routeFromIntent(Intent(Intent.ACTION_VIEW, Uri.parse("piliplus://download"))))
        assertNotEquals(shortcut.instanceId, link.instanceId)
        val incoming = mutableStateOf<AppRoute?>(shortcut)
        compose.setContent {
            val preferences by graph.settings.preferences.collectAsStateWithLifecycle()
            PiliPlusTheme { PiliPlusApp(graph, preferences, incoming.value) { incoming.value = null } }
        }
        openQueue()
        await("重试目标").performClick()
        compose.waitUntil(15_000) { attempts.isNotEmpty() }
        await("正在处理下载").assertIsNotEnabled()
        val first = attempts.single()
        assertTrue(!first.isCanceled())
        compose.runOnIdle { incoming.value = link }
        openQueue()
        await("重试目标").assertIsEnabled().performTouchInput { longClick() }
        await("删除").performClick()
        await("确定删除该视频？")
        await("确认").performClick()
        return first
    }

    private fun openQueue() {
        await("离线缓存")
        await("重试目标").assertIsEnabled().performClick()
        await("正在缓存")
        await("下载失败")
    }

    private fun backTo(title: String) {
        compose.onNodeWithContentDescription("返回").performClick()
        await(title)
    }

    private fun await(text: String) = compose.onNodeWithText(text).also {
        compose.waitUntil(15_000) { compose.onAllNodesWithText(text).fetchSemanticsNodes().size == 1 }
        it.assertIsDisplayed()
    }
}
