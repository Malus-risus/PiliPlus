package com.example.piliplus

import android.content.ContextWrapper
import android.content.Intent
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasScrollToIndexAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.core.content.IntentCompat
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.media3.common.util.UnstableApi
import androidx.test.platform.app.InstrumentationRegistry
import com.example.piliplus.core.data.AccountRole
import com.example.piliplus.core.data.SessionRepository
import com.example.piliplus.core.designsystem.PiliPlusTheme
import com.example.piliplus.core.network.BiliApiClient
import com.example.piliplus.core.network.BiliEndpoints
import com.example.piliplus.core.network.BiliRepository
import com.example.piliplus.feature.player.SeasonAccounts
import com.example.piliplus.feature.player.VideoDynamicShare
import com.example.piliplus.feature.player.VideoScreen
import com.example.piliplus.feature.player.VideoDanmakuRepository
import java.io.File
import java.util.UUID
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test

class VideoMessageShareTest {
    @get:Rule val compose = createComposeRule()

    @androidx.annotation.OptIn(UnstableApi::class)
    @Test fun pgcSharesSelectedEpisodeWithoutAStreamAndUsesEffectiveMainForMessages() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val accountFile = File(context.cacheDir, "video-share-${UUID.randomUUID()}.preferences_pb")
        val sessionJob = SupervisorJob()
        val scope = CoroutineScope(sessionJob + Dispatchers.IO)
        val sessions = SessionRepository(
            context, scope, store = PreferenceDataStoreFactory.create(scope = scope) { accountFile },
            deviceBuvid = { "fixture-device" },
        )
        val show = mutableStateOf(true)
        var chooser: Intent? = null
        var message: JsonObject? = null
        var publication: VideoDynamicShare? = null
        try {
            runBlocking {
                withTimeout(10_000) {
                    sessions.importAccounts(
                        """{"66":{"cookies":{"SESSDATA":"synthetic-session","DedeUserID":"66"},"type":[0,1]}}""",
                    )
                }
            }
            MockWebServer().use { server ->
                server.dispatcher = object : Dispatcher() {
                    override fun dispatch(request: RecordedRequest): MockResponse {
                        val body = when (request.url.encodedPath) {
                            BiliEndpoints.pgcInfo -> """{"code":0,"result":{"season_id":88,"type":1,"title":"测试番剧","episodes":[{"id":10,"cid":101,"aid":170001,"long_title":"第一集","show_title":"第一集"},{"id":20,"cid":202,"aid":170002,"long_title":"第二集","show_title":"第二集","share_copy":"第二集分享标题","share_url":"https://b23.tv/episode20","cover":"https://example.invalid/episode20.jpg"}]}}"""
                            BiliEndpoints.userInfo -> """{"code":0,"data":{"wbi_img":{"img_url":"https://i0.hdslb.com/bfs/wbi/7cd084941338484aae1ad9425b84077c.png","sub_url":"https://i0.hdslb.com/bfs/wbi/4932caff0ff746eab6f01bf08b70ac45.png"}}}"""
                            BiliEndpoints.ogvUrl -> {
                                val ep = request.url.queryParameter("ep_id")
                                val cid = request.url.queryParameter("cid")
                                val error = when (ep to cid) {
                                    "10" to "101" -> "第一集无播放地址"
                                    "20" to "202" -> if (sessions.accountFor(AccountRole.MAIN) == null) "访客无播放地址" else "第二集无播放地址"
                                    else -> "意外的剧集或分P编号"
                                }
                                """{"code":0,"data":{"not_playable_reason":{"code":-10403,"message":"$error"}}}"""
                            }
                            else -> """{"code":0,"data":{}}"""
                        }
                        return MockResponse.Builder().addHeader("Content-Type", "application/json").body(body).build()
                    }
                }
                server.start()
                val repository = BiliRepository(BiliApiClient(baseUrl = server.url("/").toString()))
                val settings = awaitTestAppGraph().settings
                val videoDanmaku = VideoDanmakuRepository(settings, sessions)
                compose.setContent {
                    PiliPlusTheme {
                        if (show.value) {
                            val account by sessions.currentAccount.collectAsStateWithLifecycle()
                            val roles by sessions.roleAccounts.collectAsStateWithLifecycle()
                            val activity = LocalContext.current
                            val shareContext = remember(activity) {
                                object : ContextWrapper(activity) {
                                    override fun startActivity(intent: Intent) { chooser = intent }
                                }
                            }
                            CompositionLocalProvider(LocalContext provides shareContext) {
                                VideoScreen(repository, "", settings, videoDanmaku, onManageDanmaku = { error("Unexpected manager") },
                                    onHome = {}, episodeId = 10, seasonId = 88, pugv = false,
                                    replies = { _, _, _, _, _, _ -> }, replyThread = { _, _, _, _ -> }, mediaCover = { _, _, _ -> },
                                    accountId = account?.id,
                                    seasonAccounts = SeasonAccounts(
                                        roles[AccountRole.MAIN]?.takeUnless { it.needsLogin }?.id,
                                        roles[AccountRole.HEARTBEAT]?.takeUnless { it.needsLogin }?.id,
                                    ),
                                    // Capture the card without opening the graph-backed recipient sheet.
                                    shareToMessage = { content, dismiss ->
                                        SideEffect { message = content }
                                        TextButton(onClick = dismiss) { Text("关闭私信分享") }
                                    },
                                    shareToDynamic = { content, dismiss ->
                                        SideEffect { publication = content }
                                        TextButton(onClick = dismiss) { Text("关闭动态分享") }
                                    })
                            }
                        }
                    }
                }
                try {
                    waitForText("第一集无播放地址")
                    waitForText("简介")
                    compose.onNodeWithText("简介").performClick()
                    val secondEpisode = hasText("第二集") and hasClickAction()
                    introList().performScrollToNode(secondEpisode)
                    compose.onNode(secondEpisode).assertIsDisplayed().performClick()
                    waitForText("第二集无播放地址")

                    openShare()
                    compose.onNodeWithText("分享视频").assertIsDisplayed().performClick()
                    compose.runOnIdle {
                        val intent = requireNotNull(chooser)
                        assertEquals(Intent.ACTION_CHOOSER, intent.action)
                        val send = requireNotNull(IntentCompat.getParcelableExtra(intent, Intent.EXTRA_INTENT, Intent::class.java))
                        assertEquals(Intent.ACTION_SEND, send.action)
                        assertEquals("text/plain", send.type)
                        assertEquals("测试番剧 第二集 - https://www.bilibili.com/bangumi/play/ep20", send.getStringExtra(Intent.EXTRA_TEXT))
                    }

                    openShare()
                    compose.onNodeWithText("分享至动态").assertIsDisplayed().performClick()
                    compose.onNodeWithText("关闭动态分享").assertIsDisplayed().performClick()
                    compose.runOnIdle {
                        assertEquals(VideoDynamicShare(20, 4097, null, "测试番剧\n第二集", null, null, 170002), publication)
                    }

                    openShare()
                    compose.onNodeWithText("分享至消息").assertIsDisplayed().performClick()
                    compose.onNodeWithText("关闭私信分享").assertIsDisplayed().performClick()
                    compose.runOnIdle {
                        assertEquals(Json.parseToJsonElement(
                            """{"id":"20","title":"第二集分享标题","url":"https://b23.tv/episode20","headline":"第二集分享标题","source":16,"thumb":"https://example.invalid/episode20.jpg","source_desc":"番剧"}""",
                        ), message)
                        runBlocking { sessions.selectTemporarily(null, AccountRole.MAIN) }
                        assertNull(sessions.accountFor(AccountRole.MAIN))
                        assertEquals("66", sessions.currentAccount.value?.id)
                        assertEquals("66", sessions.accountFor(AccountRole.HEARTBEAT)?.id)
                    }
                    // Season metadata reloads after the effective MAIN role changes.
                    waitForText("访客无播放地址")
                    openShare()
                    compose.onNodeWithText("分享视频").assertIsDisplayed()
                    compose.onNodeWithText("分享至消息").assertDoesNotExist()
                    compose.onNodeWithText("分享至动态").assertDoesNotExist()
                } finally {
                    compose.runOnIdle { show.value = false }
                    compose.waitForIdle()
                }
            }
        } finally {
            runBlocking { sessionJob.cancelAndJoin() }
            accountFile.delete()
        }
    }

    private fun waitForText(text: String) = compose.waitUntil(10_000) {
        compose.onAllNodesWithText(text).fetchSemanticsNodes(atLeastOneRootRequired = false).isNotEmpty()
    }

    private fun introList() = compose.onNode(
        hasScrollToIndexAction() and SemanticsMatcher.keyIsDefined(SemanticsProperties.VerticalScrollAxisRange),
    )

    private fun openShare() {
        introList().performScrollToNode(hasContentDescription("转发"))
        compose.onNodeWithContentDescription("转发").assertIsDisplayed().performClick()
    }
}
