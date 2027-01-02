package com.example.piliplus.feature.browse

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

internal val BrowseArticlePage.canShareToMessage: Boolean
    get() = commentType == 12 && stats != null && opus?.blocked == null

internal suspend fun BrowseArticlePage.messageShare(
    loadViewInfo: suspend (Long) -> ArticleViewInfo,
): Pair<BrowseArticlePage, JsonObject> {
    check(canShareToMessage)
    val page = if (cover == null) {
        val info = loadViewInfo(commentId)
        copy(viewInfo = info.copy(title = viewInfo?.title ?: info.title))
    } else this
    val author = requireNotNull(page.author) { "专栏作者缺失" }
    return page to articleMessageShareContent(
        commentId,
        requireNotNull(page.title) { "专栏标题缺失" },
        requireNotNull(page.cover) { "专栏封面缺失" },
        author.name,
        author.mid,
    )
}

// The caller must verify that the summary author exists before passing its nullable fields.
internal fun articleMessageShareContent(
    commentId: Long,
    headline: String,
    cover: String,
    authorName: String?,
    authorMid: Long?,
): JsonObject = buildJsonObject {
    put("id", commentId)
    put("title", "- 哔哩哔哩专栏")
    put("headline", headline)
    put("source", 6)
    put("thumb", cover)
    put("author", authorName)
    put("author_id", authorMid.toString())
}
