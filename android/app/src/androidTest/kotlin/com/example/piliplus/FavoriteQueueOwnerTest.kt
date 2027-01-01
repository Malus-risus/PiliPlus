package com.example.piliplus

import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.lifecycle.compose.collectAsStateWithLifecycle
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
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class FavoriteQueueOwnerTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    private enum class Change { NONE, SWITCH, RENEW }

    @Test fun ownedFavoriteQueueRemovesOnceWithTheOriginalMain() = checkQueue(Change.NONE)

    @Test fun ownedFavoriteQueueIsRetiredAcrossMainChangeAndReturnWithoutLeavingTheVideo() = checkQueue(Change.SWITCH)

    @Test fun ownedFavoriteQueueIsRetiredWhenTheSameUidGetsNewCredentials() =
        checkQueue(Change.RENEW)

    @Test fun staleFavoriteConfirmationCannotRemoveBeforeRecomposition() =
        checkQueue(Change.SWITCH, confirmBeforeFrame = true)

    @Test fun staleFavoriteConfirmationCannotRemoveWithRenewedCredentialsBeforeRecomposition() =
        checkQueue(Change.RENEW, confirmBeforeFrame = true)

    private fun checkQueue(change: Change, confirmBeforeFrame: Boolean = false) = runBlocking {
        val requests = CopyOnWriteArrayList<String>()
        val unexpected = CopyOnWriteArrayList<String>()
        val writes = CopyOnWriteArrayList<String>()
        val removals = CopyOnWriteArrayList<Map<String, String>>()
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            val url = request.url
            if (request.method != "GET") writes += "${request.method} ${url.encodedPath}"
            if (request.method == "GET" && url.encodedPath == BiliEndpoints.videoIntro) {
                return@addInterceptor Response.Builder().request(request).protocol(Protocol.HTTP_1_1)
                    .code(200).message("Fixture")
                    .body("""{"code":-400,"message":"测试视频"}""".toResponseBody()).build()
            }
            val session = request.tag(NetworkSession::class.java)
                ?: throw IOException("Missing session for ${request.method} ${url.encodedPath}")
            val credential = when (session.accessKey) {
                "key-a" -> "a"
                "key-b" -> "b"
                "key-a-renewed" -> "a-renewed"
                else -> throw IOException("Unknown session ${session.accessKey}")
            }
            if (session.cookieHeader(url.toString()).orEmpty().split("; ").sorted() !=
                listOf("SESSDATA=cookie-$credential", "bili_jct=csrf-$credential")) {
                throw IOException("Wrong cookies for $credential")
            }
            fun response(body: String) = Response.Builder().request(request).protocol(Protocol.HTTP_1_1)
                .code(200).message("Fixture").body(body.toResponseBody()).build()
            val body = when {
                request.method == "GET" && url.encodedPath == BiliEndpoints.userInfo ->
                    """{"code":0,"data":{"isLogin":true,"mid":${if (credential == "b") 200 else 100},"uname":"我的$credential",
                        "wbi_img":{"img_url":"https://i.invalid/7cd084941338484aae1ad9425b84077c.png",
                        "sub_url":"https://i.invalid/4932caff0ff746eab6f01bf08b70ac45.png"}}}"""
                request.method == "GET" && url.encodedPath == BiliEndpoints.userStatOwner ->
                    """{"code":0,"data":{"dynamic_count":0}}"""
                request.method == "GET" && url.encodedPath == BiliEndpoints.favResourceList -> {
                    requests += "$credential:favorite"
                    """{"code":0,"data":{"info":{"id":7,"mid":100,"attr":2,"title":"收藏夹-$credential","media_count":2},"medias":[
                        {"id":11,"type":2,"aid":11,"bvid":"BV11","cid":111,"title":"视频A-11","upper":{"mid":100,"name":"收藏者"}},
                        {"id":22,"type":2,"aid":22,"bvid":"BV22","cid":222,"title":"视频A-22","upper":{"mid":100,"name":"收藏者"}}],"has_more":false}}"""
                }
                request.method == "GET" && url.encodedPath == BiliEndpoints.mediaList -> {
                    if (url.queryParameter("type") != "3" || url.queryParameter("biz_id") != "7") {
                        unexpected += "Wrong favorite queue query ${url.encodedQuery}"
                        throw IOException("Wrong favorite queue query")
                    }
                    requests += "$credential:queue"
                    """{"code":0,"data":{"media_list":[
                        {"type":2,"id":11,"bv_id":"BV11","title":"视频A-11","pages":[{"id":111}],"upper":{"name":"收藏者"}},
                        {"type":2,"id":22,"bv_id":"BV22","title":"视频A-22","pages":[{"id":222}],"upper":{"name":"收藏者"}}]}}"""
                }
                request.method == "POST" && url.encodedPath == BiliEndpoints.favVideo -> {
                    val form = request.body as? FormBody ?: throw IOException("Missing favorite removal form")
                    requests += "$credential:remove"
                    removals += (0 until form.size).associate { form.name(it) to form.value(it) }
                    """{"code":0,"data":{}}"""
                }
                else -> {
                    unexpected += "${request.method} ${url.encodedPath} for $credential"
                    throw IOException("Unexpected request ${request.method} ${url.encodedPath}")
                }
            }
            response(body)
        }.build()

        withIsolatedAppGraph(client) { graph ->
            graph.settings.setAll(mapOf("navBarSort" to JsonArray(listOf(JsonPrimitive(2))),
                "mineTabs" to JsonArray(emptyList()), "enablePlayAll" to JsonPrimitive(true)))
            graph.sessions.importAccounts(account(100, "a", AccountRole.MAIN))
            graph.sessions.importAccounts(account(200, "b", AccountRole.HEARTBEAT))
            val incoming = mutableStateOf<AppRoute?>(AppRoute("favoriteFolder", mapOf("mediaId" to "7")))
            try {
                compose.setContent {
                    val preferences by graph.settings.preferences.collectAsStateWithLifecycle()
                    PiliPlusTheme { PiliPlusApp(graph, preferences, incoming.value) { incoming.value = null } }
                }
                await("视频A-11")
                compose.onNodeWithText("收藏夹-a").assertIsDisplayed()
                compose.onNodeWithText("视频A-11").assertIsDisplayed().performClick()
                await("BV11")
                val open = hasTestTag("media-queue-open") and hasText("收藏夹-a") and hasClickAction()
                compose.waitUntil("favorite queue loaded", 10_000) {
                    compose.onAllNodes(open).fetchSemanticsNodes(atLeastOneRootRequired = false).size == 1
                }
                compose.onNode(open).performScrollTo().assertIsDisplayed().performClick()
                compose.waitUntil("favorite queue sheet opened", 10_000) {
                    compose.onAllNodesWithContentDescription("移除").fetchSemanticsNodes().isNotEmpty()
                }
                compose.onNodeWithText("视频A-22").assertIsDisplayed()
                compose.onNodeWithContentDescription("移除").assertIsDisplayed().performClick()
                val confirm = compose.onNode(hasAnyAncestor(isDialog()) and hasText("确认") and hasClickAction())
                confirm.assertIsDisplayed()
                if (change == Change.NONE) {
                    confirm.performClick()
                    compose.waitUntil("removed from the queue", 10_000) {
                        compose.onAllNodesWithText("视频A-22").fetchSemanticsNodes().isEmpty()
                    }
                    compose.onNodeWithText("视频A-11").assertIsDisplayed()
                    assertEquals(listOf("a:favorite", "a:queue", "a:favorite", "a:remove"), requests.toList())
                    assertEquals(listOf("POST ${BiliEndpoints.favVideo}"), writes.toList())
                    assertEquals(mapOf("resources" to "22:2", "add_media_ids" to "", "del_media_ids" to "7",
                        "csrf" to "csrf-a"), removals.single())
                    assertEquals(emptyList<String>(), unexpected.toList())
                    return@withIsolatedAppGraph
                }
                // Compose click actions require an attached node. Deliver the late click before redraw.
                val staleConfirm = if (confirmBeforeFrame) {
                    checkNotNull(confirm.fetchSemanticsNode().config[SemanticsActions.OnClick].action)
                } else null
                val ownerA = checkNotNull(graph.sessions.accountFor(AccountRole.MAIN)).roleKey

                if (confirmBeforeFrame) compose.mainClock.autoAdvance = false
                try {
                    if (change == Change.RENEW) {
                        graph.sessions.importAccounts(account(100, "a-renewed", AccountRole.MAIN))
                    } else {
                        graph.sessions.selectTemporarily("200", AccountRole.MAIN)
                    }
                    assertNotEquals(ownerA, graph.sessions.accountFor(AccountRole.MAIN)?.roleKey)
                    if (staleConfirm != null) compose.runOnUiThread { assertTrue(staleConfirm()) }
                } finally {
                    if (confirmBeforeFrame) compose.mainClock.autoAdvance = true
                }
                compose.waitUntil("old favorite confirmation and queue title removed", 10_000) {
                    compose.onAllNodes(hasAnyAncestor(isDialog()) and hasText("确认") and hasClickAction())
                        .fetchSemanticsNodes(atLeastOneRootRequired = false).isEmpty() &&
                        compose.onAllNodesWithText("收藏夹-a")
                            .fetchSemanticsNodes(atLeastOneRootRequired = false).isEmpty()
                }
                confirm.assertDoesNotExist()
                compose.onNodeWithText("收藏夹-a").assertDoesNotExist()
                await("BV11")
                assertEquals(listOf("a:favorite", "a:queue"), requests.toList())
                assertEquals(emptyList<String>(), writes.toList())
                if (change == Change.SWITCH) {
                    graph.sessions.selectTemporarily("100", AccountRole.MAIN)
                    await("BV11")
                    compose.onNodeWithText("收藏夹-a").assertDoesNotExist()
                    confirm.assertDoesNotExist()
                }
                compose.waitForIdle()
                assertEquals(listOf("a:favorite", "a:queue"), requests.toList())
                assertEquals(emptyList<String>(), writes.toList())
                assertEquals(emptyList<String>(), unexpected.toList())
            } finally {
                compose.activityRule.scenario.close()
            }
        }
    }

    private fun await(text: String) = compose.waitUntil("visible $text", 10_000) {
        compose.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty()
    }

    private fun account(mid: Int, credential: String, role: AccountRole) =
        """{"$mid":{"type":[${role.ordinal}],"accessKey":"key-$credential","cookies":{"SESSDATA":"cookie-$credential","bili_jct":"csrf-$credential"}}}"""
}
