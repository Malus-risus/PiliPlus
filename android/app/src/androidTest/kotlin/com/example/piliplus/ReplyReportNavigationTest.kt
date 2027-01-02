package com.example.piliplus

import android.view.KeyEvent
import android.view.accessibility.AccessibilityWindowInfo
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.performTouchInput
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.navigation3.rememberViewModelStoreNavEntryDecorator
import androidx.navigation3.runtime.NavKey
import androidx.navigation3.runtime.entryProvider
import androidx.navigation3.runtime.rememberDecoratedNavEntries
import androidx.navigation3.runtime.rememberNavBackStack
import androidx.navigation3.runtime.rememberSaveableStateHolderNavEntryDecorator
import androidx.navigation3.ui.NavDisplay
import androidx.savedstate.serialization.SavedStateConfiguration
import androidx.test.espresso.Espresso.closeSoftKeyboard
import androidx.test.espresso.Espresso.pressBack
import androidx.test.platform.app.InstrumentationRegistry
import com.example.piliplus.core.data.AccountRole
import com.example.piliplus.core.data.ThemeMode
import com.example.piliplus.core.data.grpcFrame
import com.example.piliplus.core.data.grpcPayload
import com.example.piliplus.core.data.grpcProto
import com.example.piliplus.core.designsystem.PiliPlusTheme
import com.example.piliplus.core.designsystem.RootFeedbackHost
import com.example.piliplus.core.designsystem.RootFeedbackState
import com.example.piliplus.core.designsystem.rememberRootFeedbackState
import com.example.piliplus.core.network.BiliEndpoints
import com.example.piliplus.core.network.NetworkSession
import com.example.piliplus.feature.browse.BrowseScreen
import com.example.piliplus.feature.browse.LocalOnReplyReportStarted
import com.example.piliplus.feature.browse.LocalBrowsePageActive
import java.io.IOException
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.modules.SerializersModule
import kotlinx.serialization.modules.polymorphic
import kotlinx.serialization.modules.subclass
import okhttp3.Call
import okhttp3.FormBody
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Rule
import org.junit.Test

class ReplyReportNavigationTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()
    private lateinit var feedback: RootFeedbackState

    @Test fun retainedDynamicEntriesReleaseRepliesAndReportsWhenTheirRolesChange() = runBlocking {
        val replies = CopyOnWriteArrayList<Call>()
        val lists = CopyOnWriteArrayList<Call>()
        val details = CopyOnWriteArrayList<String?>()
        val release = CountDownLatch(1)
        val answered = CountDownLatch(2)
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            val response = Response.Builder().request(request).code(200).message("OK")
            val body = when (val path = request.url.encodedPath) {
                BiliEndpoints.dynamicDetail -> {
                    details.add(checkNotNull(request.tag(NetworkSession::class.java)).accessKey)
                    """{"code":0,"data":{"item":{"id_str":"52","basic":{"comment_type":1,"comment_id_str":"123"},
                        "modules":{"module_author":{"mid":300,"name":"作者"},"module_dynamic":{"desc":{"text":"动态正文"}}}}}}"""
                }
                "/bilibili.app.dynamic.v2.Dynamic/LikeList", "/bilibili.app.dynamic.v2.Dynamic/RepostList" -> {
                    lists.add(chain.call())
                    if (!release.await(60, TimeUnit.SECONDS)) throw IOException("List timeout")
                    val total = if (path.endsWith("/LikeList")) 3 else 4
                    return@addInterceptor response.protocol(Protocol.HTTP_2).header("grpc-status", "0")
                        .body(grpcFrame(grpcProto(total to 86)).toResponseBody()).build().also { answered.countDown() }
                }
                MAIN_LIST -> {
                    replies.add(chain.call())
                    val index = replies.size
                    if (index == 1 && !release.await(60, TimeUnit.SECONDS)) throw IOException("Reply timeout")
                    val row = grpcProto(2 to RPID, 3 to 123, 4 to 1, 5 to 200,
                        12 to grpcProto(1 to "$COMMENT$index"), 13 to grpcProto(1 to 200, 2 to AUTHOR))
                    val page = grpcFrame(grpcProto(1 to grpcProto(4 to 1), 2 to row, 3 to grpcProto(1 to 300, 16 to 1)))
                    return@addInterceptor response.protocol(Protocol.HTTP_2).header("grpc-status", "0")
                        .body(page.toResponseBody()).build()
                }
                BiliEndpoints.userInfo -> """{"code":0,"data":{"isLogin":true,"mid":100,"uname":"主账号"}}"""
                BiliEndpoints.userStatOwner -> """{"code":0,"data":{"dynamic_count":0}}"""
                else -> throw IOException("Unexpected request: $path")
            }
            response.protocol(Protocol.HTTP_1_1).body(body.toResponseBody()).build()
        }.build()
        withIsolatedAppGraph(client) { graph ->
            graph.settings.setAll(mapOf("navBarSort" to JsonArray(listOf(JsonPrimitive(2))),
                "mineTabs" to JsonArray(emptyList()), "disableLikeMsg" to JsonPrimitive(true)))
            importMain(graph, "original")
            val sessions = graph.sessions
            sessions.selectTemporarily(null, AccountRole.HEARTBEAT)
            sessions.selectTemporarily(null, AccountRole.RECOMMEND)
            fun entry() = AppRoute("dynamicDetail", mapOf("id" to "52", "viewComment" to "true"))
            val incoming = mutableStateOf<AppRoute?>(entry())
            try {
                compose.setContent {
                    val preferences by graph.settings.preferences.collectAsStateWithLifecycle()
                    PiliPlusTheme { PiliPlusApp(graph, preferences, incoming.value) { incoming.value = null } }
                }
                compose.waitUntil(10_000) { replies.size == 1 }
                compose.runOnIdle { incoming.value = entry() }
                awaitText(COMMENT + 2)
                compose.waitForIdle()
                for ((index, label) in listOf("赞", "转发").withIndex()) {
                    compose.onNode(SemanticsMatcher.expectValue(SemanticsProperties.Selected, false) and hasText(label))
                        .performClick()
                    compose.waitUntil(10_000) { lists.size == index + 1 }
                }
                assertEquals(listOf("LikeList", "RepostList"), lists.map { it.request().url.pathSegments.last() })
                assertEquals(List(2) { replies.last().request().header("authorization") },
                    lists.map { it.request().header("authorization") })
                assertEquals(false, lists.any { it.isCanceled() })
                assertEquals(false, replies.first().isCanceled())
                sessions.selectTemporarily("100", AccountRole.HEARTBEAT)
                compose.waitUntil(10_000) { replies.first().isCanceled() && lists.all { it.isCanceled() } }
                release.countDown()
                check(answered.await(10, TimeUnit.SECONDS))
                awaitText(COMMENT + 3)
                compose.onNodeWithText("赞 86").assertDoesNotExist()
                compose.onNodeWithText("转发 86").assertDoesNotExist()
                assertEquals(listOf(null, null, "fixture-report-original"), details.toList())
                assertEquals(List(3) { "identify_v1 fixture-report-original" },
                    replies.map { it.request().header("authorization") })
                pressBack()
                awaitText(COMMENT + 4)
                openReport(COMMENT + 4)
                sessions.selectTemporarily("100", AccountRole.RECOMMEND)
                awaitText(COMMENT + 5)
                assertReportClosed()
                openReport(COMMENT + 5)
                importMain(graph, "renewed")
                awaitText(COMMENT + 6)
                assertReportClosed()
                assertEquals("identify_v1 fixture-report-renewed", replies.last().request().header("authorization"))
                assertEquals(6, replies.size)
                compose.onNodeWithText(COMMENT + 1, useUnmergedTree = true).assertDoesNotExist()
            } finally {
                release.countDown()
                compose.activityRule.scenario.close()
            }
        }
    }

    @Test fun webReportReturnsToTheFormAndExplicitCancelClearsIt() = runBlocking {
        withReplyList { _, calls ->
            openReport()
            fillReport()
            openWebReport()

            pressBack()
            awaitText("请选择举报的理由：")
            compose.onNodeWithText(REPORT_URL).assertDoesNotExist()
            reason().assertIsSelected()
            assertDescription(DESCRIPTION)
            blacklist().assertIsOn()

            compose.onNodeWithText("取消").performClick()
            assertReportClosed()
            openReport()
            assertNewForm()
            assertEquals(listOf(MAIN_LIST to "identify_v1 fixture-report-original"), calls.toList())
        }
    }

    @Test fun renewingMainCredentialsOnTheWebDestinationDiscardsTheOldForm() = runBlocking {
        withReplyList { graph, calls ->
            val before = checkNotNull(graph.sessions.accountFor(AccountRole.MAIN))
            openReport()
            fillReport()
            openWebReport()

            importMain(graph, "renewed")
            val after = checkNotNull(graph.sessions.accountFor(AccountRole.MAIN))
            check(!after.needsLogin)
            assertEquals(before.mid, after.mid)
            assertNotEquals(before.roleKey, after.roleKey)
            compose.onNodeWithText(REPORT_URL).assertIsDisplayed()
            assertReportClosed()

            pressBack()
            awaitText(COMMENT)
            compose.onNodeWithText(REPORT_URL).assertDoesNotExist()
            assertReportClosed()
            openReport()
            assertNewForm()
            assertEquals(listOf(
                MAIN_LIST to "identify_v1 fixture-report-original",
                MAIN_LIST to "identify_v1 fixture-report-renewed",
            ), calls.toList())
        }
    }

    @Test fun oldSuccessCannotCloseAnotherAccountsPendingReport() = runBlocking {
        assertOldResponseLeavesNewReportOpen(oldSucceeds = true, cancelOldForm = true)
    }

    @Test fun oldFailureCannotChangeAnotherAccountsPendingReportAfterSwitchingWithTheFormOpen() = runBlocking {
        assertOldResponseLeavesNewReportOpen(oldSucceeds = false, cancelOldForm = false)
    }

    private suspend fun assertOldResponseLeavesNewReportOpen(oldSucceeds: Boolean, cancelOldForm: Boolean) {
        val releaseA = CountDownLatch(1)
        val releaseB = CountDownLatch(1)
        val owners = CopyOnWriteArrayList<String>()
        val jobs = CopyOnWriteArrayList<Job>()
        try {
            withReplyList(onReportStarted = { jobs.add(it) }, report = { request ->
                val owner = checkNotNull(request.tag(NetworkSession::class.java)?.accessKey)
                val generation = owner.removePrefix("fixture-report-")
                val original = generation == "original"
                val form = request.body as FormBody
                val fields = (0 until form.size).associate { form.name(it) to form.value(it) }
                check(fields["rpid"] == RPID.toString() && fields["reason"] == "22" &&
                    fields["content"] == (if (original) DESCRIPTION else SECOND_DESCRIPTION) && fields["add_blacklist"] == "true" &&
                    fields["csrf"] == "fixture-csrf-$generation" && "csrf_token" !in fields)
                owners += generation
                val gate = if (original) releaseA else releaseB
                if (!gate.await(45, TimeUnit.SECONDS)) throw IOException("Report gate timed out")
                when {
                    !original -> """{"code":-400,"message":"新账号重试"}"""
                    oldSucceeds -> """{"code":0}"""
                    else -> """{"code":-400,"message":"旧账号举报失败"}"""
                }
            }) { graph, _ ->
                fun submit(count: Int, description: String) {
                    openReport()
                    fillReport(description)
                    if (count == 1) withInteractiveWindows { automation ->
                        // Give the single Back event to the loading layer, after the report IME has closed.
                        fun reportWindow() = automation.windows.firstOrNull {
                            it.type == AccessibilityWindowInfo.TYPE_APPLICATION && it.isFocused
                        }?.id
                        fun imeVisible() = automation.windows.any { it.type == AccessibilityWindowInfo.TYPE_INPUT_METHOD }
                        compose.waitUntil("focused report with IME", 5_000) { reportWindow() != null && imeVisible() }
                        val window = checkNotNull(reportWindow())
                        closeSoftKeyboard()
                        compose.waitUntil("report still focused without IME", 5_000) {
                            reportWindow() == window && !imeVisible()
                        }
                        assertDescription(description)
                    }
                    compose.onNodeWithText("确定").performClick()
                    compose.waitUntil(10_000) { owners.size >= count && jobs.size >= count }
                    awaitText("loading...")
                    compose.runOnIdle { check(feedback.loadingIsExist) }
                }
                submit(1, DESCRIPTION)
                InstrumentationRegistry.getInstrumentation().sendKeyDownUpSync(KeyEvent.KEYCODE_BACK)
                compose.waitUntil("single Back dismissed report loading", 10_000) {
                    compose.onAllNodesWithText("loading...").fetchSemanticsNodes(atLeastOneRootRequired = false).isEmpty()
                }
                compose.runOnIdle { check(!feedback.loadingIsExist) }
                assertDescription(DESCRIPTION)
                if (cancelOldForm) {
                    compose.onNodeWithText("取消").performClick()
                    assertReportClosed()
                }
                graph.sessions.importAccounts("""{"300":{"name":"另一账号","accessKey":"fixture-report-second",
                    "type":[1],"cookies":{"SESSDATA":"fixture-cookie-second","bili_jct":"fixture-csrf-second"}}}""")
                graph.sessions.selectTemporarily("300", AccountRole.MAIN)
                compose.waitForIdle()
                awaitText(COMMENT)
                assertReportClosed()
                submit(2, SECOND_DESCRIPTION)
                assertEquals(listOf("original", "second"), owners.toList())
                val (oldReport, newReport) = jobs.toList()
                check(oldReport.isActive && newReport.isActive)
                releaseA.countDown()
                // The interceptor was reached, so completion includes the report's loading finally and result handling.
                compose.waitUntil(10_000) { oldReport.isCompleted }
                check(!oldReport.isCancelled && newReport.isActive)
                compose.runOnIdle { check(feedback.loadingIsExist) }
                compose.onNodeWithText("loading...").assertExists()
                compose.onNodeWithText(COMMENT, useUnmergedTree = true).assertExists()
                compose.onNodeWithText("举报成功").assertDoesNotExist()
                compose.onNodeWithText("旧账号举报失败").assertDoesNotExist()
                reason().assertIsSelected()
                assertDescription(SECOND_DESCRIPTION)
                blacklist().assertIsOn()
                releaseB.countDown()
                awaitText("新账号重试")
                compose.runOnIdle { check(!feedback.loadingIsExist) }
                reason().assertIsSelected()
                assertDescription(SECOND_DESCRIPTION)
                blacklist().assertIsOn()
                compose.onNodeWithText("取消").performClick()
                assertReportClosed()
                assertEquals(listOf("original", "second"), owners.toList())
            }
        } finally {
            releaseA.countDown()
            releaseB.countDown()
        }
    }

    private suspend fun withReplyList(
        report: ((Request) -> String)? = null,
        onReportStarted: ((Job) -> Unit)? = null,
        checkUi: suspend (AppGraph, List<Pair<String, String?>>) -> Unit,
    ) {
        val reply = grpcProto(
            2 to RPID, 3 to 123, 4 to 1, 5 to 200,
            12 to grpcProto(1 to COMMENT), 13 to grpcProto(1 to 200, 2 to AUTHOR),
        )
        val page = grpcFrame(grpcProto(1 to grpcProto(4 to 1), 2 to reply, 3 to grpcProto(1 to 300, 16 to 1)))
        val calls = CopyOnWriteArrayList<Pair<String, String?>>()
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            val path = request.url.encodedPath
            if (report != null && path == BiliEndpoints.replyReport && request.method == "POST") {
                return@addInterceptor Response.Builder().request(request).protocol(Protocol.HTTP_1_1)
                    .code(200).message("OK").body(report(request).toResponseBody()).build()
            }
            calls += path to request.header("authorization")
            if (request.url.toString() != "https://app.bilibili.com$MAIN_LIST" || request.method != "POST") {
                throw IOException("Unexpected request: " + request.method + " " + path)
            }
            val payload = grpcPayload(Buffer().also { checkNotNull(request.body).writeTo(it) }.readByteArray())
            check(payload.contentEquals(grpcProto(1 to 123, 2 to 1, 9 to 2))) { "Unexpected MainList payload" }
            Response.Builder().request(request).protocol(Protocol.HTTP_2).code(200).message("OK")
                .header("grpc-status", "0").body(page.toResponseBody()).build()
        }.build()

        withIsolatedAppGraph(client) { graph ->
            importMain(graph, "original")
            graph.settings.setAll(mapOf("themeMode" to JsonPrimitive(0)))
            withTimeout(10_000) { graph.settings.preferences.first { it.themeMode == ThemeMode.LIGHT } }
            try {
                compose.setContent {
                    PiliPlusTheme(darkTheme = false) {
                        feedback = rememberRootFeedbackState()
                        val roles by graph.sessions.roleAccounts.collectAsStateWithLifecycle()
                        val main = roles[AccountRole.MAIN]?.takeUnless { it.needsLogin }
                        val roleKey = main?.roleKey ?: graph.sessions.guestMainKey
                        val source = rememberReplySource(graph, roleKey)
                        val configuration = remember {
                            SavedStateConfiguration {
                                serializersModule = SerializersModule {
                                    polymorphic(NavKey::class) { subclass(AppRoute::class, AppRoute.serializer()) }
                                }
                            }
                        }
                        val start = remember { AppRoute("reply", mapOf("oid" to "123", "type" to "1", "sort" to "0")) }
                        val stack = rememberNavBackStack(configuration, start)
                        val back: () -> Unit = { if (stack.size > 1) stack.removeAt(stack.lastIndex) }
                        val entries = rememberDecoratedNavEntries(
                            backStack = stack,
                            entryDecorators = listOf(
                                rememberSaveableStateHolderNavEntryDecorator<NavKey>(),
                                rememberViewModelStoreNavEntryDecorator<NavKey>(),
                            ),
                            entryProvider = entryProvider<NavKey> {
                                entry<AppRoute> { route ->
                                    CompositionLocalProvider(
                                        LocalBrowsePageActive provides (stack.lastOrNull() == route),
                                        LocalOnReplyReportStarted provides onReportStarted,
                                    ) {
                                        when (route.name) {
                                            "reply" -> BrowseScreen(route.name, route.arguments, { target, args ->
                                                stack.add(routeFromTarget(target, args))
                                            }, graph.api, currentMid = main?.mid, sessionKey = roleKey,
                                                dataSource = source, showTopBar = false, showRouteLinks = false,
                                                searchSettings = graph.settings, searchFeedback = feedback, onBack = back)
                                            "webview" -> Text(route.arguments.getValue("url"))
                                            else -> error("Unexpected destination: " + route.name)
                                        }
                                    }
                                }
                            },
                        )
                        RootFeedbackHost(feedback) {
                            NavDisplay(entries = entries, onBack = back, modifier = Modifier.fillMaxSize())
                        }
                    }
                }
                awaitText(COMMENT)
                compose.onNodeWithText(AUTHOR, useUnmergedTree = true).assertIsDisplayed()
                checkUi(graph, calls)
                compose.onNodeWithText(COMMENT, useUnmergedTree = true).assertIsDisplayed()
            } finally {
                compose.activityRule.scenario.close()
            }
        }
    }

    private suspend fun importMain(graph: AppGraph, generation: String) {
        graph.sessions.importAccounts("""{"100":{"name":"主账号","accessKey":"fixture-report-$generation",
            "type":[0],"cookies":{"SESSDATA":"fixture-cookie-$generation","bili_jct":"fixture-csrf-$generation"}}}""")
    }

    private fun openReport(comment: String = COMMENT) {
        compose.onNodeWithText(comment, useUnmergedTree = true)
            .assertIsDisplayed().performTouchInput { longClick() }
        compose.onNodeWithText("举报").performClick()
        awaitText("请选择举报的理由：")
    }

    private fun fillReport(description: String = DESCRIPTION) {
        reason().performScrollTo().performClick()
        details().performScrollTo().performTextReplacement(description)
        blacklist().performClick().assertIsOn()
        assertDescription(description)
    }

    private fun openWebReport() {
        compose.onNodeWithContentDescription("网页举报").performClick()
        awaitText(REPORT_URL)
        compose.onNodeWithText(REPORT_URL).assertIsDisplayed()
        assertReportClosed()
    }

    private fun assertReportClosed() {
        compose.onNodeWithText("请选择举报的理由：").assertDoesNotExist()
        compose.onNodeWithContentDescription("网页举报").assertDoesNotExist()
        details().assertDoesNotExist()
        blacklist().assertDoesNotExist()
    }

    private fun assertNewForm() {
        reason().assertIsNotSelected()
        details().assertDoesNotExist()
        blacklist().assertIsOff()
        reason().performScrollTo().performClick()
        assertDescription("")
        compose.onNodeWithText("取消").performClick()
        assertReportClosed()
    }

    private fun reason() = compose.onNodeWithText("虚假不实信息*")
    private fun details() = compose.onNode(hasSetTextAction())
    private fun blacklist() = compose.onNodeWithText(" 拉黑该用户")

    private fun assertDescription(expected: String) {
        assertEquals(expected, details().fetchSemanticsNode().config[SemanticsProperties.EditableText].text)
    }

    private fun awaitText(text: String) {
        compose.waitUntil(10_000) {
            compose.onAllNodesWithText(text, useUnmergedTree = true)
                .fetchSemanticsNodes(atLeastOneRootRequired = false).isNotEmpty()
        }
    }

    private companion object {
        const val MAIN_LIST = "/bilibili.main.community.reply.v1.Reply/MainList"
        const val RPID = 9007199254740993L
        const val AUTHOR = "举报夹具评论作者"
        const val COMMENT = "举报夹具主评论"
        const val DESCRIPTION = "具体说明和出现位置"
        const val SECOND_DESCRIPTION = "第二个账号独立填写的说明"
        const val REPORT_URL = "https://www.bilibili.com/h5/comment/report?oid=123&pageType=1" +
            "&rpid=9007199254740993&platform=android&build=8430300&native.theme=1&night=0"
    }
}
