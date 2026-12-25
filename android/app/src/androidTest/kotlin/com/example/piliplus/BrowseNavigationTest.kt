package com.example.piliplus

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.example.piliplus.core.network.BiliApiClient
import com.example.piliplus.feature.browse.BrowseDataSource
import com.example.piliplus.feature.browse.BrowseItem
import com.example.piliplus.feature.browse.BrowseKind
import com.example.piliplus.feature.browse.BrowsePage
import com.example.piliplus.feature.browse.BrowseRequest
import com.example.piliplus.feature.browse.BrowseScreen
import com.example.piliplus.feature.browse.BrowseSection
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

class BrowseNavigationTest {
    @get:Rule val compose = createComposeRule()

    private val member = BrowseItem("42", "示例作者", kind = BrowseKind.Member,
        destination = "member", arguments = mapOf("mid" to "42"))
    private var destination: Pair<String, Map<String, String>>? = null

    private fun show(route: String, args: Map<String, String>, page: (BrowseRequest) -> BrowsePage) {
        val api = BiliApiClient()
        val source = object : BrowseDataSource {
            override suspend fun load(request: BrowseRequest) = page(request)
        }
        compose.setContent {
            MaterialTheme {
                BrowseScreen(route, args, { name, params -> destination = name to params }, api,
                    currentMid = 42L, dataSource = source, showRouteLinks = false, showTopBar = false)
            }
        }
    }

    @Test fun commentSourceRequiresAValidDestinationAndOpensItInApp() {
        val source = mutableStateOf<String?>(null)
        compose.setContent {
            MaterialTheme {
                CommentSourceButton(source.value) { route, args -> destination = route to args }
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

    @Test fun ownSpaceOpensProfileEditor() {
        show("member", member.arguments) { BrowsePage(listOf(member)) }
        compose.onNodeWithText("编辑资料").assertIsDisplayed().performClick()
        compose.runOnIdle { assertEquals("editProfile" to emptyMap<String, String>(), destination) }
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
