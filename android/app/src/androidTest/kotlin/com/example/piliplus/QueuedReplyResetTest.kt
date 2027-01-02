package com.example.piliplus

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.content.SharedPreferences
import android.net.Uri
import android.os.Handler
import android.os.Looper
import androidx.activity.compose.LocalActivityResultRegistryOwner
import androidx.activity.result.ActivityResultRegistry
import androidx.activity.result.ActivityResultRegistryOwner
import androidx.activity.result.contract.ActivityResultContract
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasScrollToIndexAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.core.app.ActivityOptionsCompat
import androidx.core.content.FileProvider
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.ViewModelStoreOwner
import androidx.lifecycle.viewmodel.compose.LocalViewModelStoreOwner
import androidx.test.platform.app.InstrumentationRegistry
import com.example.piliplus.core.data.LegacyHiveMigrationCoordinator
import com.example.piliplus.core.data.OfflinePlaybackProgress
import com.example.piliplus.core.designsystem.PiliPlusTheme
import com.example.piliplus.core.designsystem.rememberRootFeedbackState
import com.example.piliplus.feature.browse.MyReplyScreen
import com.example.piliplus.feature.player.PlaybackPosition
import com.example.piliplus.feature.settings.AboutScreen
import java.io.File
import java.io.IOException
import java.util.UUID
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class QueuedReplyResetTest {
    @get:Rule val compose = createComposeRule()

    private enum class Page { Mine, About, Replies }

    @Test fun resetKeepsReplyImportedAfterConfirmationWhileHistoryIsBusy() = runBlocking {
        val app = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext
        val files = app.cacheDir.resolve("queued-reply-reset-" + UUID.randomUUID()).apply { check(mkdir()) }
        val isolated = object : ContextWrapper(app) {
            override fun getApplicationContext(): Context = this
            override fun getFilesDir(): File = files
            override fun getCacheDir(): File = files
            override fun getSharedPreferences(name: String, mode: Int): SharedPreferences =
                app.getSharedPreferences("${files.name}-$name", mode)
        }
        var importFile: File? = null
        try {
            val providerDir = app.cacheDir.resolve("browse-covers").apply { check(isDirectory || mkdirs()) }
            val file = File.createTempFile("queued-reply-", ".json", providerDir)
            importFile = file
            file.writeText(replyJson(52, "重置后导入的评论"))
            val uri = FileProvider.getUriForFile(app, "${app.packageName}.browse.cover", file)
            val client = OkHttpClient.Builder().addInterceptor { throw IOException("Unexpected network request") }.build()
            withIsolatedAppGraphStorage(client) { storage ->
                storage.withGraph { graph ->
                    graph.openReplyHistory(isolated)
                    graph.history.importSavedReplies(Json.parseToJsonElement(replyJson(41, "重置前的评论")).jsonArray)
                    exerciseScreens(graph, isolated, uri)
                    graph.assertPostResetHistory()
                }
                storage.withGraph { reopened ->
                    reopened.openReplyHistory(isolated)
                    reopened.assertPostResetHistory()
                    assertEquals(8_000L, OfflinePlaybackProgress.read(isolated, 42))
                    assertNull(OfflinePlaybackProgress.read(isolated, 43))
                    assertNull(OfflinePlaybackProgress.read(isolated, 44))
                }
            }
        } finally {
            importFile?.delete()
            for (name in listOf("compose-danmaku-rules", "playback-progress")) {
                app.deleteSharedPreferences("${files.name}-$name")
            }
            files.deleteRecursively()
        }
    }

    private suspend fun exerciseScreens(graph: AppGraph, context: Context, uri: Uri) {
        val history = graph.history
        assertTrue(history.addSearch("重置前的搜索"))
        assertEquals(listOf("重置前的搜索"), history.searches.first().map { it.term })
        val oldSearch = history.acceptOperation()
        val oldProgress = graph.progress.bind()
        val oldOffline = OfflinePlaybackProgress.generation
        for (cid in 42L..44L) OfflinePlaybackProgress.save(context, cid, 2_000L, oldOffline)
        assertEquals(2_000L, OfflinePlaybackProgress.read(context, 42))
        val sample = PlaybackPosition("BV17x411w7KC", 42, 3_000, 20_000, "重置前", "")
        oldProgress.write(sample)
        assertEquals(3_000L, graph.progress.read(sample.bvid, sample.cid))
        val page = mutableStateOf<Page?>(Page.Mine)
        val about = screenOwner()
        val replies = screenOwner()
        val resetNotice = CompletableDeferred<String>()
        val pickerReturned = CompletableDeferred<Unit>()
        val picker = replyPicker(context, uri, pickerReturned)
        val initialPreferences = graph.settings.preferences.value
        compose.setContent {
            val host = LocalContext.current
            val isolatedHost = object : ContextWrapper(host) {
                override fun getApplicationContext(): Context = context
            }
            val feedback = rememberRootFeedbackState()
            val back: () -> Unit = { page.value = Page.Mine }
            CompositionLocalProvider(LocalContext provides isolatedHost, LocalActivityResultRegistryOwner provides picker) {
                PiliPlusTheme {
                    when (page.value) {
                        Page.Mine -> Column {
                            TextButton({ page.value = Page.About }) { Text("关于") }
                            TextButton({ page.value = Page.Replies }) { Text("我的评论") }
                        }
                        Page.About -> CompositionLocalProvider(LocalViewModelStoreOwner provides about) {
                            AboutScreen(graph.settings, graph.sessions, graph.history, onBack = back,
                                onNotice = { resetNotice.complete(it) })
                        }
                        Page.Replies -> CompositionLocalProvider(LocalViewModelStoreOwner provides replies) {
                            MyReplyScreen(graph.history, graph.repository, graph.settings, null, feedback,
                                initialPreferences, false, back) { route, _ -> error("Unexpected route: $route") }
                        }
                        null -> Unit
                    }
                }
            }
        }
        var resetRequested = false
        var failure: Throwable? = null
        try {
            compose.onNodeWithText("我的评论").performClick()
            val old = compose.onNodeWithText("重置前的评论")
            compose.waitUntil(10_000) { compose.onAllNodes(hasText("重置前的评论")).fetchSemanticsNodes().isNotEmpty() }
            old.assertIsDisplayed()
            compose.onNodeWithContentDescription("返回").performClick()

            val delayedSearch = coroutineScope {
                val locked = CompletableDeferred<Unit>()
                val release = CompletableDeferred<Unit>()
                val archive = async {
                    history.withArchiveTransaction(history.acceptOperation()) {
                        locked.complete(Unit)
                        release.await()
                    }
                }
                val (queuedSearch, ticket) = try {
                    withTimeout(10_000) { locked.await() }
                    compose.onNodeWithText("关于").performClick()
                    val reset = hasText("重置所有设置")
                    compose.onNode(hasScrollToIndexAction()).performScrollToNode(reset)
                    compose.onNode(reset).performClick()
                    compose.onNodeWithText("重置所有数据（含登录信息）").performClick()
                    resetRequested = true
                    // While Room is still locked, offline playback must see the confirmed reset immediately.
                    val fresh = OfflinePlaybackProgress.generation
                    assertTrue(fresh > oldOffline)
                    assertNull(OfflinePlaybackProgress.read(context, 42))
                    OfflinePlaybackProgress.save(context, 42, 8_000L, fresh)
                    OfflinePlaybackProgress.save(context, 43, 6_000L, fresh)
                    OfflinePlaybackProgress.delete(context, 43)
                    OfflinePlaybackProgress.save(context, 42, 9_000L, oldOffline)
                    assertEquals(8_000L, OfflinePlaybackProgress.read(context, 42))
                    assertNull(OfflinePlaybackProgress.read(context, 43))
                    compose.onNodeWithContentDescription("返回").performClick()
                    compose.onNodeWithText("我的评论").performClick()
                    compose.onNodeWithContentDescription("导入").performClick()
                    compose.onNodeWithText("从本地文件导入").performClick()
                    withTimeout(10_000) { pickerReturned.await() }
                    old.assertIsDisplayed()
                    compose.onNodeWithText("重置后导入的评论").assertDoesNotExist()

                    // Append so a replacement cannot clear the old row or invalidate the old ticket for us.
                    val queued = async(start = CoroutineStart.UNDISPATCHED) {
                        history.addSearch("确认后排队的搜索")
                    }
                    assertFalse(queued.isCompleted)
                    val newProgress = graph.progress.bind()
                    val queuedSave = async(start = CoroutineStart.UNDISPATCHED) {
                        newProgress.write(sample.copy(positionMs = 7_000, title = "确认后"))
                    }
                    assertFalse(queuedSave.isCompleted)
                    queued to history.acceptOperation()
                } finally {
                    release.complete(Unit)
                }
                assertEquals(Unit, withTimeout(10_000) { archive.await() })
                assertTrue(withTimeout(10_000) { queuedSearch.await() })
                ticket
            }

            val newReply = hasText("重置后导入的评论")
            compose.waitUntil(10_000) { compose.onAllNodes(newReply).fetchSemanticsNodes().isNotEmpty() }
            compose.onNode(newReply).assertIsDisplayed()
            old.assertDoesNotExist()
            compose.onNodeWithContentDescription("返回").performClick()
            compose.onNodeWithText("关于").performClick()
            // About delivers the result from a Compose LaunchedEffect after it comes back on screen.
            compose.waitUntil(10_000) { resetNotice.isCompleted }
            assertEquals("重置成功", resetNotice.await())
            OfflinePlaybackProgress.save(context, 42, 10_000L, oldOffline)
            val offline = context.getSharedPreferences("playback-progress", Context.MODE_PRIVATE)
            assertEquals(8_000L, offline.getLong("42", -1))
            assertFalse(offline.contains("43"))
            assertFalse(offline.contains("44"))
            oldProgress.write(sample.copy(positionMs = 9_000, title = "迟到的旧进度"))
            assertFalse(history.addSearch("重置前受理的迟到搜索", oldSearch))
            assertTrue(history.addSearch("确认后受理的迟到搜索", delayedSearch))
        } catch (error: Throwable) {
            failure = error
            throw error
        } finally {
            try {
                if (resetRequested && !resetNotice.isCompleted) {
                    compose.runOnIdle { page.value = Page.About }
                    compose.waitUntil(10_000) { resetNotice.isCompleted }
                }
            } catch (cleanup: Throwable) {
                val original = failure
                if (original == null) throw cleanup
                if (original !== cleanup) original.addSuppressed(cleanup)
            } finally {
                compose.runOnIdle { page.value = null }
                compose.waitForIdle()
                compose.runOnIdle {
                    about.viewModelStore.clear()
                    replies.viewModelStore.clear()
                }
            }
        }
    }

    private fun screenOwner() = object : ViewModelStoreOwner {
        override val viewModelStore = ViewModelStore()
    }

    private fun replyPicker(context: Context, uri: Uri, returned: CompletableDeferred<Unit>) = object : ActivityResultRegistryOwner {
        override val activityResultRegistry = object : ActivityResultRegistry() {
            override fun <I, O> onLaunch(
                requestCode: Int, contract: ActivityResultContract<I, O>, input: I, options: ActivityOptionsCompat?,
            ) {
                val request = contract.createIntent(context, input)
                assertEquals(Intent.ACTION_OPEN_DOCUMENT, request.action)
                assertEquals(listOf("application/json", "text/plain"), request.getStringArrayExtra(Intent.EXTRA_MIME_TYPES)?.toList())
                Handler(Looper.getMainLooper()).post {
                    check(dispatchResult(requestCode, Activity.RESULT_OK, Intent().setData(uri)))
                    // MyReply takes the import ticket in the result callback before reading the file.
                    returned.complete(Unit)
                }
            }
        }
    }

    private suspend fun AppGraph.openReplyHistory(context: Context) {
        val issues = LegacyHiveMigrationCoordinator(context, settings, sessions, history).migrate()
        assertTrue(issues.toString(), issues.isEmpty())
        assertTrue(history.replyHistoryEnabled)
    }

    private suspend fun AppGraph.assertPostResetHistory() {
        assertEquals(7_000L, progress.read("BV17x411w7KC", 42))
        assertEquals(listOf("52" to "重置后导入的评论"), history.savedReplies().map {
            it.getValue("id").jsonPrimitive.content to
                it.getValue("content").jsonObject.getValue("message").jsonPrimitive.content
        })
        assertEquals(listOf("确认后受理的迟到搜索", "确认后排队的搜索"), history.searches.first().map { it.term })
    }

    private fun replyJson(id: Int, message: String): String =
        """[{"id":"$id","oid":"123","type":1,"ctime":"$id","content":{"message":"$message"}}]"""
}
