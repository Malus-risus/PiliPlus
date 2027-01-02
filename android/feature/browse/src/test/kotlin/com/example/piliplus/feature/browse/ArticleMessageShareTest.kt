package com.example.piliplus.feature.browse

import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ArticleMessageShareTest {
    @Test fun articleUsesNumericCommentIdAndStringAuthorId() {
        val content = articleMessageShareContent(
            commentId = 9007199254740993L,
            headline = "文章标题",
            cover = "//example.invalid/cover.jpg",
            authorName = "作者",
            authorMid = 9007199254740995L,
        )

        assertEquals(Json.parseToJsonElement("""
            {"id":9007199254740993,"title":"- 哔哩哔哩专栏","headline":"文章标题","source":6,
             "thumb":"//example.invalid/cover.jpg","author":"作者","author_id":"9007199254740995"}
        """).jsonObject, content)
    }

    @Test fun articleKeepsEmptySummaryFieldsAndNullableAuthorFields() {
        val content = articleMessageShareContent(
            commentId = 42L,
            headline = "",
            cover = "",
            authorName = null,
            authorMid = null,
        )

        assertEquals(Json.parseToJsonElement("""
            {"id":42,"title":"- 哔哩哔哩专栏","headline":"","source":6,
             "thumb":"","author":null,"author_id":"null"}
        """).jsonObject, content)
    }

    @Test fun onlyType12WithStatsAndUnblockedContentCanShare() {
        val page = opusPage()
        val opus = requireNotNull(page.opus)

        assertTrue(page.canShareToMessage)
        assertFalse(page.copy(commentType = 11).canShareToMessage)
        assertFalse(page.copy(stats = null).canShareToMessage)
        assertFalse(page.copy(opus = opus.copy(blocked = buildJsonObject {})).canShareToMessage)
    }

    @Test fun emptyAndNonEmptyReadCoversSkipTheLookup() = runBlocking {
        for (cover in listOf("", "//example.invalid/read.jpg")) {
            val page = BrowseArticlePage(
                resolvedId = 42L,
                resolvedType = "read",
                commentId = 42L,
                commentType = 12,
                read = ReadArticleDetail(null, author, cover, null, null, null, null),
                viewInfo = ArticleViewInfo("续读标题", "//example.invalid/other.jpg", stats),
                stats = stats,
            )

            assertTrue(page.canShareToMessage)
            val (updated, content) = page.messageShare { error("Unexpected viewinfo lookup for a present cover") }

            assertEquals(page, updated)
            assertEquals(JsonPrimitive(cover), content["thumb"])
        }
    }

    @Test fun nullCoverFetchesOnceByCommentIdAndUsesTheUpdatedSummary() = runBlocking {
        val page = opusPage()
        val info = ArticleViewInfo(
            title = "补全标题",
            cover = "//example.invalid/fetched.jpg",
            stats = stats.copy(like = ArticleStatCount(8L, false)),
        )
        val requestedIds = mutableListOf<Long>()

        val (updated, content) = page.messageShare { id ->
            requestedIds += id
            info
        }

        assertEquals(listOf(9007199254740993L), requestedIds)
        assertEquals(page.copy(viewInfo = info), updated)
        assertEquals(Json.parseToJsonElement("""
            {"id":9007199254740993,"title":"- 哔哩哔哩专栏","headline":"补全标题","source":6,
             "thumb":"//example.invalid/fetched.jpg","author":"作者","author_id":"9007199254740995"}
        """).jsonObject, content)
    }

    @Test fun coverLookupKeepsAnExistingOpusTitle() = runBlocking {
        val page = opusPage(title = "原文标题")
        val (_, content) = page.messageShare {
            ArticleViewInfo("返回标题", "//example.invalid/fetched.jpg", stats)
        }

        assertEquals(JsonPrimitive("原文标题"), content["headline"])
        assertEquals(JsonPrimitive("//example.invalid/fetched.jpg"), content["thumb"])
    }

    @Test fun coverLookupKeepsTheFirstViewInfoTitleIncludingEmptyText() = runBlocking {
        for (title in listOf("初始标题", "")) {
            val page = opusPage().copy(viewInfo = ArticleViewInfo(title, null, stats))
            val (updated, content) = page.messageShare {
                ArticleViewInfo("返回标题", "//example.invalid/fetched.jpg", stats)
            }
            assertEquals(title, updated.title)
            assertEquals(JsonPrimitive(title), content["headline"])
            assertEquals(JsonPrimitive("//example.invalid/fetched.jpg"), content["thumb"])
        }
    }

    private val stats = OpusArticleStat(null, null, null, null)
    private val author = ArticleDetailAuthor(9007199254740995L, "作者", null, buildJsonObject {})

    private fun opusPage(title: String? = null) = BrowseArticlePage(
        resolvedId = 77L,
        resolvedType = "opus",
        commentId = 9007199254740993L,
        commentType = 12,
        opus = OpusArticleDetail(
            fallbackId = null,
            idStr = "77",
            basic = OpusArticleBasic("9007199254740993", 12, null),
            author = author,
            stat = stats,
            title = title,
            tags = null,
            paragraphs = null,
            blocked = null,
        ),
        stats = stats,
    )
}
