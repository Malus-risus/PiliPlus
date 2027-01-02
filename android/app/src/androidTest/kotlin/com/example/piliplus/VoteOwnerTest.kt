package com.example.piliplus

import android.view.KeyEvent
import android.view.accessibility.AccessibilityWindowInfo
import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.test.espresso.Espresso.pressBack
import androidx.test.platform.app.InstrumentationRegistry
import com.example.piliplus.core.data.AccountRole
import com.example.piliplus.core.designsystem.PiliPlusTheme
import com.example.piliplus.core.network.BiliEndpoints
import com.example.piliplus.core.network.BiliHttp
import com.example.piliplus.core.network.NetworkSession
import java.io.IOException
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.*
import okhttp3.Call
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class VoteOwnerTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()
    private enum class Change { SWITCH, RETURN, REIMPORT }

    private val voters = CopyOnWriteArrayList<Long>()
    private val calls = CopyOnWriteArrayList<String>()
    private val posts = CopyOnWriteArrayList<Call>()
    private val releaseOld = CountDownLatch(1)
    private val releaseNew = CountDownLatch(1)
    private val oldReturned = CountDownLatch(1)
    private val expiryHandled = CountDownLatch(1)
    private val submit get() = compose.onNode(hasText("投票") and hasClickAction())

    @Test fun returningToSameMainInvalidatesTheOldChoiceAndSubmitButton() = checkVote(renew = false)

    @Test fun reimportingSameUidInvalidatesTheOldChoiceAndSubmitButton() = checkVote(renew = true)

    @Test fun lateSuccessAfterTemporaryMainSwitch() = lateVote(Change.SWITCH, 0)
    @Test fun lateFailureAfterTemporaryMainSwitch() = lateVote(Change.SWITCH, -400)
    @Test fun lateSuccessAfterReturningToSameMain() = lateVote(Change.RETURN, 0)
    @Test fun lateFailureAfterReturningToSameMain() = lateVote(Change.RETURN, -400)
    @Test fun lateExpiryAfterReturningToSameMain() = lateVote(Change.RETURN, -101)
    @Test fun lateSuccessAfterSameUidReimport() = lateVote(Change.REIMPORT, 0)
    @Test fun lateFailureAfterSameUidReimport() = lateVote(Change.REIMPORT, -400)
    @Test fun lateExpiryAfterSameUidReimport() = lateVote(Change.REIMPORT, -101)

    @Test fun successCompletesWithoutReloadOrResubmission() = withVote {
        select("选项1")
        compose.onNodeWithText("显示比例").performClick()
        compose.onNodeWithText("0%").assertIsDisplayed()
        val submitPosition = submit.fetchSemanticsNode().boundsInRoot.center
        submit.performClick()
        awaitCompleted()
        compose.onNodeWithText("100%").assertIsDisplayed()
        // The button is detached after success. Repeat the touch on the surviving screen.
        compose.onNode(isRoot() and hasAnyDescendant(hasText("已完成")), useUnmergedTree = true)
            .performTouchInput { click(submitPosition) }
        awaitCompleted()
        assertEquals(listOf("GET:a", "POST:a:1"), calls.toList())
        assertEquals(listOf(100L), voters.toList())
    }

    @Test fun picturePreviewAndMemberReturnKeepTheAnonymousBallot() = withVote(pictures = true) {
        val choice = compose.onNodeWithText("选项1")
        choice.assert(hasAnyAncestor(isDialog())).performTouchInput { longClick() }
        compose.onNodeWithContentDescription("图片 1/2").assertIsDisplayed().performClick()
        choice.assertIsOff()
        openMemberFromAnonymousBallot()
        pressBack()
        compose.waitUntil("return to followees", 10_000) { compose.onNodeWithText("关注用户").isDisplayed() }
        compose.onNodeWithText("选项2、选项1").assertIsDisplayed()
        pressBack()
        compose.onNodeWithText("关注用户").assertDoesNotExist()
        choice.assertIsOn()
        compose.onNodeWithText("匿名").assertIsOn()
        compose.onNodeWithText("显示比例").assertIsOn()
        compose.onNodeWithText("1 / 1").assertIsDisplayed()
        submit.assertIsEnabled()
        compose.onNodeWithText("25%").assertIsDisplayed()
        compose.onNodeWithText("75%").assertIsDisplayed()
        submit.performClick()
        awaitCompleted()
        withInteractiveWindows { automation ->
            fun focusedWindow() = automation.windows.firstOrNull {
                it.type == AccessibilityWindowInfo.TYPE_APPLICATION && it.isFocused
            }?.id
            compose.waitUntil("completed ballot focused", 5_000) { focusedWindow() != null }
            val ballot = checkNotNull(focusedWindow())
            choice.performTouchInput { longClick() }
            val preview = compose.onNodeWithContentDescription("图片 1/2")
            preview.assertIsDisplayed().performClick()
            preview.assertDoesNotExist()
            compose.waitUntil("preview returned focus to ballot", 5_000) { focusedWindow() == ballot }
            InstrumentationRegistry.getInstrumentation().sendKeyDownUpSync(KeyEvent.KEYCODE_BACK)
        }
        compose.waitUntil("back to caller", 10_000) { compose.onAllNodes(isDialog()).fetchSemanticsNodes().isEmpty() }
        assertEquals(listOf("GET:a", "POST:a:1"), calls.toList())
        assertEquals(listOf(100L), voters.toList())
    }

    @Test fun memberReturnAfterSwitchingMainBackDiscardsTheSavedBallot() = withVote(pictures = true) { graph ->
        openMemberFromAnonymousBallot()
        graph.sessions.selectTemporarily("200", AccountRole.MAIN)
        graph.sessions.selectTemporarily("100", AccountRole.MAIN)
        pressBack()
        compose.waitUntil("followees for the new MAIN session", 10_000) {
            compose.onNodeWithContentDescription("关注的人的投票").isDisplayed()
        }
        compose.onNodeWithText("关注用户").assertDoesNotExist()
        compose.onNodeWithText("选项1").assertIsOff()
        compose.onNodeWithText("匿名").assertIsOff()
        compose.onNodeWithText("显示比例").assertIsOff()
        submit.assertIsNotEnabled()
        assertEquals(listOf("GET:a", "GET:a"), calls.toList())
    }

    private fun openMemberFromAnonymousBallot() {
        select("选项1")
        compose.onNodeWithText("匿名").performClick().assertIsOn()
        compose.onNodeWithText("显示比例").performClick()
        compose.onNodeWithText("25%").assertIsDisplayed()
        compose.onNodeWithText("75%").assertIsDisplayed()
        val friends = compose.onNodeWithContentDescription("关注的人的投票")
        compose.waitUntil("followee choices", 10_000) { friends.isDisplayed() }
        friends.performClick()
        compose.onNodeWithText("选项2、选项1").assertIsDisplayed()
        compose.onNodeWithText("关注用户").performClick()
        compose.waitUntil("member covers the vote", 10_000) {
            compose.onAllNodes(isDialog()).fetchSemanticsNodes().isEmpty() &&
                compose.onNodeWithText("成员300").isDisplayed()
        }
    }

    @Test fun failureKeepsChoiceAndAllowsRetry() = withVote(firstCode = -400) {
        select("选项1")
        submit.performClick()
        awaitFailure()
        assertEquals(listOf("GET:a", "POST:a:1"), calls.toList())
        compose.onNodeWithText("选项1").assertIsOn().assertIsEnabled()
        compose.onNodeWithText("新投票失败", useUnmergedTree = true).assertIsDisplayed()
        submit.performTouchInput { click() }
        compose.waitUntil("retry reached the vote endpoint", 10_000) { posts.size >= 2 }
        awaitCompleted()
        assertEquals(listOf("GET:a", "POST:a:1", "POST:a:1"), calls.toList())
        assertEquals(listOf(100L, 100L), voters.toList())
    }

    private fun checkVote(renew: Boolean) = withVote {
        val sessions = it.sessions
        select("选项1")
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
        assertTrue(voters.isEmpty())
        select("选项2")
        submit.performClick()
        awaitCompleted("选项2")
        val ownerLabel = if (renew) "a-renewed" else "a"
        assertEquals(listOf("GET:a", "GET:$ownerLabel", "POST:$ownerLabel:1"), calls.toList())
        assertEquals(listOf(100L), voters.toList())
    }

    private fun lateVote(change: Change, code: Int) = withVote(firstCode = code, late = true) { graph ->
        val sessions = graph.sessions
        val role = AccountRole.MAIN
        val first = checkNotNull(sessions.accountFor(role))
        sendVote("选项1", 1)
        val old = posts.single()
        val initial = listOf("GET:a", "POST:a:1")
        assertEquals(initial, calls.toList())
        val expected = initial + when (change) {
            Change.SWITCH -> {
                sessions.selectTemporarily("200", role)
                listOf("GET:b", "POST:b:2")
            }
            Change.RETURN -> {
                sessions.selectTemporarily("200", role)
                awaitChoice("选项2")
                assertEquals(200L, sessions.accountFor(role)?.mid)
                sessions.selectTemporarily("100", role)
                listOf("GET:b", "GET:a", "POST:a:3")
            }
            Change.REIMPORT -> {
                sessions.importAccounts(roleAccountFixture(100, "a-renewed", role))
                listOf("GET:a-renewed", "POST:a-renewed:2")
            }
        }
        val next = checkNotNull(sessions.accountFor(role))
        assertNotEquals(first.roleKey, next.roleKey)
        assertEquals(if (change == Change.SWITCH) 200L else 100L, next.mid)
        val label = if (change == Change.RETURN) "选项3" else "选项2"
        awaitChoice(label)
        sendVote(label, 2)
        val dispatcher = graph.api.httpClient.dispatcher
        fun assertPending() {
            assertEquals(expected, calls.toList())
            assertEquals(listOf(100L, next.mid), voters.toList())
            assertTrue(posts[1] in dispatcher.runningCalls())
            assertFalse(posts[1].isCanceled())
            submit.assertIsNotEnabled()
            compose.onNodeWithText("1 / 1").assertIsDisplayed()
            compose.onNodeWithText(label).assertIsDisplayed().assertIsOn().assertIsNotEnabled()
            compose.onNodeWithText("选项1").assertDoesNotExist()
            compose.onNodeWithText("已完成").assertDoesNotExist()
            compose.onNodeWithText("投票成功", useUnmergedTree = true).assertDoesNotExist()
            compose.onNodeWithText("旧投票失败", useUnmergedTree = true).assertDoesNotExist()
            compose.onNodeWithText("新投票失败", useUnmergedTree = true).assertDoesNotExist()
        }
        assertPending()
        assertTrue(old in dispatcher.runningCalls())
        val oldSession = checkNotNull(old.request().tag(NetworkSession::class.java))
        assertTrue("old MAIN binding must be inactive", oldSession.accessKey == null)
        releaseOld.countDown()
        compose.waitUntil("old vote callback finished", 10_000) {
            oldReturned.count == 0L && old !in dispatcher.runningCalls()
        }
        assertFalse(old.isCanceled())
        if (code == -101) assertTrue("old session saw -101", expiryHandled.await(10, TimeUnit.SECONDS))
        compose.waitForIdle()
        assertPending()

        releaseNew.countDown()
        awaitFailure()
        compose.onNodeWithText("旧投票失败", useUnmergedTree = true).assertDoesNotExist()
        compose.onNodeWithText(label).assertIsOn().assertIsEnabled().performClick().assertIsOff()
        submit.assertIsNotEnabled()
        compose.onNodeWithText("0 / 1").assertIsDisplayed()
        assertTrue(sessions.ownsPage(next.roleKey))
        assertFalse(sessions.accounts.value.single { it.mid == 100L }.needsLogin)
        assertEquals(expected, calls.toList())
        assertEquals(listOf(100L, next.mid), voters.toList())
    }

    private fun select(label: String) {
        submit.assertIsNotEnabled()
        compose.onNodeWithText("0 / 1").assertIsDisplayed()
        compose.onNodeWithText(label).assertIsOff().performClick().assertIsOn()
        compose.onNodeWithText("1 / 1").assertIsDisplayed()
        submit.assertIsEnabled()
    }

    private fun sendVote(label: String, count: Int) {
        select(label)
        submit.performClick()
        compose.waitUntil("vote $count in flight", 10_000) { posts.size >= count }
        submit.assertIsNotEnabled()
    }

    private fun awaitChoice(label: String) {
        compose.waitUntil("vote loaded for $label", 10_000) {
            compose.onAllNodesWithText(label).fetchSemanticsNodes().size == 1
        }
    }

    private fun awaitCompleted(label: String = "选项1") {
        compose.waitUntil("vote completed", 10_000) { compose.onNodeWithText("已完成").isDisplayed() }
        submit.assertDoesNotExist()
        compose.onNodeWithText(label).assertIsOn().assertIsNotEnabled()
        compose.onNodeWithText("投票成功", useUnmergedTree = true).assertDoesNotExist()
    }

    private fun awaitFailure() {
        compose.waitUntil("current vote feedback", 10_000) {
            compose.onNodeWithText("新投票失败", useUnmergedTree = true).isDisplayed()
        }
        compose.onNodeWithText("1 / 1").assertIsDisplayed()
        submit.assertIsEnabled()
    }

    private fun withVote(firstCode: Int = 0, late: Boolean = false, pictures: Boolean = false,
        block: suspend (AppGraph) -> Unit) = runBlocking {
        val reads = AtomicInteger()
        fun info(option: Int, label: Int, voted: Boolean): String {
            val options = if (pictures) """
                "type":1,"options":[{"opt_idx":1,"opt_desc":"选项1","cnt":1,"img_url":"//example.invalid/a"},
                    {"opt_idx":2,"opt_desc":"选项2","cnt":3,"img_url":"//example.invalid/b"}]
            """ else """
                "options":[{"opt_idx":$option,"opt_desc":"选项$label","cnt":${if (voted) 1 else 0}}]
            """
            val vote = """
                "vote_id":55,"title":"选择","choice_cnt":1,"end_time":4102444800,$options
            """
            return if (voted) """{"vote_info":{$vote,"my_votes":[$option]}}"""
            else """{"vote_info":{$vote},"my_votes":[]}"""
        }
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            val session = request.tag(NetworkSession::class.java)
            val owner = when (session?.accessKey) {
                "key-a" -> "a"
                "key-b" -> "b"
                "key-a-renewed" -> "a-renewed"
                else -> "invalid"
            }
            var code = 0
            var old = false
            val data = when (request.url.encodedPath) {
                BiliEndpoints.userInfo -> """{"isLogin":true,"mid":${if (owner == "b") 200 else 100},"uname":"用户",
                    "wbi_img":{"img_url":"https://example.invalid/0123456789abcdef0123456789abcdef.png",
                    "sub_url":"https://example.invalid/fedcba9876543210fedcba9876543210.png"}}"""
                BiliEndpoints.userStatOwner -> """{"dynamic_count":0}"""
                BiliEndpoints.memberInfo -> {
                    val mid = request.url.queryParameter("mid")
                    """{"mid":$mid,"name":"成员$mid"}"""
                }
                BiliEndpoints.memberCardInfo, BiliEndpoints.userStat, BiliEndpoints.relation -> "{}"
                BiliEndpoints.followeeVotes.removePrefix(BiliHttp.tUrl) -> {
                    if (pictures && owner == "a" && request.url.queryParameter("vote_id") == "55")
                        """{"votes":[{"uid":300,"name":"关注用户","votes":[2,1]}]}"""
                    else """{"votes":[]}"""
                }
                BiliEndpoints.voteInfo -> {
                    val number = reads.incrementAndGet()
                    calls += if (request.url.queryParameter("vote_id") == "55") "${request.method}:$owner" else "invalid read"
                    info(if (late) number else 1, number, false)
                }
                BiliEndpoints.doVote -> {
                    val body = Buffer().also { checkNotNull(request.body).writeTo(it) }
                    val payload = Json.parseToJsonElement(body.readUtf8()).jsonObject
                    val option = payload.getValue("votes").jsonArray.single().jsonPrimitive.int
                    val mid = payload.getValue("voter_uid").jsonPrimitive.long
                    val csrf = "csrf-$owner"
                    val valid = payload["status"] == JsonPrimitive(if (pictures) 1 else 0) &&
                        request.url.queryParameter("csrf") == csrf && payload["csrf"] == JsonPrimitive(csrf) &&
                        payload["csrf_token"] == JsonPrimitive(csrf) && payload["vote_id"] == JsonPrimitive(55)
                    calls += if (valid) "${request.method}:$owner:$option" else "invalid vote"
                    voters += mid
                    posts += chain.call()
                    val first = posts.size == 1
                    old = late && first
                    code = if (first) firstCode else if (late) -400 else 0
                    if (late) {
                        val gate = if (old) releaseOld else releaseNew
                        if (!gate.await(60, TimeUnit.SECONDS)) throw IOException("vote gate timed out")
                    }
                    info(option, if (late) option else reads.get(), true)
                }
                else -> throw IOException("Unexpected endpoint ${request.url.encodedPath}")
            }
            val message = if (old) "旧投票失败" else "新投票失败"
            val result = if (code == 0) """{"code":0,"data":$data}""" else """{"code":$code,"message":"$message"}"""
            // The transport callback can finish before the API client handles -101 on its IO dispatcher.
            val responseRequest = if (code == -101) {
                val bound = checkNotNull(session)
                request.newBuilder().tag(NetworkSession::class.java, object : NetworkSession by bound {
                    override fun onAuthenticationExpired() {
                        bound.onAuthenticationExpired()
                        expiryHandled.countDown()
                    }
                }).build()
            } else request
            Response.Builder().request(responseRequest).protocol(Protocol.HTTP_1_1).code(200).message("Fixture")
                .body(result.toResponseBody()).build().also { if (old) oldReturned.countDown() }
        }.build()
        withIsolatedAppGraph(client) { graph ->
            graph.settings.setAll(mapOf("navBarSort" to JsonArray(listOf(JsonPrimitive(2))),
                "mineTabs" to JsonArray(emptyList())))
            val sessions = graph.sessions
            sessions.importAccounts(roleAccountFixture(100, "a", AccountRole.MAIN))
            sessions.importAccounts(roleAccountFixture(200, "b", AccountRole.HEARTBEAT))
            val incoming = mutableStateOf<AppRoute?>(AppRoute("vote", mapOf("id" to "55")))
            try {
                compose.setContent {
                    val preferences by graph.settings.preferences.collectAsStateWithLifecycle()
                    PiliPlusTheme { PiliPlusApp(graph, preferences, incoming.value) { incoming.value = null } }
                }
                awaitChoice("选项1")
                block(graph)
            } finally {
                releaseOld.countDown()
                releaseNew.countDown()
                compose.activityRule.scenario.close()
            }
        }
    }
}
