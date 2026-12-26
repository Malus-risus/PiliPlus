package com.example.piliplus.core.data

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Test

class ReplySearchTest {
    @Test fun requestUsesSearchItemProtoFields() {
        assertArrayEquals(
            grpcProto(1 to grpcProto(1 to 12, 2 to 2), 2 to 9007199254740993L, 3 to 1, 4 to "视频关键词"),
            ReplySearchWire.request(12, ReplySearchType.VIDEO, 9007199254740993L, 1, "视频关键词"),
        )
        assertArrayEquals(
            grpcProto(1 to grpcProto(1 to 13, 2 to 3), 2 to 42, 3 to 12, 4 to "专栏关键词"),
            ReplySearchWire.request(13, ReplySearchType.ARTICLE, 42, 12, "专栏关键词"),
        )
    }

    @Test fun omittedVideoFieldsUseTheFlutterProtoDefaults() {
        val video = grpcProto(2 to grpcProto(1 to "短片"))
        val page = ReplySearchWire.parse(grpcProto(2 to grpcProto(3 to video)), ReplySearchType.VIDEO)
        assertEquals(false, page.hasNext)
        assertEquals(ReplySearchItem("短片", "", "", "", null, 0L), page.items.single())
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsInvalidUtf8InsteadOfInsertingCorruptedText() {
        val article = grpcProto(1 to byteArrayOf(-1))
        ReplySearchWire.parse(grpcProto(2 to grpcProto(4 to article)), ReplySearchType.ARTICLE)
    }

    @Test fun parsesCursorAndUgcVideoItem() {
        val page = ReplySearchWire.parse(
            grpcProto(
                1 to grpcProto(1 to 1, 2 to 99),
                2 to grpcProto(1 to "https://www.example.com/video", 3 to grpcProto(1 to 0, 2 to grpcProto(
                    1 to "UGC 标题", 2 to "UP 昵称", 3 to 3723, 4 to "ugc-cover.jpg",
                ))),
            ),
            ReplySearchType.VIDEO,
        )

        assertEquals(true, page.hasNext)
        assertEquals(ReplySearchItem("UGC 标题", "https://www.example.com/video", "ugc-cover.jpg", "UP 昵称", null, 3723), page.items.single())
    }

    @Test fun parsesPgcVideoItemAndFalseCursor() {
        val page = ReplySearchWire.parse(
            grpcProto(
                1 to grpcProto(1 to 0),
                2 to grpcProto(1 to "https://www.example.com/pgc", 3 to grpcProto(1 to 1, 3 to grpcProto(
                    1 to "PGC 标题", 2 to "番剧", 3 to "pgc-cover.jpg",
                ))),
            ),
            ReplySearchType.VIDEO,
        )

        assertEquals(false, page.hasNext)
        assertEquals(ReplySearchItem("PGC 标题", "https://www.example.com/pgc", "pgc-cover.jpg", null, "番剧", null), page.items.single())
    }

    @Test fun parsesArticleTitleUploaderAndFirstRepeatedCover() {
        val page = ReplySearchWire.parse(
            grpcProto(
                1 to grpcProto(1 to 1),
                2 to grpcProto(1 to "https://www.example.com/article", 4 to grpcProto(
                    1 to "专栏标题", 2 to "作者昵称", 3 to "article-cover.jpg", 3 to "ignored-cover.jpg",
                )),
            ),
            ReplySearchType.ARTICLE,
        )

        assertEquals(true, page.hasNext)
        assertEquals(ReplySearchItem("专栏标题", "https://www.example.com/article", "article-cover.jpg", "作者昵称", null, null), page.items.single())
    }
}
