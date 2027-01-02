package com.example.piliplus

import android.view.KeyEvent
import android.view.accessibility.AccessibilityWindowInfo
import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.text.TextRange
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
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
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class FollowSearchNavigationTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()
    private val incoming = mutableStateOf<AppRoute?>(null)
    private val searches = CopyOnWriteArrayList<String>()
    private val cards = CopyOnWriteArrayList<String>()
    private val unexpected = CopyOnWriteArrayList<String>()
    private val releaseOld = CountDownLatch(1)
    private var retrySecondPage = false
    private var pageTwoName: String? = null

    @Test fun ownerSearchAppendsShortPagesUntilTheFirstEmptyPage() = withFollowing {
        submitSearch()
        awaitText("结果100甲")
        awaitText("结果100乙")
        await("empty third page") { searches.size >= 3 && idle() }
        compose.onNodeWithText("结果100甲").assertIsDisplayed()
        compose.onNodeWithText("结果100乙").assertIsDisplayed()
        compose.onNodeWithContentDescription("返回").performClick()
        awaitText("关注列表100-100")
        awaitTitle("我的关注")
        assertEquals(listOf("100:1", "100:2", "100:3"), searches.toList())
    }

    @Test fun reenteringTheLastSearchRowRetriesPageTwoAndKeepsIdenticalMembers() {
        retrySecondPage = true
        withFollowing {
            submitSearch()
            awaitText("匹配1")
            val list = searchResults()
            compose.onNodeWithText("匹配20").assertIsNotDisplayed()
            assertEquals(listOf("100:1"), searches.toList())
            list.performScrollToIndex(19)
            await("first page two request failed") { searches.size >= 2 && idle() }
            awaitText("匹配20")
            compose.onNodeWithText("续页失败", substring = true).assertDoesNotExist()
            compose.onNodeWithText("点击重试").assertDoesNotExist()
            list.performScrollToIndex(0)
            awaitText("匹配1")
            compose.onNodeWithText("匹配20").assertIsNotDisplayed()
            assertEquals(listOf("100:1", "100:2"), searches.toList())

            list.performScrollToIndex(19)
            await("page two requested again") { searches.size >= 3 }
            assertEquals(listOf("100:1", "100:2", "100:2"), searches.take(3))
            await("appended search rows visible or scrollable") {
                val range = list.fetchSemanticsNode().config[SemanticsProperties.VerticalScrollAxisRange]
                range.value() < range.maxValue() || compose.onNodeWithText("匹配21").isDisplayed()
            }
            list.performScrollToIndex(21)
            awaitText("匹配21")
            compose.onAllNodesWithText("匹配20").assertCountEquals(2).apply {
                onFirst().assertIsDisplayed()
                onLast().assertIsDisplayed()
            }
            await("empty third page after retry") { searches.size >= 4 && idle() }
            assertEquals(listOf("100:1", "100:2", "100:2", "100:3"), searches.toList())
        }
    }

    @Test fun editingWithoutSubmittingUsesTheCurrentNameOnlyAtTheLastRow() = checkEditedSearch("乙")

    @Test fun deletingAllTextByKeyboardStillPagesThroughFollowSearch() = checkEditedSearch("")

    @Test fun systemDeleteOnSelectedQueryRequestsTheEmptyNameOnlyAtTheLastRow() =
        checkEditedSearch("", systemDelete = true)

    @OptIn(ExperimentalTestApi::class)
    private fun checkEditedSearch(name: String, systemDelete: Boolean = false) = withFullFirstPage(name) { input ->
        if (name.isEmpty()) {
            input.performClick().assertIsFocused()
            if (systemDelete) withInteractiveWindows { automation ->
                await("focused follow-search window and IME before selecting the query") {
                    val windows = automation.windows
                    windows.any { it.type == AccessibilityWindowInfo.TYPE_APPLICATION && it.isFocused } &&
                        windows.any { it.type == AccessibilityWindowInfo.TYPE_INPUT_METHOD }
                }
            }
            input.performSemanticsAction(SemanticsActions.SetSelection) { assertTrue(it(0, QUERY.length, true)) }
            // Verify the selection has reached the field before dispatching one hardware backspace.
            assertEquals(TextRange(0, QUERY.length), input.fetchSemanticsNode().config[SemanticsProperties.TextSelectionRange])
            if (systemDelete) InstrumentationRegistry.getInstrumentation().sendKeyDownUpSync(KeyEvent.KEYCODE_DEL)
            else input.performKeyInput { pressKey(Key.Backspace) }
            assertEquals(TextRange(0), input.fetchSemanticsNode().config[SemanticsProperties.TextSelectionRange])
        } else {
            input.performTextReplacement(name)
        }
        assertEquals(name, input.fetchSemanticsNode().config[SemanticsProperties.EditableText].text)
        compose.onNodeWithText("匹配1").assertIsDisplayed()
        compose.onNodeWithText("匹配20").assertIsNotDisplayed()
        await("edit settled before scrolling") { idle() }
        assertEquals(listOf("100:1"), searches.toList())

        val list = searchResults()
        list.performScrollToIndex(19)
        awaitText("匹配20")
        await("page two appended after editing") {
            val range = list.fetchSemanticsNode().config[SemanticsProperties.VerticalScrollAxisRange]
            searches.size >= 2 && (range.value() < range.maxValue() || compose.onNodeWithText("匹配21").isDisplayed())
        }
        list.performScrollToIndex(20)
        awaitText("匹配21")
        list.performScrollToIndex(0)
        awaitText("匹配1")
        assertEquals(listOf("100:1", "100:2"), searches.toList())
    }

    @Test fun clearButtonDiscardsResultsAndStopsPaging() = withFullFirstPage(QUERY) { input ->
        compose.onNodeWithContentDescription("清空").assertIsDisplayed().performClick()
        assertEquals("", input.fetchSemanticsNode().config[SemanticsProperties.EditableText].text)
        compose.onNode(hasScrollToIndexAction() and hasAnyDescendant(hasText("没有数据")))
            .performTouchInput { swipeUp() }
        compose.onAllNodesWithText("匹配", substring = true).assertCountEquals(0)
        await("clear settled") { idle() }
        assertEquals(listOf("100:1"), searches.toList())
    }

    private fun withFullFirstPage(expectedName: String, verify: (SemanticsNodeInteraction) -> Unit) {
        pageTwoName = expectedName
        withFollowing {
            submitSearch()
            awaitText("匹配1")
            compose.onNodeWithText("匹配20").assertIsNotDisplayed()
            assertEquals(listOf("100:1"), searches.toList())
            verify(compose.onNode(hasSetTextAction()).assertIsDisplayed())
        }
    }

    private fun searchResults() = compose.onNode(hasScrollToIndexAction() and
        SemanticsMatcher.keyIsDefined(SemanticsProperties.VerticalScrollAxisRange) and
        hasAnyDescendant(hasText("匹配", substring = true)))

    @Test fun ownerOpensBlacklistManagementFromMore() = withFollowing {
        compose.onNodeWithContentDescription("更多").assertIsDisplayed().performClick()
        awaitText("黑名单管理")
        compose.onNodeWithText("黑名单管理").performClick()
        awaitText("本地")
        compose.onNodeWithTag("page-frame-title").assertTextEquals("黑名单管理")
        compose.onNodeWithText("本地").assertIsSelected()
        compose.onNodeWithText("在线").assertIsDisplayed().assertIsNotSelected()
        compose.onNodeWithContentDescription("返回").performClick()
        awaitText("关注列表100-100")
        awaitTitle("我的关注")
        assertEquals(emptyList<String>(), searches.toList())
    }

    @Test fun anotherMembersListHasNeitherOwnerAction() = withFollowing(target = 200) {
        assertNoOwnerActions()
        compose.runOnIdle {
            incoming.value = routeFromTarget("/follow", mapOf("mid" to "200", "name" to "传入昵称"))
        }
        awaitTitle("传入昵称的关注")
        awaitText("关注列表200-100")
        assertNoOwnerActions()
        assertEquals(listOf("100:200"), cards.toList())
        assertEquals(emptyList<String>(), searches.toList())
    }

    @Test fun switchingMainPopsTheOldSearchBeforeItsResponse() = changeOwner(reimport = false)

    @Test fun reimportingTheSameMidPopsTheOldSearchBeforeItsResponse() = changeOwner(reimport = true)

    private fun changeOwner(reimport: Boolean) = withFollowing(holdFirst = true) { graph ->
        submitSearch()
        await("old request blocked") { searches.isNotEmpty() }
        assertEquals(listOf("100:1"), searches.toList())
        val sessions = graph.sessions
        val role = AccountRole.MAIN
        val old = checkNotNull(sessions.accountFor(role))
        if (reimport) sessions.importAccounts(account(100, role, credential = 300))
        else sessions.selectTemporarily("200", role)
        val next = checkNotNull(sessions.accountFor(role))
        assertNotEquals(old.roleKey, next.roleKey)
        assertEquals(if (reimport) 100L else 200L, next.mid)
        val credential = if (reimport) 300 else 200
        awaitText("关注列表100-$credential")
        compose.onNode(hasSetTextAction()).assertDoesNotExist()
        if (!reimport) {
            awaitTitle("名片100的关注")
            assertEquals(listOf("200:100"), cards.toList())
            assertNoOwnerActions()
            compose.runOnIdle { incoming.value = routeFromTarget("/follow", mapOf("mid" to "200")) }
            awaitText("关注列表200-200")
        }
        awaitTitle("我的关注")
        submitSearch()
        awaitText("结果${credential}甲")
        awaitText("结果${credential}乙")
        await("new search reached empty page") { searches.size >= 4 }
        releaseOld.countDown()
        await("late response drained") { idle() }
        compose.waitForIdle()
        compose.onNodeWithText("结果100甲").assertDoesNotExist()
        compose.onNodeWithText("结果${credential}甲").assertIsDisplayed()
        compose.onNodeWithText("结果${credential}乙").assertIsDisplayed()
        assertEquals(listOf("100:1", "$credential:1", "$credential:2", "$credential:3"), searches.toList())
    }

    private fun assertNoOwnerActions() {
        compose.onNodeWithContentDescription("搜索").assertDoesNotExist()
        compose.onNodeWithContentDescription("更多").assertDoesNotExist()
        compose.onNodeWithText("黑名单管理").assertDoesNotExist()
        compose.onNodeWithText("黑名单").assertDoesNotExist()
    }

    private fun submitSearch() {
        compose.onNodeWithContentDescription("搜索").assertIsDisplayed().performClick()
        await("follow search input") { compose.onAllNodes(hasSetTextAction()).fetchSemanticsNodes().size == 1 }
        val input = compose.onNode(hasSetTextAction()).assertIsDisplayed()
        assertEquals("", input.fetchSemanticsNode().config[SemanticsProperties.EditableText].text)
        input.performTextInput(QUERY)
        assertEquals(QUERY, input.fetchSemanticsNode().config[SemanticsProperties.EditableText].text)
        compose.onNodeWithContentDescription("搜索").performClick()
    }

    private fun await(reason: String, ready: () -> Boolean) = compose.waitUntil(reason, 10_000) {
        assertEquals(emptyList<String>(), unexpected.toList())
        ready()
    }

    private fun awaitTitle(title: String) {
        val match = hasTestTag("page-frame-title") and hasText(title)
        await(title) { compose.onAllNodes(match).fetchSemanticsNodes().size == 1 }
        compose.onNode(match).assertIsDisplayed().assertTextEquals(title)
    }

    private fun awaitText(text: String) {
        await(text) {
            compose.onAllNodesWithText(text, useUnmergedTree = true)
                .fetchSemanticsNodes(atLeastOneRootRequired = false).size == 1
        }
        compose.onNodeWithText(text, useUnmergedTree = true).assertIsDisplayed()
    }

    private fun withFollowing(target: Int = 100, holdFirst: Boolean = false, verify: suspend (AppGraph) -> Unit) = runBlocking {
        if (!holdFirst) releaseOld.countDown()
        withIsolatedAppGraph(client) { graph ->
            graph.settings.setAll(mapOf(
                "navBarSort" to JsonArray(listOf(JsonPrimitive(2))),
                "mineTabs" to JsonArray(emptyList()),
            ))
            graph.sessions.importAccounts(account(100, AccountRole.MAIN))
            graph.sessions.importAccounts(account(200, AccountRole.HEARTBEAT))
            assertEquals(100L, graph.sessions.accountFor(AccountRole.MAIN)?.mid)
            incoming.value = routeFromTarget("/follow", mapOf("mid" to target.toString()))
            try {
                compose.setContent {
                    val preferences by graph.settings.preferences.collectAsStateWithLifecycle()
                    PiliPlusTheme { PiliPlusApp(graph, preferences, incoming.value) { incoming.value = null } }
                }
                awaitText("关注列表$target-100")
                awaitTitle(if (target == 100) "我的关注" else "名片${target}的关注")
                verify(graph)
            } finally {
                releaseOld.countDown()
                compose.activityRule.scenario.close()
            }
        }
        assertEquals(emptyList<String>(), unexpected.toList())
    }

    private fun idle() = client.dispatcher.runningCallsCount() == 0 && client.dispatcher.queuedCallsCount() == 0

    private val client = OkHttpClient.Builder().readTimeout(65, TimeUnit.SECONDS).addInterceptor { chain ->
        val request = chain.request()
        val url = request.url
        fun response(body: String) = Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(200).message("OK")
            .body(body.toResponseBody()).build()
        fun reject(reason: String): Nothing {
            val message = "$reason: ${request.method} ${url.encodedPath}"
            unexpected += message
            throw IOException(message)
        }
        if (request.method != "GET" || !url.isHttps || url.host != "api.bilibili.com" || url.port != 443)
            reject("Unexpected request")
        val session = request.tag(NetworkSession::class.java) ?: reject("Missing session")
        val credential = when (session.accessKey) {
            "key-100" -> 100
            "key-200" -> 200
            "key-300" -> 300
            else -> reject("Unknown credentials")
        }
        val mid = if (credential == 300) 100 else credential
        if (session.cookieHeader(url.toString()).orEmpty().split("; ").sorted() !=
            listOf("SESSDATA=cookie-$credential", "bili_jct=csrf-$credential")) reject("Wrong cookies")
        val pn = url.queryParameter("pn")
        val data = when (url.encodedPath) {
            BiliEndpoints.userInfo -> """{"isLogin":true,"mid":$mid,"uname":"夹具$mid","wbi_img":{
                "img_url":"https://i.invalid/7cd084941338484aae1ad9425b84077c.png",
                "sub_url":"https://i.invalid/4932caff0ff746eab6f01bf08b70ac45.png"}}"""
            BiliEndpoints.userStatOwner -> """{"dynamic_count":0}"""
            BiliEndpoints.memberCardInfo -> {
                val target = url.queryParameterValues("mid").singleOrNull()
                val card = "$credential:$target"
                if (card != "100:200" && card != "200:100") reject("Unexpected member card $card")
                cards += card
                """{"card":{"name":"名片$target"}}"""
            }
            BiliEndpoints.followings -> {
                if (pageTwoName != null && searches.isNotEmpty()) reject("Left follow search for ordinary followings")
                val target = url.queryParameter("vmid")
                if (pn != "1" || target !in setOf("100", "200")) reject("Unexpected following list")
                page(71, "关注列表$target-$credential")
            }
            BiliEndpoints.blackList -> if (credential == 100 && pn == "1") EMPTY else reject("Unexpected blacklist")
            BiliEndpoints.followSearch -> {
                val name = if (pn == "2") pageTwoName ?: QUERY else QUERY
                val fields = mapOf("vmid" to mid.toString(), "name" to name, "ps" to "20", "order" to "desc",
                    "order_type" to "attention", "gaia_source" to "main_web", "web_location" to "333.999")
                if (url.querySize != fields.size + 3 || fields.any { (k, v) -> url.queryParameterValues(k) != listOf(v) } ||
                    url.queryParameter("wts")?.toLongOrNull() == null || url.queryParameter("w_rid").isNullOrBlank())
                    reject("Wrong search query pn=$pn name=${url.queryParameterValues("name")} ${url.queryParameterNames}")
                searches += "$credential:$pn"
                if (credential == 100 && pn == "1" && !releaseOld.await(60, TimeUnit.SECONDS)) reject("Old request timed out")
                if (retrySecondPage && pn == "2" && searches.size == 2)
                    return@addInterceptor response("""{"code":-500,"message":"续页失败"}""")
                when (pn) {
                    "1" -> if (retrySecondPage || pageTwoName != null) members(1..20) else page(42, "结果${credential}甲")
                    "2" -> when {
                        retrySecondPage -> members(20..21)
                        pageTwoName != null -> members(21..40)
                        else -> page(73, "结果${credential}乙")
                    }
                    "3" -> EMPTY
                    else -> reject("Unexpected page $pn")
                }
            }
            else -> reject("Unexpected endpoint")
        }
        response("""{"code":0,"data":$data}""")
    }.build()

    private companion object {
        const val QUERY = "关注 + 甲"
        const val EMPTY = """{"list":[]}"""

        fun members(ids: IntRange) = ids.joinToString(",", """{"list":[""", "]}") { id ->
            """{"mid":$id,"uname":"匹配$id","face":""}"""
        }

        fun page(id: Int, name: String) = """{"total":1,"list":[{"mid":$id,"uname":"$name","face":""}]}"""

        fun account(mid: Int, role: AccountRole, credential: Int = mid) = """{"$mid":{"name":"夹具$mid","type":[${role.ordinal}],
            "accessKey":"key-$credential","cookies":{"SESSDATA":"cookie-$credential","bili_jct":"csrf-$credential"}}}"""
    }
}
