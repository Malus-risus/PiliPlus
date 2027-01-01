package com.example.piliplus

import android.util.Log
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputConnection
import androidx.activity.ComponentActivity
import androidx.compose.ui.platform.InterceptPlatformTextInput
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.style.TextDecoration
import com.example.piliplus.core.designsystem.PiliPlusTheme
import com.example.piliplus.core.network.BiliEndpoints
import com.example.piliplus.feature.browse.BrowseScreen
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.runBlocking
import okhttp3.FormBody
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class ReplyCompositionInputTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    @Test fun deletingComposingSpaceBeforeCaretRemovesEntireMentionFromReply() = deleteMention(batch = false)

    @Test fun batchedInsertionAndComposingDeletionKeepOnlyThePlainTextAndInsertion() = deleteMention(batch = true)

    private fun deleteMention(batch: Boolean) = runBlocking {
        val submissions = CopyOnWriteArrayList<FormBody>()
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            val body = when (request.url.encodedPath) {
                BiliEndpoints.replyList -> """{"code":0,"data":{"page":{"count":0},"replies":[]}}"""
                BiliEndpoints.dynMention -> """{"code":0,"data":{"groups":[{"group_name":"关注","items":[]}]}}"""
                BiliEndpoints.replyAdd -> {
                    check(request.method == "POST")
                    submissions.add(request.body as FormBody)
                    """{"code":0,"data":{}}"""
                }
                else -> error("Unexpected endpoint " + request.url.encodedPath)
            }
            Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(200).message("fixture")
                .body(body.toResponseBody()).build()
        }.build()
        withIsolatedAppGraph(client) { graph ->
            graph.sessions.importAccounts("""{"100":{"name":"测试账号","accessKey":"fixture-composition-account",
                "type":[0],"cookies":{"SESSDATA":"fixture-composition-cookie","bili_jct":"fixture-composition-csrf"}}}""")
            try {
                // The mention picker can open a second connection while the editor's is still live.
                val connections = mutableListOf<InputConnection>()
                var generation = 0
                compose.setContent {
                    PiliPlusTheme {
                        InterceptPlatformTextInput(interceptor = { request, _ ->
                            // Drive the editor's real connection from one IME. A second writer can finish composition.
                            val ime = request.createInputConnection(EditorInfo())
                            val id = ++generation
                            Log.i("EditorTouch", "input connection opened=$id")
                            connections.add(ime)
                            try { awaitCancellation() } finally {
                                connections.remove(ime)
                                Log.i("EditorTouch", "input connection closed=$id remaining=${connections.size}")
                                ime.closeConnection()
                            }
                        }) {
                            BrowseScreen("reply", mapOf("oid" to "123", "type" to "1",
                                "uploaderName" to "名字", "uploaderMid" to "42"), { _, _ -> }, graph.api,
                                currentMid = 100L, showTopBar = false, showRouteLinks = false, videoReplies = true)
                        }
                    }
                }
                val input = compose.onNode(hasSetTextAction())
                fun assertEditor(text: String, caret: Int) {
                    val config = input.assertIsFocused().fetchSemanticsNode().config
                    assertEquals(text, config[SemanticsProperties.EditableText].text)
                    assertEquals(TextRange(caret), config[SemanticsProperties.TextSelectionRange])
                }
                fun awaitConnection(prefix: String) {
                    var lastLength: Int? = null
                    try {
                        compose.waitUntil("input connection at caret ${prefix.length}", 5_000) {
                            compose.runOnUiThread {
                                val before = connections.lastOrNull()?.getTextBeforeCursor(prefix.length + 1, 0)
                                lastLength = before?.length
                                before?.toString() == prefix
                            }
                        }
                    } finally {
                        Log.i("EditorTouch", "connection generation=$generation expected=${prefix.length} observed=$lastLength")
                    }
                }

                compose.onNodeWithContentDescription("发表评论").performTouchInput { click() }
                awaitConnection("")
                input.performTextInput("前")
                compose.onNodeWithContentDescription("@").performClick()
                compose.waitUntil(5_000) { compose.onAllNodesWithText("名字").fetchSemanticsNodes().size == 1 }
                compose.tapEditorTarget(compose.onNodeWithText("名字"), withIme = false)
                compose.waitUntil("mention picker dismissed", 5_000) {
                    compose.onAllNodesWithText("名字").fetchSemanticsNodes().isEmpty()
                }
                compose.waitUntil("reply field focused after mention selection", 5_000) {
                    input.fetchSemanticsNode().config[SemanticsProperties.Focused]
                }
                assertEditor("前@名字 ", 5)
                awaitConnection("前@名字 ")
                assertEditor("前@名字 ", 5)
                input.performTextInput("后文")
                val before = "前@名字 后文"
                awaitConnection(before)
                assertEditor(before, 7)

                if (batch) {
                    compose.runOnIdle {
                        val ime = connections.last()
                        assertTrue(ime.beginBatchEdit())
                        try {
                            assertTrue(ime.commitText("!", 1))
                            assertTrue(ime.setComposingRegion(4, 5))
                            assertTrue(ime.commitText("", 1))
                        } finally {
                            ime.endBatchEdit()
                        }
                    }
                } else {
                    compose.runOnIdle { assertTrue(connections.last().setComposingRegion(4, 5)) }
                    // Observe the composing span in a rendered frame before committing the deletion.
                    compose.waitUntil("IME composing region on the trailing space", 5_000) {
                        input.fetchSemanticsNode().config[SemanticsProperties.TextCompositionRange] == TextRange(4, 5)
                    }
                    assertEditor(before, 7)
                    val layouts = mutableListOf<TextLayoutResult>()
                    input.performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(layouts) }
                    assertTrue("Expected composition on the mention's trailing space", layouts.single().layoutInput.text.spanStyles.any {
                        it.start == 4 && it.end == 5 && it.item.textDecoration == TextDecoration.Underline
                    })
                    compose.runOnIdle { assertTrue(connections.last().commitText("", 1)) }
                }
                val expected = if (batch) "前后文!" else "前后文"
                assertEditor(expected, 1)
                assertTrue(submissions.isEmpty())
                compose.onNodeWithText("发送").assertIsEnabled().performClick()
                compose.waitUntil(5_000) { submissions.isNotEmpty() }
                compose.waitUntil(5_000) { compose.onAllNodes(hasSetTextAction()).fetchSemanticsNodes().isEmpty() }
                val form = submissions.single()
                assertEquals(listOf(expected), (0 until form.size)
                    .filter { form.name(it) == "message" }.map { form.value(it) })
                assertFalse((0 until form.size).any { form.name(it) == "at_name_to_mid" })
            } finally {
                compose.activityRule.scenario.close()
            }
        }
    }
}
