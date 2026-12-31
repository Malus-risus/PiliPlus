package com.example.piliplus

import android.content.ClipData
import android.content.ClipboardManager
import android.view.accessibility.AccessibilityWindowInfo
import androidx.activity.ComponentActivity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextRange
import com.example.piliplus.core.designsystem.PiliPlusTheme
import com.example.piliplus.core.network.BiliEndpoints
import com.example.piliplus.core.network.NetworkSession
import com.example.piliplus.feature.browse.BrowseScreen
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import okhttp3.FormBody
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class ReplyClipboardTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    @Test fun copyPastesEmoteNameAsTextAndPreservesBothOriginalMentions() = submitAfterPaste(cut = false)

    @Test fun cutPastesEmoteNameAsTextAndKeepsOnlyTheUncutMention() = submitAfterPaste(cut = true)

    private fun submitAfterPaste(cut: Boolean) = runBlocking {
        val image = "android.resource://${BuildConfig.APPLICATION_ID}/${R.drawable.mine_noface}"
        val submissions = CopyOnWriteArrayList<FormBody>()
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            val body = when (request.url.encodedPath) {
                BiliEndpoints.replyList -> """{"code":0,"data":{"page":{"count":0},"replies":[]}}"""
                BiliEndpoints.myEmote -> """{"code":0,"data":{"packages":[
                    {"type":1,"url":"$image","emote":[{"text":"[名字]","url":"$image","meta":{"size":1}}]},
                    {"type":4,"url":"$image","emote":[{"text":"[笑]"}]}]}}"""
                BiliEndpoints.dynMention -> """{"code":0,"data":{"groups":[{"group_name":"关注",
                    "items":[{"uid":73,"name":"保留"}]}]}}"""
                BiliEndpoints.replyAdd -> {
                    check(request.method == "POST")
                    check(request.tag(NetworkSession::class.java)?.accessKey == "fixture-clipboard-account")
                    submissions.add(request.body as FormBody)
                    """{"code":0,"data":{}}"""
                }
                else -> error("Unexpected endpoint " + request.url.encodedPath)
            }
            Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(200).message("fixture")
                .body(body.toResponseBody()).build()
        }.build()
        withIsolatedAppGraph(client) { graph ->
            graph.sessions.importAccounts("""{"100":{"name":"测试账号","accessKey":"fixture-clipboard-account",
                "type":[0],"cookies":{"SESSDATA":"fixture-clipboard-cookie","bili_jct":"fixture-clipboard-csrf"}}}""")
            val activity = compose.activity
            val clipboard = compose.runOnUiThread { checkNotNull(activity.getSystemService(ClipboardManager::class.java)) }
            val baseline = ClipData.newPlainText("reply clipboard test", "")
            try {
                compose.runOnUiThread { clipboard.setPrimaryClip(baseline) }
                compose.setContent {
                    PiliPlusTheme {
                        BrowseScreen("reply", mapOf("oid" to "123", "type" to "1",
                            "uploaderName" to "作者", "uploaderMid" to "42"), { _, _ -> }, graph.api,
                            currentMid = 100L, showTopBar = false, showRouteLinks = false, videoReplies = true)
                    }
                }
                val input = compose.onNode(hasSetTextAction())
                fun assertDraft(raw: String, selection: TextRange = TextRange(raw.length)) {
                    val config = input.assertIsFocused().fetchSemanticsNode().config
                    assertEquals(raw, config[SemanticsProperties.InputText].text)
                    assertEquals(raw.replace('\uFFFC', '\u2003'), config[SemanticsProperties.EditableText].text)
                    assertEquals(selection, config[SemanticsProperties.TextSelectionRange])
                }
                fun awaitDraft(raw: String) {
                    compose.waitUntil("reply draft inserted", 5_000) {
                        compose.onAllNodes(hasSetTextAction()).fetchSemanticsNodes()
                            .singleOrNull()?.config?.get(SemanticsProperties.InputText)?.text == raw
                    }
                    compose.waitUntil("reply editor focused", 5_000) {
                        compose.onAllNodes(hasSetTextAction() and isFocused()).fetchSemanticsNodes().size == 1
                    }
                    assertDraft(raw)
                }
                fun mention(name: String, expected: String) {
                    compose.chooseReplyMention(name)
                    awaitDraft(expected)
                    // Semantics input can edit the draft before the picker returns the IME to the editor.
                    withInteractiveWindows { automation ->
                        compose.waitUntil("editor window and IME restored after @$name", 5_000) {
                            val windows = automation.windows
                            windows.any { it.type == AccessibilityWindowInfo.TYPE_APPLICATION && it.isFocused } &&
                                windows.any { it.type == AccessibilityWindowInfo.TYPE_INPUT_METHOD }
                        }
                    }
                }

                compose.onNodeWithContentDescription("发表评论").performTouchInput { click() }
                awaitDraft("")
                input.performTextInput("前Left")
                compose.openEditorPanel(compose.onNodeWithContentDescription("表情"))
                val tile = hasContentDescription("[名字]") and hasClickAction()
                compose.waitUntil(5_000) { compose.onAllNodes(tile).fetchSemanticsNodes().size == 1 }
                compose.onNode(tile).performClick()
                compose.onNodeWithContentDescription("表情包 2").performClick()
                compose.onNodeWithText("[笑]").performClick()
                compose.onNodeWithContentDescription("输入").performClick()
                awaitDraft("前Left\uFFFC[笑]")
                input.performTextInput("右")
                awaitDraft("前Left\uFFFC[笑]右")
                val selected = "Left\uFFFC[笑]右@作者 "
                val plain = "Left[名字][笑]右@作者 "
                val range = TextRange(1, 1 + selected.length)
                mention("作者", "前$selected")
                input.performTextInput("中")
                awaitDraft("前${selected}中")
                mention("保留", "前${selected}中@保留 ")
                input.performTextInput("尾")
                val original = "前${selected}中@保留 尾"
                assertDraft(original)
                val emote = compose.onNodeWithContentDescription("[名字]", useUnmergedTree = true)
                emote.assertIsDisplayed()

                val layouts = mutableListOf<TextLayoutResult>()
                input.performSemanticsAction(SemanticsActions.GetTextLayoutResult) { assertTrue(it(layouts)) }
                val word = layouts.single().getBoundingBox(original.indexOf('e')).center
                withInteractiveWindows { automation ->
                    compose.waitUntil(5_000) { automation.windows.any { it.type == AccessibilityWindowInfo.TYPE_INPUT_METHOD } }
                    input.performTouchInput { longClick(word) }
                }
                assertTrue(!input.fetchSemanticsNode().config[SemanticsProperties.TextSelectionRange].collapsed)
                input.performSemanticsAction(SemanticsActions.SetSelection) { assertTrue(it(range.start, range.end, true)) }
                assertDraft(original, range)
                val action = if (cut) SemanticsActions.CutText else SemanticsActions.CopyText
                input.performSemanticsAction(action) { assertTrue(it()) }
                compose.waitUntil(5_000) {
                    compose.runOnUiThread { clipboard.primaryClip?.getItemAt(0)?.text?.isNotEmpty() == true }
                }
                compose.runOnUiThread {
                    val clip = checkNotNull(clipboard.primaryClip)
                    assertEquals(1, clip.itemCount)
                    val copied = clip.getItemAt(0).text.toString()
                    assertTrue("Clipboard contains a raw image placeholder", '\uFFFC' !in copied)
                    assertTrue("Clipboard contains the em space used for layout", '\u2003' !in copied)
                    assertTrue("Clipboard must contain the image name and adjacent display text", copied == plain)
                }
                val remaining = if (cut) "前中@保留 尾" else original
                assertDraft(remaining, TextRange(if (cut) range.start else range.end))
                if (cut) emote.assertDoesNotExist() else emote.assertIsDisplayed()

                // Paste before the final character so the mention's trailing space is observable in the POST.
                val caret = remaining.lastIndex
                input.performSemanticsAction(SemanticsActions.SetSelection) { assertTrue(it(caret, caret, true)) }
                assertDraft(remaining, TextRange(caret))
                input.performSemanticsAction(SemanticsActions.PasteText) { assertTrue(it()) }
                val pasted = remaining.dropLast(1) + plain + "尾"
                compose.waitUntil(5_000) { input.fetchSemanticsNode().config[SemanticsProperties.InputText].text == pasted }
                assertDraft(pasted, TextRange(caret + plain.length))
                assertTrue(submissions.isEmpty())
                compose.onNodeWithText("发送").assertIsEnabled().performClick()
                compose.waitUntil(5_000) { submissions.isNotEmpty() }
                compose.waitUntil(5_000) { compose.onAllNodes(hasSetTextAction()).fetchSemanticsNodes().isEmpty() }
                val form = submissions.single()
                fun field(name: String) = form.value((0 until form.size).single { form.name(it) == name })
                assertEquals(pasted.replace("\uFFFC", "[名字]"), field("message"))
                val mentions = if (cut) """{"保留":73}""" else """{"作者":42,"保留":73}"""
                assertEquals(Json.parseToJsonElement(mentions), Json.parseToJsonElement(field("at_name_to_mid")))
            } finally {
                compose.runOnUiThread { clipboard.setPrimaryClip(baseline) }
                compose.activityRule.scenario.close()
            }
        }
    }
}
