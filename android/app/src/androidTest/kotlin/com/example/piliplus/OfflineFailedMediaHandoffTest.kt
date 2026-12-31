package com.example.piliplus

import android.content.Intent
import android.net.Uri
import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.media3.common.MimeTypes
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSourceInputStream
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.cache.CacheDataSource
import androidx.media3.exoplayer.offline.Download
import androidx.media3.exoplayer.offline.DownloadManager
import androidx.media3.exoplayer.offline.DownloadRequest
import androidx.media3.exoplayer.scheduler.Requirements
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.example.piliplus.core.designsystem.PiliPlusTheme
import com.example.piliplus.core.network.BiliEndpoints
import com.example.piliplus.feature.player.OfflineDownloads
import java.io.File
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import okhttp3.HttpUrl
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith

@androidx.annotation.OptIn(UnstableApi::class)
@RunWith(AndroidJUnit4::class)
class OfflineFailedMediaHandoffTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()
    @get:Rule val files = TemporaryFolder(context.cacheDir)

    @Test fun completingAnotherDownloadRetriesOnlyTheFailedIndexedPart() = runBlocking {
        val cid = System.currentTimeMillis()
        val bvid = "BV17x411w7KC"
        val group = "$bvid-$cid"
        val original = ByteArray(4096) { 1 }
        fun media(name: String, bytes: ByteArray) = Uri.fromFile(files.newFile(name).apply { writeBytes(bytes) })
        fun part(index: Int, uri: Uri): DownloadRequest {
            val data = """{"group":"$group","bvid":"$bvid","cid":$cid,"title":"分段任务","quality":64,
                "parts":2,"part":$index,"progressiveDurationsMs":[10000,10000]}"""
            return DownloadRequest.Builder("$group-part$index", uri).setMimeType(MimeTypes.VIDEO_MP4)
                .setData(data.encodeToByteArray()).build()
        }
        val saved = part(0, media("saved.mp4", original))
        val failed = part(1, Uri.fromFile(File(files.root, "missing.mp4")))
        val unused = media("other-first.mp4", ByteArray(4096) { 2 })
        val fresh = media("fresh.mp4", ByteArray(8192) { 3 })
        val b = DownloadRequest.Builder("BVofflineB-${cid + 1}", media("b.mp4", ByteArray(4096)))
            .setData("""{"bvid":"BVofflineB","cid":${cid + 1},"title":"后加入任务","parts":1}""".encodeToByteArray()).build()
        val ids = setOf(saved.id, failed.id, b.id)
        val manager = compose.runOnUiThread { OfflineDownloads.manager(context) }
        val (requirements, paused) = compose.runOnUiThread { manager.requirements to manager.downloadsPaused }
        fun index(row: DownloadRequest) = manager.downloadIndex.getDownload(row.id)
        val changes = CopyOnWriteArrayList<Pair<Uri, Int>>()
        val listener = object : DownloadManager.Listener {
            override fun onDownloadChanged(downloadManager: DownloadManager, download: Download, finalException: Exception?) {
                if (download.request.id in ids) changes.add(download.request.uri to download.state)
            }
        }
        val attempts = CopyOnWriteArrayList<Pair<Int?, HttpUrl>>()
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            val url = chain.request().url
            val data = when (url.encodedPath) {
                "/x/web-interface/nav" -> """{"wbi_img":{"img_url":"https://i.invalid/7cd084941338484aae1ad9425b84077c.png",
                    "sub_url":"https://i.invalid/4932caff0ff746eab6f01bf08b70ac45.png"}}"""
                BiliEndpoints.ugcUrl -> {
                    // The index commit precedes listener delivery, which can race the URL request.
                    attempts.add(index(b)?.state to url)
                    """{"timelength":20000,"durl":[{"length":10000,"url":"$unused"},{"length":10000,"url":"$fresh"}]}"""
                }
                else -> "{}"
            }
            Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).code(200).message("fixture")
                .body("""{"code":0,"data":$data}""".toResponseBody()).build()
        }.build()
        fun seed(row: DownloadRequest, state: Int, stopReason: Int = Download.STOP_REASON_NONE) {
            compose.runOnUiThread { manager.addDownload(row, stopReason) }
            compose.waitUntil("Media3 and queue agree on ${row.id} state $state", 20_000) {
                (row.uri to state) in changes && OfflineDownloads.entries.value.any { it.id == row.id && it.state == state }
            }
        }
        withIsolatedAppGraph(client) { graph ->
            try {
                compose.runOnUiThread {
                    manager.addListener(listener)
                    manager.setRequirements(Requirements(0))
                    manager.resumeDownloads()
                }
                graph.settings.setAll(mapOf("navBarSort" to JsonArray(listOf(JsonPrimitive(2))), "mineTabs" to JsonArray(emptyList())))
                val shortcut = Intent("com.example.piliplus.SHORTCUT", Uri.parse("bilibili://download"))
                val incoming = mutableStateOf<AppRoute?>(checkNotNull(routeFromIntent(shortcut)))
                compose.setContent {
                    val preferences by graph.settings.preferences.collectAsStateWithLifecycle()
                    PiliPlusTheme { PiliPlusApp(graph, preferences, incoming.value) { incoming.value = null } }
                }
                await("离线缓存")
                seed(saved, Download.STATE_COMPLETED)
                val before = checkNotNull(index(saved))
                assertTrue(File(files.root, "saved.mp4").delete())
                seed(failed, Download.STATE_FAILED)
                await("分段任务").performClick()
                await("正在缓存")
                await("下载失败")
                assertTrue(attempts.isEmpty())

                // Publish B as unfinished before allowing even a one-buffer file to complete.
                seed(b, Download.STATE_STOPPED, stopReason = 1)
                await("暂停中")
                assertEquals(Download.STATE_FAILED, index(failed)?.state)
                assertTrue(attempts.isEmpty())
                await("后加入任务").performClick()
                compose.waitUntil("B completed", 20_000) { (b.uri to Download.STATE_COMPLETED) in changes }
                compose.waitUntil("A requested a signed URL after B completed", 20_000) { attempts.isNotEmpty() }
                val (atRetry, url) = attempts.single()
                assertEquals(Download.STATE_COMPLETED, atRetry)
                assertEquals(listOf(bvid, cid.toString(), "64", "1"),
                    listOf("bvid", "cid", "qn", "voice_balance").map { url.queryParameter(it) })
                assertTrue(!url.queryParameter("w_rid").isNullOrBlank())
                compose.waitUntil("Both A parts complete with the refreshed second URI", 20_000) {
                    (fresh to Download.STATE_COMPLETED) in changes &&
                        OfflineDownloads.entries.value.count { it.groupId == group && it.complete } == 2
                }
                assertEquals(1, attempts.size)
                assertEquals(listOf(
                    saved.uri to Download.STATE_COMPLETED, failed.uri to Download.STATE_FAILED,
                    b.uri to Download.STATE_COMPLETED, fresh to Download.STATE_COMPLETED,
                ), changes.filter { it.second == Download.STATE_COMPLETED || it.second == Download.STATE_FAILED })
                val restored = checkNotNull(index(failed))
                assertEquals(fresh, restored.request.uri)
                assertEquals(Download.STATE_COMPLETED, restored.state)
                val after = checkNotNull(index(saved))
                assertEquals(before.request, after.request)
                assertEquals(before.startTimeMs, after.startTimeMs)
                assertEquals(before.updateTimeMs, after.updateTimeMs)
                assertEquals(before.bytesDownloaded, after.bytesDownloaded)
                val cache = OfflineDownloads.cache(context)
                assertTrue(cache.isCached(fresh.toString(), 0, 8192))
                assertTrue(cache.getCachedSpans(unused.toString()).isEmpty())
                val cacheOnly = CacheDataSource.Factory().setCache(cache).setUpstreamDataSourceFactory(null)
                    .setCacheWriteDataSinkFactory(null).createDataSource()
                val spec = DataSpec.Builder().setUri(saved.uri).setLength(original.size.toLong()).build()
                DataSourceInputStream(cacheOnly, spec).use { assertArrayEquals(original, it.readBytes()) }
            } finally {
                compose.activityRule.scenario.close()
                InstrumentationRegistry.getInstrumentation().runOnMainSync {
                    manager.removeListener(listener)
                    ids.forEach(manager::removeDownload)
                    manager.setRequirements(requirements)
                    if (paused) manager.pauseDownloads() else manager.resumeDownloads()
                }
                compose.waitUntil(20_000) {
                    ids.all { manager.downloadIndex.getDownload(it) == null } && OfflineDownloads.entries.value.none { it.id in ids }
                }
            }
        }
    }

    private fun await(text: String) = compose.onNodeWithText(text).also {
        compose.waitUntil(text, 15_000) { compose.onAllNodesWithText(text).fetchSemanticsNodes().size == 1 }
        it.assertIsDisplayed()
    }
}
