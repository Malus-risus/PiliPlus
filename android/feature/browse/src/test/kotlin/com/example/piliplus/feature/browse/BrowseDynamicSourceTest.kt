package com.example.piliplus.feature.browse

import com.example.piliplus.core.data.AppPreferences
import com.example.piliplus.core.network.AnonymousSession
import com.example.piliplus.core.network.ApiException
import com.example.piliplus.core.network.BiliApiClient
import com.example.piliplus.core.network.BiliEndpoints
import com.example.piliplus.core.network.BiliRepository
import com.example.piliplus.core.network.NetworkSession
import com.example.piliplus.core.network.ReplyHistoryWrite
import java.util.ArrayDeque
import java.util.Collections
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import okhttp3.FormBody
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BrowseDynamicSourceTest {
    private class Fixture(
        vararg bodies: String, csrf: String? = "main-csrf", routeCommentAsGuest: Boolean = false,
        responseFor: ((Request) -> String)? = null,
    ) {
        private val responses = ArrayDeque(bodies.toList())
        val requests: MutableList<Request> = Collections.synchronizedList(mutableListOf())
        val session = object : NetworkSession by AnonymousSession {
            override fun bind(url: String): NetworkSession = this
            override val csrf: String? = csrf
            override fun csrfFor(url: String): String? = csrf
            override fun cookieHeader(url: String): String? = if (csrf == null) null else "DedeUserID=42; SESSDATA=main-cookie"
        }
        private val router = if (routeCommentAsGuest) object : NetworkSession by AnonymousSession {
            override fun bind(url: String): NetworkSession =
                if (url.endsWith(BiliEndpoints.replyAdd)) AnonymousSession else session
        } else session
        private val client = OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            requests += request
            val body = responseFor?.invoke(request) ?: synchronized(responses) { responses.removeFirst() }
            Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(200).message("OK")
                .body(body.toByteArray(Charsets.UTF_8).toResponseBody("application/json".toMediaType())).build()
        }.build()
        val saved = mutableListOf<String>()
        private val repository = BiliRepository(BiliApiClient(
            session = router, client = client, clock = { 1702204169L },
        ), bindReplyHistory = { ReplyHistoryWrite(added = { saved += it.str("rpid") }) })
        val source = BrowseDynamicSource(repository)
        val preferences = MutableStateFlow(AppPreferences())
        val filters = DynamicFeedFilters(preferences)
        val browse = BiliBrowseDataSource(repository, dynamicFilters = filters)
        fun forSession(key: String) = BiliBrowseDataSource(repository, dynamicFilters = filters, dynamicDetailOwner = key)
    }

    private fun request(
        route: String, arguments: Map<String, String> = emptyMap(), filters: Map<String, String> = emptyMap(),
        page: Int = 1, cursor: Map<String, String> = emptyMap(), mid: Long? = 42L,
    ) = BrowseRequest(route, arguments, filters, page, cursor, mid)

    private fun form(request: Request): Map<String, String> =
        (request.body as? FormBody)?.let { body ->
            (0 until body.size).associate { body.name(it) to body.value(it) }
        }.orEmpty()

    private fun json(request: Request): JsonObject =
        Json.parseToJsonElement(okio.Buffer().also { request.body!!.writeTo(it) }.readUtf8()).jsonObject

    @Test fun routesAndCapabilitiesAreExactlyTheImplementedDynamicSurface() {
        val fixture = Fixture()
        assertEquals(setOf("dynamic", "dynamicDetail", "topic", "topicSearch", "vote", "dynamicEditor"), fixture.source.routes)
        assertEquals(setOf("likeDynamic", "deleteDynamic", "publishDynamic", "vote", "createVote",
            "likeTopic", "favoriteTopic"), fixture.source.capabilities)
    }

    @Test fun dynamicFeedUsesCursorTypeAndSkipsFilteredLoadNextRounds() = runBlocking {
        val fixture = Fixture(
            """{"code":0,"data":{"has_more":true,"offset":"empty-round","load_next":true,"items":[]}}""",
            """{"code":0,"data":{"has_more":true,"offset":"next","total":3,"items":[$DYNAMIC]}}""",
        )
        val page = fixture.source.load("dynamic", request("dynamic", filters = mapOf("type" to "video")))
        val sent = fixture.requests
        assertEquals(2, sent.size)
        assertEquals(BiliEndpoints.followDynamic, sent.first().url.encodedPath)
        assertEquals("video", sent.first().url.queryParameter("type"))
        assertFalse("offset" in sent.first().url.queryParameterNames)
        assertEquals("empty-round", sent.last().url.queryParameter("offset"))
        assertEquals("next", page.cursor["offset"])
        assertEquals(3, page.totalResults)
        assertTrue(page.hasMore)
        assertTrue(page.retainDuplicates)
        assertEquals("100", page.items.single().id)
    }

    @Test fun upTabUsesTheInitialHostUntilSelectionAndRejectsInvalidExplicitIds() = runBlocking {
        val fixture = Fixture(responseFor = { """{"code":0,"data":{"items":[]}}""" })
        val up = request("dynamic", filters = mapOf("type" to "up"))
        fixture.browse.load(up)
        fixture.browse.load(up.copy(arguments = mapOf("hostMid" to "42")))
        assertEquals(listOf("-1", "42"), fixture.requests.map { it.url.queryParameter("host_mid") })
        assertTrue(fixture.requests.none { "type" in it.url.queryParameterNames })
        for (id in listOf("0", "-1", "invalid")) {
            val failure = runCatching { fixture.browse.load(up.copy(arguments = mapOf("hostMid" to id))) }
            assertTrue(failure.exceptionOrNull() is IllegalArgumentException)
        }
        assertEquals(2, fixture.requests.size)
    }

    @Test fun dynamicFiltersReadTheOriginalAndCurrentPostAndContinuePastFullyHiddenPages() = runBlocking {
        val goods = """{"modules":{"module_dynamic":{"additional":{"type":"ADDITIONAL_TYPE_GOODS"}}}}"""
        val word = """{"modules":{"module_dynamic":{"desc":{"text":"hI"},"major":{"type":"MAJOR_TYPE_ARCHIVE",
            "opus":{"title":"A","summary":{"text":"b"}},"archive":{"title":"C"}}}}}"""
        val hidden = """[$goods,{"orig":$goods},$word,{"orig":$word}]"""
        val fixture = Fixture(
            """{"code":0,"data":{"items":$hidden,"has_more":true,"offset":"next"}}""",
            """{"code":0,"data":{"items":[$DYNAMIC],"has_more":true,"offset":"end"}}""",
            """{"code":0,"data":{"items":$hidden,"has_more":false}}""",
        )
        fixture.preferences.value = AppPreferences(JsonObject(mapOf(
            "antiGoodsDyn" to JsonPrimitive(true), "banWordForDyn" to JsonPrimitive("^abHIC$"),
        )))
        val first = request("dynamic")
        val page = fixture.browse.load(first)
        assertEquals("100", page.items.single().id)
        assertEquals("next", fixture.requests.last().url.queryParameter("offset"))
        fixture.preferences.value = AppPreferences()
        assertEquals(4, fixture.browse.load(first.copy(page = 2, cursor = page.cursor)).items.size)
    }

    @Test fun temporaryBlocksSkipOnlyFeedAuthorsAndCannotLoopBackToTheOriginalOffset() = runBlocking {
        val fixture = Fixture(
            """{"code":0,"data":{"items":[$DYNAMIC],"has_more":true,"offset":"B"}}""",
            """{"code":0,"data":{"items":[$DYNAMIC],"has_more":true,"offset":"A"}}""",
            """{"code":0,"data":{"items":[$DYNAMIC,{"id_str":"2","orig":$DYNAMIC}]}}""",
            """{"code":0,"data":{"items":[$DYNAMIC]}}""",
        )
        fixture.filters.hide(42)
        val page = fixture.browse.load(request("dynamic", cursor = mapOf("offset" to "A")))
        assertTrue(page.items.isEmpty())
        assertFalse(page.hasMore)
        assertEquals(2, fixture.requests.size)
        assertEquals("2", fixture.browse.load(request("dynamic")).items.single().id)
        val up = request("dynamic", filters = mapOf("type" to "up", "hostMid" to "42"))
        assertEquals("100", fixture.browse.load(up).items.single().id)
    }

    @Test fun dynamicKeywordChecksOnlyTheMatchingMajorTitleAndRejectsMalformedSavedPatterns() {
        val settings = MutableStateFlow(AppPreferences(JsonObject(mapOf("banWordForDyn" to JsonPrimitive("hidden")))))
        val filters = DynamicFeedFilters(settings)
        for (key in listOf("archive", "ugc_season", "pgc", "courses")) {
            val row = Json.parseToJsonElement("""{"modules":{"module_dynamic":{"major":{
                "type":"MAJOR_TYPE_${key.uppercase()}","$key":{"title":"HIDDEN"}}}}}""").jsonObject
            assertTrue(filters.visible(listOf(row), "up").isEmpty())
        }
        val untouched = Json.parseToJsonElement("""{"modules":{"module_dynamic":{"major":{
            "type":"MAJOR_TYPE_OPUS","archive":{"title":"hidden"}}}}}""").jsonObject
        assertEquals(listOf(untouched), filters.visible(listOf(untouched), "video"))
        settings.value = AppPreferences(JsonObject(mapOf("banWordForDyn" to JsonPrimitive("["))))
        assertTrue(runCatching { filters.visible(listOf(untouched), "all") }.exceptionOrNull() is IllegalArgumentException)
    }

    @Test fun dynamicFeedReturnsBaselineNoDataMessageForCode4101132AndValidatesType() = runBlocking {
        val noData = Fixture("""{"code":4101132,"message":"ignored"}""")
        val failure = runCatching { noData.source.load("dynamic", request("dynamic")) }.exceptionOrNull() as ApiException
        assertEquals(4101132, failure.code)
        assertEquals("没有数据", failure.message)
        val invalid = Fixture()
        assertTrue(runCatching { invalid.source.load("dynamic", request("dynamic", filters = mapOf("type" to "bad"))) }
            .exceptionOrNull() is IllegalArgumentException)
        assertTrue(invalid.requests.isEmpty())
    }

    @Test fun dynamicFeedStopsOnRepeatedCursorAndPreservesOtherApiErrors() = runBlocking {
        val repeated = Fixture("""{"code":0,"data":{"has_more":true,"offset":"same","items":[$DYNAMIC]}}""")
        val page = repeated.source.load("dynamic", request("dynamic", cursor = mapOf("offset" to "same")))
        assertFalse(page.hasMore)
        assertEquals("same", page.cursor["offset"])
        val missing = Fixture("""{"code":0,"data":{"has_more":true,"items":[$DYNAMIC]}}""")
        assertFalse(missing.source.load("dynamic", request("dynamic")).hasMore)
        val rejected = Fixture("""{"code":-403,"message":"原始错误","data":{"reason":"denied"}}""")
        val failure = runCatching { rejected.source.load("dynamic", request("dynamic")) }.exceptionOrNull() as ApiException
        assertEquals(-403, failure.code)
        assertEquals("原始错误", failure.message)
        assertEquals("denied", failure.payload!!.obj("data").str("reason"))
    }
    private fun dynamicCard(type: String, major: String) = BrowseParsers.dynamic(Json.parseToJsonElement("""
        {"id_str":"101","type":"DYNAMIC_TYPE_$type","modules":{"module_author":{"name":"作者"},
         "module_dynamic":{"major":{$major}}}}
    """).jsonObject)

    @Test fun dynamicBodiesUseTheMediaIdentityWhileLongPressKeepsItsCover() = runBlocking {
        val fixture = Fixture()
        suspend fun open(type: String, major: String) = fixture.browse.resolveDestination(dynamicCard(type, major), null)
        assertEquals("article" to mapOf("id" to "101", "type" to "opus"), open("ARTICLE", ""))
        assertEquals("liveRoom" to mapOf("roomId" to "90"), open("LIVE", """"live":{"id":90}"""))
        val live = """"live_rcmd":{"content":"{\"live_play_info\":{\"room_id\":91,\"cover\":\"//example.org/c\"}}"}"""
        val target = "liveRoom" to mapOf("roomId" to "91")
        assertEquals(target, open("LIVE_RCMD", live))
        assertEquals(target, open("SUBSCRIPTION_NEW", """"subscription_new":{$live}"""))
        assertEquals("//example.org/c", dynamicCard("LIVE_RCMD", live).raw.dynamicMedia()?.str("cover"))
        assertEquals(null, open("LIVE_RCMD", """"live_rcmd":{"content":"{"}"""))
        assertEquals("favoriteFolder" to mapOf("mediaId" to "35", "heroTag" to "cover"),
            open("MEDIALIST", """"medialist":{"id":35,"cover":"cover","jump_url":"//www.bilibili.com/medialist/detail/ml35"}"""))
        assertEquals("webview" to mapOf("url" to "https://example.org/list", "inApp" to "true"),
            open("MEDIALIST", """"medialist":{"jump_url":"http://example.org/list"}"""))
        assertEquals("暂未支持的类型，请联系开发者",
            runCatching { open("PGC", """"pgc":{"epid":12}""") }.exceptionOrNull()?.message)
        assertTrue(fixture.requests.isEmpty())
    }

    @Test fun archivesAndCollectionsReadTheFirstCidAndRotatedDimensionsByBvid() = runBlocking {
        val data = """{"code":0,"data":[{"cid":42,"dimension":{"width":1280,"height":720,"rotate":1}},{"cid":99}]}"""
        val fixture = Fixture(data, data)
        val archive = dynamicCard("AV", """"archive":{"bvid":"BV123","title":"视频","cover":"//example.org/1"}""")
        val collection = dynamicCard("UGC_SEASON", """"ugc_season":{"aid":170001,"bvid":"BVwrong","title":"合集"}""")
        assertEquals("BV123", dynamicMenuBvid(archive.raw))
        for (item in listOf(archive, collection)) {
            val (route, args) = requireNotNull(fixture.browse.resolveDestination(item, null))
            assertEquals("video", route)
            assertEquals("42", args["cid"])
            assertEquals("720", args["dimensionWidth"])
            assertEquals("1280", args["dimensionHeight"])
            assertEquals("true", args["isVertical"])
            assertEquals(if (item == archive) "视频" else "合集", args["title"])
            assertEquals(if (item == archive) null else "170001", args["aid"])
            assertEquals(setOf("bvid"), fixture.requests.last().url.queryParameterNames)
        }
        assertEquals(listOf("BV123", browseAvToBv(170001L)), fixture.requests.map { it.url.queryParameter("bvid") })
    }

    @Test fun pgcUnionAndRedirectedArchivesResolveEpisodesBeforeOpeningThePlayer() = runBlocking {
        val pgc = """{"code":0,"result":{"season_id":10,"episodes":[{"ep_id":12,"cid":31,"bvid":"BV12"}]}}"""
        val fixture = Fixture(pgc, pgc, WBI_KEYS, """{"code":0,"data":{"redirect_url":"/bangumi/play/ep12"}}""", pgc,
            """{"code":0,"data":{"season_id":15,"episodes":[{"id":25,"aid":170001,"cid":41}]}}""")
        for (card in listOf(
            dynamicCard("PGC_UNION", """"pgc":{"epid":12}"""),
            dynamicCard("AV", """"archive":{"type":2,"bvid":"BV12","jump_url":"/bangumi/play/ep12"}"""),
            dynamicCard("AV", """"archive":{"type":2,"bvid":"BV12"}"""),
        )) {
            val args = requireNotNull(fixture.browse.resolveDestination(card, null)).second
            assertEquals("pgc", args["videoType"])
            assertEquals("31", args["cid"])
            assertEquals("12", args["epId"])
        }
        val course = dynamicCard("COURSES_SEASON", """"courses":{"id":15}""")
        val args = requireNotNull(fixture.browse.resolveDestination(course, null)).second
        assertEquals("pugv", args["videoType"])
        assertEquals("41", args["cid"])
        assertEquals("15", fixture.requests.last().url.queryParameter("season_id"))
        assertEquals(listOf(BiliEndpoints.pgcInfo, BiliEndpoints.pgcInfo, BiliEndpoints.userInfo, BiliEndpoints.videoIntro,
            BiliEndpoints.pgcInfo, BiliEndpoints.pugvInfo), fixture.requests.map { it.url.encodedPath })
    }

    @Test fun expandingTextSkipsTheMediaTargetAndDoesNotScrollToComments() = runBlocking {
        val fixture = Fixture()
        val live = dynamicCard("LIVE", """"live":{"id":90}""")
        val expanded = live.copy(arguments = live.arguments + ("viewComment" to "false"))
        assertEquals("dynamicDetail" to mapOf("id" to "101"), fixture.browse.resolveDestination(expanded, null))
        val opus = expanded.copy(raw = JsonObject(expanded.raw + ("basic" to
            Json.parseToJsonElement("""{"comment_type":12}"""))))
        assertEquals("article" to mapOf("id" to "101", "type" to "opus"), fixture.browse.resolveDestination(opus, null))
        assertTrue(fixture.requests.isEmpty())
    }

    @Test fun commentsOpenThePostOrOpusUnlessAFoldedLinkRequiresFreshDetail() = runBlocking {
        val fixture = Fixture("""{"code":0,"data":{"item":{"basic":{"comment_type":12}}}}""",
            """{"code":0,"data":{"item":$DYNAMIC}}""")
        val id = "9007199254740993"
        val args = mapOf("id" to id, "viewComment" to "true")
        suspend fun comments(type: Int, node: String, kind: String = "DYNAMIC_TYPE_AV"): Pair<String, Map<String, String>>? {
            val post = BrowseParsers.dynamic(Json.parseToJsonElement("""
                {"id_str":"$id","type":"$kind","basic":{"comment_type":$type,"comment_id_str":"123"},
                 "modules":{"module_dynamic":{"desc":{"rich_text_nodes":[$node]}}}}
            """).jsonObject)
            return fixture.browse.resolveDestination(post.copy(arguments = args), null)
        }
        val hidden = """{"type":"RICH_TEXT_NODE_TYPE_WEB"}"""
        assertEquals("dynamicDetail" to args, comments(1, ""))
        assertEquals("dynamicDetail" to args, comments(17, "", "DYNAMIC_TYPE_ARTICLE"))
        assertEquals("article" to args + ("type" to "opus"), comments(12, hidden))
        assertEquals("dynamicDetail" to args, comments(17, """{"type":"RICH_TEXT_NODE_TYPE_WEB","jump_url":"https://example.org"}"""))
        assertTrue(fixture.requests.isEmpty())
        assertEquals("article" to mapOf("id" to id, "type" to "opus"), comments(17, hidden))
        assertEquals("dynamicDetail" to mapOf("id" to id),
            comments(17, """{"type":"RICH_TEXT_NODE_TYPE_TEXT","orig_text":"网页链接"}"""))
        assertEquals(listOf(id, id), fixture.requests.map { it.url.queryParameter("id") })
    }

    @Test fun suppliedPostsAreConsumedOnceAndNeverCrossSessionsOrTargets() = runBlocking {
        val fixture = Fixture(responseFor = { request ->
            val id = request.url.queryParameter("id")
            """{"code":0,"data":{"item":{"id_str":"$id","modules":{"module_dynamic":{"desc":{"text":"刷新"}}}}}}"""
        })
        val feed = fixture.forSession("main:watch:recommend")
        val detail = fixture.forSession("main:watch:recommend")
        val post = BrowseParsers.dynamic(Json.parseToJsonElement(DYNAMIC).jsonObject)
        suspend fun open(): Map<String, String> {
            val (route, args) = requireNotNull(feed.resolveDestination(post, 42L))
            assertEquals("dynamicDetail", route)
            assertEquals(mapOf("id" to "100"), args - "detailToken")
            java.util.UUID.fromString(args.getValue("detailToken"))
            return args
        }
        val first = request("dynamicDetail", open())
        assertEquals(post.raw, detail.load(first).items.single().raw)
        assertTrue(fixture.requests.isEmpty())
        assertEquals("刷新", detail.load(first).items.single().content)
        for (key in listOf("other:watch:recommend", "relogin:watch:recommend", "main:new:recommend", "main:watch:new")) {
            val mid = if (key.startsWith("other")) 7L else 42L
            val next = request("dynamicDetail", open(), mid = mid)
            assertEquals("刷新", fixture.forSession(key).load(next).items.single().content)
        }
        val changed = request("dynamicDetail", open() + ("id" to "101"))
        assertEquals("101", detail.load(changed).items.single().id)
        assertEquals(List(5) { "100" } + "101", fixture.requests.map { it.url.queryParameter("id") })
    }

    @Test fun foldedLinkHandsTheResolvedBodyToTheDetailWithoutAnotherRequest() = runBlocking {
        val fixture = Fixture("""{"code":0,"data":{"item":$DYNAMIC}}""")
        val post = BrowseParsers.dynamic(Json.parseToJsonElement("""
            {"id_str":"100","modules":{"module_dynamic":{"desc":{"rich_text_nodes":[{"type":"RICH_TEXT_NODE_TYPE_WEB"}]}}}}
        """).jsonObject)
        val (route, args) = requireNotNull(fixture.forSession("main").resolveDestination(
            post.copy(arguments = post.arguments + ("viewComment" to "true")), 42L))
        assertEquals("dynamicDetail", route)
        assertEquals(mapOf("id" to "100"), args - "detailToken")
        assertEquals("正文", fixture.forSession("main").load(request(route, args)).items.single().content)
        assertEquals("100", fixture.requests.single().url.queryParameter("id"))
    }

    @Test fun dynamicDetailLoadsItemByLongIdAndByRidWithoutLosingExactParameters() = runBlocking {
        val byId = Fixture("""{"code":0,"data":{"item":$DYNAMIC}}""")
        assertEquals("100", byId.source.load("dynamicDetail", request("dynamicDetail", mapOf("id" to "100")))
            .items.single().arguments["id"])
        assertEquals(BiliEndpoints.dynamicDetail, byId.requests.single().url.encodedPath)
        assertEquals("100", byId.requests.single().url.queryParameter("id"))
        val idUrl = byId.requests.single().url
        assertFalse("type" in idUrl.queryParameterNames || "rid" in idUrl.queryParameterNames)
        assertEquals("main-csrf", idUrl.queryParameter("csrf"))

        val byRid = Fixture("""{"code":0,"data":{"item":$DYNAMIC}}""")
        byRid.source.load("dynamicDetail", request("dynamicDetail", mapOf("rid" to "88", "type" to "2")))
        val sent = byRid.requests.single()
        assertEquals("-480", sent.url.queryParameter("timezone_offset"))
        assertEquals("88", sent.url.queryParameter("rid"))
        assertEquals("2", sent.url.queryParameter("type"))
        assertEquals("Athena", sent.url.queryParameter("gaia_source"))
        assertEquals("333.1330", sent.url.queryParameter("web_location"))
        assertEquals("main-csrf", sent.url.queryParameter("csrf"))
        for (key in listOf("features", "timezone_offset", "gaia_source", "web_location", "x-bili-device-req-json")) {
            assertTrue(!idUrl.queryParameter(key).isNullOrEmpty())
            assertEquals(idUrl.queryParameter(key), sent.url.queryParameter(key))
        }
    }

    @Test fun albumLinksAlwaysUseRidLookupTypeAndKeepCommentIdsOutOfTheQuery() = runBlocking {
        val rid = "9007199254740993"
        for (args in listOf(mapOf("rid" to rid), mapOf("ridStr" to rid, "type" to "17"))) {
            val guest = Fixture("""{"code":0,"data":{"item":$DYNAMIC}}""", csrf = null)
            guest.source.load("dynamicDetail", request("dynamicDetail", args + ("rootRpId" to "41"), mid = null))
            val url = guest.requests.single().url
            assertEquals(rid, url.queryParameter("rid"))
            assertEquals("2", url.queryParameter("type"))
            assertTrue(url.queryParameterNames.intersect(setOf("id", "csrf", "rootRpId")).isEmpty())
        }
    }

    @Test fun topicLoadsTopHeaderAndCursorPageWithSortFilter() = runBlocking {
        val fixture = Fixture(
            """{"code":0,"data":{"top_details":{"topic_item":{"id":7,"name":"测试话题","description":"<说明> &amp;",
                "view":12000,"discuss":7,"fav":2,"like":3,"is_like":true},"topic_creator":{"uid":123,"name":"发起人","face":"//example.invalid/avatar"}}}}""",
            """{"code":0,"data":{"topic_card_list":{"has_more":true,"offset":"topic-next","items":[{"dynamic_card_item":$DYNAMIC}],
                "topic_sort_by_conf":{"show_sort_by":7,"all_sort_by":[{"sort_by":7,"sort_name":"热门"},
                    {"sort_by":2,"sort_name":"最新"},{"sort_by":-1,"sort_name":"无效"}]}}}}""",
        )
        val request = request("topic", mapOf("id" to "7"), mapOf("sort_by" to "1"))
        val header = fixture.browse.loadSection(fixture.browse.sectionIds(request).single(), request)
        val page = fixture.browse.load(request)
        assertEquals(2, fixture.requests.size)
        assertEquals(BiliEndpoints.topicTop, fixture.requests.first().url.newBuilder().query(null).build().toString())
        assertEquals("7", fixture.requests.first().url.queryParameter("topic_id"))
        assertEquals("Web", fixture.requests.first().url.queryParameter("source"))
        val feed = fixture.requests.last()
        assertEquals(BiliEndpoints.topicFeed, feed.url.encodedPath)
        assertEquals("1", feed.url.queryParameter("sort_by"))
        assertFalse("offset" in feed.url.queryParameterNames)
        assertEquals("20", feed.url.queryParameter("page_size"))
        assertEquals("7", header.items.single().id)
        assertEquals("测试话题", header.items.single().title)
        assertEquals("<说明> &amp;", header.items.single().subtitle)
        assertEquals("123", header.items.single().raw.textAt("topic_creator", "uid"))
        assertEquals(true, header.items.single().raw.flag("is_like"))
        assertEquals(false, header.items.single().raw.flag("is_fav"))
        assertEquals(12000L, header.items.single().raw.number("view"))
        assertEquals(7, page.topicSortBy)
        assertEquals(listOf("7" to "热门", "2" to "最新"), page.topicSortOptions)
        assertEquals("topic-next", page.cursor["offset"])
        assertTrue(page.hasMore)
    }

    @Test fun topicMutationsUseTheDisplayedStateAndRejectStaleOrMismatchedOwners() = runBlocking {
        val args = mapOf("id" to "7")
        val wrong = Fixture("""{"code":0,"data":{"top_details":{"topic_item":{"id":8,"name":"其他话题"}}}}""")
        assertTrue(wrong.browse.loadSection("topicTop", request("topic", args)).items.isEmpty())
        for (active in listOf(false, true)) {
            val fixture = Fixture("""{"code":0}""", """{"code":0}""", """{"code":-1,"message":"失败"}""")
            val item = BrowseItem("7", "话题", kind = BrowseKind.Topic,
                raw = JsonObject(mapOf("is_like" to JsonPrimitive(active), "is_fav" to JsonPrimitive(active))))
            val action = BrowseAction("likeTopic", "topic", args, item, currentMid = 42L)
            for (invalid in listOf(action.copy(currentMid = null), action.copy(currentMid = 43L),
                action.copy(route = "dynamic"), action.copy(arguments = mapOf("id" to "8")))) {
                assertTrue(runCatching { fixture.browse.perform(invalid) }.isFailure)
            }
            assertTrue(fixture.requests.isEmpty())
            assertFalse(fixture.browse.perform(action).refresh)
            val like = fixture.requests.single()
            assertEquals(BiliEndpoints.likeTopic, like.url.encodedPath)
            val base = mapOf("topic_id" to "7", "csrf" to "main-csrf")
            assertEquals(base + mapOf("up_mid" to "42", "business" to "topic",
                "action" to if (active) "cancel_like" else "like"), form(like))
            fixture.browse.perform(action.copy(name = "favoriteTopic"))
            val fav = fixture.requests.last()
            assertEquals(if (active) BiliEndpoints.delFavTopic else BiliEndpoints.addFavTopic, fav.url.encodedPath)
            assertEquals(base, form(fav))
            assertTrue(runCatching { fixture.browse.perform(action) }.exceptionOrNull() is ApiException)
        }
    }

    @Test fun topicRefreshSendsAnEmptyOffsetAndContinuationUsesTheServerValue() = runBlocking {
        val fixture = Fixture("""{"code":0,"data":{}}""", """{"code":0,"data":{}}""")
        for (offset in listOf("", "next")) {
            fixture.browse.load(request("topic", mapOf("id" to "7"), cursor = mapOf("offset" to offset)))
            assertEquals(offset, fixture.requests.last().url.queryParameter("offset"))
        }
    }

    @Test fun topicPagesKeepRepeatedAndUnknownCardsAndStopAtAnEmptyOrStalledPage() = runBlocking {
        val fixture = Fixture(
            """{"code":0,"data":{"topic_card_list":{"offset":"next","items":[{},{"topic_type":"x"},{"topic_type":"x"}]}}}""",
            """{"code":0,"data":{"topic_card_list":{"has_more":true,"offset":"next","items":[{}]}}}""",
            """{"code":0,"data":{"topic_card_list":{"has_more":true,"offset":"last","items":[]}}}""",
            """{"code":0,"data":{"topic_card_list":null}}""",
        )
        val initial = request("topic", mapOf("id" to "7"))
        val page = fixture.browse.load(initial)
        assertEquals(listOf("err", "x", "x"), page.items.map { it.title })
        assertTrue(page.retainDuplicates)
        assertTrue(page.hasMore)
        val next = initial.copy(cursor = page.cursor, page = 2)
        assertFalse(fixture.browse.load(next).hasMore)
        assertFalse(fixture.browse.load(next).hasMore)
        assertEquals(null, fixture.browse.load(next).topicSortBy)
    }

    @Test fun topicFoldRequestsOnlyTheTopicAndItsCurrentSortAndParsesReturnedCards() = runBlocking {
        val fixture = Fixture(
            """{"code":0,"data":{"topic_card_list":{"items":[{"fold_card_item":{"fold_count":2,"fold_desc":"展开"}}]}}}""",
            """{"code":0,"data":{"topic_card_list":null}}""",
            """{"code":0,"data":{"topic_card_list":{"items":null}}}""",
            """{"code":0,"data":{"topic_card_list":{"items":[{"dynamic_card_item":$DYNAMIC}]}}}""",
        )
        val initial = request("topic", mapOf("id" to "7"))
        val fold = fixture.browse.load(initial).items.single()
        assertTrue(fold.isTopicFold)
        assertEquals("展开", fold.title)
        val expand = initial.copy(filters = mapOf("sort_by" to "3"), cursor = mapOf("fold" to fold.id))
        repeat(2) { assertTrue(fixture.browse.load(expand).items.isEmpty()) }
        val page = fixture.browse.load(expand)
        val url = fixture.requests.last().url
        assertEquals(BiliEndpoints.topicFold, url.encodedPath)
        assertEquals("7", url.queryParameter("topic_id"))
        assertEquals("3", url.queryParameter("sort_by"))
        assertTrue(listOf("offset", "page_size", "source", "features").none { it in url.queryParameterNames })
        assertEquals(BrowseKind.Dynamic, page.items.single().kind)
    }

    @Test fun topicSearchUsesRecommendationsWithoutKeywordAndPagedPubSearchWithKeyword() = runBlocking {
        val recommended = Fixture("""{"code":0,"data":{"topic_items":[{"id":7,"name":"话题"}]}}""")
        val first = recommended.source.load("topicSearch", request("topicSearch"))
        assertEquals(BiliEndpoints.dynTopicRcmd, recommended.requests.single().url.encodedPath)
        assertEquals("25", recommended.requests.single().url.queryParameter("page_size"))
        assertEquals("topic", first.items.single().destination)
        assertEquals(mapOf("id" to "7", "name" to "话题"), first.items.single().arguments)

        val searched = Fixture(
            """{"code":0,"data":{"topic_items":[{"id":8,"name":"结果"}],"page_info":{"has_more":true}}}""",
            """{"code":0,"data":{"topic_items":[],"page_info":{"has_more":false}}}""",
        )
        val page = searched.source.load("topicSearch", request("topicSearch", filters = mapOf("keyword" to "猫")))
        assertEquals(BiliEndpoints.topicPubSearch, searched.requests.single().url.newBuilder().query(null).build().toString())
        assertEquals("猫", searched.requests.single().url.queryParameter("keywords"))
        assertEquals("20", searched.requests.single().url.queryParameter("page_size"))
        assertEquals("1", searched.requests.single().url.queryParameter("page_num"))
        assertEquals("20", page.cursor["offset"])
        val second = searched.source.load("topicSearch", request("topicSearch", filters = mapOf("keyword" to "猫"), page = 2))
        assertEquals("20", searched.requests.last().url.queryParameter("offset"))
        assertFalse(second.hasMore)
    }

    @Test fun emptyEditorSearchUsesPublishTopicsAndStopsOnAnEmptyContinuation() = runBlocking {
        val picker = Fixture(
            """{"code":0,"data":{"topic_items":[{"id":8,"name":"结果"}],"page_info":{"has_more":true}}}""",
            """{"code":0,"data":{"topic_items":[],"page_info":{"has_more":true}}}""",
        )
        val args = mapOf("returnTo" to "dynamicEditor")
        val page = picker.source.load("topicSearch", request("topicSearch", args))
        val first = picker.requests.single().url
        assertEquals(BiliEndpoints.topicPubSearch, first.newBuilder().query(null).build().toString())
        assertEquals("", first.queryParameter("keywords"))
        assertEquals("", first.queryParameter("content"))
        assertTrue(page.hasMore)
        val end = picker.source.load("topicSearch", request("topicSearch", args, page = 2, cursor = page.cursor))
        assertEquals("20", picker.requests.last().url.queryParameter("offset"))
        assertFalse(end.hasMore)
    }

    @Test fun voteLoadsSeparatedVoteInfoAndRejectsMissingId() = runBlocking {
        val fixture = Fixture("""{"code":0,"data":{"vote_info":{"vote_id":55,"title":"投票","desc":"说明","choice_cnt":2,"options":[{"opt_idx":0,"opt_desc":"甲","cnt":2},{"opt_idx":1,"opt_desc":"乙","cnt":3}]},"my_votes":[0]}}""")
        val page = fixture.source.load("vote", request("vote", mapOf("id" to "55")))
        assertEquals(BiliEndpoints.voteInfo, fixture.requests.single().url.encodedPath)
        assertEquals("55", fixture.requests.single().url.queryParameter("vote_id"))
        assertEquals("投票", page.header!!.title)
        assertEquals(listOf("0"), page.header.myVotes)
        val active = page.header.copy(raw = JsonObject(mapOf("end_time" to JsonPrimitive(100))))
        assertTrue(active.canVote(99))
        assertFalse(active.canVote(100))
        assertFalse(page.header.copy(raw = JsonObject(page.header.raw + active.raw)).canVote(99))
        assertEquals(listOf("0", "1"), page.items.map { it.id })
        assertEquals(listOf("甲", "乙"), page.items.map { it.title })
        val invalid = Fixture("""{"code":0,"data":{"vote_info":{"title":"没有编号"}}}""")
        val failure = runCatching { invalid.source.load("vote", request("vote", mapOf("id" to "55"))) }.exceptionOrNull() as ApiException
        assertEquals("无效的投票id", failure.message)
    }

    @Test fun votePicturesAndFolloweesOnlyExposeRemoteImagesAndValidMembers() = runBlocking {
        val fixture = Fixture("""{"code":0,"data":{"vote_info":{"vote_id":55,"type":1,"face":"//example.org/avatar",
            "options":[{"opt_idx":0,"img_url":"http://example.org/a"},{"opt_idx":1,"img_url":"file:///a"}]}}}""",
            """{"code":0,"data":{"votes":[{"uid":2,"name":"乙","votes":[1,0]},{"uid":0,"name":"无效"}]}}""")
        val request = request("vote", mapOf("id" to "55"))
        val page = fixture.browse.load(request)
        assertEquals("https://example.org/avatar", page.header?.cover)
        assertEquals(listOf("https://example.org/a", ""), page.items.map { it.cover })
        assertTrue(runCatching { fixture.browse.loadSection("followeeVotes", request.copy(currentMid = null)) }.isFailure)
        val friend = fixture.browse.loadSection("followeeVotes", request).items.single()
        assertEquals("2", friend.id)
        assertEquals("乙", friend.title)
        assertEquals("[1,0]", friend.raw["votes"].toString())
        assertEquals(2, fixture.requests.size)
        assertEquals(BiliEndpoints.followeeVotes + "?vote_id=55", fixture.requests.last().url.toString())
    }

    @Test fun voteRequiresTheRequestedIdAndKeepsTheSubmittedSelection() = runBlocking {
        val args = mapOf("id" to "55")
        val action = BrowseAction("vote", "vote", args, values = mapOf("votes" to "1", "anonymous" to "true"), currentMid = 42L)
        val mismatch = """{"code":0,"data":{"vote_info":{"vote_id":56}}}"""
        val invalid = Fixture(mismatch, mismatch)
        assertTrue(runCatching { invalid.source.load("vote", request("vote", args)) }.exceptionOrNull() is ApiException)
        assertTrue(runCatching { invalid.source.perform(action) }.exceptionOrNull() is ApiException)
        val inner = """{"code":0,"data":{"vote_info":{"vote_id":55,"my_votes":[0],"end_time":100,
            "options":[{"opt_idx":0},{"opt_idx":1}]}}}"""
        val fixture = Fixture(inner, inner, """{"code":0,"data":{"vote_info":{"vote_id":55}}}""")
        val page = fixture.source.load("vote", request("vote", args))
        assertTrue(checkNotNull(page.header).canVote(99))
        repeat(2) {
            val updated = checkNotNull(fixture.source.perform(action).voteResult)
            assertEquals(listOf("1"), checkNotNull(updated.header).myVotes)
            assertEquals(1, (json(fixture.requests.last())["status"] as JsonPrimitive).intOrNull)
        }
    }

    @Test fun likeAndDeleteUseRepositoryPayloadsAndReportBaselineMessages() = runBlocking {
        val fixture = Fixture("""{"code":0,"data":{}}""", """{"code":0,"data":{}}""", """{"code":0,"data":{}}""")
        val item = BrowseItem("100", "动态", arguments = mapOf("id" to "100"))
        val toggle = BrowseAction("likeDynamic", "dynamic", emptyMap(), item, currentMid = 42L)
        for (invalid in listOf(toggle.copy(currentMid = null), toggle.copy(currentMid = 43L),
            toggle.copy(item = item.copy(id = "101")))) {
            assertTrue(runCatching { fixture.source.perform(invalid) }.isFailure)
        }
        assertTrue(fixture.requests.isEmpty())
        val resultLike = fixture.source.perform(toggle)
        assertEquals("点赞成功", resultLike.message)
        assertFalse(resultLike.refresh)
        val like = fixture.requests.first()
        assertEquals(BiliEndpoints.thumbDynamic, like.url.encodedPath)
        assertEquals("https://t.bilibili.com", like.header("Referer"))
        assertEquals(setOf("csrf"), like.url.queryParameterNames)
        assertEquals("main-csrf", like.url.queryParameter("csrf"))
        assertEquals("application/json", like.body?.contentType()?.toString()?.substringBefore(';'))
        assertEquals(Json.parseToJsonElement("""{"dyn_id_str":"100","up":1,"spmid":"333.1365.0.0"}"""), json(like))

        assertEquals("取消赞", fixture.source.perform(BrowseAction("likeDynamic", "dynamic", emptyMap(), item,
            mapOf("up" to "0"), 42L)).message)
        assertEquals(JsonPrimitive(2), json(fixture.requests[1])["up"])
        val post = item.copy(kind = BrowseKind.Dynamic, raw = Json.parseToJsonElement(
            """{"modules":{"module_author":{"mid":42}}}"""
        ).jsonObject)
        val action = BrowseAction("deleteDynamic", "dynamic", emptyMap(), post, currentMid = 42L)
        assertTrue(runCatching { fixture.source.perform(action.copy(route = "dynamicDetail")) }.isFailure)
        assertTrue(runCatching { fixture.source.perform(action.copy(currentMid = 43L)) }.isFailure)
        val other = post.copy(raw = Json.parseToJsonElement("""{"modules":{"module_author":{"mid":43}}}""").jsonObject)
        assertTrue(runCatching { fixture.source.perform(action.copy(item = other, currentMid = 43L)) }.isFailure)
        assertEquals(2, fixture.requests.size)
        val result = fixture.source.perform(action)
        assertEquals("删除成功", result.message)
        assertFalse(result.refresh)
        val delete = fixture.requests.last()
        assertEquals(BiliEndpoints.removeDynamic, delete.url.encodedPath)
        assertEquals("web", delete.url.queryParameter("platform"))
        assertEquals("main-csrf", delete.url.queryParameter("csrf"))
        assertEquals(setOf("platform", "csrf"), delete.url.queryParameterNames)
        assertEquals("application/json", delete.body?.contentType()?.toString()?.substringBefore(';'))
        assertEquals(Json.parseToJsonElement("""{"dyn_id_str":"100"}"""), json(delete))
    }

    @Test fun voteSelectionReplacesTheOldestChoiceAndKeepsSubmissionOrder() = runBlocking {
        val first = listOf("0")
        assertEquals(listOf("1"), toggleVoteOption(first, "1", 1))
        val both = toggleVoteOption(first, "1", null)
        assertEquals(listOf("0", "1"), both)
        val replaced = toggleVoteOption(both, "2", 2)
        assertEquals(listOf("1", "2"), replaced)
        val remaining = toggleVoteOption(replaced, "1", 2)
        assertEquals(listOf("2"), remaining)
        val reordered = toggleVoteOption(remaining, "1", 2)
        val fixture = Fixture("""{"code":0,"data":{"vote_info":{"vote_id":55}}}""")
        fixture.source.perform(BrowseAction("vote", "vote", articleVoteArgs(55L),
            values = mapOf("votes" to reordered.joinToString(",")), currentMid = 42L))
        val body = json(fixture.requests.single())
        assertEquals(listOf(2, 1), (body["votes"] as JsonArray).map { (it as JsonPrimitive).intOrNull })
    }

    @Test fun articleVoteUsesZeroDynamicId() = runBlocking {
        val fixture = Fixture("""{"code":0,"data":{"vote_info":{"vote_id":55}}}""")
        fixture.source.perform(BrowseAction("vote", "vote", articleVoteArgs(55L),
            values = mapOf("votes" to "0"), currentMid = 42L))
        val body = json(fixture.requests.single())
        assertEquals(55, (body["vote_id"] as JsonPrimitive).intOrNull)
        assertEquals(0, (body["dynamic_id"] as JsonPrimitive).intOrNull)
    }

    @Test fun votePostsJsonWithBoundIdentityAndValidatesSelections() = runBlocking {
        val fixture = Fixture("""{"code":0,"data":{"vote_info":{"vote_id":55,"my_votes":[0,2],
            "options":[{"opt_idx":0,"cnt":3},{"opt_idx":2,"cnt":1}]},"my_votes":[1]}}""")
        val result = fixture.source.perform(BrowseAction("vote", "vote", mapOf("id" to "55", "dynamicId" to "100"),
            values = mapOf("votes" to "0,2"), currentMid = 42L))
        assertEquals("投票成功", result.message)
        assertFalse(result.refresh)
        val updated = checkNotNull(result.voteResult)
        assertEquals(listOf("0", "2"), updated.header!!.myVotes)
        assertEquals(listOf("3", "1"), updated.items.map { it.subtitle })
        val sent = fixture.requests.single()
        assertEquals(BiliEndpoints.doVote, sent.url.encodedPath)
        assertEquals("main-csrf", sent.url.queryParameter("csrf"))
        val body = json(sent)
        assertEquals(55, (body["vote_id"] as JsonPrimitive).intOrNull)
        assertEquals(listOf(0, 2), (body["votes"] as JsonArray).map { (it as JsonPrimitive).intOrNull })
        assertEquals(42, (body["voter_uid"] as JsonPrimitive).intOrNull)
        assertEquals(100, (body["dynamic_id"] as JsonPrimitive).intOrNull)
        assertEquals("main-csrf", (body["csrf"] as JsonPrimitive).content)

        val anonymous = Fixture()
        assertTrue(runCatching { anonymous.source.perform(BrowseAction("vote", "vote", mapOf("id" to "55"),
            values = mapOf("votes" to "0"), currentMid = null)) }.exceptionOrNull() is IllegalArgumentException)
        assertTrue(anonymous.requests.isEmpty())
    }

    @Test fun createVotePostsBaselineVoteInfoAndReturnsOnlyTheAttachment() = runBlocking {
        val fixture = Fixture("""{"code":0,"data":{"vote_id":77}}""")
        val action = BrowseAction("createVote", "dynamicEditor", mapOf("text" to "正文", "title" to "保留"),
            values = mapOf("title" to "投票标题", "options" to "甲\n乙\n丙", "desc" to "说明"), currentMid = 42L)
        val result = fixture.source.perform(action)
        assertEquals("创建成功", result.message)
        assertEquals("77" to "投票标题", result.createdVote)
        assertEquals(null, result.navigation)
        val sent = fixture.requests.single()
        assertEquals(BiliEndpoints.createVote, sent.url.encodedPath)
        assertEquals("main-csrf", sent.url.queryParameter("csrf"))
        val info = json(sent)["vote_info"]!!.jsonObject
        assertEquals("投票标题", (info["title"] as JsonPrimitive).content)
        assertEquals(1, (info["choice_cnt"] as JsonPrimitive).intOrNull)
        assertEquals(42, (info["vote_publisher"] as JsonPrimitive).intOrNull)
        assertEquals(3, (info["options"] as JsonArray).size)
        assertFalse(result.refresh)

        val invalid = Fixture()
        assertTrue(runCatching { invalid.source.perform(BrowseAction("createVote", "dynamicEditor", emptyMap(),
            values = mapOf("title" to "标题", "options" to "只有一项"), currentMid = 42L)) }.exceptionOrNull() is IllegalArgumentException)
        assertTrue(invalid.requests.isEmpty())
    }

    @Test fun voteDeadlineUsesTheSameLocalMinuteTomorrow() {
        val opening = java.time.ZonedDateTime.parse("2026-03-07T12:34:12.500-05:00[America/New_York]")
        assertEquals(82_787L, defaultVoteDurationSeconds(opening))
        assertEquals(86_387L, defaultVoteDurationSeconds(opening.plusDays(1)))
    }

    @Test fun removedVoteIsNotUpdatedWhenCreatingItsReplacement() = runBlocking {
        val fixture = Fixture("""{"code":0,"data":{"vote_id":88}}""")
        val original = mapOf("voteId" to "77", "title" to "动态标题", "desc" to "旧说明",
            "type" to "1", "choice_cnt" to "2", "duration" to "5")
        val fields = mapOf("title" to " 新投票 ", "options" to " 甲\n乙 ")
        val result = fixture.source.perform(BrowseAction("createVote", "dynamicEditor", original,
            values = fields, currentMid = 42L))
        assertEquals("88" to " 新投票 ", result.createdVote)
        val sent = fixture.requests.single()
        assertEquals(BiliEndpoints.createVote, sent.url.encodedPath)
        val info = json(sent).obj("vote_info")
        assertFalse("vote_id" in info)
        assertEquals(" 新投票 ", info.str("title"))
        assertEquals("", info.str("desc"))
        assertEquals(0L, info.number("type"))
        assertEquals(1L, info.number("choice_cnt"))
        assertTrue(info.number("duration") > 5)
        assertEquals(listOf(" 甲", "乙 "), info.list("options").map { it.str("opt_desc") })
    }

    @Test fun voteUpdateRequiresAnExplicitIdAndNeverDropsAnEmptyOption() = runBlocking {
        val fixture = Fixture("""{"code":0,"data":{"vote_id":88}}""")
        val action = BrowseAction("createVote", "dynamicEditor", mapOf("voteId" to "77"),
            values = mapOf("voteId" to "88", "title" to "标题", "options" to "甲\n\n乙"), currentMid = 42L)
        assertTrue(runCatching { fixture.source.perform(action) }.exceptionOrNull() is IllegalArgumentException)
        assertTrue(fixture.requests.isEmpty())
        fixture.source.perform(action.copy(values = action.values + ("options" to "甲\n乙")))
        val sent = fixture.requests.single()
        assertEquals(BiliEndpoints.updateVote, sent.url.encodedPath)
        assertEquals(88L, json(sent).obj("vote_info").number("vote_id"))
    }

    @Test fun publishDynamicPostsDynReqWithTopicVoteFlagsAndEditWbiParameters() = runBlocking {
        val create = Fixture("""{"code":0,"data":{"dyn_id":"123"}}""")
        val result = create.source.perform(BrowseAction("publishDynamic", "dynamicEditor", emptyMap(),
            values = mapOf("text" to "正文", "title" to "标题", "topicId" to "7", "topicName" to "话题",
                "voteId" to "77", "voteTitle" to "投票", "private" to "1", "closeComments" to "1"), currentMid = 42L))
        assertEquals("发布成功", result.message)
        assertFalse(result.refresh)
        assertEquals("back" to emptyMap<String, String>(), result.navigation)
        assertEquals("123", result.createdDynamicId)
        val sent = create.requests.single()
        assertEquals(BiliEndpoints.createDynamic, sent.url.encodedPath)
        assertEquals("web", sent.url.queryParameter("platform"))
        assertEquals("main-csrf", sent.url.queryParameter("csrf"))
        val dyn = json(sent)["dyn_req"]!!.jsonObject
        assertEquals("标题", dyn.obj("content").str("title"))
        assertEquals(1, (dyn["scene"] as JsonPrimitive).intOrNull)
        val contents = (dyn["content"]!!.jsonObject["contents"] as JsonArray).map { it.jsonObject }
        assertEquals("正文", (contents[0]["raw_text"] as JsonPrimitive).content)
        assertEquals(4, (contents[1]["type"] as JsonPrimitive).intOrNull)
        assertEquals("77", (contents[1]["biz_id"] as JsonPrimitive).content)
        assertEquals("投票", (contents[1]["raw_text"] as JsonPrimitive).content)
        assertEquals(1, (dyn["option"]!!.jsonObject["private_pub"] as JsonPrimitive).intOrNull)
        assertEquals(1, (dyn["option"]!!.jsonObject["close_comment"] as JsonPrimitive).intOrNull)
        assertEquals(7, (dyn["topic"]!!.jsonObject["id"] as JsonPrimitive).intOrNull)

        val edit = Fixture(WBI_KEYS, """{"code":0,"data":{"dyn_id":"123"}}""")
        val saved = edit.source.perform(BrowseAction("publishDynamic", "dynamicEditor", mapOf("id" to "123"),
            values = mapOf("text" to "修改", "title" to "  "), currentMid = 42L))
        assertEquals("back" to mapOf("editedDynamicId" to "123"), saved.navigation)
        assertEquals(null, saved.createdDynamicId)
        assertEquals(2, edit.requests.size)
        assertEquals("/x/web-interface/nav", edit.requests.first().url.encodedPath)
        val editSent = edit.requests.last()
        assertEquals(BiliEndpoints.editDyn, editSent.url.encodedPath)
        assertEquals("  ", json(editSent).obj("dyn_req").obj("content").str("title"))
        assertEquals("123", json(editSent)["dyn_id_str"]!!.let { (it as JsonPrimitive).content })
        assertTrue(editSent.url.queryParameter("w_rid") != null)
        assertEquals("123", (json(editSent)["dyn_id_str"] as JsonPrimitive).content)
        assertEquals("web", editSent.url.queryParameter("platform"))
        assertEquals("main-csrf", editSent.url.queryParameter("csrf"))
        assertTrue(editSent.url.queryParameter("wts") != null)
        assertEquals("create.dynamic.web", (json(editSent)["dyn_req"]!!.jsonObject["meta"]!!.jsonObject["app_meta"]!!.jsonObject["from"] as JsonPrimitive).content)
    }

    @Test fun successfulCreationWithoutAnIdStillClosesTheEditor() = runBlocking {
        val fixture = Fixture("""{"code":0,"data":null}""")
        val result = fixture.source.perform(BrowseAction("publishDynamic", "dynamicEditor", emptyMap(),
            values = mapOf("text" to "新动态"), currentMid = 42L))
        assertEquals("back" to emptyMap<String, String>(), result.navigation)
        assertEquals(null, result.createdDynamicId)
    }

    @Test fun repostEditSeparatesIdsAndSendsBothRetainedAndExplicitlyClearedPermissions() = runBlocking {
        val args = mapOf("id" to "52", "repostId" to "51", "text" to " 我的转发 ",
            "private" to "1", "closeComments" to "1")
        for (retain in listOf(true, false)) {
            val fixture = Fixture(WBI_KEYS, """{"code":0,"data":{}}""")
            val values = if (retain) emptyMap() else mapOf("private" to "0", "closeComments" to "0")
            fixture.source.perform(BrowseAction("publishDynamic", "dynamicEditor", args,
                values = values, currentMid = 42L))
            val body = json(fixture.requests.last())
            assertEquals("52", body.str("dyn_id_str"))
            assertEquals("51", body.textAt("web_repost_src", "dyn_id_str"))
            val dyn = body.obj("dyn_req")
            assertEquals(4L, dyn.number("scene"))
            assertEquals(" 我的转发 ", dyn.obj("content").list("contents").single().str("raw_text"))
            val options = if (retain) """{"private_pub":1,"close_comment":1}""" else "{}"
            assertEquals(Json.parseToJsonElement(options), dyn["option"])
        }
    }

    @Test fun featuredCommentsReplaceClosedCommentsForBothCreationAndEdit() = runBlocking {
        for (edit in listOf(false, true)) {
            val fixture = if (edit) Fixture(WBI_KEYS, """{"code":0,"data":{}}""") else Fixture("""{"code":0,"data":{}}""")
            val args = if (edit) mapOf("id" to "52", "closeComments" to "1") else emptyMap()
            val action = BrowseAction("publishDynamic", "dynamicEditor", args,
                values = mapOf("text" to "稿件", "closeComments" to "0", "chooseComments" to "1"), currentMid = 42L)
            val conflict = action.copy(values = action.values + ("closeComments" to "1"))
            assertTrue(runCatching { fixture.source.perform(conflict) }.exceptionOrNull() is IllegalArgumentException)
            assertTrue(fixture.requests.isEmpty())
            fixture.source.perform(action)
            assertEquals(Json.parseToJsonElement("""{"up_choose_comment":1}"""),
                json(fixture.requests.last()).obj("dyn_req")["option"])
        }
    }

    @Test fun richRepostRetainsNodesAndIdsAfterEditingTextOnEitherSide() = runBlocking {
        val item = BrowseParsers.dynamic(Json.parseToJsonElement("""
            {"id_str":"52","orig":{"id_str":"51"},"modules":{"module_dynamic":{"major":{"opus":{"summary":{
              "text":"展示文本","rich_text_nodes":[
                {"type":"RICH_TEXT_NODE_TYPE_TEXT","orig_text":"前🙂"},
                {"type":"RICH_TEXT_NODE_TYPE_AT","orig_text":"作者","rid":"9007199254740995"},
                {"type":"RICH_TEXT_NODE_TYPE_EMOJI","orig_text":"[笑]","emoji":{"url":"//example.org/emote"}},
                {"type":"RICH_TEXT_NODE_TYPE_TOPIC","orig_text":"#话题#","rid":"80"},
                {"type":"RICH_TEXT_NODE_TYPE_AT","orig_text":"@读者","rid":"90"},
                {"type":"RICH_TEXT_NODE_TYPE_VOTE","orig_text":"投票","rid":"91"}
              ]}}}}}}
        """).jsonObject)
        val args = item.dynamicEditArgs(false)
        val draft = dynamicBody(args)
        assertEquals("前🙂作者${REPLY_IMAGE_PLACEHOLDER}#话题#@读者投票", draft.value.text)
        assertEquals("https://example.org/emote", draft.blocks[1].image)
        val edited = draft.insert("新").insert("后", range = androidx.compose.ui.text.TextRange(draft.value.text.length + 1))
        val fixture = Fixture(WBI_KEYS, """{"code":0,"data":{}}""")
        fixture.source.perform(BrowseAction("publishDynamic", "dynamicEditor", args,
            values = mapOf("text" to edited.message), dynamicContents = edited.dynamicContents(), currentMid = 42L))
        val body = json(fixture.requests.last())
        assertEquals("51", body.textAt("web_repost_src", "dyn_id_str"))
        val parts = body.obj("dyn_req").obj("content").list("contents")
        // Flutter prefixes the unmodified orig_text, including an existing @.
        assertEquals(listOf("新前🙂", "@作者", " ", "[笑]", "#话题#", "@@读者", " ", "投票", " ", "后"),
            parts.map { it.str("raw_text") })
        assertEquals(listOf(1L, 2L, 1L, 9L, 1L, 2L, 1L, 4L, 1L, 1L), parts.map { it.number("type") })
        assertEquals(listOf("", "9007199254740995", "", "", "", "90", "", "91", "", ""), parts.map { it.str("biz_id") })
    }

    @Test fun opusEditKeepsRemotePicturesInOrderUntilExplicitRemovalAndRepostStillWins() = runBlocking {
        val item = BrowseParsers.dynamic(Json.parseToJsonElement("""
            {"id_str":"52","modules":{"module_dynamic":{"major":{"opus":{"summary":{"text":"配文"},"pics":[
              {"url":"https://example.org/p","width":80,"height":"40","size":1.25,"src":"unused"},
              {"url":"https://example.org/p","width":20,"height":10}
            ]}}}}}
        """).jsonObject)
        val args = item.dynamicEditArgs(false)
        val original = editPictures(args["editPics"])
        assertEquals(Json.parseToJsonElement("""[
            {"img_src":"https://example.org/p","img_width":80,"img_height":40,"img_size":1.25},
            {"img_src":"https://example.org/p","img_width":20,"img_height":10,"img_size":null}
        ]"""), JsonArray(original))
        suspend fun send(values: Map<String, String>, repost: Boolean = false): JsonObject {
            val fixture = Fixture(WBI_KEYS, """{"code":0,"data":{}}""")
            fixture.source.perform(BrowseAction("publishDynamic", "dynamicEditor",
                if (repost) args + ("repostId" to "51") else args, values = values, currentMid = 42L))
            assertEquals(listOf("/x/web-interface/nav", BiliEndpoints.editDyn), fixture.requests.map { it.url.encodedPath })
            return json(fixture.requests.last()).obj("dyn_req")
        }
        val unchanged = send(emptyMap())
        assertEquals(2L, unchanged.number("scene"))
        assertEquals(original, unchanged.list("pics"))
        val partial = send(mapOf("editPics" to JsonArray(original.drop(1)).toString()), repost = true)
        assertEquals(4L, partial.number("scene"))
        assertEquals(original.drop(1), partial.list("pics"))
        val cleared = send(mapOf("editPics" to "[]"))
        assertEquals(1L, cleared.number("scene"))
        assertFalse("pics" in cleared)
    }

    @Test fun invalidEditPictureCannotSilentlyTurnAnEditIntoPlainText() = runBlocking {
        val fixture = Fixture()
        for (bad in listOf("[null]", "{}", """[{"img_src":"file:///image.png"}]""")) {
            val action = BrowseAction("publishDynamic", "dynamicEditor",
                mapOf("id" to "52", "text" to "正文", "editPics" to bad), currentMid = 42L)
            assertTrue(runCatching { fixture.source.perform(action) }.exceptionOrNull() is IllegalArgumentException)
        }
        assertTrue(fixture.requests.isEmpty())
    }

    private fun folder(attr: Int = 2) = BrowseItem(
        "321", "收藏夹名称", kind = BrowseKind.Text,
        raw = Json.parseToJsonElement("""{"id":321,"attr":$attr,"mid":99}""").jsonObject,
    )

    @Test fun publicFolderQuickShareUsesNumericSourceAndDoesNotEditAnExistingDynamic() = runBlocking {
        val fixture = Fixture("""{"code":0,"data":{"dyn_id":"789"}}""")
        assertEquals("789", fixture.source.shareFolder(folder(), 42L, ReplyDraft()))
        val sent = fixture.requests.single()
        assertEquals(BiliEndpoints.createDynamic, sent.url.encodedPath)
        assertEquals(setOf("platform", "csrf", "x-bili-device-req-json", "x-bili-web-req-json"), sent.url.queryParameterNames)
        assertEquals("main-csrf", sent.url.queryParameter("csrf"))
        assertEquals("42", sent.header("x-bili-mid"))
        assertEquals(null, sent.header("Origin"))
        val body = json(sent)
        assertFalse("dyn_id_str" in body)
        assertEquals(Json.parseToJsonElement("""{"revs_id":{"dyn_type":4300,"rid":321}}"""), body["web_repost_src"])
        val dyn = body.obj("dyn_req")
        assertEquals(5L, dyn.number("scene"))
        assertTrue(dyn.str("upload_id").startsWith("0_"))
        assertEquals(kotlinx.serialization.json.JsonNull, dyn["attach_card"])
        assertEquals(Json.parseToJsonElement("""{"contents":[{"raw_text":"","type":1,"biz_id":""}]}"""), dyn["content"])
    }

    @Test fun folderSharesKeepWhitespaceAndEncodeTextEmotesAfterMultipleMentions() = runBlocking {
        val fixture = Fixture("""{"code":0,"data":{}}""", """{"code":0,"data":{}}""")
        fixture.source.shareFolder(folder(), 42L, ReplyDraft().insert("  \n "))
        val draft = ReplyDraft().insert("@").insertMentions(
            listOf(ReplyMention("甲", 11L), ReplyMention("乙", 22L)), typedAt = true,
        ).insertEmote("[笑]", null)
        fixture.source.shareFolder(folder(), 42L, draft)
        val (empty, rich) = fixture.requests.map { json(it).obj("dyn_req").obj("content").list("contents") }
        assertEquals("  \n ", empty.single().str("raw_text"))
        assertEquals(listOf("@甲", " ", "@乙", " ", "[笑]"), rich.map { it.str("raw_text") })
        assertEquals(listOf(2L, 1L, 2L, 1L, 9L), rich.map { it.number("type") })
        assertEquals(listOf("11", "", "22", "", ""), rich.map { it.str("biz_id") })
    }

    @Test fun sharingPreservesSpacesMentionIdsAndEmotesAndRejectsInvalidSources() = runBlocking {
        val draft = ReplyDraft().insert(" 前 ").insert("@用户 ", "用户", 85L)
            .insert(REPLY_IMAGE_PLACEHOLDER, "[笑]", image = "https://example.org/1").insert(" 后 ")
        val fixture = Fixture("""{"code":0,"data":null}""")
        for (invalid in listOf(folder(3), folder(-1), folder().copy(id = "322"))) {
            assertTrue(runCatching { fixture.source.shareFolder(invalid, 42L, draft) }.isFailure)
        }
        assertTrue(runCatching { fixture.source.shareFolder(folder(), 99L, draft) }.isFailure)
        assertTrue(fixture.requests.isEmpty())
        fixture.source.shareFolder(folder(), 42L, draft)
        val contents = json(fixture.requests.single()).obj("dyn_req").obj("content").list("contents")
        assertEquals(listOf(1L, 2L, 1L, 9L, 1L), contents.map { it.number("type") })
        assertEquals(listOf(" 前 ", "@用户", " ", "[笑]", " 后 "), contents.map { it.str("raw_text") })
        assertEquals(listOf("", "85", "", "", ""), contents.map { it.str("biz_id") })
    }

    @Test fun repostQuotesOnlyTheVisiblePostAndCommentsWithOnlyTheDraft() = runBlocking {
        val post = BrowseParsers.dynamic(Json.parseToJsonElement("""{
            "id_str":"9007199254740993","orig":{"id_str":"7"},
            "modules":{"module_author":{"name":"转发者","mid":85},"module_dynamic":{"desc":{"rich_text_nodes":[
                {"orig_text":"原文","type":"RICH_TEXT_NODE_TYPE_TEXT"},
                {"orig_text":"@作者","type":"RICH_TEXT_NODE_TYPE_AT","rid":"9007199254740995"},
                {"orig_text":"[笑]","type":"RICH_TEXT_NODE_TYPE_EMOJI"}
            ]}}}
        }""").jsonObject)
        val fixture = Fixture(routeCommentAsGuest = true) { request ->
            when (request.url.encodedPath) {
                BiliEndpoints.createDynamic -> """{"code":0,"data":{"dyn_id":"789"}}"""
                BiliEndpoints.replyAdd -> """{"code":0,"data":{"rpid":123}}"""
                else -> error("Unexpected endpoint")
            }
        }
        assertNull(post.dynamicComment())
        val subject = post.dynamicComment(mapOf("oid" to "9007199254740997", "type" to "17"))
        fixture.source.repostDynamic(42, post, ReplyDraft().insert(" 我的话 "), subject,
            { assertEquals("789", it.getOrThrow()) }, { throw it })
        val publish = fixture.requests.single { it.url.encodedPath == BiliEndpoints.createDynamic }
        val body = json(publish)
        assertEquals(post.id, body.textAt("web_repost_src", "dyn_id_str"))
        assertEquals(4L, body.obj("dyn_req").number("scene"))
        val parts = body.obj("dyn_req").obj("content").list("contents")
        assertEquals(listOf(" 我的话 ", "//", "@转发者", ":", "原文", "@作者", "[笑]"), parts.map { it.str("raw_text") })
        assertEquals(listOf(1L, 1L, 2L, 1L, 1L, 2L, 9L), parts.map { it.number("type") })
        assertEquals(listOf("", "", "85", "", "", "9007199254740995", ""), parts.map { it.str("biz_id") })
        val reply = fixture.requests.single { it.url.encodedPath == BiliEndpoints.replyAdd }
        assertEquals(publish.header("Cookie"), reply.header("Cookie"))
        assertEquals(mapOf("oid" to "9007199254740997", "type" to "17", "message" to " 我的话 ", "csrf" to "main-csrf"),
            form(reply))
        fixture.source.repostDynamic(42, post, ReplyDraft(), subject, { it.getOrThrow() }, { throw it })
        assertEquals(3, fixture.requests.size)
        assertEquals("", json(fixture.requests.last()).obj("dyn_req").obj("content").list("contents").first().str("raw_text"))
        for (invalid in listOf(post.copy(id = "7"), post.copy(id = ""))) {
            fixture.source.repostDynamic(42, invalid, ReplyDraft().insert("拒绝"), subject,
                { assertTrue(it.isFailure) }, { throw it })
        }
        assertEquals(3, fixture.requests.size)
    }

    @Test fun quickVideoShareUsesNumericRepostSourceAndSkipsCommentForEmptyOrUncheckedDraft() = runBlocking {
        val fixture = Fixture("""{"code":0,"data":{"dyn_id":789}}""", """{"code":0,"data":null}""")
        val rid = 9_007_199_254_740_993L
        val published = mutableListOf<String?>()
        fixture.source.shareVideo(42L, rid, 8, ReplyDraft(), commentAid = 100L,
            onPublished = { published += it.getOrThrow() }, onCommentFailure = { throw it })
        fixture.source.shareVideo(42L, 321L, -1, ReplyDraft().insert("正文"), commentAid = null,
            onPublished = { published += it.getOrThrow() }, onCommentFailure = { throw it })

        assertEquals(listOf("789", null), published)
        assertEquals(listOf(BiliEndpoints.createDynamic, BiliEndpoints.createDynamic), fixture.requests.map { it.url.encodedPath })
        val sent = fixture.requests.first()
        assertEquals("main-csrf", sent.url.queryParameter("csrf"))
        assertEquals("42", sent.header("x-bili-mid"))
        val body = json(sent)
        assertFalse("dyn_id_str" in body)
        val dyn = body.obj("dyn_req")
        assertEquals(5L, dyn.number("scene"))
        assertTrue(dyn.str("upload_id").startsWith("0_"))
        assertEquals(kotlinx.serialization.json.JsonNull, dyn["attach_card"])
        assertEquals(Json.parseToJsonElement("""{"revs_id":{"dyn_type":8,"rid":$rid}}"""), body["web_repost_src"])
        assertEquals(Json.parseToJsonElement("""{"contents":[{"raw_text":"","type":1,"biz_id":""}]}"""), dyn["content"])
        assertEquals(Json.parseToJsonElement("""{"revs_id":{"dyn_type":-1,"rid":321}}"""),
            json(fixture.requests.last())["web_repost_src"])
    }

    @Test fun audioSharePreservesSpacesAndPublishesOnlyTheAudioResource() = runBlocking {
        val fixture = Fixture("""{"code":0,"data":{"dyn_id":"789"}}""")
        fixture.source.shareVideo(42L, 300L, 256, ReplyDraft().insert(" 前 后 "), commentAid = null,
            onPublished = { assertEquals("789", it.getOrThrow()) }, onCommentFailure = { throw it })
        val request = fixture.requests.single()
        assertEquals(BiliEndpoints.createDynamic, request.url.encodedPath)
        val body = json(request)
        assertEquals(Json.parseToJsonElement("""{"revs_id":{"dyn_type":256,"rid":300}}"""), body["web_repost_src"])
        val dyn = body.obj("dyn_req")
        assertTrue(dyn.str("upload_id").startsWith("0_"))
        assertEquals(" 前 后 ", dyn.obj("content").list("contents").single().str("raw_text"))
    }

    @Test fun videoShareUsesRichContentAndCommentsOnTheAidWithTypeOneForUgcAndPgc() = runBlocking {
        for ((rid, type) in listOf(100L to 8, 321L to 4097)) {
            val fixture = Fixture(routeCommentAsGuest = true, responseFor = { request ->
                if (request.url.encodedPath == BiliEndpoints.createDynamic) """{"code":0,"data":{"dyn_id":"789"}}"""
                else """{"code":0,"data":{"reply":{"rpid":"9007199254740993"}}}"""
            })
            val draft = ReplyDraft().insert(" 前 ").insertMentions(listOf(ReplyMention("用户", 85L)), typedAt = false)
                .insert(REPLY_IMAGE_PLACEHOLDER, "[笑]", image = "https://example.org/1")
            fixture.source.shareVideo(42L, rid, type, draft, commentAid = 100L,
                onPublished = { assertEquals("789", it.getOrThrow()) }, onCommentFailure = { throw it })

            val share = fixture.requests.single { it.url.encodedPath == BiliEndpoints.createDynamic }
            val body = json(share)
            assertEquals(Json.parseToJsonElement("""{"revs_id":{"dyn_type":$type,"rid":$rid}}"""), body["web_repost_src"])
            val contents = body.obj("dyn_req").obj("content").list("contents")
            assertEquals(listOf(" 前 ", "@用户", " ", "[笑]"), contents.map { it.str("raw_text") })
            assertEquals(listOf(1L, 2L, 1L, 9L), contents.map { it.number("type") })
            assertEquals(listOf("", "85", "", ""), contents.map { it.str("biz_id") })
            val comment = fixture.requests.single { it.url.encodedPath == BiliEndpoints.replyAdd }
            assertEquals(listOf("9007199254740993"), fixture.saved)
            assertEquals("42", comment.header("x-bili-mid"))
            assertEquals(share.header("Cookie"), comment.header("Cookie"))
            assertEquals(mapOf("type" to "1", "oid" to "100", "message" to " 前 @用户 [笑]",
                "at_name_to_mid" to """{"用户":85}""", "csrf" to "main-csrf"), form(comment))
        }
    }

    @Test fun videoShareReportsPublishResultBeforeSlowCommentFailureEvenIfPublishFails() = runBlocking {
        for (publishSucceeds in listOf(true, false)) {
            val commentStarted = CountDownLatch(1)
            val published = CountDownLatch(1)
            val fixture = Fixture(responseFor = { request ->
                if (request.url.encodedPath == BiliEndpoints.replyAdd) {
                    commentStarted.countDown()
                    if (published.await(5, TimeUnit.SECONDS)) """{"code":-403,"message":"评论被拒绝"}"""
                    else """{"code":-1,"message":"未及时收到发布结果"}"""
                } else if (!commentStarted.await(5, TimeUnit.SECONDS)) {
                    """{"code":-1,"message":"评论未独立开始"}"""
                } else if (publishSucceeds) """{"code":0,"data":{"dyn_id":"789"}}"""
                else """{"code":-400,"message":"发布被拒绝"}"""
            })
            val notices = mutableListOf<String?>()
            fixture.source.shareVideo(42L, 321L, 4097, ReplyDraft().insert("正文"), commentAid = 100L,
                onPublished = { notices += it.getOrNull() ?: it.exceptionOrNull()?.message; published.countDown() },
                onCommentFailure = { notices += it.message })
            assertEquals(listOf(if (publishSucceeds) "789" else "发布被拒绝", "评论被拒绝"), notices)
            assertTrue(fixture.saved.isEmpty())
        }
    }

    @Test fun videoShareRejectsAMismatchedOrMissingMainSessionBeforeEitherRequest() = runBlocking {
        for ((fixture, mid) in listOf(Fixture() to 99L, Fixture(csrf = null) to 42L)) {
            fixture.source.shareVideo(mid, 321L, 4097, ReplyDraft().insert("正文"), commentAid = 100L,
                onPublished = { assertEquals("账号未登录", it.exceptionOrNull()?.message) },
                onCommentFailure = { throw it })
            assertTrue(fixture.requests.isEmpty())
        }
    }

    @Test fun draftWritesCheckTheBoundPublisherBeforeSigningOrSending() = runBlocking {
        val fixture = Fixture(routeCommentAsGuest = true)
        val fields = mapOf("title" to "标题", "text" to "正文", "options" to "甲\n乙")
        for (name in listOf("publishDynamic", "createVote")) {
            for (args in listOf(emptyMap(), mapOf("id" to "123", "voteId" to "77"))) {
                val action = BrowseAction(name, "dynamicEditor", args, values = fields, currentMid = 84L)
                assertEquals("账号未登录", runCatching { fixture.source.perform(action) }.exceptionOrNull()?.message)
            }
        }
        assertTrue(fixture.requests.isEmpty())
    }

    @Test fun publishDynamicValidatesTextAndLoginBeforeNetwork() = runBlocking {
        val fixture = Fixture()
        assertTrue(runCatching { fixture.source.perform(BrowseAction("publishDynamic", "dynamicEditor", emptyMap(),
            values = mapOf("text" to "  "), currentMid = 42L)) }.exceptionOrNull() is IllegalArgumentException)
        assertTrue(runCatching { fixture.source.perform(BrowseAction("publishDynamic", "dynamicEditor", emptyMap(),
            values = mapOf("text" to "正文"), currentMid = null)) }.exceptionOrNull() is IllegalArgumentException)
        assertTrue(fixture.requests.isEmpty())
    }

    private companion object {
        const val WBI_KEYS = """{"code":0,"data":{"wbi_img":{"img_url":"https://i0.hdslb.com/bfs/wbi/7cd084941338484aae1ad9425b84077c.png","sub_url":"https://i0.hdslb.com/bfs/wbi/4932caff0ff746eab6f01bf08b70ac45.png"}}}"""
        const val DYNAMIC = """{"id_str":"100","modules":{"module_author":{"name":"UP","mid":42,"face":"//i0.hdslb.com/a.jpg"},"module_dynamic":{"desc":{"text":"正文"},"additional":{"vote":{"vote_id":55}}},"module_stat":{"like":{"status":false}}}}"""
    }
}
