package com.example.piliplus

import com.example.piliplus.core.data.AccountRole
import com.example.piliplus.core.data.DynamicListGrpc
import com.example.piliplus.core.data.grpcFrame
import com.example.piliplus.core.network.BiliEndpoints
import com.example.piliplus.core.network.BiliRepository
import com.example.piliplus.core.network.NetworkSession
import com.example.piliplus.feature.browse.BiliBrowseDataSource
import com.example.piliplus.feature.browse.BrowseAction
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import okhttp3.FormBody
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ReplyOwnerTest {
    private fun account(mid: Int, name: String, role: Int) =
        """{"$mid":{"name":"测试$mid","accessKey":"fixture-$name","type":[$role],
            "cookies":{"SESSDATA":"fixture-$name","bili_jct":"csrf-$name"}}}"""

    @Test fun mainOwnsThePageButDetailStillUsesTheCurrentHeartbeatAccount() = runBlocking {
        val requests = CopyOnWriteArrayList<Pair<String?, String?>>()
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            check(request.url.encodedPath == BiliEndpoints.dynamicDetail)
            val session = checkNotNull(request.tag(NetworkSession::class.java))
            requests += request.url.queryParameter("csrf") to session.accessKey
            Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(200).message("fixture")
                .body("""{"code":0,"data":{}}""".toResponseBody()).build()
        }.build()
        withIsolatedAppGraph(client) { graph ->
            val sessions = graph.sessions
            sessions.importAccounts(account(100, "a", 0))
            sessions.importAccounts(account(200, "b", 1))
            val page = graph.replyRepository(checkNotNull(sessions.accountFor(AccountRole.MAIN)).roleKey)
            page.dynamicDetail("41")
            sessions.selectTemporarily("100", AccountRole.HEARTBEAT)
            page.dynamicDetail("42")
            sessions.selectTemporarily("200", AccountRole.MAIN)
            assertEquals("账号已切换", runCatching { page.dynamicDetail("43") }.exceptionOrNull()?.message)
            assertEquals(listOf("csrf-a" to "fixture-b", "csrf-a" to "fixture-a"), requests.toList())
        }
    }

    @Test fun dynamicListsBindGuestOrMainAndRefuseTheRetiredPage() = runBlocking {
        val headers = CopyOnWriteArrayList<Pair<String?, String?>>()
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            headers += request.header("authorization") to request.header("Cookie")
            Response.Builder().request(request).protocol(Protocol.HTTP_2).code(200).message("OK")
                .header("grpc-status", "0").body(grpcFrame(byteArrayOf()).toResponseBody()).build()
        }.build()
        withIsolatedAppGraph(client) { graph ->
            val sessions = graph.sessions
            fun page(): BiliBrowseDataSource {
                val main = sessions.accountFor(AccountRole.MAIN)?.roleKey ?: sessions.guestMainKey
                val repo = graph.replyRepository(main, sessions.dynamicPageKey.value)
                return BiliBrowseDataSource(repo, dynamicLists = DynamicListGrpc(repo.api, graph.settings::deviceBuvid))
            }
            suspend fun load(source: BiliBrowseDataSource) {
                for (reposts in listOf(false, true)) source.dynamicList("52", reposts, 1, null, null)
            }
            val guest = page()
            load(guest)
            sessions.importAccounts(account(100, "main", 0))
            sessions.importAccounts(account(200, "watch", 1))
            sessions.importAccounts(account(300, "recommend", 2))
            assertEquals("账号已切换", runCatching { load(guest) }.exceptionOrNull()?.message)
            val current = page()
            load(current)
            sessions.importAccounts(account(100, "new", 0))
            assertEquals("账号已切换", runCatching { load(current) }.exceptionOrNull()?.message)
            load(page())
            val expected = listOf(null, "identify_v1 fixture-main", "identify_v1 fixture-new")
            assertEquals(expected.flatMap { listOf(it to null, it to null) }, headers.toList())
        }
    }

    @Test fun dynamicPageBindsEachEndpointOnlyWhileAllThreeRolesStillMatch() = runBlocking {
        withIsolatedAppGraph(OkHttpClient.Builder().addInterceptor { error("Unexpected request") }.build()) { graph ->
            val sessions = graph.sessions
            val detail = "https://api.bilibili.com" + BiliEndpoints.dynamicDetail
            val topic = "https://api.bilibili.com/x/polymer/web-dynamic/v1/feed/topic"
            val replies = "https://app.bilibili.com/bilibili.main.community.reply.v1.Reply/MainList"
            fun page() = graph.replyRepository(
                sessions.accountFor(AccountRole.MAIN)?.roleKey ?: sessions.guestMainKey,
                sessions.dynamicPageKey.value,
            ).api.session
            fun rejected(old: NetworkSession) {
                val service = "https://app.bilibili.com/bilibili.app.dynamic.v2.Dynamic"
                for (url in listOf(detail, topic, replies, "$service/LikeList", "$service/RepostList")) {
                    assertEquals("账号已切换", runCatching { old.bind(url) }.exceptionOrNull()?.message)
                }
            }
            val guest = page()
            sessions.importAccounts(account(100, "main", 0))
            rejected(guest)
            sessions.importAccounts(account(200, "watch", 1))
            sessions.importAccounts(account(300, "recommend", 2))
            val original = page()
            sessions.selectTemporarily("100", AccountRole.VIDEO)
            assertEquals("fixture-watch", original.bind(detail).accessKey)
            assertEquals("fixture-recommend", original.bind(topic).accessKey)
            assertEquals("fixture-main", original.bind(replies).accessKey)
            sessions.selectTemporarily(null, AccountRole.HEARTBEAT)
            rejected(original)
            val incognito = page()
            assertEquals(null, incognito.bind(detail).accessKey)
            assertEquals("fixture-main", incognito.bind(replies).accessKey)
            sessions.selectTemporarily("200", AccountRole.HEARTBEAT)
            sessions.selectTemporarily(null, AccountRole.HEARTBEAT)
            rejected(incognito)
            val beforeSwitch = page()
            sessions.selectTemporarily(null, AccountRole.RECOMMEND)
            rejected(beforeSwitch)
            val beforeLogin = page()
            sessions.importAccounts(account(100, "new", 0))
            rejected(beforeLogin)
            assertEquals("fixture-new", page().bind(replies).accessKey)
        }
    }

    @Test fun oldDynamicDraftCannotBindAfterMainSwitchOrSameMidReplacement() = runBlocking {
        val client = OkHttpClient.Builder().addInterceptor { error("旧草稿不应发出请求") }.build()
        withIsolatedAppGraph(client) { graph ->
            val sessions = graph.sessions
            val role = AccountRole.MAIN
            fun editor() = BiliBrowseDataSource(BiliRepository(
                graph.apiWhileRole(role, checkNotNull(sessions.accountFor(role)).roleKey)
            ))
            suspend fun rejected(page: BiliBrowseDataSource) {
                for (name in listOf("publishDynamic", "createVote")) {
                    val action = BrowseAction(name, "dynamicEditor", emptyMap(), currentMid = 100L,
                        values = mapOf("text" to "正文", "title" to "投票", "options" to "甲\n乙"))
                    assertEquals("账号已切换", runCatching { page.perform(action) }.exceptionOrNull()?.message)
                }
            }
            sessions.importAccounts(account(100, "a", 0))
            sessions.importAccounts(account(200, "b", 1))
            val first = editor()
            sessions.selectTemporarily("200", role)
            rejected(first)
            sessions.selectTemporarily("100", role)
            rejected(first)
            val returned = editor()
            sessions.importAccounts(account(100, "replacement", 0))
            rejected(returned)
        }
    }

    @Test fun oldReplyPagesCannotSubmitAfterMainChangesOrCredentialsExpire() = runBlocking {
        val sent = CopyOnWriteArrayList<String>()
        val started = CompletableDeferred<Unit>()
        val release = CountDownLatch(1)
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            check(request.url.encodedPath == BiliEndpoints.replyAdd)
            val session = checkNotNull(request.tag(NetworkSession::class.java))
            val identity = checkNotNull(session.accessKey).removePrefix("fixture-")
            val body = request.body as FormBody
            val values = (0 until body.size).associate { body.name(it) to body.value(it) }
            assertEquals("csrf-$identity", values["csrf"])
            assertTrue(session.cookieHeader(request.url.toString()).orEmpty().contains("SESSDATA=fixture-$identity"))
            sent += "$identity/${values["root"]}/${values["message"]}"
            if (values["message"] == "在途") {
                started.complete(Unit)
                check(release.await(20, TimeUnit.SECONDS))
            }
            Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(200).message("fixture")
                .body("""{"code":0,"data":{}}""".toResponseBody()).build()
        }.build()
        withIsolatedAppGraph(client) { graph ->
            val sessions = graph.sessions
            val role = AccountRole.MAIN
            fun key() = sessions.accountFor(role)?.takeUnless { it.needsLogin }?.roleKey ?: sessions.guestMainKey
            fun source() = BiliBrowseDataSource(graph.replyRepository(key()))
            suspend fun BiliBrowseDataSource.send(message: String, detail: Boolean = false) {
                val args = mapOf("type" to "1", "oid" to "123")
                val action = BrowseAction("sendReply", if (detail) "replyDetail" else "reply",
                    if (detail) args + ("root" to "41") else args, values = mapOf("message" to message))
                assertEquals("发送成功", perform(action).message)
            }
            suspend fun rejected(old: BiliBrowseDataSource) {
                for (detail in listOf(false, true)) {
                    val failure = runCatching { old.send("旧草稿", detail) }.exceptionOrNull()
                    assertEquals("账号已切换", failure?.message)
                }
            }
            val guestKey = key()
            val guest = source()
            sessions.importAccounts(account(100, "a", 0))
            sessions.importAccounts(account(200, "b", 1))
            val a = source()
            val inFlight = async { a.send("在途") }
            try {
                withTimeout(10_000) { started.await() }
                sessions.selectTemporarily("200", role)
                rejected(a)
                source().send("新回复", detail = true)
            } finally {
                release.countDown()
            }
            inFlight.await()
            sessions.selectTemporarily("100", role)
            rejected(a)
            val returned = source()
            returned.send("返回")
            sessions.importAccounts(account(100, "replacement", 0))
            rejected(returned)
            val replacement = source()
            replacement.send("重导", detail = true)
            sessions.sessionFor(role).onAuthenticationExpired()
            withTimeout(10_000) { sessions.roleAccounts.first { it[role]?.needsLogin == true } }
            rejected(replacement)
            assertNotEquals(guestKey, key())
            rejected(guest)
            assertEquals(listOf("a/null/在途", "b/41/新回复", "a/null/返回", "replacement/41/重导"), sent.toList())
        }
    }
}
