package com.example.piliplus.feature.browse

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/** Server JSON is mapped into typed UI cards and destinations. */
data class BrowseItem(
    val id: String,
    val title: String,
    val subtitle: String = "",
    val cover: String = "",
    val content: String = "",
    val pictures: List<String> = emptyList(),
    val kind: BrowseKind = BrowseKind.Video,
    val destination: String? = null,
    val arguments: Map<String, String> = emptyMap(),
    val raw: JsonObject = JsonObject(emptyMap()),
)

enum class BrowseKind { Video, Season, Dynamic, Member, Folder, Reply, Message, Article, Topic, Vote, Text }

data class BrowsePage(
    val items: List<BrowseItem>,
    val cursor: Map<String, String> = emptyMap(),
    val hasMore: Boolean = false,
    val header: BrowseItem? = null,
)

data class BrowseState(
    val items: List<BrowseItem> = emptyList(),
    val header: BrowseItem? = null,
    val loading: Boolean = false,
    val loadingMore: Boolean = false,
    val busy: Boolean = false,
    val error: String? = null,
    val notice: String? = null,
    val hasMore: Boolean = true,
    val page: Int = 1,
    val cursor: Map<String, String> = emptyMap(),
    val filters: Map<String, String> = emptyMap(),
)

object BrowseRoutes {
    val supported = setOf(
        "home", "hot", "rank", "pgc", "popularWeekly", "popularPrecious", "search",
        "dynamic", "dynamicDetail", "dynamicEditor", "topic", "topicSearch", "vote",
        "member", "memberVideos", "memberDynamics", "following", "fans", "blacklist",
        "followGroups", "favorite", "favoriteFolder", "later", "history", "message",
        "whisper", "whisperDetail", "reply", "replyDetail", "article", "articleList",
        "subscription", "subscriptionDetail",
    )
    fun normalize(route: String) = when (val name = route.removePrefix("/")) {
        "library", "fav" -> "favorite"
        "messages", "msgFeedTop", "replyMe" -> "message"
        "dynamics" -> "dynamic"
        "dynamicsDetail" -> "dynamicDetail"
        else -> name
    }
    fun title(route: String) = when (normalize(route)) {
        "home" -> "推荐"
        "hot" -> "热门"
        "rank" -> "排行榜"
        "pgc" -> "番剧与影视"
        "popularWeekly" -> "每周必看"
        "popularPrecious" -> "入站必刷"
        "search" -> "搜索"
        "dynamic" -> "动态"
        "dynamicDetail" -> "动态详情"
        "dynamicEditor" -> "发布动态"
        "topic", "topicSearch" -> "话题"
        "vote" -> "投票"
        "member", "memberVideos", "memberDynamics" -> "UP 主主页"
        "following" -> "关注"
        "fans" -> "粉丝"
        "blacklist" -> "黑名单"
        "followGroups" -> "关注分组"
        "favorite" -> "收藏夹"
        "favoriteFolder" -> "收藏内容"
        "later" -> "稍后再看"
        "history" -> "观看历史"
        "message" -> "消息"
        "whisper" -> "私信"
        "whisperDetail" -> "私信会话"
        "reply", "replyDetail" -> "评论"
        "article", "articleList" -> "专栏"
        "subscription", "subscriptionDetail" -> "订阅合集"
        else -> "浏览"
    }
}

internal fun JsonObject.obj(key: String): JsonObject = this[key] as? JsonObject ?: JsonObject(emptyMap())
internal fun JsonObject.list(key: String): List<JsonObject> = (this[key] as? JsonArray)?.mapNotNull { it as? JsonObject }.orEmpty()
internal fun JsonObject.str(key: String, default: String = ""): String = (this[key] as? JsonPrimitive)?.contentOrNull ?: default
internal fun JsonObject.number(key: String, default: Long = 0L) = str(key).toLongOrNull() ?: default
internal fun JsonObject.flag(key: String): Boolean? = when (str(key)) {
    "true", "1" -> true
    "false", "0" -> false
    else -> null
}
internal fun JsonObject.at(vararg keys: String): JsonElement? {
    var result: JsonElement? = this
    for (key in keys) result = (result as? JsonObject)?.get(key)
    return result?.takeUnless { it == JsonNull }
}
internal fun JsonObject.textAt(vararg keys: String) = (at(*keys) as? JsonPrimitive)?.contentOrNull.orEmpty()
internal fun firstText(vararg texts: String) = texts.firstOrNull(String::isNotBlank).orEmpty()
internal fun secureImage(url: String) = when {
    url.startsWith("//") -> "https:" + url
    url.startsWith("http://") -> "https://" + url.removePrefix("http://")
    else -> url
}
internal fun plainText(text: String) = text
    .replace(Regex("(?i)<br\\s*/?>|</p>|</div>"), "\n")
    .replace(Regex("<[^>]+>"), "")
    .replace("&nbsp;", " ").replace("&amp;", "&").replace("&lt;", "<")
    .replace("&gt;", ">").replace("&quot;", "\"").replace("&#39;", "'").trim()
internal fun shortCount(value: Long) = when {
    value >= 100_000_000 -> "%.1f亿".format(value / 100_000_000.0)
    value >= 10_000 -> "%.1f万".format(value / 10_000.0)
    else -> value.toString()
}
