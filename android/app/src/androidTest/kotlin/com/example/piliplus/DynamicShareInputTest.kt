package com.example.piliplus

import android.app.UiAutomation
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
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasScrollToIndexAction
import androidx.compose.ui.test.hasSetTextAction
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
import androidx.lifecycle.Lifecycle
import androidx.media3.common.util.UnstableApi
import com.example.piliplus.core.data.AccountRole
import com.example.piliplus.core.designsystem.PiliPlusTheme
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
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

class DynamicShareInputTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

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
            val publications = DynamicPublications(graph.repository, graph.settings.preferences, main.mid)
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
                                    graph.repository, main.mid, card.rid, card.dynType, card.picture,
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

    private fun verifyEditor() = withInteractiveWindows { automation ->
        val scenario = compose.activityRule.scenario
        compose.onNodeWithText("立即发布").assertIsDisplayed()
        compose.onNodeWithText("说点什么吧").performTouchInput { click() }
        awaitKeyboard(automation, visible = true)
        val input = compose.onNode(hasSetTextAction())
        input.assertIsFocused().performTextInput("ABCD")
        input.assertTextEquals("ABCD")

        compose.onNodeWithContentDescription("表情").performTouchInput { click() }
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

    private class ShareTransport {
        private val writes = ConcurrentLinkedQueue<String>()
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            val path = request.url.encodedPath
            val body = if (request.method != "GET") {
                writes.add("${request.method} $path")
                """{"code":-400,"message":"Unexpected fixture write"}"""
            } else when (path) {
                BiliEndpoints.myEmote -> """{"code":0,"data":{"packages":[{"type":4,"emote":[{"text":"$EMOTE"}]}]}}"""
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
    }

    private companion object {
        const val BVID = "BV17x411w7KC"
        const val EMOTE = "夹具动态表情"
        const val MID = 42L
    }
}
