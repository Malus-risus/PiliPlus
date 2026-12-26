package com.example.piliplus.feature.browse

import com.example.piliplus.core.network.AnonymousSession
import com.example.piliplus.core.network.BiliApiClient
import com.example.piliplus.core.network.BiliRepository
import com.example.piliplus.core.network.NetworkSession
import java.util.ArrayDeque
import java.util.Collections
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withTimeout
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
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BrowseLibrarySourceTest {
    private class Fixture(vararg bodies: String) {
        private val responses = ArrayDeque(bodies.toList())
        val requests: MutableList<Request> = Collections.synchronizedList(mutableListOf())
        val session = object : NetworkSession by AnonymousSession {
            override val csrf: String = "test-csrf"
            override fun bind(url: String): NetworkSession = this
            override fun csrfFor(url: String): String = csrf
            override fun cookieHeader(url: String): String = "DedeUserID=42; SESSDATA=test-cookie"
        }
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            requests += request
            val body = if (request.url.encodedPath == "/x/web-interface/nav") WBI_KEYS else synchronized(responses) {
                responses.removeFirst()
            }
            Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(200).message("OK")
                .body(body.toByteArray(Charsets.UTF_8).toResponseBody("application/json".toMediaType())).build()
        }.build()
        val source = BrowseLibrarySource(BiliRepository(BiliApiClient(
            session = session, client = client, clock = { 1702204169L },
        )))

        fun libraryRequests(): List<Request> = requests.filter { it.url.encodedPath != "/x/web-interface/nav" }
    }

    private fun request(
        route: String,
        args: Map<String, String> = emptyMap(),
        filters: Map<String, String> = emptyMap(),
        page: Int = 1,
        cursor: Map<String, String> = emptyMap(),
        mid: Long? = 42L,
    ) = BrowseRequest(route, args, filters, page, cursor, mid)

    private fun json(text: String) = Json.parseToJsonElement(text) as JsonObject

    private fun formBody(request: Request): Map<String, String> {
        val body = request.body as FormBody
        return (0 until body.size).associate { body.name(it) to body.value(it) }
    }

    private fun assertUnsupported(block: () -> Unit) {
        assertTrue(runCatching(block).exceptionOrNull() is UnsupportedOperationException)
    }

    @Test fun routesAndCapabilitiesListOnlyImplementedLibraryOperations() {
        val fixture = Fixture()
        assertEquals(setOf("favorite", "favoriteFolder", "subscription", "subscriptionDetail", "later", "history"),
            fixture.source.routes)
        assertEquals(setOf("createFolder", "deleteFolder", "removeFavorite", "removeLater", "clearLater",
            "removeHistory", "clearHistory"), fixture.source.capabilities)
    }

    @Test fun favoriteFoldersUseTheBaselineListEndpointAndNextPage() = runBlocking {
        val fixture = Fixture(
            """{"code":0,"data":{"count":2,"has_more":true,"list":[{"id":11,"title":"收藏夹","media_count":2,"cover":"//i0.hdslb.com/folder.jpg","upper":{"mid":42,"name":"UP"}},{"id":12,"title":"第二个","media_count":0}]}}""",
            """{"code":0,"data":{"count":2,"has_more":false,"list":[]}}""",
        )
        val first = fixture.source.load("favorite", request("favorite"))
        val second = fixture.source.load("favorite", request("favorite", page = 2))
        val sent = fixture.libraryRequests()
        assertEquals(listOf("/x/v3/fav/folder/created/list", "/x/v3/fav/folder/created/list"),
            sent.map { it.url.encodedPath })
        assertEquals(listOf("42", "42"), sent.map { it.url.queryParameter("up_mid") })
        assertEquals(listOf("1", "2"), sent.map { it.url.queryParameter("pn") })
        assertTrue(sent.all { it.url.queryParameter("ps") == "20" })
        assertEquals(listOf("11", "12"), first.items.map { it.id })
        assertEquals("favoriteFolder", first.items.first().destination)
        assertEquals("11", first.items.first().arguments["id"])
        assertEquals("收藏夹", first.items.first().title)
        assertEquals("https://i0.hdslb.com/folder.jpg", first.items.first().cover)
        assertEquals(2, first.totalResults)
        assertTrue(first.hasMore)
        assertFalse(second.hasMore)
        assertFalse(second.advancePage)
    }

    @Test fun libraryBatchRequestsKeepSourceOrderAndAccountFields() = runBlocking {
        val fixture = Fixture(*Array(4) { """{"code":0}""" })
        val first = BrowseItem("1", "A", raw = json("""{"id":1,"type":2,"aid":11,"kid":21,"history":{"business":"archive"}}"""))
        val second = BrowseItem("2", "B", raw = json("""{"id":2,"type":24,"aid":12,"kid":22,"history":{"business":"pgc"}}"""))
        val items = listOf(first, second)
        fixture.source.editSelection("favoriteFolder", items, 42, 77, 99, copy = true)
        fixture.source.editSelection("later", items, 42, null, 99)
        fixture.source.editSelection("history", items, 42, null)
        fixture.source.editSelection("favoriteFolder", items, 42, 77)
        val requests = fixture.libraryRequests()
        assertEquals("/x/v3/fav/resource/copy", requests[0].url.encodedPath)
        assertEquals("2:24,1:2", formBody(requests[0])["resources"])
        assertEquals("77", formBody(requests[0])["src_media_id"])
        assertEquals("42", formBody(requests[0])["mid"])
        assertEquals("/x/v2/history/toview/move", requests[1].url.encodedPath)
        assertFalse("mid" in formBody(requests[1]))
        assertEquals("11,12", formBody(requests[1])["resources"])
        assertEquals("archive_21,pgc_22", formBody(requests[2])["kid"])
        assertEquals("1:2,2:24", formBody(requests[3])["resources"])
        assertEquals("77", formBody(requests[3])["del_media_ids"])
    }

    @Test fun allFavoritesSearchPreservesFirstFolderAndType() = runBlocking {
        val fixture = Fixture("""{"code":0,"data":{"has_more":false,"medias":[]}}""")
        fixture.source.load("favoriteFolder", request("favoriteFolder",
            args = mapOf("mediaId" to "77", "searchType" to "1"), filters = mapOf("keyword" to "歌")))
        val url = fixture.libraryRequests().single().url
        assertEquals("1", url.queryParameter("type"))
        assertEquals("77", url.queryParameter("media_id"))
        assertEquals("歌", url.queryParameter("keyword"))
    }

    @Test fun favoriteFolderUsesInfoMidForOwnershipRegardlessOfUploader() = runBlocking {
        val fixture = Fixture("""{"code":0,"data":{"info":{"id":11,"mid":99,"upper":{"mid":42}},"medias":[]}}""")
        val page = fixture.source.load("favoriteFolder", request("favoriteFolder", args = mapOf("id" to "11")))
        assertEquals(99L, page.header?.metadata?.ownerMid)
    }

    @Test fun favoriteFolderAppliesSearchOrderAndServerPagination() = runBlocking {
        val fixture = Fixture(
            """{"code":0,"data":{"info":{"id":11,"title":"收藏夹","media_count":100,"intro":"说明","upper":{"mid":42,"name":"UP"}},"has_more":true,"medias":[{"id":101,"type":2,"title":"视频","cover":"//i0.hdslb.com/v.jpg","duration":30,"bvid":"BV1","upper":{"mid":7,"name":"作者"},"cnt_info":{"play":5,"danmaku":2},"fav_time":1700,"ugc":{"first_cid":88}},{"id":102,"type":24,"title":"番剧","ogv":{"season_id":99,"type_name":"番剧"}}]}}""",
        )
        val page = fixture.source.load("favoriteFolder", request(
            "favoriteFolder", args = mapOf("id" to "11"), filters = mapOf("keyword" to "猫", "order" to "view"), page = 2,
        ))
        val sent = fixture.libraryRequests().single()
        assertEquals("/x/v3/fav/resource/list", sent.url.encodedPath)
        assertEquals("11", sent.url.queryParameter("media_id"))
        assertEquals("2", sent.url.queryParameter("pn"))
        assertEquals("20", sent.url.queryParameter("ps"))
        assertEquals("猫", sent.url.queryParameter("keyword"))
        assertEquals("view", sent.url.queryParameter("order"))
        assertEquals("0", sent.url.queryParameter("tid"))
        assertEquals("web", sent.url.queryParameter("platform"))
        assertEquals("0", sent.url.queryParameter("type"))
        assertEquals("video", page.items.first().destination)
        assertEquals("BV1", page.items.first().arguments["bvid"])
        assertEquals("101", page.items.first().arguments["aid"])
        assertEquals("88", page.items.first().arguments["cid"])
        assertEquals(5L, page.items.first().metadata.views)
        assertEquals(2L, page.items.first().metadata.danmaku)
        assertEquals("video", page.items[1].destination)
        assertEquals("99", page.items[1].arguments["seasonId"])
        assertEquals("102", page.items[1].arguments["epId"])
        assertEquals("收藏夹", page.header!!.title)
        assertEquals("说明", page.header.content)
        assertTrue(page.hasMore)
        assertEquals(100, page.totalResults)
    }

    @Test fun subscriptionListAndDetailUseBaselineTypesAndLastServerPageOrder() = runBlocking {
        val fixture = Fixture(
            """{"code":0,"data":{"count":2,"has_more":false,"list":[{"id":11,"type":11,"title":"收藏夹","media_count":5,"upper":{"name":"UP"}},{"id":21,"type":21,"title":"合集","media_count":45,"upper":{"name":"UP2"}}]}}""",
            """{"code":0,"data":{"info":{"id":21,"title":"合集","media_count":45,"upper":{"name":"UP2"}},"medias":[{"id":201,"title":"旧视频","bvid":"BV2","duration":10,"pubtime":170,"cnt_info":{"play":3,"danmaku":1}},{"id":202,"title":"新视频","bvid":"BV3","duration":20,"pubtime":171}]}}""",
            """{"code":0,"data":{"info":{"id":21,"title":"合集","media_count":45,"upper":{"name":"UP2"}},"medias":[]}}""",
        )
        val list = fixture.source.load("subscription", request("subscription"))
        assertEquals("/x/v3/fav/folder/collected/list", fixture.libraryRequests().single().url.encodedPath)
        assertEquals("favoriteFolder", list.items.first().destination)
        assertEquals("11", list.items.first().arguments["mediaId"])
        assertEquals("subscriptionDetail", list.items[1].destination)
        assertEquals("21", list.items[1].arguments["seasonId"])
        assertEquals("45", list.items[1].arguments["count"])
        assertFalse(list.hasMore)

        val first = fixture.source.load("subscriptionDetail", request(
            "subscriptionDetail", args = mapOf("id" to "21", "count" to "45"), page = 1,
        ))
        val detail = fixture.libraryRequests()[1]
        assertEquals("/x/space/fav/season/list", detail.url.encodedPath)
        assertEquals("21", detail.url.queryParameter("season_id"))
        assertEquals("3", detail.url.queryParameter("pn"))
        assertEquals("20", detail.url.queryParameter("ps"))
        assertEquals(listOf("BV3", "BV2"), first.items.map { it.arguments["bvid"] })
        assertEquals(3L, first.items[1].metadata.views)
        assertEquals("合集", first.header!!.title)
        assertTrue(first.hasMore)

        val last = fixture.source.load("subscriptionDetail", request(
            "subscriptionDetail", args = mapOf("id" to "21", "count" to "45"), page = 3,
        ))
        assertEquals("1", fixture.libraryRequests()[2].url.queryParameter("pn"))
        assertFalse(last.hasMore)
    }

    @Test fun laterSendsViewedKeywordAscAndWbiPagination() = runBlocking {
        val fixture = Fixture(
            """{"code":0,"data":{"count":2,"list":[{"aid":1,"bvid":"BV1","cid":2,"title":"稍后","pic":"//i0.hdslb.com/later.jpg","duration":30,"progress":5,"owner":{"name":"UP"},"stat":{"view":10},"pubdate":170,"is_pgc":false}]}}""",
            """{"code":0,"data":{"count":2,"list":[]}}""",
        )
        val first = fixture.source.load("later", request(
            "later", filters = mapOf("viewed" to "1", "keyword" to "猫", "asc" to "true"),
        ))
        val sent = fixture.libraryRequests().single()
        assertEquals("/x/v2/history/toview/web", sent.url.encodedPath)
        assertEquals("1", sent.url.queryParameter("pn"))
        assertEquals("20", sent.url.queryParameter("ps"))
        assertEquals("1", sent.url.queryParameter("viewed"))
        assertEquals("猫", sent.url.queryParameter("key"))
        assertEquals("true", sent.url.queryParameter("asc"))
        assertEquals("true", sent.url.queryParameter("need_split"))
        assertEquals("333.881", sent.url.queryParameter("web_location"))
        assertNotNull(sent.url.queryParameter("w_rid"))
        assertEquals("1702204169", sent.url.queryParameter("wts"))
        assertEquals("video", first.items.single().destination)
        assertEquals("true", first.items.single().arguments["viewLater"])
        assertEquals(5.0, first.items.single().metadata.progressSeconds!!, 0.0)
        assertTrue(first.hasMore)

        val second = fixture.source.load("later", request("later", page = 2))
        assertEquals("2", fixture.libraryRequests()[1].url.queryParameter("pn"))
        assertFalse(second.hasMore)
        assertFalse(second.advancePage)
    }

    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    @Test fun historySearchPinsWatchAndMainAccountsAndDeletesByKid() = runBlocking {
        val fixture = Fixture(
            """{"code":0,"data":{"list":[{"title":"视频","kid":777,"history":{"oid":888,"business":"archive","bvid":"BV2"}}]}}""",
            """{"code":0,"data":{}}""",
            """{"code":0,"data":{}}""",
        )
        var switched = false
        val accounts = object : NetworkSession by fixture.session {
            override fun bind(url: String): NetworkSession {
                val token = when {
                    switched -> "changed"
                    url.endsWith("/history/search") -> "watch"
                    else -> "main"
                }
                return object : NetworkSession by fixture.session {
                    override fun bind(url: String): NetworkSession = this
                    override fun csrfFor(url: String) = token
                }
            }
        }
        Dispatchers.setMain(Dispatchers.Unconfined)
        try {
            withTimeout(5000) {
                val vm = LibrarySearchViewModel.create(BiliApiClient(session = accounts, client = fixture.client),
                    "historySearch", emptyMap(), 42L)
                vm.filters(mapOf("keyword" to "视频"))
                val item = vm.state.first { it.items.isNotEmpty() }.items.single()
                switched = true
                vm.historyAction(item, delete = false)
                vm.selection.first { !it.working && it.notice != null }
                assertEquals(listOf(item), vm.state.value.items)
                vm.clearEditNotice()
                vm.historyAction(item, delete = true)
                vm.selection.first { !it.working && it.notice != null }
                assertTrue(vm.state.value.items.isEmpty())
                val requests = fixture.libraryRequests()
                assertEquals("main", formBody(requests[1])["csrf"])
                assertEquals("BV2", formBody(requests[1])["bvid"])
                assertEquals("watch", formBody(requests[2])["csrf"])
                assertEquals("archive_777", formBody(requests[2])["kid"])
            }
        } finally {
            Dispatchers.resetMain()
        }
    }

    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    @Test fun removingAllLoadedHistoryReloadsTheSameQueryAtPageOne() = runBlocking {
        val fixture = Fixture(
            """{"code":0,"data":{"list":[{"title":"旧","kid":1,"history":{"oid":11,"business":"archive"}}]}}""",
            """{"code":0,"data":{}}""",
            """{"code":0,"data":{"list":[{"title":"新","kid":2,"history":{"oid":22,"business":"archive"}}]}}""",
        )
        Dispatchers.setMain(Dispatchers.Unconfined)
        try {
            withTimeout(5000) {
                val vm = LibrarySearchViewModel.create(BiliApiClient(session = fixture.session, client = fixture.client),
                    "historySearch", emptyMap(), 42L)
                vm.filters(mapOf("keyword" to "视频"))
                vm.select(vm.state.first { it.items.isNotEmpty() }.items.toSet())
                vm.prepare(LibraryEdit.DELETE)
                vm.confirm(null)
                vm.selection.first { !it.working && it.checked.isEmpty() }
                vm.state.first { it.items.singleOrNull()?.title == "新" }
                val reload = fixture.libraryRequests().last().url
                assertEquals("视频", reload.queryParameter("keyword"))
                assertEquals("1", reload.queryParameter("pn"))
            }
        } finally {
            Dispatchers.resetMain()
        }
    }

    @Test fun searchPlaybackKeepsTheFolderOrWatchLaterCursor() {
        val args = mapOf("mediaId" to "7", "mid" to "9", "title" to "示例", "count" to "20")
        val video = BrowseItem("1", "视频", destination = "video", arguments = mapOf("viewLater" to "true"),
            raw = json("""{"id":1,"aid":2}"""))
        val favorite = video.withLibraryPlayback("favSearch", args, 0, false).arguments
        assertEquals("fav", favorite["sourceType"])
        assertEquals("7", favorite["mediaId"])
        assertEquals("1", favorite["oid"])
        assertEquals("true", favorite["isContinuePlaying"])
        assertEquals(video, video.withLibraryPlayback("laterSearch", args, 0, false))
        val later = video.withLibraryPlayback("laterSearch", args, 1, true).arguments
        assertEquals("watchLater", later["sourceType"])
        assertEquals("9", later["mediaId"])
        assertEquals("2", later["oid"])
        assertFalse("viewLater" in later)
        assertEquals("false", video.withLibraryPlayback("laterSearch", args, 0, true).arguments["isContinuePlaying"])
    }

    @Test fun playAllSkipsUnavailableEntriesAndRespectsDisabledFolderPlayback() {
        val video = BrowseItem("1", "视频", destination = "video", arguments = mapOf("cid" to "42"),
            raw = json("""{"id":1,"aid":2}"""))
        val entries = listOf(video.copy(destination = "member"), video.copy(arguments = emptyMap()),
            video.copy(arguments = video.arguments + ("epId" to "8")), video)
        assertEquals(video, BrowseState(items = entries).firstPlayableLibraryItem())
        val folder = mapOf("mediaId" to "7", "isOwner" to "true")
        assertEquals(video, video.withLibraryPlayback("favoriteFolder", folder, 1, false))
        val first = video.withLibraryPlayback("favoriteFolder", folder, 0, true)
        assertEquals("false", first.arguments["isContinuePlaying"])
        assertEquals("true", first.arguments["isOwner"])
        assertEquals("true", video.withLibraryPlayback("later", mapOf("mid" to "9", "asc" to "true"),
            2, true).arguments["desc"])
    }

    @Test fun historyMenuRestrictsWatchLaterToEligibleVideos() {
        val item = BrowseItem("1", "视频", arguments = mapOf("business" to "archive"))
        assertTrue(item.canQueueHistory())
        for (business in listOf("pgc", "live", "article", "article-list")) {
            assertFalse(item.copy(arguments = mapOf("business" to business)).canQueueHistory())
        }
        assertFalse(item.copy(raw = json("""{"badge":"番剧"}""")).canQueueHistory())
        assertFalse(item.copy(raw = json("""{"tag_name":"原创动画"}""")).canQueueHistory())
    }

    @Test fun historyUsesCursorFromLastItemAndSearchUsesBusinessAll() = runBlocking {
        val fixture = Fixture(
            """{"code":0,"data":{"cursor":{"is_end":false},"list":[{"title":"视频A","cover":"//i0.hdslb.com/h.jpg","duration":60,"progress":30,"author_name":"UP","author_mid":7,"view_at":1700000000,"kid":555,"is_fav":1,"history":{"oid":123,"bvid":"BV1","cid":456,"business":"archive","page":1}}]}}""",
            """{"code":0,"data":{"list":[{"title":"视频B","view_at":1699999999,"kid":556,"history":{"oid":124,"business":"archive"}}]}}""",
            """{"code":0,"data":{"list":[]}}""",
            """{"code":0,"data":{"list":[{"title":"搜索结果","view_at":1,"kid":777,"history":{"oid":888,"business":"archive","bvid":"BV2"}}]}}""",
        )
        val first = fixture.source.load("history", request("history", filters = mapOf("type" to "archive")))
        val sent = fixture.libraryRequests().first()
        assertEquals("/x/web-interface/history/cursor", sent.url.encodedPath)
        assertEquals("archive", sent.url.queryParameter("type"))
        assertEquals("20", sent.url.queryParameter("ps"))
        assertEquals("0", sent.url.queryParameter("max"))
        assertEquals("0", sent.url.queryParameter("view_at"))
        assertEquals("archive_123", first.items.single().id)
        assertEquals("video", first.items.single().destination)
        assertEquals("123", first.items.single().arguments["oid"])
        assertEquals("555", first.items.single().arguments["kid"])
        assertEquals("已收藏", first.items.single().metadata.badge)
        assertEquals(mapOf("max" to "123", "view_at" to "1700000000"), first.cursor)
        assertTrue(first.hasMore)

        val second = fixture.source.load("history", request("history", cursor = first.cursor))
        assertEquals("123", fixture.libraryRequests()[1].url.queryParameter("max"))
        assertEquals("1700000000", fixture.libraryRequests()[1].url.queryParameter("view_at"))
        assertEquals("124", second.cursor["max"])
        assertEquals("1699999999", second.cursor["view_at"])
        assertTrue(second.hasMore)

        val end = fixture.source.load("history", request("history", page = 3, cursor = second.cursor))
        assertFalse(end.hasMore)
        assertTrue(end.cursor.isEmpty())

        val search = fixture.source.load("history", request("history", filters = mapOf("keyword" to "猫"), page = 2))
        val searchRequest = fixture.libraryRequests()[3]
        assertEquals("/x/web-interface/history/search", searchRequest.url.encodedPath)
        assertEquals("猫", searchRequest.url.queryParameter("keyword"))
        assertEquals("2", searchRequest.url.queryParameter("pn"))
        assertEquals("all", searchRequest.url.queryParameter("business"))
        assertEquals("archive_888", search.items.single().id)
        assertTrue(search.hasMore)
    }

    @Test fun createFolderValidatesTitleAndSendsBaselineForm() = runBlocking {
        val invalid = Fixture()
        assertTrue(runCatching {
            invalid.source.perform(BrowseAction("createFolder", "favorite", emptyMap(), values = mapOf("title" to " ")))
        }.exceptionOrNull() is IllegalArgumentException)
        assertTrue(invalid.requests.isEmpty())

        val fixture = Fixture("""{"code":0,"data":{}}""")
        val result = fixture.source.perform(BrowseAction("createFolder", "favorite", emptyMap(),
            values = mapOf("title" to "新收藏夹", "intro" to "说明")))
        val sent = fixture.libraryRequests().single()
        assertEquals("/x/v3/fav/folder/add", sent.url.encodedPath)
        assertEquals("POST", sent.method)
        val body = formBody(sent)
        assertEquals("新收藏夹", body["title"])
        assertEquals("说明", body["intro"])
        assertEquals("0", body["privacy"])
        assertEquals("test-csrf", body["csrf"])
        assertEquals("创建成功", result.message)
        assertTrue(result.refresh)
    }

    @Test fun folderAndFavoriteRemovalUseExactResourceAndFolderIds() = runBlocking {
        val fixture = Fixture("""{"code":0,"data":{}}""", """{"code":0,"data":{}}""")
        val folder = BrowseItem("321", "收藏夹", raw = json("""{"id":321,"title":"收藏夹"}"""),
            arguments = mapOf("id" to "321"))
        val deleted = fixture.source.perform(BrowseAction("deleteFolder", "favorite", emptyMap(), item = folder))
        val delete = fixture.libraryRequests().first()
        assertEquals("/x/v3/fav/folder/del", delete.url.encodedPath)
        val deleteBody = formBody(delete)
        assertEquals("321", deleteBody["media_ids"])
        assertEquals("web", deleteBody["platform"])
        assertEquals("删除成功", deleted.message)

        val favorite = BrowseItem("BV1", "视频", raw = json("""{"id":9001,"type":2,"title":"视频"}"""),
            arguments = mapOf("aid" to "9001", "bvid" to "BV1"))
        val removed = fixture.source.perform(BrowseAction("removeFavorite", "favoriteFolder",
            arguments = mapOf("id" to "321"), item = favorite))
        val remove = fixture.libraryRequests()[1]
        assertEquals("/x/v3/fav/resource/batch-deal", remove.url.encodedPath)
        val removeBody = formBody(remove)
        assertEquals("9001:2", removeBody["resources"])
        assertEquals("", removeBody["add_media_ids"])
        assertEquals("321", removeBody["del_media_ids"])
        assertEquals("取消收藏", removed.message)
    }

    @Test fun laterRemovalAndClearValidateCleanTypeBeforeNetwork() = runBlocking {
        val invalid = Fixture()
        assertTrue(runCatching {
            invalid.source.perform(BrowseAction("clearLater", "later", emptyMap(), values = mapOf("clean_type" to "3")))
        }.exceptionOrNull() is IllegalArgumentException)
        assertTrue(invalid.requests.isEmpty())

        val fixture = Fixture("""{"code":0,"data":{}}""", """{"code":0,"data":{}}""")
        val later = BrowseItem("BV7", "稍后", raw = json("""{"aid":777,"bvid":"BV7"}"""))
        val removed = fixture.source.perform(BrowseAction("removeLater", "later", emptyMap(), item = later))
        val delete = fixture.libraryRequests().first()
        assertEquals("/x/v2/history/toview/v2/dels", delete.url.encodedPath)
        assertEquals("777", formBody(delete)["resources"])
        assertEquals("yeah！成功移除", removed.message)

        val cleared = fixture.source.perform(BrowseAction("clearLater", "later", emptyMap(),
            values = mapOf("clean_type" to "2")))
        val clear = fixture.libraryRequests()[1]
        assertEquals("/x/v2/history/toview/clear", clear.url.encodedPath)
        assertEquals("2", formBody(clear)["clean_type"])
        assertEquals("已清空", cleared.message)
    }

    @Test fun historyRemovalNeverSubstitutesPlaybackOrCursorIdsForMissingKid() = runBlocking {
        val fixture = Fixture()
        for (raw in listOf(
            """{"history":{"oid":123,"business":"archive"}}""",
            """{"kid":0,"history":{"oid":123,"business":"archive"}}""",
            """{"kid":555,"history":{"oid":123,"business":"archive,live"}}""",
        )) {
            val item = BrowseItem("archive_123", "视频", raw = json(raw), arguments = mapOf("oid" to "123"))
            val failure = runCatching {
                fixture.source.perform(BrowseAction("removeHistory", "history", emptyMap(), item = item))
            }.exceptionOrNull()
            assertTrue(failure is IllegalArgumentException)
        }
        assertTrue(fixture.requests.isEmpty())
    }

    @Test fun historyRemovalUsesBusinessAndKidInsteadOfCursorOid() = runBlocking {
        val fixture = Fixture("""{"code":0,"data":{}}""", """{"code":0,"data":{}}""")
        val item = BrowseItem("archive_123", "视频", raw = json("""{"kid":555,"history":{"oid":123,"business":"archive"}}"""),
            arguments = mapOf("business" to "archive", "oid" to "123"))
        val removed = fixture.source.perform(BrowseAction("removeHistory", "history", emptyMap(), item = item))
        val delete = fixture.libraryRequests().first()
        assertEquals("/x/v2/history/delete", delete.url.encodedPath)
        val deleteBody = formBody(delete)
        assertEquals("archive_555", deleteBody["kid"])
        assertEquals("jsonp", deleteBody["jsonp"])
        assertEquals("已删除", removed.message)

        val cleared = fixture.source.perform(BrowseAction("clearHistory", "history", emptyMap()))
        val clear = fixture.libraryRequests()[1]
        assertEquals("/x/v2/history/clear", clear.url.encodedPath)
        assertEquals("jsonp", formBody(clear)["jsonp"])
        assertEquals("清空观看历史", cleared.message)
    }

    @Test fun unsupportedRoutesAndUnsupportedActionsFailBeforeNetwork() = runBlocking {
        val fixture = Fixture()
        assertUnsupported { runBlocking { fixture.source.load("search", request("search")) } }
        assertUnsupported { runBlocking { fixture.source.perform(BrowseAction("delete", "favorite", emptyMap())) } }
        assertTrue(runCatching { runBlocking { fixture.source.load("favorite", request("favorite", page = 0)) } }
            .exceptionOrNull() is IllegalArgumentException)
        assertTrue(fixture.requests.isEmpty())
        assertNull(fixture.libraryRequests().firstOrNull())
    }

    private companion object {
        const val WBI_KEYS = """{"code":0,"data":{"wbi_img":{"img_url":"https://i0.hdslb.com/bfs/wbi/7cd084941338484aae1ad9425b84077c.png","sub_url":"https://i0.hdslb.com/bfs/wbi/4932caff0ff746eab6f01bf08b70ac45.png"}}}"""
    }
}
