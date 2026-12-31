package com.example.piliplus

import android.graphics.Color
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.ViewModelStoreOwner
import androidx.lifecycle.viewmodel.compose.LocalViewModelStoreOwner
import androidx.media3.common.util.UnstableApi
import androidx.test.espresso.Espresso.pressBack
import androidx.test.platform.app.InstrumentationRegistry
import com.example.piliplus.core.data.DanmakuRule
import com.example.piliplus.core.data.DanmakuRuleType
import com.example.piliplus.core.data.SettingsRepository
import com.example.piliplus.core.data.grpcFrame
import com.example.piliplus.core.data.grpcPayload
import com.example.piliplus.core.data.grpcProto
import com.example.piliplus.core.designsystem.PiliPlusTheme
import com.example.piliplus.core.network.BiliApiClient
import com.example.piliplus.core.network.BiliEndpoints
import com.example.piliplus.core.network.BiliRepository
import com.example.piliplus.feature.player.LiveRoomScreen
import com.example.piliplus.feature.player.VideoDanmakuRepository
import com.example.piliplus.feature.player.VideoScreen
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.job
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.JsonPrimitive
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

@androidx.annotation.OptIn(UnstableApi::class)
class DanmakuPanelInteractionTest {
    @get:Rule val compose = createComposeRule()
    @get:Rule val temporary = TemporaryFolder()

    // Both real screens connect to MediaController. Media URLs are loopback only.
    private fun client(
        pages: String = """[{"page":1,"cid":42}]""",
        durationMs: Long = 40_000,
        onSegment: (ByteArray) -> Unit = {},
    ) = OkHttpClient.Builder().addInterceptor { chain ->
        val request = chain.request()
        if (request.url.encodedPath == "/bilibili.community.service.dm.v1.DM/DmSegMobile") {
            val body = Buffer().also { checkNotNull(request.body).writeTo(it) }
            onSegment(grpcPayload(body.readByteArray()))
            // Paused at position zero. A fixed top row stays above the portrait sheet.
            val entry = grpcProto(1 to 0, 2 to 0, 3 to 5, 5 to 0xff00ff, 6 to "other", 7 to "PREVIEW", 9 to 10)
            return@addInterceptor Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(200)
                .message("OK").header("grpc-status", "0").body(grpcFrame(grpcProto(1 to entry, 2 to 1)).toResponseBody()).build()
        }
        val data = when (request.url.encodedPath) {
            BiliEndpoints.videoIntro -> """{"aid":170001,"bvid":"BV17x411w7KC","cid":42,"title":"视频测试","pages":$pages}"""
            BiliEndpoints.ugcUrl -> """{"timelength":$durationMs,"durl":[{"length":$durationMs,"url":"https://127.0.0.1:1/video.mp4"}]}"""
            else -> when (request.url.encodedPath.substringAfterLast('/')) {
                "nav" -> """{"wbi_img":{"img_url":"https://i.invalid/7cd084941338484aae1ad9425b84077c.png","sub_url":"https://i.invalid/4932caff0ff746eab6f01bf08b70ac45.png"}}"""
                "getH5InfoByRoom" -> """{"room_info":{"room_id":99,"uid":71,"title":"直播测试"},"anchor_info":{"base_info":{"uname":"测试主播"}}}"""
                "getRoomPlayInfo" -> """{"room_id":99,"uid":71,"live_status":1,"playurl_info":{"playurl":{"stream":[{"protocol_name":"http_hls","format":[{"format_name":"ts","codec":[{"codec_name":"avc","current_qn":400,"base_url":"/live.m3u8","url_info":[{"host":"https://127.0.0.1:1"}]}]}]}]}}}"""
                "getDanmuInfo" -> """{"token":"","host_list":[]}"""
                "gethistory" -> """{"room":[]}"""
                else -> "{}"
            }
        }
        Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(200).message("OK")
            .body("""{"code":0,"data":$data}""".toResponseBody()).build()
    }.build()

    private fun previewVisible(): Boolean {
        val image = checkNotNull(InstrumentationRegistry.getInstrumentation().uiAutomation.takeScreenshot())
        try {
            // The modal barrier dims the magenta glyphs. Player chrome and text are neutral here.
            val width = image.width / 2
            val pixels = IntArray(width * (image.height / 4))
            image.getPixels(pixels, 0, width, image.width / 4, 0, width, image.height / 4)
            return pixels.count {
                minOf(Color.red(it), Color.blue(it)) - Color.green(it) > 65
            } >= 24
        } finally {
            image.recycle()
        }
    }

    private fun playerControl(description: String): SemanticsNodeInteraction {
        compose.waitUntil(20_000) { compose.onAllNodesWithTag("player-surface").fetchSemanticsNodes().size == 1 }
        val icon = hasContentDescription(description)
        if (compose.onAllNodes(icon).fetchSemanticsNodes().isEmpty()) {
            compose.onNodeWithTag("player-surface").performTouchInput { click(Offset(width * 0.7f, height * 0.23f)) }
        }
        compose.waitUntil(5_000) { compose.onAllNodes(icon).fetchSemanticsNodes().isNotEmpty() }
        return compose.onNode(icon).assertIsDisplayed()
    }

    private fun openPanel() {
        playerControl("弹幕设置").performClick()
        compose.onNodeWithText("按类型屏蔽").assertIsDisplayed()
        compose.onNode(hasText("确定") and hasAnyAncestor(isDialog())).assertDoesNotExist()
        compose.onNode(hasText("取消") and hasAnyAncestor(isDialog())).assertDoesNotExist()
    }

    private fun playerSettings(scope: CoroutineScope): SettingsRepository {
        val store = PreferenceDataStoreFactory.create(scope = scope) { temporary.root.resolve("panel.preferences_pb") }
        val settings = SettingsRepository(store, scope)
        runBlocking {
            withTimeout(10_000) {
                settings.ready.first { it }
                settings.setAll(mapOf(
                    "enableShowDanmaku" to JsonPrimitive(true),
                    "enableShowLiveDanmaku" to JsonPrimitive(false),
                    "tempPlayerConf" to JsonPrimitive(true),
                    "enableLongShowControl" to JsonPrimitive(true),
                ))
            }
        }
        return settings
    }

    @Test fun initialSeekAndNextPageRequestOnlyTheCurrentDanmakuSegment() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val mounted = mutableStateOf(true)
        try {
            val settings = playerSettings(scope)
            val requests = CopyOnWriteArrayList<List<Byte>>()
            val first = grpcProto(2 to 42L, 3 to 1, 4 to 2).toList()
            val second = grpcProto(2 to 84L, 3 to 1, 4 to 1).toList()
            val client = client(
                pages = """[{"page":1,"cid":42,"part":"P1"},{"page":2,"cid":84,"part":"P2"}]""",
                durationMs = 480_000,
            ) { payload ->
                requests.add(payload.toList())
                android.util.Log.i("DanmakuPanelTest", "DmSegMobile (CID, type, segment) payloads: $requests")
            }
            val repository = BiliRepository(BiliApiClient(client = client))
            val video = VideoDanmakuRepository(settings, awaitTestAppGraph().sessions)
            compose.setContent {
                PiliPlusTheme {
                    if (mounted.value) VideoScreen(repository, "BV17x411w7KC", settings, video,
                        startMs = 360_000L, onManageDanmaku = {}, onHome = {},
                        replies = { _, _, _, _, _, _ -> }, replyThread = { _, _, _, _ -> }, mediaCover = { _, _, _ -> })
                }
            }
            val next = playerControl("下一集")
            compose.waitUntil(10_000) {
                requests.isNotEmpty() && compose.onAllNodesWithText("06:00 /", substring = true).fetchSemanticsNodes().isNotEmpty()
            }
            assertEquals(listOf(first), requests.toList())
            next.performClick()
            compose.waitUntil(10_000) {
                requests.size >= 2 && compose.onAllNodesWithText("00:00 /", substring = true).fetchSemanticsNodes().isNotEmpty()
            }
            assertEquals(listOf(first, second), requests.toList())
        } finally {
            compose.runOnIdle { mounted.value = false }
            compose.waitForIdle()
            runBlocking { scope.coroutineContext.job.cancelAndJoin() }
        }
    }

    @Test fun videoAndLivePreviewUntilDismissalThenReopenEachOthersEdits() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val live = mutableStateOf(false)
        val mounted = mutableStateOf(true)
        val manage = AtomicInteger()
        try {
            val settings = playerSettings(scope)
            runBlocking {
                withTimeout(10_000) {
                    settings.replaceVideoDanmakuRules(
                        settings.videoDanmakuRulesGeneration, listOf(DanmakuRule("1", DanmakuRuleType.WORD, "abc")),
                    )
                }
            }
            val repository = BiliRepository(BiliApiClient(client = client()))
            val video = VideoDanmakuRepository(settings, awaitTestAppGraph().sessions)
            compose.setContent {
                PiliPlusTheme {
                    if (mounted.value) key(live.value) {
                        val owner = remember { object : ViewModelStoreOwner { override val viewModelStore = ViewModelStore() } }
                        DisposableEffect(owner) { onDispose { owner.viewModelStore.clear() } }
                        CompositionLocalProvider(LocalViewModelStoreOwner provides owner) {
                            if (live.value) LiveRoomScreen(repository, 1, settings,
                                roles = kotlinx.coroutines.flow.MutableStateFlow(emptyMap()), apiForRole = { _, _ -> repository.api },
                                onSaveImage = { _, _ -> error("Unexpected export") }, navigate = { _, _ -> error("Unexpected navigation") },
                                shareToMessage = { _, _ -> }, medalPicker = { _, _, _, _ -> })
                            else VideoScreen(repository, "BV17x411w7KC", settings, video,
                                onManageDanmaku = { manage.incrementAndGet() }, onHome = {},
                                replies = { _, _, _, _, _, _ -> }, replyThread = { _, _, _, _ -> }, mediaCover = { _, _, _ -> })
                        }
                    }
                }
            }
            openPanel()
            compose.onNodeWithContentDescription("智能云屏蔽").performSemanticsAction(SemanticsActions.SetProgress) { it(8f) }
            compose.onNodeWithText("智能云屏蔽 8 级").assertIsDisplayed()
            compose.waitUntil(8_000) { previewVisible() }
            compose.onNodeWithText("顶部").performClick().assertIsSelected()
            compose.waitUntil(5_000) { !previewVisible() }
            compose.onNodeWithText("顶部").performClick().assertIsNotSelected()
            compose.waitUntil(5_000) { previewVisible() }
            compose.onNodeWithText("顶部").performClick().assertIsSelected()
            assertNull(settings.preferences.value.value("danmakuWeight"))
            assertNull(settings.preferences.value.value("danmakuBlockType"))
            pressBack()
            compose.waitUntil(5_000) { settings.preferences.value.int("danmakuWeight", -1) == 8 }
            assertEquals(listOf(5), settings.preferences.value.indexList("danmakuBlockType", 8))
            compose.onNodeWithText("发弹幕").assertIsDisplayed().performClick()
            compose.waitUntil(5_000) { compose.onAllNodesWithText("UP主已关闭弹幕").fetchSemanticsNodes().isNotEmpty() }
            compose.onNodeWithText("发送弹幕").assertDoesNotExist()

            compose.runOnIdle { live.value = true }
            openPanel()
            compose.onNodeWithText("智能云屏蔽", substring = true).assertDoesNotExist()
            compose.onNodeWithText("屏蔽管理", substring = true).assertDoesNotExist()
            compose.onNodeWithText("顶部").assertIsSelected()
            compose.onNodeWithText("底部").performClick().assertIsSelected()
            compose.onNodeWithContentDescription("显示区域").performScrollTo()
                .performSemanticsAction(SemanticsActions.SetProgress) { it(0.9f) }
            compose.onNodeWithText("显示区域 90.0%").assertExists()
            compose.onNodeWithContentDescription("默认值: 50.0%").performScrollTo().performClick()
            compose.onNodeWithText("显示区域 50.0%").assertExists()
            runBlocking { settings.set("danmakuWeight", JsonPrimitive(9)) }
            assertEquals(listOf(5), settings.preferences.value.indexList("danmakuBlockType", 8))
            pressBack()
            compose.waitUntil(5_000) { settings.preferences.value.indexList("danmakuBlockType", 8) == listOf(4, 5) }
            assertNull(settings.preferences.value.value("danmakuShowArea"))

            val inPlayer = hasAnyAncestor(hasTestTag("player-surface"))
            compose.onNode(hasContentDescription("开启弹幕") and inPlayer).performClick()
            compose.onNode(hasContentDescription("关闭弹幕") and inPlayer).assertExists()
            assertFalse(settings.preferences.value.bool("enableShowLiveDanmaku", true))
            compose.onNode(hasContentDescription("关闭弹幕") and !inPlayer).performClick()
            compose.onNode(hasContentDescription("开启弹幕") and !inPlayer).performClick()
            compose.waitUntil(5_000) { settings.preferences.value.bool("enableShowLiveDanmaku") }
            compose.onNode(hasContentDescription("关闭弹幕") and !inPlayer).performClick()
            compose.waitUntil(5_000) { !settings.preferences.value.bool("enableShowLiveDanmaku", true) }
            assertTrue(settings.preferences.value.bool("enableShowDanmaku", false))

            compose.runOnIdle { live.value = false }
            openPanel()
            compose.onNodeWithText("智能云屏蔽 9 级").assertIsDisplayed()
            compose.onNodeWithText("底部").assertIsSelected()
            compose.onNodeWithText("顶部").assertIsSelected()
            compose.onNodeWithText("顶部").performClick()
            compose.waitUntil(5_000) { compose.onAllNodesWithText("屏蔽管理(1)").fetchSemanticsNodes().isNotEmpty() }
            compose.onNodeWithText("屏蔽管理(1)").performClick()
            compose.waitUntil(5_000) { settings.preferences.value.indexList("danmakuBlockType", 8) == listOf(4) }
            compose.onNodeWithText("按类型屏蔽").assertDoesNotExist()
            assertEquals(1, manage.get())
            assertTrue(settings.preferences.value.bool("enableShowDanmaku", false))
            assertFalse(settings.preferences.value.bool("enableShowLiveDanmaku", true))
        } finally {
            compose.runOnIdle { mounted.value = false }
            compose.waitForIdle()
            runBlocking { scope.coroutineContext.job.cancelAndJoin() }
        }
    }
}
