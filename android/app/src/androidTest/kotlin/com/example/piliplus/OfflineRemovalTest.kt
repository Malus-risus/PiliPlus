package com.example.piliplus

import android.content.Intent
import android.net.Uri
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.offline.Download
import androidx.media3.exoplayer.offline.DownloadManager
import androidx.media3.exoplayer.offline.DownloadRequest
import androidx.media3.exoplayer.scheduler.Requirements
import androidx.test.ext.junit.rules.ActivityScenarioRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.example.piliplus.core.data.OfflinePlaybackProgress
import com.example.piliplus.feature.player.OfflineDownload
import com.example.piliplus.feature.player.OfflineDownloads
import java.io.File
import org.junit.After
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

    private fun seed(
        title: String, parts: Int = 1, present: Int = parts, stoppedPart: Int? = null,
        bvid: String = "BVoffline$nextCid",
    ): List<OfflineDownload> {
        val cid = nextCid++
        val group = "$bvid-$cid"
        val dir = File(context.filesDir, "offline-sidecars/$group")
        check(dir.mkdirs())
        directories[cid] = dir
        File(dir, "danmaku.pb").writeBytes(byteArrayOf(1))
        File(dir, "entry.json").writeText(
            """{"format":"piliplus-media3-v1","group":"$group","bvid":"$bvid","cid":$cid,"files":["danmaku.pb"]}""",
        )
        OfflinePlaybackProgress.save(context, cid, 4_000L, OfflinePlaybackProgress.generation)
        repeat(present) { index ->
            val id = if (parts == 1) group else "$group-part$index"
            val source = File.createTempFile("offline-removal-", ".mp4", context.cacheDir)
            sources[id] = source
            source.writeBytes(ByteArray(4096))
            val metadata = """{"group":"$group","bvid":"$bvid","cid":$cid,"title":"$title","part":$index,"parts":$parts}"""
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
