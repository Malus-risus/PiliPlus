package com.example.piliplus

import android.content.Context
import android.content.ContextWrapper
import android.content.SharedPreferences
import android.view.accessibility.AccessibilityWindowInfo
import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasScrollToIndexAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.performTouchInput
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.example.piliplus.core.data.AccountRole
import com.example.piliplus.core.data.LegacyHiveMigrationCoordinator
import com.example.piliplus.core.data.grpcFrame
import com.example.piliplus.core.data.grpcPayload
import com.example.piliplus.core.data.grpcProto
import com.example.piliplus.core.designsystem.PiliPlusTheme
import com.example.piliplus.core.network.BiliEndpoints
import com.example.piliplus.core.network.NetworkSession
import java.io.IOException
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.FormBody
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ReplyEntryOwnerTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()
    @get:Rule val temporary = TemporaryFolder(InstrumentationRegistry.getInstrumentation().targetContext.cacheDir)

    private val inDialog = hasAnyAncestor(isDialog())
    private val editor = hasSetTextAction() and inDialog
    private val send = hasText("发送") and inDialog

    @Test fun replyKeepsTheNewMainDraftWhenTheOldAccountsPostExpires() = verifyOwnerChange(detail = false)

    @Test fun replyDetailKeepsTheNewDraftWhenTheSameUidReplacesCredentials() = verifyOwnerChange(detail = true)

    private fun verifyOwnerChange(detail: Boolean) = runBlocking {
        val fixture = ReplyFixture(detail)
        withIsolatedAppGraph(fixture.client) { graph ->
            graph.settings.setAll(mapOf(
                "navBarSort" to JsonArray(listOf(JsonPrimitive(2))),
                "mineTabs" to JsonArray(emptyList()),
                "reply2SortType" to JsonPrimitive(0),
                "saveReply" to JsonPrimitive(detail),
            ))
            if (detail) openReplyHistory(graph)
            graph.sessions.importAccounts(account(100, "a", 0))
            if (!detail) graph.sessions.importAccounts(account(200, "b", 1))
            val before = main(graph)
            assertEquals(100L, before.mid)
            val entry = AppRoute(if (detail) "replyDetail" else "reply", buildMap {
                put("oid", OID.toString())
                put("type", "1")
                put("sort", "0")
                if (detail) put("root", ROOT.toString())
            })
            val incoming = mutableStateOf<AppRoute?>(entry)
            try {
                compose.setContent {
                    val preferences by graph.settings.preferences.collectAsStateWithLifecycle()
                    PiliPlusTheme { PiliPlusApp(graph, preferences, incoming.value) { incoming.value = null } }
                }
                awaitRow(row("a"))
                if (detail) saveAndReopenDialogueDraft()
                openEntryEditor(detail)
                assertDraft("")
                compose.onNode(editor).performTextReplacement(DRAFT_A)
                if (!detail) {
                    dismissEditorByTappingBackdrop()
                    compose.runOnIdle { incoming.value = AppRoute("about") }
                    awaitNode(hasText("关于"))
                    compose.onNode(hasContentDescription("返回")).assertIsDisplayed().performClick()
                    awaitRow(row("a"))
                    openEntryEditor(detail = false)
                    assertDraft(DRAFT_A)
                    assertEquals(listOf("MainList" to "a"), fixture.reads.toList())
                }
                compose.onNode(send).assertIsEnabled().performClick()
                compose.waitUntil(10_000) { fixture.posts.size == 1 }
                compose.onNode(send).assertIsNotEnabled()
                assertEquals(fixture.expectedPost("a"), fixture.posts.single())

                if (detail) graph.sessions.importAccounts(account(100, "b", 0))
                else graph.sessions.selectTemporarily("200", AccountRole.MAIN)
                val after = main(graph)
                assertEquals(fixture.mid("b"), after.mid)
                assertNotEquals(before.roleKey, after.roleKey)
                awaitRow(row("b"))
                compose.onNode(hasText(row("a")), useUnmergedTree = true).assertDoesNotExist()
                awaitEditorClosed()

                openEntryEditor(detail)
                assertDraft("")
                compose.onNode(send).assertIsNotEnabled()
                compose.onNode(editor).performTextReplacement(DRAFT_B)
                assertDraft(DRAFT_B)
                compose.onNode(send).assertIsEnabled()
                assertEquals(1L, fixture.releaseA.count)
                assertEquals(listOf(fixture.expectedPost("a")), fixture.posts.toList())

                assertNoOldCompletion()
                fixture.releaseA.countDown()
                awaitOldResponse(graph, detail)
                assertEquals(after.roleKey, main(graph).roleKey)
                assertDraft(DRAFT_B)
                assertNoOldCompletion()

                compose.onNode(send).assertIsEnabled().performClick()
                compose.waitUntil("new MAIN POST received", 10_000) { fixture.posts.size == 2 }
                assertEquals(listOf(fixture.expectedPost("a"), fixture.expectedPost("b")), fixture.posts.toList())
                compose.onNode(send).assertIsNotEnabled()
                assertNoOldCompletion()
                fixture.releaseB.countDown()
                compose.waitUntil("new MAIN success notice", 10_000) {
                    assertOldResponseNotVisible()
                    compose.onAllNodes(hasText("发送成功"), useUnmergedTree = true)
                        .fetchSemanticsNodes(atLeastOneRootRequired = false).size == 1
                }
                awaitEditorClosed()
                awaitRow(POSTED_B)
                assertOldResponseNotVisible()
                if (detail) {
                    openDialogue("b")
                    openDialogueEditor()
                    assertDraft("")
                }
                val method = if (detail) "DetailList" else "MainList"
                val expectedReads = if (detail) listOf(method to "a", "DialogList" to "a", method to "b", "DialogList" to "b")
                    else listOf(method to "a", method to "b")
                assertEquals(expectedReads, fixture.reads.toList())
            } finally {
                fixture.releaseA.countDown()
                fixture.releaseB.countDown()
                compose.activityRule.scenario.close()
            }
            assertEquals(listOf(fixture.expectedPost("a"), fixture.expectedPost("b")), fixture.posts.toList())
            assertEquals("Unexpected HTTP requests", emptyList<String>(), fixture.unexpected.toList())
        }
    }

    private fun openEntryEditor(detail: Boolean) {
        if (detail) {
            // The fixed root precedes the child in the actual thread list. The POST also verifies its ID.
            compose.onAllNodes(hasText("回复"))[0].assertIsDisplayed().performClick()
        } else {
            compose.onNode(hasContentDescription("评论")).assertIsDisplayed().performClick()
        }
        awaitEditor()
    }

    private fun saveAndReopenDialogueDraft() {
        openDialogue("a")
        openDialogueEditor()
        assertDraft("")
        compose.onNode(editor).performTextReplacement(DIALOGUE_DRAFT)
        dismissEditorByTappingBackdrop()
        closeDialogue()
        openDialogue("a")
        openDialogueEditor()
        assertDraft(DIALOGUE_DRAFT)
        dismissEditorByTappingBackdrop()
        closeDialogue()
    }

    private fun openDialogue(owner: String) {
        val action = hasText("查看对话")
        compose.onNode(hasScrollToIndexAction()).performScrollToNode(action)
        compose.onNode(action).performScrollTo().assertIsDisplayed().performClick()
        awaitRow(dialogueRow(owner))
    }

    private fun openDialogueEditor() {
        compose.onNode(hasText("回复")).assertIsDisplayed().performClick()
        awaitEditor()
    }

    private fun closeDialogue() {
        compose.onNode(hasContentDescription("关闭")).assertIsDisplayed().performClick()
        compose.onNode(hasText("对话列表")).assertDoesNotExist()
        compose.onNode(hasScrollToIndexAction()).performScrollToNode(hasText(row("a")))
        awaitRow(row("a"))
    }

    private fun dismissEditorByTappingBackdrop() = withInteractiveWindows { automation ->
        fun focusedWindow(windows: List<AccessibilityWindowInfo>) = windows.firstOrNull {
            it.type == AccessibilityWindowInfo.TYPE_APPLICATION && it.isFocused
        }
        var editorWindowId: Int? = null
        compose.waitUntil("focused editor window with visible IME", 5_000) {
            val windows = automation.windows
            editorWindowId = focusedWindow(windows)?.id
            editorWindowId != null && windows.any { it.type == AccessibilityWindowInfo.TYPE_INPUT_METHOD }
        }
        compose.openEditorPanel(compose.onNode(hasContentDescription("更多") and inDialog))
        compose.onNode(hasText("插入内容") and inDialog).assertIsDisplayed()
        compose.waitUntil("IME hidden while the editor window remains focused", 5_000) {
            val windows = automation.windows
            focusedWindow(windows)?.id == editorWindowId &&
                windows.none { it.type == AccessibilityWindowInfo.TYPE_INPUT_METHOD }
        }
        val dialog = compose.onNode(isDialog())
        val inputTop = compose.onNode(editor).fetchSemanticsNode().boundsInRoot.top
        val dialogTop = dialog.fetchSemanticsNode().boundsInRoot.top
        val backdropY = (inputTop - dialogTop) / 3f
        assertTrue("The editor must have a tappable backdrop", backdropY > 0)
        dialog.performTouchInput { click(Offset(centerX, backdropY)) }
        awaitEditorClosed()
    }

    private fun awaitEditor() {
        awaitNode(editor and isFocused())
        compose.onNode(editor).assertIsDisplayed().assertIsEnabled()
    }

    private fun awaitEditorClosed() {
        compose.waitUntil(10_000) {
            compose.onAllNodes(isDialog()).fetchSemanticsNodes(atLeastOneRootRequired = false).isEmpty()
        }
    }

    private fun assertDraft(expected: String) {
        val input = compose.onNode(editor).assertIsDisplayed().assertIsEnabled()
        assertEquals(expected, input.fetchSemanticsNode().config[SemanticsProperties.EditableText].text)
    }

    private fun awaitNode(matcher: SemanticsMatcher, useUnmergedTree: Boolean = false) {
        compose.waitUntil(10_000) {
            compose.onAllNodes(matcher, useUnmergedTree).fetchSemanticsNodes(atLeastOneRootRequired = false).size == 1
        }
    }

    private fun awaitRow(message: String) {
        awaitNode(hasText(message), useUnmergedTree = true)
        compose.onNode(hasText(message), useUnmergedTree = true).assertIsDisplayed()
    }

    private fun main(graph: AppGraph) = checkNotNull(graph.sessions.accountFor(AccountRole.MAIN)).also {
        assertTrue("The selected MAIN must be signed in", !it.needsLogin)
    }

    private fun assertOldResponseNotVisible() {
        compose.onNode(hasText(OLD_ERROR), useUnmergedTree = true).assertDoesNotExist()
        compose.onNode(hasText(POSTED_A), useUnmergedTree = true).assertDoesNotExist()
    }

    private fun assertNoOldCompletion() {
        assertOldResponseNotVisible()
        compose.onNode(hasText("发送成功"), useUnmergedTree = true).assertDoesNotExist()
    }

    private suspend fun awaitOldResponse(graph: AppGraph, detail: Boolean) = withTimeout(10_000) {
        // The old success reaches Room. The old -101 must expire the credentials that sent it.
        while (true) {
            assertNoOldCompletion()
            val handled = if (detail) graph.history.savedReplies().any {
                it["content"]?.jsonObject?.get("message")?.jsonPrimitive?.content == POSTED_A
            } else graph.sessions.accounts.value.any { it.mid == 100L && it.needsLogin }
            if (handled) break
            delay(20)
        }
    }

    private suspend fun openReplyHistory(graph: AppGraph) {
        val app = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext
        val files = temporary.root
        val context = object : ContextWrapper(app) {
            override fun getApplicationContext(): Context = this
            override fun getFilesDir() = files
            override fun getSharedPreferences(name: String, mode: Int): SharedPreferences =
                app.getSharedPreferences("${files.name}-$name", mode)
        }
        try {
            val issues = LegacyHiveMigrationCoordinator(context, graph.settings, graph.sessions, graph.history).migrate()
            assertTrue(issues.toString(), issues.isEmpty())
            assertTrue(graph.history.replyHistoryEnabled)
        } finally {
            for (name in listOf("compose-danmaku-rules", "playback-progress")) {
                app.deleteSharedPreferences("${files.name}-$name")
            }
        }
    }

    private data class Post(
        val accessKey: String?,
        val credentials: Set<String>,
        val form: Map<String, String>,
    )

    private class ReplyFixture(private val detail: Boolean) {
        val releaseA = CountDownLatch(1)
        val releaseB = CountDownLatch(1)
        val posts = CopyOnWriteArrayList<Post>()
        val reads = CopyOnWriteArrayList<Pair<String, String>>()
        val unexpected = CopyOnWriteArrayList<String>()
        private val api = "https://api.bilibili.com"
        private val grpc = "https://app.bilibili.com/bilibili.main.community.reply.v1.Reply/"

        val client = OkHttpClient.Builder().readTimeout(65, TimeUnit.SECONDS).addInterceptor { chain ->
            val request = chain.request()
            val url = request.url.toString()
            val session = request.tag(NetworkSession::class.java)
            val owner = when (session?.accessKey) {
                "fixture-a" -> "a"
                "fixture-b" -> "b"
                else -> null
            }
            when {
                url == "$api${BiliEndpoints.userInfo}" && request.method == "GET" -> {
                    val signedIn = owner != null
                    val uid = owner?.let(::mid) ?: 0
                    request.json("""{"code":0,"data":{"isLogin":$signedIn,"mid":$uid,"uname":"夹具账号$uid"}}""")
                }
                url == "$api${BiliEndpoints.userStatOwner}" && request.method == "GET" ->
                    request.json("""{"code":0,"data":{"dynamic_count":0}}""")
                owner != null && url == "$api${BiliEndpoints.replyAdd}" && request.method == "POST" ->
                    replyPost(request, owner, checkNotNull(session))
                owner != null && request.method == "POST" &&
                    (url == grpc + (if (detail) "DetailList" else "MainList") || detail && url == grpc + "DialogList") ->
                    replyPage(request, owner)
                else -> reject(request, "Unexpected endpoint or session")
            }
        }.build()

        fun mid(owner: String): Long = if (detail || owner == "a") 100 else 200

        fun expectedPost(owner: String) = Post(
            "fixture-$owner", setOf("SESSDATA=fixture-cookie-$owner", "bili_jct=fixture-csrf-$owner"),
            buildMap {
                put("oid", OID.toString())
                put("type", "1")
                put("message", if (owner == "a") DRAFT_A else DRAFT_B)
                put("csrf", "fixture-csrf-$owner")
                put("csrf_token", "fixture-csrf-$owner")
                if (detail) {
                    put("root", ROOT.toString())
                    put("parent", ROOT.toString())
                }
            },
        )

        private fun replyPost(request: Request, owner: String, session: NetworkSession): Response {
            val body = request.body as? FormBody ?: reject(request, "Expected a reply form")
            val credentials = session.cookieHeader(request.url.toString()).orEmpty().split("; ")
                .filter { it.startsWith("SESSDATA=") || it.startsWith("bili_jct=") }.toSet()
            val fields = (0 until body.size).associate { body.name(it) to body.value(it) }
            posts += Post(session.accessKey, credentials, fields)
            if (body.size != fields.size) reject(request, "Duplicate reply form fields")
            val release = if (owner == "a") releaseA else releaseB
            if (!release.await(60, TimeUnit.SECONDS)) reject(request, "Response gate timed out for account $owner")
            if (owner == "a" && !detail) return request.json("""{"code":-101,"message":"$OLD_ERROR"}""")
            val message = if (owner == "a") POSTED_A else POSTED_B
            val id = if (owner == "a") ROOT + 10 else ROOT + 11
            val root = if (detail) ROOT else 0
            return request.json("""{"code":0,"data":{"reply":{"rpid":$id,"oid":$OID,"type":1,
                "root":$root,"ctime":1700000000,"member":{"mid":${mid(owner)},"uname":"夹具账号"},
                "content":{"message":"$message"}}}}""")
        }

        private fun replyPage(request: Request, owner: String): Response {
            val method = request.url.pathSegments.last()
            val expected = when (method) {
                "MainList" -> grpcProto(1 to OID, 2 to 1, 9 to 2)
                "DetailList" -> grpcProto(1 to OID, 2 to 1, 3 to ROOT, 4 to 0, 6 to 0, 7 to 2)
                else -> grpcProto(1 to OID, 2 to 1, 3 to ROOT, 4 to DIALOGUE)
            }
            val buffer = Buffer()
            checkNotNull(request.body).writeTo(buffer)
            if (!grpcPayload(buffer.readByteArray()).contentEquals(expected)) reject(request, "Unexpected $method payload")
            if (request.header("authorization") != "identify_v1 fixture-$owner") reject(request, "Wrong gRPC authorization")
            reads += method to owner
            val end = 1 to grpcProto(4 to 1)
            val payload = when (method) {
                "MainList" -> grpcProto(end, 2 to reply(ROOT, row(owner)))
                "DetailList" -> grpcProto(end, 3 to (reply(ROOT, row(owner)) +
                    grpcProto(1 to reply(CHILD, "详情中的对话入口", ROOT, ROOT, DIALOGUE))))
                else -> grpcProto(end, 3 to reply(DIALOGUE, dialogueRow(owner), ROOT, ROOT, DIALOGUE))
            }
            return Response.Builder().request(request).protocol(Protocol.HTTP_2).code(200).message("Fixture")
                .header("grpc-status", "0").body(grpcFrame(payload).toResponseBody()).build()
        }

        private fun reply(id: Long, message: String, root: Long = 0, parent: Long = 0, dialogue: Long = 0) = grpcProto(
            2 to id, 3 to OID, 4 to 1, 5 to 98, 6 to root, 7 to parent, 8 to dialogue,
            12 to grpcProto(1 to message), 13 to grpcProto(1 to 98, 2 to "夹具评论作者"),
        )

        private fun Request.json(body: String) = Response.Builder().request(this).protocol(Protocol.HTTP_1_1)
            .code(200).message("Fixture").body(body.toResponseBody()).build()

        private fun reject(request: Request, reason: String): Nothing {
            val failure = "$reason: ${request.method} ${request.url.host}${request.url.encodedPath}"
            unexpected += failure
            throw IOException(failure)
        }
    }

    private companion object {
        const val OID = 123L
        const val ROOT = 9_007_199_254_740_993L
        const val CHILD = ROOT + 1
        const val DIALOGUE = ROOT + 2
        const val DRAFT_A = "账号 A 正文"
        const val DRAFT_B = "账号 B 正文"
        const val DIALOGUE_DRAFT = "同一代对话草稿"
        const val OLD_ERROR = "夹具旧账号已过期"
        const val POSTED_A = "夹具旧回包评论"
        const val POSTED_B = "夹具新回包评论"

        fun row(owner: String) = "夹具评论列表 $owner"
        fun dialogueRow(owner: String) = "夹具对话评论 $owner"
        fun account(mid: Int, owner: String, role: Int) = """{"$mid":{"name":"夹具账号$mid",
            "accessKey":"fixture-$owner","type":[$role],
            "cookies":{"SESSDATA":"fixture-cookie-$owner","bili_jct":"fixture-csrf-$owner"}}}"""
    }
}
