package com.example.piliplus

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.example.piliplus.core.network.BiliApiClient
import com.example.piliplus.feature.browse.BrowseAction
import com.example.piliplus.feature.browse.BrowseActionResult
import com.example.piliplus.feature.browse.BrowseDataSource
import com.example.piliplus.feature.browse.BrowseItem
import com.example.piliplus.feature.browse.BrowseKind
import com.example.piliplus.feature.browse.BrowsePage
import com.example.piliplus.feature.browse.BrowseRequest
import com.example.piliplus.feature.browse.BrowseScreen
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test

class DynamicMessageShareTest {
    @get:Rule val compose = createComposeRule()

    private var message: JsonObject? = null
    private val session = mutableStateOf("first")
    private val actions = mutableListOf<BrowseAction>()

    @Test fun guestCanOpenMessageShareWithTheExactDynamicCard() {
        showDynamic(blocked = false)
        openMore()

        compose.onNodeWithText("分享动态").assertIsDisplayed()
        compose.onNodeWithText("删除").assertDoesNotExist()
        compose.onNodeWithText("编辑动态").assertDoesNotExist()
        compose.onNodeWithText("分享至消息").assertIsDisplayed().performClick()
        compose.onNodeWithText("分享动态").assertDoesNotExist()
        compose.onNodeWithText("分享至消息").assertDoesNotExist()
        compose.onNodeWithText("关闭私信分享").assertIsDisplayed()
        compose.runOnIdle {
            assertEquals(Json.parseToJsonElement("""
                {"id":"9007199254740993","title":"动态正文","headline":"","source":11,
                 "thumb":"https://example.invalid/avatar.jpg","author":"示例作者","author_id":"9007199254740995"}
            """), message)
        }
        compose.onNodeWithText("关闭私信分享").performClick()
        compose.onNodeWithText("关闭私信分享").assertDoesNotExist()
    }

    @Test fun blockedDynamicStillOffersPublicShareToGuest() {
        showDynamic(blocked = true)
        openMore()

        compose.onNodeWithText("分享动态").assertIsDisplayed()
        compose.onNodeWithText("分享至消息").assertDoesNotExist()
        compose.runOnIdle { assertNull(message) }
    }

    @Test fun ownerCanEditButCannotDeleteFromDetail() {
        showDynamic(false, "dynamicDetail", 9007199254740995L)
        openMore()
        compose.onNodeWithText("编辑动态").assertIsDisplayed()
        compose.onNodeWithText("删除").assertDoesNotExist()
    }

    @Test fun aDifferentMemberCannotDeleteThePost() {
        showDynamic(false, "memberDynamics", 42L)
        openMore()
        compose.onNodeWithText("删除").assertDoesNotExist()
        compose.onNodeWithText("编辑动态").assertDoesNotExist()
    }

    @Test fun feedRemovalRequiresFreshConfirmationEvenAfterSameMidLogin() {
        showDynamic(false, "dynamic", 9007199254740995L)
        fun requestRemoval() {
            openMore()
            compose.onNodeWithText("编辑动态").assertDoesNotExist()
            compose.onNodeWithText("删除").performClick()
            compose.onNodeWithText("确定删除该动态?").assertIsDisplayed()
        }
        requestRemoval()
        compose.onNodeWithText("取消").performClick()
        requestRemoval()
        compose.runOnIdle { session.value = "second" }
        compose.onNodeWithText("确定删除该动态?").assertDoesNotExist()
        compose.runOnIdle { assertEquals(0, actions.size) }
        requestRemoval()
        compose.onNodeWithText("确定").performClick()
        compose.runOnIdle {
            assertEquals("deleteDynamic", actions.single().name)
            assertEquals("9007199254740993", actions.single().item?.id)
        }
        compose.onNodeWithText("示例作者").assertDoesNotExist()
    }

    private fun openMore() {
        compose.waitUntil(10_000) {
            compose.onAllNodesWithText("示例作者")
                .fetchSemanticsNodes(atLeastOneRootRequired = false).isNotEmpty()
        }
        compose.onNodeWithContentDescription("更多").assertIsDisplayed().performClick()
    }

    private fun showDynamic(blocked: Boolean, route: String = "dynamic", mid: Long? = null) {
        val raw = Json.parseToJsonElement("""
            {"id_str":"9007199254740993","basic":{"comment_type":17,"rid_str":"42"},
             "modules":{"module_author":{"name":"示例作者","mid":9007199254740995,
                                          "face":"https://example.invalid/avatar.jpg"},
                        "module_dynamic":{"desc":{"text":"动态正文"},
                                           "major":{"blocked":${if (blocked) "{}" else "null"}}}}}
        """).jsonObject
        val page = BrowsePage(listOf(BrowseItem(
            "9007199254740993", "示例作者", content = "动态正文", kind = BrowseKind.Dynamic, raw = raw,
        )))
        val source = object : BrowseDataSource {
            override val capabilities = setOf("deleteDynamic")
            override suspend fun load(request: BrowseRequest) = page
            override suspend fun perform(action: BrowseAction): BrowseActionResult {
                actions.add(action)
                return BrowseActionResult("删除成功", refresh = false)
            }
        }
        val api = BiliApiClient(baseUrl = "https://example.invalid/")
        compose.setContent {
            MaterialTheme {
                BrowseScreen(
                    route, emptyMap(), { _, _ -> }, api,
                    currentMid = mid, sessionKey = session.value, dataSource = source, showRouteLinks = false, showTopBar = false,
                    shareToMessage = { content, dismiss ->
                        SideEffect { message = content }
                        TextButton(onClick = dismiss) { Text("关闭私信分享") }
                    },
                )
            }
        }
    }
}
