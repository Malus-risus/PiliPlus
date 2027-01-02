package com.example.piliplus

import android.graphics.Bitmap
import android.view.KeyEvent
import android.view.accessibility.AccessibilityWindowInfo
import androidx.activity.ComponentActivity
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.test.ComposeTimeoutException
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsNotFocused
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.performTouchInput
import androidx.lifecycle.Lifecycle
import androidx.test.platform.app.InstrumentationRegistry
import com.example.piliplus.core.designsystem.PiliPlusTheme
import com.example.piliplus.core.network.BiliApiClient
import com.example.piliplus.core.network.BiliEndpoints
import com.example.piliplus.feature.browse.BrowseDataSource
import com.example.piliplus.feature.browse.BrowseItem
import com.example.piliplus.feature.browse.BrowseKind
import com.example.piliplus.feature.browse.BrowsePage
import com.example.piliplus.feature.browse.BrowseRequest
import com.example.piliplus.feature.browse.BrowseScreen
import java.io.File
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import okhttp3.OkHttpClient
import okhttp3.FormBody
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Rule
import org.junit.Test

class MainReplyScreenTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    private var destination: Pair<String, Map<String, String>>? = null

    private fun show(
        args: Map<String, String> = emptyMap(),
        videoReplies: Boolean = false,
        frame: (suspend () -> Bitmap?)? = null,
        api: BiliApiClient = BiliApiClient(),
        pageFor: suspend (BrowseRequest) -> BrowsePage,
    ) {
        val source = object : BrowseDataSource {
            override val capabilities = if (frame != null) setOf("sendReply") else emptySet()
            override suspend fun load(request: BrowseRequest) = pageFor(request)
        }
        compose.setContent {
            PiliPlusTheme {
                BrowseScreen(
                    "reply", args, { route, values -> destination = route to values }, api,
                    currentMid = 9_007_199_254_740_993L, dataSource = source,
                    showTopBar = false, showRouteLinks = false, videoReplies = videoReplies, videoFrame = frame,
                )
            }
        }
    }

    @Test fun touchingReplyInputClosesMoreAndEmotesAndKeepsTheKeyboardOnResume() {
        val emoteRequests = AtomicInteger()
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            check(request.url.encodedPath == BiliEndpoints.myEmote)
            emoteRequests.incrementAndGet()
            val body = """{"code":0,"data":{"packages":[{"type":4,"emote":[{"text":"夹具表情"}]}]}}"""
            Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(200).message("fixture")
                .body(body.toResponseBody()).build()
        }.build()
        show(mapOf("oid" to "123", "type" to "1"), videoReplies = true,
            frame = { error("No capture requested") }, api = BiliApiClient(client = client)) { BrowsePage(emptyList()) }
        compose.onNodeWithContentDescription("发表评论").performTouchInput { click() }
        awaitKeyboard(true)
        val input = compose.onNode(hasSetTextAction())
        val scenario = compose.activityRule.scenario
        var expected = "保留草稿"
        input.performTextReplacement(expected)

        for ((button, panelItem) in listOf("更多" to "视频截图", "表情" to "夹具表情")) {
            compose.openEditorPanel(compose.onNodeWithContentDescription(button))
            compose.waitUntil(5_000) { compose.onAllNodesWithText(panelItem).fetchSemanticsNodes().isNotEmpty() }
            awaitKeyboard(false)
            input.assertIsNotFocused()
            if (button == "更多") {
                val backToInput = compose.onNodeWithContentDescription("输入")
                backToInput.assertIsFocused()
                compose.tapEditorTarget(compose.onNodeWithContentDescription("表情"), withIme = false)
                try {
                    compose.waitUntil(5_000) { compose.onAllNodesWithText("夹具表情").fetchSemanticsNodes().isNotEmpty() }
                } catch (timeout: ComposeTimeoutException) {
                    val nodes = compose.onAllNodes(hasAnyAncestor(isDialog())).fetchSemanticsNodes(atLeastOneRootRequired = false)
                    val toolbar = listOf("输入", "更多", "表情").filter { hasContentDescription(it).matchesAny(nodes) }
                    val progress = SemanticsMatcher.keyIsDefined(SemanticsProperties.ProgressBarRangeInfo)
                    throw AssertionError(
                        "More to emote fixture timed out, toolbar=$toolbar, screenshot=${hasText(panelItem).matchesAny(nodes)}, " +
                            "fieldFocused=${(hasSetTextAction() and isFocused()).matchesAny(nodes)}, " +
                            "returnFocused=${(hasContentDescription("输入") and isFocused()).matchesAny(nodes)}, " +
                            "myEmoteRequests=${emoteRequests.get()}, loading=${progress.matchesAny(nodes)}, " +
                            "packagesLoaded=${hasContentDescription("表情设置").matchesAny(nodes)}",
                        timeout,
                    )
                }
                awaitKeyboard(false)
                backToInput.assertIsFocused()
                input.assertIsNotFocused().assertTextEquals(expected)
                scenario.moveToState(Lifecycle.State.CREATED)
                scenario.moveToState(Lifecycle.State.RESUMED)
                compose.onNodeWithText("夹具表情").assertIsDisplayed()
                backToInput.assertIsDisplayed().assertIsEnabled()
                awaitKeyboard(false)
                input.assertIsNotFocused().assertTextEquals(expected)
                compose.tapEditorTarget(compose.onNodeWithContentDescription("更多"), withIme = false)
                compose.onNodeWithText(panelItem).assertIsDisplayed()
                awaitKeyboard(false)
                backToInput.assertIsFocused()
                input.assertIsNotFocused().assertTextEquals(expected)
            }
            val layouts = mutableListOf<TextLayoutResult>()
            input.performSemanticsAction(SemanticsActions.GetTextLayoutResult) { getLayout -> getLayout(layouts) }
            val cursor = layouts.single().getCursorRect(2).center
            input.performTouchInput { click(cursor) }
            compose.onNodeWithText(panelItem).assertDoesNotExist()
            input.assertIsFocused().assertTextEquals(expected)
            compose.onNodeWithText("发送").assertIsEnabled()
            awaitKeyboard(true)
            input.performTextInput("新")
            expected = expected.substring(0, 2) + "新" + expected.substring(2)
            input.assertTextEquals(expected)

            scenario.moveToState(Lifecycle.State.CREATED)
            awaitKeyboard(false)
            scenario.moveToState(Lifecycle.State.RESUMED)
            awaitKeyboard(true)
            input.assertIsFocused().assertTextEquals(expected)
            compose.onNodeWithText(panelItem).assertDoesNotExist()
        }
    }

    @Test fun panelTextEmoteDeletesAsAUnitAndSendsTheOriginalText() = runBlocking {
        val submissions = CopyOnWriteArrayList<FormBody>()
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            val body = when (request.url.encodedPath) {
                BiliEndpoints.replyList -> """{"code":0,"data":{"page":{"count":0},"replies":[]}}"""
                BiliEndpoints.myEmote -> """{"code":0,"data":{"packages":[{"type":4,"emote":[{"text":"[笑]"}]}]}}"""
                BiliEndpoints.replyAdd -> {
                    submissions.add(request.body as FormBody)
                    """{"code":0,"data":{}}"""
                }
                else -> error("Unexpected endpoint " + request.url.encodedPath)
            }
            Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(200).message("fixture")
                .body(body.toResponseBody()).build()
        }.build()
        withIsolatedAppGraph(client) { graph ->
            graph.sessions.importAccounts("""{"100":{"name":"测试账号","accessKey":"fixture-emote-account",
                "type":[0],"cookies":{"SESSDATA":"fixture-emote-cookie","bili_jct":"fixture-emote-csrf"}}}""")
            try {
                compose.setContent {
                    PiliPlusTheme {
                        BrowseScreen("reply", mapOf("oid" to "123", "type" to "1"), { _, _ -> }, graph.api,
                            currentMid = 100L, showTopBar = false, showRouteLinks = false, videoReplies = true)
                    }
                }
                compose.onNodeWithContentDescription("发表评论").performTouchInput { click() }
                awaitKeyboard(true)
                val input = compose.onNode(hasSetTextAction())
                val send = compose.onNodeWithText("发送")
                val panelEmote = hasText("[笑]") and !hasSetTextAction()
                fun insertPanelEmote() {
                    compose.openEditorPanel(compose.onNodeWithContentDescription("表情"))
                    awaitKeyboard(false)
                    compose.waitUntil(5_000) {
                        compose.onAllNodes(panelEmote, useUnmergedTree = true).fetchSemanticsNodes().size == 1
                    }
                    compose.onNode(panelEmote, useUnmergedTree = true).performTouchInput { click() }
                    compose.onNodeWithContentDescription("输入").performClick()
                    awaitKeyboard(true)
                    input.assertIsFocused()
                }
                fun backspace() {
                    InstrumentationRegistry.getInstrumentation().sendKeyDownUpSync(KeyEvent.KEYCODE_DEL)
                }

                insertPanelEmote()
                input.assertTextEquals("[笑]")
                send.assertIsEnabled()
                backspace()
                val emptiedInput = input.fetchSemanticsNode().config
                assertEquals("", emptiedInput[SemanticsProperties.EditableText].text)
                assertEquals(TextRange(0), emptiedInput[SemanticsProperties.TextSelectionRange])
                send.assertIsNotEnabled()
                assertEquals(0, submissions.size)

                input.performTextInput("[笑]")
                insertPanelEmote()
                input.assertTextEquals("[笑][笑]")
                backspace()
                input.assertTextEquals("[笑]")
                insertPanelEmote()
                input.assertTextEquals("[笑][笑]")
                send.performClick()
                compose.waitUntil(5_000) { submissions.isNotEmpty() }
                val form = submissions.single()
                assertEquals(listOf("[笑][笑]"), (0 until form.size)
                    .filter { form.name(it) == "message" }.map { form.value(it) })
                assertFalse((0 until form.size).any { form.name(it) == "at_name_to_mid" })
            } finally {
                compose.activityRule.scenario.close()
            }
        }
    }

    private fun awaitKeyboard(visible: Boolean) = withInteractiveWindows { automation ->
        compose.waitUntil(timeoutMillis = 5_000) {
            automation.windows.any { it.type == AccessibilityWindowInfo.TYPE_INPUT_METHOD } == visible
        }
    }

    private fun openAndCloseScreenshot() {
        // Tap exposed image pixels, away from both buttons overlaid on the right.
        compose.onNodeWithContentDescription("已选图片 1").performTouchInput {
            click(Offset(width / 8f, height * .96f))
        }
        compose.onNodeWithText("1/1").assertIsDisplayed()
        compose.onNodeWithContentDescription("图片 1/1").assertIsDisplayed().performClick()
        compose.onNodeWithText("1/1").assertDoesNotExist()
    }

    @Test fun resumingRestoresTheReplyKeyboardOnlyWhenItsPanelIsSelected() {
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            check(chain.request().url.encodedPath == BiliEndpoints.dynMention)
            val body = """{"code":0,"data":{"groups":[{"group_name":"关注","items":[{"uid":"42","name":"名字"}]}]}}"""
            Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).code(200).message("fixture")
                .body(body.toResponseBody()).build()
        }.build()
        show(mapOf("oid" to "123", "type" to "1"), videoReplies = true,
            frame = { error("No capture requested") }, api = BiliApiClient(client = client)) { BrowsePage(emptyList()) }
        compose.onNodeWithContentDescription("发表评论").performTouchInput { click() }
        awaitKeyboard(true)
        val input = compose.onNode(hasSetTextAction())
        input.performTextReplacement("恢复输入")
        val scenario = compose.activityRule.scenario
        scenario.moveToState(Lifecycle.State.CREATED)
        awaitKeyboard(false)
        scenario.moveToState(Lifecycle.State.RESUMED)
        awaitKeyboard(true)
        compose.onNode(hasSetTextAction() and isFocused()).assertTextEquals("恢复输入")
        compose.onNodeWithText("发送").assertIsEnabled()

        compose.openEditorPanel(compose.onNodeWithContentDescription("更多"))
        awaitKeyboard(false)
        scenario.moveToState(Lifecycle.State.CREATED)
        scenario.moveToState(Lifecycle.State.RESUMED)
        compose.onNodeWithText("视频截图").assertIsDisplayed()
        input.assertIsNotFocused().assertTextEquals("恢复输入")
        awaitKeyboard(false)
        compose.onNodeWithContentDescription("输入").performClick()
        awaitKeyboard(true)
        compose.onNode(hasSetTextAction() and isFocused()).assertTextEquals("恢复输入")
        compose.onNodeWithText("发送").assertIsEnabled()

        compose.openEditorPanel(compose.onNodeWithContentDescription("更多"))
        for (choose in listOf(false, true)) {
            compose.tapEditorTarget(compose.onNodeWithContentDescription("@"), withIme = false)
            compose.waitUntil(5_000) { compose.onAllNodesWithText("名字").fetchSemanticsNodes().size == 1 }
            if (choose) compose.tapEditorTarget(compose.onNodeWithText("名字"), withIme = false)
            else InstrumentationRegistry.getInstrumentation().sendKeyDownUpSync(KeyEvent.KEYCODE_BACK)
            compose.waitUntil(5_000) { compose.onAllNodesWithText("名字").fetchSemanticsNodes().isEmpty() }
            compose.onNodeWithText("视频截图").assertIsDisplayed()
            awaitKeyboard(false)
            input.assertIsNotFocused().assertTextEquals(if (choose) "恢复输入@名字 " else "恢复输入")
        }
    }

    @Test fun framePreviewKeepsDraftAndOnlyTextEnablesSend() {
        val cache = File(InstrumentationRegistry.getInstrumentation().targetContext.cacheDir, "browse-covers")
        val existing = cache.listFiles().orEmpty().toSet()
        val captured = AtomicInteger()
        show(mapOf("oid" to "123", "type" to "1"), videoReplies = true,
            frame = { Bitmap.createBitmap(80, 60, Bitmap.Config.ARGB_8888).also { captured.incrementAndGet() } }
        ) { BrowsePage(emptyList()) }
        compose.onNodeWithContentDescription("发表评论").performTouchInput { click() }
        compose.waitUntil(timeoutMillis = 5_000) {
            compose.onAllNodes(hasSetTextAction() and isFocused()).fetchSemanticsNodes().size == 1
        }
        awaitKeyboard(true)
        compose.onNodeWithText("发送").assertIsNotEnabled()
        compose.openEditorPanel(compose.onNodeWithContentDescription("更多"))
        awaitKeyboard(false)
        compose.onNodeWithText("视频截图").performClick()
        try {
            compose.waitUntil(timeoutMillis = 5_000) {
                compose.onAllNodesWithContentDescription("已选图片 1").fetchSemanticsNodes().isNotEmpty()
            }
        } catch (timeout: ComposeTimeoutException) {
            val newFileSizes = cache.listFiles().orEmpty()
                .filter { it !in existing && it.name.startsWith("reply-") }.map { it.length() }
            throw AssertionError("Screenshot bitmap count=${captured.get()}, current new cache file sizes=$newFileSizes", timeout)
        }
        assertEquals(1, captured.get())
        val screenshot = cache.listFiles().orEmpty().single { it !in existing && it.name.startsWith("reply-") }
        compose.onNodeWithText("发送").assertIsNotEnabled()
        openAndCloseScreenshot()
        compose.onNodeWithText("发送").assertIsNotEnabled()
        compose.onNodeWithContentDescription("输入").performClick()
        awaitKeyboard(true)
        val input = compose.onNode(hasSetTextAction())
        input.performTextReplacement("  ")
        compose.onNodeWithText("发送").assertIsNotEnabled()
        input.performTextReplacement("保留草稿")
        compose.onNodeWithText("发送").assertIsEnabled()
        compose.openEditorPanel(compose.onNodeWithContentDescription("更多"))
        awaitKeyboard(false)
        openAndCloseScreenshot()
        input.assertTextEquals("保留草稿")
        compose.onNodeWithText("发送").assertIsEnabled()
        compose.onNodeWithContentDescription("输入").performClick()
        awaitKeyboard(true)
        input.performTextReplacement("")
        compose.onNodeWithContentDescription("已选图片 1").assertExists()
        compose.onNodeWithText("发送").assertIsNotEnabled()
        compose.onNodeWithContentDescription("删除图片 1").performClick()
        compose.onNodeWithContentDescription("已选图片 1").assertDoesNotExist()
        assertFalse(screenshot.exists())
        compose.onNodeWithText("发送").assertIsNotEnabled()
    }

    @Test fun curatedRepliesShowCountWithoutInteractiveSort() {
        val requests = mutableListOf<BrowseRequest>()
        show { request ->
            requests += request
            BrowsePage(
                listOf(BrowseItem("9007199254740993", "精选根评论", kind = BrowseKind.Reply)),
                totalResults = 2, replyTitle = "精选评论", replySort = 1,
            )
        }

        compose.onNodeWithText("2条回复").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("精选根评论").assertIsDisplayed()
        compose.onNodeWithText("精选").assertIsNotEnabled()
        compose.runOnIdle {
            assertEquals(1, requests.size)
            assertEquals("1", requests.single().filters["sort"])
        }
    }

    @Test fun foldedRepliesWaitForTapAndConsumeFoldCursor() {
        val requests = mutableListOf<BrowseRequest>()
        show { request ->
            requests += request
            if (request.cursor.isEmpty()) BrowsePage(
                listOf(BrowseItem("41", "折叠根评论", kind = BrowseKind.Reply)),
                cursor = mapOf("nextOffset" to "9007199254740993"),
                foldToken = "fold-token", foldText = "查看折叠评论",
            ) else BrowsePage(emptyList())
        }

        compose.onNodeWithText("折叠根评论").assertIsDisplayed()
        compose.onNodeWithText("查看折叠评论").performScrollTo().assertIsDisplayed()
        compose.runOnIdle { assertEquals(1, requests.size) }
        compose.onNodeWithText("查看折叠评论").performClick()
        compose.runOnIdle {
            assertEquals(2, requests.size)
            assertEquals(mapOf("fold" to "fold-token"), requests.last().cursor)
        }
        compose.onNodeWithText("查看折叠评论").assertDoesNotExist()
    }

    @Test fun childReplyPreviewOpensDetailWithExactLargeIds() {
        val root = "9007199254740993"
        val child = "9007199254740997"
        val args = mapOf("oid" to "123456789012345", "type" to "1", "root" to root, "secondRpId" to child)
        show(mapOf("oid" to "123456789012345", "type" to "1"), videoReplies = true) { request ->
            if (request.route == "reply") BrowsePage(listOf(BrowseItem(
                id = root, title = "主评论作者", kind = BrowseKind.Reply,
                arguments = mapOf("oid" to "123456789012345", "type" to "1", "root" to root),
                raw = Json.parseToJsonElement("""
                    {
                      "rpid_str": "$root", "root_str": "$root", "parent_str": "$root",
                      "rcount": 1,
                      "member": {"mid": "101", "uname": "主评论作者", "avatar": ""},
                      "content": {"message": "主评论正文"},
                      "replies": [{
                        "rpid_str": "$child", "root_str": "$root", "parent_str": "$root",
                        "member": {"mid": "102", "uname": "子回复作者", "avatar": ""},
                        "content": {"message": "子回复预览正文"}
                      }]
                    }
                """.trimIndent()).jsonObject,
            ))) else BrowsePage(emptyList())
        }

        compose.onNodeWithText("子回复预览正文", substring = true).performScrollTo().performClick()
        compose.runOnIdle { assertEquals("replyDetail" to args, destination) }
    }
}
