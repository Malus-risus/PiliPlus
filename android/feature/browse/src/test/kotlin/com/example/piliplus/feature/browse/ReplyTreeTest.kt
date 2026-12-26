package com.example.piliplus.feature.browse

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class ReplyTreeTest {
    private fun reply(id: String, parent: String? = null, dialog: String? = null, time: Long = 1) =
        BrowseItem(id, id, kind = BrowseKind.Reply, raw = buildJsonObject {
            if (parent != null) put("parent_str", parent)
            if (dialog != null) put("dialog_str", dialog)
            put("ctime", time)
        })

    private fun tree(vararg items: BrowseItem, removed: List<BrowseItem> = emptyList(), foldDepth: Int = 0) =
        ReplyTree.build("1", items.toList(), removed, foldDepth)

    private fun ReplyTree.ids() = rows.map { it.item.id }

    @Test fun sortsEachLevelByTimeThenExactIntegerIdAndKeepsFirstDuplicate() {
        val big = "9007199254740992"
        val bigger = "9007199254740993"
        val child = reply("10").copy(raw = Json.parseToJsonElement(
            """{"parent_str":"9007199254740993","parent":2,"ctime":1}""",
        ).jsonObject)
        val result = tree(child, reply(bigger), reply("20"), reply(big), reply("2"),
            reply("9", bigger), reply("30", bigger, time = 0), reply("99", time = 0), reply("2", time = -1))

        assertEquals(listOf("99", "2", "20", big, bigger, "30", "9", "10"), result.ids())
        assertEquals(listOf(0, 0, 0, 0, 0, 1, 1, 1), result.rows.map { it.depth })
        assertEquals("1", result.rows.first().parentId)
        assertEquals(bigger, result.rows.last().parentId)
    }

    @Test fun keepsOnlyNeededBlockedAncestorsAndSharesThemAcrossSiblings() {
        val blocked = reply("2").copy(title = "作者")
        val result = tree(reply("5", "4", "2"), reply("6", "4", "2"),
            removed = listOf(blocked, reply("4", "3", "2"), reply("3", "2", "2"), reply("7")))

        assertEquals(listOf("2", "3", "4", "5", "6"), result.ids())
        assertEquals(listOf("已屏蔽", "已屏蔽", "已屏蔽", null, null), result.rows.map { it.reason })
        assertEquals("作者", result.rows.first().item.title)
        assertEquals(listOf(0, 1, 2, 3, 3), result.rows.map { it.depth })
    }

    @Test fun synthesizesMissingParentBeforeItsDeferredDialogAndDiscardsUnusedDialogs() {
        val child = reply("5").copy(raw = Json.parseToJsonElement("""{"parent":3,"dialog":2,"ctime":4}""").jsonObject)
        val result = tree(child, reply("4", "3", "2", 2), reply("6", "1", "77", 3))

        assertEquals(listOf("2", "3", "4", "5", "6"), result.ids())
        assertEquals(listOf("1", "2", "3", "3", "1"), result.rows.map { it.parentId })
        assertEquals(listOf("已删除", "已删除", null, null, null), result.rows.map { it.reason })
        assertEquals(listOf(2L, 2L), result.rows.take(2).map { it.item.raw.number("ctime") })
        assertEquals("2", result.rows[1].item.raw.str("dialog_str"))
    }

    @Test fun sharedMissingParentAndDialogIsSynthesizedOnceAndAnchorsOtherParents() {
        val result = tree(reply("5", "3", "2"), reply("4", "2", "2"), reply("9", "8"),
            reply("11", "10", "7"), removed = listOf(reply("7")))
        assertEquals(listOf("2", "3", "5", "4", "7", "10", "11", "8", "9"), result.ids())
        assertEquals(listOf("1", "2", "3", "2", "1", "7", "10", "1", "8"), result.rows.map { it.parentId })
        assertEquals("已屏蔽", result.rows[4].reason)
        assertEquals("已删除", result.rows[7].reason)
    }

    @Test fun synthesizedMemberUsesBestMentionThenLatestTimeIndependentlyOfEarliestChild() {
        fun child(id: String, time: Long, fields: String) = reply(id).copy(raw = Json.parseToJsonElement(
            """{"parent":2,"ctime":$time,$fields}""",
        ).jsonObject)
        val first = child("3", 1, """"parent_reply_member":{"name":"甲"},"content":{"members":{"甲":{"name":"甲"}}}""")
        val renamed = child("4", 2, """"parent_reply_member":{"name":"旧名","mid":7},
            "content":{"members":[{"uname":"新名","mid":"7","avatar":"//a"}]}""")
        val self = child("5", 3, """"parent_reply_member":{"name":"乙"},"member":{"uname":"乙","mid":8}""")
        val fallback = child("6", 4, """"parent_reply_member":{"name":"丙"}""")

        val parent = tree(renamed, first, self, fallback).rows.first().item
        assertEquals("新名", parent.title)
        assertEquals("7", parent.raw.str("mid"))
        assertEquals("https://a", parent.cover)
        assertEquals(1L, parent.raw.number("ctime"))
        assertEquals("8", tree(self, fallback).rows.first().item.raw.str("mid"))
        assertEquals("丙", tree(fallback).rows.first().item.title)
    }

    @Test fun autoFoldCountsAllDescendantsButOuterToggleCountsOnlyVisibleRows() {
        val initial = tree(reply("2"), reply("3", "2"), reply("4", "3"), reply("5", "4"),
            reply("6", "2"), reply("7"), foldDepth = 1)
        val folded = initial.toggle("2")
        assertEquals(listOf("2", "7"), folded.ids())
        assertEquals(2, folded.rows.first().collapsed)
        val reopened = folded.toggle("2")
        assertEquals(initial.rows, reopened.rows)
        assertEquals(listOf("2", "3", "6", "7"), initial.ids())
        assertEquals(2, initial.rows[1].collapsed)
        assertEquals(0, initial.rows[2].collapsed)
        assertSame(initial, initial.toggle("6"))
        val expanded = reopened.toggle("3")
        assertEquals(listOf("2", "3", "4", "5", "6", "7"), expanded.ids())
        assertEquals(4, expanded.toggle("2").rows.first().collapsed)
        assertEquals(2, reopened.rows[1].collapsed)
    }

    @Test fun appendGoesAfterTheSubtreeAndIncrementsFoldedCountWithoutChangingEarlierTrees() {
        val initial = tree(reply("2"), reply("3", "2"), reply("4", "3"), reply("9"))
        val appended = initial.append(reply("5", "2", time = 2))
        assertEquals(listOf("2", "3", "4", "5", "9"), appended.ids())
        assertEquals(1, appended.rows[3].depth)
        val folded = appended.toggle("3").toggle("2")
        val updated = folded.append(reply("6", "2", time = 3))
        assertEquals(listOf("2", "9"), updated.ids())
        assertEquals(3, updated.rows.first().collapsed)
        assertEquals(2, folded.rows.first().collapsed)
        assertEquals(listOf("2", "3", "5", "6", "9"), updated.toggle("2").ids())
        assertEquals(listOf("2", "3", "4", "9"), initial.ids())
        assertTrue(initial.append(reply("10", "9")).rows[3].hasChildren)
        assertFalse(initial.rows.last().hasChildren)
        assertEquals(listOf("2"), tree().append(reply("2")).ids())
    }

    @Test fun removingParentKeepsItsFoldAndRemovingLastLeafUpdatesOnlyTheNewParent() {
        val initial = tree(reply("2"), reply("3", "2"), reply("4", "2"))
        val folded = initial.toggle("2")
        val deleted = folded.remove("2")
        assertEquals("已删除", deleted.rows.single().reason)
        assertEquals(2, deleted.rows.single().collapsed)
        assertEquals(null, folded.rows.single().reason)
        val oneChild = deleted.toggle("2").remove("3")
        val noChildren = oneChild.remove("4")
        assertEquals(listOf("2", "4"), oneChild.ids())
        assertTrue(oneChild.rows.first().hasChildren)
        assertFalse(noChildren.rows.single().hasChildren)
        assertTrue(noChildren.remove("2").rows.isEmpty())
        assertEquals(listOf("2", "3", "4"), initial.ids())
    }

    @Test fun flatListEditsBelowHiddenExpandedParentsChangeTheVisibleFold() {
        val initial = tree(reply("2"), reply("3", "2"), reply("4", "3"), reply("9")).toggle("2")
        val appended = initial.append(reply("5", "4"))
        val deleted = appended.remove("4")
        val trimmed = deleted.remove("5")

        assertEquals(listOf("2", "9"), appended.ids())
        assertEquals(2, initial.rows.first().collapsed)
        assertEquals(3, appended.rows.first().collapsed)
        assertEquals(3, deleted.rows.first().collapsed)
        assertEquals(2, trimmed.rows.first().collapsed)
        assertEquals(listOf("2", "3", "4", "5", "9"), appended.toggle("2").ids())
        assertTrue(appended.toggle("2").rows[2].hasChildren)
        assertEquals(null, appended.toggle("2").rows[2].reason)
        assertEquals("已删除", trimmed.toggle("2").rows[2].reason)
        assertFalse(trimmed.toggle("2").rows[2].hasChildren)
        assertEquals(listOf("2", "3", "9"), trimmed.remove("4").toggle("2").ids())
    }

    @Test fun hiddenFoldAloneCountsDirectAndDeeperEditsAndResetsWhenEmptied() {
        val initial = tree(reply("2"), reply("3", "2"), reply("4", "3"), reply("7", "2"))
            .toggle("3").toggle("2")
        val direct = initial.append(reply("5", "3"))
        val deep = direct.append(reply("6", "4"))
        val trimmed = deep.remove("6").remove("4")
        val empty = trimmed.remove("5")

        for (snapshot in listOf(initial, direct, deep, trimmed, empty)) {
            assertEquals(2, snapshot.rows.single().collapsed)
            assertEquals(listOf("2", "3", "7"), snapshot.toggle("2").ids())
        }
        assertEquals(1, initial.toggle("2").rows[1].collapsed)
        assertEquals(2, direct.toggle("2").rows[1].collapsed)
        assertEquals(3, deep.toggle("2").rows[1].collapsed)
        assertEquals(listOf("2", "3", "4", "6", "5", "7"), deep.toggle("2").toggle("3").ids())
        assertEquals(1, trimmed.toggle("2").rows[1].collapsed)
        assertEquals(listOf("2", "3", "5", "7"), trimmed.toggle("2").toggle("3").ids())
        assertEquals(0, empty.toggle("2").rows[1].collapsed)
        assertFalse(empty.toggle("2").rows[1].hasChildren)
        assertEquals(3, empty.append(reply("8", "3")).rows.single().collapsed)
    }

    @Test fun zeroParentFallsBackToRootAndRepeatedOrCyclicIdsNeverReenterTraversal() {
        val numeric = reply("3").copy(raw = Json.parseToJsonElement("""{"parent":0,"ctime":1}""").jsonObject)
        val result = tree(reply("2", "0"), numeric, reply("2", "3"), reply("4", "4"),
            reply("5", "6"), removed = listOf(reply("6", "5"))).append(reply("7", "0"))
        assertEquals(listOf("2", "3", "7"), result.ids())
        assertTrue(result.rows.all { it.depth == 0 && it.parentId == "1" })
        assertSame(result, result.append(reply("3", "2")))
    }

    @Test fun replaceUpdatesEvenHiddenItemsWithoutMovingThemOrResettingFolds() {
        val child = reply("3", "2")
        val folded = tree(reply("2"), child, reply("4")).toggle("2")
        val updated = folded.replace(child.copy(content = "更新")).replace(reply("2").copy(title = "新名字"))
        assertEquals(1, updated.rows.first().collapsed)
        assertEquals("新名字", updated.rows.first().item.title)
        assertEquals(listOf("2", "3", "4"), updated.toggle("2").ids())
        assertEquals("更新", updated.toggle("2").rows[1].item.content)
        assertEquals("", folded.toggle("2").rows[1].item.content)
        assertEquals("2", folded.rows.first().item.title)
        assertSame(folded, folded.replace(reply("99")))
    }
}
