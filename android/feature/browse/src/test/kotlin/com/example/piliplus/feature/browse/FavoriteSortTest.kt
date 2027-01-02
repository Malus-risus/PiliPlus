package com.example.piliplus.feature.browse

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Test

class FavoriteSortTest {
    private val a = item(11, 2)
    private val b = item(22, 12)
    private val c = item(33, 24)
    private val d = item(44, 2)
    private val order = FavoriteSortOrder(listOf(a, b, c, d))

    @Test fun movingToFirstUsesTheZeroAnchor() {
        val result = order.move(2, 0)

        assertEquals(listOf(c, a, b, d), result.items)
        assertEquals("0:0:33:24", result.sort)
    }

    @Test fun movingUpUsesTheRowBeforeTheTarget() {
        val result = order.move(3, 2)

        assertEquals(listOf(a, b, d, c), result.items)
        assertEquals("22:12:44:2", result.sort)
    }

    @Test fun movingFirstDownUsesTheTargetBeforeRemoval() {
        val result = order.move(0, 3)

        assertEquals(listOf(b, c, d, a), result.items)
        assertEquals("44:2:11:2", result.sort)
    }

    @Test fun consecutiveDropsUseTheCurrentOrderAndKeepEveryRecord() {
        val result = order.move(3, 1).move(2, 0).move(1, 3).move(3, 1)

        assertEquals(listOf(b, a, d, c), result.items)
        assertEquals("11:2:44:2,0:0:22:12,33:24:11:2,22:12:11:2", result.sort)
        val restored = order.move(1, 0).move(0, 1)
        assertEquals(order.items, restored.items)
        assertEquals("0:0:22:12,11:2:22:12", restored.sort)
    }

    @Test fun previewAndDroppingInPlaceDoNotRecordMoves() {
        assertEquals(listOf(b, c, d, a), order.preview(0, 3).map { it.item })
        assertSame(order, order.move(0, 0))
        assertEquals(listOf(a, b, c, d), order.items)
        assertEquals("", order.sort)
    }

    @Test fun nextPagePreservesLocalOrderAndRowKeys() {
        val e = item(55, 24)
        val f = item(66, 12)
        val moved = order.move(3, 1)
        val loaded = listOf(a, b, c, d, e, f)
        val appended = moved.append(loaded)

        assertEquals(listOf(a, d, b, c, e, f), appended.items)
        assertEquals(listOf(0, 3, 1, 2, 4, 5), appended.rows.map { it.key })
        assertSame(appended, appended.append(loaded))
        val result = appended.move(5, 3)
        assertEquals(listOf(a, d, b, f, c, e), result.items)
        assertEquals("11:2:44:2,22:12:66:12", result.sort)
    }

    @Test fun invalidResourcesKeepUniqueKeysAndRejectMovesAndAnchors() {
        val invalid = listOf(item(), item(), item(type = 2), item(77), item(0, 12), item(77, -2))
        val start = FavoriteSortOrder(listOf(a, b) + invalid)
        val moved = start.move(1, 0)

        assertEquals(listOf(b, a) + invalid, moved.items)
        assertEquals("0:0:22:12", moved.sort)
        assertEquals(listOf(1, 0, 2, 3, 4, 5, 6, 7), moved.rows.map { it.key })
        for (index in 2..moved.rows.lastIndex) {
            assertSame(moved, moved.move(index, 0))
            assertSame(moved, moved.move(0, index))
        }
        val invalidPredecessor = FavoriteSortOrder(listOf(invalid.first(), a, b))
        assertSame(invalidPredecessor, invalidPredecessor.move(2, 1))
    }

    private fun item(id: Long? = null, type: Int? = null) = BrowseItem(
        id = "display-$id",
        title = "收藏",
        raw = JsonObject(buildMap {
            if (id != null) put("id", JsonPrimitive(id))
            if (type != null) put("type", JsonPrimitive(type))
        }),
    )
}
