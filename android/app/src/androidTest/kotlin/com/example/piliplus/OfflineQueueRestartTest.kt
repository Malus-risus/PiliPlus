package com.example.piliplus

import android.net.Uri
import android.os.Bundle
import android.os.Process
import androidx.activity.ComponentActivity
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.isEnabled
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTouchInput
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSourceInputStream
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.cache.CacheDataSource
import androidx.media3.datasource.cache.CacheSpan
import androidx.media3.exoplayer.offline.Download
import androidx.media3.exoplayer.offline.DownloadManager
import androidx.media3.exoplayer.offline.DownloadRequest
import androidx.media3.exoplayer.scheduler.Requirements
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.example.piliplus.core.data.OfflinePlaybackProgress
import com.example.piliplus.core.data.grpcFrame
import com.example.piliplus.core.data.grpcPayload
import com.example.piliplus.core.data.grpcProto
import com.example.piliplus.core.designsystem.PiliPlusTheme
import com.example.piliplus.core.network.BiliEndpoints
import com.example.piliplus.feature.download.DownloadScreen
import com.example.piliplus.feature.player.OfflineDownloads
import com.example.piliplus.feature.player.PlayerPreferences
import com.example.piliplus.feature.player.PreparationStatus
import com.example.piliplus.feature.player.VideoScreen
import java.io.File
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@androidx.annotation.OptIn(UnstableApi::class)
@RunWith(AndroidJUnit4::class)
class OfflineQueueRestartTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext
    private val phase = InstrumentationRegistry.getArguments().getString("queueHandoffPhase")
    private val bvid = "BV17x411w7KC"
    private val waiting = "等待接棒 A"
    private val active = "恢复下载 B"

    @Test fun completedIndexedDownloadStartsRestoredWaiter() = exercise(remove = false)

    @Test fun removedIndexedDownloadStartsRestoredWaiter() = exercise(remove = true)

    private fun exercise(remove: Boolean) = runBlocking {
        require(phase == null || phase == "write" || phase == "read")
        val branch = if (remove) "remove" else "complete"
        val pid = Process.myPid()
        val root = File(context.filesDir, "queue-$branch-" + if (phase == null) "connected" else "restart")
        val checkpoint = File(root, "checkpoint")
        val saved = if (phase == "read") checkpoint.readLines() else emptyList()
        if (phase == "read") {
            assertEquals(4, saved.size)
            assertNotEquals("Read must use a new app process", saved[0].toInt(), pid)
        } else check(root.mkdir())
        val cid = if (phase == "read") saved[1].toLong() else System.currentTimeMillis()
        val a = "$bvid-$cid"
        val b = "BVqueueB-${cid + 1}"
        val sidecar = File(context.filesDir, "offline-sidecars/$a")
        val manifest = File(sidecar, "entry.json")
        val danmaku = File(sidecar, "danmaku.pb")
        val media = File(root, "a.wav")
        val source = File(root, "b.mp4")
        val uri = Uri.fromFile(source)
        val key = uri.toString()
        val manager = compose.runOnUiThread { OfflineDownloads.manager(context) }
        val (requirements, paused) = compose.runOnUiThread { manager.requirements to manager.downloadsPaused }
        val cache = OfflineDownloads.cache(context)
        val prefix = ByteArray(4096) { 7 }
        val events = CopyOnWriteArrayList<String>()
        val reply = grpcProto(1 to grpcProto(1 to 1, 7 to "queue-$branch"))
        fun index(id: String) = manager.downloadIndex.getDownload(id)
        fun bFinished() = if (remove) index(b) == null else index(b)?.state == Download.STATE_COMPLETED
        fun assertWaiting() {
            val row = OfflineDownloads.entries.value.single { it.id == a }
            assertEquals(PreparationStatus.WAITING, row.preparationStatus)
            assertEquals(20_000L, row.durationMs)
            assertEquals(waiting, row.pageTitle)
            assertNull(index(a))
            assertTrue(!danmaku.exists())
            assertEquals(emptyList<String>(), events.toList())
        }
        var hole: CacheSpan? = null
        fun release() {
            hole?.let(cache::releaseHoleSpan)
            hole = null
        }
        var keep = false
        var failure: Throwable? = null
        try {
            compose.runOnUiThread { manager.setRequirements(Requirements(0)) }
            if (phase != "read") {
                writeSilentWav(media)
                source.writeBytes(ByteArray(16384) { 3 })
                // Only the cache contains this prefix. A restart from byte zero would change the result.
                hole = checkNotNull(cache.startReadWriteNonBlocking(key, 0, prefix.size.toLong()))
                val span = cache.startFile(key, 0, prefix.size.toLong())
                span.writeBytes(prefix)
                cache.commitFile(span, span.length())
                release()
                OfflinePlaybackProgress.save(context, cid + 1, 4_000L, OfflinePlaybackProgress.generation)
            }
            assertEquals(16384L, source.length())
            assertEquals(prefix.size.toLong(), cache.getCachedBytes(key, 0, source.length()))
            assertTrue(cache.isCached(key, 0, prefix.size.toLong()))
            // Block only the missing suffix. Media3 can still interrupt the writer on pause or removal.
            hole = checkNotNull(cache.startReadWriteNonBlocking(key, prefix.size.toLong(), C.LENGTH_UNSET.toLong()))
            if (phase != "read") {
                val data = """{"group":"$b","bvid":"BVqueueB","cid":${cid + 1},"title":"$active","parts":1}"""
                val request = DownloadRequest.Builder(b, uri).setData(data.encodeToByteArray()).build()
                compose.runOnUiThread {
                    manager.resumeDownloads()
                    manager.addDownload(request, Download.STOP_REASON_NONE)
                }
                awaitTransfer(manager, b, prefix.size)
            }
            val client = fixtureClient(cid, media, reply, events, ::bFinished)
            withIsolatedAppGraph(client) { graph ->
                try {
                    openQueue(graph, phase == "read")
                    if (phase != "read") {
                        await("正在下载")
                        await(active).performClick()
                    }
                    await("暂停中")
                    await("等待中")
                    val stopped = checkNotNull(index(b))
                    assertEquals(Download.STATE_STOPPED, stopped.state)
                    assertEquals(1, stopped.stopReason)
                    assertEquals(uri, stopped.request.uri)
                    assertTrue(cache.isCached(key, 0, prefix.size.toLong()))
                    assertEquals(4_000L, OfflinePlaybackProgress.read(context, cid + 1))
                    assertWaiting()
                    val selection = Json.parseToJsonElement(manifest.readText()).jsonObject.getValue("preparation").jsonObject
                    assertEquals(JsonPrimitive(64), selection["quality"])
                    assertEquals(JsonPrimitive(30232), selection["audioQuality"])
                    assertEquals(JsonPrimitive(cid), selection["cid"])
                    assertEquals(JsonPrimitive(bvid), selection["bvid"])
                    if (phase == "read") {
                        assertEquals(saved[2].toLong(), stopped.startTimeMs)
                        assertEquals(Json.parseToJsonElement(saved[3]), selection)
                    }
                    if (phase == "write") {
                        checkpoint.writeText("$pid\n$cid\n${stopped.startTimeMs}\n$selection")
                        return@withIsolatedAppGraph
                    }

                    await(active).assertIsEnabled().performClick()
                    awaitTransfer(manager, b, prefix.size)
                    await("正在下载")
                    assertWaiting()
                    assertEquals(Download.STOP_REASON_NONE, index(b)?.stopReason)
                    assertEquals(stopped.startTimeMs, index(b)?.startTimeMs)
                    if (remove) {
                        await(active).assertIsEnabled().performTouchInput { longClick() }
                        await("删除").performClick()
                        await("确定删除该视频？")
                        assertWaiting()
                        await("确认").performClick()
                        compose.waitUntil(20_000) { index(b) == null }
                    }
                    release()
                    compose.waitUntil(20_000) { bFinished() }
                    compose.waitUntil(20_000) { OfflineDownloads.entries.value.any { it.id == a && it.complete } }
                    await("没有数据")
                    assertEquals(listOf("danmaku", "url:$bvid:$cid:64"), events.toList())
                    assertArrayEquals(reply, danmaku.readBytes())
                    assertEquals(JsonNull, Json.parseToJsonElement(manifest.readText()).jsonObject["preparation"])
                    val completed = checkNotNull(index(a))
                    val metadata = Json.parseToJsonElement(completed.request.data.decodeToString()).jsonObject
                    for (name in listOf("bvid", "cid", "quality", "audioQuality", "preferredCodecs", "pageTitle")) {
                        assertEquals(name, selection.getValue(name), metadata.getValue(name))
                    }
                    assertCached(completed, Uri.fromFile(media), media.readBytes())
                    if (remove) {
                        assertNull(index(b))
                        assertTrue(cache.getCachedSpans(key).isEmpty())
                    } else {
                        assertCached(checkNotNull(index(b)), uri, source.readBytes().apply { prefix.copyInto(this) })
                    }
                    assertEquals(4_000L, OfflinePlaybackProgress.read(context, cid + 1))
                } finally {
                    compose.activityRule.scenario.close()
                }
            }
            keep = phase == "write"
        } catch (error: Throwable) {
            failure = error
            throw error
        } finally {
            try {
                if (!keep) {
                    OfflineDownloads.refresh(context)
                    val rows = OfflineDownloads.entries.value.filter { it.id == a && it.pendingPreparation }
                    if (rows.isNotEmpty()) OfflineDownloads.removeGroup(context, rows)
                    instrumentation.runOnMainSync {
                        if (rows.isEmpty() && index(a) != null) manager.removeDownload(a)
                        if (index(b) != null) manager.removeDownload(b)
                    }
                    compose.waitUntil(20_000) {
                        index(a) == null && index(b) == null && !sidecar.exists() &&
                            OfflineDownloads.entries.value.none { it.id == a || it.id == b }
                    }
                    OfflinePlaybackProgress.delete(context, cid + 1)
                    cache.removeResource(key)
                    check(root.deleteRecursively())
                }
            } catch (cleanup: Throwable) {
                failure?.addSuppressed(cleanup) ?: throw cleanup
            } finally {
                release()
                instrumentation.runOnMainSync {
                    manager.setRequirements(requirements)
                    if (paused) manager.pauseDownloads() else manager.resumeDownloads()
                }
            }
        }
        if (phase != null) instrumentation.sendStatus(0, Bundle().apply {
            putString("queue_${branch}_phase", phase)
            putString("queue_${branch}_pid", pid.toString())
        })
    }

    private fun openQueue(graph: AppGraph, restored: Boolean) {
        val downloads = mutableStateOf(restored)
        compose.setContent {
            PiliPlusTheme {
                if (downloads.value) DownloadScreen(graph.repository, graph.videoDanmaku)
                else VideoScreen(graph.repository, bvid, graph.settings, graph.videoDanmaku,
                    preferences = PlayerPreferences(videoQuality = 64, audioQuality = 30232, showDanmaku = false),
                    onManageDanmaku = {}, onHome = {}, replies = { _, _, _, _, _, _ -> },
                    replyThread = { _, _, _, _ -> }, mediaCover = { _, _, _ -> })
            }
        }
        if (!restored) {
            val cache = hasText("缓存") and isEnabled()
            compose.waitUntil(20_000) { compose.onAllNodes(cache).fetchSemanticsNodes().size == 1 }
            compose.onNode(cache).performScrollTo().performClick()
            compose.onNode(hasText(waiting) and hasAnyAncestor(isDialog())).performClick()
            await("$waiting · 已缓存")
            compose.runOnIdle { downloads.value = true }
        }
        await("正在缓存 (2)")
        await(active).performClick()
        await("正在缓存")
        await(waiting)
    }

    private fun awaitTransfer(manager: DownloadManager, id: String, bytes: Int) {
        compose.waitUntil(20_000) {
            compose.runOnUiThread {
                manager.currentDownloads.any { it.request.id == id && it.state == Download.STATE_DOWNLOADING &&
                    it.bytesDownloaded == bytes.toLong() && !manager.downloadsPaused }
            } && OfflineDownloads.entries.value.any { it.id == id && it.state == Download.STATE_DOWNLOADING }
        }
    }

    private fun await(text: String) = compose.onNodeWithText(text).also {
        compose.waitUntil(20_000) { compose.onAllNodesWithText(text).fetchSemanticsNodes().size == 1 }
        it.assertIsDisplayed()
    }

    private fun assertCached(download: Download, uri: Uri, expected: ByteArray) {
        assertEquals(Download.STATE_COMPLETED, download.state)
        assertEquals(uri, download.request.uri)
        assertEquals(expected.size.toLong(), download.bytesDownloaded)
        val cacheOnly = CacheDataSource.Factory().setCache(OfflineDownloads.cache(context))
            .setUpstreamDataSourceFactory(null).setCacheWriteDataSinkFactory(null).createDataSource()
        val spec = DataSpec.Builder().setUri(uri).setLength(expected.size.toLong()).build()
        DataSourceInputStream(cacheOnly, spec).use { assertArrayEquals(expected, it.readBytes()) }
    }

    private fun fixtureClient(
        cid: Long, media: File, reply: ByteArray, events: MutableList<String>, bFinished: () -> Boolean,
    ) = OkHttpClient.Builder().addInterceptor { chain ->
        val request = chain.request()
        val url = request.url
        val response = Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(200).message("fixture")
        val playing = cid + 2
        val data = when (url.encodedPath) {
            "/bilibili.community.service.dm.v1.DM/DmSegMobile" -> {
                val bytes = grpcPayload(Buffer().also { checkNotNull(request.body).writeTo(it) }.readByteArray())
                if (phase == "read" || !bytes.contentEquals(grpcProto(2 to playing, 3 to 1, 4 to 1))) {
                    val correct = bytes.contentEquals(grpcProto(2 to cid, 3 to 1, 4 to 1))
                    events.add(if (correct && bFinished()) "danmaku" else "unexpected or early danmaku")
                }
                return@addInterceptor response.header("grpc-status", "0").body(grpcFrame(reply).toResponseBody()).build()
            }
            "/x/web-interface/nav" -> """{"wbi_img":{"img_url":"https://i.invalid/7cd084941338484aae1ad9425b84077c.png",
                "sub_url":"https://i.invalid/4932caff0ff746eab6f01bf08b70ac45.png"}}"""
            BiliEndpoints.videoIntro -> """{"aid":170001,"bvid":"$bvid","cid":$playing,"title":"接棒测试","pages":[
                {"page":1,"cid":$playing,"part":"预览","duration":20},{"page":2,"cid":$cid,"part":"$waiting","duration":20}]}"""
            BiliEndpoints.ugcUrl -> {
                if (phase == "read" || url.queryParameter("cid") != playing.toString()) {
                    val signed = !url.queryParameter("w_rid").isNullOrEmpty()
                    val kind = if (signed && bFinished()) "url" else "unsigned or early url"
                    events.add(listOf(kind, url.queryParameter("bvid"), url.queryParameter("cid"), url.queryParameter("qn")).joinToString(":"))
                }
                """{"timelength":20000,"durl":[{"length":20000,"url":"${Uri.fromFile(media)}"}]}"""
            }
            else -> "{}"
        }
        response.body("""{"code":0,"data":$data}""".toResponseBody()).build()
    }.build()
}
