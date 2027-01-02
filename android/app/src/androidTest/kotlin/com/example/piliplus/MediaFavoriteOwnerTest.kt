package com.example.piliplus

import androidx.activity.ComponentActivity
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.ViewModelStoreOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.LocalViewModelStoreOwner
import com.example.piliplus.core.data.AccountRole
import com.example.piliplus.core.designsystem.PiliPlusTheme
import com.example.piliplus.core.network.BiliEndpoints
import com.example.piliplus.core.network.NetworkSession
import java.io.IOException
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import okhttp3.FormBody
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

@OptIn(ExperimentalTestApi::class)
class MediaFavoriteOwnerTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    private enum class Change { SWITCH, RETURN, RENEW, SYSTEM_BACK, TOOLBAR_BACK }
    private val star = hasContentDescription("收藏") and hasClickAction()
    private val done = hasText("完成") and hasClickAction()

    @Test fun temporaryMainCannotSubmitThePreviousVideoSelection() = checkFavorite(Change.SWITCH)
    @Test fun returningToMainDoesNotReviveTheVideoSelection() = checkFavorite(Change.RETURN)
    @Test fun sameUidReimportRetiresTheVideoSelection() = checkFavorite(Change.RENEW)
    @Test fun systemBackFromRestoredCreateKeepsVideoSelection() = checkFavorite(Change.SYSTEM_BACK)
    @Test fun toolbarBackFromRestoredCreateKeepsVideoSelection() = checkFavorite(Change.TOOLBAR_BACK)

    private fun checkFavorite(change: Change) = runBlocking {
        val restoration = when (change) {
            Change.SYSTEM_BACK, Change.TOOLBAR_BACK -> StateRestorationTester(compose)
            else -> null
        }
        val initialFavStateB = if (restoration == null) 0 else 1
        val bvid = "BV17x411w7KC"
        val reads = CopyOnWriteArrayList<String>()
        val writes = CopyOnWriteArrayList<Request>()
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            val url = request.url
            if (request.method != "GET") writes += request
            val owner = when (request.tag(NetworkSession::class.java)?.accessKey) {
                "key-a" -> "a"
                "key-b" -> "b"
                "key-a-renewed" -> "a-renewed"
                else -> "invalid"
            }
            val mid = if (owner == "b") 200 else 100
            val body = when (url.encodedPath) {
                BiliEndpoints.userInfo -> """{"code":0,"data":{"isLogin":true,"mid":$mid,"uname":"用户","wbi_img":{
                    "img_url":"https://fixture.invalid/0123456789abcdef0123456789abcdef.png",
                    "sub_url":"https://fixture.invalid/fedcba9876543210fedcba9876543210.png"}}}"""
                BiliEndpoints.videoIntro -> """{"code":0,"data":{"aid":170001,"bvid":"$bvid","cid":42,
                    "title":"普通视频","pages":[{"page":1,"cid":42}],"stat":{"favorite":4}}}"""
                BiliEndpoints.ugcUrl -> """{"code":-400,"message":"夹具无播放流"}"""
                BiliEndpoints.favFolder -> {
                    val valid = url.queryParameter("up_mid") == mid.toString() &&
                        url.queryParameter("rid") == "170001" && url.queryParameter("type") == "2"
                    reads += if (valid) owner else "invalid"
                    """{"code":0,"data":{"list":[{"id":7,"title":"收藏夹甲","fav_state":0},
                        {"id":8,"title":"收藏夹乙","fav_state":$initialFavStateB}]}}"""
                }
                BiliEndpoints.userStatOwner, BiliEndpoints.playInfo, BiliEndpoints.videoRelation,
                BiliEndpoints.favVideo -> """{"code":0,"data":{}}"""
                else -> throw IOException("Unexpected endpoint ${url.encodedPath}")
            }
            Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(200).message("Fixture")
                .body(body.toResponseBody()).build()
        }.build()

        withIsolatedAppGraph(client) { graph ->
            graph.settings.setAll(mapOf("navBarSort" to JsonArray(listOf(JsonPrimitive(2))),
                "mineTabs" to JsonArray(emptyList()), "enableQuickFav" to JsonPrimitive(false)))
            val sessions = graph.sessions
            val main = AccountRole.MAIN
            sessions.importAccounts(roleAccountFixture(100, "a", main))
            sessions.importAccounts(roleAccountFixture(200, "b", AccountRole.HEARTBEAT))
            val incoming = mutableStateOf<AppRoute?>(AppRoute("video", mapOf("bvid" to bvid)))
            try {
                val app: @Composable () -> Unit = {
                    val preferences by graph.settings.preferences.collectAsStateWithLifecycle()
                    PiliPlusTheme { PiliPlusApp(graph, preferences, incoming.value) { incoming.value = null } }
                }
                if (restoration == null) compose.setContent(app) else restoration.setContent {
                    val owner = remember { object : ViewModelStoreOwner { override val viewModelStore = ViewModelStore() } }
                    DisposableEffect(owner) { onDispose { owner.viewModelStore.clear() } }
                    CompositionLocalProvider(LocalViewModelStoreOwner provides owner) { app() }
                }
                val intro = hasScrollToIndexAction() and SemanticsMatcher.keyIsDefined(SemanticsProperties.VerticalScrollAxisRange)
                val loaded = intro and hasAnyDescendant(hasText("夹具无播放流"))
                await(loaded).performScrollToNode(star)
                select("收藏夹甲")
                if (restoration != null) {
                    compose.onNodeWithText("收藏夹乙").assertIsOn().performClick().assertIsOff()
                    compose.onNodeWithText("新建收藏夹").performClick()
                    await(hasText("创建"))
                    restoration.emulateSavedInstanceStateRestore()
                    await(hasText("创建"))
                    assertEquals(listOf("a"), reads.toList())
                    if (change == Change.SYSTEM_BACK) {
                        compose.runOnUiThread { compose.activity.onBackPressedDispatcher.onBackPressed() }
                    } else {
                        compose.onNodeWithContentDescription("返回").performClick()
                    }
                    await(hasText("新建收藏夹") and isEnabled())
                    compose.onNodeWithText("收藏夹甲").assertIsOn()
                    compose.onNodeWithText("收藏夹乙").assertIsOff()
                    val folders = hasScrollToIndexAction() and hasAnyDescendant(hasText("收藏夹甲"))
                    compose.onAllNodes(isToggleable() and hasAnyAncestor(folders)).assertCountEquals(2)
                    compose.onNode(done).assertIsEnabled()
                    assertEquals(listOf("a", "a"), reads.toList())
                    assertTrue(writes.isEmpty())
                    compose.onNodeWithText("取消").performClick()
                    awaitClosed()
                    restoration.emulateSavedInstanceStateRestore()
                    await(loaded).performScrollToNode(star)
                    await(star and hasText("4") and isEnabled())
                    awaitClosed()
                    assertEquals(listOf("a", "a"), reads.toList())
                    assertTrue(writes.isEmpty())
                    return@withIsolatedAppGraph
                }
                val stale = checkNotNull(compose.onNode(done).assertIsEnabled().fetchSemanticsNode()
                    .config[SemanticsActions.OnClick].action)
                val previous = checkNotNull(sessions.accountFor(main)).roleKey
                compose.mainClock.autoAdvance = false
                try {
                    if (change == Change.RENEW) sessions.importAccounts(roleAccountFixture(100, "a-renewed", main))
                    else {
                        sessions.selectTemporarily("200", main)
                        if (change == Change.RETURN) sessions.selectTemporarily("100", main)
                    }
                    assertNotEquals(previous, checkNotNull(sessions.accountFor(main)).roleKey)
                    compose.runOnUiThread { assertTrue(stale()) }
                } finally {
                    compose.mainClock.autoAdvance = true
                }
                awaitClosed()
                assertTrue(writes.isEmpty())
                select("收藏夹乙")
                assertTrue(writes.isEmpty())
                compose.onNode(done).assertIsEnabled().performClick()
                await(star and hasText("5") and isEnabled())
                awaitClosed()

                val owner = when (change) {
                    Change.SWITCH -> "b"
                    Change.RENEW -> "a-renewed"
                    else -> "a"
                }
                assertEquals(listOf("a", owner), reads.toList())
                val write = writes.single()
                assertEquals("POST", write.method)
                assertEquals(BiliEndpoints.favVideo, write.url.encodedPath)
                assertEquals("key-$owner", write.tag(NetworkSession::class.java)?.accessKey)
                val form = write.body as FormBody
                assertEquals(mapOf("resources" to "170001:2", "add_media_ids" to "8", "del_media_ids" to "",
                    "csrf" to "csrf-$owner"), (0 until form.size).associate { form.name(it) to form.value(it) })
            } finally {
                compose.activityRule.scenario.close()
            }
        }
    }

    private fun select(folder: String) {
        await(star and hasText("4") and isEnabled()).performClick()
        await(hasText("收藏夹甲") and isToggleable() and isEnabled()).assertIsOff()
        compose.onNodeWithText("添加到收藏夹").assertIsDisplayed()
        compose.onNodeWithText(folder).assertIsOff().performClick().assertIsOn()
    }

    private fun await(matcher: SemanticsMatcher) = compose.onNode(matcher).also { node ->
        compose.waitUntil(matcher.description, 10_000) { node.isDisplayed() }
    }

    private fun awaitClosed() {
        compose.waitUntil("video favorite sheet closed", 10_000) {
            compose.onAllNodesWithText("添加到收藏夹").fetchSemanticsNodes().isEmpty()
        }
        compose.onNode(done).assertDoesNotExist()
        compose.onNodeWithText("收藏夹甲").assertDoesNotExist()
    }
}
