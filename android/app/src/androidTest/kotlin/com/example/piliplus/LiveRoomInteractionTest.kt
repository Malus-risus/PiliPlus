package com.example.piliplus

import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.media3.common.util.UnstableApi
import com.example.piliplus.core.data.Account
import com.example.piliplus.core.data.AccountRole
import com.example.piliplus.core.designsystem.PiliPlusTheme
import com.example.piliplus.core.network.BiliApiClient
import com.example.piliplus.core.network.BiliRepository
import com.example.piliplus.feature.player.LiveRoomScreen
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class LiveRoomInteractionTest {
    @get:Rule val compose = createComposeRule()
    private val notices = CopyOnWriteArrayList<String>()

    // Keep API calls in memory. Playback has a loopback-only source with no real broadcast.
    private val client = OkHttpClient.Builder().addInterceptor { chain ->
        val request = chain.request()
        val data = when (request.url.encodedPath.substringAfterLast('/')) {
            "nav" -> """{"wbi_img":{"img_url":"https://i.invalid/7cd084941338484aae1ad9425b84077c.png","sub_url":"https://i.invalid/4932caff0ff746eab6f01bf08b70ac45.png"}}"""
            "getH5InfoByRoom" -> """{"room_info":{"room_id":99,"uid":71,"cover":"room.png","title":"直播测试"},"anchor_info":{"base_info":{"face":"","uname":"测试主播"}}}"""
            "getRoomPlayInfo" -> """{"room_id":99,"uid":71,"live_status":1,"playurl_info":{"playurl":{"stream":[{"protocol_name":"http_hls","format":[{"format_name":"ts","codec":[{"codec_name":"avc","current_qn":400,"base_url":"/live.m3u8","url_info":[{"host":"https://127.0.0.1:1"}]}]}]}]}}}"""
            "getDanmuInfo" -> """{"token":"","host_list":[]}"""
            "gethistory" -> """{"room":[]}"""
            "getMessageList" -> """{"list":[{"id":7,"uid":42,"price":30,"start_time":100,"end_time":4102444800,"message":"来自专页的留言","token":"fixture","ts":101,"user_info":{"face":"","uname":"留言用户"}}]}"""
            "GetEmoticons" -> """{"data":[{"pkg_type":3,"current_cover":"","emoticons":[{"emoji":"[微笑]","url":"","width":80,"height":80}]}]}"""
            else -> "{}"
        }
        val body = if (request.url.encodedPath == "/msg/send") """{"code":-400,"message":"发送被拒绝"}"""
            else """{"code":0,"data":$data}"""
        Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(200).message("OK")
            .body(body.toResponseBody()).build()
    }.build()

    @androidx.annotation.OptIn(UnstableApi::class)
    private fun show(loggedIn: Boolean, onShare: (JsonObject) -> Unit = { error("Unexpected share") }) {
        val repository = BiliRepository(BiliApiClient(client = client))
        val settings = awaitTestAppGraph().settings
        val roles = MutableStateFlow(mapOf(AccountRole.MAIN to if (loggedIn) Account("fixture", 66L, "测试") else null))
        compose.setContent {
            PiliPlusTheme {
                LiveRoomScreen(repository, 1, settings, roles = roles, apiForRole = { _, _ -> repository.api },
                    onNotice = { notices.add(it) }, onSaveImage = { _, _ -> error("Unexpected export") },
                    navigate = { _, _ -> error("Unexpected navigation") },
                    shareToMessage = { content, dismiss ->
                        androidx.compose.runtime.LaunchedEffect(content) { onShare(content); dismiss() }
                    },
                    medalPicker = { _, _, _, _ -> error("Unexpected medal dialog") })
            }
        }
        compose.waitUntil(15_000) { compose.onAllNodesWithText("SC(1)").fetchSemanticsNodes().isNotEmpty() }
    }

    @Test fun guestCannotSendAndHistoryIsOnTheSecondPage() {
        show(false)
        compose.onNodeWithText("发送弹幕").performClick()
        compose.waitUntil(5_000) { "账号未登录" in notices }
        compose.onNode(hasSetTextAction()).assertDoesNotExist()
        compose.onNodeWithText("SC(1)").performClick()
        compose.waitUntil(5_000) { compose.onAllNodesWithText("来自专页的留言").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("来自专页的留言").assertIsDisplayed()
    }

    @Test fun messageShareUsesTheResolvedRoomAndAnchor() {
        val shared = CopyOnWriteArrayList<JsonObject>()
        show(true) { shared.add(it) }
        compose.onNodeWithContentDescription("更多").performClick()
        compose.onNodeWithText("分享至消息").performClick()
        compose.waitUntil(5_000) { shared.isNotEmpty() }
        org.junit.Assert.assertEquals(mapOf(
            "cover" to "room.png", "sourceID" to "99", "title" to "直播测试",
            "url" to "https://live.bilibili.com/99", "authorID" to "71", "source" to "直播",
            "desc" to "直播测试", "author" to "测试主播",
        ), shared.single().mapValues { it.value.jsonPrimitive.content })
    }

    @Test fun longDraftKeepsTheLastInlineEmoteInViewAfterFailedSend() {
        show(true)
        compose.onNodeWithText("发送弹幕").performClick()
        val input = compose.onNode(hasSetTextAction())
        input.performTextInput("这是一段超过输入框宽度的弹幕".repeat(6))
        compose.onNode(hasContentDescription("表情") and hasAnyAncestor(isDialog())).performClick()
        compose.waitUntil(10_000) { compose.onAllNodesWithContentDescription("[微笑]").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithContentDescription("[微笑]").performClick()
        compose.onNodeWithContentDescription("发送").performClick()
        compose.waitUntil(10_000) { "发送被拒绝" in notices }
        input.assertIsDisplayed()
        val images = compose.onAllNodesWithContentDescription("[微笑]", useUnmergedTree = true).fetchSemanticsNodes()
        val field = input.fetchSemanticsNode().boundsInRoot
        assertTrue("Inline image should follow the caret", images.any {
            val bounds = it.boundsInRoot
            bounds.width > 0 && bounds.height > 0 && field.contains(bounds.center)
        })
        compose.onNodeWithContentDescription("清除").performClick()
        compose.onNodeWithContentDescription("发送").assertIsNotEnabled()
    }
}
