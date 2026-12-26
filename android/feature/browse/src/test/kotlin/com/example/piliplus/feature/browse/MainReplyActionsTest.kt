package com.example.piliplus.feature.browse

import com.example.piliplus.core.network.ApiException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class MainReplyActionsTest {
    private val dispatcher = StandardTestDispatcher()

    @Before fun setMainDispatcher() { Dispatchers.setMain(dispatcher) }
    @After fun resetMainDispatcher() { Dispatchers.resetMain() }

    private fun viewModel(source: BrowseDataSource) = BrowseViewModel(
        source = source, route = "reply", arguments = emptyMap(), currentMid = 42L,
    )

    @Test fun topLevelReplyStaysAfterPinnedRowAndOtherActionsUpdateInPlace() = runTest(dispatcher) {
        val pinned = BrowseItem("pinned", "置顶", kind = BrowseKind.Reply,
            raw = JsonObject(mapOf("reply_control" to JsonObject(mapOf("is_up_top" to JsonPrimitive(true))))))
        val regular = BrowseItem("regular", "普通评论", kind = BrowseKind.Reply)
        val posted = BrowseItem("posted", "新评论", kind = BrowseKind.Reply)
        var loads = 0
        val source = object : BrowseDataSource {
            override val capabilities = setOf("sendReply", "likeReply", "deleteReply")
            override suspend fun load(request: BrowseRequest): BrowsePage {
                loads++
                return BrowsePage(listOf(pinned, regular), totalResults = 2)
            }
            override suspend fun perform(action: BrowseAction) = BrowseActionResult("ok", reply = when (action.name) {
                "sendReply" -> posted
                "likeReply" -> action.item!!.copy(subtitle = "已赞")
                else -> null
            })
        }
        val model = viewModel(source)
        runCurrent()
        model.perform("sendReply")
        runCurrent()
        assertEquals(listOf("pinned", "posted", "regular"), model.state.value.items.map { it.id })
        assertEquals(3, model.state.value.totalResults)

        model.perform("likeReply", regular)
        runCurrent()
        assertEquals("已赞", model.state.value.items[2].subtitle)
        assertEquals(listOf("pinned", "posted", "regular"), model.state.value.items.map { it.id })

        model.perform("deleteReply", regular)
        runCurrent()
        assertEquals(listOf("pinned", "posted"), model.state.value.items.map { it.id })
        assertEquals(2, model.state.value.totalResults)
        assertEquals(1, loads)
    }

    @Test fun replyingToMainRowAppendsRawChildAndIncrementsCountsWithoutReload() = runTest(dispatcher) {
        val parent = BrowseItem("root", "主评论", kind = BrowseKind.Reply, raw = JsonObject(mapOf(
            "rpid_str" to JsonPrimitive("root"),
            "rcount" to JsonPrimitive(1),
            "replies" to JsonArray(listOf(JsonObject(mapOf("rpid_str" to JsonPrimitive("child-old"))))),
        )))
        val child = BrowseItem("child-new", "回复", kind = BrowseKind.Reply,
            raw = JsonObject(mapOf("rpid_str" to JsonPrimitive("child-new"))))
        var loads = 0
        val source = object : BrowseDataSource {
            override val capabilities = setOf("sendReply")
            override suspend fun load(request: BrowseRequest): BrowsePage {
                loads++
                return BrowsePage(listOf(parent), totalResults = 2)
            }
            override suspend fun perform(action: BrowseAction) = BrowseActionResult("ok", reply = child)
        }
        val model = viewModel(source)
        runCurrent()
        model.perform("sendReply", parent)
        advanceUntilIdle()

        val updated = model.state.value.items.single()
        assertEquals(2L, updated.raw.number("rcount"))
        assertEquals(listOf("child-old", "child-new"), updated.raw.list("replies").map { it.str("rpid_str") })
        assertEquals(3, model.state.value.totalResults)
        assertEquals(1, loads)
    }

    @Test fun restrictedReplyLoadShowsServerMessageAndPreventsSend() = runTest(dispatcher) {
        for (code in listOf(12061, 12002)) {
            val message = "当前评论区暂不可回复（$code）"
            var sends = 0
            val source = object : BrowseDataSource {
                override val capabilities = setOf("sendReply")
                override suspend fun load(request: BrowseRequest): BrowsePage = throw ApiException(code, message)
                override suspend fun perform(action: BrowseAction): BrowseActionResult {
                    sends++
                    return BrowseActionResult("ok")
                }
            }
            val model = viewModel(source)
            advanceUntilIdle()
            assertTrue(model.state.value.inputDisabled)
            assertEquals(message, model.state.value.rootText)

            model.perform("sendReply")
            runCurrent()
            assertEquals(0, sends)
            assertEquals(message, model.state.value.notice)
            assertFalse(model.state.value.busy)
        }
    }

    @Test fun pinningMainReplyMovesItToFrontClearsPreviousPinAndKeepsCountsWithoutReload() = runTest(dispatcher) {
        fun reply(id: String, pinned: Boolean = false) = BrowseItem(id, id, kind = BrowseKind.Reply,
            raw = JsonObject(mapOf("rpid_str" to JsonPrimitive(id),
                "reply_control" to JsonObject(mapOf("is_up_top" to JsonPrimitive(pinned))))))
        val oldPinned = reply("old", pinned = true)
        val target = reply("target")
        var loads = 0
        val source = object : BrowseDataSource {
            override suspend fun load(request: BrowseRequest): BrowsePage {
                loads++
                return BrowsePage(listOf(oldPinned, target, reply("other")), totalResults = 3)
            }
            override suspend fun perform(action: BrowseAction) = BrowseActionResult("ok")
        }
        val model = viewModel(source)
        runCurrent()

        model.pinReply(target, true)
        assertEquals(listOf("target", "old", "other"), model.state.value.items.map { it.id })
        assertEquals(true, model.state.value.items[0].raw.obj("reply_control").flag("is_up_top"))
        assertEquals(false, model.state.value.items[1].raw.obj("reply_control").flag("is_up_top"))
        assertEquals(3, model.state.value.totalResults)

        model.pinReply(target, false)
        assertEquals(false, model.state.value.items[0].raw.obj("reply_control").flag("is_up_top"))
        assertEquals(false, model.state.value.items[1].raw.obj("reply_control").flag("is_up_top"))
        assertEquals(3, model.state.value.totalResults)
        assertEquals(1, loads)
    }

    @Test fun removingMainReplyPreviewKeepsParentAndOtherChildrenWithoutReload() = runTest(dispatcher) {
        val args = mapOf("root" to "root")
        val parent = BrowseItem("root", "主评论", kind = BrowseKind.Reply, arguments = args,
            raw = JsonObject(mapOf("rpid_str" to JsonPrimitive("root"), "rcount" to JsonPrimitive(2),
                "replies" to JsonArray(listOf("remove", "keep").map { JsonObject(mapOf("rpid_str" to JsonPrimitive(it))) }))))
        val child = BrowseItem("remove", "子评论", kind = BrowseKind.Reply, arguments = args,
            raw = JsonObject(mapOf("rpid_str" to JsonPrimitive("remove"), "parent_str" to JsonPrimitive("root"))))
        var loads = 0
        val source = object : BrowseDataSource {
            override suspend fun load(request: BrowseRequest): BrowsePage {
                loads++
                return BrowsePage(listOf(parent), totalResults = 3)
            }
            override suspend fun perform(action: BrowseAction) = BrowseActionResult("ok")
        }
        val model = viewModel(source)
        runCurrent()

        model.removeReply(child)
        assertEquals(listOf("root"), model.state.value.items.map { it.id })
        assertEquals(listOf("keep"), model.state.value.items.single().raw.list("replies").map { it.str("rpid_str") })
        assertEquals(1L, model.state.value.items.single().raw.number("rcount"))
        assertEquals(2, model.state.value.totalResults)
        assertEquals(1, loads)
    }

    @Test fun parentChainFollowsParentsSkipsSiblingsAndHandlesMissingOrRootOnlyChains() = runTest(dispatcher) {
        val args = mapOf("root" to "1")
        fun row(id: String, parent: JsonPrimitive? = null) = BrowseItem(id, id, kind = BrowseKind.Reply,
            arguments = args, raw = JsonObject(buildMap {
                put("rpid_str", JsonPrimitive(id))
                if (parent != null) put("parent", parent)
            }))
        val root = row("1")
        val ancestor = row("2", JsonPrimitive(1))
        val unrelated = row("3", JsonPrimitive("1"))
        val target = row("4").copy(raw = JsonObject(mapOf("rpid_str" to JsonPrimitive("4"),
            "parent_str" to JsonPrimitive("2"))))
        val source = object : BrowseDataSource {
            override suspend fun load(request: BrowseRequest) = BrowsePage(listOf(root, ancestor, unrelated, target))
            override suspend fun perform(action: BrowseAction) = BrowseActionResult("ok")
        }
        val model = viewModel(source)
        runCurrent()

        assertEquals(listOf("1", "2", "4"), model.state.value.parentChain(target).map { it.id })
        val missingParent = row("missing-target", JsonPrimitive("absent"))
        assertEquals(listOf("1", "missing-target"), model.state.value.copy(items = listOf(root, missingParent))
            .parentChain(missingParent).map { it.id })
        assertEquals(listOf("1"), model.state.value.copy(items = listOf(root)).parentChain(root).map { it.id })
    }
}
