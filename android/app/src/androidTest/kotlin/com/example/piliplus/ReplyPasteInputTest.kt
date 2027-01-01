package com.example.piliplus

import android.content.ClipData
import android.content.ClipboardManager
import android.util.Log
import android.view.accessibility.AccessibilityWindowInfo
import androidx.activity.ComponentActivity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.junit4.ComposeTestRule
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.text.TextRange
import com.example.piliplus.core.data.grpcFrame
import com.example.piliplus.core.data.grpcPayload
import com.example.piliplus.core.data.grpcProto
import com.example.piliplus.core.designsystem.PiliPlusTheme
import com.example.piliplus.core.network.BiliEndpoints
import com.example.piliplus.core.network.NetworkSession
import com.example.piliplus.feature.browse.BrowseScreen
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.runBlocking
import okhttp3.FormBody
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

internal fun ComposeTestRule.chooseReplyMention(name: String) {
    withInteractiveWindows { automation ->
        fun List<AccessibilityWindowInfo>.keyboardVisible() = any { it.type == AccessibilityWindowInfo.TYPE_INPUT_METHOD }
        fun List<AccessibilityWindowInfo>.focusedAppId() =
            firstOrNull { it.type == AccessibilityWindowInfo.TYPE_APPLICATION && it.isFocused }?.id
        waitUntil("editor IME before mention", 5_000) { automation.windows.keyboardVisible() }
        val editorWindowId = automation.windows.focusedAppId()
        var clickReturned = false
        var rows: Int? = null
        try {
            onNodeWithContentDescription("@").performClick()
            clickReturned = true
            // The row moves while the editor IME withdraws under the sheet.
            waitUntil("mention picker without editor IME", 5_000) {
                rows = onAllNodesWithText(name).fetchSemanticsNodes().size
                rows == 1 && !automation.windows.keyboardVisible()
            }
        } catch (failure: Throwable) {
            runCatching {
                val windows = automation.windows
                val focused = windows.focusedAppId()
                val editorFocused = if (focused == null || editorWindowId == null) null else focused == editorWindowId
                val sheet = runCatching {
                    onAllNodesWithText("输入你想@的人", useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()
                }.getOrNull()
                Log.i("EditorTouch", "mention clickReturned=$clickReturned sheet=$sheet rows=$rows " +
                    "ime=${windows.keyboardVisible()} editorFocused=$editorFocused")
            }
            throw failure
        }
    }
    onNodeWithText(name).assertIsDisplayed().performClick()
    waitUntil("mention picker dismissed", 5_000) { onAllNodesWithText(name).fetchSemanticsNodes().isEmpty() }
}

class ReplyPasteInputTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    @Test fun pastingIdenticalTitleDropsOnlyTheUrl() = submitReply(pasteTitle = true, pasteMention = false)

    @Test fun pastingIdenticalMentionDropsOnlyTheMid() = submitReply(pasteTitle = false, pasteMention = true)

    @Test fun pastingBothAsPlainTextDropsTheUrlAndMid() = submitReply(pasteTitle = true, pasteMention = true)

    @Test fun collapsingBothSelectionsWithoutPasteKeepsTheUrlAndMid() = submitReply(pasteTitle = false, pasteMention = false)

    private fun submitReply(pasteTitle: Boolean, pasteMention: Boolean) = runBlocking {
        val url = "https://www.bilibili.com/video/av456"
        val submissions = CopyOnWriteArrayList<FormBody>()
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            val response = Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(200).message("fixture")
            val body = when (request.url.encodedPath) {
                BiliEndpoints.replyList -> """{"code":0,"data":{"page":{"count":0},"replies":[]}}"""
                "/bilibili.main.community.reply.v1.Reply/SearchItem" -> {
                    check(request.method == "POST")
                    val frame = Buffer().also { checkNotNull(request.body).writeTo(it) }
                    val payload = grpcPayload(frame.readByteArray())
                    fun search(kind: Int) = grpcProto(1 to grpcProto(1 to 1, 2 to kind), 2 to 123, 3 to 1, 4 to "")
                    val result = when {
                        payload.contentEquals(search(2)) -> {
                            val video = grpcProto(2 to grpcProto(1 to "标题"))
                            grpcProto(2 to grpcProto(1 to url, 3 to video))
                        }
                        payload.contentEquals(search(3)) -> byteArrayOf()
                        else -> error("Unexpected SearchItem request")
                    }
                    return@addInterceptor response.header("grpc-status", "0").body(grpcFrame(result).toResponseBody()).build()
                }
                BiliEndpoints.dynMention -> """{"code":0,"data":{"groups":[{"group_name":"关注","items":[]}]}}"""
                BiliEndpoints.replyAdd -> {
                    check(request.method == "POST")
                    check(request.tag(NetworkSession::class.java)?.accessKey == "fixture-paste-account")
                    submissions.add(request.body as FormBody)
                    """{"code":0,"data":{}}"""
                }
                else -> error("Unexpected endpoint " + request.url.encodedPath)
            }
            response.body(body.toResponseBody()).build()
        }.build()
        withIsolatedAppGraph(client) { graph ->
            graph.sessions.importAccounts("""{"100":{"name":"测试账号","accessKey":"fixture-paste-account",
                "type":[0],"cookies":{"SESSDATA":"fixture-paste-cookie","bili_jct":"fixture-paste-csrf"}}}""")
            val activity = compose.activity
            val clipboard = compose.runOnUiThread { checkNotNull(activity.getSystemService(ClipboardManager::class.java)) }
            val baseline = ClipData.newPlainText("reply paste test", "")
            try {
                compose.setContent {
                    PiliPlusTheme {
                        BrowseScreen("reply", mapOf("oid" to "123", "type" to "1",
                            "uploaderName" to "名字", "uploaderMid" to "42"), { _, _ -> }, graph.api,
                            currentMid = 100L, showTopBar = false, showRouteLinks = false, videoReplies = true,
                            searchSettings = graph.settings)
                    }
                }
                val input = compose.onNode(hasSetTextAction())
                fun assertEditor(text: String, selection: TextRange = TextRange(text.length)) {
                    val config = input.assertIsFocused().fetchSemanticsNode().config
                    assertEquals(text, config[SemanticsProperties.EditableText].text)
                    assertEquals(selection, config[SemanticsProperties.TextSelectionRange])
                }
                var editorWindowId: Int? = null
                fun awaitEditor(text: String) {
                    compose.waitUntil("picker closed and draft inserted: $text", 5_000) {
                        compose.onAllNodes(hasSetTextAction()).fetchSemanticsNodes()
                            .singleOrNull()?.config?.get(SemanticsProperties.EditableText)?.text == text
                    }
                    compose.waitUntil("reply editor focused after insertion: $text", 5_000) {
                        compose.onAllNodes(hasSetTextAction() and isFocused()).fetchSemanticsNodes().size == 1
                    }
                    // Semantics input can run before the picker returns the IME to the reply dialog.
                    withInteractiveWindows { automation ->
                        compose.waitUntil("reply window and IME ready for input: $text", 5_000) {
                            val windows = automation.windows
                            val focused = windows.firstOrNull {
                                it.type == AccessibilityWindowInfo.TYPE_APPLICATION && it.isFocused
                            } ?: return@waitUntil false
                            if (windows.none { it.type == AccessibilityWindowInfo.TYPE_INPUT_METHOD }) return@waitUntil false
                            if (editorWindowId == null) editorWindowId = focused.id
                            focused.id == editorWindowId
                        }
                    }
                }

                compose.onNodeWithContentDescription("发表评论").performTouchInput { click() }
                awaitEditor("")
                if (pasteTitle || pasteMention) compose.runOnIdle { clipboard.setPrimaryClip(baseline) }
                input.performTextInput("前")
                compose.openEditorPanel(compose.onNodeWithContentDescription("更多"))
                compose.onNodeWithText("插入内容").performClick()
                compose.waitUntil(10_000) { compose.onAllNodesWithText("标题").fetchSemanticsNodes().size == 1 }
                compose.onNodeWithText("标题").assertIsDisplayed().performClick()
                awaitEditor("前标题 ")
                assertEditor("前标题 ")
                input.performTextInput("中")
                assertEditor("前标题 中")
                compose.chooseReplyMention("名字")
                awaitEditor("前标题 中@名字 ")
                assertEditor("前标题 中@名字 ")
                input.performTextInput("后")
                val text = "前标题 中@名字 后"
                assertEditor(text)

                fun selectOrPaste(block: String, paste: Boolean) {
                    val start = text.indexOf(block)
                    val end = start + block.length
                    input.performSemanticsAction(SemanticsActions.SetSelection) { assertTrue(it(start, end, true)) }
                    assertEditor(text, TextRange(start, end))
                    if (paste) {
                        compose.runOnIdle {
                            clipboard.setPrimaryClip(ClipData.newPlainText("reply paste test", block))
                            check(clipboard.primaryClip?.getItemAt(0)?.text?.toString() == block)
                        }
                        input.performSemanticsAction(SemanticsActions.PasteText) { assertTrue(it()) }
                        compose.waitUntil(5_000) {
                            input.fetchSemanticsNode().config[SemanticsProperties.TextSelectionRange] == TextRange(end)
                        }
                    } else {
                        input.performSemanticsAction(SemanticsActions.SetSelection) { assertTrue(it(end, end, true)) }
                    }
                    assertEditor(text, TextRange(end))
                }
                selectOrPaste("标题 ", pasteTitle)
                selectOrPaste("@名字 ", pasteMention)
                assertTrue(submissions.isEmpty())
                compose.onNodeWithText("发送").assertIsEnabled().performClick()
                compose.waitUntil(5_000) { submissions.isNotEmpty() }
                compose.waitUntil(5_000) { compose.onAllNodes(hasSetTextAction()).fetchSemanticsNodes().isEmpty() }
                val form = submissions.single()
                fun values(name: String) = (0 until form.size).filter { form.name(it) == name }.map { form.value(it) }
                assertEquals(listOf(if (pasteTitle) text else "前$url 中@名字 后"), values("message"))
                assertEquals(if (pasteMention) emptyList<String>() else listOf("""{"名字":42}"""), values("at_name_to_mid"))
            } finally {
                if (pasteTitle || pasteMention) compose.runOnUiThread { clipboard.setPrimaryClip(baseline) }
                compose.activityRule.scenario.close()
            }
        }
    }
}
