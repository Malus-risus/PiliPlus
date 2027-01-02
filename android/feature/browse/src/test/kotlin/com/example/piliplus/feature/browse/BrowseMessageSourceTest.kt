package com.example.piliplus.feature.browse

import com.example.piliplus.core.data.AppPreferences
import com.example.piliplus.core.network.AnonymousSession
import com.example.piliplus.core.network.BiliApiClient
import com.example.piliplus.core.network.BiliRepository
import com.example.piliplus.core.network.NetworkSession
import java.util.ArrayDeque
import java.util.Collections
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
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

class BrowseMessageSourceTest {
    private class Fixture(vararg bodies: String, replyPreferences: () -> AppPreferences = { AppPreferences() }) {
        private val responses = ArrayDeque(bodies.toList())
        val requests: MutableList<Request> = Collections.synchronizedList(mutableListOf())
        private val client = OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request(); requests += request
            val body = if (request.url.encodedPath == "/x/web-interface/nav") WBI_KEYS else synchronized(responses) { responses.removeFirst() }
            Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(200).message("OK")
                .body(body.toByteArray().toResponseBody("application/json".toMediaType())).build()
        }.build()
        private val session = object : NetworkSession by AnonymousSession {
            override fun bind(url: String): NetworkSession = this
            override val csrf: String = "main-csrf"
            override fun csrfFor(url: String): String = csrf
            override fun cookieHeader(url: String): String = "DEDEUSERID=42; SESSDATA=main-cookie"
        }
        val repository = BiliRepository(BiliApiClient(session = session, client = client, clock = { 1702204169L }))
        val source = BrowseMessageSource(repository, replyPreferences = replyPreferences)
        fun api(): List<Request> = requests.filter { it.url.encodedPath != "/x/web-interface/nav" }
    }

    private fun request(route: String, args: Map<String, String> = emptyMap(), filters: Map<String, String> = emptyMap(),
        page: Int = 1, cursor: Map<String, String> = emptyMap(), mid: Long? = 42L) = BrowseRequest(route, args, filters, page, cursor, mid)
    private fun form(request: Request): Map<String, String> = (request.body as? FormBody)?.let { body ->
        (0 until body.size).associate { body.name(it) to body.value(it) }
    }.orEmpty()
    private fun json(text: String): JsonObject = Json.parseToJsonElement(text).jsonObject

    @Test fun routesAndCapabilitiesAreExact() {
        val fixture = Fixture()
        assertEquals(setOf("message", "whisper", "whisperDetail", "reply", "replyDetail", "articleList"), fixture.source.routes)
        assertTrue("articleList" in BrowseRoutes.supported)
        assertFalse("article" in BrowseRoutes.supported)
        assertEquals(setOf("sendReply", "likeReply", "deleteReply", "sendMessage", "deleteSession", "deleteSystemNotice"), fixture.source.capabilities)
    }

    @Test fun messageFeedsAndSystemNoticesUseRepositoryEndpointsAndCursors() = runBlocking {
        val fixture = Fixture(
            """{"code":0,"data":{"cursor":{"is_end":false,"id":7,"time":1700},"items":[{"id":11,"user":{"nickname":"甲","avatar":"//i/a.jpg"},"item":{"source_content":"评论","native_uri":"https://b/1"}}]}}""",
            """{"code":0,"data":{"cursor":{"is_end":true},"items":[]}}""",
            """{"code":0,"data":{"latest":{"items":[{"id":21,"users":[{"nickname":"乙"}],"item":{"title":"赞了视频"}}]},"total":{"cursor":{"is_end":true,"id":9,"time":1800},"items":[]}}}""",
            """{"code":0,"data":[{"id":31,"cursor":500,"title":"系统","content":"{\"web\":\"通知内容\"}"}]}""",
            OK,
        )
        val first = fixture.source.load("message", request("message", filters = mapOf("type" to "reply")))
        val second = fixture.source.load("message", request("message", filters = mapOf("type" to "reply"), page = 2, cursor = first.cursor))
        val like = fixture.source.load("message", request("message", filters = mapOf("type" to "like")))
        val sys = fixture.source.load("message", request("message", filters = mapOf("type" to "sys")))
        val sent = fixture.api()
        assertEquals("/x/msgfeed/reply", sent[0].url.encodedPath); assertEquals("/x/msgfeed/reply", sent[1].url.encodedPath)
        assertEquals("7", sent[1].url.queryParameter("id")); assertEquals("1700", sent[1].url.queryParameter("reply_time"))
        assertEquals("/x/msgfeed/like", sent[2].url.encodedPath); assertEquals("/x/sys-msg/query_notify_list", sent[3].url.encodedPath)
        assertEquals("https://b/1", first.items.single().arguments["url"]); assertEquals(mapOf("id" to "7", "time" to "1700"), first.cursor)
        assertTrue(first.hasMore); assertFalse(second.hasMore); assertEquals("21", like.items.single().id)
        assertEquals("通知内容", sys.items.single().content); assertEquals(mapOf("cursor" to "500"), sys.cursor); assertTrue(sys.hasMore)
    }

    @Test fun systemNoticeAcknowledgementUsesFirstCursorWhilePagingUsesLast() = runBlocking {
        val fixture = Fixture(
            """{"code":0,"data":[{"id":1,"cursor":500},{"id":2,"cursor":400}]}""", OK,
            """{"code":0,"data":[{"id":3,"cursor":300}]}""",
            """{"code":0,"data":[{"id":4,"cursor":600}]}""",
            """{"code":-1,"message":"确认失败"}""",
            """{"code":0,"data":[]}""",
            """{"code":0,"data":[{"id":5},{"id":6,"cursor":700}]}""",
        )
        val initial = request("message", filters = mapOf("type" to "sys"))
        val first = fixture.source.load("message", initial)
        val more = fixture.source.load("message", initial.copy(page = 2, cursor = first.cursor))
        val refreshed = fixture.source.load("message", initial)
        val empty = fixture.source.load("message", initial)
        val missingFirstCursor = fixture.source.load("message", initial)
        assertEquals(listOf("1", "2"), first.items.map { it.id })
        assertTrue(first.retainDuplicates && more.retainDuplicates)
        assertEquals("400", first.cursor["cursor"])
        assertEquals("300", more.cursor["cursor"])
        assertEquals("4", refreshed.items.single().id)
        assertTrue(empty.items.isEmpty())
        assertFalse(empty.hasMore)
        assertEquals("700", missingFirstCursor.cursor["cursor"])
        val sent = fixture.api()
        assertEquals(listOf("query_notify_list", "update_cursor", "query_notify_list", "query_notify_list",
            "update_cursor", "query_notify_list", "query_notify_list"), sent.map { it.url.pathSegments.last() })
        assertEquals(listOf(null, "500", "400", null, "600", null, null), sent.map { it.url.queryParameter("cursor") })
        for (index in listOf(1, 4)) {
            assertEquals("GET", sent[index].method)
            assertEquals("main-csrf", sent[index].url.queryParameter("csrf"))
        }
    }

    @Test fun malformedLaterNoticePreventsAcknowledgementOfTheWholePage() = runBlocking {
        val initial = request("message", filters = mapOf("type" to "sys"))
        for (bad in listOf("null", """{"id":"11"}""", """{"cursor":true}""", """{"content":42}""")) {
            val fixture = Fixture("""{"code":0,"data":[{"id":1,"cursor":500},$bad]}""", OK)
            val failure = runCatching { fixture.source.load("message", initial) }.exceptionOrNull()
            assertTrue(failure is com.example.piliplus.core.network.ApiException)
            assertEquals("/x/sys-msg/query_notify_list", fixture.api().single().url.encodedPath)
        }
    }

    @Test fun nonemptyNoticesContinueEvenWhenTheLastCursorRepeatsOrIsMissing() = runBlocking {
        val fixture = Fixture(
            """{"code":0,"data":[{"id":2,"cursor":400}]}""",
            """{"code":0,"data":[{"id":3}]}""",
            """{"code":0,"data":[]}""",
        )
        val next = request("message", filters = mapOf("type" to "sys"), page = 2, cursor = mapOf("cursor" to "400"))
        val repeated = fixture.source.load("message", next)
        assertTrue(repeated.hasMore)
        val missing = fixture.source.load("message", next.copy(page = 3, cursor = repeated.cursor))
        assertTrue(missing.hasMore)
        assertFalse(fixture.source.load("message", next.copy(page = 4, cursor = missing.cursor)).hasMore)
        assertEquals(listOf("400", "400", null), fixture.api().map { it.url.queryParameter("cursor") })
    }

    @Test fun systemNoticeDeleteUsesTheMessageHostAndOneCsrfInEachLocation() = runBlocking {
        val fixture = Fixture(OK)
        val action = BrowseAction("deleteSystemNotice", "message", mapOf("type" to "sys"),
            BrowseItem("9007199254740993", "通知", kind = BrowseKind.Message))
        val result = fixture.source.perform(action)
        assertFalse(result.refresh)
        assertEquals("删除成功", result.message)
        val sent = fixture.api().single()
        assertEquals("POST", sent.method)
        assertEquals("https://message.bilibili.com/x/sys-msg/del_notify_list", sent.url.newBuilder().query(null).build().toString())
        assertEquals(2, sent.url.querySize)
        assertEquals("main-csrf", sent.url.queryParameter("csrf"))
        assertEquals("android", sent.url.queryParameter("mobi_app"))
        val buffer = okio.Buffer()
        requireNotNull(sent.body).writeTo(buffer)
        assertEquals(json("""{"csrf":"main-csrf","ids":[9007199254740993],"station_ids":[],"type":4,"mobi_app":"android"}"""),
            json(buffer.readUtf8()))
    }

    @Test fun whisperListAndDetailUseSessionEndpointsAndCursors() = runBlocking {
        val fixture = Fixture(
            """{"code":0,"data":{"has_more":1,"session_list":[{"talker_id":99,"account_info":{"name":"对方","face":"//i/f.jpg"},"last_msg":{"content":"{\"content\":\"你好\"}"},"unread_count":2,"session_ts":1700}]}}""",
            """{"code":0,"data":{"has_more":1,"min_seqno":3,"messages":[{"msg_key":8,"msg_seqno":3,"sender_uid":42,"msg_type":1,"content":"{\"content\":\"我发的\"}"}]}}""",
        )
        val list = fixture.source.load("whisper", request("whisper"))
        val detail = fixture.source.load("whisperDetail", request("whisperDetail", mapOf("talkerId" to "99"), cursor = mapOf("max_seqno" to "9")))
        val sent = fixture.api(); val session = list.items.single()
        assertEquals("/session_svr/v1/session_svr/get_sessions", sent[0].url.encodedPath)
        assertEquals("/svr_sync/v1/svr_sync/fetch_session_msgs", sent[1].url.encodedPath)
        assertEquals("99", sent[1].url.queryParameter("talker_id")); assertEquals("9", sent[1].url.queryParameter("max_seqno"))
        assertEquals("99", session.arguments["talkerId"]); assertEquals("你好", session.content)
        assertEquals(mapOf("begin_ts" to "1700"), list.cursor); assertTrue(list.hasMore)
        assertEquals("我", detail.items.single().title); assertEquals("我发的", detail.items.single().content)
        assertEquals(mapOf("max_seqno" to "3"), detail.cursor); assertTrue(detail.hasMore)
    }

    @Test fun replyAndArticleListRoutesUseBaselineParsersAndEndpoints() = runBlocking {
        val fixture = Fixture(
            """{"code":0,"data":{"cursor":{"is_end":false,"pagination_reply":{"next_offset":"next"}},"top_replies":[{"rpid_str":"10","member":{"uname":"甲"},"content":{"message":"置顶"},"like":1,"rcount":2}],"replies":[{"rpid_str":"11","member":{"uname":"乙"},"content":{"message":"评论"},"like":0,"rcount":0}]}}""",
            """{"code":0,"data":{"page":{"count":3},"root":{"rpid_str":"10","member":{"uname":"甲"},"content":{"message":"根"}},"replies":[{"rpid_str":"12","root_str":"10","member":{"uname":"丙"},"content":{"message":"子评论"},"like":0,"rcount":0}]}}""",
            """{"code":0,"data":{"list":{"id":7,"name":"文集","image_url":"//i/list.jpg","words":12345},
                "author":{"mid":85,"name":"作者"},"articles":[
                {"id":88,"title":"篇一","summary":"摘要","banner_url":"//i/banner","image_urls":["//i/b.jpg"],"stats":{"reply":12}},
                {"id":89,"title":"篇二","dyn_id_str":"9007199254740993"}
            ]}}""",
        )
        val page = fixture.source.load("reply", request("reply", mapOf("oid" to "123", "type" to "1"), filters = mapOf("sort" to "0")))
        val detail = fixture.source.load("replyDetail", request("replyDetail", mapOf("oid" to "123", "type" to "1", "root" to "10")))
        val list = fixture.source.load("articleList", request("articleList", mapOf("id" to "rl7")))
        val sent = fixture.api()
        assertEquals("/x/v2/reply", sent[0].url.encodedPath); assertEquals("0", sent[0].url.queryParameter("sort"))
        assertEquals("/x/v2/reply/reply", sent[1].url.encodedPath); assertEquals("10", sent[1].url.queryParameter("root"))
        assertEquals("/x/article/list/web/articles", sent[2].url.encodedPath)
        assertEquals("7", sent[2].url.queryParameter("id"))
        assertEquals("333.14", sent[2].url.queryParameter("web_location"))
        val header = checkNotNull(list.header)
        assertEquals("7", header.id)
        assertEquals("文集", header.title)
        assertEquals("https://i/list.jpg", header.cover)
        assertEquals(12345L, header.raw.number("words"))
        assertEquals("85", header.raw.textAt("author", "mid"))
        assertEquals("12", list.items.first().raw.textAt("stats", "reply"))
        assertFalse(list.hasMore)
        assertEquals(listOf("10", "11"), page.items.map { it.id }); assertEquals("next", page.cursor["offset"]); assertTrue(page.hasMore)
        assertEquals(listOf("10", "12"), detail.items.map { it.id }); assertEquals("10", detail.items.last().arguments["root"])
        assertEquals(listOf("篇一", "篇二"), list.items.map { it.title })
        assertEquals("https://i/b.jpg", list.items.first().cover)
        assertEquals(listOf("article", "article"), list.items.map { it.destination })
        assertEquals(mapOf("id" to "88", "type" to "read"), list.items.first().arguments)
        assertEquals(mapOf("id" to "9007199254740993", "type" to "opus"), list.items.last().arguments)
    }

    @Test fun threadSortIsIndependentFromParentAndUsesPerPageOverrides() = runBlocking {
        val args = mapOf("oid" to "123", "type" to "1")
        val thread = args + mapOf("root" to "10", "sort" to "1")
        val empty = """{"code":0,"data":{"replies":[]}}"""
        var preferences = AppPreferences()
        val fixture = Fixture(empty, empty, empty, empty, empty, replyPreferences = { preferences })
        suspend fun read(route: String, values: Map<String, String>, filters: Map<String, String> = emptyMap(), page: Int = 1) =
            fixture.source.load(route, request(route, values, filters, page)).replySort
        assertEquals(1, read("reply", args))
        assertEquals(0, read("replyDetail", thread, thread))
        preferences = AppPreferences(setting = json("""{"replySortType":0,"reply2SortType":1}"""))
        assertEquals(0, read("reply", args))
        assertEquals(1, read("replyDetail", thread))
        assertEquals(0, read("replyDetail", thread, mapOf("threadSort" to "0"), 2))
        assertTrue(runCatching { read("replyDetail", thread, mapOf("threadSort" to "2")) }
            .exceptionOrNull() is IllegalArgumentException)
        assertEquals(listOf("1", "0", "0", "1", "0"), fixture.api().map { it.url.queryParameter("sort") })
        assertEquals("2", fixture.api().last().url.queryParameter("pn"))
        assertEquals("10", fixture.api().last().url.queryParameter("root"))
    }

    private fun filteredFixture(vararg bodies: String) = Fixture(*bodies, replyPreferences = {
        AppPreferences(setting = json("""{"banWordForReply":"广告"}"""))
    })

    @Test fun filteredReplyPageSkipsBlockedPinsAndFiltersNestedReplies() = runBlocking {
        val fixture = filteredFixture(
            """{"code":0,"data":{"page":{"num":1,"size":1,"count":3},
                "top_replies":[{"rpid_str":"10","content":{"message":"置顶广告"}}],
                "replies":[{"rpid_str":"11","content":{"message":"广告"}}]}}""",
            """{"code":0,"data":{"page":{"num":2,"size":1,"count":3},
                "replies":[{"rpid_str":"12","content":{"message":"正文"},"rcount":2,"replies":[
                    {"rpid_str":"13","root_str":"12","content":{"message":"广告"}},
                    {"rpid_str":"14","root_str":"12","content":{"message":"可见"}}]}]}}""",
        )
        val page = fixture.source.load("reply", request("reply", mapOf("oid" to "123", "type" to "1")))
        assertEquals(listOf("1", "2"), fixture.api().map { it.url.queryParameter("pn") })
        val item = page.items.single()
        assertEquals("12", item.id)
        val nested = item.raw.getValue("replies").jsonArray.single().jsonObject
        assertEquals("14", nested.getValue("rpid_str").jsonPrimitive.content)
        assertEquals(3, page.totalResults)
        assertTrue(page.hasMore)
        assertEquals(3, page.nextPage)
    }

    @Test fun replyDetailKeepsBlockedRootAndFiltersChildren() = runBlocking {
        val fixture = filteredFixture(
            """{"code":0,"data":{"page":{"num":1,"size":20,"count":2},
                "root":{"rpid_str":"10","content":{"message":"广告"}},"replies":[
                    {"rpid_str":"11","root_str":"10","content":{"message":"广告"}},
                    {"rpid_str":"12","root_str":"10","content":{"message":"可见"}}]}}""",
        )
        val page = fixture.source.load("replyDetail", request("replyDetail", mapOf("oid" to "123", "type" to "1", "root" to "10")))
        assertEquals("10", fixture.api().single().url.queryParameter("root"))
        assertEquals(listOf("10", "12"), page.items.map { it.id })
        assertEquals("10", page.items.last().arguments["root"])
    }

    @Test fun videoIntroFilterRemovesMatchingMainRepliesAndPinsWithoutChangingCount() = runBlocking {
        val body = """{"code":0,"data":{"page":{"num":1,"size":20,"count":4},
            "top_replies":[{"rpid_str":"10","content":{"message":" 简介文案 "}},
                {"rpid_str":"11","content":{"message":"置顶保留"}}],
            "replies":[{"rpid_str":"12","content":{"message":"简介文案"}},
                {"rpid_str":"13","content":{"message":"普通评论"}}]}}"""
        fun fixture(enabled: Boolean) = Fixture(body, replyPreferences = {
            AppPreferences(setting = json("""{"filterIntro":$enabled}"""))
        })

        val filtered = fixture(true).source.load("reply", request("reply",
            mapOf("oid" to "123", "type" to "1", "intro" to "简介文案")))
        assertEquals(listOf("11", "13"), filtered.items.map { it.id })
        assertEquals(4, filtered.totalResults)

        val folded = Fixture(body, replyPreferences = {
            AppPreferences(setting = json("""{"filterIntro":true}"""))
        }).source.load("reply", request("reply", mapOf("oid" to "123", "type" to "1",
            "intro" to "简介文案"), cursor = mapOf("fold" to "fold-token")))
        assertEquals(listOf("11", "13"), folded.items.map { it.id })
        assertEquals(4, folded.totalResults)
        assertEquals(filtered.nextPage, folded.nextPage)
        assertEquals(filtered.hasMore, folded.hasMore)

        val unfiltered = fixture(false).source.load("reply", request("reply",
            mapOf("oid" to "123", "type" to "1", "intro" to "简介文案")))
        assertEquals(listOf("10", "11", "12", "13"), unfiltered.items.map { it.id })
        assertEquals(4, unfiltered.totalResults)

        val detail = Fixture(
            """{"code":0,"data":{"page":{"num":1,"size":20,"count":1},
                "root":{"rpid_str":"20","content":{"message":"根评论"}},
                "replies":[{"rpid_str":"21","root_str":"20","content":{"message":"简介文案"}}]}}""",
            replyPreferences = { AppPreferences(setting = json("""{"filterIntro":true}""")) },
        ).source.load("replyDetail", request("replyDetail", mapOf("oid" to "123", "type" to "1",
            "root" to "20", "intro" to "简介文案")))
        assertEquals(listOf("20", "21"), detail.items.map { it.id })
    }

    @Test fun skippedThreadPagesRetainBlockedAncestryButNotTheBlockedMessage() = runBlocking {
        val fixture = filteredFixture(
            """{"code":0,"data":{"page":{"num":2,"size":1,"count":3},"replies":[
                {"rpid_str":"9007199254740993","parent_str":"10","dialog_str":"9007199254740993","ctime":4,
                 "content":{"message":"广告","pictures":[{"img_src":"//i/a.jpg"}]}}]}}""",
            """{"code":0,"data":{"page":{"num":3,"size":1,"count":3},"replies":[
                {"rpid_str":"12","parent_str":"9007199254740993","content":{"message":"正文"}}]}}""",
        )
        val args = mapOf("oid" to "123", "type" to "1", "root" to "10")
        val result = fixture.source.load("replyDetail", request("replyDetail", args, page = 2))
        assertEquals(listOf("2", "3"), fixture.api().map { it.url.queryParameter("pn") })
        assertEquals(listOf("12"), result.items.map { it.id })
        val removed = result.removedReplies.single()
        assertEquals("9007199254740993", removed.id)
        assertEquals("10", removed.raw.getValue("parent_str").jsonPrimitive.content)
        assertTrue("content" !in removed.raw && removed.content.isEmpty() && removed.pictures.isEmpty())
    }

    @Test fun repeatedNumberedPageStopsEvenWhenServerClaimsMoreReplies() = runBlocking {
        val blocked = """{"code":0,"data":{"page":{"size":1,"count":30},
            "replies":[{"rpid_str":"11","content":{"message":"广告"}}]}}"""
        val fixture = filteredFixture(blocked, blocked)
        val page = fixture.source.load("reply", request("reply", mapOf("oid" to "123", "type" to "1")))
        assertEquals(listOf("1", "2"), fixture.api().map { it.url.queryParameter("pn") })
        assertTrue(page.items.isEmpty())
        assertFalse(page.hasMore)
    }

    @Test fun filteredRepliesStopAtRepeatedOffset() = runBlocking {
        val blocked = """{"code":0,"data":{"cursor":{"is_end":false,"pagination_reply":{"next_offset":"same"}},
            "replies":[{"rpid_str":"11","content":{"message":"广告"}}]}}"""
        val fixture = filteredFixture(blocked, blocked)
        val page = fixture.source.load("reply", request("reply", mapOf("oid" to "123", "type" to "1")))
        val sent = fixture.api()
        assertEquals(2, sent.size)
        assertEquals("/x/v2/reply/main", sent.last().url.encodedPath)
        assertEquals("same", json(sent.last().url.queryParameter("pagination_str")!!).getValue("offset").jsonPrimitive.content)
        assertTrue(page.items.isEmpty())
        assertFalse(page.hasMore)
    }

    @Test fun detailComposerUsesTheSameRootAsTheReaderAndNeverPostsAtTopLevel() = runBlocking {
        val fixture = Fixture(OK, OK, OK, OK, OK)
        val args = mapOf("oid" to "123", "type" to "47", "secondRpId" to "52")
        val message = mapOf("message" to "回复")
        for (alias in listOf("root", "rootRpId", "comment_root_id", "rpid")) {
            fixture.source.perform(BrowseAction("sendReply", "replyDetail", args + (alias to "41"), values = message))
            val fields = form(fixture.api().last())
            assertEquals("41", fields["root"])
            assertEquals("41", fields["parent"])
        }
        fixture.source.perform(BrowseAction("sendReply", "replyDetail", args + ("rootRpId" to "41"),
            BrowseItem("52", "子评论"), message))
        assertEquals("52", form(fixture.api().last())["parent"])
        assertTrue(runCatching {
            fixture.source.perform(BrowseAction("sendReply", "replyDetail", args, values = message))
        }.exceptionOrNull() is IllegalArgumentException)
        assertEquals(5, fixture.api().size)
    }

    @Test fun childReplyUsesExactFormAndKeepsTheThreadRoot() = runBlocking {
        val fixture = Fixture(OK, OK)
        val args = mapOf("oid" to "123", "type" to "47", "root" to "41")
        val item = BrowseItem("52", "子评论", arguments = mapOf("root" to "41"),
            raw = json("""{"root":41,"member":{"name":"甲"}}"""))
        fixture.source.perform(BrowseAction("sendReply", "replyDetail", args, item,
            mapOf("message" to "  原文  ", "parent" to "999")))
        val fields = form(fixture.api().single())
        assertEquals(mapOf("oid" to "123", "type" to "47", "root" to "52", "parent" to "52",
            "message" to " 回复 @甲 :   原文  ", "csrf" to "main-csrf", "csrf_token" to "main-csrf"), fields)
        val stringRoot = item.copy(raw = json("""{"root_str":"41","member":{"uname":"甲"}}"""))
        fixture.source.perform(BrowseAction("sendReply", "replyDetail", args, stringRoot,
            mapOf("message" to "  原文  ")))
        assertEquals(fields, form(fixture.api().last()))
    }

    @Test fun ordinaryReplyKeepsTypeAndSerializesMentionsAndDynamicSync() = runBlocking {
        val fixture = Fixture(OK)
        fixture.source.perform(BrowseAction("sendReply", "reply", mapOf("oid" to "123", "type" to "47"),
            values = mapOf("message" to "正文"), mentions = mapOf("甲" to 42L), syncToDynamic = true))
        val fields = form(fixture.api().single())
        assertEquals("123", fields["oid"])
        assertEquals("47", fields["type"])
        assertEquals("正文", fields["message"])
        assertEquals(mapOf("甲" to "42"), json(fields.getValue("at_name_to_mid")).mapValues { it.value.jsonPrimitive.content })
        assertEquals("1", fields["sync_to_dynamic"])
        assertTrue("root" !in fields && "parent" !in fields)
    }

    @Test fun replyTypeAliasAndItemTypePrecedenceArePreserved() = runBlocking {
        val fixture = Fixture("""{"code":0,"data":{"replies":[]}}""", OK, OK, OK, OK)
        fixture.source.load("reply", request("reply", mapOf("oid" to "123", "replyType" to "47")))
        fixture.source.perform(BrowseAction("sendReply", "reply", mapOf("oid" to "123",
            "type" to "3", "replyType" to "47"), values = mapOf("message" to "回复")))
        val item = BrowseItem("55", "评论", arguments = mapOf("type" to "1"),
            raw = json("""{"rpid_str":"55","type":1}"""))
        fixture.source.perform(BrowseAction("sendReply", "reply", mapOf("oid" to "123", "type" to "47"),
            item, mapOf("message" to "回复")))
        fixture.source.perform(BrowseAction("likeReply", "reply", mapOf("oid" to "123", "type" to "47"), item))
        fixture.source.perform(BrowseAction("deleteReply", "reply", mapOf("oid" to "123", "type" to "47"), item))
        val sent = fixture.api()
        assertEquals("47", sent[0].url.queryParameter("type"))
        assertEquals("3", form(sent[1])["type"])
        assertEquals("1", form(sent[2])["type"])
        assertEquals("1", form(sent[3])["type"])
        assertEquals("1", form(sent[4])["type"])
    }

    @Test fun threadActionsReturnServerIdentityAndReversibleLikeState() = runBlocking {
        val fixture = Fixture("""{"code":0,"data":{"reply":{"rpid_str":"9007199254740993",
            "reply_control":{"action":1},"like":2,"content":{"message":"已发布"}}}}""", OK, OK)
        val args = mapOf("oid" to "123", "root" to "41", "type" to "1")
        val posted = requireNotNull(fixture.source.perform(BrowseAction("sendReply", "replyDetail", args,
            BrowseItem("52", "子评论"), mapOf("message" to "已发布"))).reply)
        assertEquals("9007199254740993", posted.id)
        assertEquals("52", posted.raw.str("parent_str"))
        assertEquals(args, posted.arguments)
        assertEquals("已发布", posted.content)
        val unliked = requireNotNull(fixture.source.perform(BrowseAction("likeReply", "replyDetail", args, posted)).reply)
        val liked = requireNotNull(fixture.source.perform(BrowseAction("likeReply", "replyDetail", args, unliked)).reply)
        assertEquals(1L, unliked.raw.number("like"))
        assertEquals(2L, liked.raw.number("like"))
        assertEquals(listOf("0", "1"), fixture.api().drop(1).map { form(it)["action"] })
    }

    @Test fun replyAndWhisperActionsUseRealPayloads() = runBlocking {
        val fixture = Fixture(OK, OK, OK, OK, OK)
        val reply = BrowseItem("55", "评论", arguments = mapOf("oid" to "123", "type" to "1", "root" to "55"), raw = json("""{"rpid_str":"55","action":0,"member":{"mid":"42"}}"""))
        assertEquals("发送成功", fixture.source.perform(BrowseAction("sendReply", "reply", mapOf("oid" to "123", "type" to "1"), reply, mapOf("message" to "回复", "parent" to "55", "root" to "55"), 42L)).message)
        assertEquals("点赞成功", fixture.source.perform(BrowseAction("likeReply", "reply", emptyMap(), reply, currentMid = 42L)).message)
        assertEquals("删除成功", fixture.source.perform(BrowseAction("deleteReply", "reply", emptyMap(), reply, currentMid = 42L)).message)
        assertEquals("发送成功", fixture.source.perform(BrowseAction("sendMessage", "whisperDetail", mapOf("talkerId" to "99"), values = mapOf("message" to "你好"), currentMid = 42L)).message)
        assertEquals("删除成功", fixture.source.perform(BrowseAction("deleteSession", "whisper", emptyMap(), BrowseItem("99", "对方", arguments = mapOf("talkerId" to "99")), currentMid = 42L)).message)
        val sent = fixture.api(); val add = form(sent[0]); val like = form(sent[1]); val send = sent[3]; val remove = form(sent[4])
        assertEquals("/x/v2/reply/add", sent[0].url.encodedPath); assertEquals("55", add["root"]); assertEquals("55", add["parent"])
        assertEquals("/x/v2/reply/action", sent[1].url.encodedPath); assertEquals("1", like["action"])
        assertEquals("/x/v2/reply/del", sent[2].url.encodedPath); assertEquals("55", form(sent[2])["rpid"])
        assertEquals("/web_im/v1/web_im/send_msg", send.url.encodedPath); assertEquals("42", send.url.queryParameter("w_sender_uid"))
        assertEquals("99", send.url.queryParameter("w_receiver_id")); assertTrue(send.url.queryParameter("w_rid") != null)
        assertEquals("42", json(form(send)["msg"]!!).getValue("sender_uid").jsonPrimitive.content)
        assertEquals("你好", json(json(form(send)["msg"]!!).getValue("content").jsonPrimitive.content).getValue("content").jsonPrimitive.content)
        assertEquals("/session_svr/v1/session_svr/remove_session", sent[4].url.encodedPath); assertEquals("99", remove["talker_id"])
    }

    @Test fun invalidAndUnsupportedCallsFailBeforeNetwork() = runBlocking {
        val fixture = Fixture()
        assertTrue(runCatching { fixture.source.load("articleList", request("articleList")) }.exceptionOrNull() is IllegalArgumentException)
        assertTrue(runCatching { fixture.source.load("home", request("home")) }.exceptionOrNull() is UnsupportedOperationException)
        assertTrue(runCatching { fixture.source.load("article", request("article", mapOf("id" to "cv88"))) }
            .exceptionOrNull() is UnsupportedOperationException)
        assertTrue(runCatching { fixture.source.perform(BrowseAction("sendReply", "reply", mapOf("oid" to "1"), values = mapOf("message" to " "))) }.exceptionOrNull() is IllegalArgumentException)
        assertTrue(runCatching { fixture.source.perform(BrowseAction("delete", "reply", emptyMap())) }.exceptionOrNull() is UnsupportedOperationException)
        assertTrue(fixture.requests.isEmpty())
    }

    @Test fun pictureOnlyReplyIsRejectedBeforeUpload() = runBlocking {
        val fixture = Fixture()
        val action = BrowseAction("sendReply", "reply", mapOf("oid" to "123"),
            values = mapOf("message" to "  "), pictureUris = listOf("content://fixture/preview.png"))
        val failure = runCatching { fixture.source.perform(action) }.exceptionOrNull()
        assertEquals("评论内容不能为空", failure?.message)
        assertTrue(fixture.requests.isEmpty())
    }

    @Test fun addReplySerializesMentionsSyncAndUploadedPicturesAndStopsOnUploadFailure() = runBlocking {
        val fixture = Fixture(OK)
        fixture.repository.addReply(123, "正文", type = 1, mentions = mapOf("甲" to 42L),
            syncToDynamic = true, upload = {
                Json.parseToJsonElement("""[{"img_src":"https://i.example/a.jpg","img_width":640,"img_height":480}]""") as JsonArray
            })
        val fields = form(fixture.api().single())
        assertEquals("42", json(fields.getValue("at_name_to_mid")).getValue("甲").jsonPrimitive.content)
        assertEquals("1", fields["sync_to_dynamic"])
        assertEquals("https://i.example/a.jpg", Json.parseToJsonElement(fields.getValue("pictures")).jsonArray.single()
            .jsonObject.getValue("img_src").jsonPrimitive.content)

        val failed = Fixture()
        val error = runCatching {
            failed.repository.addReply(123, "正文", upload = { throw IllegalStateException("upload failed") })
        }.exceptionOrNull()
        assertEquals("upload failed", error?.message)
        assertTrue(failed.api().isEmpty())
    }

    private companion object {
        const val WBI_KEYS = """{"code":0,"data":{"wbi_img":{"img_url":"https://i0.hdslb.com/bfs/wbi/7cd084941338484aae1ad9425b84077c.png","sub_url":"https://i0.hdslb.com/bfs/wbi/4932caff0ff746eab6f01bf08b70ac45.png"}}}"""
        const val OK = """{"code":0,"data":{}}"""
    }
}
