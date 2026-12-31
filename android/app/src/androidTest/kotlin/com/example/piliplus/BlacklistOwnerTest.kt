package com.example.piliplus

import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.example.piliplus.core.data.AccountRole
import com.example.piliplus.core.designsystem.PiliPlusTheme
import com.example.piliplus.core.designsystem.RootFeedbackHost
import com.example.piliplus.core.designsystem.rememberRootFeedbackState
import com.example.piliplus.core.network.NetworkSession
import com.example.piliplus.feature.browse.BlacklistScreen
import com.example.piliplus.feature.browse.BrowseViewModel
import java.io.IOException
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.plus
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
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class BlacklistOwnerTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()
    private val calls = CopyOnWriteArrayList<String>()
    private val unexpected = CopyOnWriteArrayList<String>()
    private val releaseOld = CountDownLatch(1)
    private val releaseNew = CountDownLatch(1)

    @Test fun lateSuccessAfterTemporaryMainSwitch() = lateUnblock(reimport = false, success = true)
    @Test fun lateFailureAfterTemporaryMainSwitch() = lateUnblock(reimport = false, success = false)
    @Test fun lateSuccessAfterSameUidReimport() = lateUnblock(reimport = true, success = true)
    @Test fun lateFailureAfterSameUidReimport() = lateUnblock(reimport = true, success = false)

    private fun lateUnblock(reimport: Boolean, success: Boolean) = runBlocking {
        val next = if (reimport) 300 else 200
        val expected = listOf("GET:100", "POST:100", "GET:$next", "POST:$next")
        withIsolatedAppGraphStorage(client(next, success)) { storage ->
            storage.withGraph { graph ->
                val sessions = graph.sessions
                val role = AccountRole.MAIN
                sessions.importAccounts(account(100, role))
                sessions.importAccounts(account(200, AccountRole.HEARTBEAT))
                graph.settings.restoreBlockedUsers(JsonArray(listOf(JsonPrimitive(42), JsonPrimitive(99))))
                val activity = compose.activity
                // Both VMs share the activity store. Join both exit writes before closing DataStore.
                val exits = SupervisorJob(graph.operationScope.coroutineContext[Job])
                val operations = graph.operationScope + exits
                fun page(roleKey: String): BrowseViewModel = compose.runOnIdle {
                    val owner = graph.settings.blacklistGeneration.value
                    ViewModelProvider(activity).get("blacklist:$roleKey:$owner", BrowseViewModel::class.java)
                }
                try {
                    compose.setContent {
                        val roles by sessions.roleAccounts.collectAsStateWithLifecycle()
                        val main = checkNotNull(roles[role]?.takeUnless { it.needsLogin })
                        val roleKey = main.roleKey
                        val feedback = rememberRootFeedbackState()
                        PiliPlusTheme {
                            RootFeedbackHost(feedback) {
                                key(roleKey) {
                                    val repository = remember(graph, roleKey) { graph.replyRepository(roleKey) }
                                    BlacklistScreen(repository, main.mid, roleKey, {
                                        val active = sessions.accountFor(role)?.takeUnless { it.needsLogin }
                                        (active?.roleKey ?: sessions.guestMainKey) == roleKey
                                    }, graph.settings, graph.history, operations, feedback) { _, _ -> error("Unexpected navigation") }
                                }
                            }
                        }
                    }
                    val first = checkNotNull(sessions.accountFor(role))
                    assertEquals(100L, first.mid)
                    unblock("旧目标", 2)
                    val old = page(first.roleKey)
                    assertTrue(old.state.value.busy)
                    assertEquals(expected.take(2), calls.toList())

                    if (reimport) sessions.importAccounts(account(100, role, next))
                    else sessions.selectTemporarily("200", role)
                    val second = checkNotNull(sessions.accountFor(role))
                    assertEquals(if (reimport) 100L else 200L, second.mid)
                    assertNotEquals(first.roleKey, second.roleKey)
                    await("new owner's first page") { calls.size >= 3 }
                    unblock("新目标", 4)
                    val current = page(second.roleKey)
                    val pending = current.state.value
                    assertEquals(expected, calls.toList())
                    assertEquals(listOf("42", "84"), pending.items.map { it.id })
                    assertTrue(pending.busy)
                    assertNull(pending.notice)
                    assertEquals(setOf(42L, 99L), graph.settings.preferences.value.blackMids)

                    releaseOld.countDown()
                    await("detached VM processed unblock") { !old.state.value.busy }
                    assertEquals(if (success) "移除成功" else OLD_ERROR, old.state.value.notice)
                    assertEquals(if (success) listOf("73") else listOf("42", "73"), old.state.value.items.map { it.id })
                    compose.waitForIdle()
                    assertEquals(pending, current.state.value)
                    compose.onNodeWithText("新目标").assertIsDisplayed()
                    compose.onNodeWithText("用户84").assertIsDisplayed()
                    compose.onNodeWithText("用户73").assertDoesNotExist()
                    assertBusyButtons()
                    compose.onNodeWithText("移除成功", useUnmergedTree = true).assertDoesNotExist()
                    compose.onNodeWithText(OLD_ERROR, useUnmergedTree = true).assertDoesNotExist()
                    assertEquals(setOf(42L, 99L), graph.settings.preferences.value.blackMids)

                    releaseNew.countDown()
                    awaitText("移除成功")
                    assertFalse(current.state.value.busy)
                    assertEquals(listOf("84"), current.state.value.items.map { it.id })
                    compose.onNodeWithText("新目标").assertDoesNotExist()
                    compose.onNodeWithText("用户84").assertIsDisplayed()
                    compose.onNodeWithText("移除").assertIsEnabled()
                    assertEquals(setOf(99L), graph.settings.preferences.value.blackMids)
                } finally {
                    releaseOld.countDown()
                    releaseNew.countDown()
                    compose.activityRule.scenario.close()
                }
                exits.complete()
                withTimeout(10_000) { exits.join() }
                assertEquals(listOf(99L, 84L), graph.settings.preferences.value.blackMids.toList())
            }
            storage.withGraph { reopened ->
                assertEquals(listOf(99L, 84L), reopened.settings.preferences.value.blackMids.toList())
            }
        }
        assertEquals(emptyList<String>(), unexpected.toList())
        assertEquals(expected, calls.toList())
    }

    private fun unblock(name: String, count: Int) {
        compose.onNodeWithText("本地").assertIsSelected()
        compose.onNodeWithText("在线").performClick().assertIsSelected()
        awaitText(name)
        compose.onAllNodesWithText("移除").assertCountEquals(2).onFirst().assertIsEnabled().performClick()
        awaitText("确定将 $name 移出黑名单？")
        compose.onNode(hasAnyAncestor(isDialog()) and hasText("确认")).performClick()
        await("$name unblock in flight") { calls.size >= count }
        compose.onNode(isDialog()).assertDoesNotExist()
        assertBusyButtons()
    }

    private fun assertBusyButtons() {
        val buttons = compose.onAllNodesWithText("移除").assertCountEquals(2)
        buttons.onFirst().assertIsNotEnabled()
        buttons.onLast().assertIsNotEnabled()
    }

    private fun awaitText(text: String) {
        await(text) { compose.onNodeWithText(text, useUnmergedTree = true).isDisplayed() }
    }

    private fun await(reason: String, ready: () -> Boolean) = compose.waitUntil(reason, 10_000) {
        assertEquals("Unexpected HTTP", emptyList<String>(), unexpected.toList())
        ready()
    }

    private fun account(mid: Int, role: AccountRole, credential: Int = mid) = """{"$mid":{"name":"夹具$mid","type":[${role.ordinal}],
        "accessKey":"key-$credential","cookies":{"SESSDATA":"cookie-$credential","bili_jct":"csrf-$credential"}}}"""

    private fun client(next: Int, success: Boolean) = OkHttpClient.Builder().readTimeout(65, TimeUnit.SECONDS)
        .addInterceptor { chain ->
            val request = chain.request()
            val url = request.url
            fun reject(reason: String): Nothing {
                val message = "$reason: ${request.method} ${url.encodedPath}"
                unexpected += message
                throw IOException(message)
            }
            // Reimport invalidates the old binding, so inspect credentials before releasing either response.
            val session = request.tag(NetworkSession::class.java) ?: reject("Missing session")
            val credential = when (session.accessKey) {
                "key-100" -> 100
                "key-$next" -> next
                else -> reject("Wrong access key")
            }
            if (session.cookieHeader(url.toString()).orEmpty().split("; ").sorted() !=
                listOf("SESSDATA=cookie-$credential", "bili_jct=csrf-$credential")) reject("Wrong cookies")
            val old = credential == 100
            val body = when (request.method + " " + url.toString().substringBefore('?')) {
                "GET https://api.bilibili.com/x/relation/blacks" -> {
                    val query = mapOf("pn" to "1", "ps" to "50", "re_version" to "0", "jsonp" to "jsonp", "csrf" to "csrf-$credential")
                    if (url.querySize != query.size || query.any { (k, v) -> url.queryParameter(k) != v }) reject("Wrong page")
                    calls += "GET:$credential"
                    val name = if (old) "旧目标" else "新目标"
                    val other = if (old) 73 else 84
                    """{"code":0,"data":{"total":2,"list":[{"mid":42,"uname":"$name"},{"mid":$other,"uname":"用户$other"}]}}"""
                }
                "POST https://api.bilibili.com/x/relation/modify" -> {
                    val form = request.body as? FormBody ?: reject("Missing form")
                    val pc = request.header("User-Agent") ?: reject("Missing user agent")
                    val fields = mapOf("fid" to "42", "act" to "6", "re_src" to "11", "gaia_source" to "web_main",
                        "spmid" to "333.1387", "extend_content" to """{"entity":"user","entity_id":42,"fp":"$pc"}""", "csrf" to "csrf-$credential")
                    if (form.size != fields.size || (0 until form.size).associate { form.name(it) to form.value(it) } != fields)
                        reject("Wrong unblock form")
                    calls += "POST:$credential"
                    val gate = if (old) releaseOld else releaseNew
                    if (!gate.await(60, TimeUnit.SECONDS)) reject("Unblock timed out")
                    if (old && !success) """{"code":-500,"message":"$OLD_ERROR"}""" else """{"code":0,"data":{}}"""
                }
                else -> reject("Unexpected endpoint")
            }
            Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(200).message("OK")
                .body(body.toResponseBody()).build()
        }.build()

    private companion object {
        const val OLD_ERROR = "旧账号移除失败"
    }
}
