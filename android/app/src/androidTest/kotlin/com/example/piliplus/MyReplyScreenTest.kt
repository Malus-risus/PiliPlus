package com.example.piliplus

import android.content.ContextWrapper
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.platform.app.InstrumentationRegistry
import com.example.piliplus.core.data.LegacyHiveMigrationCoordinator
import com.example.piliplus.core.data.LocalHistoryRepository
import com.example.piliplus.core.data.PiliDatabase
import com.example.piliplus.core.designsystem.PiliPlusTheme
import com.example.piliplus.core.designsystem.rememberRootFeedbackState
import com.example.piliplus.core.network.BiliApiClient
import com.example.piliplus.core.network.BiliRepository
import com.example.piliplus.feature.browse.MyReplyScreen
import java.util.UUID
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import mockwebserver3.MockWebServer
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

class MyReplyScreenTest {
    @get:Rule val compose = createComposeRule()

    @Test fun savedReplyOpensItsThreadAndReportRequiresDetailsWithoutSubmitting() {
        val app = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as PiliPlusApplication
        compose.waitUntil(20_000) { app.graph.value != null }
        val graph = checkNotNull(app.graph.value)
        val name = "my-reply-${UUID.randomUUID()}.db"
        val db = PiliDatabase.create(app, name)
        val server = MockWebServer()
        try {
            server.start()
            val repository = BiliRepository(BiliApiClient(baseUrl = server.url("/").toString()))
            // Open the startup preference without reading or marking real migration archives.
            val isolated = object : ContextWrapper(app) {
                override fun getApplicationContext() = this
                override fun getFilesDir() = app.cacheDir.resolve(name)
            }
            val history = LocalHistoryRepository(db, graph.sessions, graph.settings)
            runBlocking {
                LegacyHiveMigrationCoordinator(isolated, graph.settings, graph.sessions, history).migrate()
                history.importSavedReplies(Json.parseToJsonElement("""[
                    {"id":"52","root":"41","oid":"123","type":1,"ctime":"123456","mid":"98",
                     "memberV2":{"basic":{"name":"评论作者"},"official":{"verifyType":"1"},"vip":{"status":"1"}},
                     "content":{"message":"本地评论正文"}}
                ]""").jsonArray)
            }
            var destination: Pair<String, Map<String, String>>? = null
            val preferences = graph.settings.preferences.value
            compose.setContent {
                PiliPlusTheme {
                    MyReplyScreen(history, repository, graph.settings, 98L, rememberRootFeedbackState(),
                        preferences, false, {}) { route, args -> destination = route to args }
                }
            }
            compose.waitUntil(10_000) { compose.onAllNodesWithText("本地评论正文").fetchSemanticsNodes().isNotEmpty() }
            val message = compose.onNodeWithText("本地评论正文")
            compose.onNodeWithContentDescription("认证机构").assertIsDisplayed()
            compose.onNodeWithContentDescription("大会员").assertDoesNotExist()
            message.performSemanticsAction(SemanticsActions.OnClick)
            compose.runOnIdle {
                assertEquals("video" to mapOf("aid" to "123", "rootRpId" to "41", "secondRpId" to "52"), destination)
            }
            message.performSemanticsAction(SemanticsActions.OnLongClick)
            compose.onNodeWithText("举报").performClick()
            compose.onNodeWithText("虚假不实信息*").performScrollTo().performClick()
            compose.onNodeWithText("确定").performClick()
            compose.onNodeWithText("理由不能为空").assertExists()
            compose.onNodeWithText("取消").performClick()
            message.assertIsDisplayed()
            assertEquals(0, server.requestCount)
            assertEquals(1, runBlocking { history.savedReplies().size })
        } finally {
            server.close()
            db.close()
            app.deleteDatabase(name)
        }
    }
}
