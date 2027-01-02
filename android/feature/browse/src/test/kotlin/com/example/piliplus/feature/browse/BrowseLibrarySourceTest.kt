package com.example.piliplus.feature.browse

import com.example.piliplus.core.network.AnonymousSession
import com.example.piliplus.core.network.ApiException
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
        assertEquals(setOf("createFolder", "toggleFolderFavorite", "cleanFolder", "deleteFolder", "removeFavorite",
            "removeLater", "clearLater", "removeHistory", "removeViewedHistory", "clearHistory"), fixture.source.capabilities)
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

    @Test fun favoriteTabsHonorDeepLinksAndTheFollowedSeriesEntry() {
        assertEquals(listOf("视频", "追番", "追剧", "专栏", "笔记", "话题", "课堂"), FavoriteTab.entries.map { it.title })
        assertEquals(6, initialFavoriteTab(mapOf("tabIndex" to "6", "type" to "1")))
        assertEquals(2, initialFavoriteTab(mapOf("type" to "2")))
        assertEquals(0, initialFavoriteTab(mapOf("tabIndex" to "7")))
    }

    @Test fun topicColumnsUseSidePaddingAndSpacingInsteadOfDoubleCardWidth() {
        assertEquals(1, favoriteFoldersColumnCount(276f, 240f, topic = true))
        assertEquals(2, favoriteFoldersColumnCount(276.5f, 240f, topic = true))
        assertEquals(2, favoriteFoldersColumnCount(528f, 240f, topic = true))
        assertEquals(3, favoriteFoldersColumnCount(529f, 240f, topic = true))
    }

    @Test fun favoriteTabPagingAndDestinationsUseTheIndividualResponseFields() = runBlocking {
        val fixture = Fixture(
            """{"code":0,"data":{"list":[{"season_id":31,"title":"剧集"}]}}""",
            """{"code":0,"data":{"has_more":false,"items":[{"opus_id":"12345678901234567890","content":"文章"}]}}""",
            """{"code":0,"data":{"topic_list":{"topic_items":[{"id":81,"name":"游戏"}],"page_info":{"total":25}}}}""",
            """{"code":0,"data":{"page":{"next":false},"items":[{"season_id":45,"cover":"//example.org/a.jpg"}]}}""",
        )
        val content = FavoriteContent(BiliApiClient(fixture.session, fixture.client), 42L)
        val series = content.load(FavoriteSection(FavoriteTab.Cinema), 1, 0)
        assertEquals(mapOf("seasonId" to "31", "videoType" to "pgc"), series.items.single().arguments)
        assertTrue(series.hasMore)
        val article = content.load(FavoriteSection(FavoriteTab.Article), 2, 20)
        assertEquals(mapOf("type" to "opus", "id" to "12345678901234567890"), article.items.single().arguments)
        assertFalse(article.hasMore)
        val topic = content.load(FavoriteSection(FavoriteTab.Topic), 2, 24)
        assertEquals(mapOf("name" to "游戏", "id" to "81"), topic.items.single().arguments)
        assertFalse(topic.hasMore)
        val course = content.load(FavoriteSection(FavoriteTab.Course), 1, 0)
        assertEquals(mapOf("seasonId" to "45", "videoType" to "pugv"), course.items.single().arguments)
        assertFalse(course.hasMore)
        assertEquals(listOf(
            "/x/space/bangumi/follow/list?vmid=42&type=2&follow_status=2&pn=1",
            "/x/polymer/web-dynamic/v1/opus/feed/fav?page_size=20&page=2",
            "/x/topic/web/fav/list?page_size=24&page_num=2&web_location=333.1387",
            "/pugv/app/web/favorite/page?mid=42&ps=20&pn=1&web_location=333.1387",
        ), fixture.requests.map { it.url.encodedPath + "?" + it.url.encodedQuery })
    }

    @Test fun notesUseSeparatePublishedAndPrivateIdsAndArticleRemovalUsesJson() = runBlocking {
        val note = """{"code":0,"data":{"list":[{"note_id":51,"cvid":85,"arc":{"pic":"//example.org/pic"},"web_url":"https://example.org"}]}}"""
        val fixture = Fixture(note, note, """{"code":0}""", """{"code":0}""", """{"code":0}""")
        val content = FavoriteContent(BiliApiClient(fixture.session, fixture.client), 42L)
        val draft = FavoriteSection(FavoriteTab.Note)
        val published = draft.copy(filter = 1)
        val privateItem = content.load(draft, 1, 0).items.single()
        val publicItem = content.load(published, 1, 0).items.single()
        assertEquals("https://example.org/pic", privateItem.cover)
        assertEquals("true", publicItem.arguments["inApp"])
        assertEquals("删除成功", content.change(draft, listOf(privateItem.id, "52"), 0))
        content.change(published, listOf(publicItem.id), 0)
        content.change(FavoriteSection(FavoriteTab.Article), listOf("12345678901234567890"), 0)
        val requests = fixture.requests
        assertEquals(listOf("/x/note/list", "/x/note/publish/list/user", "/x/note/del", "/x/note/publish/del",
            "/x/community/cosmo/interface/simple_action"), requests.map { it.url.encodedPath })
        assertEquals("pn=1&ps=10&csrf=test-csrf", requests[0].url.encodedQuery)
        assertEquals(mapOf("note_ids" to "51,52", "csrf" to "test-csrf"), formBody(requests[2]))
        assertEquals(mapOf("cvids" to "85", "csrf" to "test-csrf"), formBody(requests[3]))
        assertEquals("csrf=test-csrf", requests[4].url.encodedQuery)
        val body = okio.Buffer().also { requests[4].body!!.writeTo(it) }.readUtf8()
        assertEquals(json("""{"entity":{"object_id_str":"12345678901234567890","type":{"biz":2}},"action":4}"""), json(body))
    }

    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    @Test fun failedBatchKeepsTheSelectionAndSuccessMovesItToTheLoadedStatusOnly() = runBlocking {
        val fixture = Fixture(
            """{"code":0,"data":{"list":[{"season_id":31},{"season_id":32}]}}""",
            """{"code":0,"data":{"list":[{"season_id":33}]}}""",
            """{"code":-403,"message":"更新失败"}""", """{"code":0,"result":{"toast":"已更新"}}""",
        )
        Dispatchers.setMain(Dispatchers.Unconfined)
        try {
            withTimeout(5000) {
                val model = FavoriteContentViewModel(FavoriteContent(BiliApiClient(fixture.session, fixture.client), 42L))
                val watching = FavoriteSection(FavoriteTab.Anime)
                val watched = watching.copy(filter = 3)
                model.show(watching)
                val first = model.pages.first { it[watching]?.loading == false }.getValue(watching).items.first()
                model.show(watched)
                model.pages.first { it[watched]?.loading == false }
                model.select(watching, setOf(first.id))
                model.change(watching, listOf(first), 3, batch = true)
                model.pages.first { it[watching]?.notice == "更新失败" }
                assertEquals(setOf("31"), model.selected.value[watching])
                assertEquals(2, model.pages.value.getValue(watching).items.size)
                model.change(watching, listOf(first), 3, batch = true)
                val pages = model.pages.first { it[watching]?.notice == "已更新" && it[watched]?.items?.size == 2 }
                assertNull(model.selected.value[watching])
                assertEquals("32", pages.getValue(watching).items.single().id)
                assertEquals(listOf("31", "33"), pages.getValue(watched).items.map { it.id })
                assertEquals(mapOf("season_id" to "31", "status" to "3", "csrf" to "test-csrf"), formBody(fixture.requests.last()))
            }
        } finally {
            Dispatchers.resetMain()
        }
    }

    @Test fun libraryBatchRequestsKeepSourceOrderAndAccountFields() = runBlocking {
        val fixture = Fixture(*Array(5) { """{"code":0}""" })
        val first = BrowseItem("1", "A", raw = json("""{"id":1,"type":2,"aid":11,"kid":21,"history":{"business":"archive"}}"""))
        val second = BrowseItem("2", "B", raw = json("""{"id":2,"type":24,"aid":12,"kid":22,"history":{"business":"pgc"}}"""))
        val items = listOf(first, second)
        fixture.source.editSelection("favoriteFolder", items, 42, 77, 99, copy = true)
        fixture.source.editSelection("later", items, 42, null, 99)
        fixture.source.editSelection("history", items, 42, null)
        fixture.source.editSelection("favoriteFolder", items, 42, 77)
        fixture.source.editSelection("later", items, 42, null, 99, copy = true)
        val requests = fixture.libraryRequests()
        assertEquals(5, requests.size)
        assertEquals("/x/v3/fav/resource/copy", requests[0].url.encodedPath)
        assertEquals("2:24,1:2", formBody(requests[0])["resources"])
        assertEquals("77", formBody(requests[0])["src_media_id"])
        assertEquals("42", formBody(requests[0])["mid"])
        assertEquals("/x/v2/history/toview/move", requests[1].url.encodedPath)
        val later = mapOf("tar_media_id" to "99", "resources" to "11,12", "platform" to "web", "csrf" to "test-csrf")
        assertEquals(later, formBody(requests[1]))
        assertEquals(later.size, (requests[1].body as FormBody).size)
        assertEquals("/x/v2/history/toview/copy", requests[4].url.encodedPath)
        assertEquals(later + ("mid" to "42"), formBody(requests[4]))
        assertEquals(later.size + 1, (requests[4].body as FormBody).size)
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

    @Test fun reverseFavoritesStartAtThePartialLastPageAndStopAfterPageOne() = runBlocking {
        val fixture = Fixture(
            """{"code":0,"data":{"has_more":false,"medias":[{"id":21,"type":2},{"id":22,"type":2}]}}""",
            """{"code":0,"data":{"has_more":true,"medias":[{"id":1,"type":2},{"id":2,"type":2}]}}""",
        )
        val request = request("favoriteFolder", args = mapOf("id" to "7"),
            filters = mapOf("count" to "22", "pageDesc" to "true", "order" to "view"))
        val last = fixture.source.load("favoriteFolder", request)
        val first = fixture.source.load("favoriteFolder", request.copy(page = 2, cursor = last.cursor))
        assertEquals(listOf("2", "1"), fixture.libraryRequests().map { it.url.queryParameter("pn") })
        assertTrue(fixture.libraryRequests().all { it.url.queryParameter("order") == "view" })
        assertEquals(listOf(22L, 21L, 2L, 1L), (last.items + first.items).map { it.raw.number("id") })
        assertTrue(last.hasMore)
        assertFalse(first.hasMore)
    }

    @Test fun favoriteFolderUsesInfoMidForOwnershipRegardlessOfUploader() = runBlocking {
        val fixture = Fixture("""{"code":0,"data":{"info":{"id":11,"mid":99,"upper":{"mid":42}},"medias":[]}}""")
        val page = fixture.source.load("favoriteFolder", request("favoriteFolder", args = mapOf("id" to "11")))
        assertEquals(99L, page.header?.metadata?.ownerMid)
    }

    @Test fun favoriteMediaUsesAudioAndRemovedItemDestinationsBeforeVideo() = runBlocking {
        val fixture = Fixture("""{"code":0,"data":{"medias":[
            {"id":3,"type":12,"title":"音频"},
            {"id":4,"type":12,"attr":9,"upper":{"mid":90}},
            {"id":5,"type":24,"attr":1,"upper":{"mid":91}}
        ]}}""")
        val items = fixture.source.load("favoriteFolder", request("favoriteFolder", args = mapOf("id" to "7"))).items
        assertEquals(listOf("audio", "member", "member"), items.map { it.destination })
        assertEquals(mapOf("oid" to "3", "itemType" to "3"), items[0].arguments)
        assertEquals(listOf("90", "91"), items.drop(1).map { it.arguments["mid"] })
    }

    private val ownedFolder = """{"code":0,"data":{"info":{"id":7,"mid":42,"attr":2,"media_count":1000},
        "has_more":false,"medias":[{"id":21,"type":2,"title":"首项"},{"id":22,"type":12,"title":"次项"}]}}"""

    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    private fun withFolder(
        fixture: Fixture, route: String = "favoriteFolder", guardedApi: BiliApiClient? = null,
        check: suspend (LibrarySearchViewModel) -> Unit,
    ) = runBlocking {
        Dispatchers.setMain(Dispatchers.Unconfined)
        try {
            withTimeout(5000) {
                val vm = LibrarySearchViewModel.create(
                    guardedApi ?: BiliApiClient(session = fixture.session, client = fixture.client), route,
                    if (route == "favSearch") mapOf("mediaId" to "7") else mapOf("id" to "7"), 42L,
                    checksMain = guardedApi != null,
                )
                vm.state.first { !it.loading }
                check(vm)
            }
        } finally {
            Dispatchers.resetMain()
        }
    }

    @Test fun folderRefreshFailureKeepsHeaderButRetiresRowsEvenWhenRetryReturnsIdenticalData() {
        val fixture = Fixture(ownedFolder, """{"code":-403,"message":"刷新失败"}""", ownedFolder)
        withFolder(fixture) { vm ->
            val first = vm.state.value
            val old = first.items.first()
            vm.refresh()
            val failed = vm.state.first { !it.loading }
            assertEquals("刷新失败", failed.error)
            assertEquals(first.header, failed.header)
            assertEquals(1000, failed.totalResults)
            assertTrue(failed.items.isEmpty())
            assertFalse(failed.hasMore)
            vm.loadMore()
            vm.retry()
            val fresh = vm.state.first { !it.loading }.items.first()
            vm.select(setOf(old))
            assertTrue(vm.selection.value.checked.isEmpty())
            vm.select(setOf(fresh))
            assertEquals(setOf(fresh), vm.selection.value.checked)
            assertEquals(listOf("1", "1", "1"), fixture.libraryRequests().map { it.url.queryParameter("pn") })
        }
    }

    @Test fun shortFolderPagesRetryTheSamePageAndCountRepeatedRowsIndependently() {
        val page = """{"code":0,"data":{"info":{"id":7,"mid":42,"media_count":3},"medias":[{"id":21,"type":2}]}}"""
        val fixture = Fixture(page, """{"code":-403,"message":"续页失败"}""", page, page, """{"code":0}""")
        withFolder(fixture) { vm ->
            val first = vm.state.value
            assertTrue(first.hasMore)
            vm.loadMore()
            val failed = vm.state.first { !it.loadingMore }
            assertEquals(first, failed)
            vm.loadMore()
            assertTrue(vm.state.first { !it.loadingMore }.hasMore)
            vm.loadMore()
            val last = vm.state.first { !it.loadingMore }
            assertFalse(last.hasMore)
            assertEquals(listOf(1L, 2L, 3L), last.items.map { it.rowId })
            assertEquals(listOf("1", "2", "2", "3"), fixture.libraryRequests().map { it.url.queryParameter("pn") })
            vm.select(setOf(last.items[1]))
            vm.prepare(LibraryEdit.DELETE)
            vm.confirm(null)
            vm.selection.first { !it.working && it.notice == "取消收藏" }
            assertEquals(listOf(1L, 3L), vm.state.value.items.map { it.rowId })
            assertEquals(2, vm.state.value.totalResults)
            assertEquals("21:2", formBody(fixture.requests.last())["resources"])
        }
    }

    @Test fun folderSearchUsesHasMoreEvenWhenTheFolderCountIsSmallerThanTheResult() {
        val page = ownedFolder.replace("1000", "1")
        val fixture = Fixture(page.replace("false", "true"), page)
        withFolder(fixture, "favSearch") { vm ->
            vm.submitSearch(mapOf("keyword" to "项目"))
            assertTrue(vm.state.first { !it.loading }.hasMore)
            vm.loadMore()
            val end = vm.state.first { !it.loadingMore }
            assertFalse(end.hasMore)
            assertEquals(4, end.items.size)
            assertEquals(listOf("1", "2"), fixture.libraryRequests().map { it.url.queryParameter("pn") })
        }
    }

    @Test fun favoritePagesAndSortingRebindAfterRefreshAndRejectAnExpiredRole() {
        val fixture = Fixture(
            """{"code":0,"data":{"has_more":true,"list":[{"id":11},{"id":12}]}}""",
            """{"code":0,"data":{"list":[{"note_id":51}]}}""",
            """{"code":0,"data":{"has_more":false,"list":[{"id":13}]}}""",
            """{"code":0,"data":{"list":[]}}""", """{"code":0}""",
        )
        var current: NetworkSession? = fixture.session
        val main = object : NetworkSession by fixture.session {
            override fun bind(url: String) = current ?: throw java.io.IOException("账号已切换")
        }
        val api = BiliApiClient(main, fixture.client)
        withFolder(fixture, "favorite", guardedApi = api) { vm ->
            val content = FavoriteContent(api, 42L, checksMain = true)
            val notes = FavoriteSection(FavoriteTab.Note)
            content.load(notes, 1, 0)
            current = object : NetworkSession by fixture.session {
                override fun bind(url: String) = this
                override fun csrfFor(url: String) = "refreshed"
            }
            vm.loadMore()
            val original = vm.state.first { !it.loadingMore && !it.hasMore }.items
            content.load(notes, 2, 1)
            vm.startSort()
            vm.saveFolderOrder(listOf(original[0], original[2], original[1]))
            vm.selection.first { !it.working && it.notice == "排序完成" }
            val sent = fixture.libraryRequests()
            assertEquals(listOf(fixture.session, fixture.session, current, current, current),
                sent.map { it.tag(NetworkSession::class.java) })
            assertEquals("2", sent[2].url.queryParameter("pn"))
            assertEquals("pn=2&ps=10&csrf=refreshed", sent[3].url.encodedQuery)
            assertEquals("refreshed", formBody(sent[4])["csrf"])
            assertEquals("11,13,12", formBody(sent[4])["sort"])

            vm.startSort()
            current = null
            vm.saveFolderOrder(original)
            vm.selection.first { !it.working && it.notice == "账号已切换" }
            assertTrue(runCatching { content.change(notes, listOf("51"), 0) }.exceptionOrNull() is java.io.IOException)
            assertEquals(sent, fixture.libraryRequests())
        }
    }

    @Test fun folderListSortRequiresAllPagesKeepsDefaultFirstAndSavesSignedFolderIds() {
        val fixture = Fixture(
            """{"code":0,"data":{"has_more":true,"list":[{"id":11},{"id":12}]}}""",
            """{"code":0,"data":{"has_more":false,"list":[{"id":13}]}}""",
            """{"code":-403,"message":"排序失败"}""", """{"code":0}""",
        )
        withFolder(fixture, "favorite") { vm ->
            vm.startSort()
            assertFalse(vm.selection.value.sorting)
            assertEquals("加载全部收藏夹再排序", vm.selection.value.notice)
            vm.loadMore()
            val original = vm.state.first { !it.loadingMore && !it.hasMore }.items
            vm.startSort()
            assertTrue(vm.selection.value.sorting)
            vm.saveFolderOrder(original.reversed())
            vm.saveFolderOrder(original.dropLast(1))
            assertEquals(2, fixture.requests.size)
            val sorted = listOf(original[0], original[2], original[1])
            vm.saveFolderOrder(sorted)
            vm.selection.first { !it.working && it.notice == "排序失败" }
            assertEquals(original, vm.state.value.items)
            vm.saveFolderOrder(sorted)
            vm.selection.first { !it.sorting && it.notice == "排序完成" }
            assertEquals(sorted, vm.state.value.items)
            val sent = fixture.requests.last()
            assertEquals("/x/v3/fav/folder/sort", sent.url.encodedPath)
            val form = formBody(sent)
            assertEquals(com.example.piliplus.core.network.AppSigner.sign(
                mapOf("sort" to "11,13,12", "csrf" to "test-csrf"), form.getValue("ts").toLong()), form)
        }
    }

    @Test fun manualSortingHonorsTheOwnerAndThousandItemLimit() {
        val large = Fixture(ownedFolder.replace("1000", "1001"))
        withFolder(large) { vm ->
            vm.startSort()
            assertFalse(vm.selection.value.sorting)
            assertEquals("内容太多啦！超过1000不支持排序", vm.selection.value.notice)
        }
        val other = Fixture(ownedFolder.replace("\"mid\":42", "\"mid\":99"))
        withFolder(other) { vm ->
            vm.startSort()
            vm.select(vm.state.value.items.toSet())
            assertFalse(vm.selection.value.sorting)
            assertTrue(vm.selection.value.checked.isEmpty())
        }
        assertEquals(1, large.requests.size)
        assertEquals(1, other.requests.size)
    }

    @Test fun manualSortAppliesOnlyAfterTheSignedSaveSucceeds() {
        val fixture = Fixture(ownedFolder, """{"code":-403,"message":"排序失败"}""", """{"code":0}""")
        withFolder(fixture) { vm ->
            val original = vm.state.value.items
            vm.startSort()
            assertTrue(vm.selection.value.sorting)
            vm.saveSort(original.reversed(), "0:0:22:12")
            val failed = vm.selection.first { !it.working && it.notice == "排序失败" }
            assertTrue(failed.sorting)
            assertEquals(original, vm.state.value.items)
            vm.saveSort(original.reversed(), "0:0:22:12")
            vm.selection.first { !it.sorting && it.notice == "排序完成" }
            assertEquals(original.reversed(), vm.state.value.items)
            val request = fixture.requests.last()
            assertEquals("/x/v3/fav/resource/sort", request.url.encodedPath)
            val form = formBody(request)
            assertEquals("7", form["media_id"])
            assertEquals("0:0:22:12", form["sort"])
            assertEquals("test-csrf", form["csrf"])
            assertEquals(com.example.piliplus.core.network.AppSigner.sign(
                mapOf("media_id" to 7, "sort" to "0:0:22:12", "csrf" to "test-csrf"),
                form.getValue("ts").toLong()), form)
        }
    }

    @Test fun folderMoveKeepsSelectionOnFailureAndChangesTheHeaderOnce() {
        val fixture = Fixture(ownedFolder,
            """{"code":0,"data":{"list":[{"id":88,"title":"目标"}]}}""",
            """{"code":-400,"message":"移动失败"}""", """{"code":0}""")
        withFolder(fixture) { vm ->
            val first = vm.state.value.items.first()
            vm.select(setOf(first))
            vm.prepare(LibraryEdit.MOVE)
            vm.selection.first { !it.working && it.folders.isNotEmpty() }
            vm.confirm(87L)
            assertEquals(2, fixture.requests.size)
            vm.confirm(88L)
            val failed = vm.selection.first { !it.working && it.notice == "移动失败" }
            assertEquals(setOf(first), failed.checked)
            assertEquals(1000, vm.state.value.totalResults)
            vm.confirm(88L)
            vm.selection.first { !it.working && it.checked.isEmpty() }
            val page = vm.state.value
            assertEquals(999, page.totalResults)
            assertEquals(999L, page.header!!.raw.number("media_count"))
            assertEquals("共999条视频 · 公开", page.header.subtitle)
            assertEquals("次项", page.items.single().title)
            val form = formBody(fixture.requests.last())
            assertEquals("21:2", form["resources"])
            assertEquals("7", form["src_media_id"])
            assertEquals("88", form["tar_media_id"])
            assertFalse("mid" in form)
        }
    }

    @Test fun failedSharePreservesDraftAndRetryClosesThePanelWithoutChangingFolderItems() {
        val fixture = Fixture(ownedFolder, """{"code":-403,"message":"分享失败"}""", """{"code":0,"data":{}}""")
        withFolder(fixture) { vm ->
            val draft = ReplyDraft().insert("记录一下")
            vm.shareDraft(draft)
            vm.publishShare(null)
            val failed = vm.selection.first { !it.working && it.notice == "分享失败" }
            assertEquals(draft, failed.share)
            vm.publishShare(null)
            vm.selection.first { !it.working && it.notice == "转发成功" }
            assertNull(vm.selection.value.share)
            assertEquals(2, vm.state.value.items.size)
            assertEquals(3, fixture.requests.size)
        }
    }

    @Test fun batchAndSortingRequestsRejectAStaleAccount() = runBlocking {
        val fixture = Fixture()
        val item = BrowseItem("1", "视频", raw = json("""{"id":1,"type":2}"""))
        assertTrue(runCatching { fixture.source.sortFolder(99, 7, "0:0:1:2") }.exceptionOrNull() is IllegalArgumentException)
        assertTrue(runCatching { fixture.source.editSelection("favoriteFolder", listOf(item), 99, 7) }
            .exceptionOrNull() is IllegalArgumentException)
        assertTrue(fixture.requests.isEmpty())
    }

    @Test fun loadedFolderDoesNotSubstituteAnAvatarOrCardTitleForMissingDetails() = runBlocking {
        val fixture = Fixture(
            """{"code":0,"data":{"info":{"id":11,"mid":42,"name":"备用标题","upper":{"face":"//example.org/avatar"}}}}""",
        )
        val page = fixture.source.load("favoriteFolder", request("favoriteFolder", args = mapOf("id" to "11")))
        val header = requireNotNull(page.header)
        assertEquals("", header.title)
        assertEquals("", header.cover)
        assertEquals(0L, header.raw.number("attr", -1))
        assertEquals("共0条视频 · 公开", header.subtitle)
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

    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    @Test fun laterSearchRetriesTheEditedKeywordAndKeepsIdenticalRowsUntilAnEmptyPage() = runBlocking {
        val page = """{"code":0,"data":{"count":1,"list":[{"aid":11,"bvid":"BV11","title":"重复"}]}}"""
        val fixture = Fixture(page, """{"code":-400,"message":"重试"}""", page,
            """{"code":0,"data":{"list":[]}}""", """{"code":0,"data":{}}""")
        Dispatchers.setMain(Dispatchers.Unconfined)
        try {
            withTimeout(5000) {
                val vm = LibrarySearchViewModel.create(BiliApiClient(session = fixture.session, client = fixture.client),
                    "laterSearch", emptyMap(), 42L)
                vm.submitSearch(mapOf("keyword" to "甲"))
                val first = vm.state.first { !it.loading }.items.single()
                vm.loadMoreSearch("乙")
                val failed = vm.state.first { !it.loadingMore }
                assertEquals(listOf(first), failed.items)
                assertTrue(failed.hasMore)
                assertNull(failed.error)
                vm.loadMoreSearch("乙")
                val both = vm.state.first { !it.loadingMore }.items
                assertEquals(listOf(1L, 2L), both.map { it.rowId })
                vm.loadMoreSearch("")
                val end = vm.state.first { !it.loadingMore }
                assertEquals(both, end.items)
                assertFalse(end.hasMore)
                vm.loadMoreSearch("丙")
                assertEquals(listOf("1:甲", "2:乙", "2:乙", "3:"), fixture.libraryRequests().map {
                    it.url.queryParameter("pn") + ":" + it.url.queryParameter("key")
                })
                vm.removeLater(both.last())
                vm.selection.first { !it.working }
                assertEquals(listOf(first), vm.state.value.items)
                assertEquals(mapOf("resources" to "11", "csrf" to "test-csrf"), formBody(fixture.libraryRequests().last()))
            }
            Unit
        } finally {
            Dispatchers.resetMain()
        }
    }

    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    @Test fun laterCountsActualRowsAgainstTheLatestTotalAcrossShortPages() = runBlocking {
        fun page(total: Int) = """{"code":0,"data":{"count":$total,"list":[{"aid":11,"bvid":"BV11"}]}}"""
        val fixture = Fixture(page(2), page(4), page(3))
        Dispatchers.setMain(Dispatchers.Unconfined)
        try {
            withTimeout(5000) {
                val api = BiliApiClient(session = fixture.session, client = fixture.client)
                val vm = BrowseViewModel(BiliBrowseDataSource(BiliRepository(api)), "later", emptyMap(), 42L)
                assertTrue(vm.state.first { !it.loading }.hasMore)
                vm.loadMore()
                assertTrue(vm.state.first { !it.loadingMore }.hasMore)
                vm.loadMore()
                val end = vm.state.first { !it.loadingMore }
                assertEquals(listOf(1L, 2L, 3L), end.items.map { it.rowId })
                assertEquals(3, end.totalResults)
                assertFalse(end.hasMore)
                assertEquals(listOf("1", "2", "3"), fixture.libraryRequests().map { it.url.queryParameter("pn") })
            }
            Unit
        } finally {
            Dispatchers.resetMain()
        }
    }

    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    @Test fun laterTabCountsOnlyConfirmedDeletesAndKeepsTheLastCountOnReadFailure() = runBlocking {
        val page = """{"code":0,"data":{"count":3,"list":[{"aid":11},{"aid":22},{"aid":11}]}}"""
        val failure = """{"code":-400,"message":"失败"}"""
        val success = """{"code":0,"data":{}}"""
        val fixture = Fixture(page, failure, success, success, failure, page)
        Dispatchers.setMain(Dispatchers.Unconfined)
        try {
            withTimeout(5000) {
                val vm = LibrarySearchViewModel.create(BiliApiClient(session = fixture.session, client = fixture.client),
                    "later", mapOf("viewed" to "2"), 42L)
                vm.visitTab()
                val rows = vm.state.first { !it.loading }.items
                vm.removeLater(rows.last())
                assertEquals("失败", vm.selection.first { !it.working }.notice)
                assertEquals(rows, vm.state.value.items)
                assertEquals(3, vm.state.value.totalResults)
                vm.removeLater(rows.last())
                vm.selection.first { !it.working }
                assertEquals(rows.take(2), vm.state.value.items)
                assertEquals(2, vm.state.value.totalResults)
                vm.selectAll()
                vm.prepare(LibraryEdit.DELETE)
                vm.confirm(null)
                vm.selection.first { !it.working }
                assertEquals(0, vm.state.value.totalResults)
                assertTrue(vm.state.value.items.isEmpty())
                assertEquals(listOf("11", "11", "11,22"), fixture.libraryRequests().drop(1).map { formBody(it)["resources"] })
                vm.refresh()
                val failed = vm.state.first { !it.loading }
                assertEquals("失败", failed.error)
                assertEquals(0, failed.totalResults)
                vm.retry()
                assertEquals(3, vm.state.first { !it.loading }.totalResults)
            }
            Unit
        } finally {
            Dispatchers.resetMain()
        }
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
    @Test fun historySearchResolvesTheSavedPartWithTheOriginalPlaybackAccount() = runBlocking {
        val fixture = Fixture(
            """{"code":0,"data":{"list":[{"title":"记录","history":{"oid":170001,"business":"archive","page":2}}]}}""",
            """{"code":0,"data":[{"cid":111},{"cid":222}]}""",
        )
        var switched = false
        val accounts = object : NetworkSession by fixture.session {
            override fun bind(url: String): NetworkSession {
                val role = when {
                    switched -> "replacement"
                    url.endsWith("/history/search") -> "history"
                    url.endsWith("/player/pagelist") -> "playback"
                    else -> "main"
                }
                return object : NetworkSession by fixture.session {
                    override fun bind(url: String) = this
                    override val accessKey = role
                }
            }
        }
        Dispatchers.setMain(Dispatchers.Unconfined)
        try {
            withTimeout(5000) {
                val vm = LibrarySearchViewModel.create(BiliApiClient(session = accounts, client = fixture.client),
                    "historySearch", emptyMap(), 42L)
                vm.filters(mapOf("keyword" to "记录"))
                val row = vm.state.first { it.items.isNotEmpty() }.items.single()
                switched = true
                vm.open(row)
                val target = checkNotNull(vm.navigation.first { it != null })
                assertEquals("video", target.first)
                assertEquals("222", target.second["cid"])
                assertFalse("p" in target.second)
                assertEquals(listOf("history", "playback"), fixture.libraryRequests().map {
                    it.tag(NetworkSession::class.java)?.accessKey
                })
            }
        } finally {
            Dispatchers.resetMain()
        }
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

    @Test fun watchLaterEpisodeAndCourseRowsBypassTheUgcQueueInBothListAndSearch() = runBlocking {
        val page = """{"code":0,"data":{"count":6,"list":[
            {"aid":1,"cid":10,"is_pgc":true,"bangumi":{"ep_id":11},"redirect_url":"/play/ep99"},
            {"aid":2,"cid":20,"is_pgc":true,"redirect_url":"https://www.bilibili.com/bangumi/play/ep12"},
            {"aid":3,"cid":30,"is_pgc":true,"redirect_url":"https://www.bilibili.com/bangumi/play/ss42"},
            {"aid":4,"bvid":"BV4","cid":40,"is_pgc":true,"redirect_url":"https://www.bilibili.com/video/av4"},
            {"aid":5,"cid":50,"is_pugv":true},
            {"aid":6,"bvid":"BV6","cid":60}
        ]}}"""
        val episodes = """{"code":0,"result":{"season_id":42,"user_status":{"progress":{"last_ep_id":12}},"episodes":[
            {"ep_id":11,"cid":110,"bvid":"BV11"},{"ep_id":12,"cid":120,"bvid":"BV12"}]}}"""
        val course = """{"code":0,"data":{"season_id":5,"user_status":{"progress":{"last_ep_id":52}},"episodes":[
            {"id":51,"aid":5,"cid":510},{"id":52,"aid":170001,"cid":520}]}}"""
        for (route in listOf("later", "laterSearch")) {
            val fixture = Fixture(page, episodes, episodes, episodes, course)
            val source = BiliBrowseDataSource(BiliRepository(BiliApiClient(session = fixture.session, client = fixture.client)))
            val filters = if (route == "later") mapOf("viewed" to "2") else mapOf("keyword" to "视频")
            val rows = source.load(request("later", filters = filters)).items
            val targets = rows.mapIndexed { index, row ->
                val item = row.withLibraryPlayback(route, mapOf("mid" to "42", "count" to "6"), index, true)
                if (index < 5) assertEquals(row, item)
                source.resolveDestination(item, 42)
            }
            assertEquals(listOf("video", "video", "video", null, "video", "video"), targets.map { it?.first })
            listOf(11, 12, 12).forEachIndexed { index, id ->
                assertEquals(mapOf("videoType" to "pgc", "viewLater" to "true", "seasonId" to "42",
                    "epId" to "$id", "epid" to "$id", "cid" to "${id}0", "bvid" to "BV$id", "cover" to "", "title" to ""),
                    targets[index]?.second)
            }
            assertEquals(mapOf("videoType" to "pugv", "seasonId" to "5", "epId" to "52", "epid" to "52",
                "aid" to "170001", "cid" to "520", "bvid" to "BV17x411w7KC", "cover" to ""), targets[4]?.second)
            assertEquals(mapOf("sourceType" to "watchLater", "mediaId" to "42", "oid" to "6", "count" to "6",
                "desc" to "false", "isContinuePlaying" to "true", "favTitle" to "稍后再看", "aid" to "6",
                "bvid" to "BV6", "cid" to "60", "cover" to "", "title" to "视频", "isVertical" to "false"), targets[5]?.second)
            assertEquals(listOf("/pgc/view/web/season?ep_id=11", "/pgc/view/web/season?ep_id=12",
                "/pgc/view/web/season?season_id=42", "/pugv/view/web/season?season_id=5"),
                fixture.libraryRequests().drop(1).map { it.url.encodedPath + "?" + it.url.encodedQuery })
        }
    }

    @Test fun watchLaterRowsAndPlayAllUseTheOriginalDisplayRatioEvenBeforeVideoDetailsLoad() = runBlocking {
        val fixture = Fixture("""{"code":0,"data":{"count":2,"list":[
            {"aid":1,"bvid":"BV1","cid":11,"dimension":{"width":1200,"height":900,"rotate":1}},
            {"aid":2,"bvid":"BV2","cid":22,"dimension":{"width":0,"height":900}}
        ]}}""")
        val source = BiliBrowseDataSource(BiliRepository(BiliApiClient(session = fixture.session, client = fixture.client)))
        val rows = source.load(request("later")).items
        suspend fun dimensions(row: BrowseItem): List<String?> {
            val args = requireNotNull(source.resolveDestination(row, 42)).second
            return listOf(args["dimensionWidth"], args["dimensionHeight"], args["isVertical"])
        }
        val rotated = listOf("900", "1200", "true")
        assertEquals(rotated, dimensions(rows.first()))
        assertEquals(rotated, dimensions(rows.first().withLibraryPlayback("laterSearch", mapOf("mid" to "42"), 0, true)))
        assertEquals(rotated, dimensions(requireNotNull(BrowseState(items = rows).watchLaterStart(42, 2))))
        assertEquals(listOf(null, null, "false"), dimensions(rows.last()))
        assertEquals(1, fixture.libraryRequests().size)
    }

    @Test fun watchLaterPlayAllUsesAllCountAndTabOrderWithoutAnItemAnchor() {
        val rows = listOf(
            BrowseItem("1", "无分P", raw = json("""{"aid":1}""")),
            BrowseItem("2", "有标签", raw = json("""{"aid":2,"cid":20,"pgc_label":"番剧"}""")),
            BrowseItem("3", "首个可播", raw = json("""{"aid":3,"bvid":"BV3","cid":30,"pgc_label":""}""")),
        )
        val state = BrowseState(items = rows, filters = mapOf("asc" to "true", "viewed" to "2"), totalResults = 3)
        assertNull(state.copy(items = rows.take(2)).watchLaterStart(42, 10))
        val first = requireNotNull(state.watchLaterStart(42, 10))
        assertEquals("3", first.id)
        assertEquals("video", first.destination)
        assertEquals(mapOf("aid" to "3", "bvid" to "BV3", "cid" to "30", "sourceType" to "watchLater",
            "mediaId" to "42", "count" to "10", "desc" to "true", "favTitle" to "稍后再看"), first.arguments)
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
        assertEquals("true", first.arguments["desc"])
        assertEquals("false", video.withLibraryPlayback("favoriteFolder", folder + ("pageDesc" to "true"), 0, true).arguments["desc"])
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

    @Test fun onlyTheUnfilteredFirstPageSuppliesOrderedHistoryTabs() = runBlocking {
        val response = """{"code":0,"data":{"tab":[{"type":"custom","name":"分类"},
            {"type":"all","name":"全量"},{"name":"无类型"},{"type":"custom","name":"重复"},
            {"type":"archive","name":"视频"}],"list":[]}}"""
        val source = Fixture(response, response, response).source
        assertEquals(listOf("custom" to "分类", "archive" to "视频"),
            source.load("history", request("history")).historyTabs)
        assertTrue(source.load("history", request("history", filters = mapOf("type" to "archive"))).historyTabs.isEmpty())
        assertTrue(source.load("history", request("history", page = 2)).historyTabs.isEmpty())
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

    private fun folderAction(name: String, info: String) = BrowseAction(
        name, "favoriteFolder", mapOf("mediaId" to "321"),
        item = BrowseItem("321", "收藏夹", kind = BrowseKind.Text, raw = json(info)), currentMid = 42L,
    )

    @Test fun favoriteFolderActionsUseExactFormsAndDetailResults() = runBlocking {
        val fixture = Fixture(*Array(4) { """{"code":0,"data":null}""" })
        val favorite = fixture.source.perform(folderAction("toggleFolderFavorite",
            """{"id":321,"mid":99,"upper":{"mid":42}}"""))
        val unfavorite = fixture.source.perform(folderAction("toggleFolderFavorite",
            """{"id":321,"mid":99,"fav_state":1}"""))
        val cleaned = fixture.source.perform(folderAction("cleanFolder", """{"id":321,"mid":42,"attr":0}"""))
        val deleted = fixture.source.perform(folderAction("deleteFolder",
            """{"id":321,"mid":42,"upper":{"mid":99},"attr":3}""").copy(arguments = mapOf("id" to "321")))

        val sent = fixture.requests
        assertEquals(listOf("/x/v3/fav/folder/fav", "/x/v3/fav/folder/unfav", "/x/v3/fav/resource/clean",
            "/x/v3/fav/folder/del"), sent.map { it.url.encodedPath })
        assertTrue(sent.all { it.method == "POST" && it.url.query == null })
        assertTrue(sent.all { it.header("Origin") == null && it.header("x-bili-mid") == "42" &&
            it.header("app-key") == "android64" && it.header("Accept-Encoding") == "br,gzip" })
        val form = mapOf("media_id" to "321", "csrf" to "test-csrf")
        assertEquals(listOf(form, form, form + ("platform" to "web"),
            mapOf("media_ids" to "321", "platform" to "web", "csrf" to "test-csrf")), sent.map(::formBody))
        assertEquals(BrowseActionResult("收藏成功", refresh = false), favorite)
        assertEquals(BrowseActionResult("取消收藏成功", refresh = false), unfavorite)
        assertEquals(BrowseActionResult("清除成功", refresh = true), cleaned)
        assertEquals(BrowseActionResult("删除成功", refresh = false,
            navigation = "back" to mapOf("deletedFolderId" to "321")), deleted)
    }

    @Test fun favoriteFolderActionsRejectInvalidDetailsAndOwnershipBeforeNetwork() = runBlocking {
        val fixture = Fixture()
        val own = """{"id":321,"mid":42,"attr":2}"""
        val other = """{"id":321,"mid":99,"upper":{"mid":42},"attr":2}"""
        suspend fun reject(action: BrowseAction) {
            val failure = runCatching { fixture.source.perform(action) }.exceptionOrNull()
            assertTrue(action.toString(), failure is IllegalArgumentException)
        }
        for (name in listOf("toggleFolderFavorite", "cleanFolder", "deleteFolder")) {
            val toggle = name == "toggleFolderFavorite"
            val action = folderAction(name, if (toggle) other else own)
            val header = requireNotNull(action.item)
            reject(action.copy(route = "favorite"))
            reject(action.copy(item = null))
            reject(action.copy(item = BrowseParsers.folder(header.raw)))
            reject(action.copy(currentMid = null))
            reject(action.copy(currentMid = 0L))
            reject(folderAction(name, """{"id":321,"mid":77,"attr":2}""").copy(currentMid = if (toggle) 99L else 77L))
            reject(action.copy(arguments = emptyMap(), values = action.arguments))
            reject(action.copy(arguments = mapOf("id" to "322")))
            reject(action.copy(arguments = mapOf("mediaId" to "322", "id" to "321")))
            reject(action.copy(item = header.copy(id = "322")))
            reject(folderAction(name, if (toggle) own else other))
            reject(folderAction(name, """{"id":321,"upper":{"mid":42},"attr":2}"""))
            reject(folderAction(name, """{"id":321,"mid":0,"attr":2}"""))
            reject(action.copy(item = header.copy(raw = JsonObject(header.raw - "id"))))
        }
        val delete = folderAction("deleteFolder", own)
        val zero = BrowseItem("0", "收藏夹", kind = BrowseKind.Text, raw = json("""{"id":0,"mid":42,"attr":2}"""))
        reject(delete.copy(arguments = mapOf("mediaId" to "0"), item = zero))
        reject(folderAction("deleteFolder", """{"id":321,"mid":42}"""))
        for (attr in listOf("0", "1", "-1", "null", "false", "9223372036854775810")) {
            reject(folderAction("deleteFolder", """{"id":321,"mid":42,"attr":$attr}"""))
        }
        assertTrue(fixture.requests.isEmpty())
    }

    @Test fun favoriteFolderActionsPreserveServerErrors() = runBlocking {
        val error = """{"code":-403,"message":"原始错误文字","data":null}"""
        val fixture = Fixture(error, error, error)
        for (action in listOf(
            folderAction("toggleFolderFavorite", """{"id":321,"mid":99}"""),
            folderAction("cleanFolder", """{"id":321,"mid":42}"""),
            folderAction("deleteFolder", """{"id":321,"mid":42,"attr":2}"""),
        )) {
            val failure = runCatching { fixture.source.perform(action) }.exceptionOrNull() as ApiException
            assertEquals(-403, failure.code)
            assertEquals("原始错误文字", failure.message)
            assertEquals(json(error), failure.payload)
        }
    }

    @Test fun favoriteRemovalUsesExactResourceAndFolderIds() = runBlocking {
        val fixture = Fixture("""{"code":0,"data":{}}""")
        val favorite = BrowseItem("BV1", "视频", raw = json("""{"id":9001,"type":2,"title":"视频"}"""),
            arguments = mapOf("aid" to "9001", "bvid" to "BV1"))
        val removed = fixture.source.perform(BrowseAction("removeFavorite", "favoriteFolder",
            arguments = mapOf("id" to "321"), item = favorite, currentMid = 42L))
        val remove = fixture.libraryRequests().single()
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
        assertEquals(mapOf("resources" to "777", "csrf" to "test-csrf"), formBody(delete))
        assertEquals("yeah！成功移除", removed.message)

        val cleared = fixture.source.perform(BrowseAction("clearLater", "later", emptyMap(),
            values = mapOf("clean_type" to "2")))
        val clear = fixture.libraryRequests()[1]
        assertEquals("/x/v2/history/toview/clear", clear.url.encodedPath)
        assertEquals(mapOf("clean_type" to "2", "csrf" to "test-csrf"), formBody(clear))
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
        val success = """{"code":0,"data":{}}"""
        val fixture = Fixture(
            """{"code":0,"data":{"list":[
                {"title":"视频","kid":555,"history":{"oid":123,"business":"archive"}},
                {"title":"直播","kid":555,"live_status":1,"history":{"oid":456,"business":"live"}},
                {"title":"专栏","kid":777,"history":{"oid":789,"business":"article"}}
            ]}}""",
            success, success, success, success,
        )
        val items = fixture.source.load("history", request("history")).items
        val expected = listOf("archive_555", "live_555", "article_777")
        assertEquals(expected.size, items.size)
        for ((index, item) in items.withIndex()) {
            val removed = fixture.source.perform(BrowseAction("removeHistory", "history", emptyMap(), item = item))
            val delete = fixture.libraryRequests()[index + 1]
            assertEquals("/x/v2/history/delete", delete.url.encodedPath)
            val deleteBody = formBody(delete)
            assertEquals(mapOf("kid" to expected[index], "jsonp" to "jsonp", "csrf" to "test-csrf"), deleteBody)
            assertEquals("已删除", removed.message)
            assertFalse(removed.refresh)
        }

        val cleared = fixture.source.perform(BrowseAction("clearHistory", "history", mapOf("type" to "live")))
        val requests = fixture.libraryRequests()
        assertEquals(5, requests.size)
        val clear = requests.last()
        assertEquals("/x/v2/history/clear", clear.url.encodedPath)
        val clearBody = formBody(clear)
        assertEquals(mapOf("jsonp" to "jsonp", "csrf" to "test-csrf"), clearBody)
        assertFalse("type" in clear.url.queryParameterNames)
        assertEquals("清空观看历史", cleared.message)
        assertFalse(cleared.refresh)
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
