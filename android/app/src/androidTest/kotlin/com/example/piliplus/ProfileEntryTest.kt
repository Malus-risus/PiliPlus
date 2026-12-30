package com.example.piliplus

import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextReplacement
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.test.espresso.Espresso.pressBack
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.example.piliplus.core.data.AccountRole
import com.example.piliplus.core.designsystem.PiliPlusTheme
import com.example.piliplus.core.network.BiliEndpoints
import com.example.piliplus.core.network.NetworkSession
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import okhttp3.FormBody
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ProfileEntryTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    private val reads = CopyOnWriteArrayList<String?>()
    private val edits = CopyOnWriteArrayList<Map<String, String>>()
    private val release = CountDownLatch(1)
    private val responded = CountDownLatch(1)
    private val avatar = "android.resource://${BuildConfig.APPLICATION_ID}/${R.drawable.mine_noface}"
    @Volatile private var coins = "6.5"
    private val client = OkHttpClient.Builder().addInterceptor { chain ->
        val request = chain.request()
        val url = request.url
        val key = request.tag(NetworkSession::class.java)?.accessKey
        val mid = if (key == "fixture-b") 200 else 100
        val data = when (url.encodedPath) {
            BiliEndpoints.userInfo -> """{"isLogin":true,"mid":$mid,"uname":"我的$mid","wbi_img":{
                "img_url":"https://i.invalid/7cd084941338484aae1ad9425b84077c.png",
                "sub_url":"https://i.invalid/4932caff0ff746eab6f01bf08b70ac45.png"}}"""
            BiliEndpoints.memberInfo -> {
                val space = url.queryParameter("mid")
                """{"mid":$space,"name":"空间$space"}"""
            }
            "/x/v2/account/myinfo" -> {
                reads.add(url.queryParameter("access_key"))
                """{"mid":$mid,"name":"昵称$mid","face":"$avatar","coins":$coins}"""
            }
            "/x/member/app/uname/update" -> {
                val form = request.body as FormBody
                edits.add((0 until form.size).associate { form.name(it) to form.value(it) })
                release.await(30, TimeUnit.SECONDS)
                responded.countDown()
                "{}"
            }
            else -> "{}"
        }
        Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(200).message("fixture")
            .body("""{"code":0,"data":$data}""".toResponseBody()).build()
    }.build()

    private fun account(id: Int, key: String, roles: String) =
        """{"$id":{"name":"账号$id","accessKey":"fixture-$key","type":[$roles],
            "cookies":{"SESSDATA":"fixture-$key","bili_jct":"csrf-$key"}}}"""

    private fun withMine(block: suspend (AppGraph) -> Unit) = runBlocking {
        withIsolatedAppGraph(client) { graph ->
            graph.settings.setAll(mapOf("navBarSort" to JsonArray(listOf(JsonPrimitive(2))),
                "mineTabs" to JsonArray(emptyList())))
            graph.sessions.importAccounts(account(100, "a", "0"))
            graph.sessions.importAccounts(account(200, "b", "1"))
            try {
                compose.setContent {
                    val preferences by graph.settings.preferences.collectAsStateWithLifecycle()
                    PiliPlusTheme { PiliPlusApp(graph, preferences, null) {} }
                }
                awaitText("我的100")
                compose.onNodeWithTag("mine-identity").performClick()
                awaitText("空间100")
                openEditor(100)
                awaitIdentity(graph, 100, "昵称100")
                block(graph)
            } finally {
                release.countDown()
                compose.activityRule.scenario.close()
            }
        }
    }

    private suspend fun awaitIdentity(graph: AppGraph, mid: Long, name: String) {
        val owner = graph.history.bindProfile(mid)
        withTimeout(10_000) {
            while (graph.mine.cachedProfile(owner)?.name != name) delay(30)
        }
        assertEquals(avatar, graph.mine.cachedProfile(owner)?.face)
    }

    private fun awaitText(text: String) {
        compose.waitUntil(15_000) { compose.onAllNodesWithText(text).fetchSemanticsNodes().size == 1 }
        compose.onNodeWithText(text).assertIsDisplayed()
    }

    private fun openEditor(mid: Int) {
        awaitText("编辑资料")
        compose.onNodeWithText("编辑资料").performClick()
        awaitText("昵称$mid")
    }

    private fun submitTwice() {
        compose.onNodeWithText("昵称").performClick()
        compose.onNode(hasSetTextAction()).performTextReplacement("新的昵称")
        repeat(2) { compose.onNodeWithText("确定").performClick() }
        compose.waitUntil(10_000) { edits.isNotEmpty() }
    }

    @Test fun temporaryMainInvalidatesTheEditorBeforeTheOldResponseReturns() = withMine { graph ->
        val owner = checkNotNull(graph.mine.bindProfile(checkNotNull(graph.mine.current().main)))
        val editor = graph.mine.profileEditorRepository(owner)
        submitTwice()
        graph.sessions.selectTemporarily("200", AccountRole.MAIN)
        awaitText("空间100")
        compose.onNodeWithText("编辑资料").assertDoesNotExist()
        compose.onNodeWithText("账号资料").assertDoesNotExist()
        assertFalse(owner.isCurrent())
        assertTrue(runCatching { editor.api.get("/x/v2/account/myinfo", appSigned = true) }.isFailure)
        assertEquals(listOf("fixture-a"), reads)
        pressBack()
        awaitText("我的200")
        compose.onNodeWithTag("mine-identity").performClick()
        openEditor(200)
        awaitIdentity(graph, 200, "昵称200")
        release.countDown()
        assertTrue(responded.await(10, TimeUnit.SECONDS))
        awaitText("昵称200")
        assertEquals("昵称200", graph.mine.cachedProfile(graph.history.bindProfile(200))?.name)
        assertEquals(listOf("fixture-a", "fixture-b"), reads)
        val sent = edits.single()
        assertEquals("fixture-a", sent["access_key"])
        assertEquals("csrf-a", sent["csrf"])
        assertEquals("新的昵称", sent["uname"])
    }

    @Test fun sameUidReplacementRequiresFreshEntryAndRechecksTheCoinBalance() = withMine { graph ->
        val balances = listOf("5.9", "6", "6.5", "12.0")
        compose.onNodeWithText("昵称").performClick()
        awaitText("修改昵称")
        for (balance in balances) {
            coins = balance
            graph.sessions.importAccounts(account(100, balance, "0"))
            awaitText("空间100")
            compose.onNodeWithText("修改昵称").assertDoesNotExist()
            compose.onNodeWithText("账号资料").assertDoesNotExist()
            openEditor(100)
            if (balance == "5.9") {
                compose.onNodeWithText("昵称").performClick()
                awaitText("硬币不足")
                compose.onNodeWithText("修改昵称").assertDoesNotExist()
            } else if (balance != "12.0") {
                compose.onNodeWithText("昵称").performClick()
                awaitText("修改昵称")
            }
        }
        submitTwice()
        release.countDown()
        compose.waitUntil(10_000) { compose.onAllNodesWithText("修改昵称").fetchSemanticsNodes().isEmpty() }
        awaitText("新的昵称")
        awaitIdentity(graph, 100, "新的昵称")
        compose.onNodeWithText("昵称").performClick()
        awaitText("修改昵称")
        assertEquals(listOf("fixture-a", "fixture-5.9", "fixture-6", "fixture-6.5", "fixture-12.0"), reads)
        assertEquals("fixture-12.0", edits.single()["access_key"])
    }
}
