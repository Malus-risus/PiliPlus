package com.example.piliplus

import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import com.example.piliplus.core.network.BiliApiClient
import com.example.piliplus.feature.browse.BrowseDataSource
import com.example.piliplus.feature.browse.BrowseItem
import com.example.piliplus.feature.browse.BrowseKind
import com.example.piliplus.feature.browse.BrowsePage
import com.example.piliplus.feature.browse.BrowseRequest
import com.example.piliplus.feature.browse.BrowseScreen
import com.example.piliplus.feature.browse.BrowseSection
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

class BrowseNavigationTest {
    @get:Rule val compose = createComposeRule()

    private val member = BrowseItem("42", "示例作者", kind = BrowseKind.Member,
        destination = "member", arguments = mapOf("mid" to "42"))
    private val destinations = mutableListOf<Pair<String, Map<String, String>>>()
    private val destination get() = destinations.lastOrNull()

    private fun show(
        route: String, args: Map<String, String>, list: LazyListState = LazyListState(), page: (BrowseRequest) -> BrowsePage,
    ) {
        val api = BiliApiClient()
        val source = object : BrowseDataSource {
            override suspend fun load(request: BrowseRequest) = page(request)
        }
        compose.setContent {
            MaterialTheme {
                BrowseScreen(route, args, { name, params -> destinations += name to params }, api,
                    currentMid = 42L, dataSource = source, showRouteLinks = false, showTopBar = false, listState = list)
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
        compose.onNodeWithText("刷新").performClick()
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
        compose.onNodeWithContentDescription("关闭").performClick()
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
