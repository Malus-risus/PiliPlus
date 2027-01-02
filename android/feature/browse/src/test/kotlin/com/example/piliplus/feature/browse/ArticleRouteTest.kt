package com.example.piliplus.feature.browse

import com.example.piliplus.feature.tools.DeepLinkParser
import kotlinx.serialization.json.JsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ArticleRouteTest {
    @Test fun opusCollectionLinkOpensTheArticleListWithItsExactId() {
        val id = "9007199254740993"
        val target = checkNotNull(replyLink("https://www.bilibili.com/read/mobile-readlist/rl$id"))
        assertEquals("/articleList", target.route)
        assertEquals(mapOf("id" to id), target.arguments)
    }

    @Test fun acceptsExistingReadRoutesAndOpusIdsWithoutLosingPrecision() {
        assertEquals(88L, articleRouteId(mapOf("id" to "cv88")))
        assertEquals(88L, articleRouteId(mapOf("id" to "", "cvId" to "CV88")))
        assertEquals(9007199254740993L, articleRouteId(mapOf("id" to "9007199254740993")))
        assertNull(articleRouteId(mapOf("cvid" to "cv0")))
    }

    @Test fun commentsKeepTheirOwnIdsAndTheResolvedArticleLink() {
        val page = BrowseArticlePage(9007199254740993L, "opus", 88L, 12)
        assertEquals(mapOf(
            "oid" to "88", "type" to "12", "rootRpId" to "10", "secondRpId" to "11",
            "enterUri" to "https://www.bilibili.com/opus/9007199254740993",
        ), articleReplyArgs(mapOf("id" to "cv88", "type" to "read", "rootRpId" to "10", "secondRpId" to "11"), page))
    }

    @Test fun articleAuthorIsTheTopMentionCandidateForNewReplies() {
        val page = BrowseArticlePage(
            88L, "read", 88L, 12,
            read = ReadArticleDetail(
                title = null,
                author = ArticleDetailAuthor(123L, "专栏作者", "//example.invalid/face.jpg", JsonObject(emptyMap())),
                cover = null,
                type = null,
                content = null,
                ops = null,
                paragraphs = null,
            ),
        )

        assertEquals(
            mapOf(
                "oid" to "88", "type" to "12", "upMid" to "123",
                "uploaderMid" to "123", "uploaderName" to "专栏作者",
                "uploaderFace" to "//example.invalid/face.jpg",
                "enterUri" to "https://www.bilibili.com/read/cv88",
            ),
            articleReplyArgs(mapOf("id" to "88", "type" to "read"), page),
        )
    }

    @Test fun articleListTitleAppearsAsTheHeaderCollapses() {
        assertEquals(0f, articleListTitleAlpha(0, 127, 56), 0f)
        assertEquals(.5f, articleListTitleAlpha(99, 127, 56), .001f)
        assertEquals(1f, articleListTitleAlpha(127, 127, 56), 0f)
    }

    @Test fun articleRepostPanelOffersItsAuthorAsTheTopMention() {
        val page = BrowseArticlePage(88L, "read", 88L, 12,
            read = ReadArticleDetail(null,
                ArticleDetailAuthor(123L, "专栏作者", "//example.invalid/face.jpg", JsonObject(emptyMap())),
                null, null, null, null, null))

        assertEquals(ReplyMention("专栏作者", 123L, "https://example.invalid/face.jpg"), articleRepostMention(page))
        assertNull(articleRepostMention(BrowseArticlePage(89L, "read", 89L, 12)))
    }

    @Test fun articlePosterRoundTripsTheRouteAndReplyIdsAcrossRedirects() {
        val original = "9007199254740993"
        for (from in listOf("read", "opus")) for (to in listOf("read", "opus")) {
            val args = mapOf("id" to original, "type" to from)
            val resolved = if (from == to) original.toLong() else 789L
            val oid = if (to == "read") resolved else 456L
            val page = BrowseArticlePage(resolved, to, oid, 12)
            val replies = articleReplyArgs(args, page)
            val origin = articleReplyOrigin(args, replies)
            for (id in listOf("44", "55")) {
                val row = BrowseItem(id, "评论", kind = BrowseKind.Reply, arguments = replies + ("root" to "44"))
                val anchor = if (id == "44") "" else "anchor=55&"
                val prefix = "bilibili://comment/detail/12/$oid/44/?$anchor"
                val poster = replyPosterUri(listOf(row), origin)
                assertEquals("${prefix}enterUri=bilibili://following/detail/$original", poster)
                val target = checkNotNull(DeepLinkParser.parse(poster))
                assertEquals("/dynamicDetail", target.route)
                assertEquals(original, target.arguments["id"])
                assertEquals("44", target.arguments["rootRpId"])
                assertEquals(id.takeIf { it != "44" }, target.arguments["secondRpId"])
                val standalone = java.net.URLEncoder.encode(articleUrl(resolved, to), "UTF-8")
                assertEquals("${prefix}enterUri=$standalone", replyPosterUri(listOf(row), replies))
            }
        }
    }
}
