package com.example.piliplus

import android.app.UiAutomation
import android.content.ClipData
import android.content.ClipboardManager
import android.view.accessibility.AccessibilityWindowInfo
import androidx.activity.ComponentActivity
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsNotFocused
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasScrollToIndexAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDisplayed
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextRange
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.media3.common.util.UnstableApi
import com.example.piliplus.core.data.AccountRole
import com.example.piliplus.core.designsystem.PiliPlusTheme
import com.example.piliplus.core.designsystem.RootFeedbackHost
import com.example.piliplus.core.designsystem.rememberRootFeedbackState
import com.example.piliplus.core.network.BiliApiClient
import com.example.piliplus.core.network.BiliEndpoints
import com.example.piliplus.feature.browse.BrowseCardMetadata
import com.example.piliplus.feature.browse.BrowseDataSource
import com.example.piliplus.feature.browse.BrowseItem
import com.example.piliplus.feature.browse.BrowseKind
import com.example.piliplus.feature.browse.BrowsePage
import com.example.piliplus.feature.browse.BrowseRequest
import com.example.piliplus.feature.browse.BrowseScreen
import com.example.piliplus.feature.browse.DynamicPublications
import com.example.piliplus.feature.browse.VideoDynamicShareSheet
import com.example.piliplus.feature.player.VideoScreen
import java.util.concurrent.ConcurrentLinkedQueue
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class DynamicShareInputTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    @Test fun feedAndDetailRepostKeepGuestAndMainDraftsSeparate() = runBlocking {
        val transport = ShareTransport(allowPublish = true)
        val id = "9007199254740993"
        val post = BrowseItem(id, "示例作者", content = "动态内容", kind = BrowseKind.Dynamic,
            raw = Json.parseToJsonElement("""{
                "id_str":"$id","basic":{"comment_id_str":"123","comment_type":17},
                "modules":{"module_author":{"mid":85,"name":"示例作者","type":"AUTHOR_TYPE_NORMAL"},
                    "module_dynamic":{"desc":{"text":"转发摘要"}},
                    "module_stat":{"forward":{"count":3}}}
            }""").jsonObject)
        val source = object : BrowseDataSource {
            override suspend fun load(request: BrowseRequest) =
                BrowsePage(if (request.route == "reply") emptyList() else listOf(post))
        }
        withIsolatedAppGraph(transport.client) { graph ->
            val guest = graph.sessions.guestMainKey
            val owner = mutableStateOf(guest)
            val route = mutableStateOf("memberDynamics")
            val button = hasContentDescription("转发") and hasText("3")
            try {
                compose.setContent {
                    PiliPlusTheme {
                        val feedback = rememberRootFeedbackState()
                        val key = owner.value
                        val mid = MID.takeUnless { key == guest }
                        val publications = viewModel<DynamicPublications>(key = key) {
                            DynamicPublications(graph.replyRepository(key), graph.settings.preferences, mid) {
                                graph.sessions.ownsPage(key)
                            }
                        }
                        RootFeedbackHost(feedback) {
                            BrowseScreen(route.value, mapOf("id" to id), { name, _ -> error(name) },
                                graph.api, currentMid = mid, dataSource = source, showTopBar = false, showRouteLinks = false,
                                sessionKey = key, searchFeedback = feedback, publications = publications)
                        }
                    }
                }
                compose.onNode(button).performClick()
                awaitText("立即转发")
                compose.onNodeWithText("@示例作者").assertIsDisplayed()
                compose.onNodeWithText("转发摘要").assertIsDisplayed()
                compose.onNodeWithText("立即转发").performClick()
                awaitText("账号未登录")
                transport.assertNoWrites()
                graph.sessions.importAccounts(MAIN_ACCOUNT)
                val main = checkNotNull(graph.sessions.accountFor(AccountRole.MAIN))
                compose.runOnIdle { owner.value = main.roleKey }
                compose.onNodeWithText("转发动态").assertDoesNotExist()
                compose.runOnIdle { route.value = "dynamicDetail" }
                compose.onNode(button).performClick()
                awaitText("立即转发")
                compose.onNodeWithText("说点什么吧").performClick()
                compose.waitUntil(10_000) { compose.onNode(hasSetTextAction() and isFocused()).isDisplayed() }
                compose.onNodeWithText("同时评论").assertIsOff()
                compose.onNode(hasSetTextAction()).performTextInput("仅转发")
                compose.onNodeWithText("转发").performClick()
                compose.waitUntil(10_000) { compose.onNode(hasContentDescription("转发") and hasText("4")).isDisplayed() }
                transport.assertReposted(id)
            } finally {
                compose.activityRule.scenario.close()
            }
        }
    }

    @Test fun favoriteShareTouchReturnsFromEmotesToTheTouchedCaret() {
        val transport = ShareTransport()
        val api = BiliApiClient(client = transport.client)
        val source = object : BrowseDataSource {
            override suspend fun load(request: BrowseRequest) = BrowsePage(
                emptyList(), header = BrowseItem(
                    "7", "公开夹具收藏夹", kind = BrowseKind.Folder,
                    metadata = BrowseCardMetadata(ownerMid = MID),
                    raw = buildJsonObject {
                        put("id", 7)
                        put("attr", 2)
                    },
                ),
            )
        }
        compose.setContent {
            PiliPlusTheme {
                BrowseScreen("favoriteFolder", mapOf("mediaId" to "7"), { route, _ -> error("Unexpected route: $route") },
                    api, currentMid = MID, dataSource = source)
            }
        }
        awaitText("公开夹具收藏夹")
        compose.onNodeWithContentDescription("更多").assertIsEnabled().performClick()
        compose.onNodeWithText("分享至动态").assertIsDisplayed().performClick()

        verifyEditor()
        verifyImageClipboard()
        transport.assertNoWrites()
    }

    @androidx.annotation.OptIn(UnstableApi::class)
    @Test fun videoShareTouchReturnsFromEmotesToTheTouchedCaret() = runBlocking {
        val transport = ShareTransport()
        withIsolatedAppGraph(transport.client) { graph ->
            graph.sessions.importAccounts(
                """{"42":{"cookies":{"SESSDATA":"fixture-session","DedeUserID":"42"},"type":[0]}}""",
            )
            val main = checkNotNull(graph.sessions.accountFor(AccountRole.MAIN)?.takeUnless { it.needsLogin })
            assertEquals(MID, main.mid)
            val page = graph.replyRepository(main.roleKey)
            val publications = DynamicPublications(page, graph.settings.preferences, main.mid) {
                graph.sessions.accountFor(AccountRole.MAIN)?.takeUnless { it.needsLogin }?.roleKey == main.roleKey
            }
            val mounted = mutableStateOf(true)
            compose.setContent {
                PiliPlusTheme {
                    if (mounted.value) {
                        val feedback = rememberRootFeedbackState()
                        VideoScreen(
                            graph.repository, BVID, graph.settings, graph.videoDanmaku,
                            onManageDanmaku = { error("Unexpected danmaku settings") },
                            onHome = { error("Unexpected home navigation") },
                            replies = { _, _, _, _, _, _ -> }, replyThread = { _, _, _, _ -> },
                            mediaCover = { _, _, _ -> }, accountId = main.id,
                            shareToDynamic = { card, dismiss ->
                                VideoDynamicShareSheet(
                                    page, main.mid, card.rid, card.dynType, card.picture,
                                    card.title, card.author, card.authorMid, card.commentAid,
                                    { route, _ -> error("Unexpected route: $route") }, publications, feedback, dismiss,
                                )
                            },
                        )
                    }
                }
            }
            try {
                awaitText("简介")
                compose.onNodeWithText("简介").performClick()
                awaitText("夹具无播放流")
                val share = hasContentDescription("分享")
                compose.onNode(
                    hasScrollToIndexAction() and SemanticsMatcher.keyIsDefined(SemanticsProperties.VerticalScrollAxisRange),
                ).performScrollToNode(share)
                compose.onNode(share).assertIsDisplayed().performClick()
                compose.onNodeWithText("分享至动态").assertIsDisplayed().performClick()

                verifyEditor()
                transport.assertNoWrites()
            } finally {
                compose.runOnIdle { mounted.value = false }
                compose.waitForIdle()
            }
        }
    }

    @Test fun favoriteSharePublishesPastedNamesAsTextAndKeepsUncutEmoteAndMention() = runBlocking {
        val transport = ShareTransport(allowPublish = true)
        withIsolatedAppGraph(transport.client) { graph ->
            graph.sessions.importAccounts(MAIN_ACCOUNT)
            val activity = compose.activity
            val clipboard = compose.runOnUiThread { checkNotNull(activity.getSystemService(ClipboardManager::class.java)) }
            val empty = ClipData.newPlainText("share clipboard", "")
            try {
                compose.runOnUiThread { clipboard.setPrimaryClip(empty) }
                compose.setContent {
                    PiliPlusTheme {
                        BrowseScreen("favoriteFolder", mapOf("mediaId" to "7"), { route, _ -> error(route) },
                            graph.api, currentMid = MID)
                    }
                }
                awaitText("公开夹具收藏夹")
                compose.onNodeWithContentDescription("更多").performClick()
                compose.onNodeWithText("分享至动态").performClick()
                compose.onNodeWithText("说点什么吧").performTouchInput { click() }
                val input = compose.onNode(hasSetTextAction())
                fun awaitInput(raw: String) = compose.waitUntil(10_000) {
                    val node = compose.onAllNodes(hasSetTextAction()).fetchSemanticsNodes().singleOrNull()?.config
                    node?.get(SemanticsProperties.Focused) == true && node[SemanticsProperties.InputText].text == raw
                }
                fun insertImageAndMention(name: String, expected: String) {
                    compose.openEditorPanel(compose.onNodeWithContentDescription("表情"))
                    awaitText(EMOTE)
                    compose.onNodeWithContentDescription("表情包 2").performClick()
                    val tile = hasContentDescription(IMAGE) and hasClickAction() and !hasSetTextAction()
                    compose.onNode(tile).assertIsDisplayed().performClick()
                    compose.onNodeWithContentDescription("输入").performClick()
                    compose.onNodeWithContentDescription("@").performClick()
                    awaitText(name)
                    compose.onNodeWithText(name).performClick()
                    awaitInput(expected)
                }
                awaitInput("")
                input.performTextInput("前")
                val first = "前\uFFFC@作者 "
                insertImageAndMention("作者", first)
                input.performTextInput("中")
                val remaining = "前中\uFFFC@保留 "
                insertImageAndMention("保留", first + remaining.drop(1))
                input.performSemanticsAction(SemanticsActions.SetSelection) { assertTrue(it(1, first.length, true)) }
                input.performSemanticsAction(SemanticsActions.CutText) { assertTrue(it()) }
                val plain = IMAGE + "@作者 "
                awaitInput(remaining)
                assertEquals(TextRange(1), input.fetchSemanticsNode().config[SemanticsProperties.TextSelectionRange])
                assertEquals(plain, compose.runOnUiThread { clipboard.primaryClip?.getItemAt(0)?.text?.toString() })
                input.performSemanticsAction(SemanticsActions.SetSelection) { assertTrue(it(remaining.length, remaining.length, true)) }
                input.performSemanticsAction(SemanticsActions.PasteText) { assertTrue(it()) }
                awaitInput(remaining + plain)
                transport.assertNoWrites()
                compose.onNodeWithText("发布").assertIsEnabled().performClick()
                compose.waitUntil(10_000) { compose.onAllNodes(hasSetTextAction()).fetchSemanticsNodes().isEmpty() }
                transport.assertPublished(plain)
            } finally {
                compose.runOnUiThread { clipboard.setPrimaryClip(empty) }
                compose.activityRule.scenario.close()
            }
        }
    }

    private fun verifyEditor() = withInteractiveWindows { automation ->
        val scenario = compose.activityRule.scenario
        compose.onNodeWithText("立即发布").assertIsDisplayed()
        compose.onNodeWithText("说点什么吧").performTouchInput { click() }
        awaitKeyboard(automation, visible = true)
        val input = compose.onNode(hasSetTextAction())
        input.assertIsFocused().performTextInput("ABCD")
        input.assertTextEquals("ABCD")

        compose.openEditorPanel(compose.onNodeWithContentDescription("表情"))
        awaitText(EMOTE)
        compose.onNodeWithText(EMOTE).assertIsDisplayed()
        awaitKeyboard(automation, visible = false)
        input.assertIsNotFocused().assertTextEquals("ABCD")

        scenario.moveToState(Lifecycle.State.CREATED)
        scenario.moveToState(Lifecycle.State.RESUMED)
        compose.onNodeWithText(EMOTE).assertIsDisplayed()
        awaitKeyboard(automation, visible = false)
        input.assertIsNotFocused().assertTextEquals("ABCD")

        touchCaret(2)
        compose.onNodeWithText(EMOTE).assertDoesNotExist()
        compose.onNodeWithContentDescription("表情").assertIsDisplayed()
        awaitKeyboard(automation, visible = true)
        input.assertIsFocused().assertTextEquals("ABCD")
        input.performTextInput("x")
        input.assertTextEquals("ABxCD")

        scenario.moveToState(Lifecycle.State.CREATED)
        awaitKeyboard(automation, visible = false)
        scenario.moveToState(Lifecycle.State.RESUMED)
        awaitKeyboard(automation, visible = true)
        input.assertIsDisplayed().assertIsFocused().assertTextEquals("ABxCD")
        compose.onNodeWithText(EMOTE).assertDoesNotExist()
        input.performTextInput("y")
        input.assertTextEquals("ABxyCD")
    }

    private fun verifyImageClipboard() {
        val input = compose.onNode(hasSetTextAction())
        val context = compose.activity
        val clipboard = compose.runOnUiThread { checkNotNull(context.getSystemService(ClipboardManager::class.java)) }
        val empty = ClipData.newPlainText("share clipboard", "")
        try {
            compose.openEditorPanel(compose.onNodeWithContentDescription("表情"))
            compose.onNodeWithContentDescription("表情包 2").performClick()
            compose.onNodeWithContentDescription(IMAGE).performClick()
            compose.onNodeWithContentDescription("输入").performClick()
            compose.waitUntil(5_000) { input.fetchSemanticsNode().config[SemanticsProperties.Focused] }
            for (action in listOf(SemanticsActions.CopyText, SemanticsActions.CutText)) {
                compose.runOnUiThread { clipboard.setPrimaryClip(empty) }
                assertEquals("ABxy\uFFFCCD", input.fetchSemanticsNode().config[SemanticsProperties.InputText].text)
                input.performSemanticsAction(SemanticsActions.SetSelection) { assertTrue(it(3, 6, true)) }
                input.performSemanticsAction(action) { assertTrue(it()) }
                compose.waitUntil(5_000) {
                    compose.runOnUiThread { clipboard.primaryClip?.getItemAt(0)?.text?.toString() == "y${IMAGE}C" }
                }
            }
            input.assertTextEquals("ABxD")
            assertEquals(TextRange(3), input.fetchSemanticsNode().config[SemanticsProperties.TextSelectionRange])
        } finally {
            compose.runOnUiThread { clipboard.setPrimaryClip(empty) }
        }
    }

    private fun touchCaret(index: Int) {
        val input = compose.onNode(hasSetTextAction()).assertIsDisplayed()
        val layouts = mutableListOf<TextLayoutResult>()
        input.performSemanticsAction(SemanticsActions.GetTextLayoutResult) { getLayout -> getLayout(layouts) }
        val cursor = layouts.single().getCursorRect(index).center
        input.performTouchInput { click(cursor) }
    }

    private fun awaitText(text: String) = compose.waitUntil(10_000) {
        compose.onAllNodesWithText(text).fetchSemanticsNodes(atLeastOneRootRequired = false).isNotEmpty()
    }

    private fun awaitKeyboard(automation: UiAutomation, visible: Boolean) = compose.waitUntil(10_000) {
        automation.windows.any { it.type == AccessibilityWindowInfo.TYPE_INPUT_METHOD } == visible
    }

    private class ShareTransport(private val allowPublish: Boolean = false) {
        private val writes = ConcurrentLinkedQueue<String>()
        private val posts = ConcurrentLinkedQueue<String>()
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            val path = request.url.encodedPath
            val body = if (request.method != "GET") {
                writes.add("${request.method} $path")
                if (allowPublish && path == BiliEndpoints.createDynamic && request.method == "POST" &&
                    request.header("x-bili-mid") == MID.toString() && request.url.queryParameter("csrf") == "fixture-csrf") {
                    posts.add(Buffer().also { checkNotNull(request.body).writeTo(it) }.readUtf8())
                    """{"code":0,"data":{"dyn_id":"789"}}"""
                } else """{"code":-400,"message":"Unexpected fixture write"}"""
            } else when (path) {
                BiliEndpoints.favResourceList -> """{"code":0,"data":{"info":{"id":7,"mid":42,"attr":2,
                    "title":"公开夹具收藏夹","media_count":0},"medias":[],"has_more":false}}"""
                BiliEndpoints.dynMention -> """{"code":0,"data":{"groups":[{"group_name":"关注","items":[
                    {"uid":55,"name":"作者"},{"uid":73,"name":"保留"}]}]}}"""
                BiliEndpoints.myEmote -> {
                    val image = "android.resource://${BuildConfig.APPLICATION_ID}/${R.drawable.mine_noface}"
                    """{"code":0,"data":{"packages":[{"type":4,"emote":[{"text":"$EMOTE"}]},
                        {"type":1,"url":"$image","emote":[{"text":"$IMAGE","url":"$image","meta":{"size":1}}]}]}}"""
                }
                BiliEndpoints.userInfo -> """{"code":0,"data":{"wbi_img":{
                    "img_url":"https://fixture.invalid/0123456789abcdef0123456789abcdef.png",
                    "sub_url":"https://fixture.invalid/fedcba9876543210fedcba9876543210.png"}}}"""
                BiliEndpoints.videoIntro -> """{"code":0,"data":{"aid":170001,"bvid":"$BVID","cid":42,
                    "title":"夹具分享视频","pages":[{"page":1,"cid":42}],"owner":{"mid":55,"name":"夹具作者"}}}"""
                BiliEndpoints.ugcUrl -> """{"code":-400,"message":"夹具无播放流"}"""
                else -> """{"code":0,"data":{}}"""
            }
            Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(200).message("fixture")
                .body(body.toResponseBody()).build()
        }.build()

        fun assertNoWrites() = assertEquals(emptyList<String>(), writes.toList())

        fun assertReposted(id: String) {
            assertEquals(listOf("POST " + BiliEndpoints.createDynamic), writes.toList())
            val body = Json.parseToJsonElement(posts.single()).jsonObject
            assertEquals(Json.parseToJsonElement("""{"dyn_id_str":"$id"}"""), body["web_repost_src"])
            assertEquals(Json.parseToJsonElement("""{"contents":[{"raw_text":"仅转发","type":1,"biz_id":""}]}"""),
                body.getValue("dyn_req").jsonObject["content"])
        }

        fun assertPublished(plain: String) {
            assertEquals(listOf("POST " + BiliEndpoints.createDynamic), writes.toList())
            val body = Json.parseToJsonElement(posts.single()).jsonObject
            assertEquals(Json.parseToJsonElement("""{"revs_id":{"dyn_type":4300,"rid":7}}"""), body["web_repost_src"])
            assertEquals(Json.parseToJsonElement("""{"contents":[
                {"raw_text":"前中","type":1,"biz_id":""},
                {"raw_text":"$IMAGE","type":9,"biz_id":""},
                {"raw_text":"@保留","type":2,"biz_id":"73"},
                {"raw_text":" ","type":1,"biz_id":""},
                {"raw_text":"$plain","type":1,"biz_id":""}]}"""), body.getValue("dyn_req").jsonObject["content"])
        }
    }

    private companion object {
        const val MAIN_ACCOUNT = """{"42":{"cookies":{"SESSDATA":"fixture-session","DedeUserID":"42","bili_jct":"fixture-csrf"},"type":[0]}}"""
        const val BVID = "BV17x411w7KC"
        const val EMOTE = "夹具动态表情"
        const val IMAGE = "[分享表情]"
        const val MID = 42L
    }
}
