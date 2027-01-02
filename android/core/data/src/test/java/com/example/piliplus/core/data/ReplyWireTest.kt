package com.example.piliplus.core.data

import com.google.protobuf.InvalidProtocolBufferException
import org.junit.Assert.*
import org.junit.Test

class ReplyWireTest {
    private val oid = 9007199254740993L
    private val root = 9007199254740995L
    private val target = Long.MAX_VALUE
    private val page = grpcProto(2 to "游标+/%=")
    private val token = grpcProto(3 to 1, 88 to 7, 2 to "折叠", 1 to 20)
    private val card = grpcProto(5 to grpcProto(1 to "展开", 2 to token), 1 to 2)
    private val subject = grpcProto(1 to oid, 13 to 1, 14 to "暂时关闭", 15 to "子提示", 16 to target, 17 to "精选评论")
    private val row = grpcProto(2 to target, 6 to root, 12 to grpcProto(1 to "正文"))

    @Test fun requestFieldsMatchFlutter() {
        assertArrayEquals(grpcProto(1 to oid, 2 to 17, 9 to 2),
            ReplyWire.request("MainList", oid, 17, 0, 0, 0, null, null))
        assertArrayEquals(grpcProto(1 to oid, 2 to 17, 6 to target, 9 to 3, 10 to page),
            ReplyWire.request("MainList", oid, 17, 0, target, 1, "游标+/%=", null))
        assertArrayEquals(grpcProto(1 to oid, 2 to 1, 3 to root, 4 to target, 6 to 0, 7 to 2, 8 to page),
            ReplyWire.request("DetailList", oid, 1, root, target, 0, "游标+/%=", null))
        assertArrayEquals(grpcProto(1 to oid, 2 to 1, 3 to root, 4 to 0, 6 to 0, 7 to 3),
            ReplyWire.request("DetailList", oid, 1, root, 0, 1, null, null))
        assertArrayEquals(grpcProto(1 to oid, 2 to 1, 3 to root, 4 to target, 6 to page),
            ReplyWire.request("DialogList", oid, 1, root, target, 1, "游标+/%=", null))
        assertArrayEquals(grpcProto(1 to oid, 2 to 1, 4 to token),
            ReplyWire.request("FoldList", oid, 1, root, target, 1, "ignored", token))
    }

    @Test fun mainKeepsOnlyUpTopAndFirstFold() {
        val pinned = grpcProto(1 to row, 2 to root)
        val other = grpcProto(2 to 42)
        val result = ReplyWire.parse("MainList", grpcProto(
            1 to grpcProto(3 to 1, 4 to 0), 2 to row, 2 to other, 3 to subject,
            4 to pinned, 5 to other, 6 to other, 14 to other,
            20 to grpcProto(1 to "next", 2 to "prev"), 27 to grpcProto(1 to 1, 4 to other),
            27 to card, 27 to grpcProto(1 to 2, 5 to grpcProto(1 to "later", 2 to page)),
        ))
        assertEquals(2, result.rows.size)
        assertArrayEquals(row, result.rows[0])
        assertArrayEquals(other, result.rows[1])
        assertNull(result.root)
        assertArrayEquals(pinned, result.pinned)
        assertEquals(target, result.count)
        assertEquals(oid, result.upMid)
        assertTrue(result.inputDisabled)
        assertEquals("暂时关闭", result.hint)
        assertFalse(result.end)
        assertEquals("精选评论", result.title)
        assertEquals("next", result.offset)
        assertEquals("展开", result.foldText)
        assertArrayEquals(token, result.fold)
    }

    @Test fun detailSeparatesDirectChildrenAndCountsFromRootOnly() {
        val child = grpcProto(1 to row, 2 to 43)
        val header = grpcProto(2 to root, 11 to oid, 99 to "unknown")
        val result = ReplyWire.parse("DetailList", grpcProto(
            1 to grpcProto(4 to 1), 2 to subject, 3 to (grpcProto(1 to child, 1 to row) + header),
            4 to row, 8 to grpcProto(1 to "more"), 11 to card,
        ))
        assertArrayEquals(header, result.root)
        assertEquals(2, result.rows.size)
        assertArrayEquals(child, result.rows[0])
        assertArrayEquals(row, result.rows[1])
        assertNull(result.pinned)
        assertEquals(oid, result.count)
        assertEquals(oid, result.upMid)
        assertTrue(result.end)
        assertEquals("more", result.offset)
        assertArrayEquals(token, result.fold)
    }

    @Test fun dialogHasNoRootPinOrThreadCount() {
        val result = ReplyWire.parse("DialogList", grpcProto(
            1 to grpcProto(3 to 1), 2 to subject, 3 to row, 4 to row, 5 to grpcProto(1 to "dialog"),
        ))
        assertArrayEquals(row, result.rows.single())
        assertNull(result.root)
        assertNull(result.pinned)
        assertNull(result.count)
        assertEquals(oid, result.upMid)
        assertFalse(result.end)
        assertEquals("dialog", result.offset)
        assertEquals("暂时关闭", result.hint)
    }

    @Test fun foldHasRowsInsteadOfCursorAndOwnTitleAndSubject() {
        val result = ReplyWire.parse("FoldList", grpcProto(
            1 to row, 2 to grpcProto(1 to "fold"), 3 to "已展开", 4 to subject,
        ))
        assertArrayEquals(row, result.rows.single())
        assertNull(result.root)
        assertNull(result.pinned)
        assertNull(result.count)
        assertNull(result.fold)
        assertEquals(oid, result.upMid)
        assertTrue(result.end)
        assertEquals("fold", result.offset)
        assertEquals("已展开", result.title)
        assertTrue(result.inputDisabled)
        assertEquals("暂时关闭", result.hint)
    }

    @Test fun rejectsUnsupportedMethodsMissingTokenAndWrongWireTypes() {
        assertThrows(IllegalArgumentException::class.java) {
            ReplyWire.request("mainList", oid, 1, 0, 0, 1, null, null)
        }
        assertThrows(IllegalArgumentException::class.java) { ReplyWire.parse("Other", byteArrayOf()) }
        assertThrows(IllegalArgumentException::class.java) {
            ReplyWire.request("FoldList", oid, 1, 0, 0, 0, null, null)
        }
        assertThrows(IllegalArgumentException::class.java) {
            ReplyWire.request("FoldList", oid, 1, 0, 0, 1, null, grpcProto(1 to Long.MAX_VALUE))
        }
        for (bad in listOf(
            grpcProto(20 to grpcProto(2 to 1)), grpcProto(20 to grpcProto(3 to byteArrayOf(-1))),
            grpcProto(1 to grpcProto(4 to "wrong")), grpcProto(2 to 1),
            grpcProto(3 to grpcProto(1 to "wrong")), grpcProto(3 to grpcProto(13 to "wrong")),
            grpcProto(3 to grpcProto(14 to byteArrayOf(-1))), grpcProto(3 to grpcProto(16 to "wrong")),
            grpcProto(20 to grpcProto(1 to 1)), grpcProto(27 to grpcProto(1 to 2, 5 to 1)),
            grpcProto(27 to grpcProto(1 to 2, 5 to grpcProto(2 to grpcProto(2 to 1)))),
        )) assertThrows(IllegalArgumentException::class.java) { ReplyWire.parse("MainList", bad) }
        for (bad in listOf(grpcProto(1 to 1), grpcProto(11 to "wrong"))) {
            assertThrows(IllegalArgumentException::class.java) { ReplyWire.parse("DetailList", grpcProto(3 to bad)) }
        }
        assertThrows(InvalidProtocolBufferException::class.java) {
            ReplyWire.parse("DialogList", grpcProto(5 to byteArrayOf(10, 3, 1)))
        }
        assertThrows(InvalidProtocolBufferException::class.java) { ReplyWire.parse("FoldList", byteArrayOf(10, 5)) }
    }
}
