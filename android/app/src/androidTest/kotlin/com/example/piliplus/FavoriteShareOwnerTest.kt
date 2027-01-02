package com.example.piliplus

import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.piliplus.core.data.AccountRole
import com.example.piliplus.core.designsystem.PiliPlusTheme
import com.example.piliplus.core.network.BiliEndpoints
import com.example.piliplus.core.network.NetworkSession
import java.io.IOException
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

class FavoriteShareOwnerTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    @Test fun folderReopensWithFreshPickersWhenMainReturnsOrCredentialsChange() = runBlocking {
        val reads = CopyOnWriteArrayList<String>()
        val writes = CopyOnWriteArrayList<String>()
        val oldEmote = CountDownLatch(1)
        val oldMention = CountDownLatch(1)
        val client = OkHttpClient.Builder().readTimeout(65, TimeUnit.SECONDS).addInterceptor { chain ->
            val request = chain.request()
            val path = request.url.encodedPath
            val owner = request.tag(NetworkSession::class.java)?.accessKey?.removePrefix("fixture-")
            if (request.method != "GET") {
                writes += path
                throw IOException("Unexpected fixture write")
            }
            val data = when (path) {
                BiliEndpoints.favResourceList -> {
                    reads += "folder-$owner"
                    """{"info":{"id":7,"mid":100,"attr":2,"title":"收藏夹-$owner","media_count":0},"medias":[],"has_more":false}"""
                }
                BiliEndpoints.myEmote -> {
                    reads += "emote-$owner"
                    if (owner == "a" && reads.count { it == "emote-a" } == 1) {
                        if (!oldEmote.await(60, TimeUnit.SECONDS)) throw IOException("Emote gate timed out")
                    }
                    """{"packages":[{"type":4,"emote":[{"text":"[$owner]"}]}]}"""
                }
                BiliEndpoints.dynMention -> {
                    reads += "mention-$owner"
                    if (owner == "b") {
                        if (!oldMention.await(60, TimeUnit.SECONDS)) throw IOException("Mention gate timed out")
                    }
                    """{"groups":[{"group_name":"关注","items":[{"uid":55,"name":"作者-$owner"}]}]}"""
                }
                BiliEndpoints.userInfo -> """{"isLogin":true,"mid":${if (owner == "b") 200 else 100},"uname":"测试"}"""
                BiliEndpoints.userStatOwner -> """{"dynamic_count":0}"""
                else -> throw IOException("Unexpected fixture read: $path")
            }
            Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(200).message("Fixture")
                .body("""{"code":0,"data":$data}""".toResponseBody()).build()
        }.build()
        fun releaseCancelledPicker(path: String, gate: CountDownLatch) {
            val old = client.dispatcher.runningCalls().single { it.request().url.encodedPath == path && it.isCanceled() }
            gate.countDown()
            compose.waitUntil("cancelled $path finished", 10_000) { old !in client.dispatcher.runningCalls() }
        }
        fun account(mid: Int, owner: String, role: Int) = """{"$mid":{"type":[$role],"accessKey":"fixture-$owner",
            "cookies":{"SESSDATA":"fixture-$owner","bili_jct":"csrf-$owner","DedeUserID":"$mid"}}}"""
        withIsolatedAppGraph(client) { graph ->
            graph.settings.setAll(mapOf("navBarSort" to JsonArray(listOf(JsonPrimitive(2))), "mineTabs" to JsonArray(emptyList())))
            graph.sessions.importAccounts(account(100, "a", 0))
            graph.sessions.importAccounts(account(200, "b", 1))
            val incoming = mutableStateOf<AppRoute?>(AppRoute("favoriteFolder", mapOf("mediaId" to "7")))
            try {
                compose.setContent {
                    val preferences by graph.settings.preferences.collectAsStateWithLifecycle()
                    PiliPlusTheme { PiliPlusApp(graph, preferences, incoming.value) { incoming.value = null } }
                }
                openEmotes("a")
                compose.waitUntil(10_000) { "emote-a" in reads }
                graph.sessions.selectTemporarily("200", AccountRole.MAIN)
                openEmotes("b")
                awaitText("[b]")
                releaseCancelledPicker(BiliEndpoints.myEmote, oldEmote)
                compose.onNodeWithText("[a]").assertDoesNotExist()
                insertAndOpenMentions("b")
                compose.waitUntil(10_000) { "mention-b" in reads }
                graph.sessions.selectTemporarily("100", AccountRole.MAIN)
                openEmotes("a")
                insertAndOpenMentions("a")
                awaitText("作者-a")
                releaseCancelledPicker(BiliEndpoints.dynMention, oldMention)
                compose.onNodeWithText("作者-b").assertDoesNotExist()
                compose.onNodeWithText("作者-a").performClick()
                awaitDraft("[a]@作者-a ")
                graph.sessions.importAccounts(account(100, "c", 0))
                openEmotes("c")
                insertAndOpenMentions("c")
                awaitText("作者-c")
                compose.onNodeWithText("作者-c").performClick()
                awaitDraft("[c]@作者-c ")
                assertEquals(listOf("folder-a", "emote-a", "folder-b", "emote-b", "mention-b",
                    "folder-a", "emote-a", "mention-a", "folder-c", "emote-c", "mention-c"), reads.toList())
                assertEquals(emptyList<String>(), writes.toList())
            } finally {
                oldEmote.countDown()
                oldMention.countDown()
                compose.activityRule.scenario.close()
            }
        }
    }

    private fun awaitText(text: String) = compose.waitUntil(text, 10_000) {
        compose.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty()
    }

    private fun openEmotes(owner: String) {
        awaitText("收藏夹-$owner")
        compose.onAllNodes(hasSetTextAction()).assertCountEquals(0)
        compose.onNodeWithContentDescription("更多").assertIsEnabled().performClick()
        compose.onNodeWithText("分享至动态").performClick()
        compose.onNodeWithText("说点什么吧").performTouchInput { click() }
        awaitDraft("")
        compose.openEditorPanel(compose.onNodeWithContentDescription("表情"))
    }

    private fun insertAndOpenMentions(owner: String) {
        awaitText("[$owner]")
        compose.onNodeWithText("[$owner]").performClick()
        awaitDraft("[$owner]")
        compose.onNodeWithContentDescription("输入").performClick()
        compose.onNodeWithContentDescription("@").performClick()
    }

    private fun awaitDraft(expected: String) = compose.waitUntil("share draft '$expected'", 10_000) {
        val field = compose.onAllNodes(hasSetTextAction()).fetchSemanticsNodes().singleOrNull()
        field?.config?.getOrNull(SemanticsProperties.EditableText)?.text == expected
    }
}
