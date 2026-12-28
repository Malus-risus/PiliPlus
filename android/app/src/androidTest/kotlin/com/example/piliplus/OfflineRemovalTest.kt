package com.example.piliplus

import android.content.Intent
import android.net.Uri
import android.system.Os
import androidx.activity.compose.setContent
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.click
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.offline.Download
import androidx.media3.exoplayer.offline.DownloadManager
import androidx.media3.exoplayer.offline.DownloadRequest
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
import com.example.piliplus.core.network.BiliRepository
import com.example.piliplus.feature.download.DownloadScreen
import com.example.piliplus.feature.player.OfflineDownload
import com.example.piliplus.feature.player.OfflineDownloads
import com.example.piliplus.feature.player.VideoDanmakuRepository
import java.io.File
import java.util.concurrent.CopyOnWriteArrayList
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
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
        val mixed = seed("混合", parts = 2, stoppedPart = 1)
        val missing = seed("缺段", parts = 2, present = 1)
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

        val saved = seed("保留的缓存")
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
        awaitCleanup(stopped)
        assertEquals(4_000L, OfflinePlaybackProgress.read(context, stopped.single().cid))
        awaitText("没有数据")

        val mixed = seed("混合任务", parts = 2, stoppedPart = 1)
        val missing = seed("缺段任务", parts = 2, present = 1)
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
        repeat(present) { index ->
            val id = if (parts == 1) group else "$group-part$index"
            val source = File.createTempFile("offline-removal-", ".mp4", context.cacheDir)
            sources[id] = source
            source.writeBytes(ByteArray(4096))
            val metadata = """{"group":"$group","bvid":"$bvid","cid":$cid,"title":"$title","videoTitle":"$videoTitle","part":$index,"parts":$parts,"durationMs":$durationMs}"""
            val request = DownloadRequest.Builder(id, Uri.fromFile(source)).setData(metadata.encodeToByteArray()).build()
            activity.scenario.onActivity { manager.addDownload(request, if (index == stoppedPart) 1 else Download.STOP_REASON_NONE) }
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
