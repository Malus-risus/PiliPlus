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
import java.io.IOException
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.*
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class VoteOwnerTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    @Test fun returningToSameMainInvalidatesTheOldChoiceAndSubmitButton() = checkVote(renew = false)

    @Test fun reimportingSameUidInvalidatesTheOldChoiceAndSubmitButton() = checkVote(renew = true)

    private fun checkVote(renew: Boolean) = runBlocking {
        val reads = AtomicInteger()
        val voters = CopyOnWriteArrayList<Long>()
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            val data = when (request.url.encodedPath) {
                BiliEndpoints.userInfo -> """{"isLogin":true,"mid":100,"uname":"用户"}"""
                BiliEndpoints.userStatOwner -> """{"dynamic_count":0}"""
                BiliEndpoints.voteInfo -> """{"vote_info":{"vote_id":55,"title":"选择","choice_cnt":1,
                    "end_time":4102444800,"options":[{"opt_idx":1,"opt_desc":"选项${reads.incrementAndGet()}","cnt":0}]}}"""
                BiliEndpoints.doVote -> {
                    val body = Buffer().also { checkNotNull(request.body).writeTo(it) }
                    voters += Json.parseToJsonElement(body.readUtf8()).jsonObject.getValue("voter_uid").jsonPrimitive.long
                    """{"vote_info":{"vote_id":55}}"""
                }
                else -> throw IOException("Unexpected endpoint ${request.url.encodedPath}")
            }
            Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(200).message("Fixture")
                .body("""{"code":0,"data":$data}""".toResponseBody()).build()
        }.build()
        withIsolatedAppGraph(client) { graph ->
            graph.settings.setAll(mapOf("navBarSort" to JsonArray(listOf(JsonPrimitive(2))),
                "mineTabs" to JsonArray(emptyList())))
            val sessions = graph.sessions
            sessions.importAccounts(roleAccountFixture(100, "a", AccountRole.MAIN))
            sessions.importAccounts(roleAccountFixture(200, "b", AccountRole.HEARTBEAT))
            val incoming = mutableStateOf<AppRoute?>(AppRoute("vote", mapOf("id" to "55")))
            fun awaitChoice(label: String) {
                compose.waitUntil("vote loaded for $label", 10_000) {
                    compose.onAllNodesWithText(label).fetchSemanticsNodes().size == 1
                }
            }
            try {
                compose.setContent {
                    val preferences by graph.settings.preferences.collectAsStateWithLifecycle()
                    PiliPlusTheme { PiliPlusApp(graph, preferences, incoming.value) { incoming.value = null } }
                }
                awaitChoice("选项1")
                compose.onNodeWithText("选项1").performClick()
                val submit = compose.onNodeWithText("提交投票")
                val stale = checkNotNull(submit.assertIsEnabled().fetchSemanticsNode().config[SemanticsActions.OnClick].action)
                val owner = checkNotNull(sessions.accountFor(AccountRole.MAIN)).roleKey
                compose.mainClock.autoAdvance = false
                try {
                    if (renew) sessions.importAccounts(roleAccountFixture(100, "a-renewed", AccountRole.MAIN))
                    else {
                        sessions.selectTemporarily("200", AccountRole.MAIN)
                        sessions.selectTemporarily("100", AccountRole.MAIN)
                    }
                    assertNotEquals(owner, sessions.accountFor(AccountRole.MAIN)?.roleKey)
                    compose.runOnUiThread { assertTrue(stale()) }
                } finally {
                    compose.mainClock.autoAdvance = true
                }
                awaitChoice("选项2")
                submit.assertIsNotEnabled()
                assertTrue(voters.isEmpty())
                compose.onNodeWithText("选项2").performClick()
                submit.assertIsEnabled().performClick()
                compose.waitUntil("fresh vote dispatched", 5_000) { voters.isNotEmpty() }
                assertEquals(listOf(100L), voters.toList())
            } finally {
                compose.activityRule.scenario.close()
            }
        }
    }
}
