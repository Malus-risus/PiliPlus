package com.example.piliplus

import android.content.ClipData
import android.content.ClipboardManager
import android.content.ComponentName
import android.content.res.Configuration
import android.net.Uri
import android.util.Log
import android.view.KeyEvent
import android.view.accessibility.AccessibilityWindowInfo
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasAnyDescendant
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasAnySibling
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.swipe
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsNotDisplayed
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.hasScrollToIndexAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeDown
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.unit.dp
import androidx.compose.ui.test.performTextReplacement
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.navigation3.rememberViewModelStoreNavEntryDecorator
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import androidx.navigation3.runtime.NavKey
import androidx.navigation3.runtime.entryProvider
import androidx.navigation3.runtime.rememberDecoratedNavEntries
import androidx.navigation3.runtime.rememberNavBackStack
import androidx.navigation3.runtime.rememberSaveableStateHolderNavEntryDecorator
import androidx.navigation3.ui.NavDisplay
import androidx.savedstate.serialization.SavedStateConfiguration
import androidx.test.espresso.Espresso.pressBack
import androidx.test.platform.app.InstrumentationRegistry
import com.example.piliplus.core.data.AppPreferences
import com.example.piliplus.core.data.DynamicListNode
import com.example.piliplus.core.data.DynamicListPage
import com.example.piliplus.core.data.DynamicListRow
import com.example.piliplus.core.data.grpcFrame
import com.example.piliplus.core.designsystem.rememberRootFeedbackState
import com.example.piliplus.core.network.BiliApiClient
import com.example.piliplus.core.network.BiliEndpoints
import com.example.piliplus.core.network.BiliRepository
import com.example.piliplus.feature.browse.ArticleScreen
import com.example.piliplus.feature.browse.BrowseAction
import com.example.piliplus.feature.browse.BrowseActionResult
import com.example.piliplus.feature.browse.BrowseDataSource
import com.example.piliplus.feature.browse.BrowseCardMetadata
import com.example.piliplus.feature.browse.BrowseItem
import com.example.piliplus.feature.browse.BrowseKind
import com.example.piliplus.feature.browse.BrowsePage
import com.example.piliplus.feature.browse.BrowseRequest
import com.example.piliplus.feature.browse.BrowseScreen
import com.example.piliplus.feature.browse.BrowseSection
import com.example.piliplus.feature.browse.CreateFavScreen
import com.example.piliplus.feature.browse.DynamicFeedFilters
import com.example.piliplus.feature.browse.DynamicPublications
import com.example.piliplus.feature.browse.LocalBrowsePageActive
import com.example.piliplus.feature.browse.MemberSearchScreen
import com.example.piliplus.feature.player.PiliPlaybackService
import com.example.piliplus.feature.player.VideoScreen
import com.example.piliplus.feature.tools.ToolsScreen
import java.io.File
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.modules.SerializersModule
import kotlinx.serialization.modules.polymorphic
import kotlinx.serialization.modules.subclass
import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class BrowseNavigationTest {
    @get:Rule val compose = createComposeRule()

    @Test fun defaultFavoriteFolderShowsEditableFieldsAndFocusesName() {
        MockWebServer().use { server ->
            server.enqueue(MockResponse.Builder().body(
                """{"code":0,"data":{"title":"默认收藏夹","intro":"原简介","attr":1}}""",
            ).build())
            server.start()
            val repository = BiliRepository(BiliApiClient(baseUrl = server.url("/").toString()))
            compose.setContent { MaterialTheme { CreateFavScreen(repository, mediaId = 123L, onBack = {}) } }
            compose.waitUntil(10_000) {
                compose.onAllNodes(hasText("默认收藏夹") and hasSetTextAction())
                    .fetchSemanticsNodes(atLeastOneRootRequired = false).isNotEmpty()
            }
            val name = compose.onNode(hasText("默认收藏夹") and hasSetTextAction())
            val title = "名".repeat(19) + "👩🏽‍💻"
            name.assertIsFocused().performTextReplacement(title + "尾")
            compose.onNode(hasText(title) and hasSetTextAction()).assertExists()
            compose.onNode(hasText("原简介") and hasSetTextAction()).performTextReplacement("新简介")
            compose.onNodeWithText("新简介").assertExists()
            compose.onNodeWithText("封面").assertIsEnabled()
        }
    }

    private val member = BrowseItem("42", "示例作者", kind = BrowseKind.Member,
        destination = "member", arguments = mapOf("mid" to "42"))
    private val destinations = mutableListOf<Pair<String, Map<String, String>>>()
    private val destination get() = destinations.lastOrNull()

    private fun show(
        route: String, args: Map<String, String>, list: LazyListState = LazyListState(),
        videoReplies: Boolean = false, page: (BrowseRequest) -> BrowsePage,
    ) {
        val api = BiliApiClient()
        val source = object : BrowseDataSource {
            override suspend fun load(request: BrowseRequest) = page(request)
        }
        compose.setContent {
            MaterialTheme {
                val thread = remember { mutableStateOf<Map<String, String>?>(null) }
                Box(Modifier.fillMaxSize()) {
                    BrowseScreen(route, args, { name, params -> destinations += name to params }, api,
                        currentMid = 42L, dataSource = source, showRouteLinks = false, showTopBar = false,
                        listState = list, videoReplies = videoReplies, onOpenVideoThread = { thread.value = it })
                    thread.value?.let { target ->
                        BrowseScreen("replyDetail", target, { name, params -> destinations += name to params }, api,
                            currentMid = 42L, dataSource = source, showRouteLinks = false, showTopBar = false,
                            dismissVideoThread = { thread.value = null })
                    }
                }
            }
        }
    }

    @Test fun articleListHeaderCollapsesOnlyAfterScrollingAndReturnsAtTheTop() {
        show("articleList", mapOf("id" to "7")) {
            BrowsePage(List(60) { BrowseItem(it.toString(), "篇目$it", kind = BrowseKind.Article) },
                header = BrowseItem("7", "滚动文集", raw = buildJsonObject {
                    put("author", buildJsonObject { put("mid", 85); put("name", "文集作者") })
                }))
        }
        val grid = compose.onNode(hasScrollToIndexAction())
        val author = compose.onNodeWithText("文集作者")
        val title = compose.onNodeWithText("滚动文集")
        author.assertIsDisplayed()
        val expandedTop = title.assertIsDisplayed().fetchSemanticsNode().boundsInRoot.top
        grid.performScrollToIndex(30)
        author.assertIsNotDisplayed()
        assertTrue(title.assertIsDisplayed().fetchSemanticsNode().boundsInRoot.top < expandedTop)
        grid.performScrollToIndex(0)
        author.assertIsDisplayed().performClick()
        assertEquals("member" to mapOf("mid" to "85"), destination)
    }

    @Test fun articleListSortsLocallyAndOpensTheAuthorBrowserAndBothArticleTypes() {
        val calls = AtomicInteger()
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            check(request.url.encodedPath == BiliEndpoints.articleList && request.url.queryParameter("id") == "7")
            calls.incrementAndGet()
            Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(200).message("OK")
                .body("""{"code":0,"data":{
                    "list":{"id":7,"name":"设备文集","articles_count":2,"words":12000,"read":321},
                    "author":{"mid":85,"name":"文集作者"},"articles":[
                    {"id":88,"title":"第一篇","summary":"篇目摘要","stats":{"view":123,"like":15,"reply":8}},
                    {"id":89,"title":"第二篇","dyn_id_str":"9007199254740993"}
                ]}}""".toResponseBody()).build()
        }.build()
        val api = BiliApiClient(client = client)
        compose.setContent {
            MaterialTheme {
                BrowseScreen("articleList", mapOf("id" to "7"), { name, args -> destinations += name to args },
                    api, smallCardWidth = 1000f, showTopBar = false)
            }
        }
        compose.waitUntil(10_000) { compose.onAllNodes(hasText("设备文集")).fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("2篇专栏  |  1.2万个字  |  321次阅读").assertIsDisplayed()
        compose.onNodeWithText("文集号: 7", substring = true).assertIsDisplayed()
        compose.onNodeWithText("文集作者").performClick()
        compose.onNodeWithContentDescription("浏览器打开").performClick()
        val first = compose.onNodeWithText("第一篇")
        val second = compose.onNodeWithText("第二篇")
        first.assertIsDisplayed().assertTextContains("篇目摘要").assertTextContains("123")
            .assertTextContains("15").assertTextContains("8").performClick()
        fun top(row: SemanticsNodeInteraction) = row.fetchSemanticsNode().boundsInRoot.top
        assertTrue(top(first) < top(second))
        compose.onNodeWithContentDescription("排序方式").performClick()
        compose.onNodeWithText("倒序").performClick()
        assertTrue(top(second) < top(first))
        second.performClick()
        compose.onNodeWithContentDescription("排序方式").performClick()
        compose.onNodeWithText("正序").performClick()
        assertTrue(top(first) < top(second))
        compose.onNodeWithContentDescription("返回").performClick()
        compose.runOnIdle {
            assertEquals(1, calls.get())
            assertEquals(listOf(
                "member" to mapOf("mid" to "85"),
                "webview" to mapOf("url" to "https://www.bilibili.com/read/mobile-readlist/rl7", "inApp" to "true"),
                "article" to mapOf("id" to "88", "type" to "read"),
                "article" to mapOf("id" to "9007199254740993", "type" to "opus"),
                "back" to emptyMap<String, String>(),
            ), destinations)
        }
    }

    @Test fun topicHeaderOpensItsCreatorAndSharesTheFavoriteStateWithTheOverflowMenu() {
        val actions = mutableListOf<String>()
        val source = object : BrowseDataSource {
            override val capabilities = setOf("likeTopic", "favoriteTopic")
            override fun sectionIds(request: BrowseRequest) = listOf("topicTop")
            override suspend fun loadSection(id: String, request: BrowseRequest) = BrowseSection(id,
                items = listOf(BrowseItem("7", "新话题", "一段说明", kind = BrowseKind.Topic, raw = buildJsonObject {
                    put("topic_creator", buildJsonObject { put("uid", 91); put("name", "发起用户") })
                    put("view", 12000)
                    put("discuss", 12)
                    put("like", 9)
                    put("fav", 20)
                })))
            override suspend fun load(request: BrowseRequest) = BrowsePage(listOf(BrowseItem("1", "讨论", kind = BrowseKind.Text)))
            override suspend fun perform(action: BrowseAction): BrowseActionResult {
                actions += action.name
                return BrowseActionResult("", refresh = false)
            }
        }
        val api = BiliApiClient()
        compose.setContent {
            MaterialTheme {
                BrowseScreen("topic", mapOf("id" to "7"), { route, args -> destinations += route to args },
                    api, currentMid = 42L, dataSource = source, showTopBar = false)
            }
        }
        compose.onNodeWithText("发起用户").performClick()
        compose.runOnIdle { assertEquals("member" to mapOf("mid" to "91"), destinations.single()) }
        compose.onNodeWithText("一段说明").assertIsDisplayed()
        compose.onNodeWithText("1.2万浏览 · 12讨论").assertIsDisplayed()
        compose.onNodeWithContentDescription("分享").assertIsDisplayed()
        compose.onNodeWithContentDescription("点赞").performClick()
        compose.onNodeWithContentDescription("取消点赞").assertIsSelected()
        compose.onNodeWithText("10").assertIsDisplayed()
        compose.onNodeWithContentDescription("收藏").performClick()
        compose.onNodeWithText("21").assertIsDisplayed()
        compose.onNodeWithContentDescription("更多").performClick()
        compose.onNodeWithText("取消收藏").performClick()
        compose.onNodeWithText("20").assertIsDisplayed()
        compose.onNodeWithContentDescription("更多").performClick()
        compose.onNodeWithText("举报").performClick()
        compose.runOnIdle {
            assertEquals(listOf("likeTopic", "favoriteTopic", "favoriteTopic"), actions)
            assertEquals("webview", destinations.last().first)
            assertEquals("true", destinations.last().second["inApp"])
        }
        compose.onNodeWithText("参与话题", useUnmergedTree = true).assertIsDisplayed().performClick()
        compose.runOnIdle {
            assertEquals("dynamicEditor" to mapOf("topicId" to "7", "topicName" to "新话题"), destinations.last())
        }
    }

    @Test fun topicSortRevealsLateHeaderAndReturnsOnlyAsFarAsThePinnedRow() {
        val list = LazyListState()
        val top = CompletableDeferred<Unit>()
        val source = object : BrowseDataSource {
            override fun sectionIds(request: BrowseRequest) = listOf("topicTop")
            override suspend fun loadSection(id: String, request: BrowseRequest): BrowseSection {
                top.await()
                return BrowseSection(id, items = listOf(BrowseItem("7", "迟到的话题", kind = BrowseKind.Topic)))
            }
            override suspend fun load(request: BrowseRequest): BrowsePage {
                val sort = request.filters["sort_by"]?.toInt() ?: 7
                return BrowsePage(List(60) { BrowseItem("$it", "排序$sort 第$it 条", kind = BrowseKind.Text) },
                    topicSortBy = sort, topicSortOptions = listOf("7" to "热门", "2" to "最新"))
            }
        }
        val api = BiliApiClient()
        compose.setContent {
            MaterialTheme {
                BrowseScreen("topic", mapOf("id" to "7"), { _, _ -> }, api, dataSource = source, listState = list)
            }
        }
        compose.onNodeWithText("热门").assertIsSelected()
        compose.runOnIdle { top.complete(Unit) }
        compose.onNodeWithText("迟到的话题").assertIsDisplayed()
        compose.onNodeWithText("最新").performClick()
        compose.onNodeWithText("迟到的话题").assertIsDisplayed()
        compose.onNodeWithText("排序2 第0 条").assertIsDisplayed()
        compose.runOnIdle { list.requestScrollToItem(25) }
        compose.onNodeWithText("迟到的话题").assertIsDisplayed()
        compose.onNodeWithText("热门").assertIsDisplayed().performClick()
        compose.onNodeWithText("排序7 第0 条").assertIsDisplayed()
        compose.runOnIdle {
            assertEquals(1, list.firstVisibleItemIndex)
            assertEquals(0, list.firstVisibleItemScrollOffset)
        }
    }

    @Test fun waterfallPlacesTheNextRowInTheShorterColumnAndPinsSortAfterTheHeader() {
        val top = CompletableDeferred<Unit>()
        val source = object : BrowseDataSource {
            override fun sectionIds(request: BrowseRequest) = listOf("topicTop")
            override suspend fun loadSection(id: String, request: BrowseRequest): BrowseSection {
                top.await()
                return BrowseSection(id, items = listOf(BrowseItem("7", "瀑布流话题", kind = BrowseKind.Topic)))
            }
            override suspend fun load(request: BrowseRequest): BrowsePage {
                val sort = request.filters["sort_by"]?.toInt() ?: 7
                return BrowsePage(List(100) {
                    BrowseItem("重复", if (it == 0) "长行\n一\n二\n三" else "排序$sort 条目$it", kind = BrowseKind.Text)
                }, topicSortBy = sort, topicSortOptions = listOf("7" to "热门", "2" to "最新"))
            }
        }
        val api = BiliApiClient()
        compose.setContent {
            MaterialTheme {
                BrowseScreen("topic", mapOf("id" to "7"), { _, _ -> }, api, dataSource = source,
                    modifier = Modifier.width(320.dp), smallCardWidth = 150f, dynamicsWaterfallFlow = true)
            }
        }
        compose.onNodeWithText("热门").assertIsSelected()
        compose.runOnIdle { top.complete(Unit) }
        compose.onNodeWithText("瀑布流话题").assertIsDisplayed()
        fun bounds(text: String) = compose.onNodeWithText(text).fetchSemanticsNode().boundsInRoot
        val tall = bounds("长行\n一\n二\n三")
        val short = bounds("排序7 条目1")
        val third = bounds("排序7 条目2")
        assertEquals(tall.top, short.top, 1f)
        assertTrue(short.left > tall.left)
        assertEquals(short.left, third.left, 1f)
        assertTrue(third.top < tall.bottom)
        compose.onNode(hasScrollToIndexAction()).performScrollToIndex(60)
        compose.onNodeWithText("最新").assertIsDisplayed().performClick()
        compose.onNodeWithText("最新").assertIsSelected()
        compose.onNodeWithText("排序2 条目1").assertIsDisplayed()
        assertTrue(bounds("最新").bottom <= bounds("排序2 条目1").top)
    }

    @Test fun waterfallRetriesTheTailOnReentryAndExpandsTheFoldBeforeTheAppendedPage() {
        val reads = mutableListOf<Map<String, String>>()
        val source = object : BrowseDataSource {
            override suspend fun load(request: BrowseRequest): BrowsePage {
                reads += request.cursor
                fun row(text: String) = BrowseItem("重复", text, kind = BrowseKind.Text)
                if ("fold" in request.cursor) return BrowsePage(listOf(row("已展开")))
                if (request.page == 1) {
                    val fold = row("展开话题").copy(raw = buildJsonObject { put("fold_card_item", buildJsonObject {}) })
                    return BrowsePage(List(99) { row("前页$it") } + fold, mapOf("offset" to "next"), hasMore = true)
                }
                if (reads.size == 2) error("续页失败")
                return BrowsePage(List(9) { row("续页$it") } + row("后页"), retainDuplicates = true)
            }
        }
        val api = BiliApiClient()
        compose.setContent {
            MaterialTheme {
                BrowseScreen("topic", mapOf("id" to "7"), { _, _ -> }, api, dataSource = source,
                    modifier = Modifier.width(320.dp), smallCardWidth = 150f, dynamicsWaterfallFlow = true)
            }
        }
        val grid = compose.onNode(hasScrollToIndexAction())
        compose.onNodeWithText("前页0").assertIsDisplayed()
        grid.performScrollToIndex(99)
        compose.runOnIdle { assertEquals(2, reads.size) }
        grid.performScrollToIndex(0)
        compose.onNodeWithText("前页0").assertIsDisplayed()
        grid.performScrollToIndex(99)
        compose.runOnIdle { assertEquals(3, reads.size) }
        // Scroll into the appended page so the topic FAB cannot intercept the fold tap.
        grid.performScrollToIndex(100)
        compose.onNodeWithText("后页").assertIsDisplayed()
        compose.onNodeWithText("展开话题").assertIsDisplayed().assertIsEnabled().performClick()
        compose.onNodeWithText("已展开").assertIsDisplayed()
        compose.onNodeWithText("后页").assertIsDisplayed()
        compose.runOnIdle {
            assertEquals(4, reads.size)
            assertEquals(mapOf("offset" to "next"), reads[1])
            assertEquals(reads[1], reads[2])
            assertTrue("fold" in reads.last())
        }
    }

    @Test fun dynamicTabsReadTheDefaultKeepSeparatePagesAndOpenTheEditor() {
        val settings = MutableStateFlow(AppPreferences(buildJsonObject { put("defaultDynamicType", 2) }))
        val filters = DynamicFeedFilters(settings)
        val reads = CopyOnWriteArrayList<String>()
        val source = object : BrowseDataSource {
            override suspend fun load(request: BrowseRequest): BrowsePage {
                val type = request.parameters.getValue("type")
                reads.add(type)
                return BrowsePage(listOf(BrowseItem(type, "列表 $type", kind = BrowseKind.Dynamic)))
            }
        }
        val api = BiliApiClient()
        var destination: String? = null
        compose.setContent {
            MaterialTheme {
                BrowseScreen("dynamic", emptyMap(), { name, _ -> destination = name }, api,
                    dataSource = source, dynamicFilters = filters, showTopBar = false)
            }
        }
        compose.onNodeWithText("番剧").assertIsSelected()
        compose.onNodeWithText("列表 pgc").assertIsDisplayed()
        settings.value = AppPreferences()
        for ((label, type) in listOf("专栏" to "article", "UP" to "up", "全部" to "all", "投稿" to "video", "番剧" to "pgc")) {
            compose.onNodeWithText(label).performScrollTo().performClick()
            compose.onNodeWithText(label).assertIsSelected()
            compose.onNodeWithText("列表 $type").assertIsDisplayed()
        }
        compose.onNodeWithContentDescription("发布动态").performClick()
        compose.runOnIdle {
            assertEquals("dynamicEditor", destination)
            assertEquals(listOf("all", "article", "pgc", "up", "video"), reads.sorted())
        }
    }

    @Test fun leavingARetainedDynamicTabCancelsThePendingOpenAndAllowsAnotherTap() {
        val pager = HomePagerState(0)
        val gate = CompletableDeferred<Unit>()
        var opens = 0
        var cancelled = false
        val source = object : BrowseDataSource {
            override suspend fun load(request: BrowseRequest) = BrowsePage(listOf(detailPost))
            override suspend fun resolveDestination(item: BrowseItem, currentMid: Long?): Pair<String, Map<String, String>> {
                if (++opens == 1) {
                    try {
                        gate.await()
                    } finally {
                        cancelled = !gate.isCompleted
                    }
                }
                return "dynamicDetail" to item.arguments
            }
        }
        val api = BiliApiClient()
        compose.setContent {
            MaterialTheme {
                HomePager(pager, listOf(0, 1), HomeSpringDescription(), 0.0, userScrollEnabled = false) { index, active ->
                    if (index == 0) CompositionLocalProvider(LocalBrowsePageActive provides active) {
                        BrowseScreen("dynamic", emptyMap(), { route, args -> destinations += route to args },
                            api, dataSource = source, showTopBar = false)
                    } else Text("其他标签")
                }
            }
        }
        val comment = compose.onNodeWithText("评论")
        comment.performClick()
        compose.runOnIdle {
            assertEquals(1, opens)
            pager.snapToPage(1)
        }
        compose.onNodeWithText("其他标签").assertIsDisplayed()
        compose.runOnIdle {
            assertTrue(cancelled)
            gate.complete(Unit)
            pager.snapToPage(0)
        }
        compose.runOnIdle { assertTrue(destinations.isEmpty()) }
        comment.performClick()
        compose.runOnIdle {
            assertEquals(2, opens)
            assertEquals("dynamicDetail" to mapOf("id" to "52", "viewComment" to "true"), destinations.single())
        }
    }

    @Test fun dynamicCommentActionKeepsThePostIdAndOpensTheEmbeddedRepliesOnce() {
        val id = "9007199254740993"
        val subject = mapOf("oid" to "123", "type" to "17")
        val post = BrowseItem(id, "发布者", content = "动态内容", kind = BrowseKind.Dynamic,
            destination = "dynamicDetail", arguments = mapOf("id" to id), raw = buildJsonObject {
                put("basic", buildJsonObject { put("comment_id_str", "123"); put("comment_type", 17) })
                put("modules", buildJsonObject {
                    put("module_stat", buildJsonObject {
                        put("comment", buildJsonObject { put("count", 32) })
                        put("forward", buildJsonObject { put("count", 12000) })
                    })
                })
            })
        val calls = mutableListOf<BrowseRequest>()
        val source = object : BrowseDataSource {
            override suspend fun load(request: BrowseRequest): BrowsePage {
                if (request.route != "reply") return BrowsePage(listOf(post))
                calls += request
                return BrowsePage(List(32) { index ->
                    BrowseItem("${index + 1}", "读者", kind = BrowseKind.Reply, content = "动态评论 $index",
                        arguments = subject + ("root" to (index + 1).toString()))
                }, totalResults = 32)
            }
        }
        val api = BiliApiClient()
        compose.setContent {
            MaterialTheme {
                val page = remember { mutableStateOf("memberDynamics" to emptyMap<String, String>()) }
                BrowseScreen(page.value.first, page.value.second, { name, args ->
                    destinations += name to args
                    page.value = name to args
                }, api, dataSource = source, showTopBar = false, showRouteLinks = false, showRefreshControl = false)
            }
        }
        compose.onNodeWithText("1.2万").assertIsDisplayed()
        compose.onNodeWithContentDescription("评论").performClick()
        compose.onNodeWithText("动态评论 0").assertIsDisplayed()
        compose.runOnIdle {
            assertEquals("dynamicDetail" to mapOf("id" to id, "viewComment" to "true"), destinations.single())
            assertEquals(subject, calls.single().arguments)
        }
    }

    private val detailPost = BrowseItem("52", "发布者", content = "保留正文", kind = BrowseKind.Dynamic,
        raw = buildJsonObject {
            put("basic", buildJsonObject { put("comment_id_str", "123"); put("comment_type", 17) })
        })

    private fun detailList() = compose.onNode(hasScrollToIndexAction() and !hasAnyAncestor(hasScrollToIndexAction()))

    @Test fun dynamicActionBarKeepsTheComposerWhenDisabledAndJumpsWithoutReloading() {
        val showBar = mutableStateOf(false)
        val post = detailPost.copy(raw = buildJsonObject {
            put("basic", detailPost.raw.getValue("basic"))
            put("modules", buildJsonObject {
                put("module_stat", buildJsonObject {
                    put("forward", buildJsonObject { put("count", 5) })
                    put("comment", buildJsonObject { put("count", 7) })
                })
            })
        })
        var loads = 0
        val source = object : BrowseDataSource {
            override val capabilities = setOf("sendReply", "likeDynamic")
            override val replySettings get() = AppPreferences(buildJsonObject { put("showDynActionBar", showBar.value) })
            override suspend fun load(request: BrowseRequest): BrowsePage {
                if (request.route == "dynamicDetail") return BrowsePage(listOf(post))
                loads++
                return BrowsePage(emptyList(), totalResults = 0)
            }
        }
        val api = BiliApiClient()
        compose.setContent {
            MaterialTheme {
                BrowseScreen("dynamicDetail", mapOf("id" to "52"), { route, _ -> error(route) }, api,
                    dataSource = source, showTopBar = false, sessionKey = showBar.value.toString())
            }
        }
        compose.onNodeWithContentDescription("评论").assertIsDisplayed()
        compose.onNodeWithContentDescription("转发").assertDoesNotExist()
        compose.onNodeWithContentDescription("点赞").assertDoesNotExist()
        compose.onNodeWithText("分享").assertDoesNotExist()
        compose.runOnIdle { showBar.value = true }
        compose.onNode(hasContentDescription("转发") and hasText("5")).assertIsDisplayed()
        compose.onNodeWithContentDescription("点赞").assertIsDisplayed()
        compose.onNodeWithText("分享").assertIsDisplayed()
        val body = compose.onNodeWithText("保留正文").assertIsDisplayed()
        compose.onNode(hasContentDescription("评论") and hasText("7")).performClick()
        compose.onNodeWithText("评论 0").assertIsSelected()
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        if (context.resources.configuration.orientation == Configuration.ORIENTATION_PORTRAIT) body.assertIsNotDisplayed()
        else body.assertIsDisplayed()
        compose.runOnIdle { assertEquals(2, loads) }
    }

    @Test fun dynamicTabsLoadOnSelectionRetainScrollAndOpenTheRightTargets() {
        val calls = mutableListOf<Pair<Boolean, Int>>()
        val source = object : BrowseDataSource {
            override suspend fun load(request: BrowseRequest) = if (request.route == "dynamicDetail") {
                BrowsePage(listOf(detailPost))
            } else BrowsePage(emptyList(), totalResults = 0)

            override suspend fun dynamicList(id: String, reposts: Boolean, page: Int, uidOffset: Long?, offset: String?): DynamicListPage {
                assertEquals("52", id)
                calls += reposts to page
                if (reposts) return when (calls.count { it.first }) {
                    1 -> error("转发读取失败")
                    2 -> DynamicListPage(emptyList(), 0, false)
                    else -> DynamicListPage(listOf(DynamicListRow(72, "转发作者", "", repostId = "77",
                        time = "转发时间", content = listOf(DynamicListNode("转发正文")))), 1, false)
                }
                if (page == 1) return DynamicListPage(List(50) { DynamicListRow(it + 1L, "读者$it", "") }, 51, true)
                assertEquals(50L, uidOffset)
                return DynamicListPage(listOf(DynamicListRow(99, "最后一位", "")), 51, false)
            }
        }
        val api = BiliApiClient()
        compose.setContent {
            MaterialTheme {
                BrowseScreen("dynamicDetail", mapOf("id" to "52", "viewComment" to "true"),
                    { route, args -> destinations += route to args }, api, dataSource = source, showTopBar = false)
            }
        }
        compose.onNodeWithText("评论 0").assertIsSelected()
        compose.onNodeWithText("最热评论").assertIsDisplayed()
        compose.runOnIdle { assertTrue(calls.isEmpty()) }
        compose.onNodeWithText("赞").performClick()
        compose.onNodeWithText("读者0").performClick()
        val likes = compose.onNode(hasScrollToIndexAction() and hasAnyDescendant(hasText("读者", substring = true)) and
            !hasAnyDescendant(hasScrollToIndexAction()))
        likes.performScrollToIndex(49)
        compose.runOnIdle { assertEquals(listOf(false to 1, false to 2), calls) }
        // The appended row can still be outside the lazy list's composed viewport.
        likes.performScrollToIndex(50)
        compose.onNodeWithText("最后一位").performScrollTo().assertIsDisplayed()
        compose.onNode(SemanticsMatcher.expectValue(SemanticsProperties.Selected, false) and hasText("转发")).performClick()
        compose.onNodeWithText("转发读取失败").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("点击重试").performScrollTo().performClick()
        compose.onNodeWithText("转发 0").assertIsSelected()
        compose.onNodeWithText("点击重试").performScrollTo().performClick()
        compose.onNodeWithText("转发作者", useUnmergedTree = true).performTouchInput { click() }
        compose.onNodeWithText("转发时间", useUnmergedTree = true).performTouchInput { click() }
        compose.onNodeWithText("转发正文", useUnmergedTree = true).performTouchInput { click() }
        compose.onNodeWithText("赞 51").performClick()
        compose.onNodeWithText("最后一位").assertIsDisplayed()
        compose.onNodeWithText("赞 51").performClick()
        compose.onNodeWithText("读者0").assertIsDisplayed()
        compose.onNodeWithText("评论 0").performClick()
        compose.onNodeWithText("还没有评论").assertIsDisplayed()
        compose.runOnIdle {
            assertEquals(listOf(false to 1, false to 2, true to 1, true to 1, true to 1, false to 1), calls)
            assertEquals(listOf("member" to mapOf("mid" to "1"), "member" to mapOf("mid" to "72"),
                "dynamicDetail" to mapOf("id" to "77"), "dynamicDetail" to mapOf("id" to "77")), destinations.toList())
        }
    }

    @Test fun landscapeReselectReturnsToTheFirstVisibleRepostWithoutRefetchingHiddenPages() {
        val offsets = mutableListOf<String?>()
        val source = object : BrowseDataSource {
            override suspend fun load(request: BrowseRequest) =
                BrowsePage(if (request.route == "dynamicDetail") listOf(detailPost) else emptyList())

            override suspend fun dynamicList(id: String, reposts: Boolean, page: Int, uidOffset: Long?, offset: String?): DynamicListPage {
                assertTrue(reposts)
                offsets += offset
                if (page == 1) return DynamicListPage(emptyList(), 41, true, "hidden")
                return DynamicListPage(List(40) { DynamicListRow(it + 1L, "作者$it", "", repostId = "$it") }, 41, false)
            }
        }
        val api = BiliApiClient()
        compose.setContent {
            val config = Configuration(LocalConfiguration.current).apply { orientation = Configuration.ORIENTATION_LANDSCAPE }
            CompositionLocalProvider(LocalConfiguration provides config) {
                MaterialTheme {
                    BrowseScreen("dynamicDetail", mapOf("id" to "52"), { _, _ -> }, api, dataSource = source, showTopBar = false)
                }
            }
        }
        compose.onNode(SemanticsMatcher.expectValue(SemanticsProperties.Selected, false) and hasText("转发")).performClick()
        compose.onNodeWithText("作者0").assertIsDisplayed()
        compose.onNode(hasScrollToIndexAction()).performScrollToIndex(39)
        compose.onNodeWithText("作者39").assertIsDisplayed()
        val tab = compose.onNodeWithText("转发 41")
        tab.assertIsSelected().performClick()
        compose.onNodeWithText("作者0").assertIsDisplayed()
        tab.performClick()
        compose.runOnIdle { assertEquals(listOf(null, "hidden"), offsets) }
    }

    @Test fun pendingCommentSubjectKeepsLikesAcrossResolutionAndRetriesTheLastRowAfterRefresh() {
        val subject = CompletableDeferred<Unit>()
        val pages = mutableListOf<Int>()
        val source = object : BrowseDataSource {
            override suspend fun load(request: BrowseRequest): BrowsePage {
                if (request.route == "reply") return BrowsePage(emptyList(), totalResults = 3)
                if ("detailToken" in request.arguments) return BrowsePage(
                    listOf(detailPost.copy(raw = buildJsonObject {})), suppliedDynamic = true)
                subject.await()
                return BrowsePage(listOf(detailPost))
            }

            override suspend fun dynamicList(id: String, reposts: Boolean, page: Int, uidOffset: Long?, offset: String?): DynamicListPage {
                assertFalse(reposts)
                pages += page
                if (page == 2 && pages.size == 2) error("翻页失败")
                return DynamicListPage(listOf(DynamicListRow(page.toLong(), "用户$page", "")), 2, page == 1)
            }
        }
        val api = BiliApiClient()
        compose.setContent {
            MaterialTheme {
                BrowseScreen("dynamicDetail", mapOf("id" to "52", "detailToken" to "fixture", "viewComment" to "true"),
                    { _, _ -> }, api, dataSource = source, showTopBar = false)
            }
        }
        compose.onNodeWithText("赞").performClick()
        compose.onNodeWithText("用户1").assertIsDisplayed()
        compose.runOnIdle { assertEquals(listOf(1, 2), pages) }
        compose.onNodeWithText("赞 2").assertIsSelected().performClick()
        compose.onNodeWithText("用户2").assertIsDisplayed()
        compose.runOnIdle { subject.complete(Unit) }
        compose.onNodeWithText("评论 3").assertExists()
        compose.onNodeWithText("赞 2").assertIsSelected()
        compose.onNodeWithText("用户2").assertIsDisplayed()
        compose.runOnIdle { assertEquals(listOf(1, 2, 1, 2), pages) }
    }

    private val articleOrientation = mutableStateOf(Configuration.ORIENTATION_PORTRAIT)

    private fun detailClient(paragraphs: Int): OkHttpClient {
        val content = (1..paragraphs).joinToString(",") {
            """{"para_type":1,"text":{"nodes":[{"word":{"words":"专栏正文 $it"}}]}}"""
        }
        return OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            val body = when (request.url.encodedPath) {
                BiliEndpoints.userInfo -> """{"code":0,"data":{"wbi_img":{
                    "img_url":"https://example.invalid/0123456789abcdef0123456789abcdef.png",
                    "sub_url":"https://example.invalid/fedcba9876543210fedcba9876543210.png"}}}"""
                BiliEndpoints.opusDetail -> """{"code":0,"data":{"item":{
                    "id_str":"88","basic":{"comment_id_str":"123","comment_type":12},"modules":[
                    {"module_type":"MODULE_TYPE_TITLE","module_title":{"text":"专栏标题"}},
                    {"module_type":"MODULE_TYPE_AUTHOR","module_author":{"name":"专栏作者"}},
                    {"module_type":"MODULE_TYPE_CONTENT","module_content":{"paragraphs":[$content]}},
                    {"module_type":"MODULE_TYPE_STAT","module_stat":{"comment":{"count":7}}}
                ]}}}"""
                BiliEndpoints.bgmDetail -> """{"code":0,"data":{"music_title":"分栏歌曲"}}"""
                else -> error("Unexpected detail request")
            }
            Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(200)
                .message("OK").body(body.toResponseBody()).build()
        }.build()
    }

    @OptIn(ExperimentalTestApi::class)
    private fun withArticle(
        args: Map<String, String>, paragraphs: Int = 1, replies: () -> BrowsePage,
        verify: (StateRestorationTester) -> Unit,
    ) = runBlocking {
        withIsolatedAppGraph(detailClient(paragraphs)) { graph ->
            val key = graph.sessions.guestMainKey
            val page = graph.replyRepository(key)
            val publications = DynamicPublications(page, graph.settings.preferences, null) { true }
            val source = object : BrowseDataSource {
                override suspend fun load(request: BrowseRequest) = replies()
            }
            val restoration = StateRestorationTester(compose)
            restoration.setContent {
                val config = Configuration(LocalConfiguration.current).apply { orientation = articleOrientation.value }
                CompositionLocalProvider(LocalConfiguration provides config) {
                    MaterialTheme {
                        ArticleScreen(page, graph.api, mapOf("id" to "88", "type" to "opus") + args, source,
                            key, graph.settings, rememberRootFeedbackState(), null, historyApi = { null },
                            navigate = { route, params -> destinations += route to params }, onBack = {},
                            shareToMessage = { _, _ -> error("Unexpected share") }, publications = publications)
                    }
                }
            }
            compose.waitUntil(10_000) {
                compose.onAllNodes(hasContentDescription("评论") and hasText("7")).fetchSemanticsNodes().isNotEmpty()
            }
            verify(restoration)
        }
    }

    @OptIn(ExperimentalTestApi::class)
    @Test fun articleCommentEntryStaysAtTheHeaderAcrossRetryEmptyAndShortReplies() {
        var loads = 0
        withArticle(mapOf("viewComment" to "false"), replies = {
            when (++loads) {
                1 -> error("专栏评论加载失败")
                2 -> BrowsePage(emptyList())
                else -> BrowsePage(listOf(BrowseItem("45", "读者", content = "一条留言", kind = BrowseKind.Reply)))
            }
        }) { restoration ->
            val author = compose.onNodeWithText("专栏作者")
            val barTitle = compose.onNode(hasText("专栏标题") and !hasAnyAncestor(hasScrollToIndexAction()))
            fun atComments(text: String) {
                author.assertIsNotDisplayed()
                barTitle.assertIsDisplayed()
                compose.onNodeWithText(text).assertIsDisplayed()
            }
            atComments("专栏评论加载失败")
            compose.onNodeWithText("重试").performClick()
            atComments("还没有评论")
            compose.onNodeWithText("刷新").performClick()
            atComments("一条留言")
            detailList().performScrollToIndex(0)
            author.assertIsDisplayed()
            barTitle.assertDoesNotExist()
            restoration.emulateSavedInstanceStateRestore()
            author.assertIsDisplayed()
            compose.onNodeWithContentDescription("评论").performClick()
            atComments("一条留言")
            compose.runOnIdle { assertEquals(3, loads) }
        }
    }

    @Test fun landscapeDetailsShareTheSavedRatioAndResetAnOpenSlider() = runBlocking {
        val mounted = mutableStateOf<Pair<AppGraph, String>?>(null)
        val source = object : BrowseDataSource {
            override suspend fun load(request: BrowseRequest) =
                BrowsePage(if (request.route == "dynamicDetail") listOf(detailPost) else emptyList())
        }
        compose.setContent {
            val (graph, screen) = mounted.value ?: return@setContent
            val config = Configuration(LocalConfiguration.current).apply { orientation = Configuration.ORIENTATION_LANDSCAPE }
            CompositionLocalProvider(LocalConfiguration provides config) {
                MaterialTheme {
                    val feedback = rememberRootFeedbackState()
                    when (screen) {
                        "dynamicDetail" -> BrowseScreen(screen, mapOf("id" to "52"), { _, _ -> }, graph.api,
                            dataSource = source, searchSettings = graph.settings, showTopBar = false, onBack = {})
                        "article" -> {
                            val key = graph.sessions.guestMainKey
                            val page = remember { graph.replyRepository(key) }
                            val publications = viewModel<DynamicPublications> {
                                DynamicPublications(page, graph.settings.preferences, null) { true }
                            }
                            ArticleScreen(page, graph.api, mapOf("id" to "88", "type" to "opus"), source,
                                key, graph.settings, feedback, null, historyApi = { null }, navigate = { _, _ -> },
                                onBack = {}, shareToMessage = { _, _ -> }, publications = publications)
                        }
                        "musicDetail" -> ToolsScreen("/musicDetail", mapOf("musicId" to "MA88"), { _, _ -> },
                            feedback, graph.operationScope, repository = graph.repository, settings = graph.settings)
                        else -> error("Unexpected detail route")
                    }
                }
            }
        }
        val slider = compose.onNodeWithContentDescription("页面比例")
        fun open(expected: Float) {
            compose.onNodeWithContentDescription("页面比例调节").performClick()
            val range = slider.fetchSemanticsNode().config[SemanticsProperties.ProgressBarRangeInfo]
            assertEquals(expected, range.current, .001f)
            assertEquals(0.1f..0.9f, range.range)
            assertEquals(79, range.steps)
        }
        fun save(graph: AppGraph, value: Double) {
            slider.performSemanticsAction(SemanticsActions.SetProgress) { it(value.toFloat()) }
            compose.waitUntil(10_000) {
                graph.settings.preferences.value.double("dynamicDetailRatioV2") == value
            }
            pressBack()
            slider.assertDoesNotExist()
        }
        withIsolatedAppGraphStorage(detailClient(1)) { storage ->
            storage.withGraph { graph ->
                compose.runOnIdle { mounted.value = graph to "dynamicDetail" }
                compose.onNodeWithText("保留正文").assertIsDisplayed()
                val width = detailList().fetchSemanticsNode().boundsInRoot.width
                open(.6f)
                save(graph, .35)
                assertTrue(detailList().fetchSemanticsNode().boundsInRoot.width > width)
                compose.runOnIdle { mounted.value = graph to "article" }
                compose.waitUntil(10_000) { compose.onAllNodes(hasText("专栏作者")).fetchSemanticsNodes().isNotEmpty() }
                open(.35f)
                save(graph, .72)
                compose.runOnIdle { mounted.value = null }
                compose.waitForIdle()
            }
            storage.withGraph { graph ->
                assertEquals(.72, graph.settings.preferences.value.double("dynamicDetailRatioV2"), 0.0)
                compose.runOnIdle { mounted.value = graph to "musicDetail" }
                compose.waitUntil(10_000) { compose.onAllNodes(hasText("分栏歌曲")).fetchSemanticsNodes().isNotEmpty() }
                open(.72f)
                graph.settings.resetSettings()
                slider.assertDoesNotExist()
                open(.6f)
                save(graph, .4)
                compose.runOnIdle { mounted.value = null }
                compose.waitForIdle()
            }
        }
    }

    @OptIn(ExperimentalTestApi::class)
    @Test fun articleCommentButtonCollapsesLongContentAndLandscapeClearsTheCenter() {
        withArticle(emptyMap(), paragraphs = 80, replies = { BrowsePage(emptyList()) }) {
            val body = compose.onNodeWithText("专栏正文 1")
            val comments = compose.onNodeWithContentDescription("评论")
            body.assertIsDisplayed()
            comments.performClick()
            body.assertIsNotDisplayed()
            compose.onNodeWithText("还没有评论").assertIsDisplayed()
            compose.runOnIdle { articleOrientation.value = Configuration.ORIENTATION_LANDSCAPE }
            comments.performClick()
            body.assertIsDisplayed()
            compose.onNodeWithText("还没有评论").assertIsDisplayed()
            compose.runOnIdle { articleOrientation.value = Configuration.ORIENTATION_PORTRAIT }
            body.assertIsDisplayed()
            compose.onNodeWithText("还没有评论").assertIsNotDisplayed()
        }
    }

    @OptIn(ExperimentalTestApi::class)
    @Test fun articleRootAnchorAndCommentButtonUseSeparateScrollPositions() {
        withArticle(mapOf("rootRpId" to "26"), replies = {
            BrowsePage(List(40) {
                BrowseItem((it + 1).toString(), "读者", content = "专栏留言 $it", kind = BrowseKind.Reply)
            }, totalResults = 40)
        }) {
            compose.onNodeWithText("专栏留言 25").assertIsDisplayed()
            compose.onNodeWithText("专栏作者").assertIsNotDisplayed()
            compose.onNodeWithContentDescription("评论").performClick()
            compose.onNodeWithText("专栏留言 0").assertIsDisplayed()
            compose.onNodeWithText("专栏作者").assertIsNotDisplayed()
            compose.runOnIdle { assertTrue(destinations.isEmpty()) }
        }
    }

    @OptIn(ExperimentalTestApi::class)
    @Test fun dynamicCommentEntryKeepsThePostCollapsedThroughErrorEmptyAndShortPages() {
        var loads = 0
        val source = object : BrowseDataSource {
            override suspend fun load(request: BrowseRequest): BrowsePage {
                if (request.route == "dynamicDetail") return BrowsePage(listOf(detailPost))
                return when (++loads) {
                    1 -> error("评论加载失败")
                    2 -> BrowsePage(emptyList())
                    else -> BrowsePage(listOf(BrowseItem("45", "读者", content = "仅一条评论",
                        kind = BrowseKind.Reply, arguments = request.arguments + ("root" to "45"))))
                }
            }
        }
        val api = BiliApiClient()
        val restoration = StateRestorationTester(compose)
        restoration.setContent {
            MaterialTheme {
                BrowseScreen("dynamicDetail", mapOf("id" to "52", "viewComment" to "true"), { _, _ -> },
                    api, dataSource = source, showTopBar = false)
            }
        }
        val context = androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().targetContext
        val portrait = context.resources.configuration.orientation == android.content.res.Configuration.ORIENTATION_PORTRAIT
        val body = compose.onNodeWithText("保留正文")
        fun checkPage(text: String) {
            compose.onNodeWithText(text).assertIsDisplayed()
            if (portrait) body.assertIsNotDisplayed() else body.assertIsDisplayed()
        }
        checkPage("评论加载失败")
        compose.onNodeWithText("重试").performClick()
        checkPage("还没有评论")
        compose.onNodeWithText("刷新").performClick()
        checkPage("仅一条评论")
        if (portrait) detailList().performScrollToIndex(0)
        body.assertIsDisplayed()
        restoration.emulateSavedInstanceStateRestore()
        body.assertIsDisplayed()
        compose.runOnIdle { assertEquals(3, loads) }
    }

    private fun showAnchoredPost(child: String? = null): LazyListState {
        val root = "9007199254740993"
        val args = buildMap {
            put("id", "52")
            put("comment_root_id", root)
            if (child != null) put("comment_secondary_id", child)
        }
        val list = LazyListState()
        show("dynamicDetail", args, list) { request ->
            if (request.route == "dynamicDetail") return@show BrowsePage(listOf(detailPost))
            BrowsePage(List(40) { index ->
                val id = if (index == 25) root else (index + 1).toString()
                BrowseItem(id, "读者", content = "锚点评论 $index", kind = BrowseKind.Reply,
                    arguments = mapOf("oid" to "123", "type" to "17", "root" to id))
            }, totalResults = 40)
        }
        return list
    }

    @Test fun dynamicRootAnchorScrollsInsideTheReplyListWithoutCountingThePost() {
        val list = showAnchoredPost()
        compose.onNodeWithText("锚点评论 25").assertIsDisplayed()
        compose.runOnIdle {
            val visible = list.layoutInfo.visibleItemsInfo
            val sort = visible.single { it.key == "reply-sort" }
            assertEquals(0, sort.index)
            assertTrue(visible.single { it.index == 26 }.offset >= sort.offset + sort.size)
            assertTrue(destinations.isEmpty())
        }
    }

    @Test fun dynamicChildOpensOnceWhenItsRootEntersTheReplyListViewport() {
        val child = "9007199254740995"
        val list = showAnchoredPost(child)
        compose.onNodeWithText("锚点评论 0").assertIsDisplayed()
        compose.runOnIdle {
            assertTrue(destinations.isEmpty())
            list.requestScrollToItem(26)
        }
        compose.runOnIdle {
            assertEquals("replyDetail" to mapOf("oid" to "123", "type" to "17",
                "root" to "9007199254740993", "secondRpId" to child), destinations.single())
            list.requestScrollToItem(0)
        }
        compose.runOnIdle { list.requestScrollToItem(26) }
        compose.runOnIdle { assertEquals(1, destinations.size) }
    }

    @Test fun dynamicPullRefreshReplacesFailedRepliesAndRetriesWithoutRefetchingThePost() {
        val requests = mutableListOf<String>()
        val source = object : BrowseDataSource {
            override suspend fun load(request: BrowseRequest): BrowsePage {
                requests += request.route
                if (request.route == "dynamicDetail") return BrowsePage(listOf(detailPost))
                if (requests.size == 3) error("评论刷新失败")
                return BrowsePage(listOf(BrowseItem("45", "读者", content = "评论版本${requests.size}",
                    kind = BrowseKind.Reply, arguments = request.arguments + ("root" to "45"))))
            }
        }
        val api = BiliApiClient()
        compose.setContent {
            MaterialTheme {
                BrowseScreen("dynamicDetail", mapOf("id" to "52"), { _, _ -> }, api, dataSource = source,
                    showTopBar = false, smallCardWidth = 150f)
            }
        }
        compose.onNodeWithText("评论版本2").assertIsDisplayed()
        val list = detailList()
        val context = androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().targetContext
        if (context.resources.configuration.orientation == android.content.res.Configuration.ORIENTATION_PORTRAIT) {
            assertTrue(list.fetchSemanticsNode().boundsInRoot.width <= 301 * context.resources.displayMetrics.density)
        }
        list.performTouchInput { swipeDown() }
        compose.onNodeWithText("评论刷新失败").assertIsDisplayed()
        compose.onNodeWithText("保留正文").assertIsDisplayed()
        compose.onNodeWithText("评论版本2").assertDoesNotExist()
        compose.onNodeWithText("重试").performClick()
        compose.onNodeWithText("评论版本4").assertIsDisplayed()
        compose.runOnIdle { assertEquals(listOf("dynamicDetail", "reply", "reply", "reply"), requests) }
    }

    @Test fun dynamicTextLongPressAndTopicDoNotTriggerMediaPlayback() {
        val body = (1..8).joinToString("\n") { "动态正文 $it" }
        val post = BrowseItem("52", "发布者", content = body, kind = BrowseKind.Dynamic,
            destination = "dynamicDetail", arguments = mapOf("id" to "52"), raw = buildJsonObject {
                put("type", "DYNAMIC_TYPE_LIVE")
                put("modules", buildJsonObject {
                    put("module_dynamic", buildJsonObject {
                        put("topic", buildJsonObject { put("id", 42); put("name", "直播话题") })
                        put("major", buildJsonObject {
                            put("live", buildJsonObject { put("id", 13); put("title", "直播封面") })
                        })
                    })
                    put("module_interaction", buildJsonObject {
                        put("items", JsonArray(listOf(buildJsonObject {
                            put("type", 1)
                            put("desc", buildJsonObject {
                                put("rich_text_nodes", JsonArray(listOf(buildJsonObject { put("orig_text", "互动摘要") })))
                            })
                        })))
                    })
                })
            })
        show("dynamic", emptyMap()) { BrowsePage(listOf(post)) }
        compose.onNodeWithText("直播话题").performClick()
        compose.runOnIdle { assertEquals("topic" to mapOf("id" to "42", "name" to "直播话题"), destination) }
        compose.onNodeWithText(body, useUnmergedTree = true).performTouchInput { longClick() }
        compose.onNodeWithText("直播封面").assertIsDisplayed()
        pressBack()
        compose.onNodeWithText("查看更多").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("互动摘要", useUnmergedTree = true).performScrollTo().assertIsDisplayed()
        compose.runOnIdle { assertEquals(1, destinations.size) }
    }

    @Test fun hiddenDynamicTailLoadsTheNextPageAndOnlyAppearsAfterUnfold() {
        val parent = BrowseItem("1", "原动态", kind = BrowseKind.Dynamic, raw = buildJsonObject {
            put("modules", buildJsonObject { put("module_fold", buildJsonObject {
                put("ids", JsonArray(listOf(JsonPrimitive("2"))))
                put("statement", "展开同组动态")
            }) })
        })
        val child = BrowseItem("2", "组内动态", kind = BrowseKind.Dynamic, raw = buildJsonObject { put("visible", false) })
        val source = object : BrowseDataSource {
            override suspend fun load(request: BrowseRequest) = if (request.page == 1) {
                BrowsePage(listOf(parent, child), mapOf("offset" to "next"), hasMore = true)
            } else BrowsePage(listOf(BrowseItem("3", "下一页", kind = BrowseKind.Dynamic)))
        }
        val api = BiliApiClient()
        compose.setContent {
            MaterialTheme {
                BrowseScreen("dynamic", emptyMap(), { _, _ -> }, api, dataSource = source,
                    showTopBar = false, showRouteLinks = false, dynamicsWaterfallFlow = true)
            }
        }
        compose.onNodeWithText("下一页").assertIsDisplayed()
        compose.onNodeWithText("组内动态").assertDoesNotExist()
        compose.onNodeWithText("展开同组动态").performClick()
        compose.onNodeWithText("组内动态").assertIsDisplayed()
        compose.onNodeWithText("展开同组动态").assertDoesNotExist()
    }

    @Test fun topicRetriesEmptyAndFailedPagesUsingTheSelectedSort() {
        var reads = 0
        show("topic", mapOf("id" to "7")) { request ->
            when (++reads) {
                1 -> BrowsePage(emptyList(), topicSortBy = 7, topicSortOptions = listOf("7" to "热门"))
                2 -> error("刷新失败")
                else -> {
                    assertEquals("7", request.filters["sort_by"])
                    assertEquals("", request.cursor["offset"])
                    BrowsePage(listOf(BrowseItem("1", "恢复内容", kind = BrowseKind.Text)))
                }
            }
        }
        compose.onNodeWithText("没有数据").assertExists()
        compose.onNodeWithText("点击重试").performClick()
        compose.onNodeWithText("刷新失败").assertExists()
        compose.onNodeWithText("点击重试").performClick()
        compose.onNodeWithText("恢复内容").assertIsDisplayed()
        assertEquals(3, reads)
    }

    @Test fun retryAfterRefreshReplacesTheWholeMemberPageEvenWithRetainedRows() {
        val pages = mutableListOf<Int>()
        show("member", mapOf("mid" to "42")) { request ->
            pages += request.page
            when (pages.size) {
                1 -> BrowsePage(listOf(BrowseItem("old", "原资料", kind = BrowseKind.Text)))
                2 -> error("刷新失败")
                else -> BrowsePage(listOf(BrowseItem("new", "新资料", kind = BrowseKind.Text)))
            }
        }
        compose.onNodeWithText("原资料").assertExists()
        compose.onNodeWithText("刷新").performClick()
        compose.onNodeWithText("刷新失败").assertExists()
        compose.onNodeWithText("重试").performClick()
        compose.onNodeWithText("新资料").assertExists()
        compose.onNodeWithText("原资料").assertDoesNotExist()
        assertEquals(listOf(1, 1, 1), pages)
    }

    @Test fun fansRefreshDenialRemovesOldRowsAndRetryUsesTheNewResponse() {
        val pages = mutableListOf<Int>()
        show("fans", mapOf("mid" to "42")) { request ->
            pages += request.page
            when (pages.size) {
                1 -> BrowsePage(listOf(member))
                2 -> error("用户已隐藏粉丝列表")
                else -> BrowsePage(listOf(member.copy(id = "84", title = "新粉丝")))
            }
        }
        compose.onNodeWithText("示例作者").assertExists()
        compose.onNodeWithText("刷新").performClick()
        compose.onNodeWithText("用户已隐藏粉丝列表").assertExists()
        compose.onNodeWithText("示例作者").assertDoesNotExist()
        compose.onNodeWithText("重试").performClick()
        compose.onNodeWithText("新粉丝").assertExists()
        assertEquals(listOf(1, 1, 1), pages)
    }

    private fun waitForFolder() {
        compose.waitUntil(10_000) {
            compose.onAllNodes(hasContentDescription("页码顺序")).fetchSemanticsNodes(
                atLeastOneRootRequired = false,
            ).isNotEmpty()
        }
    }

    @Test fun favoriteGridRoutesSearchAndFolderResultsToTheVideoTab() {
        val result = mutableStateOf<Map<String, String>?>(null)
        var requests = 0
        val api = BiliApiClient()
        val data = object : BrowseDataSource {
            override suspend fun load(request: BrowseRequest): BrowsePage {
                requests++
                return BrowsePage(listOf(BrowseItem("7", "默认收藏夹", kind = BrowseKind.Folder,
                    destination = "favoriteFolder", arguments = mapOf("id" to "7"),
                    raw = buildJsonObject { put("title", "默认收藏夹"); put("media_count", 12); put("attr", 1) })))
            }
        }
        compose.setContent {
            MaterialTheme {
                BrowseScreen("/fav", emptyMap(), { route, args -> destinations += route to args }, api,
                    currentMid = 42L, dataSource = data, showTopBar = false, pickerResult = result.value,
                    onPickerResultConsumed = { result.value = null })
            }
        }
        compose.onNodeWithText("我的收藏").assertIsDisplayed()
        compose.onNodeWithText("视频").assertIsSelected().performClick()
        compose.onNodeWithText("12个内容").assertIsDisplayed()
        compose.onNodeWithText("私密").assertIsDisplayed()
        compose.onNodeWithContentDescription("搜索").performClick()
        compose.runOnIdle {
            assertEquals("favSearch" to mapOf("mediaId" to "7", "title" to "默认收藏夹", "count" to "12",
                "type" to "1", "isOwner" to "true"), destination)
        }
        compose.onNodeWithContentDescription("新建收藏夹").performClick()
        compose.runOnIdle {
            assertEquals("createFav", destination?.first)
            result.value = mapOf("folder" to """{"id":8,"title":"新建夹","media_count":5,"attr":0}""")
        }
        compose.onNodeWithText("新建夹").assertIsDisplayed().performClick()
        compose.runOnIdle {
            assertEquals("favoriteFolder", destination?.first)
            assertEquals("8", destination?.second?.get("mediaId"))
            result.value = mapOf("deletedFolderId" to "8")
        }
        compose.onNodeWithText("新建夹").assertDoesNotExist()
        compose.onNodeWithContentDescription("收藏夹排序").performClick()
        compose.onNodeWithText("收藏夹排序").assertIsDisplayed()
        pressBack()
        compose.onNodeWithText("默认收藏夹").assertIsDisplayed()
        compose.runOnIdle { assertEquals(1, requests); assertEquals(null, result.value) }
    }

    @Test fun privateDefaultFolderAllowsEditingButNotSharingOrDeleting() {
        show("favoriteFolder", mapOf("id" to "7")) {
            BrowsePage(emptyList(), header = BrowseItem("7", "默认收藏夹", kind = BrowseKind.Text,
                metadata = BrowseCardMetadata(ownerMid = 42L), raw = buildJsonObject { put("attr", 1) }))
        }
        waitForFolder()
        compose.onNodeWithText("默认收藏夹").assertIsDisplayed()
        compose.onNodeWithContentDescription("分享").assertDoesNotExist()
        compose.onNodeWithContentDescription("收藏").assertDoesNotExist()
        compose.onNodeWithContentDescription("更多").performClick()
        compose.onNodeWithText("清除失效内容").assertIsDisplayed()
        compose.onNodeWithText("分享至动态").assertDoesNotExist()
        compose.onNodeWithText("删除").assertDoesNotExist()
        compose.onNodeWithText("编辑信息").performClick()
        compose.runOnIdle { assertEquals("createFav" to mapOf("mediaId" to "7"), destination) }
    }

    @Test fun publicFolderExposesTheSameSubscriptionStateOnCoverAndMenu() {
        show("favoriteFolder", mapOf("id" to "8")) {
            BrowsePage(emptyList(), header = BrowseItem("8", "公开夹", kind = BrowseKind.Text,
                metadata = BrowseCardMetadata(ownerMid = 55L), raw = buildJsonObject {
                    put("attr", 2); put("fav_state", 1)
                }))
        }
        waitForFolder()
        compose.onNodeWithContentDescription("分享").assertIsDisplayed()
        compose.onNodeWithContentDescription("取消收藏").assertIsDisplayed()
        compose.onNodeWithContentDescription("更多").performClick()
        compose.onNodeWithText("取消收藏").assertIsDisplayed()
        compose.onNodeWithText("编辑信息").assertDoesNotExist()
        compose.onNodeWithText("删除").assertDoesNotExist()
        compose.onNodeWithText("分享至动态").performClick()
        compose.onNodeWithText("立即发布").assertIsDisplayed()
        compose.onNodeWithText("说点什么吧").performClick()
        compose.waitUntil(10_000) {
            compose.onAllNodes(hasSetTextAction()).fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithText("发布").assertIsDisplayed()
        compose.onNodeWithContentDescription("@").assertIsDisplayed()
        compose.onNodeWithText("同时评论").assertDoesNotExist()
        compose.onNode(hasContentDescription("返回") and hasAnySibling(hasText("分享至动态"))).performClick()
        compose.runOnIdle { assertEquals(null, destination) }
    }

    @Test fun favoriteFolderOwnerCanSelectAllCancelAndOpenManualSort() {
        show("favoriteFolder", mapOf("mediaId" to "7")) {
            BrowsePage(listOf(1, 2).map { id ->
                BrowseItem(id.toString(), "收藏视频$id", raw = buildJsonObject { put("id", id); put("type", 2) })
            }, header = BrowseItem("7", "示例收藏", kind = BrowseKind.Text,
                metadata = BrowseCardMetadata(ownerMid = 42L), raw = buildJsonObject {
                    put("id", 7); put("mid", 42); put("attr", 2); put("media_count", 2)
                }), totalResults = 2)
        }
        waitForFolder()
        compose.onNodeWithText("收藏视频1").performTouchInput { longClick() }
        compose.onNodeWithText("已选: 1").assertIsDisplayed()
        compose.onNodeWithText("全选").performClick()
        compose.onNodeWithText("已选: 2").assertIsDisplayed()
        compose.onNodeWithText("删除").performClick()
        compose.onNodeWithText("确认删除所选收藏吗？").assertIsDisplayed()
        compose.onNodeWithText("取消").performClick()
        compose.onNodeWithText("确认删除所选收藏吗？").assertDoesNotExist()
        pressBack()
        compose.onNodeWithContentDescription("更多").performClick()
        compose.onNodeWithText("排序").performClick()
        compose.onNodeWithText("排序: 示例收藏").assertIsDisplayed()
        compose.onNodeWithText("完成").performClick()
        compose.onNodeWithText("示例收藏").assertIsDisplayed()
        compose.runOnIdle { assertEquals(null, destination) }
    }

    @androidx.annotation.OptIn(UnstableApi::class)
    @Test fun courseSeasonStarRemainsAvailableWithoutAnEpisodeStream() {
        val show = mutableStateOf(true)
        val notices = mutableListOf<String>()
        MockWebServer().use { server ->
            server.dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse {
                    val body = when (request.url.encodedPath) {
                        BiliEndpoints.pugvInfo -> """{"code":0,"data":{"title":"课程名称","subtitle":"课程副标题","season_id":88,"user_status":{"favored":1},"episodes":[{"id":10,"cid":101,"aid":170001}]}}"""
                        BiliEndpoints.delFavPugv -> """{"code":0}"""
                        else -> """{"code":-400,"message":"无法播放"}"""
                    }
                    return MockResponse.Builder().addHeader("Content-Type", "application/json").body(body).build()
                }
            }
            server.start()
            val repository = BiliRepository(BiliApiClient(baseUrl = server.url("/").toString()))
            val graph = awaitTestAppGraph()
            compose.setContent {
                MaterialTheme {
                    if (show.value) VideoScreen(repository, "", graph.settings, graph.videoDanmaku, onManageDanmaku = { error("Unexpected manager") },
                        onHome = {}, episodeId = 10, seasonId = 88, pugv = true,
                        replies = { _, _, _, _, _, _ -> }, replyThread = { _, _, _, _ -> }, mediaCover = { _, _, _ -> },
                        onNotice = { notices += it })
                }
            }
            try {
                compose.waitUntil(10_000) {
                    compose.onAllNodes(hasContentDescription("取消收藏")).fetchSemanticsNodes(atLeastOneRootRequired = false).isNotEmpty()
                }
                compose.onNodeWithText("课程名称").assertExists()
                compose.onNodeWithText("课程副标题").assertExists()
                compose.onNodeWithContentDescription("取消收藏").performScrollTo().assertIsEnabled().performClick()
                compose.waitUntil(10_000) {
                    compose.onAllNodes(hasContentDescription("收藏")).fetchSemanticsNodes(atLeastOneRootRequired = false).isNotEmpty()
                }
                compose.runOnIdle { assertEquals(listOf("取消收藏成功"), notices) }
            } finally {
                compose.runOnIdle { show.value = false }
                compose.waitForIdle()
            }
        }
    }

    @Test fun commentSourceRequiresAValidDestinationAndOpensItInApp() {
        val source = mutableStateOf<String?>(null)
        compose.setContent {
            MaterialTheme {
                CommentSourceButton(source.value) { route, args -> destinations += route to args }
            }
        }
        val button = compose.onNodeWithContentDescription("前往")
        button.assertIsDisplayed().assertIsNotEnabled()
        compose.runOnIdle { source.value = "piliplus://settings" }
        button.assertIsNotEnabled()
        compose.runOnIdle { source.value = "https://music.bilibili.com/h5/music-detail?music_id=MA001234" }
        button.assertIsEnabled().performClick()
        compose.runOnIdle { assertEquals("/musicDetail" to mapOf("musicId" to "MA001234"), destination) }
    }

    @Test fun detailAnchorRevealsTheExactOffscreenChild() {
        val target = 9_007_199_254_740_993L
        val rows = (0..39).map { i ->
            BrowseItem((target - 25 + i).toString(), "评论 $i", kind = BrowseKind.Reply, content = "第 $i 条正文",
                arguments = mapOf("root" to (target - 25).toString()))
        }
        val list = LazyListState()
        var loads = 0
        show("replyDetail", mapOf("oid" to "123", "root" to rows.first().id,
            "comment_secondary_id" to target.toString()), list) {
            loads++
            BrowsePage(if (loads == 1) rows else rows.map { it.copy(content = "刷新后：" + it.content) })
        }
        compose.onNodeWithText("第 25 条正文").assertIsDisplayed()
        compose.onNodeWithText("第 0 条正文").assertDoesNotExist()
        compose.runOnIdle {
            val layout = list.layoutInfo
            val pinned = layout.visibleItemsInfo.single { it.key == "thread-sort" }
            assertEquals(1, pinned.index)
            assertEquals(layout.viewportStartOffset, pinned.offset)
            val child = layout.visibleItemsInfo.single { it.index == 26 }
            val available = layout.viewportSize.height - layout.beforeContentPadding - layout.afterContentPadding
            val headerBottom = pinned.offset + pinned.size
            assertEquals(maxOf(headerBottom.toFloat(), (available - child.size) / 4f), child.offset.toFloat(), 1f)
            org.junit.Assert.assertTrue(child.offset >= headerBottom)
            assertEquals(null, destination)
        }
        compose.runOnIdle { list.requestScrollToItem(0) }
        compose.onNodeWithText("第 0 条正文").assertIsDisplayed()
        compose.onNode(hasScrollToIndexAction()).performTouchInput { swipeDown() }
        compose.onNodeWithText("刷新后：第 0 条正文").assertIsDisplayed()
        compose.runOnIdle {
            assertEquals(2, loads)
            val visible = list.layoutInfo.visibleItemsInfo
            val root = visible.single { it.index == 0 }
            val sort = visible.single { it.key == "thread-sort" }
            assertEquals(root.offset + root.size, sort.offset)
            assertEquals(0, list.firstVisibleItemIndex)
        }
    }

    @Test fun threadSortSwitchesOnTheFirstPageWithoutChangingTheRootOrMainSort() {
        val calls = mutableListOf<BrowseRequest>()
        val args = mapOf("oid" to "123", "root" to "41", "sort" to "1")
        show("replyDetail", args) { request ->
            calls += request
            val sort = request.filters["threadSort"]?.toInt() ?: 0
            val row = BrowseItem("41", "根评论", kind = BrowseKind.Reply, content = "排序结果 $sort", arguments = args)
            BrowsePage(listOf(row), totalResults = 2, replySort = sort)
        }
        compose.onNodeWithText("相关回复共2条").assertIsDisplayed()
        compose.onNodeWithText("排序结果 0").assertIsDisplayed()
        compose.onNodeWithText("按时间").performClick()
        compose.onNodeWithText("排序结果 1").assertIsDisplayed()
        compose.onNodeWithText("按热度").performClick()
        compose.onNodeWithText("排序结果 0").assertIsDisplayed()
        compose.runOnIdle {
            assertEquals(listOf("0", "1", "0"), calls.map { it.filters["threadSort"] })
            calls.forEach { request ->
                assertEquals(args, request.arguments)
                assertEquals(1, request.page)
                assertEquals(emptyMap<String, String>(), request.cursor)
            }
        }
    }

    @Test fun videoAnchorOpensTheChildOnceAndReturnsToTheEmbeddedList() {
        val root = "9007199254740993"
        val child = "9007199254740995"
        val target = mapOf("oid" to "123", "type" to "1", "root" to root)
        val args = target - "root" + mapOf("rootRpId" to root, "secondRpId" to child)
        val calls = mutableListOf<BrowseRequest>()
        val row = BrowseItem(root, "作者", kind = BrowseKind.Reply, content = "视频主评论", arguments = target)
        show("reply", args, videoReplies = true) { request ->
            calls += request
            if (request.route == "reply") BrowsePage(listOf(row), replyUpperMid = 99, replySort = 1)
            else BrowsePage(listOf(row, row.copy(id = child, content = "定位到的回复")), totalResults = 1)
        }
        compose.onNodeWithText("评论详情").assertIsDisplayed()
        compose.onNodeWithText("定位到的回复").performScrollTo().assertIsDisplayed()
        compose.onNodeWithContentDescription("关闭").performClick()
        compose.onNodeWithText("最热评论").assertIsDisplayed()
        compose.onNodeWithText("视频主评论").assertIsDisplayed()
        compose.onNodeWithText("评论详情").assertDoesNotExist()
        compose.runOnIdle {
            assertEquals(listOf("reply", "replyDetail"), calls.map { it.route })
            assertEquals(target + mapOf("secondRpId" to child, "upMid" to "99"), calls.last().arguments)
            assertEquals(null, destination)
        }
    }

    @Test fun playerPaneDismissesTheThreadWithoutReloadingComments() {
        val root = "9007199254740993"
        val target = mapOf("oid" to "170001", "type" to "1", "root" to root)
        val calls = mutableListOf<BrowseRequest>()
        val source = object : BrowseDataSource {
            override suspend fun load(request: BrowseRequest): BrowsePage {
                calls += request
                val replies = if (request.route == "reply") List(20) { index ->
                    val id = if (index == 3) root else (index + 100).toString()
                    BrowseItem(id, "作者", kind = BrowseKind.Reply,
                        content = if (index == 3) "播放器内主评论" else "评论样本 $index",
                        arguments = target + ("root" to id))
                } else listOf(BrowseItem(root, "作者", kind = BrowseKind.Reply,
                    content = "播放器内评论详情", arguments = target))
                return BrowsePage(replies, replySort = 1)
            }
        }
        withPlayerReplyPane(source) { commentList, _ ->
            val comment = hasText("播放器内主评论", substring = true)
            compose.waitUntil(10_000) {
                compose.onAllNodes(hasText("评论样本 0", substring = true)).fetchSemanticsNodes().isNotEmpty()
            }
            compose.runOnIdle { commentList.requestScrollToItem(4, 12) }
            compose.waitUntil(10_000) { compose.onAllNodes(comment).fetchSemanticsNodes().isNotEmpty() }
            val scroll = compose.runOnIdle { commentList.firstVisibleItemIndex to commentList.firstVisibleItemScrollOffset }
            assertEquals(4 to 12, scroll)
            compose.onNode(comment).assertIsDisplayed().performClick()
            val heading = compose.onNodeWithText("评论详情").assertIsDisplayed()
            compose.onNodeWithText("发弹幕").assertDoesNotExist()
            pressBack()
            heading.assertDoesNotExist()
            compose.runOnIdle {
                assertEquals(scroll, commentList.firstVisibleItemIndex to commentList.firstVisibleItemScrollOffset)
            }
            compose.onNode(comment).assertIsDisplayed().performClick()
            val bounds = heading.fetchSemanticsNode().boundsInRoot
            val rootNode = compose.onRoot()
            val rootOrigin = rootNode.fetchSemanticsNode().boundsInRoot.topLeft
            rootNode.performTouchInput {
                val start = bounds.center - rootOrigin
                swipe(start, Offset(start.x, bottom - 1), durationMillis = 140)
            }
            heading.assertDoesNotExist()
            compose.onNodeWithText("发弹幕").assertIsDisplayed()
            compose.runOnIdle {
                assertEquals(scroll, commentList.firstVisibleItemIndex to commentList.firstVisibleItemScrollOffset)
                assertEquals(1, calls.count { it.route == "reply" })
                assertEquals(target, calls.first { it.route == "replyDetail" }.arguments)
            }
        }
    }

    @Test fun playerThreadDraftSurvivesMemberBackAndFullscreenUntilThreadCloses() {
        val root = "9007199254740993"
        val target = mapOf("oid" to "170001", "type" to "1", "root" to root)
        val childAuthor = "子评论作者"
        val childMid = "9007199254740997"
        val mainLoads = AtomicInteger()
        val source = object : BrowseDataSource {
            override val capabilities = setOf("sendReply")
            override suspend fun load(request: BrowseRequest): BrowsePage = when (request.route) {
                "reply" -> {
                    mainLoads.incrementAndGet()
                    BrowsePage(listOf(BrowseItem(root, "楼主", kind = BrowseKind.Reply,
                        content = "视频主评论", arguments = target)), replySort = 1)
                }
                "replyDetail" -> {
                    assertEquals(target, request.arguments)
                    BrowsePage(listOf(BrowseItem("9007199254740995", childAuthor, kind = BrowseKind.Reply,
                        cover = "android.resource://android/" + android.R.drawable.ic_menu_myplaces,
                        content = "视频子评论", arguments = target, raw = buildJsonObject {
                            put("mid", childMid)
                            put("parent_str", root)
                        })), totalResults = 1)
                }
                else -> error("Unexpected reply route: " + request.route)
            }
        }
        withPlayerReplyPane(source) { _, awaitVideoExit ->
            val mainComment = compose.onNodeWithText("视频主评论")
            val mainEditor = compose.onNodeWithContentDescription("发表评论")
            val heading = compose.onNodeWithText("评论详情")
            val inDialog = hasAnyAncestor(isDialog())
            val editor = compose.onNode(hasSetTextAction() and inDialog)
            val mainDraft = "主评论草稿"
            val childDraft = "子评论回复草稿"

            fun checkAndCloseEditor(expected: String, typeDraft: Boolean = false) = withInteractiveWindows { automation ->
                fun windows() = automation.windows.map { "${it.id}/${it.type}/focused=${it.isFocused}" }
                fun List<AccessibilityWindowInfo>.editorWindow() = firstOrNull {
                    it.type == AccessibilityWindowInfo.TYPE_APPLICATION && it.isFocused
                }
                val dialogEditor = hasSetTextAction() and inDialog
                var editorWindowId: Int? = null
                // Let the editor request focus and show its IME before the test touches the input.
                try {
                    compose.waitUntil("editor input focused", 5_000) {
                        compose.onAllNodes(dialogEditor and isFocused()).fetchSemanticsNodes().size == 1
                    }
                    compose.waitUntil("editor window focused with visible IME", 5_000) {
                        val current = automation.windows
                        editorWindowId = current.editorWindow()?.id
                        editorWindowId != null && current.any { it.type == AccessibilityWindowInfo.TYPE_INPUT_METHOD }
                    }
                } finally {
                    Log.i("ReplyEditorBack", "before input: ${windows()}")
                }
                editor.assertIsDisplayed().assertIsEnabled().assertIsFocused()
                if (typeDraft) editor.performTextReplacement(expected)
                assertEquals(expected, editor.fetchSemanticsNode().config[SemanticsProperties.EditableText].text)
                compose.openEditorPanel(compose.onNode(hasContentDescription("更多") and inDialog))
                compose.onNode(hasText("视频进度") and inDialog).assertIsDisplayed()
                compose.waitUntil("IME dismissed with editor window still focused", 5_000) {
                    val current = automation.windows
                    current.editorWindow()?.id == editorWindowId &&
                        current.none { it.type == AccessibilityWindowInfo.TYPE_INPUT_METHOD }
                }
                editor.assertIsEnabled()
                assertEquals(expected, editor.fetchSemanticsNode().config[SemanticsProperties.EditableText].text)
                Log.i("ReplyEditorBack", "before Back: ${windows()}")
                InstrumentationRegistry.getInstrumentation().sendKeyDownUpSync(KeyEvent.KEYCODE_BACK)
                try {
                    compose.waitUntil("editor closed after one Back", 5_000) {
                        compose.onAllNodes(dialogEditor).fetchSemanticsNodes().isEmpty()
                    }
                } finally {
                    Log.i("ReplyEditorBack", "after Back: ${windows()}")
                }
                compose.onNode(isDialog()).assertDoesNotExist()
            }

            fun openThread() {
                mainComment.assertIsDisplayed().performClick()
                heading.assertIsDisplayed()
            }

            fun openChildEditor() {
                val child = hasText("视频子评论")
                compose.waitUntil(10_000) { compose.onAllNodes(child).fetchSemanticsNodes().size == 1 }
                compose.onNode(child).assertIsDisplayed()
                compose.onNodeWithText("回复").assertIsDisplayed().performTouchInput { click() }
            }

            compose.waitUntil(10_000) {
                compose.onAllNodes(hasText("视频主评论")).fetchSemanticsNodes().isNotEmpty()
            }
            mainEditor.assertIsDisplayed().performTouchInput { click() }
            checkAndCloseEditor(mainDraft, typeDraft = true)

            openThread()
            openChildEditor()
            checkAndCloseEditor(childDraft, typeDraft = true)
            heading.assertIsDisplayed()
            openChildEditor()
            checkAndCloseEditor(childDraft)

            compose.waitUntil(20_000) {
                compose.onAllNodesWithTag("player-surface").fetchSemanticsNodes().size == 1
            }
            val fullscreen = hasContentDescription("全屏")
            if (compose.onAllNodes(fullscreen).fetchSemanticsNodes().isEmpty()) {
                compose.onNodeWithTag("player-surface").performTouchInput {
                    click(Offset(width * 0.7f, height * 0.23f))
                }
            }
            compose.waitUntil(5_000) { compose.onAllNodes(fullscreen).fetchSemanticsNodes().size == 1 }
            compose.onNode(fullscreen).assertIsDisplayed().performClick()
            heading.assertDoesNotExist()
            compose.onNodeWithContentDescription("退出全屏").assertIsDisplayed().performClick()
            heading.assertIsDisplayed()
            openChildEditor()
            checkAndCloseEditor(childDraft)

            compose.onNode(hasText(childAuthor) and hasClickAction()).assertIsDisplayed().performTouchInput {
                // The avatar is the first square in the clickable author row.
                click(Offset(height / 2f, height / 2f))
            }
            val member = compose.onNodeWithText("空间 " + childMid)
            member.assertIsDisplayed()
            awaitVideoExit()
            compose.onNodeWithTag("player-surface").assertDoesNotExist()
            heading.assertDoesNotExist()
            pressBack()
            member.assertDoesNotExist()
            heading.assertIsDisplayed()
            openChildEditor()
            checkAndCloseEditor(childDraft)
            assertEquals(1, mainLoads.get())

            compose.onNodeWithContentDescription("关闭").performClick()
            heading.assertDoesNotExist()
            openThread()
            openChildEditor()
            checkAndCloseEditor("")
            compose.onNodeWithContentDescription("关闭").performClick()
            heading.assertDoesNotExist()
            mainEditor.assertIsDisplayed().performTouchInput { click() }
            checkAndCloseEditor(mainDraft)
            assertEquals(1, mainLoads.get())
        }
    }

    @androidx.annotation.OptIn(UnstableApi::class)
    @Test fun commentPostersFollowTheSelectedPartBeforeItsStreamIsAvailable() {
        val root = "9007199254740993"
        val child = "9007199254740995"
        val arguments = mapOf("oid" to "170001", "type" to "1")
        val thread = arguments + ("root" to root)
        val mainBody = "分P主评论"
        val childBody = "分P子评论"
        val mainLoads = AtomicInteger()
        val requests = CopyOnWriteArrayList<String>()
        val firstPartTwo = CountDownLatch(1)
        val retryPartTwo = CountDownLatch(1)
        val attempts = AtomicInteger()
        val failure = "P2 播放流暂不可用"
        val source = object : BrowseDataSource {
            override suspend fun load(request: BrowseRequest): BrowsePage = when (request.route) {
                "reply" -> {
                    assertEquals(arguments + ("intro" to ""), request.arguments)
                    mainLoads.incrementAndGet()
                    BrowsePage(List(20) { index ->
                        val id = if (index == 3) root else (index + 100).toString()
                        BrowseItem(id, "楼主", kind = BrowseKind.Reply,
                            content = if (id == root) mainBody else "分P列表样本 $index",
                            arguments = arguments + ("root" to id))
                    }, replySort = 1)
                }
                "replyDetail" -> {
                    assertEquals(thread, request.arguments)
                    BrowsePage(listOf(BrowseItem(child, "回复者", kind = BrowseKind.Reply,
                        content = childBody, arguments = thread, raw = buildJsonObject { put("parent_str", root) })), totalResults = 1)
                }
                else -> error("Unexpected reply route: " + request.route)
            }
        }
        fun media(request: RecordedRequest): MockResponse? {
            val body = when (request.url.encodedPath) {
                BiliEndpoints.videoIntro -> """{"aid":170001,"bvid":"BV17x411w7KC","cid":42,"title":"测试视频",
                    "pages":[{"page":1,"cid":42,"part":"P1"},{"page":2,"cid":84,"part":"P2"}]}"""
                BiliEndpoints.ugcUrl -> {
                    val cid = checkNotNull(request.url.queryParameter("cid"))
                    requests += cid
                    if (cid == "84") {
                        val attempt = attempts.incrementAndGet()
                        check((if (attempt == 1) firstPartTwo else retryPartTwo).await(40, TimeUnit.SECONDS))
                        if (attempt == 1) return MockResponse.Builder().addHeader("Content-Type", "application/json")
                            .body("""{"code":-400,"message":"$failure"}""").build()
                    }
                    return null // Serve the same local media as the other player reply tests.
                }
                else -> return null
            }
            return MockResponse.Builder().addHeader("Content-Type", "application/json")
                .body("""{"code":0,"data":$body}""").build()
        }
        withPlayerReplyPane(source, media = ::media, readTimeoutSeconds = 50) { commentList, _ ->
            val context = InstrumentationRegistry.getInstrumentation().targetContext
            val session = compose.runOnIdle {
                MediaController.Builder(context, SessionToken(context, ComponentName(context, PiliPlaybackService::class.java)))
                    .buildAsync()
            }
            try {
                val player = session.get(10, TimeUnit.SECONDS)
                val clipboard = compose.runOnIdle {
                    checkNotNull(context.getSystemService(ClipboardManager::class.java))
                }
                val dialog = hasAnyAncestor(isDialog())
                val heading = compose.onNodeWithText("评论详情")
                val main = compose.onNodeWithText(mainBody)
                val childComment = compose.onNodeWithText(childBody, useUnmergedTree = true)
                val posterLink = dialog and androidx.compose.ui.test.SemanticsMatcher("Copy poster URL") {
                    it.config.getOrNull(SemanticsActions.OnClick)?.label == "复制"
                }
                val link = "https://www.bilibili.com/video/av170001?comment_on=1&comment_root_id=$root"
                fun awaitText(text: String) = compose.waitUntil(10_000) {
                    compose.onAllNodes(hasText(text)).fetchSemanticsNodes().isNotEmpty()
                }
                fun awaitPart(cid: Long) {
                    compose.waitUntil("CID $cid ready in Media3", 15_000) {
                        compose.runOnIdle {
                            check(player.playerError == null) { "CID $cid: ${player.playerError}" }
                            player.currentMediaItem?.mediaMetadata?.extras?.getLong("cid") == cid &&
                                player.playbackState == Player.STATE_READY
                        }
                    }
                }
                fun movePart(label: String) {
                    val surface = compose.onNodeWithTag("player-surface")
                    val icon = hasContentDescription(label)
                    compose.waitUntil(5_000) { compose.onAllNodesWithTag("player-surface").fetchSemanticsNodes().size == 1 }
                    surface.assertIsDisplayed()
                    if (compose.onAllNodes(icon).fetchSemanticsNodes().isEmpty()) {
                        surface.performTouchInput { click(Offset(width * 0.7f, height * 0.23f)) }
                    }
                    compose.waitUntil(5_000) { compose.onAllNodes(icon).fetchSemanticsNodes().size == 1 }
                    compose.onNode(icon).assertIsDisplayed().performClick()
                }
                fun poster(row: SemanticsNodeInteraction, expected: String) {
                    row.assertIsDisplayed().performTouchInput { longClick() }
                    compose.onNodeWithText("保存评论").assertIsDisplayed().performClick()
                    compose.onNodeWithText("识别二维码，查看评论").assertIsDisplayed()
                    compose.waitUntil(5_000) { compose.onAllNodes(posterLink).fetchSemanticsNodes().size == 1 }
                    compose.runOnIdle { clipboard.setPrimaryClip(ClipData.newPlainText("poster test", "pending")) }
                    compose.onNode(posterLink).performClick()
                    assertEquals(expected, compose.runOnIdle { clipboard.primaryClip?.getItemAt(0)?.text?.toString() })
                    compose.onNode(hasContentDescription("关闭") and dialog).performClick()
                    compose.onNodeWithText("识别二维码，查看评论").assertDoesNotExist()
                }
                fun childPoster(partSuffix: String) {
                    heading.assertIsDisplayed()
                    awaitText(childBody)
                    poster(childComment, "$link&comment_secondary_id=$child$partSuffix")
                    compose.onNodeWithContentDescription("关闭").assertIsDisplayed().performClick()
                    heading.assertDoesNotExist()
                }
                fun posters(partSuffix: String) {
                    poster(compose.onNodeWithText(mainBody, useUnmergedTree = true), link + partSuffix)
                    main.performClick()
                    childPoster(partSuffix)
                }

                awaitPart(42)
                awaitText("分P列表样本 0")
                compose.runOnIdle { commentList.requestScrollToItem(4, 12) }
                awaitText(mainBody)
                val scroll = compose.runOnIdle { commentList.firstVisibleItemIndex to commentList.firstVisibleItemScrollOffset }
                assertEquals(4 to 12, scroll)
                posters("")
                main.performClick()
                movePart("下一集")
                compose.waitUntil(10_000) { requests == listOf("42", "84") }
                childPoster("&p=2")
                poster(compose.onNodeWithText(mainBody, useUnmergedTree = true), "$link&p=2")
                compose.onNodeWithText("重试").assertDoesNotExist()
                firstPartTwo.countDown()
                awaitText(failure)
                posters("&p=2")
                compose.onNodeWithText("重试").assertIsDisplayed().performClick()
                compose.waitUntil(10_000) { requests == listOf("42", "84", "84") }
                posters("&p=2")
                compose.onNodeWithText("重试").assertDoesNotExist()
                retryPartTwo.countDown()
                awaitPart(84)
                posters("&p=2")
                movePart("上一集")
                compose.waitUntil(10_000) { requests == listOf("42", "84", "84", "42") }
                awaitPart(42)
                posters("")
                compose.runOnIdle {
                    assertEquals(scroll, commentList.firstVisibleItemIndex to commentList.firstVisibleItemScrollOffset)
                    assertEquals(1, mainLoads.get())
                }
                assertEquals(listOf("42", "84", "84", "42"), requests.toList())
            } finally {
                firstPartTwo.countDown()
                retryPartTwo.countDown()
                compose.runOnIdle { MediaController.releaseFuture(session) }
            }
        }
    }

    private fun withReplyMedia(block: suspend (Uri) -> Unit) = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val wave = File.createTempFile("reply-video-", ".wav", context.cacheDir)
        try {
            writeSilentWav(wave, seconds = 40)
            block(Uri.fromFile(wave))
        } finally {
            wave.delete()
        }
    }

    @androidx.annotation.OptIn(UnstableApi::class)
    private fun withPlayerReplyPane(
        source: BrowseDataSource,
        media: (RecordedRequest) -> MockResponse? = { null },
        readTimeoutSeconds: Long = 10,
        checks: (LazyListState, awaitVideoExit: () -> Unit) -> Unit,
    ) = withReplyMedia { wave ->
        var commentList: LazyListState? = null
        val show = mutableStateOf(true)
        var backs = 0
        var videoDisposals = 0
        MockWebServer().use { server ->
            server.dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse {
                    media(request)?.let { return it }
                    val data = when (request.url.encodedPath) {
                        BiliEndpoints.videoIntro -> """{"aid":170001,"bvid":"BV17x411w7KC","cid":42,"title":"测试视频","pages":[{"page":1,"cid":42}]}"""
                        BiliEndpoints.ugcUrl -> """{"timelength":40000,"durl":[{"length":40000,"url":"$wave"}]}"""
                        "/x/web-interface/nav" -> """{"wbi_img":{"img_url":"https://i0.hdslb.com/bfs/wbi/7cd084941338484aae1ad9425b84077c.png","sub_url":"https://i0.hdslb.com/bfs/wbi/4932caff0ff746eab6f01bf08b70ac45.png"}}"""
                        else -> "{}"
                    }
                    return MockResponse.Builder().addHeader("Content-Type", "application/json")
                        .body("""{"code":0,"data":$data}""").build()
                }
            }
            server.start()
            val client = OkHttpClient.Builder().readTimeout(readTimeoutSeconds, TimeUnit.SECONDS).addInterceptor { chain ->
                val request = chain.request()
                if (request.url.encodedPath == "/bilibili.community.service.dm.v1.DM/DmSegMobile") {
                    Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(200)
                        .message("OK").header("grpc-status", "0").body(grpcFrame(byteArrayOf()).toResponseBody()).build()
                } else chain.proceed(request)
            }.build()
            val api = BiliApiClient(client = client, baseUrl = server.url("/").toString())
            val repository = BiliRepository(api)
            withIsolatedAppGraph(client) { graph ->
                graph.settings.setAll(mapOf(
                    "fullScreenMode" to JsonPrimitive(1), // Keep the same activity while the pane is hidden.
                    "enableLongShowControl" to JsonPrimitive(true),
                ))
                compose.setContent {
                    MaterialTheme {
                        if (show.value) {
                            val video = remember { AppRoute("video", mapOf("bvid" to "BV17x411w7KC")) }
                            val configuration = remember {
                                SavedStateConfiguration {
                                    serializersModule = SerializersModule {
                                        polymorphic(NavKey::class) { subclass(AppRoute::class, AppRoute.serializer()) }
                                    }
                                }
                            }
                            val stack = rememberNavBackStack(configuration, video)
                            val back: () -> Unit = { if (stack.size > 1) stack.removeAt(stack.lastIndex) else backs++ }
                            val navigate: (String, Map<String, String>) -> Unit = { name, args ->
                                stack.add(routeFromTarget(name, args))
                            }
                            val entries = rememberDecoratedNavEntries(
                                backStack = stack,
                                entryDecorators = listOf(
                                    rememberSaveableStateHolderNavEntryDecorator<NavKey>(),
                                    rememberViewModelStoreNavEntryDecorator<NavKey>(),
                                ),
                                entryProvider = entryProvider<NavKey> {
                                    entry<AppRoute> { route ->
                                        when (route.name) {
                                            "video" -> {
                                                // The source is composed inside the video entry, as in MainActivity.
                                                val replySource = remember(source) { object : BrowseDataSource by source {} }
                                                DisposableEffect(Unit) { onDispose { videoDisposals++ } }
                                                VideoScreen(repository, route.arguments.getValue("bvid"), graph.settings, graph.videoDanmaku,
                                                    onManageDanmaku = { error("Unexpected manager") }, onHome = {}, onBack = back,
                                                    replies = { target, list, count, position, frame, openThread ->
                                                        commentList = list
                                                        BrowseScreen("reply", target - listOf("videoPart", "videoEpisode"), navigate,
                                                            api, sessionKey = "guest", replyOrigin = target, dataSource = replySource,
                                                            showTopBar = false, showRouteLinks = false, showRefreshControl = false,
                                                            listState = list, videoReplies = true, onReplyCount = count,
                                                            videoPositionMs = position, videoFrame = frame, onOpenVideoThread = openThread,
                                                            searchSettings = graph.settings)
                                                    },
                                                    replyThread = { target, origin, position, dismiss ->
                                                        BrowseScreen("replyDetail", target, navigate, api, sessionKey = "guest",
                                                            dataSource = replySource, showTopBar = false, showRouteLinks = false,
                                                            showRefreshControl = false, videoPositionMs = position, replyOrigin = origin,
                                                            dismissVideoThread = dismiss, searchSettings = graph.settings)
                                                    }, mediaCover = { _, _, _ -> }, mediaArguments = route.arguments)
                                            }
                                            "member" -> Text("空间 " + route.arguments.getValue("mid"))
                                            else -> error("Unexpected destination: " + route.name)
                                        }
                                    }
                                },
                            )
                            NavDisplay(entries = entries, onBack = back, modifier = Modifier.fillMaxSize())
                        }
                    }
                }
                try {
                    val tab = hasText("评论")
                    compose.waitUntil(10_000) {
                        compose.onAllNodes(tab).fetchSemanticsNodes(atLeastOneRootRequired = false).isNotEmpty()
                    }
                    compose.onNode(tab).performClick()
                    compose.waitUntil(10_000) { compose.runOnIdle { commentList != null } }
                    checks(compose.runOnIdle { checkNotNull(commentList) }) {
                        compose.waitUntil(10_000) { compose.runOnIdle { videoDisposals == 1 } }
                    }
                    compose.runOnIdle { assertEquals(0, backs) }
                } finally {
                    compose.runOnIdle { show.value = false }
                    compose.waitForIdle()
                }
            }
        }
    }

    @Test fun dialogueOpensWithoutTheThreadAnchorAndReturnsWithoutReloading() {
        val args = mapOf("oid" to "123", "type" to "1", "root" to "10", "secondRpId" to "12")
        val calls = mutableListOf<BrowseRequest>()
        fun reply(id: Int, parent: Int, body: String) = BrowseItem(
            id.toString(), "作者", kind = BrowseKind.Reply, content = body, arguments = args,
            raw = buildJsonObject {
                put("parent", parent)
                put("dialog", 11)
            },
        )
        show("replyDetail", args) { request ->
            calls += request
            if (request.arguments["dialog"] == null) BrowsePage(listOf(reply(12, 11, "原列表回复")))
            else BrowsePage(listOf(reply(11, 10, "对话父回复"), reply(12, 11, "对话子回复")))
        }
        compose.onNodeWithText("查看对话").performScrollTo().performClick()
        compose.onNodeWithText("对话列表").assertIsDisplayed()
        compose.onNodeWithText("跳转回复").performScrollTo().performClick()
        compose.onNodeWithText("对话父回复").assertIsDisplayed()
        pressBack()
        compose.onNodeWithText("对话列表").assertDoesNotExist()
        compose.onNodeWithText("原列表回复").assertIsDisplayed()
        compose.runOnIdle {
            assertEquals(listOf(args, args - "secondRpId" + ("dialog" to "11")), calls.map { it.arguments })
            assertEquals(listOf(1, 1), calls.map { it.page })
            assertEquals(null, destination)
        }
    }

    @Test fun threadCollapseSurvivesSwitchingToFlatRepliesWithoutReloading() {
        val args = mapOf("oid" to "123", "root" to "10")
        fun reply(id: Int, parent: Int, dialog: Int, title: String) = BrowseItem(
            id.toString(), title, kind = BrowseKind.Reply, content = title + "正文", arguments = args,
            raw = buildJsonObject {
                put("parent", parent)
                put("dialog", dialog)
                put("ctime", id)
            },
        )
        val rows = listOf(reply(10, 0, 0, "根评论"), reply(11, 10, 11, "父评论"), reply(12, 11, 11, "子评论"))
        val list = LazyListState()
        var loads = 0
        show("replyDetail", args, list) {
            loads++
            BrowsePage(rows, totalResults = 2)
        }
        compose.onNodeWithText("根评论正文").assertIsDisplayed()
        compose.runOnIdle { list.requestScrollToItem(1) }
        val toggle = compose.onNodeWithContentDescription("线程化展示")
        val header = compose.runOnIdle { list.layoutInfo.visibleItemsInfo.single { it.key == "thread-sort" } }
        fun replyRow(position: Int, text: String): SemanticsNodeInteraction {
            compose.runOnIdle { list.requestScrollToItem(header.index + position, -header.size) }
            return compose.onNodeWithText(text).performScrollTo().assertIsDisplayed()
        }

        fun assertFlat() {
            replyRow(1, "父评论正文")
            compose.onNodeWithText("折叠").assertDoesNotExist()
            compose.onNodeWithText("展开 1 条评论").assertDoesNotExist()
            replyRow(2, "子评论正文")
        }

        fun assertCollapsed(expandedCount: Int) {
            replyRow(1, "父评论正文")
            replyRow(1, "展开 1 条评论")
            compose.onNodeWithText("子评论正文").assertDoesNotExist()
            compose.runOnIdle { assertEquals(expandedCount - 1, list.layoutInfo.totalItemsCount) }
        }

        assertFlat()
        toggle.assertIsDisplayed().performClick()
        replyRow(2, "子评论正文")
        val expandedCount = compose.runOnIdle { list.layoutInfo.totalItemsCount }
        replyRow(1, "折叠").performClick()
        assertCollapsed(expandedCount)
        toggle.performClick()
        assertFlat()
        toggle.performClick()
        assertCollapsed(expandedCount)
        compose.onNodeWithText("展开 1 条评论").performClick()
        replyRow(1, "折叠")
        replyRow(1, "父评论正文")
        replyRow(2, "子评论正文")
        compose.runOnIdle {
            assertEquals(expandedCount, list.layoutInfo.totalItemsCount)
            assertEquals(1, loads)
        }
    }

    @Test fun spaceSearchDispatchesMediaAndCommentsIndependentlyAndClearsTheQuery() {
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            val data = when (request.url.encodedPath) {
                BiliEndpoints.dynSearch -> """{"total":1,"has_more":false,"items":[{
                  "id_str":"900","type":"DYNAMIC_TYPE_LIVE","modules":{"module_author":{"name":"示例作者"},
                  "module_stat":{"forward":{"count":0},"comment":{"count":1},"like":{"count":0}},
                  "module_dynamic":{"desc":{"text":"直播预告"},"major":{"live":{"id":123}}}}
                }]}"""
                "/x/web-interface/nav" -> """{"wbi_img":{"img_url":"https://i0.hdslb.com/bfs/wbi/7cd084941338484aae1ad9425b84077c.png","sub_url":"https://i0.hdslb.com/bfs/wbi/4932caff0ff746eab6f01bf08b70ac45.png"}}"""
                BiliEndpoints.searchArchive -> """{"page":{"count":0},"list":{"vlist":[]}}"""
                else -> throw java.io.IOException("unexpected request")
            }
            Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(200).message("OK")
                .body("""{"code":0,"data":$data}""".toResponseBody()).build()
        }.build()
        val repository = BiliRepository(BiliApiClient(client = client))
        val filters = DynamicFeedFilters(MutableStateFlow(AppPreferences()))
        compose.setContent {
            MaterialTheme {
                val target = remember { mutableStateOf<Map<String, String>?>(null) }
                val args = target.value
                if (args == null) {
                    val source = remember { object : BrowseDataSource {
                        override suspend fun load(request: BrowseRequest) = BrowsePage(listOf(member))
                    } }
                    BrowseScreen("member", member.arguments, { name, values ->
                        assertEquals("memberSearch", name)
                        target.value = values
                    }, repository.api, dataSource = source, showTopBar = false, onBack = {})
                } else {
                    MemberSearchScreen(repository, args.getValue("mid").toLong(), args.getValue("uname"),
                        7L, "viewer", 240f, false, filters,
                        rememberRootFeedbackState(),
                        publications = viewModel { DynamicPublications(repository, MutableStateFlow(AppPreferences()), 7L) { true } },
                        shareToMessage = { _, _ -> }, onBack = {},
                        navigate = { name, values -> destinations += name to values })
                }
            }
        }
        compose.onNodeWithContentDescription("搜索").performClick()
        compose.onNodeWithText("搜索「示例作者」的动态、视频").assertExists()
        compose.onNode(hasSetTextAction()).performTextReplacement("直播")
        compose.onNodeWithContentDescription("搜索").performClick()
        compose.waitUntil(10_000) {
            compose.onAllNodes(hasText("动态 1")).fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithText("动态 1").performClick()
        compose.onNodeWithText("直播预告").performClick()
        compose.runOnIdle { assertEquals("liveRoom" to mapOf("roomId" to "123"), destination) }
        compose.onNodeWithContentDescription("评论").performScrollTo().performClick()
        compose.runOnIdle {
            val (route, args) = requireNotNull(destination)
            assertEquals("dynamicDetail", route)
            assertTrue(args.getValue("detailToken").isNotBlank())
            assertEquals(mapOf("id" to "900", "viewComment" to "true"), args - "detailToken")
        }
        compose.onNodeWithContentDescription("清空").performClick()
        compose.onNodeWithText("搜索「示例作者」的动态、视频").assertExists()
        compose.onNodeWithText("搜索历史").assertDoesNotExist()
        compose.onNodeWithText("直播预告").assertDoesNotExist()
    }

    @Test fun ownSpaceOpensProfileEditor() {
        show("member", member.arguments) { BrowsePage(listOf(member)) }
        compose.onNodeWithText("编辑资料").assertIsDisplayed().performClick()
        compose.runOnIdle { assertEquals("editProfile" to emptyMap<String, String>(), destination) }
    }

    @Test fun externalResultTitleReplacesTheResultWithPrefilledSearch() {
        val keyword = "初音+测试"
        show("searchResult", mapOf("keyword" to keyword)) { BrowsePage(emptyList()) }
        compose.onNodeWithText(keyword).performClick()
        compose.runOnIdle {
            assertEquals(listOf("back" to emptyMap<String, String>(), "search" to mapOf("text" to keyword)), destinations)
        }
    }

    @Test fun resultTitleReturnsToTheExistingSearchInput() {
        show("searchResult", mapOf("keyword" to "示例搜索", "fromSearch" to "true")) { BrowsePage(emptyList()) }
        compose.onNodeWithText("示例搜索").performClick()
        compose.runOnIdle { assertEquals(listOf("back" to emptyMap<String, String>()), destinations) }
    }

    @Test fun groupedAuthorOpensMemberAndVideoSortSurvivesTabSwitch() {
        show("searchResult", mapOf("keyword" to "示例搜索")) { request ->
            if (request.filters["type"] != "all") BrowsePage(emptyList())
            else BrowsePage(
                items = listOf(BrowseItem("1", "示例视频")),
                sections = listOf(BrowseSection("bili_user", items = listOf(member))),
            )
        }
        compose.onNodeWithText("示例作者").assertIsDisplayed().performClick()
        compose.runOnIdle { assertEquals("member" to member.arguments, destination) }
        compose.onNodeWithText("播放多").performClick()
        compose.onNodeWithText("番剧").performClick()
        compose.onNodeWithText("番剧").assertIsSelected()
        compose.onNodeWithText("综合").performClick()
        compose.onNodeWithText("播放多").assertIsSelected()
        compose.onNodeWithText("示例作者").assertIsDisplayed()
    }

    @Test fun userFilterAppliesOnlyAfterOpeningSheet() {
        show("searchResult", mapOf("keyword" to "示例搜索", "initIndex" to "4")) { request ->
            val title = if (request.filters["user_type"] == "1") "筛选结果" else "全部结果"
            BrowsePage(listOf(member.copy(title = title)))
        }
        compose.onNodeWithText("全部结果").assertIsDisplayed()
        compose.onNodeWithText("UP主").assertDoesNotExist()
        compose.onNodeWithContentDescription("筛选").performClick()
        compose.onNodeWithText("UP主").performClick()
        compose.onNodeWithText("用户类型: UP主").assertIsDisplayed()
        compose.onNodeWithText("筛选结果").assertIsDisplayed()
    }
}
