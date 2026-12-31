package com.example.piliplus

import android.content.Context
import android.content.ContextWrapper
import androidx.activity.ComponentActivity
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.test.platform.app.InstrumentationRegistry
import com.example.piliplus.core.data.AccountRole
import com.example.piliplus.core.data.LegacyHiveMigrationCoordinator
import com.example.piliplus.core.designsystem.PiliPlusTheme
import com.example.piliplus.core.network.BiliEndpoints
import com.example.piliplus.core.network.NetworkSession
import com.example.piliplus.feature.browse.LocalOnSavedReplyStarted
import java.io.IOException
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Job
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.*
import okhttp3.FormBody
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class MyReplyOwnerTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()
    @get:Rule val temporary = TemporaryFolder(InstrumentationRegistry.getInstrumentation().targetContext.cacheDir)

    private val posts = CopyOnWriteArrayList<Request>()
    private val jobs = CopyOnWriteArrayList<Job>()
    private val unexpected = CopyOnWriteArrayList<String>()
    private var postResponse: ((Request) -> String)? = null
    private val client = OkHttpClient.Builder().addInterceptor { chain ->
        val request = chain.request()
        val url = request.url.toString()
        if (request.method == "POST") posts += request
        val body = when {
            request.method == "GET" && url == API + BiliEndpoints.userInfo -> {
                val mid = when (request.tag(NetworkSession::class.java)?.accessKey) {
                    "fixture-a", "fixture-renewed" -> 100
                    "fixture-b" -> 200
                    else -> 0
                }
                """{"code":0,"data":{"isLogin":${mid != 0},"mid":$mid,"uname":"测试用户$mid"}}"""
            }
            request.method == "GET" && url == API + BiliEndpoints.userStatOwner -> """{"code":0,"data":{"dynamic_count":0}}"""
            request.method == "POST" && (url == API + BiliEndpoints.replyDel || url == API + BiliEndpoints.replyReport) ->
                postResponse?.invoke(request) ?: OK
            else -> {
                unexpected += "${request.method} ${request.url.encodedPath}"
                throw IOException("Unexpected request to ${request.url.encodedPath}")
            }
        }
        Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(200).message("Fixture")
            .body(body.toResponseBody()).build()
    }.build()

    @Test fun onlyTheNewMainCanConfirmDeletionOfItsOwnSavedReply() = verifyOwnerChange(report = false)

    @Test fun onlyTheRenewedMainCanSubmitAFreshReportFromTheSharedBox() = verifyOwnerChange(report = true)

    @Test fun lateDeleteSuccessOnlyRemovesTheOriginalReplyWhileBReports() =
        verifyLateResponse(report = false, success = true)

    @Test fun lateDeleteFailureLeavesBsReportAndTheSharedBoxIntact() =
        verifyLateResponse(report = false, success = false)

    @Test fun lateReportSuccessCannotHideTheSameReplyFromBsPendingReport() =
        verifyLateResponse(report = true, success = true)

    @Test fun lateReportFailureCannotReplaceBsPendingReportOrFeedback() =
        verifyLateResponse(report = true, success = false)

    private suspend fun login(graph: AppGraph, mid: Long, owner: String) {
        val login = graph.sessions.newLoginSession().apply {
            importCookieHeader("SESSDATA=fixture-cookie-$owner; bili_jct=fixture-csrf-$owner; DedeUserID=$mid")
        }
        graph.sessions.completeLogin(login, buildJsonObject { put("mid", mid) }, "fixture-$owner")
    }

    private fun withMyReplies(checkPage: suspend (AppGraph, List<JsonObject>) -> Unit) = runBlocking {
        withIsolatedAppGraph(client) { graph ->
            graph.settings.setAll(mapOf(
                "navBarSort" to JsonArray(listOf(JsonPrimitive(2))),
                "mineTabs" to JsonArray(emptyList()),
                "saveReply" to JsonPrimitive(true),
            ))
            seedHistory(graph)
            val saved = graph.history.savedReplies()
            assertEquals(listOf("41", "52", "63"), saved.map { it.getValue("id").jsonPrimitive.content })
            login(graph, 200, "b")
            login(graph, 100, "a")
            val entry = AppRoute("myReply")
            val incoming = mutableStateOf<AppRoute?>(entry)
            val consumed = mutableListOf<String>()
            try {
                compose.setContent {
                    val preferences by graph.settings.preferences.collectAsStateWithLifecycle()
                    PiliPlusTheme {
                        CompositionLocalProvider(LocalOnSavedReplyStarted provides { job -> jobs += job }) {
                            PiliPlusApp(graph, preferences, incoming.value) {
                                consumed += it
                                incoming.value = null
                            }
                        }
                    }
                }
                assertBox(graph, saved, 0)
                checkPage(graph, saved)
                assertEquals(listOf(entry.instanceId), consumed)
            } finally {
                compose.activityRule.scenario.close()
            }
            assertEquals(emptyList<String>(), unexpected.toList())
        }
    }

    private suspend fun assertBox(graph: AppGraph, saved: List<JsonObject>, postCount: Int) {
        compose.waitUntil("myReply rows restored without any previous dialog", 10_000) {
            compose.onAllNodes(isDialog()).fetchSemanticsNodes().isEmpty() &&
                listOf("复制全部", "删除中...", "loading...").all { compose.onAllNodesWithText(it).fetchSemanticsNodes().isEmpty() } &&
                listOf(A, B, OTHER).all { compose.onAllNodesWithText(it).fetchSemanticsNodes().size == 1 }
        }
        compose.onNodeWithText("我的评论").assertIsDisplayed()
        compose.onNodeWithText("确定").assertDoesNotExist()
        compose.onNodeWithText(OLD_DETAILS).assertDoesNotExist()
        assertEquals(saved, graph.history.savedReplies())
        assertEquals(postCount, posts.size)
    }

    private fun verifyOwnerChange(report: Boolean) {
        withMyReplies { graph, saved ->
            val sessions = graph.sessions
            val role = AccountRole.MAIN
            suspend fun assertBox() = this@MyReplyOwnerTest.assertBox(graph, saved, 0)
            suspend fun invalidateForm(expectedMid: Long?, change: suspend () -> Unit) {
                val before = checkNotNull(sessions.accountFor(role))
                assertEquals(100L, before.mid)
                openForm(report, stale = true)
                change()
                val after = sessions.accountFor(role)
                assertEquals(expectedMid, after?.mid)
                assertNotEquals(before.roleKey, after?.roleKey)
                assertBox()
            }
            invalidateForm(null) { sessions.selectTemporarily(null, role) }
            openMenu(A)
            compose.onNodeWithText("屏蔽").assertIsDisplayed()
            compose.onNodeWithText("举报").assertDoesNotExist()
            compose.onNodeWithText("删除").assertDoesNotExist()
            sessions.selectTemporarily("100", role)
            assertBox()

            invalidateForm(200L) { sessions.selectTemporarily("200", role) }
            sessions.selectTemporarily("100", role)
            assertBox()
            invalidateForm(100L) {
                // Both switches precede the next frame, so the displayed MID never changes.
                compose.runOnIdle {
                    runBlocking {
                        sessions.selectTemporarily("200", role)
                        assertEquals(200L, sessions.accountFor(role)?.mid)
                        sessions.selectTemporarily("100", role)
                    }
                }
            }
            invalidateForm(100L) { login(graph, 100, "renewed") }

            // Deliver the old confirm before recomposition, both on B and after returning to A.
            for (target in listOf(100L, 200L)) {
                invalidateForm(target) {
                    val confirm = checkNotNull(compose.onNodeWithText("确定").fetchSemanticsNode()
                        .config[SemanticsActions.OnClick].action)
                    compose.runOnIdle {
                        runBlocking {
                            sessions.selectTemporarily("200", role)
                            assertEquals(200L, sessions.accountFor(role)?.mid)
                            if (target == 100L) sessions.selectTemporarily("100", role)
                        }
                        assertTrue(confirm())
                    }
                }
            }
            if (report) {
                sessions.selectTemporarily("100", role)
                assertBox()
            }
            openForm(report, stale = false)
            assertEquals(0, posts.size)
            compose.onNodeWithText("确定").performClick()
            val success = if (report) "举报成功" else "删除成功"
            compose.waitUntil(success, 10_000) {
                compose.onAllNodesWithText(success, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()
            }
            compose.onNodeWithText("确定").assertDoesNotExist()
            compose.onNodeWithText(if (report) OTHER else B).assertDoesNotExist()
            compose.onNodeWithText(if (report) B else OTHER).assertIsDisplayed()
            compose.onNodeWithText(A).assertIsDisplayed()
            assertEquals(if (report) saved else saved.filterNot { it.getValue("id").jsonPrimitive.content == "52" },
                graph.history.savedReplies())
        }
        assertPost(posts.single(), report, if (report) "renewed" else "b")
    }

    private fun verifyLateResponse(report: Boolean, success: Boolean) {
        val releaseA = CountDownLatch(1)
        val releaseB = CountDownLatch(1)
        val answered = CopyOnWriteArrayList<Request>()
        postResponse = { request ->
            val fromA = request.tag(NetworkSession::class.java)?.accessKey == "fixture-a"
            val release = if (fromA) releaseA else releaseB
            if (!release.await(45, TimeUnit.SECONDS)) throw IOException("My reply gate timed out")
            answered += request
            if (fromA && !success) """{"code":-400,"message":"旧账号操作失败"}""" else OK
        }
        withMyReplies { graph, saved ->
            fun submit(owner: String, isReport: Boolean, count: Int): Job {
                val main = checkNotNull(graph.sessions.accountFor(AccountRole.MAIN))
                assertEquals(if (owner == "a") 100L else 200L, main.mid)
                openForm(isReport, stale = owner == "a", newDetails = B_DETAILS)
                assertEquals(count - 1, jobs.size)
                compose.onNodeWithText("确定").performClick()
                val loading = if (isReport) "loading..." else "删除中..."
                compose.waitUntil("$owner Job, POST and loading", 10_000) {
                    jobs.size >= count && posts.size >= count &&
                        compose.onAllNodesWithText(loading).fetchSemanticsNodes().isNotEmpty()
                }
                compose.onNodeWithText(loading).assertIsDisplayed()
                assertEquals(count, jobs.size)
                assertEquals(count, posts.size)
                assertPost(posts.last(), isReport, owner)
                return jobs[count - 1]
            }
            try {
                val old = submit("a", report, 1)
                graph.sessions.selectTemporarily("200", AccountRole.MAIN)
                assertBox(graph, saved, 1)
                val current = submit("b", isReport = true, count = 2)
                check(old !== current)
                val expectedJobs = listOf(old, current)
                assertEquals(expectedJobs, jobs.toList())
                check(old.isActive && current.isActive && answered.isEmpty())

                // Finish A's result handler and finally, keeping any misdirected toast visible.
                compose.mainClock.autoAdvance = false
                releaseA.countDown()
                withTimeout(10_000) { old.join() }
                check(!old.isCancelled && current.isActive)
                // Advance past the 200 ms loading fade but keep any old toast on screen.
                compose.mainClock.advanceTimeBy(300)
                compose.onNodeWithText("loading...").assertIsDisplayed()
                compose.onNodeWithText("虚假不实信息*").assertIsSelected()
                compose.onNodeWithText(" 拉黑该用户").assertIsOff()
                assertEquals(B_DETAILS, compose.onNode(hasSetTextAction()).fetchSemanticsNode()
                    .config[SemanticsProperties.EditableText].text)
                compose.onNodeWithText("确定").assertExists()
                compose.onNodeWithText(OTHER).assertExists()
                compose.onNodeWithText(B).assertExists()
                for (text in listOf("举报成功", "删除成功", "旧账号操作失败", "删除失败", "提交失败")) {
                    compose.onNodeWithText(text, substring = true, useUnmergedTree = true).assertDoesNotExist()
                }
                // Only a successful remote deletion updates the global box. Reports hide a page row.
                val deleted = !report && success
                val expected = if (deleted) saved.filterNot { it.getValue("id").jsonPrimitive.content == "41" } else saved
                if (!deleted) compose.onNodeWithText(A).assertExists()
                assertEquals(expected, graph.history.savedReplies())
                assertEquals(2, posts.size)
                assertEquals(listOf(posts.first()), answered.toList())
                assertEquals(expectedJobs, jobs.toList())
                check(current.isActive)

                releaseB.countDown()
                withTimeout(10_000) { current.join() }
                check(!current.isCancelled)
                compose.mainClock.autoAdvance = true
                compose.waitUntil("B alone closes loading and reports success", 10_000) {
                    compose.onAllNodesWithText("举报成功", useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty() &&
                        compose.onAllNodesWithText("loading...").fetchSemanticsNodes().isEmpty()
                }
                compose.onNodeWithText("举报成功", useUnmergedTree = true).assertIsDisplayed()
                compose.onNodeWithText("loading...").assertDoesNotExist()
                compose.onNodeWithText("确定").assertDoesNotExist()
                compose.onNodeWithText(OTHER).assertDoesNotExist()
                compose.onNodeWithText(B).assertIsDisplayed()
                assertEquals(expected, graph.history.savedReplies())
                assertEquals(expectedJobs, jobs.toList())
            } finally {
                compose.mainClock.autoAdvance = true
                releaseA.countDown()
                releaseB.countDown()
            }
        }
        assertEquals(2, jobs.size)
        assertEquals(2, posts.size)
        assertEquals(posts.toList(), answered.toList())
    }

    private fun openMenu(message: String) {
        compose.onNodeWithText(message).assertIsDisplayed().performSemanticsAction(SemanticsActions.OnLongClick)
    }

    private fun openForm(report: Boolean, stale: Boolean, newDetails: String = NEW_DETAILS) {
        val ownRow = if (stale) A else B
        openMenu(if (report) OTHER else ownRow)
        if (report) {
            compose.onNodeWithText("删除").assertDoesNotExist()
            compose.onNodeWithText("举报").performClick()
            val reason = compose.onNodeWithText("虚假不实信息*")
            val details = compose.onNode(hasSetTextAction())
            val blacklist = compose.onNodeWithText(" 拉黑该用户")
            reason.assertIsNotSelected()
            details.assertDoesNotExist()
            blacklist.assertIsOff()
            reason.performScrollTo().performClick()
            assertEquals("", details.fetchSemanticsNode().config[SemanticsProperties.EditableText].text)
            val text = if (stale) OLD_DETAILS else newDetails
            details.performScrollTo().performTextReplacement(text)
            details.assertTextContains(text)
            if (stale) blacklist.performClick().assertIsOn()
        } else {
            compose.onNodeWithText("删除").performClick()
            compose.onNodeWithText("删除评论").assertIsDisplayed()
            compose.onNodeWithText("确定删除这条评论吗？\n\n$ownRow").assertIsDisplayed()
        }
        compose.onNodeWithText("确定").assertIsEnabled()
    }

    private fun assertPost(request: Request, report: Boolean, owner: String) {
        val csrf = "fixture-csrf-$owner"
        val endpoint = if (report) BiliEndpoints.replyReport else BiliEndpoints.replyDel
        assertEquals(API + endpoint, request.url.toString())
        val session = checkNotNull(request.tag(NetworkSession::class.java))
        assertEquals("fixture-$owner", session.accessKey)
        val mid = if (owner == "b") 200 else 100
        assertEquals(setOf("SESSDATA=fixture-cookie-$owner", "bili_jct=$csrf", "DedeUserID=$mid"),
            session.cookieHeader(API + endpoint).orEmpty().split("; ").toSet())
        val form = request.body as FormBody
        val fields = (0 until form.size).associate { form.name(it) to form.value(it) }
        assertEquals(form.size, fields.size)
        val details = when (owner) {
            "a" -> OLD_DETAILS
            "b" -> B_DETAILS
            else -> NEW_DETAILS
        }
        val expected = if (report) mapOf(
            "oid" to "123", "rpid" to "63", "type" to "1", "reason" to "22", "content" to details,
            "add_blacklist" to (owner == "a").toString(), "gaia_source" to "main_h5", "platform" to "android", "scene" to "main", "csrf" to csrf,
        ) else mapOf("oid" to "123", "rpid" to (if (owner == "a") "41" else "52"), "type" to "1", "csrf" to csrf)
        assertEquals(expected, fields)
    }

    private suspend fun seedHistory(graph: AppGraph) {
        val app = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext
        val files = temporary.root
        val isolated = object : ContextWrapper(app) {
            override fun getApplicationContext(): Context = this
            override fun getFilesDir() = files
            override fun getSharedPreferences(name: String, mode: Int) = app.getSharedPreferences("${files.name}-$name", mode)
        }
        try {
            val issues = LegacyHiveMigrationCoordinator(isolated, graph.settings, graph.sessions, graph.history).migrate()
            assertTrue(issues.toString(), issues.isEmpty())
            assertTrue(graph.history.replyHistoryEnabled)
        } finally {
            for (name in listOf("compose-danmaku-rules", "playback-progress")) app.deleteSharedPreferences("${files.name}-$name")
        }
        graph.history.importSavedReplies(Json.parseToJsonElement("""[
            {"id":"41","oid":"123","type":1,"ctime":"3","mid":"100","content":{"message":"$A"}},
            {"id":"52","oid":"123","type":1,"ctime":"2","mid":"200","content":{"message":"$B"}},
            {"id":"63","oid":"123","type":1,"ctime":"1","mid":"300","content":{"message":"$OTHER"}}
        ]""").jsonArray)
    }

    private companion object {
        const val OK = """{"code":0,"data":{}}"""
        const val API = "https://api.bilibili.com"
        const val A = "甲的本地评论"
        const val B = "乙的本地评论"
        const val OTHER = "第三人的本地评论"
        const val OLD_DETAILS = "旧账号说明"
        const val B_DETAILS = "乙的独立举报说明"
        const val NEW_DETAILS = "重登后的说明"
    }
}
