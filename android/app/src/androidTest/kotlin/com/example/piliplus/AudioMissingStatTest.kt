package com.example.piliplus

import android.content.Intent
import androidx.activity.ComponentActivity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.media3.common.util.UnstableApi
import com.example.piliplus.core.data.AccountRole
import com.example.piliplus.core.data.grpcFrame
import com.example.piliplus.core.data.grpcPayload
import com.example.piliplus.core.data.grpcProto
import com.example.piliplus.core.data.grpcVarint
import com.example.piliplus.core.designsystem.PiliPlusTheme
import com.example.piliplus.core.designsystem.rememberRootFeedbackState
import com.example.piliplus.core.network.BiliEndpoints
import com.example.piliplus.core.network.BiliRepository
import com.example.piliplus.feature.browse.DynamicPublications
import com.example.piliplus.feature.browse.VideoDynamicShareSheet
import com.example.piliplus.feature.player.AudioScreen
import com.example.piliplus.feature.player.PiliPlaybackService
import com.example.piliplus.feature.player.VideoDynamicShare
import java.io.IOException
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

@androidx.annotation.OptIn(UnstableApi::class)
class AudioMissingStatTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    private val listener = "/bilibili.app.listener.v1.Listener"
    private val item = grpcProto(1 to 3, 3 to 300, 4 to grpcVarint(300))
    private val nextItem = grpcProto(1 to 3, 3 to 301, 4 to grpcVarint(301))
    private val playlists = AtomicInteger()
    private val writes = CopyOnWriteArrayList<Request>()
    private var shared: VideoDynamicShare? = null
    private val routes = CopyOnWriteArrayList<Pair<String, Map<String, String>>>()

    @Test fun guestCanOpenRepliesMvAndShareAndGetsLoginPrompt() = withAudio(loggedIn = false) {
        like("未点赞", "0").performClick()
        await(hasText("账号未登录"))
        compose.onNodeWithContentDescription("评论").assertTextEquals("0").performClick()
        compose.onNodeWithContentDescription("看MV").performClick()
        compose.onNodeWithContentDescription("分享").assertTextEquals("0").performClick()
        await(hasText("复制链接") and hasClickAction())
        assertEquals(listOf(
            "reply" to mapOf("oid" to "300", "type" to "14"),
            "video" to mapOf("aid" to "42", "cid" to "83"),
        ), routes.toList())
        assertEquals(1, playlists.get())
        assertTrue(writes.isEmpty())
    }

    @Test fun firstTapOnlyRefreshesMissingStatThenNextTapUnlikes() = withAudio(loggedIn = true) {
        val button = like("未点赞", "0")
        assertEquals(2, playlists.get())
        assertTrue(writes.isEmpty())
        button.performClick()
        val refreshed = like("已点赞", "17")
        assertEquals(3, playlists.get())
        assertTrue(writes.isEmpty())
        refreshed.performClick()
        like("未点赞", "16")
        assertEquals(3, playlists.get())
        val write = writes.single()
        assertEquals("POST", write.method)
        assertEquals("$listener/ThumbUp", write.url.encodedPath)
        val body = Buffer().also { checkNotNull(write.body).writeTo(it) }
        assertArrayEquals(grpcProto(1 to item, 2 to 1), grpcPayload(body.readByteArray()))
    }

    @Test fun audioShareWithoutStatsDropsDismissedPublishAndOmitsVideoComment() = withAudio(loggedIn = true) {
        like("未点赞", "0")
        compose.onNodeWithContentDescription("分享").performClick()
        await(hasText("分享至动态") and hasClickAction()).performClick()
        await(hasText("立即发布") and hasClickAction())
        assertEquals(VideoDynamicShare(300, 256, "", "测试曲目", "", null, null), shared)
        compose.onNodeWithText("说点什么吧").performClick()
        await(hasSetTextAction()).performTextInput("草稿")
        compose.onNodeWithText("同时评论").assertDoesNotExist()
        val publish = await(hasText("发布") and hasClickAction())
        val stalePublish = checkNotNull(publish.fetchSemanticsNode().config[SemanticsActions.OnClick].action)
        compose.mainClock.autoAdvance = false
        try {
            compose.onNode(hasContentDescription("返回") and hasAnySibling(hasText("分享至动态"))).performClick()
            compose.runOnUiThread { assertTrue(stalePublish()) }
        } finally {
            compose.mainClock.autoAdvance = true
        }
        compose.waitUntil(5_000) { compose.onAllNodesWithText("分享至动态").fetchSemanticsNodes().isEmpty() }
        compose.waitForIdle()
        assertEquals(2, playlists.get())
        assertTrue(writes.isEmpty())
    }

    @Test fun previousSongClicksStayRetiredAfterSwitchAndReturn() = withAudio(loggedIn = true) {
        like("未点赞", "0").performClick()
        val original = like("已点赞", "17")
        val staleLike = checkNotNull(original.fetchSemanticsNode().config[SemanticsActions.OnClick].action)
        for (next in listOf(true, false)) {
            compose.onNodeWithContentDescription("投币").performTouchInput { down(center) }
            compose.onNodeWithContentDescription("播放列表").performSemanticsAction(SemanticsActions.OnClick)
            await(hasText(if (next) "下一曲" else "测试曲目") and hasClickAction()).performClick()
            val current = if (next) like("未点赞", "9") else like("已点赞", "17")
            current.performTouchInput { up() }
            compose.runOnUiThread { assertTrue(staleLike()) }
            compose.onNodeWithText("同时点赞").assertDoesNotExist()
            current.assertIsDisplayed()
            assertTrue(writes.isEmpty())
        }
        like("已点赞", "17").performClick()
        like("未点赞", "16")
        assertEquals("$listener/ThumbUp", writes.single().url.encodedPath)
    }

    private fun like(state: String, count: String) = await(
        SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, state) and
            hasClickAction() and hasAnyDescendant(hasText(count))
    )

    private fun await(matcher: SemanticsMatcher) = compose.onNode(matcher).also { node ->
        compose.waitUntil(matcher.description, 10_000) { node.isDisplayed() }
    }

    private fun withAudio(loggedIn: Boolean, checks: () -> Unit) = runBlocking {
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            val path = request.url.encodedPath
            val body = when (path) {
                BiliEndpoints.userInfo -> """{"code":0,"data":{"isLogin":$loggedIn,"mid":${if (loggedIn) 100 else 0}}}""".encodeToByteArray()
                "$listener/Playlist" -> {
                    val stat = if (playlists.incrementAndGet() >= 3) grpcProto(1 to 17, 7 to 1) else null
                    val song = grpcProto(1 to item, 2 to grpcProto(2 to "测试曲目", 5 to 60), 5 to stat,
                        11 to grpcProto(3 to 42, 4 to 83))
                    val next = grpcProto(1 to nextItem, 2 to grpcProto(2 to "下一曲", 5 to 60), 5 to grpcProto(1 to 9))
                    grpcFrame(grpcProto(4 to song, 4 to next))
                }
                "$listener/PlayURL" -> {
                    // The share dialog needs a configured source, but no playable media.
                    val durl = grpcProto(1 to grpcProto(6 to "https://127.0.0.1:1/audio.mp3"))
                    val requestBody = Buffer().also { checkNotNull(request.body).writeTo(it) }
                    val payload = grpcPayload(requestBody.readByteArray())
                    val next = grpcProto(1 to nextItem)
                    val id = if (payload.take(next.size) == next.toList()) 301 else 300
                    grpcFrame(grpcProto(4 to grpcProto(1 to id, 2 to grpcProto(4 to durl))))
                }
                else -> {
                    writes += request
                    if (path != "$listener/ThumbUp") throw IOException("Unexpected endpoint")
                    grpcFrame(grpcProto(1 to "取消赞"))
                }
            }
            Response.Builder().request(request).protocol(Protocol.HTTP_2).code(200).message("OK")
                .header("grpc-status", "0").body(body.toResponseBody()).build()
        }.build()
        withIsolatedAppGraph(client) { graph ->
            val sessions = graph.sessions
            if (loggedIn) sessions.importAccounts(roleAccountFixture(100, "a", AccountRole.MAIN))
            val key = sessions.accountFor(AccountRole.MAIN)?.roleKey ?: sessions.guestMainKey
            val actions = BiliRepository(if (loggedIn) graph.apiWhileRole(AccountRole.MAIN, key) else graph.apiWhileMain(key))
            val page = graph.replyRepository(key)
            val publications = DynamicPublications(page, graph.settings.preferences, 100L) { sessions.ownsPage(key) }
            val context = compose.activity.applicationContext
            try {
                compose.setContent {
                    PiliPlusTheme {
                        AudioScreen(graph.repository, graph.settings, bvid = "", oid = 300, accountId = key,
                            actionRepository = actions, ownsMain = { sessions.ownsPage(key) },
                            onNavigate = { route, args -> routes += route to args },
                            shareToDynamic = { card, dismiss ->
                                androidx.compose.runtime.SideEffect { shared = card }
                                VideoDynamicShareSheet(page, 100, card.rid, card.dynType, card.picture, card.title,
                                    card.author, card.authorMid, card.commentAid, { route, _ -> error(route) },
                                    publications, rememberRootFeedbackState(), dismiss)
                            })
                    }
                }
                checks()
            } finally {
                compose.activityRule.scenario.close()
                // Media3 can start the service again while processing the last controller's pause.
                val service = Intent(context, PiliPlaybackService::class.java)
                compose.waitUntil("audio fixture service stopped", 5_000) {
                    compose.runOnUiThread { !context.stopService(service) }
                }
            }
        }
    }
}
