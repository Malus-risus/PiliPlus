package com.example.piliplus

import android.content.ComponentName
import android.content.ContextWrapper
import android.content.Intent
import android.net.Uri
import android.system.Os
import androidx.activity.compose.setContent
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.key
import androidx.compose.ui.test.ComposeTimeoutException
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTouchInput
import androidx.lifecycle.viewmodel.compose.LocalViewModelStoreOwner
import androidx.lifecycle.viewmodel.compose.rememberViewModelStoreOwner
import androidx.media3.common.MimeTypes
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSourceInputStream
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.cache.CacheDataSource
import androidx.media3.exoplayer.offline.Download
import androidx.media3.exoplayer.offline.DownloadManager
import androidx.media3.exoplayer.offline.DownloadRequest
import androidx.media3.exoplayer.offline.DownloadService
import androidx.media3.exoplayer.scheduler.Requirements
import androidx.test.espresso.Espresso.pressBack
import androidx.test.ext.junit.rules.ActivityScenarioRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.example.piliplus.core.data.OfflinePlaybackProgress
import com.example.piliplus.core.data.grpcFrame
import com.example.piliplus.core.data.grpcPayload
import com.example.piliplus.core.data.grpcProto
import com.example.piliplus.core.designsystem.PiliPlusTheme
import com.example.piliplus.core.designsystem.RootFeedbackHost
import com.example.piliplus.core.designsystem.rememberRootFeedbackState
import com.example.piliplus.core.network.BiliApiClient
import com.example.piliplus.core.network.BiliEndpoints
import com.example.piliplus.core.network.BiliRepository
import com.example.piliplus.feature.download.DownloadScreen
import com.example.piliplus.feature.player.BiliDownloadService
import com.example.piliplus.feature.player.OfflineDownload
import com.example.piliplus.feature.player.OfflineDownloads
import com.example.piliplus.feature.player.PreparationStatus
import com.example.piliplus.feature.player.VideoDanmakuRepository
import com.example.piliplus.feature.player.VideoScreen
import java.io.File
import java.io.IOException
import java.net.InetAddress
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.MockResponseBody
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest
import okhttp3.OkHttpClient
import okhttp3.HttpUrl
import okhttp3.Interceptor
import okhttp3.MediaType
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import okio.BufferedSink
import okio.ForwardingSource
import okio.buffer
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith

@androidx.annotation.OptIn(UnstableApi::class)
@RunWith(AndroidJUnit4::class)
class OfflineRemovalTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val compose = createEmptyComposeRule()
    private val activity = ActivityScenarioRule<MainActivity>(
        Intent(context, MainActivity::class.java).setAction("com.example.piliplus.SHORTCUT")
            .setData(Uri.parse("bilibili://download")),
    )
    @get:Rule val rules: RuleChain = RuleChain.outerRule(compose).around(activity)

    private lateinit var manager: DownloadManager
    private lateinit var requirements: Requirements
    private var paused = false
    private var nextCid = System.currentTimeMillis()
    private val sources = mutableMapOf<String, File>()
    private val directories = mutableMapOf<Long, File>()

    @Before fun allowLocalDownloads() {
        activity.scenario.onActivity {
            manager = OfflineDownloads.manager(context)
            requirements = manager.requirements
            paused = manager.downloadsPaused
            manager.setRequirements(Requirements(0))
            manager.resumeDownloads()
        }
    }

    @After fun cleanUp() {
        if (::manager.isInitialized) activity.scenario.onActivity {
            sources.keys.forEach(manager::removeDownload)
            manager.setRequirements(requirements)
            if (paused) manager.pauseDownloads() else manager.resumeDownloads()
        }
        sources.values.forEach { it.delete() }
        directories.forEach { (cid, dir) ->
            OfflinePlaybackProgress.delete(context, cid)
            dir.deleteRecursively()
        }
    }

    @Test fun offlineRemovalClearsOnlyCompleteGroupsBeforeLateFileCleanup() {
        val cached = seed("完整", parts = 2)
        val missing = seed("缺段", parts = 2, present = 1)
        val mixed = seed("混合", parts = 2, stoppedPart = 1)
        val cid = cached.first().cid
        val first = cached.first()
        for (stale in listOf(first.copy(startTimeMs = first.startTimeMs - 1), first.copy(state = Download.STATE_STOPPED))) {
            val failure = runCatching { OfflineDownloads.removeGroup(context, listOf(stale, cached.last())) }.exceptionOrNull()
            assertTrue(failure is IllegalStateException)
        }
        assertEquals(4_000L, OfflinePlaybackProgress.read(context, cid))
        assertEquals(2, OfflineDownloads.playlist(cached.first()).size)
        for (group in listOf(mixed, missing)) {
            assertTrue(runCatching { OfflineDownloads.playlist(group.first()) }.exceptionOrNull() is IllegalArgumentException)
            OfflineDownloads.removeGroup(context, group)
            awaitCleanup(group)
            assertEquals(4_000L, OfflinePlaybackProgress.read(context, group.first().cid))
        }

        // Keep removal callbacks behind the owner's lock until a newer position has been saved.
        synchronized(OfflineDownloads) {
            OfflineDownloads.removeGroup(context, cached)
            assertNull(OfflinePlaybackProgress.read(context, cid))
            assertTrue(directories.getValue(cid).isDirectory)
            OfflinePlaybackProgress.save(context, cid, 9_000L, OfflinePlaybackProgress.generation)
        }
        awaitCleanup(cached)
        assertEquals(9_000L, OfflinePlaybackProgress.read(context, cid))
    }

    @Test fun queueCardOpensWithoutResumingAndCancellationPreservesProgress() {
        val stopped = seed("已暂停的任务", stoppedPart = 0)
        awaitText("正在缓存 (1)")
        compose.onNodeWithText("没有数据").assertDoesNotExist()
        tap("已暂停的任务")
        awaitText("正在缓存")
        compose.onNodeWithText("暂停中").assertIsDisplayed()
        assertEquals(Download.STATE_STOPPED, manager.downloadIndex.getDownload(stopped.single().id)?.state)
        pressBack()
        awaitText("离线缓存")
        awaitText("正在缓存 (1)")
        compose.onNodeWithText("没有数据").assertDoesNotExist()
        tap("已暂停的任务")
        awaitText("正在缓存")
        removeSingle("已暂停的任务")
        awaitCleanup(stopped)
        assertEquals(4_000L, OfflinePlaybackProgress.read(context, stopped.single().cid))
        awaitText("没有数据")
        pressBack()
        awaitText("离线缓存")

        val saved = seed("保留的缓存")
        val selectedReturn = seed("已暂停的任务", stoppedPart = 0)
        awaitText("保留的缓存")
        compose.onNodeWithContentDescription("多选").performClick()
        tap("保留的缓存")
        awaitText("已选: 1")
        tap("已暂停的任务")
        awaitText("正在缓存")
        compose.onNodeWithContentDescription("返回").performClick()
        awaitText("已选: 1")
        pressBack()
        tap("已暂停的任务")
        awaitText("正在缓存")
        removeSingle("已暂停的任务")
        awaitCleanup(selectedReturn)
        assertEquals(4_000L, OfflinePlaybackProgress.read(context, selectedReturn.single().cid))
        awaitText("没有数据")

        val missing = seed("缺段任务", parts = 2, present = 1)
        val mixed = seed("混合任务", parts = 2, stoppedPart = 1)
        awaitText("混合任务")
        awaitText("缺段任务")
        removeBoth(queue = true)
        for (group in listOf(mixed, missing)) {
            awaitCleanup(group)
            assertEquals(4_000L, OfflinePlaybackProgress.read(context, group.first().cid))
        }
        awaitText("没有数据")
        pressBack()
        awaitText("保留的缓存")
        assertEquals(4_000L, OfflinePlaybackProgress.read(context, saved.single().cid))
    }

    @Test fun cachedRemovalOpensPageDetailsAndClearsOnlyConfirmedCids() {
        val first = seed("第一集", videoTitle = "分集缓存")
        val second = seed("第二集", bvid = first.single().bvid, videoTitle = "分集缓存")
        val third = seed("第三集", bvid = first.single().bvid, videoTitle = "分集缓存")
        awaitText("3个视频")
        tap("分集缓存")
        awaitText("第一集")
        removeSingle("第一集")
        awaitCleanup(first)
        assertNull(OfflinePlaybackProgress.read(context, first.single().cid))
        for (group in listOf(second, third)) {
            assertEquals(4_000L, OfflinePlaybackProgress.read(context, group.single().cid))
        }
        awaitText("第二集")
        awaitText("第三集")
        removeBoth(queue = false)
        for (group in listOf(second, third)) {
            awaitCleanup(group)
            assertNull(OfflinePlaybackProgress.read(context, group.single().cid))
        }
        awaitText("离线缓存")
        awaitText("没有数据")
    }

    @Test fun cachedRemovalCancellationKeepsTheCollectionAndItsPages() {
        val first = seed("上篇", videoTitle = "上下篇", collection = true)
        val second = seed("下篇", bvid = first.single().bvid, videoTitle = "上下篇", collection = true)
        val other = seed("番外", collection = true)
        awaitText("3个视频")
        tap("缓存合集")
        awaitText("2个视频")
        tap("上下篇")
        awaitText("上篇")
        removeSingle("上篇", confirm = false)
        awaitText("上篇")
        pressBack()
        awaitText("番外")
        compose.onNodeWithContentDescription("返回").performClick()
        awaitText("离线缓存")
        awaitText("3个视频")
        for (group in listOf(first, second, other)) {
            val entry = group.single()
            assertEquals(4_000L, OfflinePlaybackProgress.read(context, entry.cid))
            assertEquals(Download.STATE_COMPLETED, manager.downloadIndex.getDownload(entry.id)?.state)
            assertTrue(File(directories.getValue(entry.cid), "entry.json").isFile)
        }
        removeSingle("缓存合集", prompt = "确定删除？")
        for (group in listOf(first, second, other)) {
            awaitCleanup(group)
            assertNull(OfflinePlaybackProgress.read(context, group.single().cid))
        }
        awaitText("没有数据")
    }

    private val wbiNavigation = """{"wbi_img":{"img_url":"https://i.invalid/7cd084941338484aae1ad9425b84077c.png",
        "sub_url":"https://i.invalid/4932caff0ff746eab6f01bf08b70ac45.png"}}"""

    private inner class CacheFixture(
        val cid: Long, val seconds: Int, val course: Boolean = false,
        val failSecond: AtomicBoolean = AtomicBoolean(false),
        val delayFirst: CountDownLatch? = null,
        val progressive: List<Uri> = emptyList(),
        val delayTargetUrl: CountDownLatch? = null,
        val bvid: String = "BV17x411w7KC",
        val playingMedia: Uri? = null,
        private val dispatchTarget: Interceptor? = null,
    ) {
        val id = "$bvid-$cid"
        val directory = File(context.filesDir, "offline-sidecars/$id")
        val playing = nextCid++
        val title = "缓存目标$cid"
        val first = grpcProto(2 to cid, 3 to 1, 4 to 1)
        val second = grpcProto(2 to cid, 3 to 1, 4 to 2)
        val requests = CopyOnWriteArrayList<ByteArray>()
        val danmakuRequests = CopyOnWriteArrayList<ByteArray>()
        val urls = CopyOnWriteArrayList<HttpUrl>()
        val infoRequests = CopyOnWriteArrayList<HttpUrl>()
        val returned = CountDownLatch(1)
        val targetUrlReleased = CountDownLatch(1)
        val registeredAtFetch = AtomicBoolean()
        val client = OkHttpClient.Builder().apply { dispatchTarget?.let { addInterceptor(it) } }.addInterceptor { chain ->
            val request = chain.request()
            val response = Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(200).message("fixture")
            if (request.url.encodedPath == "/bilibili.community.service.dm.v1.DM/DmSegMobile") {
                val body = Buffer().also { checkNotNull(request.body).writeTo(it) }
                val bytes = grpcPayload(body.readByteArray())
                danmakuRequests.add(bytes)
                if (bytes.contentEquals(first)) {
                    registeredAtFetch.set(File(directory, "entry.json").isFile &&
                        OfflineDownloads.entries.value.any { it.id == id && it.pendingPreparation })
                    requests.add(bytes)
                    check(delayFirst == null || delayFirst.await(90, TimeUnit.SECONDS)) {
                        "Fixture did not release the first danmaku response"
                    }
                    returned.countDown()
                } else if (bytes.contentEquals(second) || bytes.contentEquals(grpcProto(2 to cid, 3 to 1, 4 to 3))) {
                    requests.add(bytes)
                }
                val status = if (bytes.contentEquals(second) && failSecond.get()) "14" else "0"
                return@addInterceptor response.header("grpc-status", status)
                    .body(grpcFrame(grpcProto(1 to grpcProto(1 to 1, 7 to "fixture"))).toResponseBody()).build()
            }
            val target = request.url.queryParameter("cid") == cid.toString()
            val data = when (request.url.encodedPath) {
                BiliEndpoints.videoIntro -> """{
                    "aid":170001,"bvid":"$bvid","cid":$playing,"title":"缓存时长夹具","pages":[
                        {"page":1,"cid":$playing,"part":"正在播放","duration":20},
                        {"page":2,"cid":$cid,"part":"$title","duration":$seconds}
                    ]}"""
                BiliEndpoints.pugvInfo -> """{"season_id":88,"title":"缓存课程","episodes":[
                    {"id":10,"aid":170002,"cid":$playing,"from":"pugv","title":"1","long_title":"正在播放","duration":20},
                    {"id":11,"aid":170001,"cid":$cid,"from":"pugv","title":"2","long_title":"$title","duration":$seconds}
                ]}"""
                BiliEndpoints.ugcUrl, BiliEndpoints.ogvUrl, BiliEndpoints.pugvUrl -> {
                    if (target) urls.add(request.url)
                    if (target && delayTargetUrl != null) {
                        check(delayTargetUrl.await(90, TimeUnit.SECONDS)) { "Fixture did not release the target stream request" }
                        targetUrlReleased.countDown()
                    }
                    val video = if (!target) {
                        """{"timelength":20000,"durl":[{"length":20000,"url":"${playingMedia ?: "https://127.0.0.1:1/play.mp4"}"}]}"""
                    } else if (progressive.isNotEmpty()) {
                        val parts = progressive.joinToString(",") { """{"length":10000,"url":"$it"}""" }
                        """{"timelength":20000,"durl":[$parts]}"""
                    } else {
                        """{"dash":{"duration":20,"video":[{"id":80,"base_url":"https://127.0.0.1:1/cache.m4s",
                            "mime_type":"video/mp4","segment_base":{"initialization":"0-100","index_range":"101-200"}}]}}"""
                    }
                    if (request.url.encodedPath == BiliEndpoints.ogvUrl) """{"video_info":$video}""" else video
                }
                BiliEndpoints.playInfo -> {
                    if (target) {
                        infoRequests.add(request.url)
                        return@addInterceptor response.body("""{"code":-1,"message":"可选字幕不可用"}""".toResponseBody()).build()
                    }
                    "{}"
                }
                "/x/web-interface/nav" -> wbiNavigation
                else -> "{}"
            }
            response.body("""{"code":0,"data":$data}""".toResponseBody()).build()
        }.build()
        val graph = awaitTestAppGraph()
        val repository = BiliRepository(BiliApiClient(client = client))
        val danmaku = VideoDanmakuRepository(graph.settings, graph.sessions)

        fun select() {
            activity.scenario.onActivity {
                it.setContent {
                    PiliPlusTheme {
                        VideoScreen(repository, if (course) "" else bvid, graph.settings, danmaku, onManageDanmaku = {}, onHome = {},
                            episodeId = if (course) 10L else null, seasonId = if (course) 88L else null, pugv = course,
                            replies = { _, _, _, _, _, _ -> }, replyThread = { _, _, _, _ -> }, mediaCover = { _, _, _ -> },
                            courseImage = { _, _, _ -> })
                    }
                }
            }
            compose.waitUntil(20_000) {
                val cache = compose.onAllNodesWithText("缓存").fetchSemanticsNodes()
                cache.size == 1 && !cache.single().config.contains(androidx.compose.ui.semantics.SemanticsProperties.Disabled)
            }
            compose.onNodeWithText("缓存").performScrollTo().assertIsEnabled().performClick()
            compose.onNode(hasText(title) and hasAnyAncestor(isDialog())).performClick()
            compose.waitUntil(15_000) { compose.onAllNodesWithText("$title · 已缓存").fetchSemanticsNodes().size == 1 }
            compose.onNodeWithText("$title · 已缓存").assertIsNotEnabled()
        }

        fun showDownloads(screenRepository: BiliRepository = repository, fresh: Boolean = false) {
            activity.scenario.onActivity { host ->
                // Each new entry needs its own SavedStateHandle as well as a fresh ViewModelStore.
                val entry = if (fresh) Any() else null
                host.setContent {
                    PiliPlusTheme {
                        val feedback = rememberRootFeedbackState()
                        RootFeedbackHost(feedback) {
                            if (entry != null) key(entry) {
                                val owner = rememberViewModelStoreOwner()
                                CompositionLocalProvider(LocalViewModelStoreOwner provides owner) {
                                    DownloadScreen(screenRepository, danmaku, feedback = feedback)
                                }
                            } else DownloadScreen(screenRepository, danmaku, feedback = feedback)
                        }
                    }
                }
            }
        }

        fun openQueue() {
            showDownloads()
            awaitText("正在缓存 (1)")
            tap(title)
            awaitText("正在缓存")
        }

        fun assertNoMedia() {
            assertTrue(urls.isEmpty())
            assertTrue(infoRequests.isEmpty())
            assertNull(manager.downloadIndex.getDownload(id))
            assertTrue(OfflineDownloads.entries.value.single { it.cid == cid }.pendingPreparation)
            assertTrue(!File(directory, "danmaku.pb").exists())
        }

        fun assertHandoff() {
            compose.waitUntil(20_000) {
                OfflineDownloads.entries.value.any { it.id == id && !it.pendingPreparation }
            }
            val request = checkNotNull(manager.downloadIndex.getDownload(id)).request
            val manifest = File(checkNotNull(request.uri.path))
            assertTrue(manifest.readText().contains("mediaPresentationDuration=\"PT20.000S\""))
            val metadata = Json.parseToJsonElement(request.data.decodeToString()).jsonObject
            assertEquals(20_000L, metadata.getValue("durationMs").jsonPrimitive.long)
            val sidecar = Json.parseToJsonElement(File(directory, "entry.json").readText()).jsonObject
            assertEquals(seconds * 1_000L, sidecar.getValue("totalTimeMilli").jsonPrimitive.long)
            assertTrue(File(directory, "danmaku.pb").isFile)
            assertTrue(registeredAtFetch.get())
            val url = urls.single()
            assertEquals(bvid, url.queryParameter("bvid"))
            assertEquals(cid.toString(), url.queryParameter("cid"))
            assertEquals(metadata.getValue("quality").jsonPrimitive.content, url.queryParameter("qn"))
            if (course) {
                assertEquals("11", url.queryParameter("ep_id"))
                assertEquals("88", url.queryParameter("season_id"))
                assertEquals("pugv", url.queryParameter("biz_type"))
                assertEquals(170001L, metadata.getValue("pugvAid").jsonPrimitive.long)
                assertEquals(11L, metadata.getValue("episodeId").jsonPrimitive.long)
                assertTrue(infoRequests.isEmpty())
            }
        }

        fun seedProgressiveTransfer(uri: Uri, withMetadata: Boolean = true) {
            // Playback URLs are upgraded to HTTPS. Seed the loopback HTTP request directly in Media3.
            check(directory.mkdirs())
            File(directory, "entry.json").writeText(
                """{"format":"piliplus-media3-v1","group":"$id","bvid":"$bvid","cid":$cid,"files":["danmaku.pb"]}""",
            )
            File(directory, "danmaku.pb").writeBytes(byteArrayOf(1))
            OfflinePlaybackProgress.save(context, cid, 4_000L, OfflinePlaybackProgress.generation)
            val data = """{"group":"$id","bvid":"$bvid","cid":$cid,"title":"$title","durationMs":20000}"""
            val builder = DownloadRequest.Builder(id, uri).setMimeType(MimeTypes.VIDEO_MP4)
            if (withMetadata) builder.setData(data.encodeToByteArray())
            activity.scenario.onActivity { manager.addDownload(builder.build(), Download.STOP_REASON_NONE) }
        }

        fun addFirstPart(original: File) {
            original.writeBytes(ByteArray(4096) { 1 })
            val data = Json.parseToJsonElement(File(directory, "entry.json").readText()).jsonObject
            val selection = data.getValue("preparation").jsonObject
            val metadata = JsonObject(selection + mapOf(
                "parts" to JsonPrimitive(2),
                "progressiveDurationsMs" to JsonArray(List(2) { JsonPrimitive(10_000) }),
            ))
            val request = DownloadRequest.Builder("$id-part0", Uri.fromFile(original)).setMimeType(MimeTypes.VIDEO_MP4)
                .setData(metadata.toString().encodeToByteArray()).build()
            activity.scenario.onActivity { manager.addDownload(request, Download.STOP_REASON_NONE) }
            compose.waitUntil(20_000) { manager.downloadIndex.getDownload(request.id)?.state == Download.STATE_COMPLETED }
        }

        fun remove(keepSidecar: Boolean = false) {
            fun rows() = OfflineDownloads.entries.value.filter { it.groupId == id }
            fun describe(rows: List<OfflineDownload>) = rows.map {
                "${it.groupId}: state=${it.state}, complete=${it.complete}, preparation=${it.preparationStatus}"
            }
            val before = rows()
            var refreshed = before
            try {
                OfflineDownloads.refresh(context)
                refreshed = rows()
                if (refreshed.isNotEmpty() && refreshed.none { it.state == Download.STATE_REMOVING }) {
                    OfflineDownloads.removeGroup(context, refreshed)
                }
                compose.waitUntil(20_000) {
                    (keepSidecar || !directory.exists()) && (listOf(id) + progressive.indices.map { "$id-part$it" }).all {
                        manager.downloadIndex.getDownload(it) == null
                    }
                }
            } catch (failure: Throwable) {
                throw AssertionError("Fixture cleanup $id: before=${describe(before)}, " +
                    "refreshed=${describe(refreshed)}, current=${describe(rows())}", failure)
            }
        }
    }

    @Test fun videoCacheQueuesTheStreamDurationAndRequestsDanmakuUsingTheSelectedPageDuration() {
        val fixture = CacheFixture(nextCid++, 360)
        with(fixture) {
            try {
                select()
                assertHandoff()
                assertArrayEquals(first, requests.single())
                assertEquals(1, infoRequests.size)
            } finally { remove() }
        }
    }

    @Test fun completingTheFirstLocalStreamStartsTheWaitingEpisodeWithoutReopeningDownloads() {
        val gate = CountDownLatch(1)
        val media = File.createTempFile("queue-first", ".mp4", context.cacheDir)
        val first = CacheFixture(nextCid++, 20, progressive = listOf(Uri.fromFile(media)), delayTargetUrl = gate)
        val waiting = CacheFixture(nextCid++, 20, course = true)
        try {
            media.writeBytes(ByteArray(4096) { 1 })
            first.select()
            compose.waitUntil(15_000) { first.urls.size == 1 }
            waiting.select()
            assertEquals(PreparationStatus.WAITING,
                OfflineDownloads.entries.value.single { it.cid == waiting.cid }.preparationStatus)
            waiting.assertNoMedia()
            assertTrue(waiting.requests.isEmpty())
            val completed = runBlocking {
                withTimeout(20_000) {
                    // Capture the first completion publication inline, before any later queue refresh.
                    val snapshot = async(Dispatchers.Unconfined, start = CoroutineStart.UNDISPATCHED) {
                        OfflineDownloads.entries.first { rows -> rows.any { it.id == first.id && it.complete } }
                    }
                    gate.countDown()
                    snapshot.await()
                }
            }
            assertEquals(PreparationStatus.DANMAKU, completed.single { it.id == waiting.id }.preparationStatus)
            waiting.assertHandoff()
            assertEquals(Download.STATE_COMPLETED, manager.downloadIndex.getDownload(first.id)?.state)
            assertArrayEquals(waiting.first, waiting.requests.single())
            assertEquals(1, first.urls.size)
        } finally {
            gate.countDown()
            try { waiting.remove() } finally {
                first.remove()
                media.delete()
            }
        }
    }

    @Test fun deletingAnActiveMedia3TransferStartsTheWaitingEpisode() = removeDuringTransfer(TransferRemoval.ACTIVE)

    @Test fun deletingBothSelectedTransfersDoesNotStartTheWaitingEpisode() = removeDuringTransfer(TransferRemoval.BOTH)

    @Test fun deletingAPausedMedia3TransferDoesNotStartTheWaitingEpisode() = removeDuringTransfer(TransferRemoval.PAUSED)

    private enum class TransferRemoval { ACTIVE, BOTH, PAUSED }

    private fun removeDuringTransfer(removal: TransferRemoval) {
        MockWebServer().use { server ->
            val transferBytes = 8 * 1024 * 1024
            val transfers = CopyOnWriteArrayList<Pair<String, String>>()
            server.dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse {
                    transfers.add(request.method.orEmpty() to request.url.encodedPath)
                    return if (request.url.encodedPath == "/active.mp4") {
                        MockResponse.Builder().body(Buffer().write(ByteArray(transferBytes)))
                            .throttleBody(32 * 1024L, 500, TimeUnit.MILLISECONDS).build()
                    } else MockResponse.Builder().code(404).build()
                }
            }
            server.start(InetAddress.getByName("127.0.0.1"), 0)
            val uri = Uri.parse(server.url("/active.mp4").newBuilder().host("127.0.0.1").build().toString())
            val active = CacheFixture(nextCid++, 20, progressive = listOf(uri))
            val media = File.createTempFile("queue-after-removal", ".mp4", context.cacheDir)
            val waiting = CacheFixture(nextCid++, 20, course = true, progressive = listOf(Uri.fromFile(media)))
            fun index() = manager.downloadIndex.getDownload(active.id)
            fun isTransferring(): Boolean {
                if (index()?.state != Download.STATE_DOWNLOADING) return false
                var receiving = false
                activity.scenario.onActivity {
                    val live = manager.currentDownloads.singleOrNull { it.request.id == active.id }
                    receiving = live != null && live.state == Download.STATE_DOWNLOADING &&
                        live.bytesDownloaded in 1L until transferBytes.toLong()
                }
                return receiving
            }
            fun assertWaiting() {
                assertEquals(PreparationStatus.WAITING,
                    OfflineDownloads.entries.value.single { it.id == waiting.id }.preparationStatus)
                waiting.assertNoMedia()
                assertTrue(waiting.requests.isEmpty())
            }
            fun cacheDanmakuRequests() = waiting.danmakuRequests.filterNot {
                it.contentEquals(grpcProto(2 to waiting.playing, 3 to 1, 4 to 1))
            }
            var testFailure: Throwable? = null
            try {
                media.writeBytes(ByteArray(4096) { 1 })
                active.seedProgressiveTransfer(uri)
                OfflinePlaybackProgress.save(context, waiting.cid, 6_000L, OfflinePlaybackProgress.generation)
                compose.waitUntil(20_000) {
                    transfers.isNotEmpty() && isTransferring() && OfflineDownloads.entries.value.any {
                        it.id == active.id && it.state == Download.STATE_DOWNLOADING && !it.pendingPreparation
                    }
                }
                assertEquals(listOf("GET" to "/active.mp4"), transfers.toList())
                waiting.select()
                assertWaiting()
                assertTrue(cacheDanmakuRequests().isEmpty())
                waiting.showDownloads()
                awaitText("正在缓存 (2)")
                tap(active.title)
                awaitText("正在缓存")
                awaitText("正在下载")
                awaitText("等待中")
                assertTrue("A must still be transferring before the queue action", isTransferring())

                runBlocking {
                    val states = CopyOnWriteArrayList<PreparationStatus?>()
                    val observation = launch(Dispatchers.Unconfined, start = CoroutineStart.UNDISPATCHED) {
                        OfflineDownloads.entries.collect { rows ->
                            rows.singleOrNull { it.id == waiting.id }?.let { states.add(it.preparationStatus) }
                        }
                    }
                    try {
                        if (removal == TransferRemoval.PAUSED) {
                            tap(active.title)
                            awaitText("暂停中")
                            assertEquals(Download.STATE_STOPPED, index()?.state)
                            assertWaiting()
                        }
                        if (removal == TransferRemoval.BOTH) removeBoth(queue = true) else removeSingle(active.title)
                        compose.waitUntil(20_000) {
                            index() == null && !active.directory.exists() && OfflineDownloads.entries.value.none { it.id == active.id }
                        }
                        // The removal callback holds this lock through its decision to start the next item.
                        synchronized(OfflineDownloads) {
                            assertTrue(OfflineDownloads.cache(context).getCachedSpans(uri.toString()).isEmpty())
                            if (removal == TransferRemoval.ACTIVE) {
                                val next = OfflineDownloads.entries.value.single { it.id == waiting.id }
                                assertTrue("Removal left B in ${next.preparationStatus}",
                                    next.preparationStatus != PreparationStatus.WAITING)
                            }
                        }
                        assertEquals(4_000L, OfflinePlaybackProgress.read(context, active.cid))
                        when (removal) {
                            TransferRemoval.ACTIVE -> {
                                compose.waitUntil(20_000) {
                                    manager.downloadIndex.getDownload(waiting.id)?.state == Download.STATE_COMPLETED &&
                                        OfflineDownloads.entries.value.any { it.id == waiting.id && it.complete }
                                }
                                val request = checkNotNull(manager.downloadIndex.getDownload(waiting.id)).request
                                assertEquals(Uri.fromFile(media), request.uri)
                                assertTrue(OfflineDownloads.cache(context).isCached(request.uri.toString(), 0, 4096))
                                assertTrue(waiting.registeredAtFetch.get())
                                assertArrayEquals(waiting.first, cacheDanmakuRequests().single())
                                assertEquals(waiting.cid.toString(), waiting.urls.single().queryParameter("cid"))
                            }
                            TransferRemoval.BOTH -> {
                                awaitText("没有数据")
                                assertTrue(!waiting.directory.exists())
                                assertTrue(OfflineDownloads.entries.value.none { it.id == waiting.id })
                                assertTrue(states.isNotEmpty() && states.all {
                                    it == PreparationStatus.WAITING || it == PreparationStatus.CANCELLING
                                })
                            }
                            TransferRemoval.PAUSED -> {
                                awaitText("等待中")
                                assertWaiting()
                                assertEquals(setOf(PreparationStatus.WAITING), states.toSet())
                            }
                        }
                        if (removal != TransferRemoval.ACTIVE) {
                            assertTrue(cacheDanmakuRequests().isEmpty() && waiting.urls.isEmpty() && waiting.infoRequests.isEmpty())
                            assertNull(manager.downloadIndex.getDownload(waiting.id))
                        }
                        assertEquals(6_000L, OfflinePlaybackProgress.read(context, waiting.cid))
                        assertEquals(listOf("GET" to "/active.mp4"), transfers.toList())
                    } finally { observation.cancelAndJoin() }
                }
            } catch (failure: Throwable) {
                testFailure = failure
                throw failure
            } finally {
                // Retire B first so removing A during cleanup cannot start a leftover waiting item.
                var cleanupFailure = testFailure
                fun cleanup(action: () -> Unit) {
                    try { action() } catch (failure: Throwable) {
                        cleanupFailure?.addSuppressed(failure) ?: run { cleanupFailure = failure }
                    }
                }
                cleanup { waiting.remove() }
                cleanup { active.remove() }
                cleanup { OfflinePlaybackProgress.delete(context, waiting.cid) }
                cleanup { OfflinePlaybackProgress.delete(context, active.cid) }
                cleanup { check(media.delete()) }
                if (testFailure == null) cleanupFailure?.let { throw it }
            }
        }
    }

    @Test fun deletingActiveTransferResumesPausedQueueHeadBeforeWaitingEpisode() =
        exerciseQueueHandoff(QueueAction.DELETE)

    @Test fun deletingActiveTransferResumesPausedQueueHeadWithoutWaitingEpisode() =
        exerciseQueueHandoff(QueueAction.DELETE, includeWaiting = false)

    @Test fun completingActiveTransferResumesPausedQueueHeadWithoutWaitingEpisode() =
        exerciseQueueHandoff(QueueAction.COMPLETE, includeWaiting = false)

    @Test fun completingActiveTransferResumesPausedQueueHeadBeforeWaitingEpisode() =
        exerciseQueueHandoff(QueueAction.COMPLETE)

    @Test fun deletingActiveTransferWithoutMetadataResumesHeadAndKeepsLegacySidecar() =
        exerciseQueueHandoff(QueueAction.DELETE_LEGACY)

    @Test fun deletingPausedHeadAndActiveTransferStartsOnlyTheUnselectedEpisode() =
        exerciseQueueHandoff(QueueAction.DELETE_BOTH)

    @Test fun failedSecondRemovalKeepsWaitingEpisodeSelectedAndUnstarted() =
        exerciseQueueHandoff(QueueAction.SECOND_FAILS)

    @Test fun deletingTransferDuringGlobalPauseDoesNotResumePausedHeadOrWaitingEpisode() =
        exerciseQueueHandoff(QueueAction.DELETE_WHILE_GLOBALLY_PAUSED)

    private enum class QueueAction { DELETE, COMPLETE, DELETE_LEGACY, DELETE_BOTH, SECOND_FAILS, DELETE_WHILE_GLOBALLY_PAUSED }

    private fun exerciseQueueHandoff(action: QueueAction, includeWaiting: Boolean = true) {
        val legacy = action == QueueAction.DELETE_LEGACY
        val resumesHead = action in listOf(QueueAction.DELETE, QueueAction.COMPLETE, QueueAction.DELETE_LEGACY)
        val removesHead = action == QueueAction.DELETE_BOTH
        val globallyPaused = action == QueueAction.DELETE_WHILE_GLOBALLY_PAUSED
        MockWebServer().use { server ->
            val transferBytes = 8 * 1024 * 1024
            val resumeHead = CountDownLatch(1)
            val finishActive = CountDownLatch(1)
            val initialRequests = listOf(Triple("GET", "/head.mp4", null), Triple("GET", "/active.mp4", null))
            val requests = CopyOnWriteArrayList<Triple<String, String, String?>>()
            server.dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse {
                    val path = request.url.encodedPath
                    val range = request.headers["Range"]
                    requests.add(Triple(request.method.orEmpty(), path, range))
                    if (path != "/head.mp4" && path != "/active.mp4") return MockResponse.Builder().code(404).build()
                    if (path == "/active.mp4" && range == null && action == QueueAction.COMPLETE) {
                        return MockResponse.Builder().body(object : MockResponseBody {
                            override val contentLength = transferBytes.toLong()

                            override fun writeTo(sink: BufferedSink) {
                                val prefix = 256 * 1024
                                sink.write(ByteArray(prefix))
                                sink.flush()
                                if (!finishActive.await(25, TimeUnit.SECONDS)) throw IOException("B was not released")
                                sink.write(ByteArray(transferBytes - prefix))
                            }
                        }).build()
                    }
                    if (range == null) return MockResponse.Builder().body(Buffer().write(ByteArray(transferBytes)))
                        .throttleBody(32 * 1024L, 500, TimeUnit.MILLISECONDS).build()
                    val start = range.substringAfter("bytes=", "").substringBefore('-').toIntOrNull()
                    if (path != "/head.mp4" || start == null || start !in 1 until transferBytes) {
                        return MockResponse.Builder().code(416).build()
                    }
                    // Keep A incomplete while the test checks that C has not started.
                    if (!resumeHead.await(25, TimeUnit.SECONDS)) return MockResponse.Builder().code(503).build()
                    return MockResponse.Builder().code(206)
                        .addHeader("Content-Range", "bytes $start-${transferBytes - 1}/$transferBytes")
                        .body(Buffer().write(ByteArray(transferBytes - start) { 1 })).build()
                }
            }
            server.start(InetAddress.getByName("127.0.0.1"), 0)
            fun localUri(path: String) = Uri.parse(server.url(path).newBuilder().host("127.0.0.1").build().toString())
            val headUri = localUri("/head.mp4")
            val activeUri = localUri("/active.mp4")
            val head = CacheFixture(nextCid++, 20, progressive = listOf(headUri))
            val active = CacheFixture(nextCid++, 20, progressive = listOf(activeUri))
            val activeTitle = if (legacy) active.id else active.title
            val media = File.createTempFile("queue-order-waiting", ".mp4", context.cacheDir)
            val waiting = CacheFixture(nextCid++, 20, course = true, progressive = listOf(Uri.fromFile(media)))
            val cache = OfflineDownloads.cache(context)
            fun entries() = OfflineDownloads.entries.value
            fun index(fixture: CacheFixture) = manager.downloadIndex.getDownload(fixture.id)
            fun gone(fixture: CacheFixture, keepSidecar: Boolean = false) = index(fixture) == null &&
                (keepSidecar || !fixture.directory.exists()) && entries().none { it.id == fixture.id }
            fun headSpans() = cache.getCachedSpans(headUri.toString()).map { it.position to it.length }
            fun awaitTransfer(fixture: CacheFixture, path: String) {
                compose.waitUntil(20_000) {
                    if (index(fixture)?.state != Download.STATE_DOWNLOADING ||
                        requests.none { it == Triple("GET", path, null) } ||
                        entries().none { it.id == fixture.id && it.state == Download.STATE_DOWNLOADING }) return@waitUntil false
                    var receiving = false
                    activity.scenario.onActivity {
                        val download = manager.currentDownloads.singleOrNull { it.request.id == fixture.id }
                        receiving = download != null && download.state == Download.STATE_DOWNLOADING &&
                            download.bytesDownloaded in 1L until transferBytes.toLong()
                    }
                    receiving
                }
            }
            fun cacheDanmakuRequests() = waiting.danmakuRequests.filterNot {
                it.contentEquals(grpcProto(2 to waiting.playing, 3 to 1, 4 to 1))
            }
            fun assertWaiting() {
                assertEquals(PreparationStatus.WAITING,
                    entries().single { it.id == waiting.id }.preparationStatus)
                waiting.assertNoMedia()
                assertTrue(cacheDanmakuRequests().isEmpty())
            }
            fun selectForRemoval(first: CacheFixture, second: CacheFixture) {
                compose.onNodeWithContentDescription("多选").performClick()
                tap(first.title)
                tap(second.title)
                awaitText("已选: 2")
                compose.onNodeWithText("移除").performClick()
                awaitText("确定删除选中视频？")
                compose.onNodeWithText("确认").performClick()
            }
            var testFailure: Throwable? = null
            var readOnly = false
            try {
                media.writeBytes(ByteArray(4096) { 2 })
                head.seedProgressiveTransfer(headUri)
                awaitTransfer(head, "/head.mp4")
                head.openQueue()
                tap(head.title)
                awaitText("暂停中")
                compose.waitUntil(20_000) {
                    index(head)?.state == Download.STATE_STOPPED && cache.isCached(headUri.toString(), 0, 1)
                }
                pressBack()
                awaitText("离线缓存")

                active.seedProgressiveTransfer(activeUri, withMetadata = !legacy)
                awaitTransfer(active, "/active.mp4")
                val paused = checkNotNull(index(head))
                val pausedSpans = headSpans()
                val pausedPrefix = cache.getCachedLength(headUri.toString(), 0, transferBytes.toLong())
                fun assertResumeRequests() {
                    val sequence = requests.toList()
                    assertEquals(initialRequests, sequence.take(2))
                    assertEquals("Expected exactly one resume request: $sequence", 3, sequence.size)
                    val (method, path, range) = sequence.last()
                    assertEquals("GET", method)
                    assertEquals("/head.mp4", path)
                    // Media3 may bound the request using the total length already recorded in its cache.
                    assertTrue("Expected a Range covering the uncached suffix after $pausedPrefix: $range",
                        range == "bytes=$pausedPrefix-" || range == "bytes=$pausedPrefix-${transferBytes - 1}")
                }
                assertEquals(Download.STATE_STOPPED, paused.state)
                assertEquals(1, paused.stopReason)
                assertTrue("A must keep a nonzero partial cache before B finishes: $pausedPrefix",
                    pausedPrefix in 1L until transferBytes.toLong())
                val legacyEntry = if (legacy) File(active.directory, "entry.json").readBytes() else null
                if (legacy) assertTrue(checkNotNull(index(active)).request.data.isEmpty())
                if (includeWaiting) {
                    waiting.select()
                    assertWaiting()
                    waiting.showDownloads()
                }
                val queued = if (includeWaiting) listOf(head.title, activeTitle, waiting.title) else listOf(head.title, activeTitle)
                awaitText("正在缓存 (${queued.size})")
                tap(activeTitle)
                awaitText("正在缓存")
                val ordered = queued.map {
                    val node = compose.onNodeWithText(it).assertIsDisplayed().fetchSemanticsNode()
                    node.boundsInRoot.top to node.boundsInRoot.left
                }
                assertEquals(queued.size, ordered.distinct().size)
                assertEquals(ordered.sortedWith(compareBy({ it.first }, { it.second })), ordered)
                assertEquals(initialRequests, requests.toList())
                assertEquals(Download.STATE_STOPPED, index(head)?.state)
                assertEquals(Download.STATE_DOWNLOADING, index(active)?.state)
                activity.scenario.onActivity { assertTrue(!manager.downloadsPaused) }

                runBlocking {
                    val earlyHandoff = AtomicBoolean()
                    val unexpectedHeadStart = AtomicBoolean()
                    val observation = launch(Dispatchers.Unconfined, start = CoroutineStart.UNDISPATCHED) {
                        OfflineDownloads.entries.collect { rows ->
                            val nextStarted = rows.any {
                                it.id == waiting.id && it.preparationStatus != PreparationStatus.WAITING
                            }
                            if (nextStarted && when {
                                    resumesHead -> rows.none { it.id == head.id && it.complete }
                                    removesHead -> rows.any { it.id == head.id || it.id == active.id }
                                    else -> true
                                }) earlyHandoff.set(true)
                            if (!resumesHead && rows.any {
                                    it.id == head.id && (it.state == Download.STATE_QUEUED ||
                                        it.state == Download.STATE_DOWNLOADING || it.state == Download.STATE_RESTARTING)
                                }) unexpectedHeadStart.set(true)
                        }
                    }
                    try {
                        when (action) {
                            QueueAction.DELETE, QueueAction.DELETE_LEGACY -> removeSingle(activeTitle)
                            QueueAction.COMPLETE -> {
                                assertEquals(1L, finishActive.count)
                                assertEquals(Download.STATE_DOWNLOADING, index(active)?.state)
                                finishActive.countDown()
                            }
                            QueueAction.DELETE_BOTH -> selectForRemoval(head, active)
                            QueueAction.DELETE_WHILE_GLOBALLY_PAUSED -> {
                                OfflineDownloads.pauseAll(context)
                                compose.waitUntil(20_000) {
                                    entries().any { it.id == active.id && it.globallyPaused && it.paused }
                                }
                                removeSingle(activeTitle)
                            }
                            QueueAction.SECOND_FAILS -> {
                                // C remains readable and selected, but publishing its cancellation must fail.
                                Os.chmod(waiting.directory.path, 320) // 0500
                                readOnly = true
                                assertTrue("Only C's sidecar directory must reject writes", !waiting.directory.canWrite())
                                selectForRemoval(active, waiting)
                                val failureNotice = hasText("Permission denied", substring = true, ignoreCase = true) or
                                    hasText("EACCES", substring = true) or hasText("无法删除下载")
                                compose.waitUntil(15_000) {
                                    compose.onAllNodes(failureNotice).fetchSemanticsNodes().size == 1
                                }
                                compose.onNode(failureNotice).assertIsDisplayed()
                                awaitText("已选: 1")
                                compose.onNodeWithText(waiting.title).assertIsSelected()
                            }
                        }
                        if (action == QueueAction.COMPLETE) {
                            compose.waitUntil(20_000) {
                                index(active)?.state == Download.STATE_COMPLETED && entries().any { it.id == active.id && it.complete }
                            }
                            val completed = checkNotNull(index(active))
                            assertEquals(activeUri, completed.request.uri)
                            assertEquals(transferBytes.toLong(), completed.bytesDownloaded)
                            assertTrue(cache.isCached(activeUri.toString(), 0, transferBytes.toLong()))
                        } else {
                            compose.waitUntil(20_000) { gone(active, keepSidecar = legacy) }
                            synchronized(OfflineDownloads) {
                                assertTrue(cache.getCachedSpans(activeUri.toString()).isEmpty())
                                if (includeWaiting && !removesHead) assertWaiting()
                            }
                        }
                        assertEquals(4_000L, OfflinePlaybackProgress.read(context, active.cid))
                        if (resumesHead) {
                            compose.waitUntil(20_000) {
                                requests.size > initialRequests.size || earlyHandoff.get()
                            }
                            if (includeWaiting) assertWaiting()
                            assertResumeRequests()
                            val resumed = checkNotNull(index(head))
                            assertEquals(Download.STATE_DOWNLOADING, resumed.state)
                            assertEquals(Download.STOP_REASON_NONE, resumed.stopReason)
                            assertEquals(paused.startTimeMs, resumed.startTimeMs)
                            assertEquals(paused.request, resumed.request)
                            assertTrue(cache.isCached(headUri.toString(), 0, pausedPrefix))
                            resumeHead.countDown()
                            compose.waitUntil(20_000) {
                                index(head)?.state == Download.STATE_COMPLETED && entries().any { it.id == head.id && it.complete }
                            }
                            val completed = checkNotNull(index(head))
                            assertEquals(paused.startTimeMs, completed.startTimeMs)
                            assertEquals(paused.request, completed.request)
                            assertEquals(transferBytes.toLong(), completed.bytesDownloaded)
                            assertTrue(cache.isCached(headUri.toString(), 0, transferBytes.toLong()))
                            assertResumeRequests()
                        } else if (removesHead) {
                            compose.waitUntil(20_000) { gone(head) }
                            assertTrue(cache.getCachedSpans(headUri.toString()).isEmpty())
                            assertEquals(initialRequests, requests.toList())
                        } else {
                            assertWaiting()
                            if (action == QueueAction.SECOND_FAILS) {
                                compose.onNodeWithText(waiting.title).assertIsSelected()
                            }
                            val stillPaused = checkNotNull(index(head))
                            assertEquals(Download.STATE_STOPPED, stillPaused.state)
                            assertEquals(paused.stopReason, stillPaused.stopReason)
                            assertEquals(paused.startTimeMs, stillPaused.startTimeMs)
                            assertEquals(paused.request, stillPaused.request)
                            assertEquals(paused.bytesDownloaded, stillPaused.bytesDownloaded)
                            assertEquals(pausedSpans, headSpans())
                            assertTrue(cache.isCached(headUri.toString(), 0, pausedPrefix))
                            assertEquals(initialRequests, requests.toList())
                            activity.scenario.onActivity { assertEquals(globallyPaused, manager.downloadsPaused) }
                        }
                        if (includeWaiting && (resumesHead || removesHead)) {
                            compose.waitUntil(20_000) {
                                index(waiting)?.state == Download.STATE_COMPLETED && entries().any { it.id == waiting.id && it.complete }
                            }
                            val downloaded = checkNotNull(index(waiting))
                            assertEquals(Uri.fromFile(media), downloaded.request.uri)
                            assertTrue(cache.isCached(downloaded.request.uri.toString(), 0, 4096))
                            assertTrue(waiting.registeredAtFetch.get())
                            assertArrayEquals(waiting.first, cacheDanmakuRequests().single())
                            assertEquals(waiting.cid.toString(), waiting.urls.single().queryParameter("cid"))
                        }
                        assertTrue("C started out of order during $action", !earlyHandoff.get())
                        assertTrue("A started unexpectedly during $action", !unexpectedHeadStart.get())
                        if (resumesHead) assertResumeRequests() else assertEquals(initialRequests, requests.toList())
                        if (legacy) {
                            assertArrayEquals(checkNotNull(legacyEntry), File(active.directory, "entry.json").readBytes())
                            assertArrayEquals(byteArrayOf(1), File(active.directory, "danmaku.pb").readBytes())
                        }
                        assertEquals(4_000L, OfflinePlaybackProgress.read(context, head.cid))
                    } finally { observation.cancelAndJoin() }
                }
            } catch (failure: Throwable) {
                testFailure = failure
                throw failure
            } finally {
                var cleanupFailure = testFailure
                fun cleanup(action: () -> Unit) {
                    try { action() } catch (failure: Throwable) {
                        cleanupFailure?.addSuppressed(failure) ?: run { cleanupFailure = failure }
                    }
                }
                if (readOnly) cleanup { Os.chmod(waiting.directory.path, 448) } // 0700
                if (includeWaiting) cleanup { waiting.remove() }
                resumeHead.countDown()
                // Avoid completing B during cleanup while an assertion failure has left A paused.
                cleanup { head.remove() }
                finishActive.countDown()
                cleanup { active.remove(keepSidecar = legacy) }
                if (legacy) cleanup { check(!active.directory.exists() || active.directory.deleteRecursively()) }
                if (globallyPaused) cleanup { activity.scenario.onActivity { manager.resumeDownloads() } }
                cleanup { OfflinePlaybackProgress.delete(context, active.cid) }
                cleanup { OfflinePlaybackProgress.delete(context, head.cid) }
                cleanup { check(media.delete()) }
                if (testFailure == null) cleanupFailure?.let { throw it }
            }
        }
    }

    @Test fun tappingWaitingEpisodePreemptsBothActivePartsAndResumesQueueHeadAfterCompletion() =
        exerciseManualQueuePreemption(returnToHead = false)

    @Test fun tappingPausedHeadCancelsBlockedEpisodeWithoutLettingItsLateResponseReclaimQueue() =
        exerciseManualQueuePreemption(returnToHead = true)

    @Test fun tappingPausedHeadAfterSelectedEpisodeEntersMedia3ResumesItAfterEarlierWaiter() =
        exerciseManualQueuePreemption(returnToHead = true, selectedHasMedia = true)

    private fun exerciseManualQueuePreemption(returnToHead: Boolean, selectedHasMedia: Boolean = false) {
        MockWebServer().use { server ->
            server.start(InetAddress.getByName("127.0.0.1"), 0)
            val headUris = List(2) { part ->
                Uri.parse(server.url("/a$part.wav").newBuilder().host("127.0.0.1").build().toString())
            }
            val head = CacheFixture(nextCid++, 40, progressive = headUris)
            val files = File(context.cacheDir, "offline-preemption-${head.cid}")
            val headFile = File(files, "a.wav")
            val earlierFile = File(files, "b.wav")
            val selectedFile = File(files, "c.wav")
            val earlier = CacheFixture(nextCid++, 20, progressive = listOf(Uri.fromFile(earlierFile)),
                playingMedia = Uri.fromFile(earlierFile))
            val selectedUri = if (selectedHasMedia) loopbackDownloadUri(server, "/c.wav") else Uri.fromFile(selectedFile)
            val selected = CacheFixture(nextCid++, if (selectedHasMedia) 345 else 20, progressive = listOf(selectedUri),
                bvid = "BV1Q541167Qg", playingMedia = Uri.fromFile(selectedFile))
            val headIds = headUris.indices.map { "${head.id}-part$it" }
            val cache = OfflineDownloads.cache(context)
            val stopInitialBody = CountDownLatch(1)
            val stopSelectedBody = CountDownLatch(1)
            val releaseSelected = CountDownLatch(1)
            val releaseResume = CountDownLatch(1)
            val firstSelectedResponseClosed = CountDownLatch(1)
            val events = CopyOnWriteArrayList<String>()
            val selectedCompleteAtResume = AtomicBoolean()
            val headCompleteAtEarlierStart = AtomicBoolean()
            val earlierCompleteAtSelectedRestart = AtomicBoolean()

            fun index(id: String) = manager.downloadIndex.getDownload(id)
            fun done(id: String) = index(id)?.state == Download.STATE_COMPLETED
            fun rows(fixture: CacheFixture) = OfflineDownloads.entries.value.filter { it.groupId == fixture.id }
            fun status(fixture: CacheFixture) = rows(fixture).singleOrNull()?.preparationStatus
            fun assertPending(fixture: CacheFixture, expected: PreparationStatus) {
                assertEquals(expected, status(fixture))
                fixture.assertNoMedia()
                assertTrue(fixture.requests.isEmpty())
            }
            fun assertEvents(vararg expected: String) = assertEquals(expected.toList(), events.toList())
            fun awaitEvent(expected: String) = compose.waitUntil(20_000) { expected in events }
            fun assertComplete(id: String, uri: Uri, bytes: ByteArray) {
                val download = checkNotNull(index(id))
                assertEquals(Download.STATE_COMPLETED, download.state)
                assertEquals(Download.STOP_REASON_NONE, download.stopReason)
                assertEquals(uri, download.request.uri)
                assertEquals(bytes.size.toLong(), download.bytesDownloaded)
                val cacheOnly = CacheDataSource.Factory().setCache(cache)
                    .setUpstreamDataSourceFactory(null).setCacheWriteDataSinkFactory(null).createDataSource()
                val spec = DataSpec.Builder().setUri(uri).setLength(bytes.size.toLong()).build()
                DataSourceInputStream(cacheOnly, spec).use { assertArrayEquals(bytes, it.readBytes()) }
            }

            var testFailure: Throwable? = null
            try {
                check(files.mkdirs())
                listOf(headFile, earlierFile).forEach { writeSilentWav(it) }
                writeSilentWav(selectedFile, selected.seconds)
                val headBytes = headFile.readBytes()
                val selectedBytes = selectedFile.readBytes()
                val initialBytes = 128 * 1024
                // Send more than one Media3 cache fragment so C has committed bytes while still active.
                val selectedInitialBytes = 5 * 1024 * 1024 + initialBytes
                server.dispatcher = object : Dispatcher() {
                    override fun dispatch(request: RecordedRequest): MockResponse {
                        val path = request.url.encodedPath
                        val range = request.headers["Range"]
                        if (path == "/a0.wav" && range != null) selectedCompleteAtResume.set(done(selected.id))
                        if (path == "/c.wav" && range != null) earlierCompleteAtSelectedRestart.set(done(earlier.id))
                        events.add("${request.method} $path $range")
                        val reply = MockResponse.Builder().addHeader("Content-Type", "audio/wav")
                        if (path == "/a1.wav" && range == null) return reply.body(Buffer().write(headBytes)).build()
                        val bytes = when (path) {
                            "/a0.wav" -> headBytes
                            "/c.wav" -> selectedBytes
                            else -> return reply.code(404).build()
                        }
                        if (range == null) {
                            val body = if (path == "/c.wav") heldWavBody(bytes, selectedInitialBytes, stopSelectedBody)
                            else heldWavBody(bytes, initialBytes, stopInitialBody)
                            return reply.body(body).build()
                        }
                        val start = range.substringAfter("bytes=", "").substringBefore('-').toIntOrNull()
                        if (start == null || start !in 1 until bytes.size) return reply.code(416).build()
                        if (path == "/a0.wav" && !releaseResume.await(25, TimeUnit.SECONDS)) return reply.code(503).build()
                        return reply.code(206).addHeader("Content-Range", "bytes $start-${bytes.lastIndex}/${bytes.size}")
                            .body(Buffer().write(bytes, start, bytes.size - start)).build()
                    }
                }
                // Both C's manual start and the later handoff to B use this same download screen client.
                val downloadClient = OkHttpClient.Builder().addInterceptor { chain ->
                    val request = chain.request()
                    val response = Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(200).message("fixture")
                    if (request.url.encodedPath == "/bilibili.community.service.dm.v1.DM/DmSegMobile") {
                        val body = Buffer().also { checkNotNull(request.body).writeTo(it) }
                        val bytes = grpcPayload(body.readByteArray())
                        val episode = when {
                            bytes.contentEquals(earlier.first) -> earlier
                            bytes.contentEquals(selected.first) -> selected
                            else -> error("Unexpected download danmaku request ${bytes.toList()}")
                        }
                        val event = if (episode === selected) "C danmaku" else "B danmaku"
                        if (episode === earlier) headCompleteAtEarlierStart.set(headIds.all(::done))
                        val firstSelected = episode === selected && event !in events
                        if (episode === selected && !firstSelected) earlierCompleteAtSelectedRestart.set(done(earlier.id))
                        events.add(event)
                        if (firstSelected) check(releaseSelected.await(90, TimeUnit.SECONDS)) { "C danmaku was not released" }
                        val frame = grpcFrame(grpcProto(1 to grpcProto(1 to 1, 7 to "fixture")))
                        val reply = if (firstSelected) object : ResponseBody() {
                            private val data = object : ForwardingSource(Buffer().write(frame)) {
                                override fun close() {
                                    super.close()
                                    firstSelectedResponseClosed.countDown()
                                }
                            }.buffer()
                            override fun contentType(): MediaType? = null
                            override fun contentLength() = frame.size.toLong()
                            override fun source() = data
                        } else frame.toResponseBody()
                        return@addInterceptor response.header("grpc-status", "0").body(reply).build()
                    }
                    val path = request.url.encodedPath
                    val episode = listOf(earlier, selected).singleOrNull { request.url.queryParameter("cid") == it.cid.toString() }
                    val data = when (path) {
                        BiliEndpoints.ugcUrl -> {
                            val target = checkNotNull(episode)
                            check(target.bvid == request.url.queryParameter("bvid")) { "Unexpected BV for ${target.cid}" }
                            events.add(if (target === selected) "C URL" else "B URL")
                            val duration = target.seconds * 1_000
                            """{"timelength":$duration,"durl":[{"length":$duration,"url":"${target.progressive.single()}"}]}"""
                        }
                        "/x/web-interface/nav" -> wbiNavigation
                        BiliEndpoints.playInfo -> return@addInterceptor response
                            .body("""{"code":-1,"message":"可选字幕不可用"}""".toResponseBody()).build()
                        else -> "{}"
                    }
                    response.body("""{"code":0,"data":$data}""".toResponseBody()).build()
                }.build()
                val repository = BiliRepository(BiliApiClient(client = downloadClient))
                activity.scenario.onActivity {
                    headUris.forEachIndexed { part, uri ->
                        val metadata = """{"group":"${head.id}","bvid":"${head.bvid}","cid":${head.cid},"title":"${head.title}","durationMs":40000,"parts":2,"part":$part,"progressiveDurationsMs":[20000,20000]}"""
                        val request = DownloadRequest.Builder(headIds[part], uri).setMimeType(MimeTypes.AUDIO_WAV)
                            .setData(metadata.encodeToByteArray()).build()
                        manager.addDownload(request, Download.STOP_REASON_NONE)
                    }
                }
                val initialRequest = "GET /a0.wav null"
                compose.waitUntil(20_000) {
                    var receiving = false
                    activity.scenario.onActivity {
                        val first = manager.currentDownloads.singleOrNull { it.request.id == headIds[0] }
                        receiving = first != null && first.state == Download.STATE_DOWNLOADING &&
                            first.bytesDownloaded >= initialBytes
                    }
                    receiving && index(headIds[1])?.state == Download.STATE_QUEUED && headIds.size == rows(head).size
                }
                val originalParts = headIds.map { checkNotNull(index(it)) }
                earlier.select()
                selected.select()
                assertPending(earlier, PreparationStatus.WAITING)
                assertPending(selected, PreparationStatus.WAITING)
                assertEvents(initialRequest)
                selected.showDownloads(repository, fresh = true)
                awaitText("正在缓存 (3)")
                tap(head.title)
                awaitText("正在缓存")
                if (selectedHasMedia) assertQueueOrder(head.title, earlier.title, selected.title)
                awaitText(selected.title)
                tap(selected.title)
                awaitEvent("C danmaku")
                compose.waitUntil(20_000) { headIds.all { index(it)?.state == Download.STATE_STOPPED } }
                val stopped = headIds.map { checkNotNull(index(it)) }
                val stoppedBytes = stopped.first().bytesDownloaded
                assertTrue(stoppedBytes in 1L until headBytes.size.toLong())
                compose.waitUntil(20_000) { cache.isCached(headUris[0].toString(), 0, stoppedBytes) }
                stopInitialBody.countDown()
                val prefix = cache.getCachedLength(headUris[0].toString(), 0, headBytes.size.toLong())
                assertTrue("A's first part must have a nonzero partial cache: $prefix", prefix in 1L until headBytes.size.toLong())
                assertEquals(0L, stopped[1].bytesDownloaded)
                assertTrue(cache.getCachedSpans(headUris[1].toString()).isEmpty())
                assertTrue(stopped.all { it.stopReason == 1 })
                activity.scenario.onActivity { assertTrue(!manager.downloadsPaused) }
                assertPending(earlier, PreparationStatus.WAITING)
                assertPending(selected, PreparationStatus.DANMAKU)
                assertEquals(1L, firstSelectedResponseClosed.count)
                assertEvents(initialRequest, "C danmaku")

                val selectedInitialRequest = "GET /c.wav null"
                var stoppedSelected: Download? = null
                var selectedPrefix = 0L
                if (selectedHasMedia) {
                    releaseSelected.countDown()
                    awaitReceiving(selected.id, selectedInitialBytes.toLong())
                    compose.waitUntil(20_000) {
                        rows(selected).singleOrNull()?.state == Download.STATE_DOWNLOADING &&
                            cache.isCached(selectedUri.toString(), 0, 1)
                    }
                    assertQueueOrder(head.title, earlier.title, selected.title)
                    assertEvents(initialRequest, "C danmaku", "C URL", selectedInitialRequest)
                    tap(head.title)
                    compose.waitUntil(20_000) {
                        val paused = index(selected.id)
                        paused?.state == Download.STATE_STOPPED && paused.bytesDownloaded >= selectedInitialBytes &&
                            cache.isCached(selectedUri.toString(), 0, paused.bytesDownloaded)
                    }
                    stoppedSelected = checkNotNull(index(selected.id))
                    assertEquals(1, stoppedSelected.stopReason)
                    assertEquals(selectedUri, stoppedSelected.request.uri)
                    selectedPrefix = cache.getCachedLength(selectedUri.toString(), 0, selectedBytes.size.toLong())
                    // Consecutive cache spans can split at fragment boundaries.
                    while (selectedPrefix in 1L until selectedBytes.size.toLong()) {
                        val length = cache.getCachedLength(selectedUri.toString(), selectedPrefix, selectedBytes.size - selectedPrefix)
                        if (length <= 0) break
                        selectedPrefix += length
                    }
                    assertTrue(selectedPrefix in selectedInitialBytes.toLong() until selectedBytes.size.toLong())
                    stopSelectedBody.countDown()
                } else if (returnToHead) {
                    awaitText("暂停中")
                    tap(head.title)
                    compose.waitUntil(20_000) { status(selected) == PreparationStatus.PAUSED }
                    assertPending(selected, PreparationStatus.PAUSED)
                } else {
                    releaseSelected.countDown()
                    compose.waitUntil(20_000) { done(selected.id) }
                    assertComplete(selected.id, selected.progressive.single(), selectedFile.readBytes())
                    assertTrue(File(selected.directory, "danmaku.pb").isFile)
                }
                val beforeResume = listOf(initialRequest, "C danmaku") + when {
                    selectedHasMedia -> listOf("C URL", selectedInitialRequest)
                    returnToHead -> emptyList()
                    else -> listOf("C URL")
                }
                compose.waitUntil(20_000) { events.size > beforeResume.size }
                val suffixRequest = events[beforeResume.size]
                // Media3 may bound the Range using the resource length already recorded in its cache.
                assertTrue("Expected one Range from A's cached prefix $prefix, got $suffixRequest",
                    suffixRequest == "GET /a0.wav bytes=$prefix-" || suffixRequest == "GET /a0.wav bytes=$prefix-${headBytes.lastIndex}")
                assertEquals(!returnToHead, selectedCompleteAtResume.get())
                assertEquals(Download.STATE_DOWNLOADING, index(headIds[0])?.state)
                assertEquals(Download.STATE_QUEUED, index(headIds[1])?.state)
                assertTrue(headIds.all { index(it)?.stopReason == Download.STOP_REASON_NONE })
                assertTrue(cache.isCached(headUris[0].toString(), 0, prefix))
                if (returnToHead) releaseSelected.countDown()
                compose.waitUntil(20_000) { firstSelectedResponseClosed.count == 0L }
                assertEquals(beforeResume + suffixRequest, events.toList())
                assertPending(earlier, PreparationStatus.WAITING)
                if (selectedHasMedia) {
                    assertEquals(Download.STATE_STOPPED, index(selected.id)?.state)
                    assertTrue(cache.isCached(selectedUri.toString(), 0, selectedPrefix))
                    assertEquals(Download.STATE_DOWNLOADING, index(headIds[0])?.state)
                } else if (returnToHead) {
                    assertPending(selected, PreparationStatus.PAUSED)
                    assertTrue(cache.getCachedSpans(selected.progressive.single().toString()).isEmpty())
                    assertEquals(Download.STATE_DOWNLOADING, index(headIds[0])?.state)
                }

                releaseResume.countDown()
                compose.waitUntil(20_000) { headIds.all(::done) && done(earlier.id) && done(selected.id) }
                headIds.forEachIndexed { part, id ->
                    assertComplete(id, headUris[part], headBytes)
                    val completed = checkNotNull(index(id))
                    assertEquals(originalParts[part].request, completed.request)
                    assertEquals(originalParts[part].startTimeMs, completed.startTimeMs)
                }
                assertComplete(earlier.id, earlier.progressive.single(), earlierFile.readBytes())
                assertComplete(selected.id, selected.progressive.single(), selectedFile.readBytes())
                assertTrue("B must start after both of A's parts complete", headCompleteAtEarlierStart.get())
                if (returnToHead) assertTrue("C must restart after B completes", earlierCompleteAtSelectedRestart.get())
                val resumedQueue = beforeResume + listOf(suffixRequest, "GET /a1.wav null", "B danmaku", "B URL")
                if (selectedHasMedia) {
                    val before = checkNotNull(stoppedSelected)
                    val after = checkNotNull(index(selected.id))
                    assertEquals(before.request, after.request)
                    assertEquals(before.startTimeMs, after.startTimeMs)
                    val sequence = events.toList()
                    assertEquals(resumedQueue, sequence.dropLast(1))
                    val cRange = sequence.last()
                    assertTrue("Expected one Range from C's cached prefix $selectedPrefix, got $cRange",
                        cRange == "GET /c.wav bytes=$selectedPrefix-" ||
                            cRange == "GET /c.wav bytes=$selectedPrefix-${selectedBytes.lastIndex}")
                } else {
                    val expected = resumedQueue + (if (returnToHead) listOf("C danmaku", "C URL") else emptyList())
                    assertEquals(expected, events.toList())
                }
                assertTrue(listOf(earlier, selected).all { it.requests.isEmpty() && it.urls.isEmpty() })
            } catch (failure: Throwable) {
                testFailure = failure
                throw failure
            } finally {
                var cleanupFailure = testFailure
                fun cleanup(action: () -> Unit) {
                    try { action() } catch (failure: Throwable) {
                        cleanupFailure?.addSuppressed(failure) ?: run { cleanupFailure = failure }
                    }
                }
                stopInitialBody.countDown()
                stopSelectedBody.countDown()
                releaseSelected.countDown()
                cleanup { selected.remove() }
                cleanup { earlier.remove() }
                releaseResume.countDown()
                cleanup { head.remove() }
                cleanup { check(!files.exists() || files.deleteRecursively()) }
                if (testFailure == null) cleanupFailure?.let { throw it }
            }
        }
    }

    private fun assertQueueOrder(vararg titles: String) {
        val cards = titles.map { title -> compose.onNodeWithText(title).assertIsDisplayed().fetchSemanticsNode().boundsInRoot }
        assertEquals(titles.indices.toList(), cards.indices.sortedWith(compareBy({ cards[it].top }, { cards[it].left })))
    }

    private fun loopbackDownloadUri(server: MockWebServer, path: String): Uri {
        val uri = server.url(path).newBuilder().host("127.0.0.1").build().toString()
        // The fixture serves cleartext on loopback. URL accepts HTTP case-insensitively.
        return Uri.parse("HTTP://" + uri.removePrefix("http://"))
    }

    private fun heldWavBody(bytes: ByteArray, initial: Int, release: CountDownLatch, finish: Boolean = false) =
        object : MockResponseBody {
            override val contentLength = bytes.size.toLong()

            override fun writeTo(sink: BufferedSink) {
                var sent = initial
                sink.write(bytes, 0, sent).flush()
                // Keep the active connection inside Media3's read timeout between assertions.
                while (sent + 1024 < bytes.size && !release.await(4, TimeUnit.SECONDS)) {
                    sink.write(bytes, sent, 1024).flush()
                    sent += 1024
                }
                if (finish && release.count == 0L) sink.write(bytes, sent, bytes.size - sent).flush()
            }
        }

    private fun awaitReceiving(id: String, minimumBytes: Long) {
        compose.waitUntil(20_000) {
            var receiving = false
            activity.scenario.onActivity {
                val current = manager.currentDownloads.singleOrNull { it.request.id == id }
                receiving = current != null && current.state == Download.STATE_DOWNLOADING &&
                    current.bytesDownloaded >= minimumBytes
            }
            receiving
        }
    }

    @Test fun failedQueueHeadRetriesBeforeWaiterWhenActiveEpisodeCompletes() =
        exerciseFailedQueueHead(removeActive = false, includeWaiting = true)

    @Test fun failedQueueHeadRetriesBeforeWaiterWhenActiveEpisodeIsRemoved() =
        exerciseFailedQueueHead(removeActive = true, includeWaiting = true)

    @Test fun failedQueueHeadRetriesWhenOnlyOtherEpisodeCompletes() =
        exerciseFailedQueueHead(removeActive = false, includeWaiting = false)

    @Test fun failedQueueHeadRetriesWhenOnlyOtherEpisodeIsRemoved() =
        exerciseFailedQueueHead(removeActive = true, includeWaiting = false)

    @Test fun failedDanmakuQueueHeadRefetchesDanmakuBeforeUrlAndWaiterWhenActiveEpisodeCompletes() =
        exerciseFailedQueueHead(removeActive = false, includeWaiting = true, firstFailure = PreparationStatus.FAILED_DANMAKU)

    @Test fun repeatedQueueHeadUrlFailureKeepsSelectionAndWaiterUntilManualRetrySucceeds() =
        exerciseFailedQueueHead(removeActive = false, includeWaiting = true, failRetry = true)

    private fun exerciseFailedQueueHead(
        removeActive: Boolean, includeWaiting: Boolean,
        firstFailure: PreparationStatus = PreparationStatus.FAILED_URL, failRetry: Boolean = false,
    ) {
        MockWebServer().use { server ->
            server.start(InetAddress.getByName("127.0.0.1"), 0)
            val files = File(context.cacheDir, "offline-failed-head-$nextCid")
            val headFile = File(files, "a.wav")
            val activeFile = File(files, "b.wav")
            val waitingFile = File(files, "c.wav")
            val activeUri = loopbackDownloadUri(server, "/b.wav")
            val finishActive = CountDownLatch(1)
            val finishHeadUrl = CountDownLatch(1)
            val events = CopyOnWriteArrayList<String>()
            val headUrls = CopyOnWriteArrayList<HttpUrl>()
            val retryDanmaku = firstFailure == PreparationStatus.FAILED_DANMAKU
            val handoffUrlAttempt = if (retryDanmaku) 1 else 2
            val danmakuBytes = grpcProto(1 to grpcProto(1 to 1, 7 to "fixture"))
            val cache = OfflineDownloads.cache(context)
            val targets = mutableMapOf<String, CacheFixture>()
            val activeEndedAtHeadRetry = AtomicBoolean()
            val headCompletedAtWaitingStart = AtomicBoolean()

            fun index(fixture: CacheFixture) = manager.downloadIndex.getDownload(fixture.id)
            fun row(fixture: CacheFixture) = OfflineDownloads.entries.value.singleOrNull { it.id == fixture.id }
            fun assertEvents(expected: List<String>) = assertEquals(expected, events.toList())
            fun recordHeadRetry() {
                val activeState = index(targets.getValue("B"))?.state
                activeEndedAtHeadRetry.set(if (removeActive) activeState == null else activeState == Download.STATE_COMPLETED)
            }
            fun assertCompleted(fixture: CacheFixture, media: File) {
                val entry = checkNotNull(index(fixture))
                assertEquals(Download.STATE_COMPLETED, entry.state)
                assertEquals(Download.STOP_REASON_NONE, entry.stopReason)
                assertEquals(fixture.progressive.single(), entry.request.uri)
                assertEquals(media.length(), entry.bytesDownloaded)
                assertTrue(cache.isCached(entry.request.uri.toString(), 0, media.length()))
                val cacheOnly = CacheDataSource.Factory().setCache(cache)
                    .setUpstreamDataSourceFactory(null).setCacheWriteDataSinkFactory(null).createDataSource()
                val spec = DataSpec.Builder().setUri(entry.request.uri).setLength(media.length()).build()
                DataSourceInputStream(cacheOnly, spec).use { assertArrayEquals(media.readBytes(), it.readBytes()) }
            }

            val dispatch = Interceptor { chain ->
                val request = chain.request()
                val path = request.url.encodedPath
                val response = Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(200).message("fixture")
                when (path) {
                    "/bilibili.community.service.dm.v1.DM/DmSegMobile" -> {
                        val body = Buffer().also { checkNotNull(request.body).writeTo(it) }
                        val payload = grpcPayload(body.readByteArray())
                        val episode = targets.entries.singleOrNull { payload.contentEquals(it.value.first) }?.key
                            ?: return@Interceptor chain.proceed(request)
                        if (episode == "C") {
                            headCompletedAtWaitingStart.set(index(targets.getValue("A"))?.state == Download.STATE_COMPLETED)
                        }
                        val failDanmaku = episode == "A" && retryDanmaku && "A danmaku" !in events
                        if (episode == "A" && retryDanmaku && !failDanmaku) recordHeadRetry()
                        events.add("$episode danmaku")
                        response.header("grpc-status", if (failDanmaku) "14" else "0")
                            .body(grpcFrame(danmakuBytes).toResponseBody()).build()
                    }
                    BiliEndpoints.ugcUrl -> {
                        val match = targets.entries.singleOrNull { request.url.queryParameter("cid") == it.value.cid.toString() }
                            ?: return@Interceptor chain.proceed(request)
                        val (episode, target) = match
                        check(target.bvid == request.url.queryParameter("bvid")) { "Unexpected BV for ${target.cid}" }
                        if (episode == "A") headUrls.add(request.url)
                        val headAttempt = if (episode == "A") headUrls.size else 0
                        if (!retryDanmaku && headAttempt == 2) recordHeadRetry()
                        events.add("$episode URL")
                        if (headAttempt == handoffUrlAttempt) {
                            check(finishHeadUrl.await(90, TimeUnit.SECONDS)) { "A URL was not released" }
                        }
                        if ((!retryDanmaku && headAttempt == 1) || (failRetry && headAttempt == 2)) {
                            response.body("""{"code":-404,"message":"fixture URL failure"}""".toResponseBody()).build()
                        } else {
                            val url = target.progressive.single()
                            response.body("""{"code":0,"data":{"timelength":20000,"durl":[{"length":20000,"url":"$url"}]}}"""
                                .toResponseBody()).build()
                        }
                    }
                    else -> chain.proceed(request)
                }
            }
            val head = CacheFixture(nextCid++, 20, progressive = listOf(Uri.fromFile(headFile)),
                playingMedia = Uri.fromFile(headFile), dispatchTarget = dispatch)
            val active = CacheFixture(nextCid++, 20, progressive = listOf(activeUri),
                bvid = "BV1Q541167Qg", playingMedia = Uri.fromFile(activeFile), dispatchTarget = dispatch)
            val waiting = CacheFixture(nextCid++, 20, progressive = listOf(Uri.fromFile(waitingFile)),
                bvid = "BV1xx411c7mD", playingMedia = Uri.fromFile(waitingFile), dispatchTarget = dispatch)
            targets.putAll(mapOf("A" to head, "B" to active, "C" to waiting))
            val initial = if (retryDanmaku) listOf("A danmaku") else listOf("A danmaku", "A URL")
            val activeTransfer = initial + listOf("B danmaku", "B URL", "GET /b.wav null")
            val retriedHead = activeTransfer + if (retryDanmaku) listOf("A danmaku", "A URL") else listOf("A URL")
            val savedDanmaku = File(head.directory, "danmaku.pb")
            fun selection() = Json.parseToJsonElement(File(head.directory, "entry.json").readText())
                .jsonObject.getValue("preparation").jsonObject
            val initialBytes = 128 * 1024

            var testFailure: Throwable? = null
            try {
                check(files.mkdirs())
                listOf(headFile, activeFile, waitingFile).forEach { writeSilentWav(it) }
                val activeBytes = activeFile.readBytes()
                server.dispatcher = object : Dispatcher() {
                    override fun dispatch(request: RecordedRequest): MockResponse {
                        val path = request.url.encodedPath
                        val range = request.headers["Range"]
                        events.add("${request.method} $path $range")
                        if (request.method != "GET" || path != "/b.wav" || range != null) {
                            return MockResponse.Builder().code(416).build()
                        }
                        return MockResponse.Builder().addHeader("Content-Type", "audio/wav")
                            .body(heldWavBody(activeBytes, initialBytes, finishActive, finish = true)).build()
                    }
                }
                head.select()
                compose.waitUntil(20_000) { row(head)?.preparationStatus == firstFailure }
                val originalSelection = selection()
                assertEquals(head.cid, originalSelection.getValue("cid").jsonPrimitive.long)
                assertEquals(head.bvid, originalSelection.getValue("bvid").jsonPrimitive.content)
                if (retryDanmaku) head.assertNoMedia() else assertArrayEquals(danmakuBytes, savedDanmaku.readBytes())
                assertNull(index(head))
                assertTrue(cache.getCachedSpans(head.progressive.single().toString()).isEmpty())
                assertEvents(initial)

                active.select()
                awaitReceiving(active.id, initialBytes.toLong())
                compose.waitUntil(20_000) { row(active)?.state == Download.STATE_DOWNLOADING }
                if (includeWaiting) waiting.select()
                val screen = if (includeWaiting) waiting else active
                screen.showDownloads(fresh = true)
                awaitText("正在缓存 (${if (includeWaiting) 3 else 2})")
                tap(active.title)
                awaitText("正在缓存")
                awaitText(firstFailure.label)
                assertEquals(firstFailure, row(head)?.preparationStatus)
                assertEquals(Download.STATE_DOWNLOADING, index(active)?.state)
                assertNull(index(head))
                if (includeWaiting) {
                    assertEquals(PreparationStatus.WAITING, row(waiting)?.preparationStatus)
                    waiting.assertNoMedia()
                }
                assertEvents(activeTransfer)

                if (removeActive) removeSingle(active.title) else finishActive.countDown()
                compose.waitUntil(20_000) { events.size >= retriedHead.size || "C danmaku" in events }
                assertEvents(retriedHead)
                assertTrue("B must end before A retries", activeEndedAtHeadRetry.get())
                assertEquals(PreparationStatus.URL, row(head)?.preparationStatus)
                assertNull(index(head))
                assertEquals(originalSelection, selection())
                assertArrayEquals(danmakuBytes, savedDanmaku.readBytes())
                if (removeActive) {
                    compose.waitUntil(20_000) {
                        index(active) == null && row(active) == null && !active.directory.exists() &&
                            cache.getCachedSpans(activeUri.toString()).isEmpty()
                    }
                    finishActive.countDown()
                } else assertCompleted(active, activeFile)
                if (includeWaiting) {
                    assertEquals(PreparationStatus.WAITING, row(waiting)?.preparationStatus)
                    waiting.assertNoMedia()
                }

                if (failRetry) awaitText(PreparationStatus.URL.label)
                finishHeadUrl.countDown()
                if (failRetry) {
                    compose.waitUntil(20_000) {
                        row(head)?.preparationStatus == PreparationStatus.FAILED_URL || events.size > retriedHead.size
                    }
                    assertEvents(retriedHead)
                    awaitText(PreparationStatus.FAILED_URL.label)
                    OfflineDownloads.refresh(context)
                    assertEquals(PreparationStatus.FAILED_URL, row(head)?.preparationStatus)
                    assertNull(index(head))
                    assertTrue(cache.getCachedSpans(head.progressive.single().toString()).isEmpty())
                    assertEquals(originalSelection, selection())
                    assertArrayEquals(danmakuBytes, savedDanmaku.readBytes())
                    assertEquals(PreparationStatus.WAITING, row(waiting)?.preparationStatus)
                    waiting.assertNoMedia()
                    // Reopen only after the failed handoff. A third request from the old client cannot pass as a tap.
                    val client = screen.client.newBuilder()
                    client.interceptors().add(0, Interceptor { chain ->
                        val url = chain.request().url
                        if (url.encodedPath == BiliEndpoints.ugcUrl && url.queryParameter("cid") == head.cid.toString()) {
                            events.add("manual retry")
                        }
                        chain.proceed(chain.request())
                    })
                    screen.showDownloads(BiliRepository(BiliApiClient(client = client.build())), fresh = true)
                    try {
                        awaitText("正在缓存 (2)")
                    } catch (failure: ComposeTimeoutException) {
                        val titles = listOf("离线缓存", "正在缓存", "正在缓存 (1)", "正在缓存 (2)", "正在缓存 (3)")
                        val counts = titles.associateWith { compose.onAllNodesWithText(it).fetchSemanticsNodes().size }
                        throw AssertionError("Reopened download screen: $counts, events=$events", failure)
                    }
                    compose.onNodeWithText("离线缓存").assertIsDisplayed()
                    tap(head.title)
                    awaitText("正在缓存")
                    awaitText(PreparationStatus.FAILED_URL.label)
                    assertEvents(retriedHead)
                    tap(head.title)
                }
                compose.waitUntil(20_000) {
                    index(head)?.state == Download.STATE_COMPLETED &&
                        (!includeWaiting || index(waiting)?.state == Download.STATE_COMPLETED)
                }
                assertCompleted(head, headFile)
                assertArrayEquals(danmakuBytes, savedDanmaku.readBytes())
                if (includeWaiting) {
                    assertCompleted(waiting, waitingFile)
                    assertTrue("C must start after A completes", headCompletedAtWaitingStart.get())
                } else {
                    assertNull(index(waiting))
                    assertNull(row(waiting))
                }
                val successfulHead = if (failRetry) retriedHead + listOf("manual retry", "A URL") else retriedHead
                assertEvents(successfulHead + if (includeWaiting) listOf("C danmaku", "C URL") else emptyList())
                val quality = originalSelection.getValue("quality").jsonPrimitive.content
                assertEquals(List(successfulHead.count { it == "A URL" }) { quality }, headUrls.map { it.queryParameter("qn") })
                assertTrue(targets.values.all { it.requests.isEmpty() && it.urls.isEmpty() })
            } catch (failure: Throwable) {
                testFailure = failure
                throw failure
            } finally {
                var cleanupFailure = testFailure
                fun cleanup(action: () -> Unit) {
                    try { action() } catch (failure: Throwable) {
                        cleanupFailure?.addSuppressed(failure) ?: run { cleanupFailure = failure }
                    }
                }
                if (includeWaiting) cleanup { waiting.remove() }
                finishHeadUrl.countDown()
                cleanup { head.remove() }
                finishActive.countDown()
                cleanup { active.remove() }
                cleanup { check(!files.exists() || files.deleteRecursively()) }
                if (testFailure == null) cleanupFailure?.let { throw it }
            }
        }
    }

    @Test fun failedCourseSegmentCanRetryFromQueueWithOriginalSelection() {
        val phase = InstrumentationRegistry.getArguments().getString("cachePhase")
        val fixture = CacheFixture(8_001_000_202L, 361, course = true, failSecond = AtomicBoolean(true))
        with(fixture) {
            val process = File(context.cacheDir, "offline-test-process")
            try {
                if (phase != "read") {
                    select()
                    openQueue()
                    awaitText("获取弹幕失败")
                    assertNoMedia()
                    assertTrue(registeredAtFetch.get())
                    assertEquals(listOf(first.toList(), second.toList()), requests.map(ByteArray::toList))
                    if (phase == "write") {
                        process.writeText(android.os.Process.myPid().toString())
                        return@with
                    }
                    pressBack()
                    awaitText("离线缓存")
                    tap(title)
                    awaitText("正在缓存")
                    requests.clear()
                } else {
                    assertTrue(process.readText() != android.os.Process.myPid().toString())
                    openQueue()
                    awaitText("等待中")
                    assertNoMedia()
                    assertTrue(requests.isEmpty())
                }
                failSecond.set(false)
                tap(title)
                assertHandoff()
                assertEquals(listOf(first.toList(), second.toList()), requests.map(ByteArray::toList))
            } finally {
                if (phase != "write") {
                    process.delete()
                    remove()
                }
            }
        }
        reportRestartPhase("cache", phase)
    }

    @Test fun failedPartCannotBeRetriedUntilThePreparationAddReplacesIt() = partialFailureHandoff(delete = false)

    @Test fun deletingAfterPartialFailureReplacementDoesNotRestoreTheOldPart() = partialFailureHandoff(delete = true)

    @Test fun deletingBeforePartialFailureReplacementReachesTheServiceRejectsTheLateAdd() =
        partialFailureHandoff(delete = true, beforeDelivery = true)

    private fun partialFailureHandoff(delete: Boolean, beforeDelivery: Boolean = false) {
        val gate = CountDownLatch(1)
        val original = File.createTempFile("first-part", ".mp4", context.cacheDir).apply { writeBytes(ByteArray(4096) { 3 }) }
        val missing = File(context.cacheDir, "retry-$nextCid.mp4")
        val fixture = CacheFixture(nextCid++, 20, progressive = listOf(Uri.fromFile(original), Uri.fromFile(missing)),
            delayTargetUrl = gate)
        val neighbor = seed("保留的缓存").single()
        val adds = CopyOnWriteArrayList<Intent>()
        // Accept the second command, but keep it out of the service until the first part is indexed.
        val delayed = object : ContextWrapper(context) {
            override fun startForegroundService(service: Intent): ComponentName? {
                adds.add(Intent(service))
                return if (adds.size == 2) service.component else super.startForegroundService(service)
            }
        }
        var released = false
        fun release() {
            if (!released && adds.size >= 2) {
                context.startForegroundService(adds[1])
                released = true
            }
        }
        with(fixture) {
            val firstId = "$id-part0"
            val secondId = "$id-part1"
            fun index(key: String) = manager.downloadIndex.getDownload(key)
            fun rows() = OfflineDownloads.entries.value.filter { it.groupId == id }
            val cache = OfflineDownloads.cache(context)
            var failure: Throwable? = null
            try {
                select()
                compose.waitUntil(15_000) { urls.size == 1 }
                val pending = rows().single()
                val selection = pending.sidecar.getValue("preparation").jsonObject
                val metadata = JsonObject(selection + mapOf(
                    "part" to JsonPrimitive(1), "parts" to JsonPrimitive(2),
                    "progressiveDurationsMs" to JsonArray(List(2) { JsonPrimitive(10_000) }),
                ))
                val stale = DownloadRequest.Builder(secondId, Uri.fromFile(File(directory, "expired.mp4")))
                    .setMimeType(MimeTypes.VIDEO_MP4).setData(metadata.toString().encodeToByteArray()).build()
                activity.scenario.onActivity { manager.addDownload(stale) }
                compose.waitUntil(20_000) { index(secondId)?.state == Download.STATE_FAILED }
                assertNull(index(firstId))
                val old = checkNotNull(index(secondId))
                OfflineDownloads.pause(context, pending)
                gate.countDown()
                assertTrue(targetUrlReleased.await(10, TimeUnit.SECONDS))
                runBlocking { OfflineDownloads.resumePreparation(delayed, repository, danmaku, rows().single()) }
                compose.waitUntil("missing part indexed before FAILED replacement", 20_000) {
                    adds.size == 2 && index(firstId)?.state == Download.STATE_COMPLETED
                }
                OfflineDownloads.refresh(context)
                val saved = checkNotNull(index(firstId))
                assertEquals(stale, index(secondId)?.request)
                assertEquals(old.updateTimeMs, index(secondId)?.updateTimeMs)
                assertEquals(PreparationStatus.SUBMITTED, rows().single().preparationStatus)
                showDownloads(fresh = true)
                awaitText("正在缓存 (1)")
                tap(title)
                awaitText("正在缓存")
                awaitText("等待中")
                tap(title)
                awaitText("等待中")
                // Also exercise a caller that already holds the old index row.
                val previous = OfflineDownload(secondId, title, bvid, cid, old.state, old.percentDownloaded,
                    old.bytesDownloaded, old.contentLength, old.failureReason, stale.uri, stale.mimeType,
                    id, 1, 2, startTimeMs = old.startTimeMs, updateTimeMs = old.updateTimeMs)
                val rejected = runCatching { runBlocking { OfflineDownloads.retry(context, repository, previous) } }.exceptionOrNull()
                assertEquals("下载记录已变化，请重新选择", rejected?.message)
                assertEquals(2, urls.size)
                assertEquals(2, adds.size)
                if (beforeDelivery) {
                    OfflinePlaybackProgress.save(context, cid, 6_000L, OfflinePlaybackProgress.generation)
                    removeSingle(title)
                    awaitText("没有数据")
                    compose.waitUntil(20_000) { index(firstId) == null && index(secondId) == null && !directory.exists() }
                    assertTrue(rows().isEmpty())
                    val marker = DownloadRequest.Builder("$id-fence", Uri.fromFile(File(directory, "fence.mp4"))).build()
                    try {
                        release()
                        // A stopped command through the same service fences delivery without fetching media.
                        DownloadService.sendAddDownload(context, BiliDownloadService::class.java, marker, 2, false)
                        compose.waitUntil(20_000) { index(marker.id)?.state == Download.STATE_STOPPED }
                        OfflineDownloads.refresh(context)
                        assertNull(index(firstId))
                        assertNull(index(secondId))
                        assertTrue(rows().isEmpty())
                        assertTrue(!directory.exists())
                        assertTrue(cache.getCachedSpans(saved.request.uri.toString()).isEmpty())
                        assertEquals(2, urls.size)
                        assertEquals(6_000L, OfflinePlaybackProgress.read(context, cid))
                        assertEquals(4_000L, OfflinePlaybackProgress.read(context, neighbor.cid))
                        assertEquals(neighbor.updateTimeMs, index(neighbor.id)?.updateTimeMs)
                        assertTrue(cache.isCached(neighbor.uri.toString(), 0, 4096))
                    } finally {
                        activity.scenario.onActivity { manager.removeDownload(marker.id) }
                        compose.waitUntil(20_000) { index(marker.id) == null && OfflineDownloads.entries.value.none { it.id == marker.id } }
                    }
                    awaitText("没有数据")
                    compose.onNodeWithText(title).assertDoesNotExist()
                    return
                }
                release()
                compose.waitUntil("replacement failed with its new URI", 20_000) {
                    rows().any { it.id == secondId && it.failed && it.uri == Uri.fromFile(missing) }
                }
                awaitText("下载失败")
                assertEquals(2, urls.size)
                assertEquals(saved.updateTimeMs, index(firstId)?.updateTimeMs)
                assertTrue(cache.isCached(saved.request.uri.toString(), 0, 4096))
                if (delete) {
                    removeSingle(title)
                    awaitText("没有数据")
                    compose.waitUntil(20_000) { index(firstId) == null && index(secondId) == null && !directory.exists() }
                    OfflineDownloads.refresh(context)
                    assertTrue(rows().isEmpty())
                    assertEquals(2, urls.size)
                } else {
                    missing.writeBytes(ByteArray(8192) { 4 })
                    tap(title)
                    compose.waitUntil(20_000) { rows().count { it.complete } == 2 }
                    assertEquals(3, urls.size)
                    assertEquals(saved.updateTimeMs, index(firstId)?.updateTimeMs)
                    assertTrue(cache.isCached(saved.request.uri.toString(), 0, 4096))
                    assertTrue(cache.isCached(Uri.fromFile(missing).toString(), 0, 8192))
                }
                assertEquals(neighbor.updateTimeMs, index(neighbor.id)?.updateTimeMs)
                assertTrue(cache.isCached(neighbor.uri.toString(), 0, 4096))
            } catch (error: Throwable) {
                failure = error
                throw error
            } finally {
                gate.countDown()
                try {
                    release()
                    if (released) compose.waitUntil(20_000) { rows().none { it.preparationStatus == PreparationStatus.SUBMITTED } }
                    remove()
                } catch (cleanup: Throwable) {
                    failure?.addSuppressed(cleanup) ?: throw cleanup
                } finally {
                    if (beforeDelivery) OfflinePlaybackProgress.delete(context, cid)
                    original.delete()
                    missing.delete()
                }
            }
        }
    }

    @Test fun partiallyIndexedMediaCanRetryFromQueueWithoutReplacingCompletedPart() {
        val phase = InstrumentationRegistry.getArguments().getString("multipartPhase")
        val gate = CountDownLatch(if (phase == "read") 0 else 1)
        val files = File(context.cacheDir, "offline-multipart-fixture").apply { mkdirs() }
        val original = File(files, "original.mp4")
        val replacement = File(files, "absent.mp4")
        val missing = File(files, "missing-part.mp4")
        val process = File(files, "pid")
        val fixture = CacheFixture(8_001_000_203L, 20, progressive = listOf(Uri.fromFile(replacement), Uri.fromFile(missing)),
            delayTargetUrl = gate)
        with(fixture) {
            val firstId = "$id-part0"
            val secondId = "$id-part1"
            val manifest = File(directory, "entry.json")
            val originalUri = Uri.fromFile(original)
            fun retainedSelection() = Json.parseToJsonElement(manifest.readText()).jsonObject["preparation"] as? JsonObject
            fun part(requestId: String) = manager.downloadIndex.getDownload(requestId)
            fun openPartialQueue(status: PreparationStatus) {
                OfflineDownloads.refresh(context)
                val entries = OfflineDownloads.entries.value
                val projection = entries.map { "${it.id}: complete=${it.complete}, preparation=${it.preparationStatus}" }
                assertEquals(projection.toString(), listOf(status), entries.filter { it.groupId == id }.map { it.preparationStatus })
                try {
                    openQueue()
                    awaitText(status.label)
                } catch (failure: ComposeTimeoutException) {
                    throw AssertionError("Could not enter partial group from the queue: $projection", failure)
                }
            }
            var leaveOnDisk = false
            try {
                if (phase != "read") {
                    missing.writeBytes(ByteArray(8192) { 2 })
                    select()
                    compose.waitUntil(15_000) { urls.size == 1 }
                    addFirstPart(original)
                    assertEquals("The stream request must still be blocked", 1L, targetUrlReleased.count)
                    assertNull(part(secondId))
                    openPartialQueue(PreparationStatus.URL)
                    tap(title)
                    awaitText("暂停中")
                    gate.countDown()
                    assertTrue("The blocked stream request did not resume", targetUrlReleased.await(10, TimeUnit.SECONDS))
                } else {
                    assertTrue(process.readText() != android.os.Process.myPid().toString())
                    openPartialQueue(PreparationStatus.WAITING)
                    assertTrue(urls.isEmpty() && requests.isEmpty())
                }

                val before = checkNotNull(part(firstId))
                val saved = checkNotNull(retainedSelection())
                assertEquals(cid, saved.getValue("cid").jsonPrimitive.long)
                assertEquals(bvid, saved.getValue("bvid").jsonPrimitive.content)
                assertEquals(Download.STATE_COMPLETED, before.state)
                assertTrue(OfflineDownloads.cache(context).isCached(originalUri.toString(), 0, 4096))
                assertNull(part(secondId))
                assertTrue(OfflineDownloads.entries.value.single { it.groupId == id }.pendingPreparation)
                if (phase == "write") {
                    process.writeText(android.os.Process.myPid().toString())
                    leaveOnDisk = true
                    return@with
                }

                val previousUrls = urls.size
                val previousSegments = requests.size
                tap(title)
                compose.waitUntil(20_000) {
                    OfflineDownloads.entries.value.count { it.groupId == id && it.complete } == 2
                }
                val after = checkNotNull(part(firstId))
                val added = checkNotNull(part(secondId))
                assertEquals(originalUri, after.request.uri)
                assertEquals(before.startTimeMs, after.startTimeMs)
                assertEquals(before.updateTimeMs, after.updateTimeMs)
                assertEquals(before.bytesDownloaded, after.bytesDownloaded)
                assertArrayEquals(before.request.data, after.request.data)
                val cacheOnly = CacheDataSource.Factory().setCache(OfflineDownloads.cache(context))
                    .setUpstreamDataSourceFactory(null).setCacheWriteDataSinkFactory(null).createDataSource()
                val spec = DataSpec.Builder().setUri(originalUri).setLength(4096L).build()
                DataSourceInputStream(cacheOnly, spec).use { assertArrayEquals(ByteArray(4096) { 1 }, it.readBytes()) }
                assertEquals(Uri.fromFile(missing), added.request.uri)
                assertTrue(OfflineDownloads.cache(context).isCached(added.request.uri.toString(), 0, 8192))
                assertEquals(saved.getValue("quality").jsonPrimitive.content, urls.drop(previousUrls).single().queryParameter("qn"))
                assertEquals(previousSegments, requests.size)
                assertNull(retainedSelection())
            } finally {
                gate.countDown()
                if (!leaveOnDisk) {
                    remove()
                    files.deleteRecursively()
                }
            }
        }
        reportRestartPhase("multipart", phase)
    }

    @Test fun cancellingPartialMediaCleansCacheAndKeepsWatchProgress() {
        val phase = InstrumentationRegistry.getArguments().getString("multipartCancelPhase")
        val gate = CountDownLatch(1)
        val files = File(context.cacheDir, "offline-multipart-cancel-fixture").apply { mkdirs() }
        val original = File(files, "original.mp4")
        val missing = File(files, "second.mp4")
        val process = File(files, "pid")
        val spanPath = File(files, "span")
        val uri = Uri.fromFile(original).toString()
        val fixture = CacheFixture(8_001_000_204L, 20, progressive = listOf(Uri.fromFile(original), Uri.fromFile(missing)), delayTargetUrl = gate)
        with(fixture) {
            val manifest = File(directory, "entry.json")
            val firstId = "$id-part0"
            val secondId = "$id-part1"
            var leaveOnDisk = false
            var cacheFile: File? = null
            try {
                if (phase == "read") {
                    assertTrue(process.readText() != android.os.Process.myPid().toString())
                    val blocked = File(spanPath.readText())
                    cacheFile = blocked
                    OfflineDownloads.refresh(context)
                    assertNull(manager.downloadIndex.getDownload(firstId))
                    assertTrue(blocked.isFile && manifest.isFile)
                    assertEquals(PreparationStatus.CANCELLING, OfflineDownloads.entries.value.single { it.cid == cid }.preparationStatus)
                    Os.chmod(checkNotNull(blocked.parent), 448) // 0700
                } else {
                    OfflinePlaybackProgress.save(context, cid, 4_000L, OfflinePlaybackProgress.generation)
                    missing.writeBytes(ByteArray(8192) { 2 })
                    select()
                    compose.waitUntil(15_000) { urls.size == 1 }
                    addFirstPart(original)
                    assertTrue(OfflineDownloads.cache(context).isCached(uri, 0, 4096))
                    assertNull(manager.downloadIndex.getDownload(secondId))
                    assertEquals(1L, targetUrlReleased.count)
                    openQueue()
                    val blocked = checkNotNull(OfflineDownloads.cache(context).getCachedSpans(uri).single().file)
                    cacheFile = blocked
                    Os.chmod(checkNotNull(blocked.parent), 320) // 0500: readable, but unlink must fail.
                    removeSingle(title)
                    compose.waitUntil(20_000) {
                        manager.downloadIndex.getDownload(firstId) == null
                    }
                    // The download screen consumes and clears storageError; observe the failure in the UI.
                    awaitText("无法清理缓存")
                    assertTrue(blocked.isFile && manifest.isFile)
                    assertEquals(PreparationStatus.CANCELLING, OfflineDownloads.entries.value.single { it.cid == cid }.preparationStatus)
                    assertTrue(OfflineDownloads.cache(context).isCached(uri, 0, 4096))
                    assertEquals(4_000L, OfflinePlaybackProgress.read(context, cid))
                    gate.countDown()
                    assertTrue(targetUrlReleased.await(10, TimeUnit.SECONDS))
                    compose.waitUntil(10_000) { client.dispatcher.runningCallsCount() == 0 }
                    assertNull(manager.downloadIndex.getDownload(secondId))
                    if (phase == "write") {
                        spanPath.writeText(blocked.absolutePath)
                        process.writeText(android.os.Process.myPid().toString())
                        leaveOnDisk = true
                        return@with
                    }
                    Os.chmod(checkNotNull(blocked.parent), 448) // 0700
                }
                OfflineDownloads.refresh(context)
                compose.waitUntil(20_000) {
                    !directory.exists() && manager.downloadIndex.getDownload(firstId) == null &&
                        OfflineDownloads.entries.value.none { it.cid == cid }
                }
                if (phase == "read") assertTrue(requests.isEmpty() && urls.isEmpty())
                OfflineDownloads.refresh(context)
                assertTrue(OfflineDownloads.entries.value.none { it.cid == cid })
                assertNull(manager.downloadIndex.getDownload(firstId))
                assertNull(manager.downloadIndex.getDownload(secondId))
                assertTrue(OfflineDownloads.cache(context).getCachedSpans(uri).isEmpty())
                assertTrue(!checkNotNull(cacheFile).exists())
                assertTrue(!manifest.exists())
                assertEquals(4_000L, OfflinePlaybackProgress.read(context, cid))
            } finally {
                if (!leaveOnDisk) {
                    gate.countDown()
                    cacheFile?.parentFile?.takeIf(File::isDirectory)?.let { Os.chmod(it.path, 448) }
                    OfflineDownloads.refresh(context)
                    OfflinePlaybackProgress.delete(context, cid)
                    remove()
                    files.deleteRecursively()
                }
            }
        }
        reportRestartPhase("multipart_cancel", phase)
    }

    @Test fun deletingWhileFirstSegmentIsBlockedKeepsProgressAndDoesNotRecreateTheRow() {
        val gate = CountDownLatch(1)
        val fixture = CacheFixture(nextCid++, 360, delayFirst = gate)
        var testFailure: Throwable? = null
        with(fixture) {
            try {
                OfflinePlaybackProgress.save(context, cid, 4_000L, OfflinePlaybackProgress.generation)
                select()
                compose.waitUntil(15_000) { requests.isNotEmpty() }
                openQueue()
                awaitText("获取弹幕")
                runBlocking {
                    withTimeout(20_000) {
                        val cancelling = async(Dispatchers.Unconfined, start = CoroutineStart.UNDISPATCHED) {
                            OfflineDownloads.entries.first { rows ->
                                rows.any { it.id == id && it.preparationStatus == PreparationStatus.CANCELLING }
                            }
                        }
                        removeSingle(title)
                        cancelling.await()
                    }
                }
                assertEquals(1L, returned.count)
                gate.countDown()
                assertTrue(returned.await(10, TimeUnit.SECONDS))
                compose.waitUntil(10_000) { client.dispatcher.runningCallsCount() == 0 }
                compose.waitUntil(20_000) { !directory.exists() && OfflineDownloads.entries.value.none { it.cid == cid } }
                awaitText("没有数据")
                OfflineDownloads.refresh(context)
                assertTrue(OfflineDownloads.entries.value.none { it.cid == cid })
                assertTrue(!directory.exists())
                assertArrayEquals(first, requests.single())
                assertTrue(urls.isEmpty() && infoRequests.isEmpty())
                assertNull(manager.downloadIndex.getDownload(id))
                assertEquals(4_000L, OfflinePlaybackProgress.read(context, cid))
            } catch (failure: Throwable) {
                testFailure = failure
                throw failure
            } finally {
                gate.countDown()
                try {
                    OfflinePlaybackProgress.delete(context, cid)
                    remove()
                } catch (cleanup: Throwable) {
                    testFailure?.addSuppressed(cleanup) ?: throw cleanup
                }
            }
        }
    }

    @Test fun missingPageDurationKeepsAQueueItemWithoutAnySegmentOrStream() {
        with(CacheFixture(nextCid++, 0)) {
            try {
                select()
                openQueue()
                awaitText("获取弹幕失败")
                assertNoMedia()
                assertTrue(requests.isEmpty())
            } finally { remove() }
        }
    }

    @Test fun updateDanmakuReplacesBytesWithoutRewritingTheRegistration() = updateDanmaku()

    @Test fun updateDanmakuKeepsTheOldFileAfterGrpcFailure() = updateDanmaku(grpcStatus = "14")

    @Test fun updateDanmakuKeepsTheOldFileAfterMalformedProtobuf() = updateDanmaku(malformed = true)

    @Test fun updateDanmakuKeepsTheOldFileWhenTheDirectoryRejectsTheWrite() = updateDanmaku(readOnly = true)

    private fun updateDanmaku(grpcStatus: String = "0", malformed: Boolean = false, readOnly: Boolean = false) {
        val title = "更新侧车夹具"
        val entry = seed(title, durationMs = 360_000).single()
        val dir = directories.getValue(entry.cid)
        val metadata = File(dir, "entry.json")
        val registered = metadata.readBytes()
        assertTrue(metadata.setLastModified(1_700_000_000_000L))
        val registeredAt = metadata.lastModified()
        val file = File(dir, "danmaku.pb")
        val previous = grpcProto(1 to grpcProto(1 to 1, 7 to "previous"))
        file.writeBytes(previous)
        val reply = if (malformed) byteArrayOf(10, 127) else grpcProto(1 to grpcProto(1 to 2, 7 to "replacement"))
        val requests = CopyOnWriteArrayList<Pair<String, ByteArray>>()
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            val body = Buffer().also { checkNotNull(request.body).writeTo(it) }
            requests.add(request.url.encodedPath to grpcPayload(body.readByteArray()))
            Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(200).message("fixture")
                .header("grpc-status", grpcStatus).body(grpcFrame(reply).toResponseBody()).build()
        }.build()
        val graph = awaitTestAppGraph()
        val repository = BiliRepository(BiliApiClient(client = client))
        val danmaku = VideoDanmakuRepository(graph.settings, graph.sessions)
        activity.scenario.onActivity {
            it.setContent {
                PiliPlusTheme {
                    val feedback = rememberRootFeedbackState()
                    RootFeedbackHost(feedback) { DownloadScreen(repository, danmaku, feedback = feedback) }
                }
            }
        }

        if (readOnly) Os.chmod(dir.path, 320) // 0500: keep existing files readable, reject temporary-file creation.
        try {
            awaitText(title)
            compose.onNodeWithText(title).performTouchInput { longClick() }
            compose.onNodeWithText("更新弹幕").performClick()
            val success = grpcStatus == "0" && !malformed && !readOnly
            awaitText(if (success) "更新成功" else "更新失败")
            val request = requests.single()
            assertEquals("/bilibili.community.service.dm.v1.DM/DmSegMobile", request.first)
            assertArrayEquals(grpcProto(2 to entry.cid, 3 to 1, 4 to 1), request.second)
            assertArrayEquals(if (success) reply else previous, file.readBytes())
            assertArrayEquals(registered, metadata.readBytes())
            assertEquals(registeredAt, metadata.lastModified())
        } finally {
            if (readOnly) Os.chmod(dir.path, 448) // 0700, so fixture cleanup can remove the files.
        }
    }

    private fun tap(title: String) {
        compose.onNodeWithText(title).performTouchInput { click() }
    }

    private fun awaitText(title: String) {
        compose.waitUntil(15_000) {
            compose.onAllNodesWithText(title).fetchSemanticsNodes(atLeastOneRootRequired = false).size == 1
        }
        compose.onNodeWithText(title).assertIsDisplayed()
    }

    private fun removeSingle(title: String, confirm: Boolean = true, prompt: String = "确定删除该视频？") {
        compose.onNodeWithText(title).performTouchInput { longClick() }
        compose.onNodeWithText("删除").performClick()
        awaitText(prompt)
        compose.onNodeWithText(if (confirm) "确认" else "取消").performClick()
    }

    private fun removeBoth(queue: Boolean) {
        compose.onNodeWithContentDescription("多选").performClick()
        if (queue) compose.onNodeWithText("更新").assertDoesNotExist()
        else compose.onNodeWithText("更新").assertIsDisplayed()
        compose.onNodeWithText("全选").performClick()
        awaitText("已选: 2")
        compose.onNodeWithText("移除").performClick()
        awaitText("确定删除选中视频？")
        compose.onNodeWithText("确认").performClick()
    }

    private fun seed(
        title: String, parts: Int = 1, present: Int = parts, stoppedPart: Int? = null,
        bvid: String = "BVoffline$nextCid", videoTitle: String = title, collection: Boolean = false,
        durationMs: Long = 0,
    ): List<OfflineDownload> {
        val cid = nextCid++
        val group = "$bvid-$cid"
        val dir = File(context.filesDir, "offline-sidecars/$group")
        check(dir.mkdirs())
        directories[cid] = dir
        File(dir, "danmaku.pb").writeBytes(byteArrayOf(1))
        val season = if (collection) ""","season_info":{"id":42,"title":"缓存合集"}""" else ""
        File(dir, "entry.json").writeText(
            """{"format":"piliplus-media3-v1","group":"$group","bvid":"$bvid","cid":$cid,"files":["danmaku.pb"]$season}""",
        )
        OfflinePlaybackProgress.save(context, cid, 4_000L, OfflinePlaybackProgress.generation)
        for (index in (0 until present).sortedBy { it == stoppedPart }) {
            val id = if (parts == 1) group else "$group-part$index"
            val source = File.createTempFile("offline-removal-", ".mp4", context.cacheDir)
            sources[id] = source
            source.writeBytes(ByteArray(4096))
            val metadata = """{"group":"$group","bvid":"$bvid","cid":$cid,"title":"$title","videoTitle":"$videoTitle","part":$index,"parts":$parts,"durationMs":$durationMs}"""
            val request = DownloadRequest.Builder(id, Uri.fromFile(source)).setData(metadata.encodeToByteArray()).build()
            activity.scenario.onActivity { manager.addDownload(request, if (index == stoppedPart) 1 else Download.STOP_REASON_NONE) }
            // Publish the completed pieces before inserting a paused piece into the same group.
            if (stoppedPart != null && index != stoppedPart) compose.waitUntil(20_000) {
                OfflineDownloads.entries.value.any { it.id == id && it.complete }
            }
        }
        fun entries() = OfflineDownloads.entries.value.filter { it.groupId == group }.sortedBy { it.partIndex }
        compose.waitUntil(20_000) {
            val rows = entries()
            rows.size == present && rows.all {
                it.state == (if (it.partIndex == stoppedPart) Download.STATE_STOPPED else Download.STATE_COMPLETED)
            }
        }
        return entries().also { rows ->
            for (row in rows.filter { it.complete }) {
                assertTrue(OfflineDownloads.cache(context).isCached(row.uri.toString(), 0, 4096))
            }
        }
    }

    private fun awaitCleanup(group: List<OfflineDownload>) {
        val dir = directories.getValue(group.first().cid)
        compose.waitUntil(20_000) {
            !dir.exists() && group.all { manager.downloadIndex.getDownload(it.id) == null }
        }
        for (row in group) {
            assertTrue(OfflineDownloads.cache(context).getCachedSpans(row.uri.toString()).isEmpty())
        }
    }
}
