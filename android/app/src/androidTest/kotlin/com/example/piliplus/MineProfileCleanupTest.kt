package com.example.piliplus

import android.database.sqlite.SQLiteConstraintException
import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.example.piliplus.core.data.AccountRole
import com.example.piliplus.core.designsystem.PiliPlusTheme
import com.example.piliplus.core.network.BiliEndpoints
import com.example.piliplus.core.network.NetworkSession
import java.io.IOException
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class MineProfileCleanupTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    @Test fun mineKeepsTheReimportedAccountNameWhenProfileRequestFails() = runBlocking {
        val oldProfileName = "退出前资料"
        val newAccountName = "重导账号"
        val oldProfile = """{"mid":100,"name":"$oldProfileName","face":""}"""
        val dynamicCount = "739214"
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            val data = when (request.url.encodedPath) {
                BiliEndpoints.userInfo -> throw IOException("fixture profile network failure")
                BiliEndpoints.userStatOwner -> {
                    if (request.tag(NetworkSession::class.java)?.accessKey != "fixture-new") {
                        throw IOException("fixture stats require the reimported account")
                    }
                    """{"dynamic_count":$dynamicCount}"""
                }
                else -> "{}"
            }
            Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(200).message("fixture")
                .body("""{"code":0,"data":$data}""".toResponseBody()).build()
        }.build()

        withIsolatedAppGraph(client) { graph ->
            graph.settings.setAll(mapOf("navBarSort" to JsonArray(listOf(JsonPrimitive(2))),
                "mineTabs" to JsonArray(emptyList())))
            graph.sessions.importAccounts(account("原账号", "fixture-old"))
            val owner = graph.history.bindProfile(100)
            owner.save(oldProfile)
            assertEquals(MineProfile(100, oldProfileName, ""), graph.mine.cachedProfile(owner))

            graph.history.blockProfileDelete()
            try {
                graph.sessions.removeAccounts(setOf("100"))
            } catch (blocked: SQLiteConstraintException) {
                // Continue to Mine if the deletion error escapes after credentials are committed.
                assertTrue(blocked.message.orEmpty().contains("profile delete blocked"))
            }
            assertNull(graph.sessions.accountFor(AccountRole.MAIN))
            assertTrue(graph.sessions.accounts.value.isEmpty())
            graph.sessions.importAccounts(account(newAccountName, "fixture-new"))
            assertEquals(oldProfile, graph.database.localDataDao()
                .cache("100", "userInfoCache:100", System.currentTimeMillis())?.json)

            try {
                compose.setContent {
                    val preferences by graph.settings.preferences.collectAsStateWithLifecycle()
                    PiliPlusTheme { PiliPlusApp(graph, preferences, null) {} }
                }
                // Mine publishes these stats only after its profile load has handled the failure.
                compose.waitUntil(15_000) {
                    compose.onAllNodesWithText(dynamicCount).fetchSemanticsNodes().size == 1
                }
                compose.onNodeWithText(dynamicCount).assertIsDisplayed()
                compose.onNodeWithText(oldProfileName, useUnmergedTree = true).assertDoesNotExist()
                compose.onNode(
                    hasAnyAncestor(hasTestTag("mine-identity")) and hasText(newAccountName),
                    useUnmergedTree = true,
                ).assertIsDisplayed()
            } finally {
                compose.activityRule.scenario.close()
            }
        }
    }

    private fun account(name: String, key: String) =
        """{"100":{"name":"$name","accessKey":"$key","type":[0],"cookies":{"SESSDATA":"$key"}}}"""
}
