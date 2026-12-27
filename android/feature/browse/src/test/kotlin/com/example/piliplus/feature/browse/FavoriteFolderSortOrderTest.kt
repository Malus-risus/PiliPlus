package com.example.piliplus.feature.browse

import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Test

class FavoriteFolderSortOrderTest {
    private val default = BrowseItem(id = "1", title = "默认收藏夹", kind = BrowseKind.Folder)
    private val a = BrowseItem(id = "2", title = "收藏夹 A", kind = BrowseKind.Folder)
    private val b = BrowseItem(id = "3", title = "收藏夹 B", kind = BrowseKind.Folder)
    private val c = BrowseItem(id = "4", title = "收藏夹 C", kind = BrowseKind.Folder)
    private val items = listOf(default, a, b, c)
    private val order = FavoriteSortOrder(items)

    @Test fun defaultFolderCannotMoveInEitherDirection() {
        val moved = order.moveFolder(3, 1)

        for (index in moved.rows.indices) {
            assertSame(moved, moved.moveFolder(0, index))
            assertSame(moved, moved.moveFolder(index, 0))
        }
    }

    @Test fun movesReturnTheFullFolderOrderWithoutMediaMetadata() {
        val moved = order.moveFolder(3, 1).moveFolder(2, 3)

        assertEquals(listOf(default, c, b, a), moved.items)
        assertEquals(listOf(0, 3, 2, 1), moved.rows.map { it.key })
        assertEquals("", moved.sort)
        assertEquals(items, order.items)
    }

    @Test fun invalidAndInPlaceMovesKeepTheOrder() {
        assertSame(order, order.moveFolder(1, 1))
        assertSame(order, order.moveFolder(-1, 2))
        assertSame(order, order.moveFolder(2, items.size))
    }
}
