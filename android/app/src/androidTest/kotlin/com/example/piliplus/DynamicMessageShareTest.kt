package com.example.piliplus

import android.content.ContextWrapper
import android.content.Intent
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasScrollToIndexAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextInputSelection
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.text.TextRange
import androidx.core.content.IntentCompat
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.ViewModelStoreOwner
import androidx.lifecycle.viewmodel.compose.LocalViewModelStoreOwner
import com.example.piliplus.core.data.AppPreferences
import com.example.piliplus.core.network.BiliApiClient
import com.example.piliplus.feature.browse.BrowseAction
import com.example.piliplus.feature.browse.BrowseActionResult
import com.example.piliplus.feature.browse.BrowseDataSource
import com.example.piliplus.feature.browse.BrowseItem
import com.example.piliplus.feature.browse.BrowseKind
import com.example.piliplus.feature.browse.BrowsePage
import com.example.piliplus.feature.browse.BrowseRequest
import com.example.piliplus.feature.browse.BrowseScreen
import com.example.piliplus.feature.browse.DynamicFeedFilters
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class DynamicMessageShareTest {
    @get:Rule val compose = createComposeRule()

    private var message: JsonObject? = null
    private val choosers = mutableListOf<Intent>()
    private val session = mutableStateOf("first")
    private val actions = mutableListOf<BrowseAction>()
    private val list = LazyListState()
    private var destination: Pair<String, Map<String, String>>? = null
    private val selected = mutableStateOf<Map<String, String>?>(null)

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
        compose.onNodeWithText("分享动态").performClick()
        compose.onNodeWithText("分享动态").assertDoesNotExist()
        assertPublicShare()
    }

    @Test fun detailSharesTheOpusUrlWithoutOpeningTheAuthorMenu() {
        showDynamic(false, "dynamicDetail")
        compose.waitUntil(10_000) { compose.onAllNodesWithText("分享").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("分享").assertIsDisplayed().performClick()
        assertPublicShare()
    }

    private fun assertPublicShare() = compose.runOnIdle {
        val chooser = choosers.single()
        assertEquals(Intent.ACTION_CHOOSER, chooser.action)
        val send = checkNotNull(IntentCompat.getParcelableExtra(chooser, Intent.EXTRA_INTENT, Intent::class.java))
        assertEquals(Intent.ACTION_SEND, send.action)
        assertEquals("text/plain", send.type)
        assertEquals("https://www.bilibili.com/opus/9007199254740993", send.getStringExtra(Intent.EXTRA_TEXT))
        assertNull(message)
        assertNull(destination)
        assertTrue(actions.isEmpty())
    }

    @Test fun ownerCanEditButCannotDeleteFromDetail() {
        showDynamic(false, "dynamicDetail", 9007199254740995L)
        openMore()
        compose.onNodeWithText("编辑动态").assertIsDisplayed()
        compose.onNodeWithText("删除").assertDoesNotExist()
        compose.onNodeWithText("编辑动态").performClick()
        compose.runOnIdle {
            assertEquals("dynamicEditor", destination?.first)
            assertEquals("9007199254740993", destination?.second?.get("id"))
        }
    }

    @OptIn(ExperimentalTestApi::class)
    private fun editor(args: Map<String, String>, source: BrowseDataSource): StateRestorationTester {
        val api = BiliApiClient(baseUrl = "https://example.invalid/")
        val restoration = StateRestorationTester(compose)
        restoration.setContent {
            val owner = remember { object : ViewModelStoreOwner { override val viewModelStore = ViewModelStore() } }
            DisposableEffect(owner) { onDispose { owner.viewModelStore.clear() } }
            CompositionLocalProvider(LocalViewModelStoreOwner provides owner) {
                MaterialTheme {
                    BrowseScreen("dynamicEditor", args, { name, values -> destination = name to values },
                        api, currentMid = 42L, dataSource = source, showTopBar = false,
                        pickerResult = selected.value, onPickerResultConsumed = { selected.value = null })
                }
            }
        }
        return restoration
    }

    private fun show(label: String) = compose.onNodeWithText(label).also {
        compose.onNode(hasScrollToIndexAction()).performScrollToNode(hasText(label))
    }

    @OptIn(ExperimentalTestApi::class)
    @Test fun restoredRichEditKeepsIdsUntilReplacedAndDoesNotUndoAsPlainText() {
        val source = object : BrowseDataSource {
            override val capabilities = setOf("publishDynamic")
            override suspend fun load(request: BrowseRequest) = error("无需加载")
            override suspend fun perform(action: BrowseAction): BrowseActionResult {
                actions.add(action)
                error("发布失败")
            }
        }
        val args = mapOf("id" to "52", "editNodes" to """[
            {"text":"前"},{"text":"甲","type":"RICH_TEXT_NODE_TYPE_AT","rid":"42"},
            {"text":"投票","type":"RICH_TEXT_NODE_TYPE_VOTE","rid":"51"},
            {"text":"[笑]","type":"RICH_TEXT_NODE_TYPE_EMOJI"},
            {"text":"甲","type":"RICH_TEXT_NODE_TYPE_AT","rid":"99"},{"text":"后"}
        ]""")
        val restoration = editor(args, source)
        show("前甲投票[笑]甲后").performClick().performTextInputSelection(TextRange(0))
        compose.onNodeWithText("前甲投票[笑]甲后").performTextInput("新")
        restoration.emulateSavedInstanceStateRestore()
        show("发布").performClick()
        compose.runOnIdle {
            val parts = actions.single().dynamicContents
            assertEquals(listOf("新前", "@甲", " ", "投票", " ", "[笑]", "@甲", " ", "后"),
                parts.map { it.getValue("raw_text").jsonPrimitive.content })
            assertEquals(listOf("", "42", "", "51", "", "", "99", "", ""),
                parts.map { it.getValue("biz_id").jsonPrimitive.content })
            assertEquals("9", parts[5].getValue("type").jsonPrimitive.content)
        }
        val field = show("新前甲投票[笑]甲后")
        field.performClick().performTextInputSelection(TextRange(2, 8))
        field.performTextInput("改")
        compose.onNodeWithText("新前改甲后").performKeyInput {
            keyDown(Key.CtrlLeft)
            pressKey(Key.Z)
            keyUp(Key.CtrlLeft)
        }
        compose.onNodeWithText("新前改甲后").assertIsDisplayed()
        restoration.emulateSavedInstanceStateRestore()
        show("发布").performClick()
        compose.runOnIdle {
            assertNull(destination)
            assertEquals(2, actions.size)
            val parts = actions.last().dynamicContents
            assertEquals(listOf("新前改", "@甲", " ", "后"), parts.map { it.getValue("raw_text").jsonPrimitive.content })
            assertEquals(listOf("", "99", "", ""), parts.map { it.getValue("biz_id").jsonPrimitive.content })
        }
    }

    @OptIn(ExperimentalTestApi::class)
    @Test fun failedVoteKeepsInputsAndRetryRestoresOneInlineVoteAtTheCaret() {
        val source = object : BrowseDataSource {
            override val capabilities = setOf("createVote", "publishDynamic")
            override suspend fun load(request: BrowseRequest): BrowsePage = error("无需加载")
            override suspend fun perform(action: BrowseAction): BrowseActionResult {
                actions.add(action)
                if (actions.size == 1) error("创建失败")
                return if (action.name == "createVote") BrowseActionResult("创建成功", false, createdVote = "88" to "新投票")
                else BrowseActionResult("发布成功", false)
            }
        }
        val args = mapOf("title" to "稿件标题", "text" to "正文", "private" to "1", "closeComments" to "1",
            "voteId" to "77", "voteTitle" to "旧投票")
        val restoration = editor(args, source)
        fun click(label: String) = show(label).performClick()
        click("移除投票")
        restoration.emulateSavedInstanceStateRestore()
        click("正文")
        compose.onNodeWithText("正文").performTextInputSelection(TextRange(1))
        click("添加投票")
        compose.onNodeWithText("投票标题").performTextInput("新投票")
        compose.onNodeWithText("选项（每行一个）").performTextInput("甲\n乙")
        compose.onNodeWithText("确认").performClick()
        compose.onNodeWithText("新投票").assertIsDisplayed()
        compose.onNodeWithText("甲\n乙").assertIsDisplayed()
        compose.onNodeWithText("确认").performClick()
        compose.onNodeWithText("创建投票").assertDoesNotExist()
        click("选择话题")
        compose.runOnIdle {
            assertEquals("topicSearch" to mapOf("returnTo" to "dynamicEditor"), destination)
            destination = null
            selected.value = mapOf("topicId" to "7", "topicName" to "话题")
        }
        compose.onNodeWithText("话题").assertIsDisplayed()
        restoration.emulateSavedInstanceStateRestore()
        compose.onNode(hasScrollToIndexAction()).performScrollToNode(hasText("正我发起了一个投票 新投票 文"))
        compose.onNodeWithText("正我发起了一个投票 新投票 文").assertIsDisplayed()
        click("发布")
        compose.runOnIdle {
            assertNull(destination)
            assertEquals(listOf("createVote", "createVote", "publishDynamic"), actions.map { it.name })
            assertNull(actions.first().values["voteId"])
            assertNull(actions.first().values["vote_id"])
            assertTrue(actions.first().values.getValue("duration").toInt() > 0)
            assertEquals(actions.first().values, actions[1].values)
            assertEquals("新投票", actions[1].values["title"])
            assertEquals("甲\n乙", actions[1].values["options"])
            val published = actions.last().values
            assertNull(selected.value)
            assertEquals("7", published["topicId"])
            assertEquals("话题", published["topicName"])
            val contents = actions.last().dynamicContents
            assertEquals(listOf("正我发起了一个投票", "新投票", " ", "文"), contents.map { it.getValue("raw_text").jsonPrimitive.content })
            assertEquals(listOf("", "88", "", ""), contents.map { it.getValue("biz_id").jsonPrimitive.content })
            for ((key, value) in args + mapOf("text" to "正我发起了一个投票新投票文", "voteId" to "88", "voteTitle" to "新投票")) {
                assertEquals(key, value, published[key])
            }
        }
    }

    @Test fun memberRemovalKeepsTheNextPostAtTheScrolledPosition() {
        showDynamic(false, "memberDynamics", 9007199254740995L, surroundPost = true)
        compose.waitUntil(10_000) { compose.runOnUiThread { list.layoutInfo.totalItemsCount >= 25 } }
        compose.runOnIdle { list.requestScrollToItem(12) }
        openMore()
        compose.onNodeWithText("删除").performClick()
        compose.onNodeWithText("确定").performClick()
        compose.onNodeWithText("示例作者").assertDoesNotExist()
        compose.onNodeWithText("动态 13").assertIsDisplayed()
        compose.runOnIdle {
            assertEquals("9007199254740993", actions.single().item?.id)
            assertEquals(12, list.firstVisibleItemIndex)
        }
    }

    @Test fun aDifferentMemberCannotDeleteThePost() {
        showDynamic(false, "memberDynamics", 42L)
        openMore()
        compose.onNodeWithText("删除").assertDoesNotExist()
        compose.onNodeWithText("编辑动态").assertDoesNotExist()
    }

    @Test fun temporaryBlockHidesTheSelectedFeedPostWithoutSendingAnAccountAction() {
        showDynamic(false, filters = DynamicFeedFilters(MutableStateFlow(AppPreferences())))
        openMore()
        compose.onNodeWithText("临时屏蔽：示例作者").assertIsDisplayed().performClick()
        compose.onNodeWithText("示例作者").assertDoesNotExist()
        compose.runOnIdle { assertTrue(actions.isEmpty()) }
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

    private fun showDynamic(blocked: Boolean, route: String = "dynamic", mid: Long? = null, surroundPost: Boolean = false,
        filters: DynamicFeedFilters? = null) {
        val raw = Json.parseToJsonElement("""
            {"id_str":"9007199254740993","basic":{"comment_type":17,"rid_str":"42"},
             "modules":{"module_author":{"name":"示例作者","mid":9007199254740995,
                                          "face":"https://example.invalid/avatar.jpg"},
                        "module_dynamic":{"desc":{"text":"动态正文"},
                                           "major":{"blocked":${if (blocked) "{}" else "null"}}}}}
        """).jsonObject
        val post = BrowseItem(
            "9007199254740993", "示例作者", content = "动态正文", kind = BrowseKind.Dynamic, raw = raw,
        )
        val page = BrowsePage(if (surroundPost) List(25) {
            if (it == 12) post else BrowseItem(it.toString(), "动态 $it", kind = BrowseKind.Dynamic)
        } else listOf(post))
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
            val activity = LocalContext.current
            val context = remember(activity) {
                object : ContextWrapper(activity) {
                    override fun startActivity(intent: Intent) { choosers += intent }
                }
            }
            CompositionLocalProvider(LocalContext provides context) {
                MaterialTheme {
                    BrowseScreen(
                        route, emptyMap(), { name, args -> destination = name to args }, api, listState = list,
                        currentMid = mid, sessionKey = session.value, dataSource = source, showRouteLinks = false, showTopBar = false,
                        dynamicFilters = filters,
                        shareToMessage = { content, dismiss ->
                            SideEffect { message = content }
                            TextButton(onClick = dismiss) { Text("关闭私信分享") }
                        },
                    )
                }
            }
        }
    }
}
