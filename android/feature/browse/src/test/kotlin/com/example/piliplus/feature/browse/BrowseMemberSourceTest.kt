package com.example.piliplus.feature.browse

import com.example.piliplus.core.network.AnonymousSession
import com.example.piliplus.core.network.ApiException
import com.example.piliplus.core.network.BiliApiClient
import com.example.piliplus.core.network.BiliRepository
import com.example.piliplus.core.network.NetworkSession
import java.util.ArrayDeque
import java.util.Collections
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import okhttp3.FormBody
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BrowseMemberSourceTest {
    private class Fixture(vararg bodies: String) {
        private val responses = ArrayDeque(bodies.toList())
        val requests: MutableList<Request> = Collections.synchronizedList(mutableListOf())
        val session = object : NetworkSession by AnonymousSession {
            override val csrf: String = "test-csrf"
            override fun bind(url: String): NetworkSession = this
            override fun csrfFor(url: String): String = csrf
            override fun cookieHeader(url: String): String = "DedeUserID=42; SESSDATA=test-cookie"
        }
        private val client = OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            requests += request
            val body = if (request.url.encodedPath == "/x/web-interface/nav") WBI_KEYS else synchronized(responses) {
                responses.removeFirst()
            }
            Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(200).message("OK")
                .body(body.toByteArray(Charsets.UTF_8).toResponseBody("application/json".toMediaType())).build()
        }.build()
        val source = BrowseMemberSource(BiliRepository(BiliApiClient(
            session = session, client = client, clock = { 1702204169L },
        )))

        fun apiRequests(): List<Request> = requests.filter { it.url.encodedPath != "/x/web-interface/nav" }
    }

    private fun request(
        route: String, args: Map<String, String> = mapOf("mid" to "42"), filters: Map<String, String> = emptyMap(),
        page: Int = 1, cursor: Map<String, String> = emptyMap(), mid: Long? = 42L,
    ) = BrowseRequest(route, args, filters, page, cursor, mid)

    private fun json(text: String) = Json.parseToJsonElement(text) as JsonObject
    private fun form(request: Request): Map<String, String> = (request.body as? FormBody)?.let { body ->
        (0 until body.size).associate { body.name(it) to body.value(it) }
    }.orEmpty()

    @Test fun routesAndCapabilitiesAreExact() {
        val fixture = Fixture()
        assertEquals(setOf("member", "memberVideos", "memberDynamics", "memberSearch", "following", "fans", "blacklist", "followGroups"),
            fixture.source.routes)
        assertEquals(setOf("follow", "unfollow", "block", "unblock", "createGroup"), fixture.source.capabilities)
    }

    @Test fun memberLoadsProfileCardStatsAndRelation() = runBlocking {
        val fixture = Fixture(
            """{"code":0,"data":{"mid":42,"name":"UP","face":"//i0.hdslb.com/a.jpg","sign":"签名"}}""",
            """{"code":0,"data":{"card":{"mid":"42","name":"卡片UP","face":"//i0.hdslb.com/a.jpg","sign":"卡片签名"},"follower":9,"archive_count":3}}""",
            """{"code":0,"data":{"follower":12,"following":4,"likes":7}}""",
            """{"code":0,"data":{"attribute":6,"mtime":1700000000,"special":0}}""",
        )
        val page = fixture.source.load("member", request("member"))
        val sent = fixture.apiRequests()
        assertEquals(listOf("/x/space/wbi/acc/info", "/x/web-interface/card", "/x/relation/stat", "/x/relation"),
            sent.map { it.url.encodedPath })
        assertTrue(sent.all { it.url.queryParameter("mid") == "42" || it.url.queryParameter("vmid") == "42" || it.url.queryParameter("fid") == "42" })
        val item = page.items.single()
        assertEquals("42", item.id)
        assertEquals("卡片UP", item.title)
        assertEquals("member", item.destination)
        assertEquals(12L, item.metadata.follows)
        assertTrue(item.metadata.followed)
        assertFalse(page.hasMore)
    }

    @Test fun memberVideosUseBaselineSearchArchiveAndVideoFields() = runBlocking {
        val fixture = Fixture("""{"code":0,"data":{"page":{"count":61},"list":{"vlist":[{"aid":1,"bvid":"BV1","title":"投稿","pic":"//i0.hdslb.com/v.jpg","length":"01:02","play":8,"video_review":2,"created":1700,"mid":42,"playback_position":50,"is_union_video":1}]}}}""")
        val page = fixture.source.load("memberVideos", request("memberVideos", filters = mapOf("keyword" to "猫", "order" to "click"), page = 2))
        val sent = fixture.apiRequests().single()
        assertEquals("/x/space/wbi/arc/search", sent.url.encodedPath)
        assertEquals("42", sent.url.queryParameter("mid"))
        assertEquals("2", sent.url.queryParameter("pn"))
        assertEquals("30", sent.url.queryParameter("ps"))
        assertEquals("猫", sent.url.queryParameter("keyword"))
        assertEquals("click", sent.url.queryParameter("order"))
        val item = page.items.single()
        assertEquals("BV1", item.id)
        assertEquals("video", item.destination)
        assertEquals(62L, item.metadata.durationSeconds)
        assertEquals(8L, item.metadata.views)
        assertEquals(2L, item.metadata.danmaku)
        assertEquals(1700L, item.metadata.pubdate)
        assertEquals("合作", item.metadata.badge)
        assertEquals(31L, item.metadata.progressSeconds?.toLong())
        assertEquals(61, page.totalResults)
        assertTrue(page.hasMore)
    }

    @Test fun memberDynamicsUsesOffsetAndKeepsResponseCursor() = runBlocking {
        val fixture = Fixture("""{"code":0,"data":{"has_more":true,"offset":"next-offset","total":3,"items":[{"id_str":"100","modules":{"module_author":{"name":"UP","mid":42},"module_dynamic":{"desc":{"text":"动态正文"}}}}]}}""")
        val page = fixture.source.load("memberDynamics", request("memberDynamics", cursor = mapOf("offset" to "start")))
        val sent = fixture.apiRequests().single()
        assertEquals("/x/polymer/web-dynamic/v1/feed/space", sent.url.encodedPath)
        assertEquals("42", sent.url.queryParameter("host_mid"))
        assertEquals("start", sent.url.queryParameter("offset"))
        assertEquals("100", page.items.single().id)
        assertEquals("动态正文", page.items.single().content)
        assertEquals("next-offset", page.cursor["offset"])
        assertTrue(page.hasMore)
        assertEquals(3, page.totalResults)
    }

    @Test fun followingUsesFollowSearchWithWbiWhenKeywordPresent() = runBlocking {
        val fixture = Fixture("""{"code":0,"data":{"total":1,"list":[{"mid":7,"uname":"关注用户","face":"//i0.hdslb.com/u.jpg","sign":"简介","attribute":6}]}}""")
        val page = fixture.source.load("following", request("following", args = emptyMap(), filters = mapOf("keyword" to "UP")))
        val sent = fixture.apiRequests().single()
        assertEquals("/x/relation/followings/search", sent.url.encodedPath)
        assertEquals("42", sent.url.queryParameter("vmid"))
        assertEquals("UP", sent.url.queryParameter("name"))
        assertEquals("20", sent.url.queryParameter("ps"))
        assertEquals("333.999", sent.url.queryParameter("web_location"))
        assertEquals("1702204169", sent.url.queryParameter("wts"))
        assertEquals("7", page.items.single().id)
        assertEquals("member", page.items.single().destination)
        assertTrue(page.items.single().metadata.followed)
        assertTrue(page.hasMore)
        assertTrue(page.retainDuplicates)
    }

    @Test fun followSearchStopsOnlyAtAnEmptyPageAndRejectsOtherOwnersBeforeSigning() = runBlocking {
        val fixture = Fixture("""{"code":0,"data":{"total":90,"list":[]}}""")
        val filters = mapOf("keyword" to " UP ")
        for (mid in listOf(null, 73L)) {
            val failure = runCatching { fixture.source.load("following", request("following", filters = filters, mid = mid)) }
            assertTrue(failure.exceptionOrNull() is IllegalArgumentException)
        }
        assertTrue(fixture.requests.isEmpty())
        val last = fixture.source.load("following", request("following", filters = filters, page = 3))
        assertFalse(last.hasMore)
        assertFalse(last.advancePage)
        assertEquals("3", fixture.apiRequests().single().url.queryParameter("pn"))
        assertEquals(" UP ", fixture.apiRequests().single().url.queryParameter("name"))
    }

    @Test fun fansBlacklistAndFollowGroupsUseRealListEndpoints() = runBlocking {
        val fixture = Fixture(
            """{"code":0,"data":{"total":1,"list":[{"mid":8,"uname":"粉丝","face":"//i0.hdslb.com/f.jpg"}]}}""",
            """{"code":0,"data":{"total":1,"list":[{"mid":9,"uname":"黑名单用户","face":"//i0.hdslb.com/b.jpg"}]}}""",
            """{"code":0,"data":[{"tagid":0,"name":"全部关注","count":10},{"tagid":12,"name":"朋友","count":3}]}""",
        )
        val fans = fixture.source.load("fans", request("fans", args = emptyMap()))
        val blacklist = fixture.source.load("blacklist", request("blacklist", args = emptyMap()))
        val groups = fixture.source.load("followGroups", request("followGroups", args = emptyMap()))
        val sent = fixture.apiRequests()
        assertEquals("/x/relation/fans", sent[0].url.encodedPath)
        assertEquals("/x/relation/blacks", sent[1].url.encodedPath)
        assertEquals("/x/relation/tags", sent[2].url.encodedPath)
        assertEquals("8", fans.items.single().id)
        assertEquals("9", blacklist.items.single().id)
        assertFalse(blacklist.hasMore)
        assertEquals(listOf("0", "12"), groups.items.map { it.id })
        assertEquals("followGroups", groups.items[1].destination)
        assertEquals("12", groups.items[1].arguments["tagid"])
        assertFalse(groups.hasMore)
    }

    @Test fun blacklistLeavesShortPageAccumulationToViewModelAndUsesBaselineQuery() = runBlocking {
        val fixture = Fixture(
            """{"code":0,"data":{"total":3,"list":[{"mid":8},{"mid":9}]}}""",
            """{"code":0,"data":{"total":3,"list":[{"mid":10}]}}""",
        )
        val first = fixture.source.load("blacklist", request("blacklist", args = emptyMap()))
        val second = fixture.source.load("blacklist", request("blacklist", args = emptyMap(), page = 2))
        assertEquals(listOf("8", "9"), first.items.map { it.id })
        assertEquals("10", second.items.single().id)
        for (page in listOf(first, second)) {
            assertEquals(3, page.totalResults)
            assertTrue(page.hasMore)
            assertTrue(page.advancePage)
        }
        val sent = fixture.apiRequests()
        assertEquals(listOf("1", "2"), sent.map { it.url.queryParameter("pn") })
        for (request in sent) {
            assertEquals("GET", request.method)
            assertEquals("/x/relation/blacks", request.url.encodedPath)
            assertEquals("50", request.url.queryParameter("ps"))
            assertEquals("0", request.url.queryParameter("re_version"))
            assertEquals("jsonp", request.url.queryParameter("jsonp"))
            assertEquals("test-csrf", request.url.queryParameter("csrf"))
        }
    }

    @Test fun blacklistWithoutTotalContinuesUntilEmptyPage() = runBlocking {
        val fixture = Fixture(
            """{"code":0,"data":{"count":1,"list":[{"mid":8}]}}""",
            """{"code":0,"data":{"list":[]}}""",
        )
        val first = fixture.source.load("blacklist", request("blacklist", args = emptyMap()))
        assertEquals(null, first.totalResults)
        assertTrue(first.hasMore)
        assertTrue(first.advancePage)
        val empty = fixture.source.load("blacklist", request("blacklist", args = emptyMap(), page = 2))
        assertTrue(empty.items.isEmpty())
        assertFalse(empty.hasMore)
        assertFalse(empty.advancePage)
    }

    @Test fun blacklistRequiresLoginBeforeAnyRequest() = runBlocking {
        val fixture = Fixture()
        val failure = runCatching {
            fixture.source.load("blacklist", request("blacklist", args = emptyMap(), mid = null))
        }.exceptionOrNull()
        assertTrue(failure is IllegalArgumentException)
        assertEquals("账号未登录", failure?.message)
        assertTrue(fixture.requests.isEmpty())
    }

    @Test fun taggedFollowGroupLoadsGroupMembers() = runBlocking {
        val fixture = Fixture(
            """{"code":0,"data":{"total":1,"list":[{"mid":15,"uname":"分组用户","face":"//i0.hdslb.com/g.jpg","attribute":6}]}}""",
        )
        val tagged = fixture.source.load("followGroups", request("followGroups", args = mapOf("tagid" to "12")))
        val sent = fixture.apiRequests().single()
        assertEquals("/x/relation/tag", sent.url.encodedPath)
        assertEquals("12", sent.url.queryParameter("tagid"))
        assertEquals("1", sent.url.queryParameter("pn"))
        assertEquals("20", sent.url.queryParameter("ps"))
        assertEquals("15", tagged.items.single().id)
    }

    @Test fun actionsUseBaselineRelationCodesAndCreateGroupForm() = runBlocking {
        val fixture = Fixture("""{"code":0,"data":{}}""", """{"code":0,"data":{}}""", """{"code":0,"data":{}}""", """{"code":0,"data":{}}""", """{"code":0,"data":{"tagid":5}}""")
        val member = BrowseItem("42", "UP", arguments = mapOf("mid" to "42"))
        val actions = listOf("follow" to 1, "unfollow" to 2, "block" to 5, "unblock" to 6)
        for ((name, code) in actions) {
            val result = fixture.source.perform(BrowseAction(name, "member", emptyMap(), item = member, currentMid = 100L))
            assertTrue(result.refresh)
            val sent = fixture.apiRequests().last()
            assertEquals("/x/relation/modify", sent.url.encodedPath)
            val body = form(sent)
            assertEquals("42", body["fid"])
            assertEquals(code.toString(), body["act"])
            assertEquals("11", body["re_src"])
            assertEquals("test-csrf", body["csrf"])
        }
        val created = fixture.source.perform(BrowseAction("createGroup", "followGroups", emptyMap(), values = mapOf("name" to "新分组")))
        val create = fixture.apiRequests().last()
        assertEquals("/x/relation/tag/create", create.url.encodedPath)
        assertEquals("新分组", form(create)["tag"])
        assertEquals("创建成功", created.message)
    }

    @Test fun blacklistUnblocksTheSelectedRowWithoutRefreshing() = runBlocking {
        val fixture = Fixture(
            """{"code":0,"data":{"total":2,"list":[{"mid":8,"uname":"第一行"},{"mid":9,"uname":"第二行"}]}}""",
            """{"code":0,"data":{}}""",
        )
        val page = fixture.source.load("blacklist", request("blacklist", args = emptyMap()))
        assertEquals(listOf("8", "9"), page.items.map { it.id })
        val result = fixture.source.perform(BrowseAction("unblock", "blacklist", emptyMap(), item = page.items[1]))

        val sent = fixture.apiRequests()
        assertEquals(listOf("GET" to "/x/relation/blacks", "POST" to "/x/relation/modify"),
            sent.map { it.method to it.url.encodedPath })
        val body = form(sent[1])
        assertEquals("9", body["fid"])
        assertEquals("6", body["act"])
        assertEquals("11", body["re_src"])
        assertEquals("test-csrf", body["csrf"])
        assertFalse(result.refresh)
        assertEquals("移除成功", result.message)
    }

    @Test fun blacklistUnblockPropagatesBusinessRejection() = runBlocking {
        val fixture = Fixture(
            """{"code":0,"data":{"total":1,"list":[{"mid":9,"uname":"黑名单用户"}]}}""",
            """{"code":-403,"message":"操作被拒绝","data":null}""",
        )
        val page = fixture.source.load("blacklist", request("blacklist", args = emptyMap()))
        val failure = runCatching {
            fixture.source.perform(BrowseAction("unblock", "blacklist", emptyMap(), item = page.items.single()))
        }.exceptionOrNull() as ApiException
        assertEquals(-403, failure.code)
        assertEquals("操作被拒绝", failure.message)
    }

    @Test fun invalidAndUnsupportedCallsFailBeforeNetwork() = runBlocking {
        val fixture = Fixture()
        assertTrue(runCatching { runBlocking { fixture.source.load("memberVideos", request("memberVideos", page = 0)) } }
            .exceptionOrNull() is IllegalArgumentException)
        assertTrue(runCatching { runBlocking { fixture.source.load("home", request("home")) } }
            .exceptionOrNull() is UnsupportedOperationException)
        assertTrue(runCatching { runBlocking { fixture.source.perform(BrowseAction("delete", "member", emptyMap())) } }
            .exceptionOrNull() is UnsupportedOperationException)
        assertTrue(runCatching { runBlocking { fixture.source.perform(BrowseAction("createGroup", "followGroups", emptyMap(), values = mapOf("name" to " "))) } }
            .exceptionOrNull() is IllegalArgumentException)
        assertTrue(fixture.requests.isEmpty())
    }

    private companion object {
        const val WBI_KEYS = """{"code":0,"data":{"wbi_img":{"img_url":"https://i0.hdslb.com/bfs/wbi/7cd084941338484aae1ad9425b84077c.png","sub_url":"https://i0.hdslb.com/bfs/wbi/4932caff0ff746eab6f01bf08b70ac45.png"}}}"""
    }
}
