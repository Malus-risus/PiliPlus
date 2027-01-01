package com.example.piliplus.feature.browse

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.longOrNull

internal data class OpusArticleDetail(
    val fallbackId: String?,
    val idStr: String?,
    val basic: OpusArticleBasic?,
    val author: ArticleDetailAuthor?,
    val stat: OpusArticleStat?,
    val title: String?,
    val tags: JsonArray?,
    val paragraphs: JsonArray?,
    val blocked: JsonObject?,
    val topPics: JsonArray? = null,
    val tribees: JsonArray? = null,
    val collection: JsonObject? = null,
)

internal data class OpusArticleBasic(val commentIdStr: String?, val commentType: Int?, val ridStr: String?)

internal data class ArticleDetailAuthor(val mid: Long?, val name: String?, val face: String?, val raw: JsonObject)

internal data class OpusArticleStat(
    val comment: ArticleStatCount?,
    val forward: ArticleStatCount?,
    val like: ArticleStatCount?,
    val favorite: ArticleStatCount?,
)

internal data class ArticleStatCount(val count: Long?, val status: Boolean?)

internal data class ReadArticleDetail(
    val title: String?,
    val author: ArticleDetailAuthor?,
    val cover: String?,
    val type: Int?,
    val content: String?,
    val ops: JsonArray?,
    val paragraphs: JsonArray?,
    val publishTime: Long? = null,
    val dynIdStr: String? = null,
)

/**
 * Parses the successful response's data object. The caller handles data.fallback.id before using the item.
 * Only data.item.modules[] is read. Non-object entries and unknown types are ignored. The last entry
 * of a known type wins, even if its payload is absent. Missing or wrong-shaped fields become null.
 * Paragraphs, tags and blocked details retain their original JSON structure.
 */
internal fun parseOpusArticleDetail(data: JsonObject): OpusArticleDetail {
    val item = data["item"] as? JsonObject
    val modules = (item?.get("modules") as? JsonArray).orEmpty()
        .filterIsInstance<JsonObject>()
        .associateBy { it["module_type"].articleString() }
    fun module(type: String, key: String) = modules[type]?.get(key) as? JsonObject

    return OpusArticleDetail(
        fallbackId = (data["fallback"] as? JsonObject)?.get("id").articleString(),
        idStr = item?.get("id_str").articleString() ?: item?.get("id_str").articleLong()?.toString(),
        basic = (item?.get("basic") as? JsonObject)?.let {
            OpusArticleBasic(
                commentIdStr = it["comment_id_str"].articleString(),
                commentType = (it["comment_type"] as? JsonPrimitive)?.intOrNull,
                ridStr = it["rid_str"].articleString(),
            )
        },
        author = module("MODULE_TYPE_AUTHOR", "module_author")?.let(::articleAuthor),
        stat = module("MODULE_TYPE_STAT", "module_stat")?.let {
            OpusArticleStat(
                comment = it.articleStat("comment"),
                forward = it.articleStat("forward"),
                like = it.articleStat("like"),
                favorite = it.articleStat("favorite"),
            )
        },
        title = module("MODULE_TYPE_TITLE", "module_title")?.get("text").articleString(),
        tags = module("MODULE_TYPE_EXTEND", "module_extend")?.get("items") as? JsonArray,
        paragraphs = module("MODULE_TYPE_CONTENT", "module_content")?.get("paragraphs") as? JsonArray,
        blocked = module("MODULE_TYPE_BLOCKED", "module_blocked"),
        topPics = (((module("MODULE_TYPE_TOP", "module_top")?.get("display") as? JsonObject)
            ?.get("album") as? JsonObject)?.get("pics") as? JsonArray),
        tribees = module("MODULE_TYPE_TRIBEE", "module_tribee")?.get("items") as? JsonArray,
        collection = module("MODULE_TYPE_COLLECTION", "module_collection"),
    )
}

/**
 * Parses the signed /x/article/view response's data object. Cover is origin_image_urls[0] only.
 * Reads data.title as requested. The pinned Flutter factory leaves its declared title unset.
 * Keeps content, ops and opus.content.paragraphs independently. Wrong shapes and missing fields
 * become null. Present arrays, including empty ones, are kept untouched.
 */
internal fun parseReadArticleDetail(data: JsonObject): ReadArticleDetail = ReadArticleDetail(
    title = data["title"].articleString(),
    author = (data["author"] as? JsonObject)?.let(::articleAuthor),
    cover = (data["origin_image_urls"] as? JsonArray)?.firstOrNull().articleString(),
    type = (data["type"] as? JsonPrimitive)?.takeUnless { it.isString }?.intOrNull,
    content = data["content"].articleString(),
    ops = data["ops"] as? JsonArray,
    paragraphs = ((data["opus"] as? JsonObject)?.get("content") as? JsonObject)?.get("paragraphs") as? JsonArray,
    publishTime = data["publish_time"].articleLong(),
    dynIdStr = data["dyn_id_str"].articleString(),
)

private fun articleAuthor(raw: JsonObject) = ArticleDetailAuthor(
    mid = raw["mid"].articleLong(),
    name = raw["name"].articleString(),
    face = raw["face"].articleString(),
    raw = raw,
)

internal fun JsonObject.articleStat(key: String): ArticleStatCount? {
    val stat = this[key] as? JsonObject ?: return null
    val status = stat["status"] as? JsonPrimitive
    return ArticleStatCount(
        count = stat["count"].articleLong()?.takeIf { it >= 0 },
        status = if (status?.isString == true) {
            status.content == "STATE_LIKE"
        } else {
            status?.booleanOrNull ?: status?.longOrNull?.let { it == 1L }
        },
    )
}

private fun JsonElement?.articleString() = (this as? JsonPrimitive)?.takeIf { it.isString }?.content

// IDs and counts keep integer precision. Floats and out-of-range values are treated as missing.
private fun JsonElement?.articleLong() = (this as? JsonPrimitive)?.longOrNull
