package com.example.piliplus.feature.browse

import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.ViewModelProvider
import com.example.piliplus.core.data.AppPreferences
import com.example.piliplus.core.data.DynamicListPage
import com.example.piliplus.core.data.DynamicListRow
import com.example.piliplus.core.network.ApiException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class BrowseViewModelTest {
    private val dispatcher = StandardTestDispatcher()
    private val store = ViewModelStore()
    @Before fun mainDispatcher() { Dispatchers.setMain(dispatcher) }
    @After fun cleanUp() { store.clear(); Dispatchers.resetMain() }
    private fun vm(
        source: BrowseDataSource, args: Map<String, String> = emptyMap(),
        route: String = "home", mid: Long? = 42L,
    ): BrowseViewModel {
        val vm = ViewModelProvider(store, BrowseViewModel.Factory(source, route, args, mid))
            .get(route + args + mid + System.identityHashCode(source), BrowseViewModel::class.java)
        return vm
    }

    @Test fun topicFeedKeepsServerSortAndCanParticipateBeforeOrAfterAnIndependentHeader() = runTest(dispatcher) {
        val requests = mutableListOf<BrowseRequest>()
        var tops = 0
        val options = listOf("7" to "热门", "2" to "最新")
        val source = object : BrowseDataSource {
            override fun sectionIds(request: BrowseRequest) = listOf("topicTop")
            override suspend fun loadSection(id: String, request: BrowseRequest): BrowseSection {
                if (++tops == 1) {
                    delay(500)
                    error("头部失败")
                }
                return BrowseSection(id, items = listOf(BrowseItem("7", "更新后的话题")))
            }
            override suspend fun load(request: BrowseRequest): BrowsePage {
                requests += request
                return BrowsePage(listOf(BrowseItem(request.page.toString(), "正文")),
                    cursor = mapOf("offset" to "next"), hasMore = request.page == 1,
                    topicSortBy = if (request.filters["sort_by"] == "2") 2 else 7, topicSortOptions = options)
            }
        }
        val args = mapOf("id" to "7", "name" to "原话题")
        val page = vm(source, args, "topic")
        runCurrent()
        assertEquals("正文", page.state.value.items.single().title)
        assertTrue(requests.single().cursor.isEmpty())
        assertTrue(page.state.value.sections.single().loading)
        assertEquals(options, page.state.value.topicSortOptions)
        assertEquals("7", page.state.value.filters["sort_by"])
        advanceUntilIdle()
        assertNull(page.state.value.error)
        assertEquals("头部失败", page.state.value.sections.single().error)
        page.participateInTopic()
        assertEquals("dynamicEditor" to mapOf("topicId" to "7", "topicName" to "原话题"), page.navigation.value)
        page.clearNavigation()
        page.loadMore()
        advanceUntilIdle()
        assertEquals("7", requests.last().parameters["sort_by"])
        assertEquals("next", requests.last().cursor["offset"])
        assertEquals(1, tops)
        page.filters(mapOf("sort_by" to "2"))
        advanceUntilIdle()
        assertEquals("2", requests.last().parameters["sort_by"])
        assertEquals(1, requests.last().page)
        assertEquals(mapOf("offset" to ""), requests.last().cursor)
        page.refresh()
        advanceUntilIdle()
        assertEquals("2", requests.last().parameters["sort_by"])
        assertEquals(mapOf("offset" to ""), requests.last().cursor)
        page.participateInTopic()
        assertEquals("更新后的话题", page.navigation.value?.second?.get("topicName"))
        val guest = vm(source, args, "topic", mid = null)
        advanceUntilIdle()
        guest.participateInTopic()
        assertNull(guest.navigation.value)
        assertEquals("账号未登录", guest.state.value.notice)
    }

    @Test fun topicWritesAreIndependentAndRefreshReadsAfterBothWithoutBlockingTheFeed() = runTest(dispatcher) {
        val actions = mutableListOf<String>()
        var reads = 0
        var feeds = 0
        val source = object : BrowseDataSource {
            override fun sectionIds(request: BrowseRequest) = listOf("topicTop")
            override suspend fun load(request: BrowseRequest) = BrowsePage(listOf(BrowseItem("1", "列表${++feeds}")))
            override suspend fun loadSection(id: String, request: BrowseRequest): BrowseSection {
                val n = ++reads
                val stats = if (n == 1) mapOf("like" to JsonPrimitive(2), "fav" to JsonPrimitive(1),
                    "is_fav" to JsonPrimitive(true)) else mapOf("like" to JsonPrimitive(8), "fav" to JsonPrimitive(0))
                return BrowseSection(id, items = listOf(BrowseItem("7", "话题$n", kind = BrowseKind.Topic,
                    raw = JsonObject(stats))))
            }
            override suspend fun perform(action: BrowseAction): BrowseActionResult {
                assertEquals(42L, action.currentMid)
                actions += action.name
                delay(if (action.name == "likeTopic") 100L else 200L)
                if (actions.size > 2) error("未成功")
                return BrowseActionResult("", refresh = false)
            }
        }
        val args = mapOf("id" to "7")
        val model = vm(source, args, "topic")
        fun header() = model.state.value.topicTop!!.items.single()
        advanceUntilIdle()
        val first = header()
        model.perform("likeTopic", first)
        model.perform("likeTopic", first)
        model.perform("favoriteTopic", first)
        model.refresh()
        runCurrent()
        assertEquals(listOf("likeTopic", "favoriteTopic"), actions)
        assertEquals(1, reads)
        assertEquals("列表2", model.state.value.items.single().title)
        assertEquals(2L, header().raw.number("like"))
        advanceTimeBy(101)
        assertEquals(3L, header().raw.number("like"))
        assertEquals(1L, header().raw.number("fav"))
        assertEquals(1, reads)
        advanceUntilIdle()
        assertEquals("话题2", header().title)
        assertEquals(8L, header().raw.number("like"))
        assertEquals(true, header().raw.flag("is_like"))
        assertEquals(false, header().raw.flag("is_fav"))
        model.perform("likeTopic", first)
        advanceUntilIdle()
        assertEquals(2, actions.size)
        val before = header()
        model.perform("likeTopic", before)
        advanceUntilIdle()
        assertEquals("未成功", model.state.value.notice)
        assertEquals(before, header())
        val guest = vm(source, args, "topic", mid = null)
        advanceUntilIdle()
        guest.perform("favoriteTopic", guest.state.value.topicTop!!.items.single())
        advanceUntilIdle()
        assertEquals("账号未登录", guest.state.value.notice)
        assertEquals(3, actions.size)
    }

    @Test fun topicReportNeedsTheCurrentHeaderAndLoginAndEscapesTheNameSeparatelyFromTheTheme() = runTest(dispatcher) {
        val source = object : BrowseDataSource {
            override fun sectionIds(request: BrowseRequest) = listOf("topicTop")
            override suspend fun load(request: BrowseRequest) = BrowsePage(emptyList())
            override suspend fun loadSection(id: String, request: BrowseRequest) =
                BrowseSection(id, items = listOf(BrowseItem("7", "A &+#", kind = BrowseKind.Topic)))
        }
        val args = mapOf("id" to "7")
        val guest = vm(source, args, "topic", mid = null)
        val model = vm(source, args, "topic")
        advanceUntilIdle()
        val item = model.state.value.topicTop!!.items.single()
        assertEquals("A &+# https://m.bilibili.com/topic-detail?topic_id=7", topicShareText(item))
        guest.reportTopic(guest.state.value.topicTop!!.items.single(), false)
        assertEquals("账号未登录", guest.state.value.notice)
        assertNull(guest.navigation.value)
        model.reportTopic(item.copy(), true)
        assertNull(model.navigation.value)
        val base = "https://www.bilibili.com/h5/topic-active/topic-report?topic_id=7&topic_name=A%20%26%2B%23&"
        for ((dark, theme) in listOf(true to "native.theme=2&night=1", false to "native.theme=1&night=0")) {
            model.reportTopic(item, dark)
            assertEquals("webview" to mapOf("url" to base + theme, "inApp" to "true"), model.navigation.value)
            model.clearNavigation()
        }
    }

    @Test fun staleTopicTopCannotReplaceTheCurrentHeaderOrDecideItsActions() = runTest(dispatcher) {
        var reads = 0
        val model = vm(object : BrowseDataSource {
            override fun sectionIds(request: BrowseRequest) = listOf("topicTop")
            override suspend fun load(request: BrowseRequest) = BrowsePage(emptyList())
            override suspend fun loadSection(id: String, request: BrowseRequest): BrowseSection {
                val version = ++reads
                if (version == 1) withContext(NonCancellable) { delay(500) }
                return BrowseSection(id, items = listOf(BrowseItem("7", "话题$version", kind = BrowseKind.Topic)))
            }
        }, mapOf("id" to "7"), "topic")
        runCurrent()
        model.filters(mapOf("sort_by" to "1"))
        advanceUntilIdle()
        assertEquals("话题2", model.state.value.topicTop!!.items.single().title)
    }

    @Test fun topicAppendRetriesInPlaceButRefreshFailureRetiresRowsAndKeepsSort() = runTest(dispatcher) {
        val requests = mutableListOf<BrowseRequest>()
        val sort = listOf("3" to "热门")
        val model = vm(object : BrowseDataSource {
            override suspend fun load(request: BrowseRequest): BrowsePage {
                requests += request
                return when (requests.size) {
                    1 -> BrowsePage(listOf(BrowseItem("1", "原动态")), mapOf("offset" to "next"), true,
                        topicSortBy = 3, topicSortOptions = sort)
                    2, 4 -> error("加载失败")
                    else -> BrowsePage(emptyList())
                }
            }
        }, mapOf("id" to "7"), "topic")
        advanceUntilIdle()
        model.loadMore()
        advanceUntilIdle()
        assertNull(model.state.value.error)
        assertEquals("原动态", model.state.value.items.single().title)
        model.loadMore()
        advanceUntilIdle()
        assertEquals(requests[1], requests[2])
        assertFalse(model.state.value.hasMore)
        assertEquals(sort, model.state.value.topicSortOptions)
        model.refresh()
        advanceUntilIdle()
        assertEquals("加载失败", model.state.value.error)
        assertTrue(model.state.value.items.isEmpty())
        assertFalse(model.state.value.hasMore)
        model.retry()
        advanceUntilIdle()
        assertEquals(1, requests.last().page)
        assertEquals("", requests.last().cursor["offset"])
        assertEquals("3", requests.last().filters["sort_by"])
        assertNull(model.state.value.error)
    }

    @Test fun topicFoldRetriesOnlyTheCurrentRowAndCannotReplaceANewerSort() = runTest(dispatcher) {
        val fold = BrowseItem("tail", "展开", kind = BrowseKind.Text,
            raw = JsonObject(mapOf("fold_card_item" to JsonObject(emptyMap()))))
        var reads = 0
        val model = vm(object : BrowseDataSource {
            override suspend fun load(request: BrowseRequest): BrowsePage {
                if ("fold" !in request.cursor) {
                    val sort = request.filters["sort_by"]?.toInt() ?: 3
                    return BrowsePage(listOf(BrowseItem("post", "排序$sort"), fold), topicSortBy = sort)
                }
                assertEquals("3", request.filters["sort_by"])
                when (++reads) {
                    1 -> error("加载失败")
                    2 -> return BrowsePage(emptyList())
                    4 -> withContext(NonCancellable) { delay(500) }
                }
                return BrowsePage(listOf(BrowseItem("extra", "已展开")))
            }
        }, mapOf("id" to "7"), "topic")
        advanceUntilIdle()
        val tail = model.state.value.items.last()
        repeat(2) {
            model.loadTopicFold(tail)
            model.loadTopicFold(tail)
            advanceUntilIdle()
            assertSame(tail, model.state.value.items.last())
            assertEquals(fold, tail.copy(rowId = null))
            assertFalse(model.state.value.loadingMore)
            assertNull(model.state.value.error)
        }
        model.loadTopicFold(tail)
        advanceUntilIdle()
        assertEquals(listOf("排序3", "已展开"), model.state.value.items.map { it.title })
        assertEquals("3", model.state.value.filters["sort_by"])
        assertEquals(1, model.state.value.page)
        model.refresh()
        advanceUntilIdle()
        model.loadTopicFold(tail)
        assertFalse(model.state.value.loadingMore)
        model.loadTopicFold(model.state.value.items.last())
        runCurrent()
        model.filters(mapOf("sort_by" to "2"))
        advanceUntilIdle()
        assertEquals(4, reads)
        assertEquals(listOf("排序2", "展开"), model.state.value.items.map { it.title })
    }

    @Test fun expandingOneOfTwoEqualFoldsPreservesAppendedRowsAndTheNextCursor() = runTest(dispatcher) {
        val fold = BrowseItem("fold", "展开", kind = BrowseKind.Text,
            raw = JsonObject(mapOf("fold_card_item" to JsonObject(emptyMap()))))
        val post = BrowseItem("post", "同一动态")
        val model = vm(object : BrowseDataSource {
            override suspend fun load(request: BrowseRequest): BrowsePage {
                if ("fold" in request.cursor) return BrowsePage(listOf(post, post))
                if (request.page == 3) {
                    assertEquals("2", request.cursor["offset"])
                    return BrowsePage(emptyList())
                }
                return BrowsePage(listOf(post, fold), mapOf("offset" to request.page.toString()),
                    hasMore = true, retainDuplicates = true)
            }
        }, mapOf("id" to "7"), "topic")
        advanceUntilIdle()
        val first = model.state.value.items.last()
        model.loadMore()
        advanceUntilIdle()
        val later = model.state.value.items.takeLast(2)
        model.loadTopicFold(first)
        advanceUntilIdle()
        val expanded = model.state.value
        assertEquals(listOf("post", "post", "post", "post", "fold"), expanded.items.map { it.id })
        assertEquals(later, expanded.items.takeLast(2))
        assertEquals(5, expanded.items.map { requireNotNull(it.rowId) }.distinct().size)
        assertEquals(2, expanded.page)
        model.loadTopicFold(first)
        assertFalse(model.state.value.loadingMore)
        model.loadMore()
        advanceUntilIdle()
        assertFalse(model.state.value.hasMore)
    }

    @Test fun repostEditorUsesOnlyTheAuthorsTextAndChecksTheOriginalReplySubject() = runTest(dispatcher) {
        val raw = kotlinx.serialization.json.Json.parseToJsonElement("""
            {"id_str":"52","orig":{"id_str":"51","modules":{"module_dynamic":{"desc":{"text":"被转发正文"}}}},
             "basic":{"comment_id_str":"123","comment_type":17},
             "modules":{"module_author":{"mid":42,"icon_badge":{"text":"仅自己可见"}},
              "module_dynamic":{"desc":{"text":" 我的转发 "},"major":{"opus":{"title":"标题"}},"topic":{"id":7,"name":"话题"}}}}
        """) as JsonObject
        val post = BrowseParsers.dynamic(raw)
        assertTrue(post.content.contains("被转发正文"))
        for (code in listOf(12061, 12002, -1, 0)) {
            var reads = 0
            var replyCode = code
            val model = vm(object : BrowseDataSource {
                override suspend fun load(request: BrowseRequest): BrowsePage {
                    if (request.route == "dynamicDetail") return BrowsePage(listOf(post))
                    assertEquals("reply", request.route)
                    assertEquals(mapOf("oid" to "123", "type" to "17"), request.arguments)
                    reads++
                    if (replyCode != 0) throw ApiException(replyCode, "评论已关闭")
                    return BrowsePage(emptyList())
                }
            }, route = "dynamicDetail")
            advanceUntilIdle()
            assertEquals(1, reads)
            model.editDynamic(model.state.value.items.single())
            advanceUntilIdle()
            assertEquals(1, reads)
            val (route, args) = checkNotNull(model.navigation.value)
            assertEquals("dynamicEditor", route)
            assertEquals("52", args["id"])
            assertEquals("51", args["repostId"])
            assertEquals(" 我的转发 ", args["text"])
            assertEquals("标题", args["title"])
            assertEquals("7", args["topicId"])
            assertEquals("话题", args["topicName"])
            assertEquals("1", args["private"])
            val closed = code == 12061 || code == 12002
            assertEquals(if (closed) "1" else null, args["closeComments"])

            // Flutter's edit callback reloads only the post. A manual refresh also reloads replies.
            replyCode = if (closed) 0 else 12061
            model.clearNavigation()
            model.refreshEditedDynamic("52")
            advanceUntilIdle()
            model.editDynamic(model.state.value.items.single())
            assertEquals(args, model.navigation.value?.second)
            assertEquals(1, reads)
            model.clearNavigation()
            model.refresh()
            advanceUntilIdle()
            model.editDynamic(model.state.value.items.single())
            assertEquals(if (closed) null else "1", checkNotNull(model.navigation.value).second["closeComments"])
            assertEquals(2, reads)
        }
    }

    @Test fun savedEditRefreshesOnlyTheOwningDetailAndDoesNotSupersedeManualRefresh() = runTest(dispatcher) {
        var reads = 0
        val source = object : BrowseDataSource {
            override suspend fun load(request: BrowseRequest): BrowsePage {
                reads++
                if (reads == 2) assertEquals(mapOf("id" to "52"), request.arguments)
                if (reads == 4) error("刷新失败")
                val version = reads
                if (reads == 5) delay(500)
                val post = BrowseParsers.dynamic(kotlinx.serialization.json.Json.parseToJsonElement("""
                    {"id_str":"52","modules":{"module_author":{"mid":42},"module_dynamic":{"desc":{"text":"版本$version"}}}}
                """) as JsonObject)
                return BrowsePage(listOf(post))
            }
        }
        val detail = vm(source, mapOf("rid" to "4"), "dynamicDetail")
        advanceUntilIdle()
        detail.refreshEditedDynamic("51")
        advanceUntilIdle()
        assertEquals(1, reads)
        detail.refreshEditedDynamic("52")
        advanceTimeBy(499)
        assertEquals("版本1", detail.state.value.items.single().content)
        advanceUntilIdle()
        assertEquals("版本2", detail.state.value.items.single().content)
        detail.refreshEditedDynamic("52")
        detail.refresh()
        advanceUntilIdle()
        assertEquals(3, reads)
        detail.refreshEditedDynamic("52")
        advanceUntilIdle()
        assertEquals("版本3", detail.state.value.items.single().content)
        assertNull(detail.state.value.error)
        detail.refreshEditedDynamic("52")
        advanceTimeBy(501)
        detail.refresh()
        advanceUntilIdle()
        assertEquals("版本6", detail.state.value.items.single().content)
        val other = vm(source, route = "dynamicDetail", mid = 7)
        advanceUntilIdle()
        other.refreshEditedDynamic("52")
        advanceUntilIdle()
        assertEquals(7, reads)
    }

    @Test fun suppliedPostStaysVisibleWhileResolvingItsMissingSubjectAndAfterRefreshFailure() = runTest(dispatcher) {
        val post = BrowseItem("52", "原文", kind = BrowseKind.Dynamic)
        val anchor = mapOf("rootRpId" to "46")
        var reads = 0
        val detail = vm(object : BrowseDataSource {
            override suspend fun load(request: BrowseRequest): BrowsePage {
                if (request.route == "reply") {
                    assertEquals(anchor + mapOf("oid" to "17", "type" to "11"), request.arguments)
                    return BrowsePage(emptyList())
                }
                if (++reads == 1) return BrowsePage(listOf(post), suppliedDynamic = true)
                if (reads > 2) error("刷新失败")
                assertEquals(mapOf("id" to "52"), request.arguments)
                assertTrue(request.filters.isEmpty())
                delay(100)
                return BrowsePage(listOf(post.copy(title = "新内容", raw = JsonObject(mapOf(
                    "basic" to JsonObject(mapOf("comment_id_str" to JsonPrimitive("17"), "comment_type" to JsonPrimitive(11)))
                )))))
            }
        }, anchor + mapOf("rid" to "17"), "dynamicDetail")
        runCurrent()
        assertEquals("原文", detail.state.value.items.single().title)
        assertNull(detail.dynamicReplies)
        val tabs = checkNotNull(detail.detailTabs)
        assertEquals("52", tabs.id)
        advanceUntilIdle()
        val replies = checkNotNull(detail.dynamicReplies)
        assertSame(tabs, detail.detailTabs)
        assertEquals("原文", detail.state.value.items.single().title)
        val comment = checkNotNull(detail.state.value.items.single().dynamicComment(replies.arguments))
        assertEquals(17L, comment.oid)
        assertEquals(11, comment.type)
        detail.refresh()
        advanceUntilIdle()
        assertEquals(3, reads)
        assertEquals("刷新失败", detail.state.value.notice)
        assertFalse(detail.state.value.loading)
        assertSame(replies, detail.dynamicReplies)
        assertEquals("原文", detail.state.value.items.single().title)
    }

    @Test fun articleListRefreshFailureReplacesRowsButKeepsTheCollectionUntilRetry() = runTest(dispatcher) {
        val header = BrowseItem("7", "文集", kind = BrowseKind.Article)
        var loads = 0
        val page = vm(object : BrowseDataSource {
            override suspend fun load(request: BrowseRequest): BrowsePage {
                assertEquals(1, request.page)
                if (++loads == 2) error("文集读取失败")
                return BrowsePage(listOf(BrowseItem("8", "篇目$loads", kind = BrowseKind.Article)), header = header)
            }
        }, mapOf("id" to "7"), "articleList")
        advanceUntilIdle()
        assertEquals("篇目1", page.state.value.items.single().title)
        page.refresh()
        advanceUntilIdle()
        assertEquals("文集读取失败", page.state.value.error)
        assertEquals(header, page.state.value.header)
        assertTrue(page.state.value.items.isEmpty())
        page.retry()
        advanceUntilIdle()
        assertEquals("篇目3", page.state.value.items.single().title)
        assertNull(page.state.value.error)
    }

    @Test fun dynamicRepliesFollowTheSubjectAndKeepAnchorsForNonAuthors() = runTest(dispatcher) {
        val requests = mutableListOf<BrowseRequest>()
        var subject = "9007199254740993"
        val anchors = mapOf("rootRpId" to "45", "secondRpId" to "46")
        val detail = vm(object : BrowseDataSource {
            override suspend fun load(request: BrowseRequest): BrowsePage {
                if (request.route == "dynamicDetail") return BrowsePage(listOf(BrowseParsers.dynamic(
                    kotlinx.serialization.json.Json.parseToJsonElement("""
                        {"id_str":"52","basic":{"comment_id_str":"$subject","comment_type":17},
                         "modules":{"module_author":{"mid":42}}}
                    """) as JsonObject)))
                requests += request
                return BrowsePage(listOf(BrowseItem("45", "读者", content = subject, kind = BrowseKind.Reply)))
            }
        }, anchors + mapOf("id" to "52", "viewComment" to "true"), "dynamicDetail", mid = 7)
        advanceUntilIdle()
        val replies = checkNotNull(detail.dynamicReplies)
        assertEquals("reply", requests.single().route)
        assertEquals(anchors + mapOf("oid" to subject, "type" to "17"), requests.single().arguments)
        assertEquals(subject, replies.state.value.items.single().content)
        detail.editDynamic(detail.state.value.items.single())
        assertNull(detail.navigation.value)
        subject = "123"
        detail.refresh()
        advanceUntilIdle()
        assertNotSame(replies, detail.dynamicReplies)
        assertEquals(subject, detail.dynamicReplies?.state?.value?.items?.single()?.content)
        subject = "0"
        detail.refresh()
        advanceUntilIdle()
        assertNull(detail.dynamicReplies)
        assertEquals(2, requests.size)
    }

    @Test fun dynamicTabsKeepIndependentCursorsAndDiscardLatePagesAtRefreshOrRetirement() = runTest(dispatcher) {
        val calls = mutableListOf<String>()
        var id = "52"
        var fail = true
        var slow = false
        val detail = vm(object : BrowseDataSource {
            override suspend fun load(request: BrowseRequest): BrowsePage {
                if (request.route == "reply") return BrowsePage(emptyList())
                return BrowsePage(listOf(BrowseParsers.dynamic(kotlinx.serialization.json.Json.parseToJsonElement("""
                    {"id_str":"$id","basic":{"comment_id_str":"123","comment_type":17},
                     "modules":{"module_stat":{"forward":{"count":4},"like":{"count":0}}}}
                """) as JsonObject)))
            }
            override suspend fun dynamicList(id: String, reposts: Boolean, page: Int, uidOffset: Long?, offset: String?): DynamicListPage {
                calls += "$id/$reposts/$page/$uidOffset/$offset"
                if (slow) {
                    withContext(NonCancellable) { delay(500) }
                    return DynamicListPage(emptyList(), 99, false)
                }
                if (!reposts && page == 2 && fail) error("翻页失败")
                val row = DynamicListRow(9007199254740993L, "甲", "")
                return DynamicListPage(listOf(row), 8, page == 1, if (reposts) "next" else null)
            }
        }, route = "dynamicDetail")
        runCurrent()
        val tabs = checkNotNull(detail.detailTabs)
        assertTrue(calls.isEmpty())
        assertEquals(-1L, tabs.comments)
        assertEquals(0L, tabs.likes.state.value.data.total)
        assertEquals(4L, tabs.reposts.state.value.data.total)
        tabs.likes.load()
        tabs.likes.load()
        tabs.reposts.load()
        runCurrent()
        tabs.likes.load()
        tabs.reposts.load()
        runCurrent()
        assertEquals("翻页失败", tabs.likes.state.value.error)
        assertEquals(1, tabs.likes.state.value.data.rows.size)
        assertEquals(2, tabs.reposts.state.value.data.rows.size)
        fail = false
        tabs.likes.load()
        tabs.reposts.load()
        runCurrent()
        assertEquals(listOf("52/false/1/null/null", "52/true/1/null/null",
            "52/false/2/9007199254740993/null", "52/true/2/null/next", "52/false/2/9007199254740993/null"), calls)
        assertEquals(2, tabs.likes.state.value.data.rows.size)
        slow = true
        tabs.likes.load(refresh = true)
        tabs.reposts.load(refresh = true)
        runCurrent()
        assertEquals(calls.take(2), calls.takeLast(2))
        slow = false
        tabs.likes.load(refresh = true)
        runCurrent()
        id = "53"
        detail.refresh()
        advanceUntilIdle()
        assertEquals(8L, tabs.likes.state.value.data.total)
        assertEquals(1, tabs.likes.state.value.data.rows.size)
        assertEquals(8L, tabs.reposts.state.value.data.total)
        assertEquals("53", detail.detailTabs?.id)
        assertTrue(checkNotNull(detail.detailTabs).likes.state.value.data.rows.isEmpty())
        val retiredCalls = calls.size
        tabs.likes.load(refresh = true)
        tabs.reposts.load(refresh = true)
        advanceUntilIdle()
        assertEquals(retiredCalls, calls.size)
    }

    @Test fun pendingAndSupersededCommentReadsDoNotRewriteAnEditor() = runTest(dispatcher) {
        val post = BrowseParsers.dynamic(kotlinx.serialization.json.Json.parseToJsonElement("""
            {"id_str":"52","basic":{"comment_id_str":"123","comment_type":17},
             "modules":{"module_author":{"mid":42},"module_dynamic":{"desc":{"text":"正文"}}}}
        """) as JsonObject)
        var reads = 0
        val detail = vm(object : BrowseDataSource {
            override suspend fun load(request: BrowseRequest): BrowsePage {
                if (request.route == "dynamicDetail") return BrowsePage(listOf(post))
                if (++reads == 1) withContext(NonCancellable) {
                    delay(500)
                    throw ApiException(12061, "评论已关闭")
                }
                return BrowsePage(emptyList())
            }
        }, route = "dynamicDetail")
        runCurrent()
        detail.editDynamic(detail.state.value.items.single())
        val original = checkNotNull(detail.navigation.value)
        assertNull(original.second["closeComments"])
        detail.refresh()
        advanceUntilIdle()
        assertEquals(original, detail.navigation.value)
        detail.clearNavigation()
        detail.editDynamic(detail.state.value.items.single())
        assertEquals(original, detail.navigation.value)
        assertEquals(2, reads)
    }

    @Test fun replacingMentionWithIdenticalTextAndRemovingOnePictureDoesNotRestoreOldFields() = runTest(dispatcher) {
        val post = BrowseParsers.dynamic(kotlinx.serialization.json.Json.parseToJsonElement("""
            {"id_str":"52","modules":{"module_dynamic":{
              "desc":{"rich_text_nodes":[{"type":"RICH_TEXT_NODE_TYPE_AT","orig_text":"作者","rid":"42"},
                {"type":"RICH_TEXT_NODE_TYPE_VOTE","orig_text":"选项","rid":"51"}]},
              "major":{"opus":{"pics":[{"url":"https://example.org/1"},{"url":"https://example.org/2"}]}}
            }}}
        """) as JsonObject)
        val actions = mutableListOf<BrowseAction>()
        val editor = vm(object : BrowseDataSource {
            override val capabilities = setOf("publishDynamic")
            override suspend fun load(request: BrowseRequest) = error("无需加载")
            override suspend fun perform(action: BrowseAction): BrowseActionResult {
                actions += action
                error("发布失败")
            }
        }, post.dynamicEditArgs(false), "dynamicEditor")
        val body = checkNotNull(editor.originalBody).insert("作者", range = androidx.compose.ui.text.TextRange(0, 2))
        repeat(2) {
            editor.publishDynamic(body, listOf(1), emptyMap())
            advanceUntilIdle()
            assertFalse(editor.state.value.busy)
            assertNull(editor.navigation.value)
        }
        assertEquals(2, actions.size)
        assertEquals(actions.first(), actions.last())
        val action = actions.first()
        assertEquals("作者选项", action.values["text"])
        assertEquals(listOf(1L, 4L, 1L), action.dynamicContents.map { it.number("type") })
        assertEquals(listOf("", "51", ""), action.dynamicContents.map { it.str("biz_id") })
        assertEquals("https://example.org/2", editPictures(action.values["editPics"]).single().str("img_src"))
    }

    @Test fun clearedEditorIgnoresLateEditResultsButReopeningTheSamePostCanStillReturn() = runTest(dispatcher) {
        val args = mapOf("id" to "52", "text" to "正文")
        val back = "back" to mapOf("editedDynamicId" to "52")
        val delivered = mutableListOf<String>()
        val source = object : BrowseDataSource {
            override val capabilities = setOf("publishDynamic")
            override suspend fun load(request: BrowseRequest) = error("无需加载")
            override suspend fun perform(action: BrowseAction): BrowseActionResult {
                withContext(NonCancellable) { delay(100) }
                val text = action.values.getValue("text")
                delivered += text
                if (text == "旧失败") error("发布失败")
                return BrowseActionResult("发布成功", refresh = false, navigation = back)
            }
        }
        fun submit(text: String) = vm(source, args, "dynamicEditor").also {
            it.publishDynamic(ReplyDraft().insert(text), emptyList(), emptyMap())
        }
        val first = submit("旧成功")
        runCurrent()
        store.clear()
        val second = submit("旧失败")
        runCurrent()
        store.clear()
        val current = submit("新编辑")
        advanceUntilIdle()

        assertEquals(listOf("旧成功", "旧失败", "新编辑"), delivered)
        for (old in listOf(first, second)) {
            assertNull(old.navigation.value)
            assertNull(old.state.value.notice)
        }
        assertEquals(back, current.navigation.value)
        assertEquals("发布成功", current.state.value.notice)
    }

    @Test fun voteCannotRefreshOverSubmissionAndRetriesOnlyFailedRequests() = runTest(dispatcher) {
        val header = BrowseItem("55", "投票", kind = BrowseKind.Vote, raw = JsonObject(mapOf(
            "end_time" to JsonPrimitive(4_102_444_800L), "choice_cnt" to JsonPrimitive(1),
        )))
        val page = BrowsePage(listOf(BrowseItem("0", "甲"), BrowseItem("1", "乙")), header = header)
        val voted = header.copy(raw = JsonObject(header.raw + ("my_votes" to JsonArray(listOf(JsonPrimitive(1))))))
        val requests = mutableListOf<String>()
        val followees = mutableListOf<Pair<String, String?>>()
        val model = vm(object : BrowseDataSource {
            override val capabilities = setOf("vote")
            override suspend fun loadSection(id: String, request: BrowseRequest): BrowseSection {
                followees += id to request.arguments["id"]
                error("关注者读取失败")
            }
            override suspend fun load(request: BrowseRequest): BrowsePage {
                requests += "GET"
                delay(100)
                if (requests.size == 1) error("读取失败")
                return page
            }
            override suspend fun perform(action: BrowseAction): BrowseActionResult {
                requests += "POST " + action.values["votes"]
                delay(100)
                if (requests.size == 3) error("提交失败")
                return BrowseActionResult("投票成功", refresh = false, voteResult = page.copy(header = voted))
            }
        }, mapOf("id" to "55"), route = "vote")
        fun submit(ids: String = "1") = model.perform("vote", values = mapOf("votes" to ids))
        advanceUntilIdle()
        assertEquals("读取失败", model.state.value.error)
        assertTrue(followees.isEmpty())
        model.retry()
        runCurrent()
        submit()
        model.refresh()
        advanceUntilIdle()
        assertEquals(listOf("GET", "GET"), requests)
        model.refresh(clear = true)
        submit("2")
        submit("0,1")
        submit()
        runCurrent()
        assertTrue(model.state.value.busy)
        model.refresh()
        submit()
        advanceUntilIdle()
        assertEquals("提交失败", model.state.value.notice)
        assertFalse(model.state.value.busy)
        val retry = { submit() }
        retry()
        runCurrent()
        model.refresh(clear = true)
        advanceUntilIdle()
        assertEquals(voted, model.state.value.header)
        model.refresh()
        retry()
        assertFalse(model.state.value.busy)
        advanceUntilIdle()
        assertEquals(listOf("GET", "GET", "POST 1", "POST 1"), requests)
        assertEquals(listOf("followeeVotes" to "55"), followees)
        assertEquals(voted, model.state.value.header)
        assertFalse(model.state.value.busy)
        assertNull(model.state.value.notice)
    }

    @Test fun systemNoticesRetryTheSameCursorAndDeleteOnlyOneOccurrence() = runTest(dispatcher) {
        val duplicate = BrowseItem("11", "甲", kind = BrowseKind.Message)
        val other = duplicate.copy(id = "22", title = "乙")
        val cursors = mutableListOf<String?>()
        val removed = mutableListOf<BrowseItem>()
        val model = vm(object : BrowseDataSource {
            override val capabilities = setOf("deleteSystemNotice")
            override suspend fun load(request: BrowseRequest): BrowsePage {
                cursors += request.cursor["cursor"]
                if (cursors.size == 2 || cursors.size == 5) error("网络错误")
                return if (request.page == 1) BrowsePage(listOf(duplicate, other), mapOf("cursor" to "400"),
                    hasMore = true, retainDuplicates = true)
                else BrowsePage(listOf(duplicate), mapOf("cursor" to "300"), retainDuplicates = true)
            }
            override suspend fun perform(action: BrowseAction): BrowseActionResult {
                removed += requireNotNull(action.item)
                return BrowseActionResult("删除成功", refresh = false)
            }
        }, mapOf("type" to "sys"), route = "message")
        advanceUntilIdle()
        model.loadMore()
        advanceUntilIdle()
        assertNull(model.state.value.error)
        assertFalse(model.state.value.loadingMore)
        assertEquals(listOf("甲", "乙"), model.state.value.items.map { it.title })
        model.loadMore()
        advanceUntilIdle()
        assertEquals(listOf(null, "400", "400"), cursors)
        val rows = model.state.value.items
        assertEquals(listOf("甲", "乙", "甲"), rows.map { it.title })
        assertNotEquals(rows.first().rowId, rows.last().rowId)
        model.perform("deleteSystemNotice", rows.last())
        advanceUntilIdle()
        assertEquals(rows.take(2), model.state.value.items)
        model.refresh()
        advanceUntilIdle()
        model.perform("deleteSystemNotice", rows.first())
        advanceUntilIdle()
        assertEquals(listOf(rows.last()), removed)
        assertEquals(listOf(null, "400", "400", null), cursors)
        assertEquals(listOf("甲", "乙"), model.state.value.items.map { it.title })
        model.refresh()
        advanceUntilIdle()
        assertEquals("网络错误", model.state.value.error)
        assertTrue(model.state.value.items.isEmpty())
        model.retry()
        advanceUntilIdle()
        assertEquals(listOf(null, "400", "400", null, null, null), cursors)
        assertEquals(listOf("甲", "乙"), model.state.value.items.map { it.title })
    }

    private fun threadSource(count: Int?, calls: MutableList<Int>, failOnce: Boolean = false) =
        object : BrowseDataSource {
            override suspend fun load(request: BrowseRequest): BrowsePage {
                calls += request.page
                if (failOnce && calls.size == 2) error("稍后重试")
                val rows = buildList {
                    if (request.page == 1) add(BrowseItem("10", "根", kind = BrowseKind.Reply, arguments = request.arguments))
                    add(BrowseItem((10 + request.page).toString(), "子", kind = BrowseKind.Reply, arguments = request.arguments))
                }
                return BrowsePage(rows, totalResults = count, hasMore = request.page < 3)
            }
        }

    @Test fun historyDeleteUsesBusinessAndKidAndKeepsTheCursorWithoutRefetching() = runTest(dispatcher) {
        val rows = listOf("archive", "live", "article").map { business ->
            BrowseItem("${business}_123", business, arguments = mapOf("business" to business, "kid" to "55"))
        }
        val cursor = mapOf("max" to "123", "view_at" to "77")
        val requests = mutableListOf<BrowseRequest>()
        var reject = true
        val model = vm(object : BrowseDataSource {
            override val capabilities = setOf("removeHistory")
            override suspend fun load(request: BrowseRequest): BrowsePage {
                requests += request
                if (requests.size > 1) error("网络错误")
                return BrowsePage(rows, cursor = cursor, hasMore = true)
            }
            override suspend fun perform(action: BrowseAction): BrowseActionResult {
                if (reject) error("拒绝")
                return BrowseActionResult("已删除", refresh = false)
            }
        }, route = "history")
        advanceUntilIdle()
        model.perform("removeHistory", rows[1])
        advanceUntilIdle()
        assertEquals("拒绝", model.state.value.notice)
        assertEquals(rows, model.state.value.items)
        assertEquals(cursor, model.state.value.cursor)
        reject = false
        model.perform("removeHistory", rows[1])
        advanceUntilIdle()
        assertEquals(1, requests.size)
        assertEquals(listOf(rows.first(), rows.last()), model.state.value.items)
        model.loadMore()
        advanceUntilIdle()
        assertEquals(cursor, requests.last().cursor)
        assertEquals(2, requests.last().page)
        assertEquals("网络错误", model.state.value.error)
        model.retry()
        advanceUntilIdle()
        assertEquals(requests[1], requests[2])
        assertEquals(listOf(rows.first(), rows.last()), model.state.value.items)
    }

    @Test fun removeViewedHistoryKeepsDuplicateRowsInOrderAndRetriesOnlyAfterFailure() = runTest(dispatcher) {
        val watched = BrowseItem("a", "视频", raw = JsonObject(mapOf("progress" to JsonPrimitive(-1))))
        val partial = watched.copy(raw = JsonObject(mapOf("progress" to JsonPrimitive(3))))
        val calls = mutableListOf<List<Long>>()
        val model = vm(object : BrowseDataSource {
            override val capabilities = setOf("removeViewedHistory")
            override suspend fun load(request: BrowseRequest) = BrowsePage(
                listOf(watched, partial, watched), hasMore = false, retainDuplicates = true)
            override suspend fun perform(action: BrowseAction): BrowseActionResult {
                calls += action.historyRows.map { requireNotNull(it.rowId) }
                if (calls.size == 1) error("删除失败")
                return BrowseActionResult("已删除", refresh = false)
            }
        }, route = "history")
        advanceUntilIdle()
        val rows = model.state.value.items
        model.perform("removeViewedHistory")
        advanceUntilIdle()
        assertEquals(rows, model.state.value.items)
        assertEquals("删除失败", model.state.value.notice)
        model.perform("removeViewedHistory")
        advanceUntilIdle()
        assertEquals(listOf(rows[1]), model.state.value.items)
        model.perform("removeViewedHistory")
        advanceUntilIdle()
        assertEquals("无已看记录", model.state.value.notice)
        assertEquals(List(2) { listOf(1L, 3L) }, calls)
    }

    @Test fun historyRemovesOnlyTheTappedDuplicateWhileTheNextPageArrives() = runTest(dispatcher) {
        val a = BrowseItem("archive_11", "A", arguments = mapOf("kid" to "1"))
        val b = a.copy(title = "B", arguments = mapOf("kid" to "2"))
        val calls = mutableListOf<Int>()
        val model = vm(object : BrowseDataSource {
            override val capabilities = setOf("removeHistory")
            override suspend fun load(request: BrowseRequest): BrowsePage {
                calls += request.page
                if (request.page == 2) delay(100)
                return BrowsePage(if (request.page == 1) listOf(a, b, a) else listOf(b),
                    hasMore = request.page == 1, retainDuplicates = true)
            }
            override suspend fun perform(action: BrowseAction): BrowseActionResult {
                assertEquals("1", action.item?.arguments?.get("kid"))
                return BrowseActionResult("已删除", refresh = false)
            }
        }, route = "history")
        advanceUntilIdle()
        val rows = model.state.value.items
        assertNotEquals(rows.first(), rows.last())
        model.loadMore()
        model.perform("removeHistory", rows.last())
        runCurrent()
        assertEquals(rows.take(2), model.state.value.items)
        assertTrue(model.state.value.loadingMore)
        advanceUntilIdle()
        assertEquals(listOf("A", "B", "B"), model.state.value.items.map { it.title })
        assertEquals(listOf(1, 2), calls)
    }

    @Test fun historyReloadsAfterRemovingTheLastRowUnlessItsNextPageIsArriving() = runTest(dispatcher) {
        for (paging in listOf(false, true)) {
            val pages = mutableListOf<Int>()
            val model = vm(object : BrowseDataSource {
                override val capabilities = setOf("removeHistory")
                override suspend fun load(request: BrowseRequest): BrowsePage {
                    pages += request.page
                    if (pages.size == 1) return BrowsePage(listOf(BrowseItem("11", "甲")),
                        cursor = mapOf("max" to "11"), hasMore = true, retainDuplicates = true)
                    delay(100)
                    return BrowsePage(listOf(BrowseItem("22", "乙")), retainDuplicates = true)
                }
                override suspend fun perform(action: BrowseAction) = BrowseActionResult("已删除", refresh = false)
            }, route = "history")
            advanceUntilIdle()
            if (paging) model.loadMore()
            model.perform("removeHistory", model.state.value.items.single())
            runCurrent()
            assertTrue(model.state.value.items.isEmpty())
            assertEquals(paging, model.state.value.loadingMore)
            assertEquals(!paging, model.state.value.loading)
            advanceUntilIdle()
            assertEquals(listOf(1, if (paging) 2 else 1), pages)
            assertEquals("乙", model.state.value.items.single().title)
            assertFalse(model.state.value.hasMore)
        }
    }

    @Test fun lateHistoryDeleteCannotCancelARefreshOrAChangedCategory() = runTest(dispatcher) {
        for (switch in listOf(false, true)) {
            val row = BrowseItem("archive_11", "same")
            var loads = 0
            val model = vm(object : BrowseDataSource {
                override val capabilities = setOf("removeHistory")
                override suspend fun load(request: BrowseRequest): BrowsePage {
                    if (++loads > 1) delay(200)
                    return BrowsePage(listOf(row), retainDuplicates = true)
                }
                override suspend fun perform(action: BrowseAction): BrowseActionResult {
                    delay(100)
                    return BrowseActionResult("已删除", refresh = false)
                }
            }, route = "history")
            advanceUntilIdle()
            val old = model.state.value.items.single()
            model.perform("removeHistory", old)
            runCurrent()
            if (switch) model.filters(mapOf("type" to "live")) else model.refresh()
            advanceUntilIdle()
            val current = model.state.value
            assertEquals(2, loads)
            assertEquals(row.title, current.items.single().title)
            assertNotEquals(old, current.items.single())
            assertFalse(current.busy || current.loading)
            assertNull(current.notice)
        }
    }

    @Test fun clearingHistoryRejectsAnOlderPageAndRetiresItsRetryCursor() = runTest(dispatcher) {
        var calls = 0
        val model = vm(object : BrowseDataSource {
            override val capabilities = setOf("clearHistory")
            override suspend fun load(request: BrowseRequest): BrowsePage {
                calls++
                if (calls == 2) error("加载失败")
                if (calls == 3) withContext(NonCancellable) { delay(100) }
                return BrowsePage(listOf(BrowseItem("old", "旧记录")), mapOf("max" to "1"), hasMore = true)
            }
            override suspend fun perform(action: BrowseAction) = BrowseActionResult("清空观看历史", refresh = false)
        }, args = mapOf("type" to "live"), route = "history")
        advanceUntilIdle()
        model.loadMore()
        advanceUntilIdle()
        model.retry()
        runCurrent()
        assertTrue(model.state.value.loadingMore)
        model.perform("clearHistory")
        advanceUntilIdle()
        val cleared = model.state.value
        assertEquals(3, calls)
        assertEquals("live", cleared.filters["type"])
        assertTrue(cleared.items.isEmpty() && cleared.cursor.isEmpty())
        assertFalse(cleared.loadingMore || cleared.hasMore || cleared.busy)
        assertNull(cleared.error)
        assertEquals("清空观看历史", cleared.notice)
    }

    @Test fun blacklistStopsAtTheCumulativeCountAcrossShortPages() = runTest(dispatcher) {
        val pages = mutableListOf<Int>()
        val model = vm(object : BrowseDataSource {
            override suspend fun load(request: BrowseRequest): BrowsePage {
                pages += request.page
                val ids = if (request.page == 1) listOf("1", "2") else listOf("3")
                return BrowsePage(ids.map { BrowseItem(it, it) }, totalResults = 3, hasMore = true)
            }
        }, route = "blacklist")
        advanceUntilIdle()
        assertTrue(model.state.value.hasMore)
        model.loadMore()
        advanceUntilIdle()
        assertEquals(listOf("1", "2", "3"), model.state.value.items.map { it.id })
        assertFalse(model.state.value.hasMore)
        model.loadMore()
        advanceUntilIdle()
        assertEquals(listOf(1, 2), pages)
    }

    @Test fun blacklistDecrementsTotalOnlyAfterSuccessfulRemovalAndIgnoresAnOldPage() = runTest(dispatcher) {
        val rows = listOf(BrowseItem("42", "甲"), BrowseItem("43", "乙"))
        var calls = 0
        var reject = true
        val model = vm(object : BrowseDataSource {
            override val capabilities = setOf("unblock")
            override suspend fun load(request: BrowseRequest): BrowsePage {
                calls++
                if (calls == 2) withContext(NonCancellable) { delay(100) }
                return BrowsePage(rows, totalResults = 30, hasMore = true)
            }
            override suspend fun perform(action: BrowseAction): BrowseActionResult {
                if (reject) error("拒绝")
                return BrowseActionResult("移除成功", refresh = false)
            }
        }, route = "blacklist")
        advanceUntilIdle()
        model.perform("unblock", rows.first())
        advanceUntilIdle()
        assertEquals(rows, model.state.value.items)
        assertEquals(30, model.state.value.totalResults)
        reject = false
        model.loadMore()
        runCurrent()
        model.perform("unblock", rows.first())
        advanceUntilIdle()
        assertEquals(2, calls)
        assertEquals(listOf(rows.last()), model.state.value.items)
        assertEquals(29, model.state.value.totalResults)
        assertFalse(model.state.value.loadingMore)
    }

    private fun blacklistPage(total: Int?, vararg mids: String) = BrowsePage(
        items = mids.map { BrowseItem(it, it, kind = BrowseKind.Member, arguments = mapOf("mid" to it)) },
        hasMore = mids.isNotEmpty(), retainDuplicates = true, advancePage = mids.isNotEmpty(), totalResults = total,
    )

    @Test fun blacklistLastRowRetriesTheFailedPageWithoutReplacingRows() = runTest(dispatcher) {
        val pages = mutableListOf<Int>()
        val model = vm(object : BrowseDataSource {
            override suspend fun load(request: BrowseRequest): BrowsePage {
                pages += request.page
                if (pages.size == 2) error("网络错误")
                return if (request.page == 1) blacklistPage(3, "11", "22") else blacklistPage(3, "33")
            }
        }, route = "blacklist")
        advanceUntilIdle()
        val first = model.state.value
        assertEquals(listOf("11", "22"), first.items.map { it.id })
        assertEquals(3, first.totalResults)
        model.loadMore()
        assertTrue(model.state.value.loadingMore)
        advanceUntilIdle()
        assertEquals(listOf(1, 2), pages)
        assertEquals(first, model.state.value)
        model.loadMore()
        advanceUntilIdle()
        assertEquals(listOf(1, 2, 2), pages)
        val loaded = model.state.value
        assertEquals(first.items, loaded.items.take(2))
        assertEquals(listOf("11", "22", "33"), loaded.items.map { it.id })
        assertEquals(3, loaded.totalResults)
        assertFalse(loaded.loadingMore || loaded.hasMore)
        assertNull(loaded.error)
    }

    @Test fun blacklistResumesTheInterruptedPageAfterUnblocking() = runTest(dispatcher) {
        val pages = mutableListOf<Int>()
        val model = vm(object : BrowseDataSource {
            override val capabilities = setOf("unblock")
            override suspend fun load(request: BrowseRequest): BrowsePage {
                pages += request.page
                if (request.page == 1) return blacklistPage(4, "11", "22")
                if (pages.size == 2) {
                    withContext(NonCancellable) { delay(100) }
                    return blacklistPage(4, "99")
                }
                return blacklistPage(3, "33", "44")
            }
            override suspend fun perform(action: BrowseAction) = BrowseActionResult("移除成功", refresh = false)
        }, route = "blacklist")
        advanceUntilIdle()
        val rows = model.state.value.items
        model.loadMore()
        runCurrent()
        assertTrue(model.state.value.loadingMore)
        model.perform("unblock", rows.first())
        advanceUntilIdle()
        val remaining = model.state.value
        assertEquals(listOf(1, 2), pages)
        assertEquals(listOf(rows.last()), remaining.items)
        assertEquals(3, remaining.totalResults)
        assertTrue(remaining.hasMore)
        assertFalse(remaining.busy || remaining.loadingMore)
        model.loadMore()
        advanceUntilIdle()
        assertEquals(listOf(1, 2, 2), pages)
        assertEquals(listOf("22", "33", "44"), model.state.value.items.map { it.id })
        assertEquals(3, model.state.value.totalResults)
        assertFalse(model.state.value.hasMore)
    }

    @Test fun blacklistUnblocksOnlyTheSelectedOccurrenceAcrossPages() = runTest(dispatcher) {
        val pages = mutableListOf<Int>()
        val removed = mutableListOf<BrowseItem>()
        val model = vm(object : BrowseDataSource {
            override val capabilities = setOf("unblock")
            override suspend fun load(request: BrowseRequest): BrowsePage {
                pages += request.page
                return when (request.page) {
                    1 -> blacklistPage(4, "11", "22")
                    2 -> blacklistPage(4, "11")
                    else -> blacklistPage(3, "33")
                }
            }
            override suspend fun perform(action: BrowseAction): BrowseActionResult {
                removed += requireNotNull(action.item)
                return BrowseActionResult("移除成功", refresh = false)
            }
        }, route = "blacklist")
        advanceUntilIdle()
        model.loadMore()
        advanceUntilIdle()
        val rows = model.state.value.items
        assertEquals(listOf("11", "22", "11"), rows.map { it.id })
        assertEquals(rows.first().copy(rowId = null), rows.last().copy(rowId = null))
        assertEquals(3, rows.map { requireNotNull(it.rowId) }.distinct().size)
        model.perform("unblock", rows.last())
        assertTrue(model.state.value.busy)
        assertEquals(rows, model.state.value.items)
        advanceUntilIdle()
        val remaining = model.state.value
        assertEquals(listOf(rows.last()), removed)
        assertEquals(rows.take(2), remaining.items)
        assertEquals(3, remaining.totalResults)
        assertFalse(remaining.busy)
        assertTrue(remaining.hasMore)
        assertEquals("移除成功", remaining.notice)
        assertEquals(listOf(1, 2), pages)
        model.loadMore()
        advanceUntilIdle()
        assertEquals(listOf(1, 2, 3), pages)
        assertEquals(listOf("11", "22", "33"), model.state.value.items.map { it.id })
        assertEquals(3, model.state.value.totalResults)
        assertFalse(model.state.value.hasMore)
    }

    @Test fun blacklistMissingSecondPageTotalClearsTheFirstPageLimit() = runTest(dispatcher) {
        val pages = mutableListOf<Int>()
        val model = vm(object : BrowseDataSource {
            override suspend fun load(request: BrowseRequest): BrowsePage {
                pages += request.page
                return when (request.page) {
                    1 -> blacklistPage(2, "11")
                    2 -> blacklistPage(null, "22")
                    else -> blacklistPage(3, "33")
                }
            }
        }, route = "blacklist")
        advanceUntilIdle()
        assertEquals(2, model.state.value.totalResults)
        model.loadMore()
        advanceUntilIdle()
        assertEquals(listOf("11", "22"), model.state.value.items.map { it.id })
        assertNull(model.state.value.totalResults)
        assertTrue(model.state.value.hasMore)
        model.loadMore()
        advanceUntilIdle()
        assertEquals(listOf(1, 2, 3), pages)
        assertEquals(listOf("11", "22", "33"), model.state.value.items.map { it.id })
        assertEquals(3, model.state.value.totalResults)
        assertFalse(model.state.value.hasMore)
    }

    @Test fun blacklistAppendsRepeatedNonemptyPagesUntilAnEmptyPage() = runTest(dispatcher) {
        val pages = mutableListOf<Int>()
        val model = vm(object : BrowseDataSource {
            override suspend fun load(request: BrowseRequest): BrowsePage {
                pages += request.page
                return if (request.page < 4) blacklistPage(null, "11", "22") else blacklistPage(null)
            }
        }, route = "blacklist")
        advanceUntilIdle()
        repeat(2) {
            model.loadMore()
            advanceUntilIdle()
        }
        val rows = model.state.value.items
        assertEquals(listOf("11", "22", "11", "22", "11", "22"), rows.map { it.id })
        assertEquals(6, rows.map { requireNotNull(it.rowId) }.distinct().size)
        assertTrue(model.state.value.hasMore)
        model.loadMore()
        advanceUntilIdle()
        val end = model.state.value
        assertEquals(rows, end.items)
        assertNull(end.totalResults)
        assertNull(end.error)
        assertFalse(end.hasMore || end.loadingMore)
        model.loadMore()
        advanceUntilIdle()
        assertEquals(listOf(1, 2, 3, 4), pages)
    }

    @Test fun trendingRanksStayWithTheVisibleWordsUntilRefreshReplacesThem() = runTest(dispatcher) {
        fun word(value: String) = JsonObject(mapOf("keyword" to JsonPrimitive(value)))
        val data = JsonObject(mapOf(
            "top_list" to JsonArray(listOf(word("置顶甲"), word("置顶乙"))),
            "list" to JsonArray(listOf(word("第一"), word("第二"))),
        ))
        var response = data
        val model = vm(object : BrowseDataSource {
            override suspend fun load(request: BrowseRequest) = searchKeywords(response, full = true)
        }, route = "searchTrending")
        advanceUntilIdle()
        val original = model.state.value.items
        assertEquals(listOf(null, null, 1, 2), original.map { it.metadata.trendingRank })
        assertEquals("置顶乙", original[1].arguments["keyword"])
        response = JsonObject(mapOf("list" to JsonArray(listOf(word("置顶乙")))))
        model.refresh()
        assertTrue(model.state.value.loading)
        assertEquals(original, model.state.value.items)
        advanceUntilIdle()
        assertEquals(1, model.state.value.items.single().metadata.trendingRank)
        assertEquals(listOf("第一", "第二"), searchKeywords(data, full = false).items.map { it.id })
    }

    @Test fun failedFolderAppendPreservesGridAndRetriesSamePage() = runTest(dispatcher) {
        val pages = mutableListOf<Int>()
        val vm = vm(object : BrowseDataSource {
            override suspend fun load(request: BrowseRequest): BrowsePage {
                pages += request.page
                if (pages.size == 2) error("加载失败")
                val id = request.page.toString()
                return BrowsePage(listOf(BrowseItem(id, id, kind = BrowseKind.Folder)), hasMore = request.page == 1)
            }
        }, route = "favorite")
        advanceUntilIdle()
        vm.loadMore()
        advanceUntilIdle()
        assertEquals("1", vm.state.value.items.single().id)
        assertNull(vm.state.value.error)
        assertFalse(vm.state.value.loadingMore)
        vm.loadMore()
        advanceUntilIdle()
        assertEquals(listOf(1, 2, 2), pages)
        assertEquals(listOf("1", "2"), vm.state.value.items.map { it.id })
    }

    @Test fun savedFavoriteFolderIsInsertedAfterDefaultWithoutReloading() = runTest(dispatcher) {
        val default = BrowseItem("1", "默认收藏夹", kind = BrowseKind.Folder)
        val existing = BrowseItem("2", "已有收藏夹", kind = BrowseKind.Folder)
        var loads = 0
        val source = object : BrowseDataSource {
            override suspend fun load(request: BrowseRequest): BrowsePage {
                loads++
                return BrowsePage(listOf(default, existing), totalResults = 2)
            }
        }
        val model = vm(source, route = "favorite")
        val saved = mapOf("folder" to """{"id":3,"title":"新收藏夹","media_count":0}""")
        assertTrue(model.state.value.loading)
        assertFalse(model.applyFavoriteFolderResult(saved))
        runCurrent()
        assertTrue(model.applyFavoriteFolderResult(saved))
        assertTrue(model.applyFavoriteFolderResult(saved))
        assertEquals(listOf("默认收藏夹", "新收藏夹", "已有收藏夹"), model.state.value.items.map { it.title })
        assertEquals(0L, model.state.value.items[1].raw.number("media_count"))
        assertEquals(3, model.state.value.totalResults)
        repeat(2) { assertTrue(model.applyFavoriteFolderResult(mapOf("deletedFolderId" to "3"))) }
        assertEquals(listOf(default, existing), model.state.value.items)
        assertEquals(2, model.state.value.totalResults)
        assertEquals(1, loads)
    }

    @Test fun savedFavoriteDetailsUpdateOnlyTheMatchingOwnedHeader() = runTest(dispatcher) {
        val header = BrowseItem("7", "旧名称", metadata = BrowseCardMetadata(ownerMid = 42L))
        val video = BrowseItem("9", "视频")
        val source = object : BrowseDataSource {
            override suspend fun load(request: BrowseRequest) = BrowsePage(listOf(video), header = header)
        }
        val model = vm(source, route = "favoriteFolder")
        runCurrent()
        model.applyFavoriteFolderResult(mapOf("folder" to """{"id":8,"title":"无关收藏夹"}"""))
        assertEquals(header, model.state.value.header)
        model.applyFavoriteFolderResult(mapOf("folder" to """{"id":7,"title":"新名称","intro":"新简介","cover":"","attr":1,"media_count":17}"""))
        assertEquals("新名称", model.state.value.header?.title)
        assertEquals("新简介", model.state.value.header?.content)
        assertEquals("共17条视频 · 私密", model.state.value.header?.subtitle)
        assertEquals(17, model.state.value.totalResults)
        assertEquals(1L, model.state.value.header?.raw?.number("attr"))
        assertEquals(listOf(video), model.state.value.items)
    }

    @Test fun folderFavoriteSurvivesPagingAndFailedUnfavorite() = runTest(dispatcher) {
        val folder = BrowseItem("7", "收藏夹", raw = JsonObject(mapOf("fav_state" to JsonPrimitive(0))))
        val source = object : BrowseDataSource {
            override val capabilities = setOf("toggleFolderFavorite")
            override suspend fun load(request: BrowseRequest) = BrowsePage(
                listOf(BrowseItem(request.page.toString(), "视频")), header = folder, hasMore = request.page == 1)
            override suspend fun perform(action: BrowseAction): BrowseActionResult {
                if (action.item?.raw?.number("fav_state") == 1L) error("取消失败")
                return BrowseActionResult("收藏成功", refresh = false)
            }
        }
        val model = vm(source, route = "favoriteFolder")
        runCurrent()
        model.perform("toggleFolderFavorite", model.state.value.header)
        runCurrent()
        model.loadMore()
        runCurrent()
        assertEquals(2, model.state.value.items.size)
        model.perform("toggleFolderFavorite", model.state.value.header)
        runCurrent()
        assertEquals("取消失败", model.state.value.notice)
        assertEquals(1L, model.state.value.header?.raw?.number("fav_state"))
    }

    @Test fun cleanFolderWaitsForTheServerBeforeReloading() = runTest(dispatcher) {
        var loads = 0
        val source = object : BrowseDataSource {
            override val capabilities = setOf("cleanFolder")
            override suspend fun load(request: BrowseRequest): BrowsePage {
                loads++
                return BrowsePage(emptyList(), header = BrowseItem("7", "收藏夹"))
            }
            override suspend fun perform(action: BrowseAction) = BrowseActionResult("清除成功")
        }
        val model = vm(source, route = "favoriteFolder")
        runCurrent()
        model.perform("cleanFolder", model.state.value.header)
        advanceTimeBy(200)
        assertEquals(1, loads)
        assertEquals("清除成功", model.state.value.notice)
        runCurrent()
        assertEquals(2, loads)
    }

    @Test fun dynamicRemovalKeepsOtherRowsAndIgnoresAResultAfterReload() = runTest(dispatcher) {
        val post = BrowseItem("1", "动态", kind = BrowseKind.Dynamic, raw = JsonObject(mapOf(
            "modules" to JsonObject(mapOf("module_author" to JsonObject(mapOf("mid" to JsonPrimitive(42)))))
        )))
        val rows = listOf(post, post.copy(id = "2"), post.copy(subtitle = "置顶"))
        var loads = 0
        var writes = 0
        val source = object : BrowseDataSource {
            override val capabilities = setOf("deleteDynamic")
            override suspend fun load(request: BrowseRequest): BrowsePage {
                loads++
                return BrowsePage(rows)
            }
            override suspend fun perform(action: BrowseAction): BrowseActionResult {
                if (++writes == 1) error("失败")
                delay(100)
                return BrowseActionResult("删除成功", refresh = false)
            }
        }
        val page = vm(source, route = "memberDynamics")
        runCurrent()
        val loaded = page.state.value.items
        assertEquals(rows, loaded.map { it.copy(rowId = null) })
        assertEquals(rows.size, loaded.mapNotNull { it.rowId }.distinct().size)
        val selected = loaded.first()
        page.perform("deleteDynamic", selected.copy(id = "3"))
        page.perform("deleteDynamic", selected.copy())
        assertFalse(page.state.value.busy)
        page.perform("deleteDynamic", selected)
        advanceUntilIdle()
        assertEquals(loaded, page.state.value.items)
        assertEquals("失败", page.state.value.notice)
        page.perform("deleteDynamic", selected)
        advanceUntilIdle()
        assertEquals(listOf(loaded[1]), page.state.value.items)
        assertEquals(1, loads)
        page.perform("deleteDynamic", page.state.value.items.single())
        runCurrent()
        page.refresh()
        runCurrent()
        val reloaded = page.state.value.items
        assertEquals(rows, reloaded.map { it.copy(rowId = null) })
        assertTrue(reloaded.none { row -> loaded.any { it.rowId == row.rowId } })
        advanceUntilIdle()
        assertEquals(3, writes)
        assertEquals(reloaded, page.state.value.items)
        assertFalse(page.state.value.busy)
    }

    @Test fun unfoldingRequiresTheCurrentGroupAndNeverRevealsAnUnrelatedHiddenPost() = runTest(dispatcher) {
        val parent = BrowseParsers.dynamic(kotlinx.serialization.json.Json.parseToJsonElement(
            """{"id_str":"1","modules":{"module_fold":{"ids":["2","3"]}}}""") as JsonObject)
        fun hidden(id: String) = BrowseItem(id, "隐藏", kind = BrowseKind.Dynamic,
            raw = JsonObject(mapOf("visible" to JsonPrimitive(false))))
        var rows = listOf(parent, hidden("2"), hidden("4"))
        val page = vm(object : BrowseDataSource {
            override suspend fun load(request: BrowseRequest) = BrowsePage(rows, mapOf("offset" to "next"), true)
        }, route = "dynamic")
        runCurrent()
        val stale = page.state.value.items.first()
        page.unfoldDynamic(stale)
        assertTrue(page.state.value.items.drop(1).all { it.hiddenDynamic })
        rows = listOf(parent, hidden("2"), hidden("3"), hidden("4"))
        page.refresh()
        runCurrent()
        val before = page.state.value.items
        page.unfoldDynamic(stale)
        assertSame(before, page.state.value.items)
        page.unfoldDynamic(before.first())
        val after = page.state.value
        assertNull(after.items.first().raw.at("modules", "module_fold"))
        assertEquals(listOf(false, false, false, true), after.items.map { it.hiddenDynamic })
        assertEquals(before.map { it.rowId }, after.items.map { it.rowId })
        assertTrue(before.drop(1).all { it.hiddenDynamic })
        assertEquals("next", after.cursor["offset"])
    }

    @Test fun temporaryBlockRemovesJustTheTappedFeedRowAndLeavesTheUpTabIntact() = runTest(dispatcher) {
        val filters = DynamicFeedFilters(MutableStateFlow(AppPreferences()))
        val raw = kotlinx.serialization.json.Json.parseToJsonElement("""{"modules":{"module_author":{"mid":42}}}""") as JsonObject
        val post = BrowseItem("1", "作者", kind = BrowseKind.Dynamic, raw = raw)
        val source = object : BrowseDataSource {
            override suspend fun load(request: BrowseRequest) = BrowsePage(listOf(post, post))
        }
        val model = vm(source, route = "dynamic")
        advanceUntilIdle()
        val first = model.state.value.items.first()
        model.temporarilyBlockDynamic(post, filters)
        assertEquals(2, model.state.value.items.size)
        model.temporarilyBlockDynamic(model.state.value.items.last(), filters)
        assertSame(first, model.state.value.items.single())
        assertEquals("已临时屏蔽作者(42)，重启恢复", model.state.value.notice)
        assertTrue(filters.visible(listOf(raw), "video").isEmpty())
        val up = vm(source, mapOf("type" to "up"), "dynamic")
        advanceUntilIdle()
        up.temporarilyBlockDynamic(up.state.value.items.first(), filters)
        assertEquals(2, up.state.value.items.size)
        assertEquals(listOf(raw), DynamicFeedFilters(MutableStateFlow(AppPreferences())).visible(listOf(raw), "all"))
    }

    @Test fun aRepostAndPendingLikeUpdateOnlyTheirRowAndIgnoreItsReplacement() = runTest(dispatcher) {
        val post = BrowseParsers.dynamic(kotlinx.serialization.json.Json.parseToJsonElement("""
            {"id_str":"52","modules":{"module_stat":{"forward":{"count":3}}}}
        """) as JsonObject)
        val page = vm(object : BrowseDataSource {
            override val capabilities = setOf("likeDynamic")
            override suspend fun load(request: BrowseRequest) = BrowsePage(listOf(post, post), retainDuplicates = true)
            override suspend fun perform(action: BrowseAction): BrowseActionResult {
                delay(100)
                return BrowseActionResult("成功", refresh = false)
            }
        }, route = "dynamic")
        fun counts() = page.state.value.items.map { it.raw.textAt("modules", "module_stat", "forward", "count") }
        runCurrent()
        val tapped = page.state.value.items.last()
        page.perform("likeDynamic", tapped)
        runCurrent()
        page.reposted(tapped)
        advanceUntilIdle()
        assertEquals(listOf("3", "4"), counts())
        assertEquals(true, page.state.value.items.last().dynamicLike.flag("status"))
        page.reposted(tapped)
        assertEquals(listOf("3", "5"), counts())
        page.refresh()
        advanceUntilIdle()
        page.reposted(tapped)
        assertEquals(listOf("3", "3"), counts())
    }

    @Test fun dynamicLikesUpdateOnlyTheTappedOccurrenceAndIgnoreErrorsAndStaleResults() = runTest(dispatcher) {
        val post = BrowseItem("100", "动态", kind = BrowseKind.Dynamic)
        val cursor = mapOf("offset" to "next")
        var loads = 0
        var writes = 0
        val source = object : BrowseDataSource {
            override val capabilities = setOf("likeDynamic")
            override suspend fun load(request: BrowseRequest): BrowsePage {
                loads++
                return BrowsePage(listOf(post, post), cursor, hasMore = true)
            }
            override suspend fun perform(action: BrowseAction): BrowseActionResult {
                assertEquals(42L, action.currentMid)
                writes++
                delay(100)
                if (writes == 2) error("失败")
                return BrowseActionResult("成功", refresh = false)
            }
        }
        val page = vm(source, route = "dynamic")
        runCurrent()
        val (first, second) = page.state.value.items
        page.perform("likeDynamic", second)
        page.perform("likeDynamic", second)
        advanceUntilIdle()
        val liked = page.state.value.items.last()
        assertEquals(1, writes)
        assertEquals(1, loads)
        assertSame(first, page.state.value.items.first())
        assertEquals(second.rowId, liked.rowId)
        assertEquals(true, liked.dynamicLike.flag("status"))
        assertEquals(1L, liked.dynamicLike.number("count"))
        assertEquals(cursor, page.state.value.cursor)
        page.perform("likeDynamic", second)
        page.perform("likeDynamic", liked)
        advanceUntilIdle()
        assertEquals("失败", page.state.value.notice)
        assertSame(liked, page.state.value.items.last())
        page.perform("likeDynamic", liked)
        advanceUntilIdle()
        val unliked = page.state.value.items.last()
        assertEquals(false, unliked.dynamicLike.flag("status"))
        assertEquals(0L, unliked.dynamicLike.number("count"))
        page.perform("likeDynamic", unliked)
        runCurrent()
        page.refresh()
        advanceUntilIdle()
        assertEquals(4, writes)
        assertEquals(2, loads)
        assertTrue(page.state.value.items.all { it.dynamicLike.isEmpty() })
        assertFalse(page.state.value.busy)
        assertNull(page.state.value.notice)
    }

    @Test fun feedDeletionKeepsTheOtherIdenticalRowAndTheNextPageCursor() = runTest(dispatcher) {
        val post = BrowseItem("1", "动态", kind = BrowseKind.Dynamic, raw = JsonObject(mapOf(
            "modules" to JsonObject(mapOf(
                "module_author" to JsonObject(mapOf("mid" to JsonPrimitive(42))),
                "module_stat" to JsonObject(mapOf("forward" to JsonObject(emptyMap()))),
            ))
        )))
        val rows = listOf(post, post.copy(id = "2"), post)
        val cursor = mapOf("offset" to "next")
        val source = object : BrowseDataSource {
            override val capabilities = setOf("deleteDynamic")
            override suspend fun load(request: BrowseRequest): BrowsePage {
                if (request.page == 1) return BrowsePage(rows, cursor, hasMore = true)
                assertEquals(cursor, request.cursor)
                return BrowsePage(listOf(post.copy(id = "3")), retainDuplicates = true)
            }
            override suspend fun perform(action: BrowseAction): BrowseActionResult {
                delay(100)
                return BrowseActionResult("删除成功", refresh = false)
            }
        }
        val page = vm(source, route = "dynamic")
        runCurrent()
        val selected = page.state.value.items.last()
        val posted = post.copy(title = "新动态")
        page.insertPublishedDynamic(42L, posted)
        page.perform("deleteDynamic", selected)
        runCurrent()
        page.reposted(selected)
        assertEquals("1", page.state.value.items.last().raw.textAt("modules", "module_stat", "forward", "count"))
        advanceUntilIdle()
        assertEquals(listOf(posted) + rows.take(2), page.state.value.items.map { it.copy(rowId = null) })
        page.loadMore()
        advanceUntilIdle()
        assertEquals(listOf("1", "1", "2", "3"), page.state.value.items.map { it.id })
    }

    @Test fun publicationAfterFailedFeedRefreshDoesNotRestoreOldRowsOrTheirCursor() = runTest(dispatcher) {
        var reads = 0
        val page = vm(object : BrowseDataSource {
            override suspend fun load(request: BrowseRequest): BrowsePage {
                if (++reads == 4) {
                    assertEquals(1, request.page)
                    assertTrue(request.cursor.isEmpty())
                    return BrowsePage(listOf(BrowseItem("after", "重新加载")))
                }
                if (reads > 1) error("加载失败")
                return BrowsePage(listOf(BrowseItem("old", "旧动态")), mapOf("offset" to "next"), true)
            }
        }, route = "dynamic")
        runCurrent()
        page.loadMore()
        runCurrent()
        assertNull(page.state.value.error)
        assertEquals("old", page.state.value.items.single().id)
        assertEquals("next", page.state.value.cursor["offset"])
        page.refresh()
        page.insertPublishedDynamic(42L, BrowseItem("during", "刷新中"))
        assertEquals(listOf("during", "old"), page.state.value.items.map { it.id })
        runCurrent()
        assertEquals("加载失败", page.state.value.error)
        val posted = BrowseItem("new", "新动态")
        page.insertPublishedDynamic(42L, posted)
        assertEquals(posted, page.state.value.items.single().copy(rowId = null))
        assertNull(page.state.value.error)
        assertTrue(page.state.value.hasMore)
        assertTrue(page.state.value.cursor.isEmpty())
        page.loadMore()
        runCurrent()
        assertEquals(listOf("new", "after"), page.state.value.items.map { it.id })
    }

    @Test fun publishedDynamicsOnlyEnterTheAllTabAndKeepRepeatedRowsThroughPaging() = runTest(dispatcher) {
        val cursor = mapOf("offset" to "next")
        val older = BrowseItem("2", "旧标题")
        val source = object : BrowseDataSource {
            override suspend fun load(request: BrowseRequest): BrowsePage {
                if (request.page == 1) return BrowsePage(listOf(older, BrowseItem("1", "之前的动态")),
                    cursor, hasMore = true, retainDuplicates = true)
                assertEquals(cursor, request.cursor)
                return BrowsePage(listOf(older), retainDuplicates = true)
            }
        }
        val model = vm(source, route = "dynamic")
        val posted = BrowseItem("2", "新标题")
        model.insertPublishedDynamic(42L, posted)
        assertEquals("新标题", model.state.value.items.single().title)
        runCurrent()
        model.filters(mapOf("type" to "video"))
        runCurrent()
        model.insertPublishedDynamic(42L, posted)
        assertEquals(2, model.state.value.items.size)
        model.filters(mapOf("type" to "all"))
        runCurrent()
        model.insertPublishedDynamic(43L, posted)
        assertEquals(2, model.state.value.items.size)
        val previous = model.state.value.items
        model.insertPublishedDynamic(42L, posted)
        assertEquals(previous, model.state.value.items.drop(1))
        assertEquals(listOf("新标题", "旧标题", "之前的动态"), model.state.value.items.map { it.title })
        model.loadMore()
        advanceUntilIdle()
        assertEquals(listOf("新标题", "旧标题", "之前的动态", "旧标题"), model.state.value.items.map { it.title })
        assertEquals(4, model.state.value.items.map { requireNotNull(it.rowId) }.distinct().size)
    }

    @Test fun folderWritesDoNotRaceRefreshAndItemsWithTheSameIdKeepDistinctTypes() = runTest(dispatcher) {
        val folder = BrowseItem("7", "收藏夹", kind = BrowseKind.Text, metadata = BrowseCardMetadata(ownerMid = 42L),
            raw = JsonObject(mapOf("media_count" to JsonPrimitive(2), "attr" to JsonPrimitive(2))))
        val source = object : BrowseDataSource {
            override val capabilities = setOf("removeFavorite")
            override suspend fun load(request: BrowseRequest): BrowsePage {
                val type = if (request.page == 1) 2 else 12
                val item = BrowseItem("41", "内容", raw = JsonObject(mapOf(
                    "id" to JsonPrimitive(41), "type" to JsonPrimitive(type))))
                return BrowsePage(listOf(item), header = folder, hasMore = type == 2, totalResults = 2)
            }
            override suspend fun perform(action: BrowseAction): BrowseActionResult {
                delay(100)
                return BrowseActionResult("取消收藏", refresh = false)
            }
        }
        val model = vm(source, mapOf("id" to "7"), "favoriteFolder")
        runCurrent()
        model.loadMore()
        runCurrent()
        assertEquals(2, model.state.value.items.size)
        model.perform("removeFavorite", model.state.value.items.first())
        model.refresh()
        assertFalse(model.state.value.loading)
        advanceUntilIdle()
        assertEquals(12L, model.state.value.items.single().raw.number("type"))
        assertEquals(1L, model.state.value.header?.raw?.number("media_count"))
    }

    @Test fun bulkThreadConfirmsFiveRemainingPagesAndUnknownTotals() = runTest(dispatcher) {
        for (count in listOf(101, null)) {
            val calls = mutableListOf<Int>()
            val model = vm(threadSource(count, calls), mapOf("root" to "10"), "replyDetail")
            runCurrent()
            model.toggleThread()
            assertTrue(model.state.value.threadConfirmation)
            model.confirmThread(false)
            advanceUntilIdle()
            assertEquals(listOf(1), calls)
            model.toggleThread()
            model.confirmThread(true)
            runCurrent()
            model.toggleThread()
            assertEquals("正在拉取评论，请稍后", model.state.value.notice)
            advanceTimeBy(299)
            assertEquals(listOf(1, 2), calls)
            advanceTimeBy(1)
            runCurrent()
            assertTrue(model.state.value.showThread)
            model.refresh()
            model.filters(mapOf("threadSort" to "1"))
            model.toggleThread()
            assertFalse(model.state.value.showThread)
            model.toggleThread()
            advanceUntilIdle()
            assertEquals(listOf(1, 2, 3), calls)
            assertEquals("0", model.state.value.filters["threadSort"])
        }
    }

    @Test fun shortThreadExcludesRootFromProgressAndRetriesOnlyFailedPage() = runTest(dispatcher) {
        val calls = mutableListOf<Int>()
        val model = vm(threadSource(100, calls, failOnce = true), mapOf("root" to "10"), "replyDetail")
        runCurrent()
        assertEquals(0.01f, model.state.value.threadProgress, 0.0001f)
        model.toggleThread()
        advanceUntilIdle()
        assertEquals("稍后重试", model.state.value.error)
        assertFalse(model.state.value.fetchingThread)
        model.retry()
        runCurrent()
        model.loadMore()
        advanceUntilIdle()
        assertEquals(listOf(1, 2, 2, 3), calls)
        assertTrue(model.state.value.showThread)
    }

    @Test fun threadEditsUpdateBothViewsWithoutLosingHiddenChildrenOrReloading() = runTest(dispatcher) {
        val args = mapOf("root" to "10")
        fun row(id: String, parent: String) = BrowseItem(id, id, kind = BrowseKind.Reply, arguments = args,
            raw = JsonObject(mapOf("parent_str" to JsonPrimitive(parent))))
        val child = row("12", "11")
        var loads = 0
        val source = object : BrowseDataSource {
            override val capabilities = setOf("sendReply", "likeReply", "deleteReply")
            override val replySettings = com.example.piliplus.core.data.AppPreferences(
                setting = JsonObject(mapOf("foldDepth" to JsonPrimitive(1))))
            override suspend fun load(request: BrowseRequest): BrowsePage {
                loads++
                return BrowsePage(listOf(row("10", "0"), row("11", "10"), child, row("13", "12")))
            }
            override suspend fun perform(action: BrowseAction) = BrowseActionResult("ok", reply = when (action.name) {
                "sendReply" -> row("14", "12")
                "likeReply" -> child.copy(subtitle = "1赞")
                else -> null
            })
        }
        val model = vm(source, args, "replyDetail")
        fun nodes() = requireNotNull(model.state.value.replyTree).rows
        runCurrent()
        model.toggleThread()
        assertEquals(1, nodes().last().collapsed)
        model.perform("likeReply", child)
        runCurrent()
        assertEquals("1赞", nodes().last().item.subtitle)
        assertEquals("1赞", model.state.value.items[2].subtitle)
        model.toggleThread()
        model.perform("sendReply", child)
        runCurrent()
        assertEquals(listOf("10", "11", "12", "14", "13"), model.state.value.items.map { it.id })
        model.toggleThread()
        assertEquals(2, nodes().last().collapsed)
        model.perform("deleteReply", child)
        runCurrent()
        assertEquals("已删除", nodes().last().reason)
        assertFalse(model.state.value.items.any { it.id == "12" })
        model.toggleCollapse("12")
        assertEquals(listOf("11", "12", "13", "14"), nodes().map { it.item.id })
        assertEquals(1, loads)
    }

    @Test fun threadFetchesFoldedRowsBeforeBuildingAndManualOpenShowsTitle() = runTest(dispatcher) {
        val args = mapOf("oid" to "123", "root" to "10")
        for (bulk in listOf(true, false)) {
            val requests = mutableListOf<BrowseRequest>()
            val source = object : BrowseDataSource {
                override suspend fun load(request: BrowseRequest): BrowsePage {
                    requests += request
                    val root = BrowseItem("10", "根", arguments = args, kind = BrowseKind.Reply)
                    return if (request.page == 1) BrowsePage(listOf(root, root.copy(id = "11")),
                        totalResults = 1, foldToken = "AQI=", foldText = "查看折叠评论")
                    else BrowsePage(listOf(root.copy(id = "12")), foldTitle = "已展开")
                }
            }
            val model = vm(source, args, "replyDetail")
            runCurrent()
            if (bulk) model.toggleThread() else model.loadFold()
            advanceUntilIdle()
            assertEquals(listOf(emptyMap(), mapOf("fold" to "AQI=")), requests.map { it.cursor })
            assertEquals(2, model.state.value.totalResults)
            assertNull(model.state.value.foldToken)
            assertEquals(if (bulk) null else "已展开", model.state.value.notice)
            assertEquals(bulk, model.state.value.showThread)
            if (!bulk) model.toggleThread()
            assertEquals(listOf("11", "12"), model.state.value.replyTree?.rows?.map { it.item.id })
        }
    }

    @Test fun selectedReplyOrderBlocksSortUntilARegularRefresh() = runTest(dispatcher) {
        val requests = mutableListOf<BrowseRequest>()
        val source = object : BrowseDataSource {
            override suspend fun load(request: BrowseRequest): BrowsePage {
                requests += request
                return BrowsePage(emptyList(), replyTitle = if (requests.size == 1) "精选评论" else null)
            }
        }
        val model = vm(source, route = "reply")
        advanceUntilIdle()
        model.filters(mapOf("sort" to "0"))
        advanceUntilIdle()
        assertEquals(1, requests.size)
        assertEquals("1", model.state.value.filters["sort"])

        model.refresh()
        advanceUntilIdle()
        model.filters(mapOf("sort" to "0"))
        advanceUntilIdle()
        assertEquals(3, requests.size)
        assertEquals("0", requests.last().filters["sort"])
    }

    @Test fun manualFoldKeepsRegularPaginationAndLoadMoreResumesItsOffset() = runTest(dispatcher) {
        val requests = mutableListOf<BrowseRequest>()
        val source = object : BrowseDataSource {
            override suspend fun load(request: BrowseRequest): BrowsePage {
                requests += request
                return when (requests.size) {
                    1 -> BrowsePage(listOf(BrowseItem("a", "a", kind = BrowseKind.Reply)),
                        cursor = mapOf("offset" to "regular"), hasMore = true, totalResults = 10,
                        foldToken = "fold-token", foldText = "查看折叠评论")
                    2 -> BrowsePage(listOf(BrowseItem("b", "b", kind = BrowseKind.Reply)),
                        cursor = mapOf("offset" to "fold-response"), hasMore = false, totalResults = 999,
                        nextPage = 99)
                    else -> BrowsePage(listOf(BrowseItem("c", "c", kind = BrowseKind.Reply)))
                }
            }
        }
        val model = vm(source, route = "reply")
        advanceUntilIdle()
        model.loadFold()
        advanceUntilIdle()
        assertEquals(mapOf("fold" to "fold-token"), requests[1].cursor)
        assertEquals(1, model.state.value.page)
        assertEquals(mapOf("offset" to "regular"), model.state.value.cursor)
        assertTrue(model.state.value.hasMore)
        assertEquals(11, model.state.value.totalResults)
        assertNull(model.state.value.foldToken)

        model.loadMore()
        advanceUntilIdle()
        assertEquals(2, requests.last().page)
        assertEquals(mapOf("offset" to "regular"), requests.last().cursor)
    }

    @Test fun manualFoldFailureKeepsTheListAndFoldCardAndShowsNotice() = runTest(dispatcher) {
        val requests = mutableListOf<BrowseRequest>()
        val source = object : BrowseDataSource {
            override suspend fun load(request: BrowseRequest): BrowsePage {
                requests += request
                if (requests.size == 2) error("fold failed")
                return if (requests.size == 1) BrowsePage(listOf(BrowseItem("regular", "regular", kind = BrowseKind.Reply)),
                    cursor = mapOf("offset" to "regular"), foldToken = "fold-token", foldText = "查看折叠评论")
                else BrowsePage(listOf(BrowseItem("folded", "folded", kind = BrowseKind.Reply)))
            }
        }
        val model = vm(source, route = "reply")
        advanceUntilIdle()
        model.loadMore()
        advanceUntilIdle()
        assertEquals(1, requests.size)
        model.loadFold()
        advanceUntilIdle()
        assertEquals("fold failed", model.state.value.notice)
        assertNull(model.state.value.error)
        assertFalse(model.state.value.loadingMore)
        assertEquals(listOf("regular"), model.state.value.items.map { it.id })
        assertEquals(mapOf("offset" to "regular"), model.state.value.cursor)
        assertEquals("fold-token", model.state.value.foldToken)
        assertEquals("查看折叠评论", model.state.value.foldText)
        model.loadFold()
        advanceUntilIdle()
        assertEquals(listOf(emptyMap(), mapOf("fold" to "fold-token"), mapOf("fold" to "fold-token")),
            requests.map { it.cursor })
        assertNull(model.state.value.error)
        assertNull(model.state.value.foldToken)
    }

    @Test fun bulkThreadContinuesAfterFoldFailureUsingTheSameToken() = runTest(dispatcher) {
        val requests = mutableListOf<BrowseRequest>()
        val args = mapOf("root" to "10")
        val root = BrowseItem("10", "根", arguments = args, kind = BrowseKind.Reply)
        val source = object : BrowseDataSource {
            override suspend fun load(request: BrowseRequest): BrowsePage {
                requests += request
                return when (requests.size) {
                    1 -> BrowsePage(listOf(root, root.copy(id = "11")), foldToken = "fold-token")
                    2 -> error("fold failed")
                    else -> BrowsePage(listOf(root.copy(id = "12")), foldTitle = "已展开")
                }
            }
        }
        val model = vm(source, args, "replyDetail")
        runCurrent()
        model.toggleThread()
        runCurrent()
        assertEquals("fold failed", model.state.value.notice)
        assertNull(model.state.value.error)
        assertTrue(model.state.value.fetchingThread)
        model.clearNotice()
        advanceTimeBy(299)
        assertEquals(2, requests.size)
        advanceUntilIdle()
        assertEquals(listOf(emptyMap(), mapOf("fold" to "fold-token"), mapOf("fold" to "fold-token")),
            requests.map { it.cursor })
        assertNull(model.state.value.notice)
        assertTrue(model.state.value.showThread)
    }

    @Test fun dialogueDoesNotBuildAThreadAndMissingParentShowsFeedback() = runTest(dispatcher) {
        val calls = mutableListOf<Int>()
        val model = vm(threadSource(100, calls), mapOf("root" to "10", "dialog" to "11"), "replyDetail")
        runCurrent()
        model.toggleThread()
        model.missingReplyParent()
        advanceUntilIdle()
        assertEquals("评论可能已被删除", model.state.value.notice)
        assertFalse(model.state.value.showThread)
        assertEquals(listOf(1), calls)
    }

    @Test fun refreshingDuringThreadDelayCancelsTheNextRound() = runTest(dispatcher) {
        val calls = mutableListOf<Int>()
        val model = vm(threadSource(51, calls), mapOf("root" to "10"), "replyDetail")
        runCurrent()
        model.toggleThread()
        runCurrent()
        model.refresh()
        advanceUntilIdle()
        assertEquals(listOf(1, 2, 1), calls)
        assertFalse(model.state.value.threadReady)
        assertFalse(model.state.value.fetchingThread)
    }

    @Test fun replyOrderIsReadyBeforeLoadingAndSurvivesFailureAndRetry() = runTest(dispatcher) {
        var savedThread = 1
        val requests = mutableListOf<BrowseRequest>()
        val source = object : BrowseDataSource {
            override fun initialReplySort(detail: Boolean) = if (detail) savedThread else 0
            override suspend fun load(request: BrowseRequest): BrowsePage {
                requests += request
                if (requests.size == 1) error("暂时无法加载")
                return BrowsePage(emptyList())
            }
        }
        val args = mapOf("oid" to "123", "root" to "41", "sort" to "0")
        val thread = vm(source, args, "replyDetail")
        assertEquals("1", thread.state.value.filters["threadSort"])
        advanceUntilIdle()
        assertNotNull(thread.state.value.error)
        savedThread = 0
        thread.refresh()
        advanceUntilIdle()
        assertNull(thread.state.value.error)
        assertEquals(listOf("1", "1"), requests.map { it.filters["threadSort"] })
        assertEquals("0", vm(source, mapOf("oid" to "123"), "reply").state.value.filters["sort"])
        assertEquals("1", vm(source, mapOf("oid" to "456", "sort" to "1"), "reply").state.value.filters["sort"])
        assertEquals("0", vm(source, args + ("root" to "42"), "replyDetail").state.value.filters["threadSort"])
        advanceUntilIdle()
    }

    @Test fun followSearchKeepsRepeatedMembersAndRetriesFailedPagesInOrder() = runTest(dispatcher) {
        val pages = mutableListOf<Int>()
        val row = BrowseItem("7", "作者")
        val source = object : BrowseDataSource {
            override suspend fun load(request: BrowseRequest): BrowsePage {
                pages += request.page
                if (pages.size == 2) error("续页失败")
                if (request.page == 3) return BrowsePage(emptyList(), hasMore = false, advancePage = false)
                return BrowsePage(listOf(row), hasMore = true, retainDuplicates = true)
            }
        }
        val model = BrowseViewModel(source, "following", mapOf("mid" to "123"), 123L, loadImmediately = false)
        model.filters(mapOf("keyword" to "作者"))
        advanceUntilIdle()
        model.loadMore()
        advanceUntilIdle()
        val failed = model.state.value
        assertNull(failed.error)
        assertTrue(failed.hasMore)
        assertEquals("7", failed.items.single().id)
        model.loadMore()
        advanceUntilIdle()
        val items = model.state.value.items
        assertEquals(listOf("7", "7"), items.map { it.id })
        assertEquals(2, items.mapNotNull { it.rowId }.distinct().size)
        assertEquals(failed.items.single().rowId, items.first().rowId)
        model.loadMore()
        advanceUntilIdle()
        assertFalse(model.state.value.hasMore)
        assertEquals(items, model.state.value.items)
        model.loadMore()
        advanceUntilIdle()
        assertEquals(listOf(1, 2, 2, 3), pages)
        model.filters(mapOf("keyword" to "同名"))
        assertEquals(items, model.state.value.items)
        advanceUntilIdle()
        assertEquals(1, pages.last())
        assertEquals(1, model.state.value.items.size)
    }

    @Test fun followSearchWaitsForSubmitAndClearDiscardsAnInFlightPage() = runTest(dispatcher) {
        val requests = mutableListOf<BrowseRequest>()
        val source = object : BrowseDataSource {
            override suspend fun load(request: BrowseRequest): BrowsePage {
                requests += request
                withContext(NonCancellable) { delay(100) }
                return BrowsePage(listOf(BrowseItem("7", "作者")))
            }
        }
        val model = BrowseViewModel(source, "following", mapOf("mid" to "123"), 123L, loadImmediately = false)
        runCurrent()
        assertTrue(requests.isEmpty())
        model.filters(mapOf("keyword" to "作者"))
        runCurrent()
        model.clearSearch()
        advanceUntilIdle()
        assertEquals("123", requests.single().arguments["mid"])
        assertEquals("作者", requests.single().filters["keyword"])
        assertTrue(model.state.value.items.isEmpty())
        assertNull(model.state.value.filters["keyword"])
        assertFalse(model.state.value.loading)
    }

    @Test fun staleResponseCannotOverwriteChangedFilters() = runTest(dispatcher) {
        val source = object : BrowseDataSource {
            override suspend fun load(request: BrowseRequest): BrowsePage {
                val term = request.filters["keyword"] ?: "old"
                if (term == "old") withContext(NonCancellable) { delay(100) } else delay(1)
                return BrowsePage(listOf(BrowseItem(term, term)))
            }
        }
        val vm = vm(source)
        runCurrent()
        vm.filters(mapOf("keyword" to "new"))
        advanceUntilIdle()
        assertEquals(listOf("new"), vm.state.value.items.map { it.id })
        assertEquals("new", vm.state.value.filters["keyword"])
        assertFalse(vm.state.value.loading)
    }

    @Test fun failedListRefreshRetiresRowsAndHeaderBeforeRetryingPageOne() = runTest(dispatcher) {
        for (route in listOf("popularWeekly", "popularPrecious", "fans", "following", "blacklist", "history", "later")) {
            val requests = mutableListOf<BrowseRequest>()
            val model = vm(object : BrowseDataSource {
                override suspend fun load(request: BrowseRequest): BrowsePage {
                    requests += request
                    if (requests.size == 2) error("不可见")
                    val key = requests.size.toString()
                    return BrowsePage(
                        listOf(BrowseItem(key, "行$key")), header = BrowseItem(key, "标题$key"),
                        cursor = mapOf("offset" to key), totalResults = 1,
                    )
                }
            }, route = route)
            advanceUntilIdle()
            assertEquals("1", model.state.value.items.single().id)
            model.refresh()
            advanceUntilIdle()
            val failure = model.state.value
            assertEquals("不可见", failure.error)
            assertTrue(failure.items.isEmpty() && failure.cursor.isEmpty())
            assertNull(failure.header)
            assertNull(failure.totalResults)
            model.retry()
            advanceUntilIdle()
            assertEquals(listOf(1, 1, 1), requests.map { it.page })
            assertTrue(requests.all { it.cursor.isEmpty() })
            assertEquals("3", model.state.value.items.single().id)
            assertEquals("3", model.state.value.header?.id)
        }
    }

    @Test fun failedPageDoesNotAdvanceAndRetriesTheSameCursor() = runTest(dispatcher) {
        val requests = mutableListOf<BrowseRequest>()
        var failNext = true
        val source = object : BrowseDataSource {
            override suspend fun load(request: BrowseRequest): BrowsePage {
                requests += request
                if (request.page == 1) return BrowsePage(listOf(BrowseItem("a", "a")), mapOf("offset" to "A"), true)
                if (failNext) { failNext = false; throw IllegalStateException("temporary failure") }
                return BrowsePage(listOf(BrowseItem("b", "b")), mapOf("offset" to "B"), false)
            }
        }
        val vm = vm(source)
        advanceUntilIdle()
        vm.loadMore()
        advanceUntilIdle()
        assertEquals(1, vm.state.value.page)
        assertEquals(listOf("a"), vm.state.value.items.map { it.id })
        assertEquals("temporary failure", vm.state.value.error)
        vm.loadMore()
        advanceUntilIdle()
        assertEquals(listOf(1, 2, 2), requests.map { it.page })
        assertEquals(mapOf("offset" to "A"), requests[2].cursor)
        assertEquals(listOf("a", "b"), vm.state.value.items.map { it.id })
        assertNull(vm.state.value.error)
    }

    @Test fun repliesResumeAfterPagesSkippedByTheFilter() = runTest(dispatcher) {
        val pages = mutableListOf<Int>()
        val source = object : BrowseDataSource {
            override suspend fun load(request: BrowseRequest): BrowsePage {
                pages += request.page
                return if (request.page == 1) BrowsePage(listOf(BrowseItem("a", "a")), hasMore = true, nextPage = 3)
                else BrowsePage(listOf(BrowseItem("b", "b")))
            }
        }
        val model = vm(source, route = "reply")
        advanceUntilIdle()
        assertEquals(2, model.state.value.page)
        model.loadMore()
        advanceUntilIdle()
        assertEquals(listOf(1, 3), pages)
        assertEquals(listOf("a", "b"), model.state.value.items.map { it.id })
    }

    @Test fun duplicateItemsWithAnAdvancedCursorCanStillLoadTheNextPage() = runTest(dispatcher) {
        val source = object : BrowseDataSource {
            override suspend fun load(request: BrowseRequest) = when (request.page) {
                1 -> BrowsePage(listOf(BrowseItem("a", "a")), mapOf("offset" to "A"), true)
                2 -> BrowsePage(listOf(BrowseItem("a", "a")), mapOf("offset" to "B"), true)
                else -> BrowsePage(listOf(BrowseItem("b", "b")), mapOf("offset" to "C"), false)
            }
        }
        val vm = vm(source)
        advanceUntilIdle()
        vm.loadMore()
        advanceUntilIdle()
        assertTrue(vm.state.value.hasMore)
        assertEquals(listOf("a"), vm.state.value.items.map { it.id })
        vm.loadMore()
        advanceUntilIdle()
        assertEquals(listOf("a", "b"), vm.state.value.items.map { it.id })
        assertFalse(vm.state.value.hasMore)
    }

    @Test fun repeatedPageWithoutCursorProgressStops() = runTest(dispatcher) {
        val source = object : BrowseDataSource {
            override suspend fun load(request: BrowseRequest) =
                BrowsePage(listOf(BrowseItem("a", "a")), mapOf("offset" to "same"), true)
        }
        val vm = vm(source)
        advanceUntilIdle()
        vm.loadMore()
        advanceUntilIdle()
        assertFalse(vm.state.value.hasMore)
        assertEquals(1, vm.state.value.items.size)
    }

    @Test fun unsupportedActionCannotClaimSuccessOrCallTheAdapter() = runTest(dispatcher) {
        var calls = 0
        val source = object : BrowseDataSource {
            override suspend fun load(request: BrowseRequest) = BrowsePage(emptyList())
            override suspend fun perform(action: BrowseAction): BrowseActionResult {
                calls += 1
                return BrowseActionResult("success")
            }
        }
        val vm = vm(source)
        advanceUntilIdle()
        vm.perform("follow", BrowseItem("9", "用户"))
        advanceUntilIdle()
        assertEquals(0, calls)
        assertTrue(vm.state.value.notice!!.contains("尚未完成"))
        assertFalse(vm.state.value.busy)
    }

    @Test fun actionFailurePreservesContentAndClearsBusyState() = runTest(dispatcher) {
        val source = object : BrowseDataSource {
            override val capabilities = setOf("follow")
            override suspend fun load(request: BrowseRequest) = BrowsePage(listOf(BrowseItem("a", "a")))
            override suspend fun perform(action: BrowseAction): BrowseActionResult =
                throw IllegalStateException("request rejected")
        }
        val vm = vm(source)
        advanceUntilIdle()
        vm.perform("follow", BrowseItem("9", "用户"))
        advanceUntilIdle()
        assertEquals("request rejected", vm.state.value.notice)
        assertEquals(listOf("a"), vm.state.value.items.map { it.id })
        assertFalse(vm.state.value.busy)
    }

    @Test fun currentAccountAndArgumentsReachTheActionBoundary() = runTest(dispatcher) {
        var captured: BrowseAction? = null
        val source = object : BrowseDataSource {
            override val capabilities = setOf("follow")
            override suspend fun load(request: BrowseRequest) = BrowsePage(emptyList())
            override suspend fun perform(action: BrowseAction): BrowseActionResult {
                captured = action
                return BrowseActionResult("已更新", refresh = false,
                    navigation = "member" to mapOf("mid" to "9"))
            }
        }
        val vm = vm(source, mapOf("mid" to "9"))
        advanceUntilIdle()
        vm.perform("follow", BrowseItem("9", "用户"))
        advanceUntilIdle()
        assertEquals(42L, captured!!.currentMid)
        assertEquals("9", captured.arguments["mid"])
        assertEquals("follow", captured.name)
        assertEquals("member", vm.navigation.value!!.first)
        assertEquals("已更新", vm.state.value.notice)
    }

    @Test fun allSixFeedsAndZoneForwardArgumentsFiltersAccountAndTheServerCursor() = runTest(dispatcher) {
        for (route in listOf("liveHome", "home", "hot", "rank", "bangumi", "cinema", "zone")) {
            val requests = mutableListOf<BrowseRequest>()
            val source = object : BrowseDataSource {
                override suspend fun load(request: BrowseRequest): BrowsePage {
                    requests += request
                    return BrowsePage(listOf(BrowseItem(request.page.toString(), route)),
                        cursor = mapOf("offset" to "server-" + request.page), hasMore = request.page == 1)
                }
            }
            val model = vm(source, mapOf("rid" to "1005"), route)
            advanceUntilIdle()
            model.loadMore()
            advanceUntilIdle()
            assertEquals(listOf(1, 2), requests.map { it.page })
            assertEquals(mapOf("offset" to "server-1"), requests[1].cursor)
            assertEquals(42L, requests[0].currentMid)
            assertEquals("1005", requests[0].arguments["rid"])
            assertEquals("1005", requests[0].filters["rid"])
            assertEquals(listOf("1", "2"), model.state.value.items.map { it.id })
        }
    }

    @Test fun endlessRecommendationsRetainHistoryAndTheRefreshMarkerWithoutDeduplicating() = runTest(dispatcher) {
        var loads = 0
        val source = object : BrowseDataSource {
            override suspend fun load(request: BrowseRequest): BrowsePage {
                loads++
                return BrowsePage(
                    if (loads == 1) (1..201).map { BrowseItem("old-$it", "old") }
                    else listOf(BrowseItem("new", "new"), BrowseItem("old-1", "duplicate")),
                    hasMore = true, endless = true,
                )
            }
        }
        val model = vm(source)
        advanceUntilIdle()
        val previous = model.state.value
        model.refresh()
        advanceUntilIdle()
        assertEquals(52, model.state.value.items.size)
        assertEquals(2, model.state.value.lastRecommendAt)
        assertEquals(listOf("new", "old-1", "old-1"), model.state.value.items.take(3).map { it.id })
        assertEquals(201, previous.items.size)
        model.loadMore()
        advanceUntilIdle()
        assertEquals(54, model.state.value.items.size)
        assertTrue(model.state.value.hasMore)
        assertEquals(2, model.state.value.lastRecommendAt)
    }

    @Test fun disablingSavedRecommendationsOrReceivingAnEmptyRefreshClearsHistoryAndTheMarker() = runTest(dispatcher) {
        for (save in listOf(false, true)) {
            var loads = 0
            val source = object : BrowseDataSource {
                override val preferences = BrowsePreferences(saveLastRecommend = save)
                override suspend fun load(request: BrowseRequest): BrowsePage {
                    loads++
                    return BrowsePage(if (loads == 1) listOf(BrowseItem("old", "old")) else emptyList(),
                        hasMore = true, endless = true)
                }
            }
            val model = vm(source)
            advanceUntilIdle()
            model.refresh()
            advanceUntilIdle()
            assertTrue(model.state.value.items.isEmpty())
            assertNull(model.state.value.lastRecommendAt)
        }
    }

    @Test fun failedRefreshKeepsSavedRecommendationsWhilePageFailureStillRetriesTheSamePage() = runTest(dispatcher) {
        var loads = 0
        val source = object : BrowseDataSource {
            override suspend fun load(request: BrowseRequest): BrowsePage {
                loads++
                if (loads > 1) throw IllegalStateException("network failure")
                return BrowsePage(listOf(BrowseItem("old", "old")), hasMore = true, endless = true)
            }
        }
        val model = vm(source)
        advanceUntilIdle()
        model.refresh()
        advanceUntilIdle()
        assertEquals(listOf("old"), model.state.value.items.map { it.id })
        assertNull(model.state.value.error)
        model.loadMore()
        advanceUntilIdle()
        assertEquals("network failure", model.state.value.error)
        assertEquals(1, model.state.value.page)
        model.retry()
        advanceUntilIdle()
        assertEquals(4, loads)
        assertEquals(1, model.state.value.page)
    }

    @Test fun primaryPgcFeedDoesNotWaitForFollowOrTimelineAndTheirFailuresStayIndependent() = runTest(dispatcher) {
        val source = object : BrowseDataSource {
            override fun sectionIds(request: BrowseRequest) = listOf("pgcFollow", "pgcTimeline")
            override suspend fun load(request: BrowseRequest): BrowsePage {
                delay(1)
                return BrowsePage(listOf(BrowseItem("index", "推荐")))
            }
            override suspend fun loadSection(id: String, request: BrowseRequest): BrowseSection {
                delay(if (id == "pgcFollow") 100 else 200)
                if (id == "pgcFollow") throw IllegalStateException("follow failed")
                return BrowseSection(id, timeline = listOf(BrowseTimelineDay("12-22", 1, 2, true, emptyList())))
            }
        }
        val model = vm(source, route = "bangumi")
        runCurrent()
        advanceTimeBy(1)
        runCurrent()
        assertFalse(model.state.value.loading)
        assertEquals("index", model.state.value.items.single().id)
        assertTrue(model.state.value.sections.all { it.loading })
        advanceUntilIdle()
        assertNull(model.state.value.error)
        assertEquals("follow failed", model.state.value.sections.first { it.id == "pgcFollow" }.error)
        assertEquals("12-22", model.state.value.sections.first { it.id == "pgcTimeline" }.timeline.single().date)
    }

    @Test fun staleSectionCannotOverwriteAFilterRefreshEvenWhenItIgnoresCancellation() = runTest(dispatcher) {
        val source = object : BrowseDataSource {
            override fun sectionIds(request: BrowseRequest) = listOf("pgcFollow")
            override suspend fun load(request: BrowseRequest) =
                BrowsePage(listOf(BrowseItem(request.filters["keyword"] ?: "old", "index")))
            override suspend fun loadSection(id: String, request: BrowseRequest): BrowseSection {
                val term = request.filters["keyword"] ?: "old"
                if (term == "old") withContext(NonCancellable) { delay(100) } else delay(1)
                return BrowseSection(id, items = listOf(BrowseItem(term, term)))
            }
        }
        val model = vm(source, route = "bangumi")
        runCurrent()
        model.filters(mapOf("keyword" to "new"))
        advanceUntilIdle()
        assertEquals("new", model.state.value.items.single().id)
        assertEquals("new", model.state.value.sections.single().items.single().id)
    }

    @Test fun failedFollowPagePreservesItsOwnPageAndLoadedCountForRetry() = runTest(dispatcher) {
        val requests = mutableListOf<BrowseRequest>()
        var fail = true
        val source = object : BrowseDataSource {
            override fun sectionIds(request: BrowseRequest) = listOf("pgcFollow")
            override suspend fun load(request: BrowseRequest) = BrowsePage(listOf(BrowseItem("index", "index")))
            override suspend fun loadSection(id: String, request: BrowseRequest): BrowseSection {
                requests += request
                if (request.page == 2 && fail) { fail = false; throw IllegalStateException("temporary") }
                return BrowseSection(id, items = listOf(BrowseItem(request.page.toString(), "follow")),
                    page = request.page, hasMore = request.page == 1)
            }
        }
        val model = vm(source, route = "cinema")
        advanceUntilIdle()
        model.loadMoreSection("pgcFollow")
        advanceUntilIdle()
        assertEquals(1, model.state.value.sections.single().page)
        assertEquals("temporary", model.state.value.sections.single().error)
        assertNull(model.state.value.error)
        model.loadMoreSection("pgcFollow")
        advanceUntilIdle()
        assertEquals(listOf(1, 2, 2), requests.map { it.page })
        assertEquals(mapOf("loaded" to "1"), requests.last().cursor)
        assertEquals(listOf("1", "2"), model.state.value.sections.single().items.map { it.id })
        assertFalse(model.state.value.sections.single().hasMore)
    }

    @Test fun refreshingASectionCancelsItsOldResponseWithoutReloadingTheIndex() = runTest(dispatcher) {
        var primaryLoads = 0
        var sectionLoads = 0
        val source = object : BrowseDataSource {
            override fun sectionIds(request: BrowseRequest) = listOf("pgcFollow")
            override suspend fun load(request: BrowseRequest): BrowsePage {
                primaryLoads++
                return BrowsePage(listOf(BrowseItem("index", "index")))
            }
            override suspend fun loadSection(id: String, request: BrowseRequest): BrowseSection {
                val load = ++sectionLoads
                if (load == 1) withContext(NonCancellable) { delay(100) }
                return BrowseSection(id, items = listOf(BrowseItem(load.toString(), "follow")))
            }
        }
        val model = vm(source, route = "bangumi")
        runCurrent()
        model.refreshSection("pgcFollow")
        advanceUntilIdle()
        assertEquals(1, primaryLoads)
        assertEquals("2", model.state.value.sections.single().items.single().id)
    }

    @Test fun failedLiveSelectionDropsTheOldAreaButFailedAppendKeepsTheCursor() = runTest(dispatcher) {
        val calls = mutableListOf<String>()
        val source = object : BrowseDataSource {
            override suspend fun load(request: BrowseRequest): BrowsePage {
                val area = request.filters.getValue("area_id")
                calls += "$area/${request.page}/${request.cursor["loaded"].orEmpty()}"
                if (calls.size == 2 || calls.size == 4) error("网络错误")
                return BrowsePage(listOf(BrowseItem("$area-${request.page}", area)),
                    cursor = mapOf("loaded" to request.page.toString()), hasMore = request.page == 1,
                    sections = if (request.page == 1) listOf(BrowseSection("liveAreas"), BrowseSection("liveTags"))
                        else emptyList())
            }
        }
        val model = vm(source, mapOf("area_id" to "A"), "liveHome")
        advanceUntilIdle()
        model.filters(mapOf("area_id" to "B"))
        model.filters(mapOf("area_id" to "ignored"))
        advanceUntilIdle()
        assertEquals("网络错误", model.state.value.error)
        assertTrue(model.state.value.items.isEmpty())
        assertEquals(listOf("liveAreas"), model.state.value.sections.map { it.id })
        model.loadMore()
        advanceUntilIdle()
        assertEquals(listOf("A/1/", "B/1/"), calls)
        model.retry()
        advanceUntilIdle()
        model.loadMore()
        model.filters(mapOf("area_id" to "ignored"))
        advanceUntilIdle()
        assertNull(model.state.value.error)
        assertEquals(listOf("B-1"), model.state.value.items.map { it.id })
        assertTrue(model.state.value.sections.any { it.id == "liveTags" })
        model.loadMore()
        advanceUntilIdle()
        assertEquals(listOf("A/1/", "B/1/", "B/1/", "B/2/1", "B/2/1"), calls)
        assertEquals(listOf("B-1", "B-2"), model.state.value.items.map { it.id })
    }

    @Test fun liveAreaSelectionRetainsTheTopAndOnlyExplicitRefreshQueriesModuleSelect() = runTest(dispatcher) {
        var topLoads = 0
        var baseLoads = 0
        val source = object : BrowseDataSource {
            override fun sectionIds(request: BrowseRequest) =
                if (!request.filters["area_id"].isNullOrEmpty()) listOf("liveTop") else emptyList()
            override suspend fun load(request: BrowseRequest): BrowsePage {
                if (!request.filters["area_id"].isNullOrEmpty()) return BrowsePage(listOf(BrowseItem("area", "area")),
                    sections = listOf(BrowseSection("liveTags")))
                baseLoads++
                return BrowsePage(listOf(BrowseItem("base", "base")),
                    sections = if (baseLoads == 1) listOf(BrowseSection("liveFollow", count = 2), BrowseSection("liveAreas"))
                    else listOf(BrowseSection("liveAreas")))
            }
            override suspend fun loadSection(id: String, request: BrowseRequest): BrowseSection {
                topLoads++
                return BrowseSection(id, count = 3)
            }
        }
        val model = vm(source, route = "liveHome")
        advanceUntilIdle()
        model.filters(mapOf("area_id" to "86", "parent_area_id" to "2"))
        advanceUntilIdle()
        assertEquals(0, topLoads)
        assertTrue(model.state.value.sections.any { it.id == "liveFollow" && it.count == 2L })
        model.refresh()
        advanceUntilIdle()
        assertEquals(1, topLoads)
        assertTrue(model.state.value.sections.any { it.id == "liveTop" && it.count == 3L })
        model.filters(mapOf("area_id" to "", "parent_area_id" to ""))
        advanceUntilIdle()
        assertEquals(listOf("liveAreas"), model.state.value.sections.map { it.id })
    }

    @Test fun returnedListsAndInitialArgumentsCannotMutateAnAlreadyPublishedState() = runTest(dispatcher) {
        val arguments = mutableMapOf("rid" to "1005")
        val items = mutableListOf(BrowseItem("one", "one"))
        val sectionItems = mutableListOf(BrowseItem("follow", "follow"))
        val source = object : BrowseDataSource {
            override suspend fun load(request: BrowseRequest) =
                BrowsePage(items, sections = listOf(BrowseSection("pgcFollow", items = sectionItems)))
        }
        val model = vm(source, arguments)
        advanceUntilIdle()
        arguments["rid"] = "1003"
        items.clear()
        sectionItems.clear()
        assertEquals("1005", model.state.value.filters["rid"])
        assertEquals("one", model.state.value.items.single().id)
        assertEquals("follow", model.state.value.sections.single().items.single().id)
    }

    @Test fun emptyRecommendationPagesDoNotAdvanceTheZeroBasedFreshnessIndex() = runTest(dispatcher) {
        val requests = mutableListOf<BrowseRequest>()
        val source = object : BrowseDataSource {
            override suspend fun load(request: BrowseRequest): BrowsePage {
                requests += request
                val empty = requests.size == 2
                return BrowsePage(if (empty) emptyList() else listOf(BrowseItem(request.page.toString(), "推荐")),
                    hasMore = true, endless = true, advancePage = !empty)
            }
        }
        val model = vm(source)
        advanceUntilIdle()
        repeat(3) { model.loadMore(); advanceUntilIdle() }
        assertEquals(listOf(1, 2, 2, 3), requests.map { it.page })
        assertEquals(listOf("1", "2", "3"), model.state.value.items.map { it.id })
        assertTrue(model.state.value.hasMore)
    }

    @Test fun baselineHomePaginationRetainsRepeatedCardsButEndsOnTheEmptyResponse() = runTest(dispatcher) {
        val source = object : BrowseDataSource {
            override suspend fun load(request: BrowseRequest): BrowsePage = BrowsePage(
                if (request.page < 3) listOf(BrowseItem("same", "视频")) else emptyList(),
                hasMore = request.page < 3, retainDuplicates = true, advancePage = request.page < 3,
            )
        }
        val model = vm(source, route = "hot")
        advanceUntilIdle()
        model.loadMore()
        advanceUntilIdle()
        assertEquals(listOf("same", "same"), model.state.value.items.map { it.id })
        assertTrue(model.state.value.hasMore)
        model.loadMore()
        advanceUntilIdle()
        assertEquals(2, model.state.value.items.size)
        assertFalse(model.state.value.hasMore)
    }

    @Test fun nestedCardJsonArgumentsPicturesFiltersAndTimelineAreDefensivelyPublished() = runTest(dispatcher) {
        val args = mutableMapOf("seasonId" to "10")
        val pictures = mutableListOf("https://example.com/one.jpg")
        val nested = mutableMapOf<String, JsonElement>("value" to JsonPrimitive("before"))
        val array = mutableListOf<JsonElement>(JsonObject(nested))
        val raw = JsonObject(mapOf("list" to JsonArray(array)))
        val item = BrowseItem("one", "one", arguments = args, pictures = pictures, raw = raw)
        val filterValues = mutableMapOf("rid" to "1005")
        val episodes = mutableListOf(item)
        val days = mutableListOf(BrowseTimelineDay("12-22", 1, 2, true, episodes))
        val source = object : BrowseDataSource {
            override suspend fun load(request: BrowseRequest) = BrowsePage(listOf(item), header = item,
                sections = listOf(BrowseSection("pgcTimeline", timeline = days,
                    filters = listOf(BrowseFilter("one", "one", filterValues)))))
        }
        val model = vm(source, route = "bangumi")
        advanceUntilIdle()
        val published = model.state.value
        args["seasonId"] = "99"
        pictures.clear()
        nested["value"] = JsonPrimitive("after")
        array.clear()
        filterValues["rid"] = "1003"
        episodes.clear()
        days.clear()
        assertEquals("10", published.items.single().arguments["seasonId"])
        assertEquals(listOf("https://example.com/one.jpg"), published.header!!.pictures)
        val savedRaw = published.items.single().raw["list"] as JsonArray
        assertEquals("before", (savedRaw.single() as JsonObject).str("value"))
        assertEquals("1005", published.sections.single().filters.single().values["rid"])
        assertEquals("10", published.sections.single().timeline.single().episodes.single().arguments["seasonId"])
    }

    @Test fun cardNavigationResolvesOnceWithTheCurrentAccountAndSnapshotsBothBoundaries() = runTest(dispatcher) {
        var calls = 0
        var captured: BrowseItem? = null
        var capturedMid: Long? = null
        val targetArgs = mutableMapOf("epId" to "12", "cid" to "112")
        val itemArgs = mutableMapOf("seasonId" to "10")
        val source = object : BrowseDataSource {
            override suspend fun load(request: BrowseRequest) = BrowsePage(emptyList())
            override suspend fun resolveDestination(item: BrowseItem, currentMid: Long?): Pair<String, Map<String, String>> {
                calls++
                captured = item
                capturedMid = currentMid
                delay(100)
                return "video" to targetArgs
            }
        }
        val model = vm(source, route = "bangumi")
        advanceUntilIdle()
        val item = BrowseItem("10", "番剧", destination = "video", arguments = itemArgs)
        model.open(item)
        assertTrue(model.state.value.busy)
        itemArgs["seasonId"] = "99"
        runCurrent()
        model.open(item)
        advanceUntilIdle()
        assertEquals(1, calls)
        assertEquals(42L, capturedMid)
        assertEquals("10", captured!!.arguments["seasonId"])
        assertEquals("video", model.navigation.value!!.first)
        targetArgs["epId"] = "99"
        assertEquals("12", model.navigation.value!!.second["epId"])
        assertFalse(model.state.value.busy)
        model.clearNavigation()
        assertNull(model.navigation.value)
    }

    @Test fun disputeAndInteractionVisibilityBelongToEachLoadedPost() = runTest(dispatcher) {
        val post = BrowseParsers.dynamic(kotlinx.serialization.json.Json.parseToJsonElement("""
            {"id_str":"11","modules":{"module_dispute":{"title":"争议信息"},"module_interaction":{"items":[]}}}
        """) as JsonObject)
        val source = object : BrowseDataSource {
            override var dynamicSettings = AppPreferences()
            override suspend fun load(request: BrowseRequest) = BrowsePage(listOf(post))
        }
        val feed = vm(source, route = "dynamic")
        advanceUntilIdle()
        fun modules(index: Int) = feed.state.value.items[index].raw.obj("modules").keys
        assertEquals(setOf("module_interaction"), modules(0))
        source.dynamicSettings = AppPreferences(JsonObject(mapOf(
            "showDynDispute" to JsonPrimitive(true), "showDynInteraction" to JsonPrimitive(false))))
        feed.insertPublishedDynamic(42L, post)
        assertEquals(setOf("module_dispute"), modules(0))
        assertEquals(setOf("module_interaction"), modules(1))
        feed.refresh()
        advanceUntilIdle()
        assertEquals(setOf("module_dispute"), modules(0))
        assertEquals(2, post.raw.obj("modules").size)
    }

    @Test fun replacingDynamicRowsDiscardsOldNavigationAndDoesNotUnlockTheNextTap() = runTest(dispatcher) {
        val source = object : BrowseDataSource {
            override suspend fun load(request: BrowseRequest) = BrowsePage(emptyList())
            override suspend fun resolveDestination(item: BrowseItem, currentMid: Long?): Pair<String, Map<String, String>> {
                withContext(NonCancellable) { delay(if (item.id == "new") 200 else 100) }
                if (item.id == "error") error("过期")
                return "dynamicDetail" to mapOf("id" to item.id)
            }
        }
        val model = vm(source, route = "dynamic")
        fun post(id: String) = BrowseItem(id, id, kind = BrowseKind.Dynamic, destination = "dynamicDetail")
        for (id in listOf("old", "error")) {
            model.open(post(id))
            runCurrent()
            model.refresh()
            model.open(post("new"))
            advanceTimeBy(150)
            assertTrue(model.state.value.busy)
            assertNull(model.state.value.notice)
            assertNull(model.navigation.value)
            advanceUntilIdle()
            assertEquals("new", model.navigation.value?.second?.get("id"))
            model.cancelOpen()
            assertNull(model.navigation.value)
        }
    }

    @Test fun failedOrMissingPlaybackResolutionPreservesTheFeedAndClearsBusyState() = runTest(dispatcher) {
        for (fail in listOf(false, true)) {
            val source = object : BrowseDataSource {
                override suspend fun load(request: BrowseRequest) = BrowsePage(listOf(BrowseItem("one", "one")))
                override suspend fun resolveDestination(item: BrowseItem, currentMid: Long?): Pair<String, Map<String, String>>? {
                    if (fail) throw IllegalStateException("resolution failed")
                    return null
                }
            }
            val model = vm(source)
            advanceUntilIdle()
            model.open(BrowseItem("10", "番剧", destination = "video"))
            advanceUntilIdle()
            assertEquals(if (fail) "resolution failed" else "视频资源获取失败", model.state.value.notice)
            assertEquals("one", model.state.value.items.single().id)
            assertFalse(model.state.value.busy)
            assertNull(model.navigation.value)
        }
    }
}
