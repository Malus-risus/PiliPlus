package com.example.piliplus.core.data

import com.google.protobuf.InvalidProtocolBufferException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class DynamicListWireTest {
    @Test
    fun parsesLikesWithAuthorFieldsAndMissingDefaults() {
        val author = grpcProto(
            1 to 9007199254740993L,
            2 to "点赞用户",
            3 to "https://face",
            4 to grpcProto(1 to 2),
            5 to grpcProto(1 to 2, 2 to 1),
            8 to grpcProto(3 to "https://pendant"),
            10 to 6,
            11 to "个性签名",
            15 to 1,
        )
        val page = parseDynamicList(
            grpcProto(
                1 to grpcProto(1 to 9007199254740993L, 3 to author),
                1 to grpcProto(1 to 7),
                2 to 1,
                3 to 2,
            ),
            reposts = false,
        )

        assertEquals(2L, page.total)
        assertTrue(page.hasMore)
        assertNull(page.offset)
        assertEquals(
            DynamicListRow(
                mid = 9007199254740993L,
                name = "点赞用户",
                face = "https://face",
                level = 6,
                senior = true,
                vipType = 2,
                vipStatus = 1,
                official = 2,
                pendant = "https://pendant",
                sign = "个性签名",
            ),
            page.rows[0],
        )
        assertEquals(DynamicListRow(mid = 7, name = "", face = ""), page.rows[1])
    }

    @Test
    fun parsesRepostsWithSummaryPriorityRichTextAndLongOffset() {
        val user = grpcProto(
            1 to 42,
            2 to "转发用户",
            3 to "https://repost-face",
            10 to 5,
            15 to 2,
        )
        val plain = grpcProto(1 to 1, 2 to "普通文本")
        val emote = grpcProto(
            1 to 2,
            4 to grpcProto(
                1 to grpcProto(1 to "[笑哭]"),
                2 to "https://emote",
                3 to grpcProto(2 to 2),
            ),
        )
        val link = grpcProto(
            1 to 4,
            2 to "链接回退",
            5 to grpcProto(1 to grpcProto(1 to "展示文本"), 2 to "https://link", 6 to 16),
        )
        fun vote(bizId: String?) = grpcProto(
            1 to 4,
            2 to "投票原文",
            5 to grpcProto(1 to grpcProto(1 to "投票链接"), 2 to "https://vote", 6 to 3, 7 to bizId),
        )
        val pictures = grpcProto(
            1 to 4,
            2 to "图片",
            5 to grpcProto(
                2 to "https://picture",
                6 to 32,
                12 to grpcProto(1 to grpcProto(1 to "https://image", 2 to 640, 3 to 360)),
            ),
        )
        val moduleSummary = grpcProto(1 to 30, 30 to summary(grpcProto(1 to 1, 2 to "模块摘要")))
        val extend = grpcProto(
            1 to "origin-123",
            20 to summary(plain, emote, link, vote(null), vote("invalid-id"), vote("42"), pictures),
        )
        val item = grpcProto(
            3 to authorModule("刚刚", user),
            3 to moduleSummary,
            3 to grpcProto(1 to 3, 4 to description(grpcProto(1 to "应被摘要覆盖", 2 to 9, 3 to "https://ignored"))),
            4 to extend,
        )
        val cursor = "cursor-" + "x".repeat(1024)
        val page = parseDynamicList(
            grpcProto(1 to item, 2 to cursor, 3 to 1, 4 to 9876543210L),
            reposts = true,
        )

        assertEquals(9876543210L, page.total)
        assertTrue(page.hasMore)
        assertEquals(cursor, page.offset)
        assertEquals(1, page.rows.size)
        assertEquals(42L, page.rows.single().mid)
        assertEquals("转发用户", page.rows.single().name)
        assertFalse(page.rows.single().senior)
        assertEquals("origin-123", page.rows.single().repostId)
        assertEquals("刚刚", page.rows.single().time)
        assertEquals(
            listOf(
                DynamicListNode("普通文本"),
                DynamicListNode("[笑哭]", emote = "https://emote", emojiSize = 2),
                DynamicListNode("展示文本", url = "https://link", linkType = 16),
                DynamicListNode("投票链接", url = "https://vote", linkType = 3),
                DynamicListNode("投票原文", url = "https://vote", linkType = 3, voteId = -1),
                DynamicListNode("投票原文", url = "https://vote", linkType = 3, voteId = 42),
                DynamicListNode(
                    "图片",
                    url = "https://picture",
                    linkType = 32,
                    pictures = listOf(DynamicListPicture("https://image", 640, 360)),
                ),
            ),
            page.rows.single().content,
        )
    }

    @Test
    fun firstModuleSummaryWinsOverDescriptionAndMissingUserKeepsAuthorModule() {
        val item = grpcProto(
            3 to authorModule("昨天", null),
            3 to grpcProto(1 to 3, 4 to description(grpcProto(1 to "描述"))),
            3 to grpcProto(1 to 30, 30 to summary(grpcProto(1 to 1, 2 to "首个摘要"))),
            3 to grpcProto(1 to 30, 30 to summary(grpcProto(1 to 1, 2 to "后续摘要"))),
        )
        val row = parseDynamicList(grpcProto(1 to item), reposts = true).rows.single()
        assertEquals(0L, row.mid)
        assertEquals("", row.name)
        assertEquals("昨天", row.time)
        assertEquals(listOf(DynamicListNode("首个摘要")), row.content)
    }

    @Test
    fun fallsBackToDescriptionAndHidesRowsWithoutAnAuthor() {
        val user = grpcProto(1 to 84, 2 to "描述作者", 3 to "face")
        val description = description(
            grpcProto(1 to "[惊讶]", 2 to 9, 3 to "https://emoji", 11 to 2),
            grpcProto(1 to "话题", 2 to 5, 3 to "https://topic"),
        )
        val item = grpcProto(
            3 to authorModule("昨天", user),
            3 to grpcProto(1 to 3, 4 to description),
        )
        val missingAuthor = grpcProto(3 to grpcProto(1 to 3, 4 to description))
        val page = parseDynamicList(
            grpcProto(1 to item, 1 to missingAuthor, 2 to "next", 3 to 1, 4 to 2),
            reposts = true,
        )

        assertEquals(2L, page.total)
        assertTrue(page.hasMore)
        assertEquals("next", page.offset)
        assertEquals(1, page.rows.size)
        assertEquals("", page.rows.single().repostId)
        assertEquals(
            listOf(
                DynamicListNode("[惊讶]", emote = "https://emoji", emojiSize = 2),
                DynamicListNode("话题", url = "https://topic"),
            ),
            page.rows.single().content,
        )
        val hidden = parseDynamicList(grpcProto(1 to missingAuthor, 2 to "next", 3 to 1, 4 to 1), reposts = true)
        assertTrue(hidden.rows.isEmpty())
        assertTrue(hidden.hasMore)
    }

    @Test
    fun emptyRawListClearsHasMoreAndMalformedWireOrUtf8Fails() {
        val cursor = "long-" + "y".repeat(512)
        val empty = parseDynamicList(
            grpcProto(2 to cursor, 3 to 1, 4 to 1234567890123L),
            reposts = true,
        )
        assertTrue(empty.rows.isEmpty())
        assertFalse(empty.hasMore)
        assertEquals(1234567890123L, empty.total)
        assertEquals(cursor, empty.offset)
        assertFalse(parseDynamicList(grpcProto(2 to 1), reposts = false).hasMore)

        assertThrows(IllegalArgumentException::class.java) {
            parseDynamicList(grpcProto(1 to 1), reposts = false)
        }
        assertThrows(InvalidProtocolBufferException::class.java) {
            parseDynamicList(grpcProto(1 to byteArrayOf(10, 5)), reposts = false)
        }
        assertThrows(IllegalArgumentException::class.java) {
            parseDynamicList(
                grpcProto(1 to grpcProto(1 to 1, 3 to grpcProto(2 to byteArrayOf(-1)))),
                reposts = false,
            )
        }
        assertThrows(IllegalArgumentException::class.java) {
            parseDynamicList(grpcProto(2 to 1), reposts = true)
        }
        assertThrows(IllegalArgumentException::class.java) {
            parseDynamicList(grpcProto(3 to "1"), reposts = true)
        }
        assertThrows(IllegalArgumentException::class.java) {
            parseDynamicList(grpcProto(4 to "2"), reposts = true)
        }
    }

    private fun authorModule(time: String, user: ByteArray?) =
        grpcProto(1 to 1, 2 to grpcProto(1 to 7, 2 to time, 3 to user))

    private fun summary(vararg nodes: ByteArray) = grpcProto(
        2 to grpcProto(3 to grpcProto(*nodes.map { 1 to it }.toTypedArray())),
    )

    private fun description(vararg items: ByteArray) = grpcProto(
        *items.map { 1 to it }.toTypedArray(),
    )
}
